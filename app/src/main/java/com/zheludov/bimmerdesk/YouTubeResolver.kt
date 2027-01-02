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
import java.security.SecureRandom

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
    private const val ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val VISITOR_TTL_MS = 12L * 3600L * 1000L
    private const val VISIONOS_UA =
        "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; US)"

    private val secureRandom = SecureRandom()

    @Volatile var lastError: String = ""
    @Volatile private var cachedVisitorData: String = ""
    @Volatile private var cachedVisitorAtMs: Long = 0L

    private data class YtClient(
        val name: String,
        val version: String,
        val idNum: String,
        val ua: String,
        val useVisitorData: Boolean = false,
        val sendGapisFormatVersion: Boolean = false,
        val extra: (JSONObject) -> Unit
    )

    private val urlRegex = Regex("""(https?|rtsp)://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val ytIdPatterns = listOf(
        Regex("""(?:youtube\.com/watch\?.*v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/live/|youtube\.com/embed/)([A-Za-z0-9_-]{11})""")
    )

    private fun randomId(len: Int): String {
        val sb = StringBuilder(len)
        repeat(len) {
            sb.append(ID_ALPHABET[secureRandom.nextInt(ID_ALPHABET.length)])
        }
        return sb.toString()
    }

    private fun appendCpn(url: String, cpn: String): String {
        if (cpn.isBlank() || !url.contains("googlevideo.com") || url.contains("cpn=")) return url
        return if (url.contains('?')) "$url&cpn=$cpn" else "$url?cpn=$cpn"
    }

    private fun visionOsClientJson(): JSONObject = JSONObject()
        .put("clientName", "VISIONOS")
        .put("clientVersion", "1.04")
        .put("clientScreen", "WATCH")
        .put("platform", "MOBILE")
        .put("deviceMake", "Apple")
        .put("deviceModel", "RealityDevice17,1")
        .put("osName", "visionOS")
        .put("osVersion", "26.6.0.23O770")
        .put("hl", "en")
        .put("gl", "US")
        .put("utcOffsetMinutes", 0)

    private fun getOrFetchVisitorData(forceRefresh: Boolean): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedVisitorData.isNotBlank() && now - cachedVisitorAtMs < VISITOR_TTL_MS) {
            return cachedVisitorData
        }
        return try {
            val payload = JSONObject()
                .put("context", JSONObject().put("client", visionOsClientJson()))
            val conn = (URL("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", VISIONOS_UA)
                setRequestProperty("X-Goog-Api-Format-Version", "2")
            }
            val body = try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    Log.w(TAG, "visitor_id HTTP ${conn.responseCode}")
                    return null
                }
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
            val vd = JSONObject(body)
                .optJSONObject("responseContext")
                ?.optString("visitorData", "")
                .orEmpty()
            if (vd.isNotBlank()) {
                cachedVisitorData = vd
                cachedVisitorAtMs = now
                vd
            } else null
        } catch (e: Exception) {
            Log.w(TAG, "visitor_id failed: ${e.message}")
            null
        }
    }

    private fun invalidateVisitorData() {
        cachedVisitorData = ""
        cachedVisitorAtMs = 0L
    }

    private fun probeStreamUrl(urlStr: String, userAgent: String): Int {
        val isHls = urlStr.lowercase().let {
            it.contains(".m3u8") || it.contains("/manifest/hls") || it.contains("format=m3u8")
        }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            if (!isHls) {
                setRequestProperty("Range", "bytes=0-1023")
            }
        }
        return try {
            val code = conn.responseCode
            try { conn.inputStream?.close() } catch (_: Exception) {}
            try { conn.errorStream?.close() } catch (_: Exception) {}
            code
        } catch (e: Exception) {
            Log.w(TAG, "probe failed: ${e.message}")
            -1
        } finally {
            conn.disconnect()
        }
    }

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
                name = "VISIONOS",
                version = "1.04",
                idNum = "101",
                ua = VISIONOS_UA,
                useVisitorData = true,
                sendGapisFormatVersion = true
            ) { c ->
                c.put("clientScreen", "WATCH")
                c.put("platform", "MOBILE")
                c.put("deviceMake", "Apple")
                c.put("deviceModel", "RealityDevice17,1")
                c.put("osName", "visionOS")
                c.put("osVersion", "26.6.0.23O770")
                c.put("hl", "en")
                c.put("gl", "US")
                c.put("utcOffsetMinutes", 0)
            },
            YtClient(
                name = "IOS",
                version = "21.26.4",
                idNum = "5",
                ua = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_7_2 like Mac OS X; en_US)",
                sendGapisFormatVersion = true
            ) { c ->
                c.put("deviceMake", "Apple")
                c.put("deviceModel", "iPhone16,2")
                c.put("osName", "iOS")
                c.put("osVersion", "18.7.2.22H124")
                c.put("hl", "en")
                c.put("gl", "US")
            },
            YtClient(
                name = "ANDROID_VR",
                version = "1.65.10",
                idNum = "28",
                ua = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ) { c ->
                c.put("deviceMake", "Oculus")
                c.put("deviceModel", "Quest 3")
                c.put("androidSdkVersion", 32)
                c.put("osName", "Android")
                c.put("osVersion", "12L")
                c.put("hl", "en")
                c.put("gl", "US")
            }
        )

        val fallbackCollected = mutableListOf<ResolvedVideo>()
        val errors = mutableListOf<String>()

        for (client in clients) {
            val maxAttempts = if (client.useVisitorData) 3 else 1
            for (attempt in 1..maxAttempts) {
                try {
                    val visitor = if (client.useVisitorData) {
                        getOrFetchVisitorData(forceRefresh = attempt > 1)
                    } else null
                    val (res, err) = queryInnerTube(videoId, client, url, preferredHeight, visitor)
                    if (res.isEmpty()) {
                        if (err != null) errors.add(err)
                        if (client.useVisitorData && attempt < maxAttempts) {
                            invalidateVisitorData()
                            continue
                        }
                        break
                    }

                    val passing = mutableListOf<ResolvedVideo>()
                    val failed = mutableListOf<ResolvedVideo>()
                    var saw403 = false
                    for (cand in res) {
                        val ua = cand.userAgent ?: client.ua
                        val vCode = probeStreamUrl(cand.streamUrl, ua)
                        val aCode = cand.audioUrl?.let { probeStreamUrl(it, ua) } ?: 206
                        val ok = (vCode == 200 || vCode == 206) && (aCode == 200 || aCode == 206)
                        Log.i(TAG, "probe ${client.name}#$attempt v=$vCode a=$aCode q=${cand.qualityLabel} ok=$ok")
                        if (ok) {
                            passing.add(cand)
                        } else {
                            if (vCode == 403 || aCode == 403) saw403 = true
                            failed.add(cand)
                        }
                        if (passing.isNotEmpty()) break
                    }

                    if (passing.isNotEmpty()) {
                        val ordered = (passing + failed + fallbackCollected)
                            .distinctBy { it.streamUrl to it.audioUrl }
                        val bestQualities = ordered.maxByOrNull { it.qualities.size }?.qualities.orEmpty()
                        return if (bestQualities.isNotEmpty()) {
                            ordered.map { if (it.qualities.isEmpty()) it.copy(qualities = bestQualities) else it }
                        } else ordered
                    }

                    fallbackCollected.addAll(res)
                    if (saw403) {
                        errors.add("${client.name}#$attempt: HTTP 403")
                        if (client.useVisitorData && attempt < maxAttempts) {
                            invalidateVisitorData()
                            continue
                        }
                    } else {
                        errors.add("${client.name}#$attempt: stream probe failed")
                    }
                    break
                } catch (e: Exception) {
                    val err = "${client.name}: ${e.javaClass.simpleName} ${e.message}"
                    errors.add(err)
                    Log.w(TAG, "InnerTube ${client.name} failed for $videoId: $err", e)
                    if (client.useVisitorData && attempt < maxAttempts) {
                        invalidateVisitorData()
                        continue
                    }
                    break
                }
            }
        }

        val deduped = fallbackCollected.distinctBy { it.streamUrl to it.audioUrl }
        if (deduped.isNotEmpty()) {
            Log.w(TAG, "No probe-passing YouTube candidate for $videoId (${errors.joinToString(" | ")}), returning ${deduped.size} fallback(s)")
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
        preferredHeight: Int = 0,
        visitorData: String? = null
    ): Pair<List<ResolvedVideo>, String?> {
        val cpn = randomId(16)
        val endpoint = if (client.useVisitorData) {
            "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false&t=${randomId(12)}&id=$videoId"
        } else {
            "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false"
        }

        val clientObj = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
        client.extra(clientObj)
        if (!visitorData.isNullOrBlank()) {
            clientObj.put("visitorData", visitorData)
        }

        val contextObj = JSONObject().put("client", clientObj)
        if (client.useVisitorData) {
            contextObj.put(
                "request",
                JSONObject()
                    .put("internalExperimentFlags", JSONArray())
                    .put("useSsl", true)
            )
            contextObj.put("user", JSONObject().put("lockedSafetyMode", false))
        }

        val payload = JSONObject()
            .put("videoId", videoId)
            .put("cpn", cpn)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("context", contextObj)

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", client.ua)
            if (client.sendGapisFormatVersion) {
                setRequestProperty("X-Goog-Api-Format-Version", "2")
            }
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
                val rawUrl = f.optString("url", "")
                if (rawUrl.isBlank()) continue
                val mime = f.optString("mimeType", "")
                if (!mime.startsWith("video/mp4")) continue
                val url = appendCpn(rawUrl, cpn)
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
                val rawUrl = f.optString("url", "")
                if (rawUrl.isBlank()) continue
                val url = appendCpn(rawUrl, cpn)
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
