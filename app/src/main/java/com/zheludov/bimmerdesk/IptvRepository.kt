// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class IptvChannel(
    val name: String,
    val group: String,
    val url: String,
    val logo: String = "",
    val userAgent: String = "",
    val referer: String = ""
)

object IptvRepository {
    private const val CACHE_FILE = "iptv_channels_cache.json"
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var cachedChannels: List<IptvChannel>? = null

    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")
    private val tvgNameRegex = Regex("""tvg-name="([^"]*)"""")

    fun getChannels(ctx: Context): List<IptvChannel> {
        cachedChannels?.let { return it }
        val file = File(ctx.filesDir, CACHE_FILE)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url", "")
                    if (url.isBlank()) continue
                    add(
                        IptvChannel(
                            name = o.optString("name", "Channel ${i + 1}"),
                            group = o.optString("group", S.t(ctx, "Общие", "General")),
                            url = url,
                            logo = o.optString("logo", ""),
                            userAgent = o.optString("ua", ""),
                            referer = o.optString("ref", "")
                        )
                    )
                }
            }
            cachedChannels = list
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveChannels(ctx: Context, channels: List<IptvChannel>) {
        cachedChannels = channels
        try {
            val arr = JSONArray()
            channels.forEach { ch ->
                arr.put(
                    JSONObject()
                        .put("name", ch.name)
                        .put("group", ch.group)
                        .put("url", ch.url)
                        .put("logo", ch.logo)
                        .put("ua", ch.userAgent)
                        .put("ref", ch.referer)
                )
            }
            File(ctx.filesDir, CACHE_FILE).writeText(arr.toString())
        } catch (_: Exception) {}
    }

    fun getGroups(ctx: Context): List<String> {
        val defaultGroup = S.t(ctx, "Общие", "General")
        return getChannels(ctx)
            .map { it.group.ifBlank { defaultGroup } }
            .distinct()
    }

    fun getChannelsByGroup(ctx: Context, group: String): List<IptvChannel> {
        val defaultGroup = S.t(ctx, "Общие", "General")
        return getChannels(ctx).filter { it.group.ifBlank { defaultGroup } == group }
    }

    fun addPlaylistUrl(ctx: Context, name: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val cleanName = name.trim().ifBlank { "IPTV" }
        val cur = Prefs.getIptvPlaylistUrls(ctx).filterNot { it.second == cleanUrl }
        Prefs.setIptvPlaylistUrls(ctx, cur + (cleanName to cleanUrl))
    }

    fun removePlaylistUrl(ctx: Context, url: String) {
        Prefs.setIptvPlaylistUrls(ctx, Prefs.getIptvPlaylistUrls(ctx).filterNot { it.second == url })
    }

    fun clearAll(ctx: Context) {
        Prefs.setIptvPlaylistUrls(ctx, emptyList())
        saveChannels(ctx, emptyList())
    }

    fun addDemoChannels(ctx: Context): Int {
        val grp = S.t(ctx, "Тестовые потоки (HLS)", "Test Streams (HLS)")
        val demos = listOf(
            IptvChannel("Big Buck Bunny (HD HLS)", grp, "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
            IptvChannel("Tears of Steel (HD HLS)", grp, "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8"),
            IptvChannel("Apple BipBop (HLS)", grp, "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8"),
            IptvChannel("Akamai Live Test (HLS Live)", grp, "https://cph-p2p-msl.akamaized.net/hls/live/2000341/test/master.m3u8")
        )
        val merged = (demos + getChannels(ctx).filterNot { ch ->
            demos.any { it.url == ch.url } || ch.url.contains("bitdash-a.akamaihd.net")
        })
        saveChannels(ctx, merged)
        return merged.size
    }

    fun importRawM3u(ctx: Context, rawText: String, sourceName: String): Int {
        val defaultGroup = sourceName.trim().ifBlank { S.t(ctx, "Общие", "General") }
        val parsed = parseM3u(rawText, defaultGroup)
        if (parsed.isEmpty()) return 0
        val merged = (getChannels(ctx).filterNot { existing -> parsed.any { it.url == existing.url } } + parsed)
        saveChannels(ctx, merged)
        return parsed.size
    }

    fun refreshPlaylists(ctx: Context, onDone: (Int, String?) -> Unit) {
        val appCtx = ctx.applicationContext
        val playlists = Prefs.getIptvPlaylistUrls(appCtx)
        if (playlists.isEmpty()) {
            onDone(getChannels(appCtx).size, S.t(appCtx, "Нет сохранённых плейлистов M3U", "No saved M3U playlists"))
            return
        }
        executor.execute {
            val all = mutableListOf<IptvChannel>()
            var lastErr: String? = null
            for ((plName, plUrl) in playlists) {
                try {
                    val body = httpGetText(plUrl)
                    if (body.isNullOrBlank()) {
                        lastErr = S.t(appCtx, "Пустой ответ от $plName", "Empty response from $plName")
                        continue
                    }
                    all.addAll(parseM3u(body, plName))
                } catch (e: Exception) {
                    lastErr = "${plName}: ${e.message}"
                }
            }
            if (all.isNotEmpty()) {
                val deduped = all.distinctBy { it.url }
                saveChannels(appCtx, deduped)
                onDone(deduped.size, null)
            } else {
                onDone(getChannels(appCtx).size, lastErr ?: S.t(appCtx, "Каналы не найдены", "No channels found"))
            }
        }
    }

    fun parseM3u(content: String, fallbackGroup: String): List<IptvChannel> {
        val out = mutableListOf<IptvChannel>()
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var pendingName = ""
        var pendingGroup = fallbackGroup
        var pendingLogo = ""
        var pendingUa = ""
        var pendingRef = ""

        for (line in lines) {
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val g = groupRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
                    pendingGroup = if (!g.isNullOrBlank()) g else fallbackGroup
                    pendingLogo = logoRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val commaIdx = line.lastIndexOf(',')
                    val titleAfterComma = if (commaIdx >= 0 && commaIdx + 1 < line.length) {
                        line.substring(commaIdx + 1).trim()
                    } else ""
                    pendingName = titleAfterComma.ifBlank {
                        tvgNameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    }
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val g = line.substringAfter(':').trim()
                    if (g.isNotBlank()) pendingGroup = g
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(':').trim()
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            pendingUa = opt.substringAfter('=').trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ->
                            pendingRef = opt.substringAfter('=').trim()
                    }
                }
                line.startsWith("#") -> continue
                line.startsWith("http://", ignoreCase = true) ||
                    line.startsWith("https://", ignoreCase = true) ||
                    line.startsWith("rtsp://", ignoreCase = true) ||
                    line.startsWith("rtmp://", ignoreCase = true) -> {
                    var streamUrl = line
                    var chUa = pendingUa
                    var chRef = pendingRef
                    val pipeIdx = line.indexOf('|')
                    if (pipeIdx > 0) {
                        streamUrl = line.substring(0, pipeIdx).trim()
                        val paramsStr = line.substring(pipeIdx + 1)
                        paramsStr.split('&').forEach { kv ->
                            val eq = kv.indexOf('=')
                            if (eq > 0) {
                                val k = kv.substring(0, eq).trim().lowercase()
                                val rawVal = kv.substring(eq + 1).trim()
                                val decoded = try {
                                    java.net.URLDecoder.decode(rawVal, "UTF-8")
                                } catch (_: Exception) {
                                    rawVal
                                }
                                when (k) {
                                    "user-agent" -> if (decoded.isNotBlank()) chUa = decoded
                                    "referer", "referrer" -> if (decoded.isNotBlank()) chRef = decoded
                                }
                            }
                        }
                    }
                    if (streamUrl.isNotBlank()) {
                        val name = pendingName.ifBlank {
                            streamUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Channel ${out.size + 1}" }
                        }
                        out.add(
                            IptvChannel(
                                name = name,
                                group = pendingGroup,
                                url = streamUrl,
                                logo = pendingLogo,
                                userAgent = chUa,
                                referer = chRef
                            )
                        )
                    }
                    pendingName = ""
                    pendingGroup = fallbackGroup
                    pendingLogo = ""
                    pendingUa = ""
                    pendingRef = ""
                }
            }
        }
        return out
    }

    private fun httpGetText(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BimmerDesk-IPTV/1.0")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }
}
