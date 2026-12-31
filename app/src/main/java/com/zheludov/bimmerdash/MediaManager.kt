// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdash

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent

data class MediaCustomCmd(
    val action: String,
    val name: String,
    val extras: Bundle?
)

data class MediaState(
    val title: String,
    val artist: String,
    val sourceName: String,
    val packageName: String,
    val art: Bitmap?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val lastUpdateElapsedMs: Long,
    val customActions: List<MediaCustomCmd>,
    val hasActiveSession: Boolean
)

data class MusicAppInfo(
    val name: String,
    val packageName: String,
    val serviceName: String?
)

object MediaManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()

    @Volatile private var appContext: Context? = null
    @Volatile private var activeController: MediaController? = null
    @Volatile private var allControllers: List<MediaController> = emptyList()
    @Volatile private var state: MediaState = emptyState()
    @Volatile private var initialized = false
    private var activeBrowser: MediaBrowser? = null

    private fun emptyState() = MediaState(
        title = "",
        artist = "",
        sourceName = "",
        packageName = "",
        art = null,
        isPlaying = false,
        positionMs = 0L,
        durationMs = 0L,
        playbackSpeed = 1f,
        lastUpdateElapsedMs = SystemClock.elapsedRealtime(),
        customActions = emptyList(),
        hasActiveSession = false
    )

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    private fun notifyListeners() {
        synchronized(listeners) { listeners.toList() }.forEach { it.invoke() }
    }

    fun hasNotificationAccess(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(ctx.packageName)
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindControllers(controllers ?: emptyList())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            activeController?.let { updateFromController(it) }
        }
        override fun onPlaybackStateChanged(pbState: PlaybackState?) {
            activeController?.let { updateFromController(it) }
        }
        override fun onSessionDestroyed() {
            state = emptyState()
            notifyListeners()
        }
    }

    fun init(ctx: Context) {
        val appCtx = ctx.applicationContext
        appContext = appCtx
        if (!hasNotificationAccess(appCtx)) return
        val mgr = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val cn = ComponentName(appCtx, MediaNotificationService::class.java)
        try {
            if (!initialized) {
                mgr.addOnActiveSessionsChangedListener(sessionsListener, cn, mainHandler)
                initialized = true
            }
            bindControllers(mgr.getActiveSessions(cn))
        } catch (_: SecurityException) {
        } catch (_: Exception) {}
    }

    fun refreshSessions(ctx: Context) {
        val appCtx = ctx.applicationContext
        appContext = appCtx
        if (!hasNotificationAccess(appCtx)) return
        if (!initialized) {
            init(appCtx)
            return
        }
        val mgr = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val cn = ComponentName(appCtx, MediaNotificationService::class.java)
        try {
            bindControllers(mgr.getActiveSessions(cn))
        } catch (_: Exception) {}
    }

    private fun bindControllers(controllers: List<MediaController>) {
        allControllers = controllers
        val ctx = appContext
        if (ctx != null) {
            // Запоминаем любое медиаприложение, которое когда-либо открывало сессию (включая Record UP)
            controllers.forEach { c ->
                val pkg = c.packageName ?: return@forEach
                if (pkg.isNotBlank() && pkg != ctx.packageName) {
                    Prefs.rememberMediaApp(ctx, pkg, resolveAppLabel(ctx, pkg))
                }
            }
        }

        val chosen = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull { it.metadata != null }
            ?: controllers.firstOrNull()

        if (activeController?.sessionToken != chosen?.sessionToken) {
            try { activeController?.unregisterCallback(controllerCallback) } catch (_: Exception) {}
            activeController = chosen
            if (chosen != null) {
                try { chosen.registerCallback(controllerCallback, mainHandler) } catch (_: Exception) {}
            }
        }
        if (chosen != null) {
            updateFromController(chosen)
        } else {
            state = emptyState()
            notifyListeners()
        }
    }

    private fun updateFromController(ctrl: MediaController) {
        val ctx = appContext
        val meta = ctrl.metadata
        val pb = ctrl.playbackState
        val pkg = ctrl.packageName ?: ""
        val appLabel = if (ctx != null) resolveAppLabel(ctx, pkg) else prettyFallbackName(pkg)

        if (ctx != null && pkg.isNotBlank() && pkg != ctx.packageName) {
            Prefs.rememberMediaApp(ctx, pkg, appLabel)
        }

        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        val dur = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val rawArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val art = rawArt?.let { downscaleArt(it) }

        val playing = pb?.state == PlaybackState.STATE_PLAYING || pb?.state == PlaybackState.STATE_BUFFERING
        val pos = pb?.position ?: 0L
        val speed = (pb?.playbackSpeed ?: 1f).let { if (it <= 0f) 1f else it }
        val upd = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

        val customs = pb?.customActions?.mapNotNull { ca ->
            val label = ca.name?.toString()?.trim()
            if (label.isNullOrBlank()) null else MediaCustomCmd(ca.action, label, ca.extras)
        } ?: emptyList()

        state = MediaState(
            title = title,
            artist = artist,
            sourceName = appLabel,
            packageName = pkg,
            art = art,
            isPlaying = playing,
            positionMs = pos.coerceAtLeast(0L),
            durationMs = dur.coerceAtLeast(0L),
            playbackSpeed = speed,
            lastUpdateElapsedMs = upd,
            customActions = customs,
            hasActiveSession = true
        )
        notifyListeners()
    }

    private fun downscaleArt(src: Bitmap): Bitmap {
        val maxDim = 420
        if (src.width <= maxDim && src.height <= maxDim) return src
        val ratio = minOf(maxDim.toFloat() / src.width, maxDim.toFloat() / src.height)
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(src, w, h, true)
        } catch (_: Exception) {
            src
        }
    }

    fun getState(ctx: Context): MediaState {
        val s = state
        if (s.hasActiveSession) {
            return if (s.title.isBlank()) {
                s.copy(title = S.t(ctx, "Без названия", "Untitled"))
            } else s
        }
        if (Prefs.isDemoMode(ctx)) {
            val demoDur = 243_000L
            val demoPos = (SystemClock.elapsedRealtime() % demoDur)
            return MediaState(
                title = "Midnight City",
                artist = "M83",
                sourceName = "Demo Audio",
                packageName = "",
                art = null,
                isPlaying = true,
                positionMs = demoPos,
                durationMs = demoDur,
                playbackSpeed = 1f,
                lastUpdateElapsedMs = SystemClock.elapsedRealtime(),
                customActions = listOf(MediaCustomCmd("demo_like", S.t(ctx, "Нравится", "Like"), null)),
                hasActiveSession = false
            )
        }
        return s.copy(
            title = S.t(ctx, "Нет воспроизведения", "Nothing Playing"),
            artist = S.t(ctx, "Запустите медиаприложение", "Open a media app")
        )
    }

    fun getCurrentPositionMs(s: MediaState): Long {
        if (!s.isPlaying) return s.positionMs
        val delta = (SystemClock.elapsedRealtime() - s.lastUpdateElapsedMs).coerceAtLeast(0L)
        val calc = s.positionMs + (delta * s.playbackSpeed).toLong()
        return if (s.durationMs > 0L) calc.coerceIn(0L, s.durationMs) else calc
    }

    fun playPause() {
        val ctrl = activeController ?: return
        val tc = ctrl.transportControls
        if (state.isPlaying) tc.pause() else tc.play()
    }

    fun next() {
        activeController?.transportControls?.skipToNext()
    }

    fun previous() {
        activeController?.transportControls?.skipToPrevious()
    }

    fun seekBy(deltaMs: Long): Boolean {
        val ctrl = activeController ?: return false
        val cur = getCurrentPositionMs(state)
        val target = (cur + deltaMs).let {
            if (state.durationMs > 0L) it.coerceIn(0L, state.durationMs) else it.coerceAtLeast(0L)
        }
        ctrl.transportControls.seekTo(target)
        return true
    }

    fun executeCustomAction(cmd: MediaCustomCmd): Boolean {
        val ctrl = activeController ?: return false
        return try {
            ctrl.transportControls.sendCustomAction(cmd.action, cmd.extras)
            true
        } catch (_: Exception) {
            false
        }
    }

    // Реальный динамический список установленных/использованных медиаприложений (никакого хардкода)
    fun getAvailablePlayers(ctx: Context): List<MusicAppInfo> {
        val pm = ctx.packageManager
        val found = linkedMapOf<String, MusicAppInfo>()

        // 1. Активные прямо сейчас MediaSession
        allControllers.forEach { ctrl ->
            val pkg = ctrl.packageName ?: return@forEach
            if (pkg != ctx.packageName && pkg.isNotBlank()) {
                found[pkg] = MusicAppInfo(resolveAppLabel(ctx, pkg), pkg, null)
            }
        }

        // 2. Автозапомненные из прошлых сессий (подхватывает Record UP и любые другие плееры)
        Prefs.getRememberedMediaApps(ctx).forEach { (pkg, savedName) ->
            if (pkg != ctx.packageName && pkg !in found) {
                found[pkg] = MusicAppInfo(savedName, pkg, null)
            }
        }

        // 3. Приложения с MediaBrowserService (совместимые с Android Auto)
        val browserServices = try {
            pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService"), 0)
        } catch (_: Exception) { emptyList() }
        for (ri in browserServices) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            if (pkg == ctx.packageName) continue
            val label = try {
                ri.loadLabel(pm).toString().takeIf { it.isNotBlank() && it != pkg }
            } catch (_: Exception) { null } ?: resolveAppLabel(ctx, pkg)
            val prev = found[pkg]
            found[pkg] = MusicAppInfo(prev?.name ?: label, pkg, ri.serviceInfo.name)
        }

        // 4. Приложения с категорией APP_MUSIC
        val musicApps = try {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
            pm.queryIntentActivities(i, 0)
        } catch (_: Exception) { emptyList() }
        for (ri in musicApps) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName || pkg in found) continue
            val label = try {
                ri.loadLabel(pm).toString().takeIf { it.isNotBlank() && it != pkg }
            } catch (_: Exception) { null } ?: resolveAppLabel(ctx, pkg)
            found[pkg] = MusicAppInfo(label, pkg, null)
        }

        // 5. Приложения, слушающие аппаратные кнопки MEDIA_BUTTON (часто так работает Record UP и радио-плееры)
        val buttonReceivers = try {
            pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
        } catch (_: Exception) { emptyList() }
        for (ri in buttonReceivers) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName || pkg in found) continue
            if (pkg.startsWith("com.android.") || pkg.startsWith("com.google.android.gms")) continue
            val label = resolveAppLabel(ctx, pkg)
            found[pkg] = MusicAppInfo(label, pkg, null)
        }

        val activePkg = state.packageName
        return found.values.sortedWith(
            compareByDescending<MusicAppInfo> { it.packageName == activePkg }
                .thenByDescending { it.serviceName != null }
                .thenBy { it.name.lowercase() }
        )
    }

    // Короткая динамическая строка из первых 3 реально найденных приложений для подзаголовка меню
    fun getPlayersPreviewText(ctx: Context): String {
        val players = getAvailablePlayers(ctx).map { it.name }.distinct().take(3)
        return if (players.isNotEmpty()) {
            players.joinToString(" • ")
        } else {
            S.t(ctx, "Выбор установленного плеера", "Select an installed player")
        }
    }

    fun switchToPlayer(ctx: Context, app: MusicAppInfo) {
        val existing = allControllers.firstOrNull { it.packageName == app.packageName }
        if (existing != null) {
            existing.transportControls.play()
            return
        }

        val appCtx = ctx.applicationContext
        if (app.serviceName != null) {
            mainHandler.post {
                try { activeBrowser?.disconnect() } catch (_: Exception) {}
                val cn = ComponentName(app.packageName, app.serviceName)
                var browserRef: MediaBrowser? = null
                val cb = object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        val b = browserRef ?: return
                        try {
                            val ctrl = MediaController(appCtx, b.sessionToken)
                            ctrl.transportControls.play()
                        } catch (_: Exception) {}
                        mainHandler.postDelayed({
                            try { b.disconnect() } catch (_: Exception) {}
                            refreshSessions(appCtx)
                        }, 1800L)
                    }
                    override fun onConnectionFailed() {
                        sendMediaButtonPlay(appCtx, app.packageName)
                    }
                }
                browserRef = MediaBrowser(appCtx, cn, cb, null)
                activeBrowser = browserRef
                try { browserRef.connect() } catch (_: Exception) { sendMediaButtonPlay(appCtx, app.packageName) }
            }
        } else {
            sendMediaButtonPlay(appCtx, app.packageName)
        }
    }

    private fun sendMediaButtonPlay(ctx: Context, pkg: String) {
        try {
            val down = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                setPackage(pkg)
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
            val up = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                setPackage(pkg)
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
            ctx.sendBroadcast(down)
            ctx.sendBroadcast(up)
        } catch (_: Exception) {}
    }

    private fun resolveAppLabel(ctx: Context, pkg: String): String {
        if (pkg.isBlank()) return ""
        try {
            val pm = ctx.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            val lbl = pm.getApplicationLabel(ai).toString().trim()
            if (lbl.isNotBlank() && lbl != pkg) return lbl
        } catch (_: Exception) {}
        return prettyFallbackName(pkg)
    }

    private fun prettyFallbackName(pkg: String): String = when {
        pkg.isBlank() -> ""
        else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
}