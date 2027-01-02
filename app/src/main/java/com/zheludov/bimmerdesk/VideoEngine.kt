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
import java.io.File
import java.util.concurrent.Executors

/**
 * Unified Media3 ExoPlayer engine supporting IPTV HLS (.m3u8), YouTube streams,
 * RTSP cameras, direct MP4/TS streams, and local offline videos.
 */
@OptIn(UnstableApi::class)
object VideoEngine {
    private const val TAG = "BimmerVideo"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    @Volatile private var player: ExoPlayer? = null
    private var httpFactory: DefaultHttpDataSource.Factory? = null
    @Volatile private var phoneSurface: Surface? = null
    @Volatile private var carSurface: Surface? = null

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
            if (target != null) {
                p.setVideoSurface(target)
            } else {
                p.clearVideoSurface()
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
        val hf = DefaultHttpDataSource.Factory()
            .setUserAgent(BROWSER_UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        httpFactory = hf
        val dsf = DefaultDataSource.Factory(appCtx, hf)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val p = ExoPlayer.Builder(appCtx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dsf))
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

        applySurfaceNow(p)
        player = p
        return p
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

    fun showBanner(durationMs: Long = 4000L) {
        bannerUntilMs = System.currentTimeMillis() + durationMs
    }

    fun playIptvChannel(ctx: Context, channel: IptvChannel, index: Int = -1) {
        val appCtx = ctx.applicationContext
        val all = IptvRepository.getChannels(appCtx)
        activeChannelIndex = if (index >= 0) index else all.indexOfFirst { it.url == channel.url }
        Prefs.setLastIptvUrl(appCtx, channel.url)
        Prefs.setDashMode(appCtx, DashMode.IPTV)
        startStream(appCtx, channel.url, channel.name, channel.group)
    }

    fun nextIptvChannel(ctx: Context) {
        val all = IptvRepository.getChannels(ctx)
        if (all.isEmpty()) return
        val next = if (activeChannelIndex < 0) 0 else (activeChannelIndex + 1) % all.size
        playIptvChannel(ctx, all[next], next)
    }

    fun prevIptvChannel(ctx: Context) {
        val all = IptvRepository.getChannels(ctx)
        if (all.isEmpty()) return
        val prev = if (activeChannelIndex <= 0) all.lastIndex else activeChannelIndex - 1
        playIptvChannel(ctx, all[prev], prev)
    }

    fun playSharedOrDirectUrl(
        ctx: Context,
        rawInput: String,
        customTitle: String? = null,
        switchToVideoMode: Boolean = true
    ) {
        val appCtx = ctx.applicationContext
        if (switchToVideoMode) Prefs.setDashMode(appCtx, DashMode.VIDEO)
        isBuffering = true
        errorText = ""
        currentTitle = customTitle?.takeIf { it.isNotBlank() } ?: S.t(appCtx, "Загрузка видео...", "Resolving video...")
        currentSubtitle = rawInput.take(64)
        showBanner()
        notifyAllListeners()

        bgExecutor.execute {
            val resolved = YouTubeResolver.resolve(rawInput, customTitle)
            if (resolved == null) {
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
            Prefs.addVideoHistory(appCtx, resolved.title, resolved.originalUrl)
            startStream(appCtx, resolved.streamUrl, resolved.title, resolved.author, resolved.userAgent)
        }
    }

    fun playLocalFile(ctx: Context, name: String, filePath: String) {
        val appCtx = ctx.applicationContext
        Prefs.setDashMode(appCtx, DashMode.VIDEO)
        val uri = Uri.fromFile(File(filePath)).toString()
        startStream(appCtx, uri, name, S.t(appCtx, "Локальный файл", "Local file"))
    }

    private fun startStream(
        appCtx: Context,
        uriStr: String,
        title: String,
        subtitle: String,
        userAgent: String? = null
    ) {
        currentUrl = uriStr
        currentTitle = title
        currentSubtitle = subtitle
        errorText = ""
        isBuffering = true
        videoWidth = 0
        videoHeight = 0
        showBanner()
        notifyAllListeners()

        mainHandler.post {
            try {
                Log.i(TAG, "play $uriStr")
                val p = ensurePlayer(appCtx)
                httpFactory?.setUserAgent(userAgent ?: BROWSER_UA)

                val lower = uriStr.lowercase()
                val mime = when {
                    lower.startsWith("rtsp://") -> MimeTypes.APPLICATION_RTSP
                    lower.contains(".m3u8") || lower.contains("/manifest/hls") || lower.contains("format=m3u8") ->
                        MimeTypes.APPLICATION_M3U8
                    else -> null
                }
                val builder = MediaItem.Builder().setUri(Uri.parse(uriStr))
                if (mime != null) builder.setMimeType(mime)

                applySurfaceNow(p)
                p.setMediaItem(builder.build())
                p.prepare()
                p.playWhenReady = true
            } catch (e: Exception) {
                isBuffering = false
                errorText = e.message ?: "Playback error"
                Log.e(TAG, errorText, e)
                notifyAllListeners()
            }
        }
    }

    fun playPause() {
        mainHandler.post {
            val p = player ?: return@post
            if (p.isPlaying) {
                p.pause()
            } else {
                p.play()
            }
            showBanner(2500L)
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
            player?.stop()
            player?.clearMediaItems()
            isPlaying = false
            isBuffering = false
            currentUrl = ""
            currentTitle = ""
            currentSubtitle = ""
            errorText = ""
            videoWidth = 0
            videoHeight = 0
            notifyAllListeners()
        }
    }
}
