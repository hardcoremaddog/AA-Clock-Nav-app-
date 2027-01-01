// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdash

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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val drawLock = Any()

    @Volatile private var surface: Surface? = null
    @Volatile private var surfW = 0
    @Volatile private var surfH = 0
    @Volatile private var lastKnownPlaying: Boolean? = null
    private var setupLaunched = false
    private val visibleArea = Rect()

    private val onRedraw: () -> Unit = { mainHandler.post { drawNow() } }
    private val onMediaChange: () -> Unit = {
        mainHandler.post {
            val playing = MediaManager.getState(carContext).isPlaying
            if (lastKnownPlaying != playing) {
                lastKnownPlaying = playing
                invalidate()
            }
            drawNow()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            WeatherManager.refreshIfNeeded(carContext)
            drawNow()
            val delay = when {
                ObdManager.isBoostAlertActive() -> 85L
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
        Prefs.addListener(onRedraw)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                MediaManager.refreshSessions(carContext)
                mainHandler.removeCallbacks(ticker)
                mainHandler.post(ticker)
                drawNow()
                if (!setupLaunched && !Prefs.isSetupCompleted(carContext)) {
                    setupLaunched = true
                    mainHandler.post { screenManager.push(SetupOnPhoneScreen(carContext)) }
                }
            }
            override fun onPause(owner: LifecycleOwner) {
                mainHandler.removeCallbacks(ticker)
            }
            override fun onDestroy(owner: LifecycleOwner) {
                mainHandler.removeCallbacks(ticker)
                ObdManager.removeListeners(onRedraw, onRedraw)
                WeatherManager.removeListener(onRedraw)
                MediaManager.removeListener(onMediaChange)
                Prefs.removeListener(onRedraw)
            }
        })
    }

    private fun icon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    override fun onGetTemplate(): Template {
        val playing = MediaManager.getState(carContext).isPlaying
        lastKnownPlaying = playing

        val hasVis = visibleArea.width() > 40 && visibleArea.height() > 40
        val fullAspect = if (surfH > 0) (if (hasVis) visibleArea.width() else surfW.toFloat()) / surfH.toFloat() else 1.7f
        val hasRightCoolwalkCard = hasVis && (surfW - visibleArea.right) > surfW * 0.12f
        val isShiftedRightTile = hasVis && visibleArea.left > surfW * 0.30f
        val isSmallTile = fullAspect < 1.08f || (if (hasVis) visibleArea.width() else surfW.toFloat()) < 520f || isShiftedRightTile
        val isSplitCoolwalk = !isSmallTile && (hasRightCoolwalkCard || fullAspect < 1.62f)
        val showPlayerControls = renderer.isPlayerVisible(isSmallTile, isSplitCoolwalk)

        val stripBuilder = ActionStrip.Builder()
        if (showPlayerControls) {
            stripBuilder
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
        }
        val strip = stripBuilder
            .addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_aa_settings))
                    .setOnClickListener { screenManager.push(QuickMenuScreen(carContext)) }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(strip)
            .build()
    }

    override fun onSurfaceAvailable(sc: SurfaceContainer) {
        synchronized(drawLock) {
            surface = sc.surface
            surfW = sc.width
            surfH = sc.height
        }
        drawNow()
    }

    override fun onVisibleAreaChanged(area: Rect) {
        synchronized(drawLock) { visibleArea.set(area) }
        drawNow()
    }

    override fun onStableAreaChanged(area: Rect) {
        drawNow()
    }

    override fun onSurfaceDestroyed(sc: SurfaceContainer) {
        synchronized(drawLock) { surface = null }
    }

    private fun drawNow() {
        synchronized(drawLock) {
            val s = surface ?: return
            if (!s.isValid || surfW <= 0 || surfH <= 0) return
            try {
                val canvas = s.lockCanvas(null)
                try {
                    renderer.draw(canvas, surfW, surfH, visibleArea)
                } finally {
                    s.unlockCanvasAndPost(canvas)
                }
            } catch (_: Exception) {}
        }
    }
}

// === Первый запуск в Android Auto: просим завершить настройку на смартфоне и открываем мастер ===

class SetupOnPhoneScreen(carContext: CarContext) : Screen(carContext) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var launchedOnce = false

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
                    return
                }
                if (!launchedOnce) {
                    launchedOnce = true
                    openWizardOnPhone()
                }
            }
            override fun onDestroy(owner: LifecycleOwner) {
                Prefs.removeListener(onPrefsChanged)
            }
        })
    }

    private fun openWizardOnPhone() {
        try {
            val intent = Intent(carContext, SetupWizardActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            carContext.startActivity(intent)
        } catch (_: Exception) {}
    }

    override fun onGetTemplate(): Template {
        val msg = S.t(
            carContext,
            "Первоначальная настройка открыта на вашем смартфоне. Выберите язык, профиль автомобиля, адаптер OBD-II и датчики — после завершения дашборд откроется автоматически.",
            "Initial setup has been opened on your smartphone. Choose your language, vehicle profile, OBD-II adapter, and sensors — the dashboard will open automatically once finished."
        )
        return MessageTemplate.Builder(msg)
            .setTitle(S.t(carContext, "Проверьте экран смартфона", "Check Your Phone Screen"))
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle(S.t(carContext, "Открыть на телефоне", "Open on Phone"))
                    .setOnClickListener {
                        openWizardOnPhone()
                        CarToast.makeText(
                            carContext,
                            S.t(carContext, "Откройте BimmerDash на смартфоне", "Open BimmerDash on your phone"),
                            CarToast.LENGTH_SHORT
                        ).show()
                    }
                    .build()
            )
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
        val ms = MediaManager.getState(carContext)
        val w = WeatherManager.current
        val weatherSub = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}° ${S.weatherDesc(carContext, w.kind)} • ${w.windMs} ${S.unitMs(carContext)}"
        } else {
            Prefs.getCity(carContext)
        }
        val gridLabel = if (Prefs.getGridCount(carContext) == 4) "4×4" else "3×3"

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
                .setTitle(S.t(carContext, "Прогноз погоды", "Weather Forecast"))
                .addText(weatherSub)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(WeatherScreen(carContext)) }
                .build()
        )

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
                .setTitle(S.t(carContext, "Настройки дашборда", "Dashboard Settings"))
                .addText("${S.profileTitle(carContext, Prefs.getCarProfile(carContext))} • $gridLabel • OBD-II")
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(DashboardSettingsScreen(carContext)) }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle(S.t(carContext, "Управление и меню", "Controls & Menu"))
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

        val slotTitle = if (isTop) S.t(carContext, "Шкала {slotIdx + 1}", "Gauge {slotIdx + 1}")
        else S.t(carContext, "Слот {slotIdx + 1}", "Slot {slotIdx + 1}")

        return ListTemplate.Builder()
            .setTitle("slotTitle — " + S.t(carContext, "Категории", "Categories"))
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
        SensorType.INTAKE, SensorType.AMBIENT, SensorType.CATALYST -> SensorCategory.TEMPS
        SensorType.BOOST, SensorType.MAF, SensorType.BARO, SensorType.THROTTLE -> SensorCategory.BOOST_AIR
        SensorType.FUEL_REM, SensorType.FUEL_FREE, SensorType.FUEL_INST,
        SensorType.FUEL_TRIP, SensorType.FUEL_AVG, SensorType.FUEL_RAIL, SensorType.AFR -> SensorCategory.FUEL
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
                val tag = if (cs.ecu.isBlank()) "OBD {cs.pid}" else "UDS {cs.ecu}/{cs.pid}"
                allItems.add(Triple(cs.id, cs.name, "{cs.name} [tag]"))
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
                        .setTitle("prefixshortName")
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
                    .setTitle(S.t(carContext, "Далее → (стр. nextPageNum из totalPages)", "Next page → (nextPageNum / totalPages)"))
                    .setOnClickListener {
                        page = (page + 1) % totalPages
                        invalidate()
                    }
                    .build()
            )
        }

        val catTitle = S.t(carContext, category.ru, category.en)
        val title = if (totalPages > 1) "catTitle ({page + 1}/totalPages)" else catTitle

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
                    .addText(S.t(carContext, "Откройте BimmerDash на смартфоне и выдайте права", "Open BimmerDash on your phone to grant access"))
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