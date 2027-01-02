// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class YtQualityOption(
    val height: Int,
    val label: String,
    val streamUrl: String,
    val audioUrl: String?,
    val userAgent: String
)

data class ResolvedVideo(
    val title: String,
    val author: String,
    val streamUrl: String,
    val originalUrl: String,
    val isYouTube: Boolean,
    val userAgent: String? = null,
    val audioUrl: String? = null,
    val qualities: List<YtQualityOption> = emptyList(),
    val qualityLabel: String = ""
)

object YouTubeResolver {
    private const val TAG = "BimmerVideo"

    @Volatile var lastError: String = ""

    private data class YtClient(
        val name: String,
        val version: String,
        val idNum: String,
        val ua: String,
        val extra: (JSONObject) -> Unit
    )

    private val urlRegex = Regex("""(https?|rtsp)://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val ytIdPatterns = listOf(
        Regex("""(?:youtube\.com/watch\?.*v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/live/|youtube\.com/embed/)([A-Za-z0-9_-]{11})""")
    )

    fun extractUrl(sharedText: String): String? =
        urlRegex.find(sharedText)?.value?.trimEnd('.', ',', ';', ')', ']')

    fun extractYouTubeVideoId(url: String): String? {
        for (rx in ytIdPatterns) {
            val id = rx.find(url)?.groupValues?.getOrNull(1)
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    fun resolve(rawInput: String, fallbackTitle: String? = null): ResolvedVideo? =
        resolveAll(rawInput, fallbackTitle).firstOrNull()

    fun resolveAll(
        rawInput: String,
        fallbackTitle: String? = null,
        preferredHeight: Int = 0
    ): List<ResolvedVideo> {
        lastError = ""
        val url = extractUrl(rawInput)
        if (url == null) {
            lastError = "ссылка не найдена"
            return emptyList()
        }
        val videoId = extractYouTubeVideoId(url)
            ?: return listOf(
                ResolvedVideo(
                    title = fallbackTitle?.takeIf { it.isNotBlank() }
                        ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "Stream" },
                    author = url.substringAfter("://").substringBefore('/'),
                    streamUrl = url,
                    originalUrl = url,
                    isYouTube = false
                )
            )

        val clients = listOf(
            YtClient(
                name = "ANDROID_VR",
                version = "1.62.27",
                idNum = "28",
                ua = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ) { c ->
                c.put("deviceMake", "Oculus")
                c.put("deviceModel", "Quest 3")
                c.put("androidSdkVersion", 32)
                c.put("osName", "Android")
                c.put("osVersion", "12L")
            },
            YtClient(
                name = "IOS",
                version = "20.10.4",
                idNum = "5",
                ua = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            ) { c ->
                c.put("deviceMake", "Apple")
                c.put("deviceModel", "iPhone16,2")
                c.put("osName", "iPhone")
                c.put("osVersion", "18.3.2.22D82")
            },
            YtClient(
                name = "ANDROID",
                version = "20.10.38",
                idNum = "3",
                ua = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
            ) { c ->
                c.put("androidSdkVersion", 34)
                c.put("osName", "Android")
                c.put("osVersion", "14")
            }
        )

        val collected = mutableListOf<ResolvedVideo>()
        var workingClients = 0
        val errors = mutableListOf<String>()
        for (client in clients) {
            try {
                val (res, err) = queryInnerTube(videoId, client, url, preferredHeight)
                if (res.isNotEmpty()) {
                    collected.addAll(res)
                    workingClients++
                    if (workingClients >= 2) break
                } else if (err != null) {
                    errors.add(err)
                }
            } catch (e: Exception) {
                val err = "${client.name}: ${e.javaClass.simpleName} ${e.message}"
                errors.add(err)
                Log.w(TAG, "InnerTube ${client.name} failed for $videoId: $err", e)
            }
        }
        val deduped = collected.distinctBy { it.streamUrl to it.audioUrl }
        if (deduped.isNotEmpty()) {
            val bestQualities = deduped.maxByOrNull { it.qualities.size }?.qualities.orEmpty()
            return if (bestQualities.isNotEmpty()) {
                deduped.map { if (it.qualities.isEmpty()) it.copy(qualities = bestQualities) else it }
            } else deduped
        }
        lastError = errors.joinToString(" | ").ifBlank { "не удалось извлечь поток" }
        return emptyList()
    }

    private fun queryInnerTube(
        videoId: String,
        client: YtClient,
        originalUrl: String,
        preferredHeight: Int = 0
    ): Pair<List<ResolvedVideo>, String?> {
        val endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        val clientObj = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
            .put("hl", "ru")
            .put("gl", "RU")
        client.extra(clientObj)

        // Do NOT include thirdParty.embedUrl — ANDROID client rejects it with HTTP 400.
        val payload = JSONObject()
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("context", JSONObject().put("client", clientObj))

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", client.ua)
            setRequestProperty("X-YouTube-Client-Name", client.idNum)
            setRequestProperty("X-YouTube-Client-Version", client.version)
            setRequestProperty("Origin", "https://www.youtube.com")
        }
        val body = try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = "${client.name} HTTP $code"
                Log.w(TAG, "InnerTube ${client.name} HTTP $code for $videoId")
                return emptyList<ResolvedVideo>() to err
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(body)
        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status", "").orEmpty()
        if (status != "OK") {
            val reason = playability?.optString("reason", "").orEmpty()
            val err = "${client.name}: ${reason.ifBlank { status.ifBlank { "unplayable" } }}"
            Log.w(TAG, "InnerTube ${client.name} playability for $videoId: $err")
            return emptyList<ResolvedVideo>() to err
        }

        val streaming = root.optJSONObject("streamingData")
        if (streaming == null) {
            val err = "${client.name}: нет потоков"
            Log.w(TAG, "InnerTube ${client.name} missing streamingData for $videoId")
            return emptyList<ResolvedVideo>() to err
        }
        val details = root.optJSONObject("videoDetails")
        val title = details?.optString("title").orEmpty().ifBlank { "YouTube $videoId" }
        val author = details?.optString("author").orEmpty().ifBlank { "YouTube" }
        val isLive = details?.optBoolean("isLive", false) == true

        val hlsUrl = streaming.optString("hlsManifestUrl", "")

        // Muxed MP4 formats (video+audio in one URL, e.g., itag 18)
        var muxedUrl: String? = null
        var muxedHeight = 0
        val muxedByHeight = linkedMapOf<Int, String>()
        val formats: JSONArray? = streaming.optJSONArray("formats")
        if (formats != null) {
            var bestHeight = -1
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url", "")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType", "")
                if (!mime.startsWith("video/mp4")) continue
                val h = f.optInt("height", 0)
                if (h in 144..1080) muxedByHeight[h] = url
                if (h >= bestHeight) {
                    bestHeight = h
                    muxedHeight = h
                    muxedUrl = url
                }
            }
        }

        // All adaptive MP4 videos by height (avc1 preferred per height) + best MP4 audio
        val adapAvcByHeight = linkedMapOf<Int, String>()
        val adapOtherByHeight = linkedMapOf<Int, String>()
        var bestAudioMp4Url: String? = null
        var bestAudioMp4Br = -1
        var bestAudioAnyUrl: String? = null
        var bestAudioAnyBr = -1

        val adaptive: JSONArray? = streaming.optJSONArray("adaptiveFormats")
        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val f = adaptive.optJSONObject(i) ?: continue
                val url = f.optString("url", "")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType", "")
                if (mime.startsWith("video/mp4")) {
                    val h = f.optInt("height", 0)
                    if (h in 144..1080) {
                        val isAvc = mime.contains("avc1", ignoreCase = true)
                        if (isAvc) {
                            adapAvcByHeight[h] = url
                        } else if (h !in adapOtherByHeight) {
                            adapOtherByHeight[h] = url
                        }
                    }
                } else if (mime.startsWith("audio/mp4")) {
                    val br = f.optInt("bitrate", 0)
                    if (br >= bestAudioMp4Br) {
                        bestAudioMp4Br = br
                        bestAudioMp4Url = url
                    }
                } else if (mime.startsWith("audio/")) {
                    val br = f.optInt("bitrate", 0)
                    if (br >= bestAudioAnyBr) {
                        bestAudioAnyBr = br
                        bestAudioAnyUrl = url
                    }
                }
            }
        }

        val adapAudioUrl = bestAudioMp4Url ?: bestAudioAnyUrl
        val allHeights = (adapAvcByHeight.keys + adapOtherByHeight.keys + muxedByHeight.keys).toSortedSet(reverseOrder())
        val qualities = buildList {
            for (h in allHeights) {
                val adapV = adapAvcByHeight[h] ?: adapOtherByHeight[h]
                val muxV = muxedByHeight[h]
                when {
                    adapV != null && adapAudioUrl != null -> {
                        add(YtQualityOption(h, "${h}p", adapV, adapAudioUrl, client.ua))
                    }
                    muxV != null -> {
                        add(YtQualityOption(h, "${h}p", muxV, null, client.ua))
                    }
                }
            }
        }

        val chosenOpt = if (qualities.isEmpty()) null else if (preferredHeight <= 0) {
            qualities.firstOrNull { it.height == 720 } ?: qualities.first()
        } else {
            qualities.firstOrNull { it.height == preferredHeight }
                ?: qualities.filter { it.height <= preferredHeight }.maxByOrNull { it.height }
                ?: qualities.last()
        }

        val chosenLabel = chosenOpt?.let {
            if (preferredHeight <= 0) "Авто (${it.label})" else it.label
        }.orEmpty()

        val adaptiveCandidate = chosenOpt?.takeIf { it.audioUrl != null }?.let {
            ResolvedVideo(
                title = title,
                author = author,
                streamUrl = it.streamUrl,
                originalUrl = originalUrl,
                isYouTube = true,
                userAgent = client.ua,
                audioUrl = it.audioUrl,
                qualities = qualities,
                qualityLabel = chosenLabel
            )
        }

        val muxedCandidate = muxedUrl?.let {
            val lbl = if (muxedHeight > 0) "${muxedHeight}p" else "MP4"
            ResolvedVideo(
                title = title,
                author = author,
                streamUrl = it,
                originalUrl = originalUrl,
                isYouTube = true,
                userAgent = client.ua,
                qualities = qualities,
                qualityLabel = lbl
            )
        }

        val hlsCandidate = hlsUrl.takeIf { it.isNotBlank() }?.let {
            ResolvedVideo(
                title = title,
                author = author,
                streamUrl = it,
                originalUrl = originalUrl,
                isYouTube = true,
                userAgent = client.ua,
                qualities = qualities,
                qualityLabel = "HLS"
            )
        }

        val candidates = if ((isLive || client.name == "IOS") && hlsCandidate != null) {
            listOfNotNull(hlsCandidate, muxedCandidate, adaptiveCandidate)
        } else {
            // VOD: prefer chosen quality (default Auto 720p), then muxed MP4, then HLS manifest
            listOfNotNull(adaptiveCandidate, muxedCandidate, hlsCandidate)
        }

        if (candidates.isEmpty()) {
            val err = "${client.name}: нет потоков"
            Log.w(TAG, "InnerTube ${client.name} had no playable streams for $videoId")
            return emptyList<ResolvedVideo>() to err
        }
        Log.i(TAG, "InnerTube ${client.name} resolved ${candidates.size} candidate(s), ${qualities.size} quality(s) for $videoId")
        return candidates to null
    }

    fun listLocalVideos(ctx: Context): List<Pair<String, String>> {
        val exts = setOf("mp4", "mkv", "webm", "ts", "mov", "m4v")
        val dirs = buildList {
            ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { add(it) }
            @Suppress("DEPRECATION")
            val pub = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "BimmerDesk")
            add(pub)
        }
        val out = linkedMapOf<String, Pair<String, String>>()
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.extension.lowercase() in exts) {
                    out[f.absolutePath] = f.nameWithoutExtension to f.absolutePath
                }
            }
        }
        return out.values.toList()
    }
}
