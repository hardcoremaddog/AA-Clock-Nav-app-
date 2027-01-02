// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.Toggle
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

class ClockCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = DashSession()
}

class DashSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                ObdManager.disconnect()
            }
        })
        ObdManager.boostAlertBar = (Prefs.getBoostMaxBar(carContext) * 0.8).coerceAtLeast(0.6)
        MediaManager.init(carContext)
        WeatherManager.refreshIfNeeded(carContext)
        ObdManager.syncDemoState(carContext)
        if (!Prefs.isDemoMode(carContext) && Prefs.isAutoConnect(carContext) && Prefs.getAdapterAddress(carContext).isNotBlank()) {
            ObdManager.connect(carContext)
        }
        return DashScreen(carContext)
    }
}

class DashScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    private val renderer = DashRenderer(carContext)
    private val compositor = GlSurfaceCompositor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val drawLock = Any()

    @Volatile private var surface: Surface? = null
    @Volatile private var surfW = 0
    @Volatile private var surfH = 0
    @Volatile private var lastKnownPlaying: Boolean? = null
    @Volatile private var lastShowPlayerControls: Boolean? = null
    @Volatile private var lastDashMode: DashMode? = null
    @Volatile private var lastVideoPlaying: Boolean? = null
    @Volatile private var lastDragState: DragRaceManager.DragState? = null
    @Volatile private var lastSourceKind: VideoEngine.MediaSourceKind? = null
    @Volatile private var lastHasQualities: Boolean? = null
    @Volatile private var lastCurrentFav: Boolean? = null
    private var setupLaunched = false
    private val visibleArea = Rect()

    private fun computeShowMediaStrip(): Boolean {
        val media = MediaManager.getState(carContext)
        return Prefs.isShowPlayer(carContext) || media.isPlaying || media.title.isNotBlank()
    }

    private fun syncActionStripIfNeeded() {
        val mode = Prefs.getDashMode(carContext)
        val playing = MediaManager.getState(carContext).isPlaying
        val videoPlaying = VideoEngine.isPlaying
        val showControls = computeShowMediaStrip()
        val dragState = DragRaceManager.state
        val kind = VideoEngine.currentSourceKind
        val hasQ = VideoEngine.availableQualities.size > 1
        val curFav = kind == VideoEngine.MediaSourceKind.IPTV && Prefs.isFavoriteIptv(carContext, VideoEngine.currentUrl)
        if (lastDashMode != mode ||
            lastKnownPlaying != playing ||
            lastVideoPlaying != videoPlaying ||
            lastShowPlayerControls != showControls ||
            lastSourceKind != kind ||
            lastHasQualities != hasQ ||
            lastCurrentFav != curFav ||
            (mode == DashMode.SPORT_DRAG && lastDragState != dragState)
        ) {
            lastDashMode = mode
            lastKnownPlaying = playing
            lastVideoPlaying = videoPlaying
            lastShowPlayerControls = showControls
            lastDragState = dragState
            lastSourceKind = kind
            lastHasQualities = hasQ
            lastCurrentFav = curFav
            invalidate()
        }
    }

    private val onRedraw: () -> Unit = {
        mainHandler.post {
            syncActionStripIfNeeded()
            drawNow()
        }
    }
    private val onMediaChange: () -> Unit = {
        mainHandler.post {
            syncActionStripIfNeeded()
            drawNow()
        }
    }
    private val onVideoChange: () -> Unit = {
        mainHandler.post {
            syncActionStripIfNeeded()
            drawNow()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            WeatherManager.refreshIfNeeded(carContext)
            syncActionStripIfNeeded()
            drawNow()
            val mode = Prefs.getDashMode(carContext)
            val videoBusy = mode == DashMode.VIDEO &&
                (VideoEngine.isPlaying || VideoEngine.isBuffering || System.currentTimeMillis() < VideoEngine.bannerUntilMs)
            val delay = when {
                mode == DashMode.SPORT_DRAG || mode == DashMode.DYNO || DragRaceManager.isArmedOrRunning() -> 75L
                ObdManager.isBoostAlertActive() -> 85L
                videoBusy -> 1000L
                MediaManager.getState(carContext).isPlaying && Prefs.isShowPlayer(carContext) -> 1000L
                else -> 2000L
            }
            mainHandler.postDelayed(this, delay)
        }
    }

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        ObdManager.addListeners(onRedraw, onRedraw)
        WeatherManager.addListener(onRedraw)
        MediaManager.addListener(onMediaChange)
        VideoEngine.addListener(onVideoChange)
        Prefs.addListener(onRedraw)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                MediaManager.refreshSessions(carContext)
                mainHandler.removeCallbacks(ticker)
                mainHandler.post(ticker)
                syncActionStripIfNeeded()
                drawNow()
                if (!setupLaunched && !Prefs.isSetupCompleted(carContext)) {
                    setupLaunched = true
                    mainHandler.post { screenManager.push(SetupOnPhoneScreen(carContext)) }
                }
            }
            override fun onPause(owner: LifecycleOwner) {
                mainHandler.removeCallbacks(ticker)
                GForceManager.stop()
            }
            override fun onDestroy(owner: LifecycleOwner) {
                mainHandler.removeCallbacks(ticker)
                GForceManager.stop()
                ObdManager.removeListeners(onRedraw, onRedraw)
                WeatherManager.removeListener(onRedraw)
                MediaManager.removeListener(onMediaChange)
                VideoEngine.removeListener(onVideoChange)
                Prefs.removeListener(onRedraw)
                compositor.release()
            }
        })
    }

    private fun icon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    override fun onGetTemplate(): Template {
        val mode = Prefs.getDashMode(carContext)
        val playing = MediaManager.getState(carContext).isPlaying
        val videoPlaying = VideoEngine.isPlaying
        val showMediaStrip = computeShowMediaStrip()
        val dragState = DragRaceManager.state
        val kind = VideoEngine.currentSourceKind
        val hasQualities = kind == VideoEngine.MediaSourceKind.DIRECT && VideoEngine.availableQualities.size > 1
        val curFav = kind == VideoEngine.MediaSourceKind.IPTV && Prefs.isFavoriteIptv(carContext, VideoEngine.currentUrl)

        lastDashMode = mode
        lastKnownPlaying = playing
        lastVideoPlaying = videoPlaying
        lastShowPlayerControls = showMediaStrip
        lastDragState = dragState
        lastSourceKind = kind
        lastHasQualities = hasQualities
        lastCurrentFav = curFav

        // Top ActionStrip (max 4 actions): context action(s) + Mode Cycle + Settings
        val stripBuilder = ActionStrip.Builder()
        when (mode) {
            DashMode.VIDEO -> {
                if (hasQualities) {
                    stripBuilder.addAction(
                        Action.Builder()
                            .setIcon(icon(R.drawable.ic_aa_quality))
                            .setOnClickListener { screenManager.push(YouTubeQualityScreen(carContext)) }
                            .build()
                    )
                } else {
                    stripBuilder.addAction(
                        Action.Builder()
                            .setIcon(icon(R.drawable.ic_aa_tv_list))
                            .setOnClickListener { screenManager.push(IptvManagerScreen(carContext)) }
                            .build()
                    )
                }
                if (kind == VideoEngine.MediaSourceKind.IPTV && VideoEngine.currentUrl.isNotBlank()) {
                    stripBuilder.addAction(
                        Action.Builder()
                            .setIcon(icon(if (curFav) R.drawable.ic_aa_star else R.drawable.ic_aa_star_outline))
                            .setOnClickListener {
                                val added = Prefs.toggleFavoriteIptv(carContext, VideoEngine.currentUrl)
                                CarToast.makeText(
                                    carContext,
                                    if (added) S.t(carContext, "★ Добавлено в избранное", "★ Added to favorites")
                                    else S.t(carContext, "Убрано из избранного", "Removed from favorites"),
                                    CarToast.LENGTH_SHORT
                                ).show()
                                VideoEngine.showBanner(2500L)
                                syncActionStripIfNeeded()
                                drawNow()
                            }
                            .build()
                    )
                }
            }
            DashMode.DYNO -> {
                stripBuilder
                    .addAction(
                        Action.Builder()
                            .setTitle("0.0G")
                            .setOnClickListener {
                                GForceManager.calibrateZero()
                                CarToast.makeText(
                                    carContext,
                                    S.t(carContext, "G-метр откалиброван (0.0G)", "G-Force zero calibrated"),
                                    CarToast.LENGTH_SHORT
                                ).show()
                                drawNow()
                            }
                            .build()
                    )
                    .addAction(
                        Action.Builder()
                            .setTitle(S.t(carContext, "СБРОС", "RESET"))
                            .setOnClickListener {
                                GForceManager.resetPeaks()
                                CarToast.makeText(
                                    carContext,
                                    S.t(carContext, "Пики G-метра и Дино сброшены", "G-Force & Dyno peaks reset"),
                                    CarToast.LENGTH_SHORT
                                ).show()
                                drawNow()
                            }
                            .build()
                    )
            }
            DashMode.SPORT_DRAG -> {
                val dragTitle = when (dragState) {
                    DragRaceManager.DragState.ARMED_0_100 -> "100-200"
                    DragRaceManager.DragState.ARMED_100_200,
                    DragRaceManager.DragState.RUNNING_0_100,
                    DragRaceManager.DragState.RUNNING_100_200 -> S.t(carContext, "СБРОС", "RESET")
                    else -> "0-100"
                }
                stripBuilder.addAction(
                    Action.Builder()
                        .setTitle(dragTitle)
                        .setOnClickListener {
                            DragRaceManager.cycleMode(carContext)
                            syncActionStripIfNeeded()
                            drawNow()
                        }
                        .build()
                )
            }
            DashMode.TELEMETRY, DashMode.LOUNGE -> {}
        }

        val strip = stripBuilder
            .addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_aa_mode))
                    .setOnClickListener {
                        val next = Prefs.cycleNextDashMode(carContext)
                        VideoEngine.ensureModeReady(carContext, next)
                        CarToast.makeText(carContext, S.modeTitle(carContext, next), CarToast.LENGTH_SHORT).show()
                        syncActionStripIfNeeded()
                        drawNow()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_aa_settings))
                    .setOnClickListener { screenManager.push(QuickMenuScreen(carContext)) }
                    .build()
            )
            .build()

        // Side MapActionStrip (icon-only, max 4 actions): full media / TV controls!
        val navBuilder = NavigationTemplate.Builder().setActionStrip(strip)
        if (mode == DashMode.VIDEO) {
            val mapStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_aa_prev))
                        .setOnClickListener { VideoEngine.prevAction(carContext) }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(icon(if (videoPlaying) R.drawable.ic_aa_pause else R.drawable.ic_aa_play))
                        .setOnClickListener { VideoEngine.playPause(carContext) }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_aa_next))
                        .setOnClickListener { VideoEngine.nextAction(carContext) }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_aa_tv_list))
                        .setOnClickListener { screenManager.push(IptvManagerScreen(carContext)) }
                        .build()
                )
                .build()
            navBuilder.setMapActionStrip(mapStrip)
        } else if (showMediaStrip) {
            val mapStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_aa_prev))
                        .setOnClickListener { MediaManager.previous() }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(icon(if (playing) R.drawable.ic_aa_pause else R.drawable.ic_aa_play))
                        .setOnClickListener { MediaManager.playPause() }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_aa_next))
                        .setOnClickListener { MediaManager.next() }
                        .build()
                )
                .build()
            navBuilder.setMapActionStrip(mapStrip)
        }

        return navBuilder.build()
    }

    override fun onSurfaceAvailable(sc: SurfaceContainer) {
        val s = sc.surface
        synchronized(drawLock) {
            surface = s
            surfW = sc.width
            surfH = sc.height
        }
        if (s != null) {
            compositor.attachCarSurface(s, sc.width, sc.height) { videoSurface ->
                VideoEngine.attachCarSurface(videoSurface)
            }
        }
        mainHandler.post { syncActionStripIfNeeded() }
        drawNow()
    }

    override fun onVisibleAreaChanged(area: Rect) {
        synchronized(drawLock) { visibleArea.set(area) }
        mainHandler.post { syncActionStripIfNeeded() }
        drawNow()
    }

    override fun onStableAreaChanged(area: Rect) {
        drawNow()
    }

    override fun onSurfaceDestroyed(sc: SurfaceContainer) {
        synchronized(drawLock) { surface = null }
        compositor.detachCarSurface()
    }

    private fun drawNow() {
        val visCopy: Rect
        val sValid: Boolean
        synchronized(drawLock) {
            val s = surface ?: return
            sValid = s.isValid && surfW > 0 && surfH > 0
            visCopy = Rect(visibleArea)
        }
        if (!sValid) return
        val mode = Prefs.getDashMode(carContext)
        val videoActive = mode == DashMode.VIDEO && VideoEngine.hasActiveVideo()
        compositor.renderFrame(
            videoActive = videoActive,
            videoWidth = VideoEngine.videoWidth,
            videoHeight = VideoEngine.videoHeight,
            fillCrop = Prefs.isVideoFillMode(carContext)
        ) { c, w, h ->
            renderer.draw(c, w, h, visCopy)
        }
    }
}

// === Первый запуск в Android Auto: просим завершить настройку на смартфоне ===

class SetupOnPhoneScreen(carContext: CarContext) : Screen(carContext) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val onPrefsChanged: () -> Unit = {
        if (Prefs.isSetupCompleted(carContext)) {
            mainHandler.post { screenManager.popToRoot() }
        }
    }

    init {
        Prefs.addListener(onPrefsChanged)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (Prefs.isSetupCompleted(carContext)) {
                    screenManager.popToRoot()
                }
            }
            override fun onDestroy(owner: LifecycleOwner) {
                Prefs.removeListener(onPrefsChanged)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val msg = S.t(
            carContext,
            "Откройте BimmerDesk на телефоне для первоначальной настройки. После этого дашборд запустится сам.",
            "Open BimmerDesk on your phone for initial setup. The dashboard will open automatically."
        )
        return MessageTemplate.Builder(msg)
            .setTitle(S.t(carContext, "Настройка на смартфоне", "Setup on Phone"))
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle(S.t(carContext, "Пропустить", "Skip"))
                    .setOnClickListener {
                        Prefs.setSetupCompleted(carContext, true)
                        screenManager.popToRoot()
                    }
                    .build()
            )
            .build()
    }
}

// === Главное меню ===

class QuickMenuScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val mode = Prefs.getDashMode(carContext)
        val gridLabel = if (Prefs.getGridCount(carContext) == 4) "4×4" else "3×3"
        val chCount = IptvRepository.getChannels(carContext).size
        val videoSub = if (VideoEngine.currentTitle.isNotBlank()) {
            VideoEngine.currentTitle
        } else {
            S.t(carContext, "IPTV: $chCount каналов • История • Локальные", "IPTV: $chCount channels • History • Local")
        }
        val best0100 = Prefs.getDragBest0100Ms(carContext)
        val sportSub = if (best0100 > 0L) {
            S.t(
                carContext,
                "Рекорд 0–100: ${String.format(Locale.US, "%.2f с", best0100 / 1000.0)} • Shift ${Prefs.getShiftLightRpm(carContext)}",
                "Best 0–100: ${String.format(Locale.US, "%.2f s", best0100 / 1000.0)} • Shift ${Prefs.getShiftLightRpm(carContext)}"
            )
        } else {
            S.t(carContext, "0–100 / 100–200 • Shift ${Prefs.getShiftLightRpm(carContext)} • TTS", "0–100 / 100–200 • Shift ${Prefs.getShiftLightRpm(carContext)} • TTS")
        }

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Режим экрана", "Screen Mode"))
                    .addText(S.modeTitle(carContext, mode))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(ModePickerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "IPTV / Видео", "IPTV / Video"))
                    .addText(videoSub)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(VideoHubScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Спорт / Драг", "Sport / Drag"))
                    .addText(sportSub)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(SportDragMenuScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Медиа и Погода", "Media & Weather"))
                    .addText(S.t(carContext, "Перемотка, действия плеера, прогноз", "Seek, player actions, weather forecast"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(MediaAndWeatherScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Настройки дашборда", "Dashboard Settings"))
                    .addText("${S.profileTitle(carContext, Prefs.getCarProfile(carContext))} • $gridLabel • OBD-II")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(DashboardSettingsScreen(carContext)) }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Управление и меню", "Controls & Menu"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class ModePickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val cur = Prefs.getDashMode(carContext)
        val list = ItemList.Builder()
        DashMode.values().forEach { mode ->
            val label = S.modeTitle(carContext, mode)
            list.addItem(
                Row.Builder()
                    .setTitle(if (mode == cur) "✓ $label" else label)
                    .setOnClickListener {
                        Prefs.setDashMode(carContext, mode)
                        VideoEngine.ensureModeReady(carContext, mode)
                        CarToast.makeText(carContext, label, CarToast.LENGTH_SHORT).show()
                        screenManager.popToRoot()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Режим экрана", "Screen Mode"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class VideoHubScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val channelsCount = IptvRepository.getActiveChannels(carContext).size
        val historyCount = Prefs.getVideoHistory(carContext).size
        val localCount = YouTubeResolver.listLocalVideos(carContext).size
        val hudOn = Prefs.isVideoHudEnabled(carContext)
        val hasQualities = VideoEngine.availableQualities.size > 1

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "IPTV каналы ($channelsCount)", "IPTV Channels ($channelsCount)"))
                    .addText(S.t(carContext, "Избранное, недавние, плейлисты, группы", "Favorites, recent, playlists, groups"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvManagerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "История видео / YouTube ($historyCount)", "Video / YouTube History ($historyCount)"))
                    .addText(S.t(carContext, "Ссылки, отправленные со смартфона", "Links shared from your phone"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(VideoHistoryScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Локальные видео ($localCount)", "Local Videos ($localCount)"))
                    .addText("Movies / BimmerDesk")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(LocalVideosScreen(carContext)) }
                    .build()
            )
            .addItem(
                if (hasQualities) {
                    Row.Builder()
                        .setTitle(S.t(carContext, "Качество YouTube", "YouTube Quality"))
                        .addText(VideoEngine.currentQualityLabel.ifBlank { S.t(carContext, "Авто (720p)", "Auto (720p)") })
                        .setBrowsable(true)
                        .setOnClickListener { screenManager.push(YouTubeQualityScreen(carContext)) }
                        .build()
                } else {
                    Row.Builder()
                        .setTitle(S.t(carContext, "Загрузить тестовые HLS-потоки", "Load Demo HLS Streams"))
                        .addText(S.t(carContext, "4 открытых HD-потока для проверки", "4 public HD test streams"))
                        .setOnClickListener {
                            val total = IptvRepository.addDemoChannels(carContext)
                            CarToast.makeText(
                                carContext,
                                S.t(carContext, "Добавлено! Всего каналов: $total", "Loaded! Total channels: $total"),
                                CarToast.LENGTH_SHORT
                            ).show()
                            invalidate()
                        }
                        .build()
                }
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Мини-HUD поверх видео", "Mini-HUD Overlay"))
                    .setToggle(
                        Toggle.Builder { c ->
                            Prefs.setVideoHudEnabled(carContext, c)
                            invalidate()
                        }.setChecked(hudOn).build()
                    )
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Остановить видео", "Stop Video"))
                    .addText(VideoEngine.currentTitle.ifBlank { S.t(carContext, "Сейчас ничего не играет", "Nothing playing") })
                    .setOnClickListener {
                        VideoEngine.stop()
                        CarToast.makeText(carContext, S.t(carContext, "Видео остановлено", "Video stopped"), CarToast.LENGTH_SHORT).show()
                        invalidate()
                    }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Видео / ТВ", "Video / TV"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class IptvManagerScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val favCount = IptvRepository.getFavoriteChannels(carContext).size
        val recCount = IptvRepository.getRecentChannels(carContext).size
        val activePl = Prefs.getActiveIptvPlaylist(carContext)
        val plCount = IptvRepository.getPlaylistNames(carContext).size
        val grpCount = IptvRepository.getGroups(carContext).size
        val chCount = IptvRepository.getActiveChannels(carContext).size
        val isIptvPlaying = VideoEngine.currentSourceKind == VideoEngine.MediaSourceKind.IPTV && VideoEngine.currentUrl.isNotBlank()
        val isCurFav = isIptvPlaying && Prefs.isFavoriteIptv(carContext, VideoEngine.currentUrl)

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "★ Избранное ($favCount)", "★ Favorites ($favCount)"))
                    .addText(S.t(carContext, "Любимые каналы в 1 клик", "Favorite channels in 1 tap"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvChannelListScreen(carContext, IptvChannelListScreen.FilterMode.FAVORITES)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Недавние ($recCount)", "Recent ($recCount)"))
                    .addText(S.t(carContext, "Последние просмотренные каналы", "Recently watched channels"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvChannelListScreen(carContext, IptvChannelListScreen.FilterMode.RECENT)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Плейлисты ($plCount)", "Playlists ($plCount)"))
                    .addText(activePl.ifBlank { S.t(carContext, "Активны все плейлисты", "All playlists active") })
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvPlaylistsScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Группы / Категории ($grpCount)", "Groups / Categories ($grpCount)"))
                    .addText(S.t(carContext, "Быстрый выбор жанра под шайбу", "Browse channels by category"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvGroupsScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Все каналы ($chCount)", "All Channels ($chCount)"))
                    .addText(S.t(carContext, "Полный список с листанием страниц", "Full list with page buttons"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(IptvChannelListScreen(carContext, IptvChannelListScreen.FilterMode.ALL)) }
                    .build()
            )
            .addItem(
                if (isIptvPlaying) {
                    Row.Builder()
                        .setTitle(
                            if (isCurFav) S.t(carContext, "Убрать текущий из ★", "Remove Current from ★")
                            else S.t(carContext, "Добавить текущий в ★", "Add Current to ★")
                        )
                        .addText(VideoEngine.currentTitle)
                        .setOnClickListener {
                            val added = Prefs.toggleFavoriteIptv(carContext, VideoEngine.currentUrl)
                            CarToast.makeText(
                                carContext,
                                if (added) S.t(carContext, "★ Добавлено в избранное", "★ Added to favorites")
                                else S.t(carContext, "Убрано из избранного", "Removed from favorites"),
                                CarToast.LENGTH_SHORT
                            ).show()
                            invalidate()
                        }
                        .build()
                } else {
                    Row.Builder()
                        .setTitle(S.t(carContext, "Загрузить тестовые HLS-потоки", "Load Demo HLS Streams"))
                        .addText(S.t(carContext, "4 открытых HD-потока", "4 public HD streams"))
                        .setOnClickListener {
                            val total = IptvRepository.addDemoChannels(carContext)
                            CarToast.makeText(carContext, S.t(carContext, "Всего каналов: $total", "Total channels: $total"), CarToast.LENGTH_SHORT).show()
                            invalidate()
                        }
                        .build()
                }
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "ТВ-менеджер IPTV", "IPTV Manager"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class IptvPlaylistsScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val active = Prefs.getActiveIptvPlaylist(carContext)
        val allCount = IptvRepository.getChannels(carContext).size
        val names = IptvRepository.getPlaylistNames(carContext)
        val list = ItemList.Builder()

        list.addItem(
            Row.Builder()
                .setTitle((if (active.isBlank()) "✓ " else "") + S.t(carContext, "Все плейлисты", "All Playlists"))
                .addText(S.t(carContext, "Каналов: $allCount", "Channels: $allCount"))
                .setOnClickListener {
                    Prefs.setActiveIptvPlaylist(carContext, "")
                    CarToast.makeText(carContext, S.t(carContext, "Активны все плейлисты", "All playlists active"), CarToast.LENGTH_SHORT).show()
                    screenManager.pop()
                }
                .build()
        )
        names.take(5).forEach { name ->
            val cnt = IptvRepository.getChannels(carContext).count { it.playlistName == name }
            list.addItem(
                Row.Builder()
                    .setTitle((if (active == name) "✓ " else "") + name)
                    .addText(S.t(carContext, "Каналов: $cnt", "Channels: $cnt"))
                    .setOnClickListener {
                        Prefs.setActiveIptvPlaylist(carContext, name)
                        CarToast.makeText(carContext, name, CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Плейлисты M3U", "M3U Playlists"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class IptvGroupsScreen(carContext: CarContext) : Screen(carContext) {
    private var page = 0

    override fun onGetTemplate(): Template {
        val groups = IptvRepository.getGroups(carContext)
        val maxRows = getSafeListLimit(carContext)
        val totalPages = ((groups.size + maxRows - 1) / maxRows).coerceAtLeast(1)
        if (page >= totalPages) page = 0

        val list = ItemList.Builder()
        if (groups.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Нет групп IPTV", "No IPTV Groups"))
                    .addText(S.t(carContext, "Добавьте M3U на телефоне или тестовые потоки", "Add M3U on phone or load Demo HLS"))
                    .build()
            )
        } else {
            val from = page * maxRows
            val to = minOf(from + maxRows, groups.size)
            groups.subList(from, to).forEach { grp ->
                val count = IptvRepository.getChannelsByGroup(carContext, grp).size
                list.addItem(
                    Row.Builder()
                        .setTitle(grp)
                        .addText(S.t(carContext, "Каналов: $count", "Channels: $count"))
                        .setBrowsable(true)
                        .setOnClickListener {
                            screenManager.push(
                                IptvChannelListScreen(carContext, IptvChannelListScreen.FilterMode.GROUP, grp)
                            )
                        }
                        .build()
                )
            }
        }

        val builder = ListTemplate.Builder()
            .setTitle(
                if (totalPages > 1) "${S.t(carContext, "Группы IPTV", "IPTV Groups")} (${page + 1}/$totalPages)"
                else S.t(carContext, "Группы IPTV", "IPTV Groups")
            )
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())

        if (totalPages > 1) {
            builder.setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("◀")
                            .setOnClickListener {
                                page = if (page <= 0) totalPages - 1 else page - 1
                                invalidate()
                            }
                            .build()
                    )
                    .addAction(
                        Action.Builder()
                            .setTitle("▶")
                            .setOnClickListener {
                                page = (page + 1) % totalPages
                                invalidate()
                            }
                            .build()
                    )
                    .build()
            )
        }
        return builder.build()
    }
}

class IptvChannelListScreen(
    carContext: CarContext,
    private val filterMode: FilterMode,
    private val group: String? = null
) : Screen(carContext) {
    enum class FilterMode { ALL, FAVORITES, RECENT, GROUP }
    private var page = 0

    override fun onGetTemplate(): Template {
        val channels = when (filterMode) {
            FilterMode.ALL -> IptvRepository.getActiveChannels(carContext)
            FilterMode.FAVORITES -> IptvRepository.getFavoriteChannels(carContext)
            FilterMode.RECENT -> IptvRepository.getRecentChannels(carContext)
            FilterMode.GROUP -> if (group != null) IptvRepository.getChannelsByGroup(carContext, group) else IptvRepository.getActiveChannels(carContext)
        }

        val maxRows = getSafeListLimit(carContext)
        val totalPages = ((channels.size + maxRows - 1) / maxRows).coerceAtLeast(1)
        if (page >= totalPages) page = 0

        val list = ItemList.Builder()
        if (channels.isEmpty()) {
            val emptyMsg = when (filterMode) {
                FilterMode.FAVORITES -> S.t(carContext, "В избранном пока пусто", "No favorites yet")
                FilterMode.RECENT -> S.t(carContext, "История каналов пуста", "No recent channels")
                else -> S.t(carContext, "Список пуст", "No channels")
            }
            list.addItem(
                Row.Builder()
                    .setTitle(emptyMsg)
                    .build()
            )
        } else {
            val from = page * maxRows
            val to = minOf(from + maxRows, channels.size)
            val activeList = IptvRepository.getActiveChannels(carContext)
            channels.subList(from, to).forEach { ch ->
                val isPlayingNow = ch.url == VideoEngine.currentUrl && VideoEngine.isPlaying
                val isFav = Prefs.isFavoriteIptv(carContext, ch.url)
                val prefix = buildString {
                    if (isPlayingNow) append("▶ ")
                    if (isFav) append("★ ")
                }
                list.addItem(
                    Row.Builder()
                        .setTitle("$prefix${ch.name}")
                        .addText(ch.group)
                        .setOnClickListener {
                            val idx = activeList.indexOfFirst { it.url == ch.url }
                            VideoEngine.playIptvChannel(carContext, ch, idx)
                            screenManager.popToRoot()
                        }
                        .build()
                )
            }
        }

        val baseTitle = when (filterMode) {
            FilterMode.FAVORITES -> S.t(carContext, "★ Избранное", "★ Favorites")
            FilterMode.RECENT -> S.t(carContext, "Недавние", "Recent")
            FilterMode.GROUP -> group ?: S.t(carContext, "Группа", "Group")
            FilterMode.ALL -> S.t(carContext, "Все каналы", "All Channels")
        }
        val title = if (totalPages > 1) "$baseTitle (${page + 1}/$totalPages)" else baseTitle
        val builder = ListTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())

        if (totalPages > 1) {
            builder.setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("◀")
                            .setOnClickListener {
                                page = if (page <= 0) totalPages - 1 else page - 1
                                invalidate()
                            }
                            .build()
                    )
                    .addAction(
                        Action.Builder()
                            .setTitle("▶")
                            .setOnClickListener {
                                page = (page + 1) % totalPages
                                invalidate()
                            }
                            .build()
                    )
                    .build()
            )
        }
        return builder.build()
    }
}

class YouTubeQualityScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val pref = Prefs.getPreferredYtQuality(carContext)
        val opts = VideoEngine.availableQualities.take(5)
        val list = ItemList.Builder()

        list.addItem(
            Row.Builder()
                .setTitle((if (pref <= 0) "✓ " else "") + S.t(carContext, "Авто (720p)", "Auto (720p)"))
                .addText(S.t(carContext, "Оптимально для Android Auto", "Optimal for Android Auto"))
                .setOnClickListener {
                    VideoEngine.selectYouTubeQuality(carContext, 0)
                    CarToast.makeText(carContext, S.t(carContext, "Качество: Авто (720p)", "Quality: Auto (720p)"), CarToast.LENGTH_SHORT).show()
                    screenManager.pop()
                }
                .build()
        )
        opts.forEach { opt ->
            val selected = pref == opt.height
            list.addItem(
                Row.Builder()
                    .setTitle((if (selected) "✓ " else "") + opt.label)
                    .addText(if (opt.audioUrl != null) "MP4 + M4A" else "MP4")
                    .setOnClickListener {
                        VideoEngine.selectYouTubeQuality(carContext, opt.height)
                        CarToast.makeText(carContext, "${S.t(carContext, "Качество:", "Quality:")} ${opt.label}", CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Качество YouTube", "YouTube Quality"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class VideoHistoryScreen(carContext: CarContext) : Screen(carContext) {
    private var page = 0

    override fun onGetTemplate(): Template {
        val items = Prefs.getVideoHistory(carContext)
        val maxRows = getSafeListLimit(carContext)
        val needsPaging = items.size > maxRows
        val pageSize = if (needsPaging) (maxRows - 1).coerceAtLeast(1) else maxRows
        val totalPages = ((items.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        if (page >= totalPages) page = 0

        val list = ItemList.Builder()
        if (items.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "История пуста", "History is empty"))
                    .addText(S.t(carContext, "Поделитесь ссылкой YouTube в BimmerDesk", "Share a YouTube link to BimmerDesk"))
                    .build()
            )
        } else {
            val from = page * pageSize
            val to = minOf(from + pageSize, items.size)
            items.subList(from, to).forEach { (title, url) ->
                list.addItem(
                    Row.Builder()
                        .setTitle(title)
                        .addText(url.take(56))
                        .setOnClickListener {
                            VideoEngine.playSharedOrDirectUrl(carContext, url, title)
                            screenManager.popToRoot()
                        }
                        .build()
                )
            }
            if (totalPages > 1) {
                val nextNum = ((page + 1) % totalPages) + 1
                list.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Далее → (стр. $nextNum из $totalPages)", "Next → ($nextNum / $totalPages)"))
                        .setOnClickListener {
                            page = (page + 1) % totalPages
                            invalidate()
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "История видео", "Video History"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class LocalVideosScreen(carContext: CarContext) : Screen(carContext) {
    private var page = 0

    override fun onGetTemplate(): Template {
        val items = YouTubeResolver.listLocalVideos(carContext)
        val maxRows = getSafeListLimit(carContext)
        val needsPaging = items.size > maxRows
        val pageSize = if (needsPaging) (maxRows - 1).coerceAtLeast(1) else maxRows
        val totalPages = ((items.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        if (page >= totalPages) page = 0

        val list = ItemList.Builder()
        if (items.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Локальные видео не найдены", "No local videos found"))
                    .addText(S.t(carContext, "Скопируйте MP4/MKV в Movies/BimmerDesk", "Place MP4/MKV files in Movies/BimmerDesk"))
                    .build()
            )
        } else {
            val from = page * pageSize
            val to = minOf(from + pageSize, items.size)
            items.subList(from, to).forEach { (name, path) ->
                list.addItem(
                    Row.Builder()
                        .setTitle(name)
                        .setOnClickListener {
                            VideoEngine.playLocalFile(carContext, name, path)
                            screenManager.popToRoot()
                        }
                        .build()
                )
            }
            if (totalPages > 1) {
                val nextNum = ((page + 1) % totalPages) + 1
                list.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Далее → (стр. $nextNum из $totalPages)", "Next → ($nextNum / $totalPages)"))
                        .setOnClickListener {
                            page = (page + 1) % totalPages
                            invalidate()
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Локальные видео", "Local Videos"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class SportDragMenuScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val shiftRpm = Prefs.getShiftLightRpm(carContext)
        val best0100 = Prefs.getDragBest0100Ms(carContext)
        val best100200 = Prefs.getDragBest100200Ms(carContext)
        val b0100Str = if (best0100 > 0L) String.format(Locale.US, "%.2f s", best0100 / 1000.0) else "—"
        val b100200Str = if (best100200 > 0L) String.format(Locale.US, "%.2f s", best100200 / 1000.0) else "—"

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Старт замера 0–100 км/ч", "Arm 0–100 km/h"))
                    .addText(S.t(carContext, "Рекорд: $b0100Str", "Best: $b0100Str"))
                    .setOnClickListener {
                        DragRaceManager.arm0100(carContext)
                        Prefs.setDashMode(carContext, DashMode.SPORT_DRAG)
                        CarToast.makeText(carContext, S.t(carContext, "0–100 готов к старту", "0–100 armed"), CarToast.LENGTH_SHORT).show()
                        screenManager.popToRoot()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Старт замера 100–200 км/ч", "Arm 100–200 km/h"))
                    .addText(S.t(carContext, "Рекорд: $b100200Str", "Best: $b100200Str"))
                    .setOnClickListener {
                        DragRaceManager.arm100200(carContext)
                        Prefs.setDashMode(carContext, DashMode.SPORT_DRAG)
                        CarToast.makeText(carContext, S.t(carContext, "100–200 готов к старту", "100–200 armed"), CarToast.LENGTH_SHORT).show()
                        screenManager.popToRoot()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Открыть экран Спорт / Драг", "Open Sport / Drag Screen"))
                    .addText(S.t(carContext, "Shift-Light, передача ZF 8HP и таймер", "Shift-Light, ZF 8HP gear & timer"))
                    .setOnClickListener {
                        Prefs.setDashMode(carContext, DashMode.SPORT_DRAG)
                        screenManager.popToRoot()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Порог Shift-Light: $shiftRpm об/мин", "Shift-Light RPM: $shiftRpm"))
                    .addText(S.t(carContext, "Нажмите для переключения (+200 RPM)", "Tap to cycle (+200 RPM)"))
                    .setOnClickListener {
                        val next = if (shiftRpm + 200 > 7400) 4600 else shiftRpm + 200
                        Prefs.setShiftLightRpm(carContext, next)
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Голосовые алерты (TTS)", "Voice Alerts (TTS)"))
                    .setToggle(
                        Toggle.Builder { c ->
                            Prefs.setVoiceAlertsEnabled(carContext, c)
                            invalidate()
                        }.setChecked(Prefs.isVoiceAlertsEnabled(carContext)).build()
                    )
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Сбросить таймер и рекорды", "Reset Timer & Best Times"))
                    .addText("0–100: $b0100Str • 100–200: $b100200Str")
                    .setOnClickListener {
                        DragRaceManager.reset()
                        Prefs.resetDragBests(carContext)
                        CarToast.makeText(carContext, S.t(carContext, "Рекорды сброшены", "Best times cleared"), CarToast.LENGTH_SHORT).show()
                        invalidate()
                    }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Спорт / Драг", "Sport / Drag"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class MediaAndWeatherScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val ms = MediaManager.getState(carContext)
        val w = WeatherManager.current
        val weatherSub = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}° ${S.weatherDesc(carContext, w.kind)} • ${w.windMs} ${S.unitMs(carContext)}"
        } else {
            Prefs.getCity(carContext)
        }

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Перемотка −10 секунд", "Rewind −10 seconds"))
                    .setOnClickListener {
                        if (!MediaManager.seekBy(-10_000L)) {
                            CarToast.makeText(carContext, S.t(carContext, "Нет активного плеера", "No active media player"), CarToast.LENGTH_SHORT).show()
                        }
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Перемотка +10 секунд", "Forward +10 seconds"))
                    .setOnClickListener {
                        if (!MediaManager.seekBy(10_000L)) {
                            CarToast.makeText(carContext, S.t(carContext, "Нет активного плеера", "No active media player"), CarToast.LENGTH_SHORT).show()
                        }
                    }
                    .build()
            )

        when {
            !MediaManager.hasNotificationAccess(carContext) -> {
                list.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Действия медиаприложения", "Media Actions"))
                        .addText(S.t(carContext, "Выдайте доступ к уведомлениям на смартфоне", "Grant notification access on phone"))
                        .build()
                )
            }
            ms.customActions.size == 1 -> {
                val cmd = ms.customActions[0]
                list.addItem(
                    Row.Builder()
                        .setTitle(cmd.name)
                        .addText(ms.sourceName.ifBlank { S.t(carContext, "Активный плеер", "Active Player") })
                        .setOnClickListener {
                            MediaManager.executeCustomAction(cmd)
                            CarToast.makeText(carContext, cmd.name, CarToast.LENGTH_SHORT).show()
                            invalidate()
                        }
                        .build()
                )
            }
            ms.customActions.size > 1 -> {
                val preview = ms.customActions.take(2).joinToString(" • ") { it.name }
                list.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Действия плеера (${ms.customActions.size})", "Player Actions (${ms.customActions.size})"))
                        .addText(preview)
                        .setBrowsable(true)
                        .setOnClickListener { screenManager.push(MediaActionsScreen(carContext)) }
                        .build()
                )
            }
            else -> {
                list.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Действия медиаприложения", "Media Actions"))
                        .addText(
                            if (ms.hasActiveSession) {
                                S.t(carContext, "${ms.sourceName}: нет доп. команд", "${ms.sourceName}: no extra actions")
                            } else {
                                S.t(carContext, "Нет активного воспроизведения", "Nothing playing")
                            }
                        )
                        .build()
                )
            }
        }

        list.addItem(
            Row.Builder()
                .setTitle(S.t(carContext, "Сменить медиа приложение", "Switch Media App"))
                .addText(MediaManager.getPlayersPreviewText(carContext))
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(PlayerPickerScreen(carContext)) }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle(S.t(carContext, "Прогноз погоды", "Weather Forecast"))
                .addText(weatherSub)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(WeatherScreen(carContext)) }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Медиа и Погода", "Media & Weather"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class MediaActionsScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val ms = MediaManager.getState(carContext)
        val list = ItemList.Builder()
        if (ms.customActions.isEmpty()) {
            list.addItem(Row.Builder().setTitle(S.t(carContext, "Нет доступных действий", "No available actions")).build())
        } else {
            ms.customActions.take(6).forEach { cmd ->
                list.addItem(
                    Row.Builder()
                        .setTitle(cmd.name)
                        .addText(ms.sourceName)
                        .setOnClickListener {
                            MediaManager.executeCustomAction(cmd)
                            CarToast.makeText(carContext, cmd.name, CarToast.LENGTH_SHORT).show()
                            invalidate()
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(ms.sourceName.ifBlank { S.t(carContext, "Действия плеера", "Player Actions") })
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class WeatherScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val w = WeatherManager.current
        val list = ItemList.Builder()
        if (w == null) {
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Загрузка прогноза...", "Loading weather..."))
                    .addText(Prefs.getCity(carContext))
                    .setOnClickListener {
                        WeatherManager.refreshIfNeeded(carContext, force = true)
                        CarToast.makeText(carContext, S.t(carContext, "Обновление...", "Refreshing..."), CarToast.LENGTH_SHORT).show()
                    }
                    .build()
            )
        } else {
            val sNow = if (w.tempC > 0) "+" else ""
            val sFeels = if (w.feelsLikeC > 0) "+" else ""
            list.addItem(
                Row.Builder()
                    .setTitle("${Prefs.getCity(carContext)}: $sNow${w.tempC}°C • ${S.weatherDesc(carContext, w.kind)}")
                    .addText(S.t(carContext, "Ощущается $sFeels${w.feelsLikeC}°C • ${w.source}", "Feels like $sFeels${w.feelsLikeC}°C • ${w.source}"))
                    .setOnClickListener {
                        WeatherManager.refreshIfNeeded(carContext, force = true)
                        CarToast.makeText(carContext, S.t(carContext, "Прогноз обновлён", "Forecast updated"), CarToast.LENGTH_SHORT).show()
                        invalidate()
                    }
                    .build()
            )
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Ветер ${w.windMs} ${S.unitMs(carContext)} • Влажность ${w.humidity}%", "Wind ${w.windMs} ${S.unitMs(carContext)} • Humidity ${w.humidity}%"))
                    .addText(S.t(carContext, "Давление ${w.pressureMm} ${S.unitMmHg(carContext)}", "Pressure ${w.pressureMm} ${S.unitMmHg(carContext)}"))
                    .build()
            )
            w.hourly.take(4).forEach { h ->
                val hs = if (h.tempC > 0) "+" else ""
                list.addItem(
                    Row.Builder()
                        .setTitle("${h.hourLabel}  —  $hs${h.tempC}°C")
                        .addText(S.weatherDesc(carContext, h.kind))
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Прогноз погоды", "Weather Forecast"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class PlayerPickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val apps = MediaManager.getAvailablePlayers(carContext).take(6)
        val activePkg = MediaManager.getState(carContext).packageName
        val list = ItemList.Builder()
        if (apps.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Медиаприложения не найдены", "No media apps found"))
                    .addText(S.t(carContext, "Запустите любой плеер один раз для автоопределения", "Play any media app once to register it automatically"))
                    .build()
            )
        } else {
            apps.forEach { app ->
                list.addItem(
                    Row.Builder()
                        .setTitle(if (app.packageName == activePkg) "▶ ${app.name}" else app.name)
                        .setOnClickListener {
                            MediaManager.switchToPlayer(carContext, app)
                            CarToast.makeText(carContext, S.t(carContext, "Переключение: ${app.name}", "Switching to ${app.name}"), CarToast.LENGTH_SHORT).show()
                            screenManager.pop()
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Сменить медиа приложение", "Switch Media App"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class DashboardSettingsScreen(carContext: CarContext) : Screen(carContext) {
    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val isConn = ObdManager.state == ObdManager.State.CONNECTED || ObdManager.state == ObdManager.State.CONNECTING
        val grid = Prefs.getGridCount(carContext)
        val cw = Prefs.getCoolwalkCount(carContext)
        val adapterName = Prefs.getAdapterName(carContext).ifBlank { S.t(carContext, "Не выбран", "Not selected") }
        val topPreview = Prefs.getTopSlotIds(carContext).take(grid).joinToString(" • ") { S.slotShortTitle(carContext, it) }

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Подключение OBD-II", "OBD-II Connection"))
                    .addText(ObdManager.getStatusText(carContext))
                    .setOnClickListener {
                        if (isConn) {
                            ObdManager.disconnect()
                        } else if (Prefs.getAdapterAddress(carContext).isBlank()) {
                            screenManager.push(AdapterPickerScreen(carContext))
                        } else {
                            Prefs.setDemoMode(carContext, false)
                            ObdManager.connect(carContext)
                        }
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Выбор датчиков", "Select Sensors"))
                    .addText(topPreview)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(SensorSlotsScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Оформление, шкалы и язык", "Appearance, Scales & Language"))
                    .addText("${S.styleTitle(carContext, Prefs.getStyle(carContext))} • ${S.themeTitle(carContext, Prefs.getTheme(carContext))} • ${grid}×${grid}")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(AppearanceScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Профиль автомобиля", "Vehicle Profile"))
                    .addText(S.profileTitle(carContext, Prefs.getCarProfile(carContext)))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(ProfilePickerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Выбор адаптера Bluetooth", "Bluetooth Adapter"))
                    .addText(adapterName)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(AdapterPickerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Дополнительные параметры", "Additional Options"))
                    .addText(S.t(carContext, "Сброс пика наддува, расхода и демо", "Reset boost peak, trip fuel & demo"))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(ExtraSettingsScreen(carContext)) }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Настройки дашборда", "Dashboard Settings"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class SensorSlotsScreen(carContext: CarContext) : Screen(carContext) {
    private var showTop = true

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val grid = Prefs.getGridCount(carContext)
        val ids = if (showTop) Prefs.getTopSlotIds(carContext) else Prefs.getBottomSlotIds(carContext)

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(
                        if (showTop) S.t(carContext, "Ряд: Верхние шкалы (нажмите для нижних)", "Row: Top Gauges (tap for bottom bar)")
                        else S.t(carContext, "Ряд: Нижняя строка (нажмите для шкал)", "Row: Bottom Bar (tap for top gauges)")
                    )
                    .setOnClickListener {
                        showTop = !showTop
                        invalidate()
                    }
                    .build()
            )

        for (i in 0 until grid) {
            val slotLabel = if (showTop) S.t(carContext, "Шкала ${i + 1}", "Gauge ${i + 1}") else S.t(carContext, "Слот ${i + 1}", "Slot ${i + 1}")
            val curId = ids[i]
            list.addItem(
                Row.Builder()
                    .setTitle("$slotLabel: ${S.slotShortTitle(carContext, curId)}")
                    .addText(S.slotFullTitle(carContext, curId))
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(SensorCategoryScreen(carContext, showTop, i))
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Выбор датчиков (${grid}×${grid})", "Select Sensors (${grid}×${grid})"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

enum class SensorCategory(val ru: String, val en: String) {
    TEMPS("Температуры", "Temperatures"),
    BOOST_AIR("Наддув и воздух", "Boost & Air"),
    FUEL("Топливо и расход", "Fuel & Economy"),
    ENGINE("Двигатель и ЭБУ", "Engine & ECU"),
    CUSTOM("Пользовательские (PID/UDS)", "Custom (PID/UDS)"),
    ALL("Все датчики", "All Sensors")
}

private fun getSafeListLimit(carContext: CarContext): Int {
    return try {
        val cm = carContext.getCarService(ConstraintManager::class.java)
        cm.getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST).coerceIn(6, 100)
    } catch (_: Exception) {
        6
    }
}

class SensorCategoryScreen(
    carContext: CarContext,
    private val isTop: Boolean,
    private val slotIdx: Int
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        val hasCustom = Prefs.getCustomSensors(carContext).isNotEmpty()
        val cats = listOf(
            SensorCategory.TEMPS,
            SensorCategory.BOOST_AIR,
            SensorCategory.FUEL,
            SensorCategory.ENGINE
        ) + (if (hasCustom) listOf(SensorCategory.CUSTOM) else emptyList()) + listOf(SensorCategory.ALL)

        cats.forEach { cat ->
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, cat.ru, cat.en))
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(SensorPickerScreen(carContext, isTop, slotIdx, cat))
                    }
                    .build()
            )
        }

        val slotTitle = if (isTop) S.t(carContext, "Шкала ${slotIdx + 1}", "Gauge ${slotIdx + 1}")
        else S.t(carContext, "Слот ${slotIdx + 1}", "Slot ${slotIdx + 1}")

        return ListTemplate.Builder()
            .setTitle("$slotTitle — " + S.t(carContext, "Категории", "Categories"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class SensorPickerScreen(
    carContext: CarContext,
    private val isTop: Boolean,
    private val slotIdx: Int,
    private val category: SensorCategory = SensorCategory.ALL
) : Screen(carContext) {

    private var page = 0

    private fun categoryOf(st: SensorType): SensorCategory = when (st) {
        SensorType.COOLANT, SensorType.OIL, SensorType.ATF, SensorType.CABIN,
        SensorType.INTAKE, SensorType.AMBIENT, SensorType.CATALYST, SensorType.EGT -> SensorCategory.TEMPS
        SensorType.BOOST, SensorType.MAF, SensorType.BARO, SensorType.THROTTLE,
        SensorType.PEDAL -> SensorCategory.BOOST_AIR
        SensorType.FUEL_REM, SensorType.FUEL_FREE, SensorType.FUEL_INST,
        SensorType.FUEL_TRIP, SensorType.FUEL_AVG, SensorType.FUEL_RAIL, SensorType.AFR,
        SensorType.STFT, SensorType.LTFT -> SensorCategory.FUEL
        else -> SensorCategory.ENGINE
    }

    override fun onGetTemplate(): Template {
        val currentId = if (isTop) {
            Prefs.getTopSlotIds(carContext).getOrNull(slotIdx) ?: ""
        } else {
            Prefs.getBottomSlotIds(carContext).getOrNull(slotIdx) ?: ""
        }

        val supported = Prefs.getSupportedSensors(carContext)
        val allItems = mutableListOf<Triple<String, String, String>>()

        if (category != SensorCategory.CUSTOM) {
            SensorType.values().forEach { st ->
                if (category == SensorCategory.ALL || categoryOf(st) == category) {
                    if (supported.isEmpty() || category == SensorCategory.ALL || supported.contains(st.id)) {
                        allItems.add(Triple(st.id, S.sensorShort(carContext, st), S.sensorFull(carContext, st)))
                    }
                }
            }
        }
        if (category == SensorCategory.CUSTOM || category == SensorCategory.ALL) {
            Prefs.getCustomSensors(carContext).forEach { cs ->
                val tag = if (cs.ecu.isBlank()) "OBD ${cs.pid}" else "UDS ${cs.ecu}/${cs.pid}"
                allItems.add(Triple(cs.id, cs.name, "${cs.name} [$tag]"))
            }
        }

        val maxRows = getSafeListLimit(carContext)
        val needsPaging = allItems.size > maxRows
        val pageSize = if (needsPaging) (maxRows - 1).coerceAtLeast(1) else maxRows
        val totalPages = ((allItems.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        if (page >= totalPages) page = 0

        val from = page * pageSize
        val to = minOf(from + pageSize, allItems.size)
        val slice = if (allItems.isEmpty()) emptyList() else allItems.subList(from, to)

        val list = ItemList.Builder()
        if (slice.isEmpty()) {
            list.addItem(Row.Builder().setTitle(S.t(carContext, "Нет доступных датчиков", "No available sensors")).build())
        } else {
            slice.forEach { (id, shortName, fullName) ->
                val prefix = if (id == currentId) "✓ " else ""
                list.addItem(
                    Row.Builder()
                        .setTitle("$prefix$shortName")
                        .addText(fullName)
                        .setOnClickListener {
                            if (isTop) Prefs.setTopSlotId(carContext, slotIdx, id)
                            else Prefs.setBottomSlotId(carContext, slotIdx, id)
                            CarToast.makeText(carContext, shortName, CarToast.LENGTH_SHORT).show()
                            screenManager.popToRoot()
                        }
                        .build()
                )
            }
        }

        if (totalPages > 1) {
            val nextPageNum = ((page + 1) % totalPages) + 1
            list.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Далее → (стр. $nextPageNum из $totalPages)", "Next page → ($nextPageNum / $totalPages)"))
                    .setOnClickListener {
                        page = (page + 1) % totalPages
                        invalidate()
                    }
                    .build()
            )
        }

        val catTitle = S.t(carContext, category.ru, category.en)
        val title = if (totalPages > 1) "$catTitle (${page + 1}/$totalPages)" else catTitle

        return ListTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class ProfilePickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val cur = Prefs.getCarProfile(carContext)
        val list = ItemList.Builder()
        CarProfile.values().forEach { p ->
            list.addItem(
                Row.Builder()
                    .setTitle(if (p == cur) "✓ ${S.profileTitle(carContext, p)}" else S.profileTitle(carContext, p))
                    .addText(S.profileSubtitle(carContext, p))
                    .setOnClickListener {
                        Prefs.setCarProfile(carContext, p, applyPresetPids = true)
                        CarToast.makeText(carContext, S.profileTitle(carContext, p), CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Профиль автомобиля", "Vehicle Profile"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class AppearanceScreen(carContext: CarContext) : Screen(carContext) {
    private val boostSteps = listOf(1.0, 1.2, 1.5, 1.8, 2.0, 2.5, 3.0)

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { invalidate() }
        })
    }

    override fun onGetTemplate(): Template {
        val grid = Prefs.getGridCount(carContext)
        val cw = Prefs.getCoolwalkCount(carContext)
        val boostMax = Prefs.getBoostMaxBar(carContext)
        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Стиль дизайна", "Design Style"))
                    .addText(S.styleTitle(carContext, Prefs.getStyle(carContext)))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(StylePickerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Цветовая тема", "Color Theme"))
                    .addText(S.themeTitle(carContext, Prefs.getTheme(carContext)))
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(ThemePickerScreen(carContext)) }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Сетка полного экрана: ${grid}×${grid}", "Fullscreen Grid: ${grid}×${grid}"))
                    .addText(S.t(carContext, "Нажмите для переключения между 3×3 и 4×4", "Tap to switch between 3×3 and 4×4"))
                    .setOnClickListener {
                        Prefs.setGridCount(carContext, if (grid == 3) 4 else 3)
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Плитки в малом Coolwalk: $cw", "Compact Coolwalk Tiles: $cw"))
                    .addText(S.t(carContext, "Нажмите для переключения: 4, 6 или 8 плиток", "Tap to cycle: 4, 6 or 8 tiles"))
                    .setOnClickListener {
                        Prefs.setCoolwalkCount(carContext, when (cw) { 4 -> 6; 6 -> 8; else -> 4 })
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, String.format(Locale.US, "Шкала наддува: до %.1f bar", boostMax), String.format(Locale.US, "Boost Scale: max %.1f bar", boostMax)))
                    .addText(S.t(carContext, "Нажмите для смены: 1.0 → 1.5 → 2.0 → 3.0 bar", "Tap to cycle: 1.0 → 1.5 → 2.0 → 3.0 bar"))
                    .setOnClickListener {
                        val next = boostSteps.firstOrNull { it > boostMax + 0.05 } ?: boostSteps.first()
                        Prefs.setBoostMaxBar(carContext, next)
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Язык интерфейса", "Interface Language"))
                    .addText(Prefs.getLang(carContext).nativeName)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(LanguagePickerScreen(carContext)) }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Оформление, шкалы и язык", "Appearance, Scales & Language"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class ThemePickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val cur = Prefs.getTheme(carContext)
        val list = ItemList.Builder()
        DashTheme.values().forEach { t ->
            list.addItem(
                Row.Builder()
                    .setTitle(if (t == cur) "✓ ${S.themeTitle(carContext, t)}" else S.themeTitle(carContext, t))
                    .setOnClickListener {
                        Prefs.setTheme(carContext, t)
                        CarToast.makeText(carContext, S.themeTitle(carContext, t), CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Цветовая тема", "Color Theme"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class StylePickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val cur = Prefs.getStyle(carContext)
        val list = ItemList.Builder()
        DashStyle.values().forEach { st ->
            val label = S.styleTitle(carContext, st)
            list.addItem(
                Row.Builder()
                    .setTitle(if (st == cur) "✓ $label" else label)
                    .setOnClickListener {
                        Prefs.setStyle(carContext, st)
                        CarToast.makeText(carContext, label, CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Стиль дизайна", "Design Style"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class LanguagePickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val cur = Prefs.getLang(carContext)
        val list = ItemList.Builder()
        AppLang.values().forEach { l ->
            list.addItem(
                Row.Builder()
                    .setTitle(if (l == cur) "✓ ${l.nativeName}" else l.nativeName)
                    .setOnClickListener {
                        Prefs.setLang(carContext, l)
                        CarToast.makeText(carContext, l.nativeName, CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Язык интерфейса", "Interface Language"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class ExtraSettingsScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Сбросить пик наддува", "Reset Boost Peak"))
                    .addText(String.format(Locale.US, "%.2f bar", ObdManager.peakBoost))
                    .setOnClickListener {
                        ObdManager.resetPeakBoost()
                        CarToast.makeText(carContext, S.t(carContext, "Пик наддува сброшен", "Boost peak reset"), CarToast.LENGTH_SHORT).show()
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Сбросить расход (поездка)", "Reset Trip Fuel"))
                    .addText(ObdManager.getFuelSummaryText(carContext))
                    .setOnClickListener {
                        ObdManager.resetTripFuel(carContext)
                        CarToast.makeText(carContext, S.t(carContext, "Расход поездки сброшен", "Trip fuel reset"), CarToast.LENGTH_SHORT).show()
                        invalidate()
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Автоподключение к OBD-II", "Auto-connect OBD-II"))
                    .setToggle(
                        Toggle.Builder { c -> Prefs.setAutoConnect(carContext, c); invalidate() }
                            .setChecked(Prefs.isAutoConnect(carContext)).build()
                    )
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Плеер в полноэкранном режиме", "Show Player in Fullscreen"))
                    .setToggle(
                        Toggle.Builder { c -> Prefs.setShowPlayer(carContext, c); invalidate() }
                            .setChecked(Prefs.isShowPlayer(carContext)).build()
                    )
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Цветовая градация температур", "Thermal Color Gradient"))
                    .setToggle(
                        Toggle.Builder { c -> Prefs.setTempColoring(carContext, c); invalidate() }
                            .setChecked(Prefs.isTempColoring(carContext)).build()
                    )
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Демонстрационный режим", "Demo Mode"))
                    .setToggle(
                        Toggle.Builder { c ->
                            Prefs.setDemoMode(carContext, c)
                            ObdManager.syncDemoState(carContext)
                            invalidate()
                        }.setChecked(Prefs.isDemoMode(carContext)).build()
                    )
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Дополнительные параметры", "Additional Options"))
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }
}

class AdapterPickerScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val builder = ItemList.Builder()
        if (!ObdManager.hasBtPermission(carContext)) {
            builder.addItem(
                Row.Builder()
                    .setTitle(S.t(carContext, "Нет доступа к Bluetooth", "Bluetooth Permission Required"))
                    .addText(S.t(carContext, "Откройте BimmerDesk на смартфоне и выдайте права", "Open BimmerDesk on your phone to grant access"))
                    .build()
            )
        } else {
            val devices = ObdManager.getPairedDevices(carContext).take(6)
            if (devices.isEmpty()) {
                builder.addItem(
                    Row.Builder()
                        .setTitle(S.t(carContext, "Нет сопряжённых устройств", "No Paired Devices"))
                        .addText(S.t(carContext, "Подключите OBD-адаптер в настройках Bluetooth", "Pair your OBD adapter in Bluetooth settings"))
                        .build()
                )
            } else {
                val saved = Prefs.getAdapterAddress(carContext)
                devices.forEach { (name, addr) ->
                    builder.addItem(
                        Row.Builder()
                            .setTitle(if (addr == saved) "✓ $name" else name)
                            .addText(addr)
                            .setOnClickListener {
                                Prefs.setAdapter(carContext, name, addr)
                                Prefs.setDemoMode(carContext, false)
                                ObdManager.disconnect()
                                ObdManager.connect(carContext)
                                CarToast.makeText(carContext, S.t(carContext, "Выбран: $name", "Selected: $name"), CarToast.LENGTH_SHORT).show()
                                screenManager.pop()
                            }
                            .build()
                    )
                }
            }
        }
        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Выбор адаптера Bluetooth", "Bluetooth Adapter"))
            .setHeaderAction(Action.BACK)
            .setSingleList(builder.build())
            .build()
    }
}