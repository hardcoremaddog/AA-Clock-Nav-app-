// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executors

/**
 * Unified Media3 ExoPlayer engine supporting IPTV HLS (.m3u8), YouTube streams
 * (adaptive MP4+M4A via MergingMediaSource, muxed MP4, HLS), RTSP cameras,
 * direct MP4/TS streams, and local offline videos.
 */
@OptIn(UnstableApi::class)
object VideoEngine {
    private const val TAG = "BimmerVideo"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    enum class MediaSourceKind { NONE, IPTV, DIRECT }

    private data class StreamCandidate(
        val uriStr: String,
        val title: String,
        val subtitle: String,
        val userAgent: String? = null,
        val referer: String = "",
        val audioUrl: String? = null,
        val forceProgressive: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var phoneSurface: Surface? = null
    @Volatile private var carSurface: Surface? = null
    private var attachedSurface: Surface? = null

    @Volatile private var lastAppCtx: Context? = null
    @Volatile private var lastRawVideoInput: String = ""
    @Volatile private var lastRawVideoTitle: String? = null
    private val pendingCandidates = ArrayDeque<StreamCandidate>()

    @Volatile var currentSourceKind: MediaSourceKind = MediaSourceKind.NONE
    @Volatile var isPlaying: Boolean = false
    @Volatile var isBuffering: Boolean = false
    @Volatile var currentTitle: String = ""
    @Volatile var currentSubtitle: String = ""
    @Volatile var currentUrl: String = ""
    @Volatile var errorText: String = ""
    @Volatile var videoWidth: Int = 0
    @Volatile var videoHeight: Int = 0
    @Volatile var bannerUntilMs: Long = 0L
    @Volatile var activeChannelIndex: Int = -1
    @Volatile var availableQualities: List<YtQualityOption> = emptyList()
    @Volatile var currentQualityLabel: String = ""

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    private fun notifyAllListeners() {
        synchronized(listeners) { listeners.toList() }.forEach { it.invoke() }
    }

    private fun pickTargetSurface(): Surface? {
        val ps = phoneSurface
        if (ps != null && ps.isValid) return ps
        val cs = carSurface
        if (cs != null && cs.isValid) return cs
        return null
    }

    private fun applySurfaceNow(p: ExoPlayer) {
        try {
            val target = pickTargetSurface()
            if (target === attachedSurface) return
            if (target != null) {
                p.setVideoSurface(target)
                attachedSurface = target
            } else {
                p.clearVideoSurface()
                attachedSurface = null
            }
        } catch (_: Exception) {}
    }

    private fun applySurface() {
        mainHandler.post {
            val p = player ?: return@post
            applySurfaceNow(p)
        }
    }

    private fun ensurePlayer(ctx: Context): ExoPlayer {
        player?.let { return it }
        val appCtx = ctx.applicationContext
        lastAppCtx = appCtx

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val p = ExoPlayer.Builder(appCtx)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                notifyAllListeners()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = (playbackState == Player.STATE_BUFFERING)
                if (playbackState == Player.STATE_READY) errorText = ""
                notifyAllListeners()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
                notifyAllListeners()
            }

            override fun onPlayerError(error: PlaybackException) {
                val next = pendingCandidates.pollFirst()
                val ctxCopy = lastAppCtx
                val pCopy = player
                if (next != null && ctxCopy != null && pCopy != null) {
                    Log.w(TAG, "Stream error ${error.errorCodeName}, trying fallback: ${next.uriStr}")
                    currentUrl = next.uriStr
                    isBuffering = true
                    errorText = ""
                    playCandidateOnMain(ctxCopy, pCopy, next)
                    notifyAllListeners()
                    return
                }

                isBuffering = false
                var detail: String? = null
                var cur: Throwable? = error.cause
                while (cur != null) {
                    if (cur is HttpDataSource.InvalidResponseCodeException) {
                        detail = "HTTP ${cur.responseCode}"
                        break
                    }
                    if (!cur.message.isNullOrBlank()) {
                        detail = cur.message
                    }
                    cur = cur.cause
                }
                errorText = error.errorCodeName + (detail?.let { ": $it" } ?: "")
                Log.e(TAG, errorText, error)
                notifyAllListeners()
            }
        })

        attachedSurface = null
        applySurfaceNow(p)
        player = p
        return p
    }

    private fun playCandidateOnMain(appCtx: Context, p: ExoPlayer, cand: StreamCandidate, resumePosMs: Long = 0L) {
        try {
            val hf = DefaultHttpDataSource.Factory()
                .setUserAgent(cand.userAgent?.takeIf { it.isNotBlank() } ?: BROWSER_UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000)
            if (cand.referer.isNotBlank()) {
                hf.setDefaultRequestProperties(mapOf("Referer" to cand.referer))
            }
            val chunkedFactory = YouTubeChunkedDataSource.Factory(hf)
            val dsf = DefaultDataSource.Factory(appCtx, chunkedFactory)

            val source: MediaSource = when {
                !cand.audioUrl.isNullOrBlank() -> {
                    val vSrc = ProgressiveMediaSource.Factory(dsf)
                        .createMediaSource(MediaItem.fromUri(Uri.parse(cand.uriStr)))
                    val aSrc = ProgressiveMediaSource.Factory(dsf)
                        .createMediaSource(MediaItem.fromUri(Uri.parse(cand.audioUrl)))
                    Log.i(TAG, "play adaptive video=${cand.uriStr} audio=${cand.audioUrl}")
                    MergingMediaSource(true, vSrc, aSrc)
                }
                cand.forceProgressive -> {
                    Log.i(TAG, "play progressive ${cand.uriStr}")
                    ProgressiveMediaSource.Factory(dsf)
                        .createMediaSource(MediaItem.fromUri(Uri.parse(cand.uriStr)))
                }
                else -> {
                    val lower = cand.uriStr.lowercase()
                    val mime = when {
                        lower.startsWith("rtsp://") -> MimeTypes.APPLICATION_RTSP
                        lower.contains(".m3u8") || lower.contains("/manifest/hls") || lower.contains("format=m3u8") ->
                            MimeTypes.APPLICATION_M3U8
                        else -> null
                    }
                    val builder = MediaItem.Builder().setUri(Uri.parse(cand.uriStr))
                    if (mime != null) builder.setMimeType(mime)
                    Log.i(TAG, "play default mime=${mime ?: "auto"} ${cand.uriStr}")
                    DefaultMediaSourceFactory(dsf).createMediaSource(builder.build())
                }
            }

            applySurfaceNow(p)
            p.setMediaSource(source)
            if (resumePosMs > 0L) p.seekTo(resumePosMs)
            p.prepare()
            p.playWhenReady = true
        } catch (e: Exception) {
            isBuffering = false
            errorText = e.message ?: "Playback error"
            Log.e(TAG, errorText, e)
            notifyAllListeners()
        }
    }

    private fun startCandidates(appCtx: Context, kind: MediaSourceKind, candidates: List<StreamCandidate>) {
        if (candidates.isEmpty()) return
        val first = candidates.first()
        lastAppCtx = appCtx.applicationContext
        currentSourceKind = kind
        currentUrl = first.uriStr
        currentTitle = first.title
        currentSubtitle = first.subtitle
        errorText = ""
        isBuffering = true
        videoWidth = 0
        videoHeight = 0
        showBanner()
        notifyAllListeners()

        mainHandler.post {
            pendingCandidates.clear()
            for (i in 1 until candidates.size) {
                pendingCandidates.addLast(candidates[i])
            }
            val p = ensurePlayer(appCtx)
            playCandidateOnMain(appCtx, p, first)
        }
    }

    private fun looksLikeHls(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") || lower.contains("/manifest/hls") || lower.contains("format=m3u8")
    }

    fun attachPhoneSurface(surface: Surface?) {
        phoneSurface = surface
        applySurface()
    }

    fun attachCarSurface(surface: Surface?) {
        carSurface = surface
        applySurface()
    }

    fun hasCarSurface(): Boolean = carSurface?.isValid == true

    fun hasActiveVideo(): Boolean = currentUrl.isNotBlank() && (isPlaying || isBuffering || videoWidth > 0)

    fun isIptvActive(ctx: Context): Boolean =
        currentSourceKind == MediaSourceKind.IPTV ||
            (currentSourceKind == MediaSourceKind.NONE && IptvRepository.getActiveChannels(ctx).isNotEmpty())

    fun getNextIptvChannelName(ctx: Context): String {
        val all = IptvRepository.getActiveChannels(ctx)
        if (all.size < 2) return ""
        val next = if (activeChannelIndex < 0) 0 else (activeChannelIndex + 1) % all.size
        return all.getOrNull(next)?.name.orEmpty()
    }

    fun prevAction(ctx: Context) {
        if (currentSourceKind == MediaSourceKind.DIRECT) {
            seekBy(-10_000L)
        } else {
            prevIptvChannel(ctx)
        }
    }

    fun nextAction(ctx: Context) {
        if (currentSourceKind == MediaSourceKind.DIRECT) {
            seekBy(10_000L)
        } else {
            nextIptvChannel(ctx)
        }
    }

    fun showBanner(durationMs: Long = 4500L) {
        bannerUntilMs = System.currentTimeMillis() + durationMs
    }

    fun playIptvChannel(ctx: Context, channel: IptvChannel, index: Int = -1) {
        val appCtx = ctx.applicationContext
        val all = IptvRepository.getActiveChannels(appCtx)
        activeChannelIndex = if (index >= 0 && index < all.size && all[index].url == channel.url) {
            index
        } else {
            all.indexOfFirst { it.url == channel.url }
        }
        availableQualities = emptyList()
        currentQualityLabel = ""
        Prefs.setLastIptvUrl(appCtx, channel.url)
        Prefs.addRecentIptv(appCtx, channel.url)
        Prefs.setDashMode(appCtx, DashMode.VIDEO)

        val base = StreamCandidate(
            uriStr = channel.url,
            title = channel.name,
            subtitle = channel.group,
            userAgent = channel.userAgent.takeIf { it.isNotBlank() },
            referer = channel.referer
        )
        val list = if (looksLikeHls(channel.url)) {
            listOf(base, base.copy(forceProgressive = true))
        } else {
            listOf(base)
        }
        startCandidates(appCtx, MediaSourceKind.IPTV, list)
    }

    fun playLastOrFirstIptvChannel(ctx: Context): Boolean {
        val appCtx = ctx.applicationContext
        val all = IptvRepository.getActiveChannels(appCtx)
        if (all.isEmpty()) return false
        val lastUrl = Prefs.getLastIptvUrl(appCtx)
        val idx = all.indexOfFirst { it.url == lastUrl }.let { if (it >= 0) it else 0 }
        playIptvChannel(appCtx, all[idx], idx)
        return true
    }

    fun ensureModeReady(ctx: Context, mode: DashMode) {
        if (mode == DashMode.VIDEO) {
            if (!isPlaying && !isBuffering && currentUrl.isBlank() && errorText.isBlank()) {
                playLastOrFirstIptvChannel(ctx)
            }
        }
    }

    fun nextIptvChannel(ctx: Context) {
        val all = IptvRepository.getActiveChannels(ctx)
        if (all.isEmpty()) return
        val next = if (activeChannelIndex < 0) 0 else (activeChannelIndex + 1) % all.size
        playIptvChannel(ctx, all[next], next)
    }

    fun prevIptvChannel(ctx: Context) {
        val all = IptvRepository.getActiveChannels(ctx)
        if (all.isEmpty()) return
        val prev = if (activeChannelIndex <= 0) all.lastIndex else activeChannelIndex - 1
        playIptvChannel(ctx, all[prev], prev)
    }

    fun selectYouTubeQuality(ctx: Context, targetHeight: Int) {
        val appCtx = ctx.applicationContext
        Prefs.setPreferredYtQuality(appCtx, targetHeight)
        val opts = availableQualities
        if (opts.isEmpty()) return
        val picked = if (targetHeight <= 0) {
            opts.firstOrNull { it.height == 720 } ?: opts.first()
        } else {
            opts.firstOrNull { it.height == targetHeight }
                ?: opts.filter { it.height <= targetHeight }.maxByOrNull { it.height }
                ?: opts.last()
        }
        currentQualityLabel = if (targetHeight <= 0) "Авто (${picked.label})" else picked.label
        val cand = StreamCandidate(
            uriStr = picked.streamUrl,
            title = currentTitle,
            subtitle = currentSubtitle,
            userAgent = picked.userAgent,
            audioUrl = picked.audioUrl
        )
        showBanner()
        notifyAllListeners()

        mainHandler.post {
            val p = ensurePlayer(appCtx)
            val resumePos = p.currentPosition.coerceAtLeast(0L)
            pendingCandidates.clear()
            currentUrl = cand.uriStr
            isBuffering = true
            errorText = ""
            playCandidateOnMain(appCtx, p, cand, resumePosMs = resumePos)
            notifyAllListeners()
        }
    }

    fun playSharedOrDirectUrl(
        ctx: Context,
        rawInput: String,
        customTitle: String? = null,
        switchToVideoMode: Boolean = true
    ) {
        val appCtx = ctx.applicationContext
        lastAppCtx = appCtx
        lastRawVideoInput = rawInput
        lastRawVideoTitle = customTitle
        currentSourceKind = MediaSourceKind.DIRECT
        if (switchToVideoMode) Prefs.setDashMode(appCtx, DashMode.VIDEO)
        isBuffering = true
        errorText = ""
        currentUrl = ""
        videoWidth = 0
        videoHeight = 0
        availableQualities = emptyList()
        currentQualityLabel = ""
        currentTitle = customTitle?.takeIf { it.isNotBlank() } ?: S.t(appCtx, "Загрузка видео...", "Resolving video...")
        currentSubtitle = rawInput.take(64)
        showBanner()
        notifyAllListeners()

        bgExecutor.execute {
            val prefH = Prefs.getPreferredYtQuality(appCtx)
            val resolvedList = YouTubeResolver.resolveAll(rawInput, customTitle, preferredHeight = prefH)
            if (resolvedList.isEmpty()) {
                isBuffering = false
                val err = YouTubeResolver.lastError
                errorText = S.t(
                    appCtx,
                    "Не удалось извлечь видеопоток: $err",
                    "Could not extract stream: $err"
                )
                Log.w(TAG, errorText)
                notifyAllListeners()
                return@execute
            }
            val first = resolvedList.first()
            availableQualities = first.qualities
            currentQualityLabel = first.qualityLabel
            Prefs.addVideoHistory(appCtx, first.title, first.originalUrl)
            val cands = buildList {
                resolvedList.forEach { r ->
                    val base = StreamCandidate(
                        uriStr = r.streamUrl,
                        title = r.title,
                        subtitle = r.author,
                        userAgent = r.userAgent,
                        audioUrl = r.audioUrl
                    )
                    add(base)
                    if (!r.isYouTube && looksLikeHls(r.streamUrl)) {
                        add(base.copy(forceProgressive = true))
                    }
                }
            }
            startCandidates(appCtx, MediaSourceKind.DIRECT, cands)
        }
    }

    fun playLocalFile(ctx: Context, name: String, filePath: String) {
        val appCtx = ctx.applicationContext
        availableQualities = emptyList()
        currentQualityLabel = ""
        Prefs.setDashMode(appCtx, DashMode.VIDEO)
        val uri = Uri.fromFile(File(filePath)).toString()
        startCandidates(
            appCtx,
            MediaSourceKind.DIRECT,
            listOf(StreamCandidate(uri, name, S.t(appCtx, "Локальный файл", "Local file")))
        )
    }

    fun playPause(ctx: Context? = null) {
        mainHandler.post {
            val p = player
            if (p != null && p.mediaItemCount > 0 && errorText.isBlank()) {
                if (p.isPlaying) {
                    p.pause()
                } else {
                    p.play()
                }
                showBanner(2500L)
            } else if (ctx != null) {
                if (currentSourceKind == MediaSourceKind.DIRECT && lastRawVideoInput.isNotBlank()) {
                    playSharedOrDirectUrl(ctx, lastRawVideoInput, lastRawVideoTitle)
                } else if (!playLastOrFirstIptvChannel(ctx) && lastRawVideoInput.isNotBlank()) {
                    playSharedOrDirectUrl(ctx, lastRawVideoInput, lastRawVideoTitle)
                }
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        mainHandler.post {
            val p = player ?: return@post
            val target = (p.currentPosition + deltaMs).coerceAtLeast(0L)
            p.seekTo(target)
            showBanner(2500L)
        }
    }

    fun stop() {
        mainHandler.post {
            pendingCandidates.clear()
            player?.stop()
            player?.clearMediaItems()
            currentSourceKind = MediaSourceKind.NONE
            isPlaying = false
            isBuffering = false
            currentUrl = ""
            currentTitle = ""
            currentSubtitle = ""
            errorText = ""
            videoWidth = 0
            videoHeight = 0
            availableQualities = emptyList()
            currentQualityLabel = ""
            notifyAllListeners()
        }
    }
}
