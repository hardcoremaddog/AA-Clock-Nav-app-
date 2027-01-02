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
    val referer: String = "",
    val playlistName: String = ""
)

object IptvRepository {
    const val DEMO_PLAYLIST_NAME = "Demo HLS"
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
                            referer = o.optString("ref", ""),
                            playlistName = o.optString("pl", "")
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

    fun getActiveChannels(ctx: Context): List<IptvChannel> {
        val all = getChannels(ctx)
        val active = Prefs.getActiveIptvPlaylist(ctx)
        if (active.isBlank()) return all
        val filtered = all.filter { it.playlistName == active }
        return if (filtered.isNotEmpty()) filtered else all
    }

    fun getFavoriteChannels(ctx: Context): List<IptvChannel> {
        val favs = Prefs.getFavoriteIptvUrls(ctx)
        if (favs.isEmpty()) return emptyList()
        return getChannels(ctx).filter { it.url in favs }
    }

    fun getRecentChannels(ctx: Context): List<IptvChannel> {
        val recentUrls = Prefs.getRecentIptvUrls(ctx)
        if (recentUrls.isEmpty()) return emptyList()
        val byUrl = getChannels(ctx).associateBy { it.url }
        return recentUrls.mapNotNull { byUrl[it] }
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
                        .put("pl", ch.playlistName)
                )
            }
            File(ctx.filesDir, CACHE_FILE).writeText(arr.toString())
        } catch (_: Exception) {}
    }

    fun getGroups(ctx: Context): List<String> {
        val defaultGroup = S.t(ctx, "Общие", "General")
        return getActiveChannels(ctx)
            .map { it.group.ifBlank { defaultGroup } }
            .distinct()
    }

    fun getChannelsByGroup(ctx: Context, group: String): List<IptvChannel> {
        val defaultGroup = S.t(ctx, "Общие", "General")
        return getActiveChannels(ctx).filter { it.group.ifBlank { defaultGroup } == group }
    }

    fun getPlaylistNames(ctx: Context): List<String> {
        val fromUrls = Prefs.getIptvPlaylistUrls(ctx).map { it.first }
        val fromCache = getChannels(ctx).map { it.playlistName }.filter { it.isNotBlank() }
        return (fromUrls + fromCache).distinct()
    }

    fun getPlaylistStats(ctx: Context): List<Triple<String, String, Int>> {
        val all = getChannels(ctx)
        return Prefs.getIptvPlaylistUrls(ctx).map { (name, url) ->
            Triple(name, url, all.count { it.playlistName == name })
        }
    }

    fun addPlaylistUrl(ctx: Context, name: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val cleanName = name.trim().ifBlank { "IPTV" }
        val cur = Prefs.getIptvPlaylistUrls(ctx).filterNot { it.second == cleanUrl }
        Prefs.setIptvPlaylistUrls(ctx, cur + (cleanName to cleanUrl))
    }

    fun renamePlaylist(ctx: Context, url: String, newName: String) {
        val clean = newName.trim()
        if (clean.isBlank()) return
        val urls = Prefs.getIptvPlaylistUrls(ctx)
        val oldName = urls.firstOrNull { it.second == url }?.first ?: return
        Prefs.setIptvPlaylistUrls(ctx, urls.map { (n, u) -> if (u == url) clean to u else n to u })
        val updated = getChannels(ctx).map { ch ->
            if (ch.playlistName == oldName) ch.copy(playlistName = clean) else ch
        }
        saveChannels(ctx, updated)
        if (Prefs.getActiveIptvPlaylist(ctx) == oldName) {
            Prefs.setActiveIptvPlaylist(ctx, clean)
        }
    }

    fun deletePlaylist(ctx: Context, url: String) {
        val urls = Prefs.getIptvPlaylistUrls(ctx)
        val oldName = urls.firstOrNull { it.second == url }?.first
        Prefs.setIptvPlaylistUrls(ctx, urls.filterNot { it.second == url })
        if (!oldName.isNullOrBlank()) {
            val remaining = getChannels(ctx).filterNot { it.playlistName == oldName }
            saveChannels(ctx, remaining)
            if (Prefs.getActiveIptvPlaylist(ctx) == oldName) {
                Prefs.setActiveIptvPlaylist(ctx, "")
            }
        }
    }

    fun removePlaylistUrl(ctx: Context, url: String) = deletePlaylist(ctx, url)

    fun clearAll(ctx: Context) {
        Prefs.setIptvPlaylistUrls(ctx, emptyList())
        Prefs.setActiveIptvPlaylist(ctx, "")
        saveChannels(ctx, emptyList())
    }

    fun addDemoChannels(ctx: Context): Int {
        val grp = S.t(ctx, "Тестовые потоки (HLS)", "Test Streams (HLS)")
        val demos = listOf(
            IptvChannel("Big Buck Bunny (HD HLS)", grp, "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", playlistName = DEMO_PLAYLIST_NAME),
            IptvChannel("Tears of Steel (HD HLS)", grp, "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8", playlistName = DEMO_PLAYLIST_NAME),
            IptvChannel("Apple BipBop (HLS)", grp, "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8", playlistName = DEMO_PLAYLIST_NAME),
            IptvChannel("Akamai Live Test (HLS Live)", grp, "https://cph-p2p-msl.akamaized.net/hls/live/2000341/test/master.m3u8", playlistName = DEMO_PLAYLIST_NAME)
        )
        val merged = (demos + getChannels(ctx).filterNot { ch ->
            demos.any { it.url == ch.url } || ch.url.contains("bitdash-a.akamaihd.net")
        })
        saveChannels(ctx, merged)
        return merged.size
    }

    fun importRawM3u(ctx: Context, rawText: String, sourceName: String): Int {
        val defaultGroup = sourceName.trim().ifBlank { S.t(ctx, "Общие", "General") }
        val parsed = parseM3u(rawText, defaultGroup, playlistName = defaultGroup)
        if (parsed.isEmpty()) return 0
        val merged = (getChannels(ctx).filterNot { existing -> parsed.any { it.url == existing.url } } + parsed)
        saveChannels(ctx, merged)
        return parsed.size
    }

    fun refreshSinglePlaylist(ctx: Context, name: String, url: String, onDone: (Int, String?) -> Unit) {
        val appCtx = ctx.applicationContext
        executor.execute {
            try {
                val body = httpGetText(url)
                if (body.isNullOrBlank()) {
                    onDone(0, S.t(appCtx, "Пустой ответ от $name", "Empty response from $name"))
                    return@execute
                }
                val parsed = parseM3u(body, name, playlistName = name).distinctBy { it.url }
                if (parsed.isEmpty()) {
                    onDone(0, S.t(appCtx, "Каналы не найдены в $name", "No channels found in $name"))
                    return@execute
                }
                val kept = getChannels(appCtx).filterNot { it.playlistName == name }
                val merged = (kept + parsed).distinctBy { it.url }
                saveChannels(appCtx, merged)
                onDone(parsed.size, null)
            } catch (e: Exception) {
                onDone(0, "$name: ${e.message}")
            }
        }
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
                    all.addAll(parseM3u(body, plName, playlistName = plName))
                } catch (e: Exception) {
                    lastErr = "${plName}: ${e.message}"
                }
            }
            if (all.isNotEmpty()) {
                val existingDemos = getChannels(appCtx).filter { it.playlistName == DEMO_PLAYLIST_NAME }
                val deduped = (all + existingDemos).distinctBy { it.url }
                saveChannels(appCtx, deduped)
                onDone(deduped.size, null)
            } else {
                onDone(getChannels(appCtx).size, lastErr ?: S.t(appCtx, "Каналы не найдены", "No channels found"))
            }
        }
    }

    fun parseM3u(content: String, fallbackGroup: String, playlistName: String = fallbackGroup): List<IptvChannel> {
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
                                referer = chRef,
                                playlistName = playlistName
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
