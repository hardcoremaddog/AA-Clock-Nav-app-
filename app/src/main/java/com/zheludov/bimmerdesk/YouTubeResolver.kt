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

data class ResolvedVideo(
    val title: String,
    val author: String,
    val streamUrl: String,
    val originalUrl: String,
    val isYouTube: Boolean,
    val userAgent: String? = null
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

    fun resolve(rawInput: String, fallbackTitle: String? = null): ResolvedVideo? {
        lastError = ""
        val url = extractUrl(rawInput)
        if (url == null) {
            lastError = "ссылка не найдена"
            return null
        }
        val videoId = extractYouTubeVideoId(url)
            ?: return ResolvedVideo(
                title = fallbackTitle?.takeIf { it.isNotBlank() }
                    ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "Stream" },
                author = url.substringAfter("://").substringBefore('/'),
                streamUrl = url,
                originalUrl = url,
                isYouTube = false
            )

        val clients = listOf(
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
                name = "ANDROID_VR",
                version = "1.60.19",
                idNum = "28",
                ua = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ) { c ->
                c.put("deviceMake", "Oculus")
                c.put("deviceModel", "Quest 3")
                c.put("androidSdkVersion", 32)
                c.put("osName", "Android")
                c.put("osVersion", "12L")
            },
            YtClient(
                name = "ANDROID",
                version = "19.44.38",
                idNum = "3",
                ua = "com.google.android.youtube/19.44.38 (Linux; U; Android 14) gzip"
            ) { c ->
                c.put("androidSdkVersion", 34)
                c.put("osName", "Android")
                c.put("osVersion", "14")
            }
        )

        for (client in clients) {
            try {
                val res = queryInnerTube(videoId, client, url)
                if (res != null) return res
            } catch (e: Exception) {
                lastError = "${client.name}: ${e.javaClass.simpleName} ${e.message}"
                Log.w(TAG, "InnerTube ${client.name} failed for $videoId: $lastError", e)
            }
        }
        return null
    }

    private fun queryInnerTube(
        videoId: String,
        client: YtClient,
        originalUrl: String
    ): ResolvedVideo? {
        val endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        val clientObj = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
            .put("hl", "ru")
            .put("gl", "RU")
        client.extra(clientObj)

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
                lastError = "${client.name} HTTP $code"
                Log.w(TAG, "InnerTube ${client.name} HTTP $code for $videoId")
                return null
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
            lastError = "${client.name}: ${reason.ifBlank { status.ifBlank { "unplayable" } }}"
            Log.w(TAG, "InnerTube ${client.name} playability for $videoId: $lastError")
            return null
        }

        val streaming = root.optJSONObject("streamingData")
        if (streaming == null) {
            lastError = "${client.name}: нет потоков"
            Log.w(TAG, "InnerTube ${client.name} missing streamingData for $videoId")
            return null
        }
        val details = root.optJSONObject("videoDetails")
        val title = details?.optString("title").orEmpty().ifBlank { "YouTube $videoId" }
        val author = details?.optString("author").orEmpty().ifBlank { "YouTube" }

        // 1. Prefer HLS manifest (great for ExoPlayer adaptive streaming & live streams)
        val hlsUrl = streaming.optString("hlsManifestUrl", "")
        if (hlsUrl.isNotBlank()) {
            return ResolvedVideo(title, author, hlsUrl, originalUrl, isYouTube = true, userAgent = client.ua)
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
                return ResolvedVideo(title, author, bestUrl, originalUrl, isYouTube = true, userAgent = client.ua)
            }
        }
        lastError = "${client.name}: нет потоков"
        Log.w(TAG, "InnerTube ${client.name} had no HLS or muxed MP4 for $videoId")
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
