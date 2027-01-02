// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ResolvedVideo(
    val title: String,
    val author: String,
    val streamUrl: String,
    val originalUrl: String,
    val isYouTube: Boolean
)

object YouTubeResolver {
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

    fun resolve(rawInput: String, fallbackTitle: String? = null): ResolvedVideo? {
        val url = extractUrl(rawInput) ?: return null
        val videoId = extractYouTubeVideoId(url)
            ?: return ResolvedVideo(
                title = fallbackTitle?.takeIf { it.isNotBlank() }
                    ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "Stream" },
                author = url.substringAfter("://").substringBefore('/'),
                streamUrl = url,
                originalUrl = url,
                isYouTube = false
            )

        // Try iOS client first (returns direct HLS manifest), then ANDROID (muxed MP4), then TV embedded
        val clients = listOf(
            Triple("IOS", "19.29.1", "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X)"),
            Triple("ANDROID", "19.09.37", "com.google.android.youtube/19.09.37 (Linux; U; Android 14) gzip"),
            Triple("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", "Mozilla/5.0")
        )

        for ((clientName, clientVersion, ua) in clients) {
            try {
                val res = queryInnerTube(videoId, clientName, clientVersion, ua, url)
                if (res != null) return res
            } catch (_: Exception) {}
        }
        return null
    }

    private fun queryInnerTube(
        videoId: String,
        clientName: String,
        clientVersion: String,
        userAgent: String,
        originalUrl: String
    ): ResolvedVideo? {
        val endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        val clientObj = JSONObject()
            .put("clientName", clientName)
            .put("clientVersion", clientVersion)
            .put("hl", "ru")
            .put("gl", "RU")
        if (clientName == "IOS") {
            clientObj.put("deviceMake", "Apple")
            clientObj.put("deviceModel", "iPhone16,2")
            clientObj.put("osName", "iPhone")
            clientObj.put("osVersion", "17.5.1.21F90")
        } else if (clientName == "ANDROID") {
            clientObj.put("androidSdkVersion", 34)
        }

        val payload = JSONObject()
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put(
                "context",
                JSONObject()
                    .put("client", clientObj)
                    .put(
                        "thirdParty",
                        JSONObject().put("embedUrl", "https://www.youtube.com/")
                    )
            )

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 10000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", userAgent)
        }
        val body = try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(body)
        val streaming = root.optJSONObject("streamingData") ?: return null
        val details = root.optJSONObject("videoDetails")
        val title = details?.optString("title").orEmpty().ifBlank { "YouTube $videoId" }
        val author = details?.optString("author").orEmpty().ifBlank { "YouTube" }

        // 1. Prefer HLS manifest (great for ExoPlayer adaptive streaming & live streams)
        val hlsUrl = streaming.optString("hlsManifestUrl", "")
        if (hlsUrl.isNotBlank()) {
            return ResolvedVideo(title, author, hlsUrl, originalUrl, isYouTube = true)
        }

        // 2. Fallback to best muxed MP4 format with direct URL (audio + video in one stream)
        val formats: JSONArray? = streaming.optJSONArray("formats")
        if (formats != null) {
            var bestUrl: String? = null
            var bestHeight = -1
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url", "")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType", "")
                if (!mime.startsWith("video/mp4")) continue
                val h = f.optInt("height", 0)
                if (h >= bestHeight) {
                    bestHeight = h
                    bestUrl = url
                }
            }
            if (bestUrl != null) {
                return ResolvedVideo(title, author, bestUrl, originalUrl, isYouTube = true)
            }
        }
        return null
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
