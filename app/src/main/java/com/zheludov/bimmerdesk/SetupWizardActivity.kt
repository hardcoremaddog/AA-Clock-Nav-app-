// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

class SetupWizardActivity : Activity() {

    private val totalSteps = 7
    private var currentStep = 0
    private var pendingNotifCheck = false
    private var isScanningSensors = false

    private lateinit var stepCounterTv: TextView
    private lateinit var progressRow: LinearLayout
    private lateinit var contentBox: LinearLayout
    private lateinit var backBtn: Button
    private lateinit var nextBtn: Button

    private var cityInput: EditText? = null
    private var tankInput: EditText? = null
    private var yandexInput: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildShell()
        renderStep()
    }

    override fun onResume() {
        super.onResume()
        MediaManager.init(this)
        if (currentStep == 2) {
            renderStep()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 16, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
        }

        val stripe = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4))
        }
        listOf("#00A8E8", "#16409E", "#E2231A").forEach { hex ->
            stripe.addView(View(this).apply {
                setBackgroundColor(Color.parseColor(hex))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            })
        }
        root.addView(stripe)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(10))
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "BimmerDesk"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        stepCounterTv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
        }
        titleRow.addView(stepCounterTv)
        topBar.addView(titleRow)

        progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(5)
            ).apply { topMargin = dp(12) }
        }
        topBar.addView(progressRow)
        root.addView(topBar)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        scroll.addView(contentBox)
        root.addView(scroll)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0D1119"))
            setPadding(dp(20), dp(14), dp(20), dp(20))
        }
        backBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg("#161D2B", "#2A364F", 14)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
            setOnClickListener {
                saveInputsIfOnStep5()
                if (currentStep > 0) {
                    currentStep--
                    renderStep()
                }
            }
        }
        nextBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg("#1D64F2", "#3B82F6", 14)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f).apply { leftMargin = dp(8) }
            setOnClickListener {
                saveInputsIfOnStep5()
                if (currentStep < totalSteps - 1) {
                    currentStep++
                    renderStep()
                } else {
                    finishWizard(openDashboard = true)
                }
            }
        }
        footer.addView(backBtn)
        footer.addView(nextBtn)
        root.addView(footer)

        setContentView(root)
    }

    private fun saveInputsIfOnStep5() {
        if (currentStep != 5) return
        cityInput?.text?.toString()?.let { Prefs.setCity(this, it) }
        tankInput?.text?.toString()?.replace(',', '.')?.toDoubleOrNull()?.let { Prefs.setTankCapacity(this, it) }
        yandexInput?.text?.toString()?.let { Prefs.setYandexKey(this, it) }
        WeatherManager.refreshIfNeeded(this, force = true)
    }

    private fun renderStep() {
        cityInput = null
        tankInput = null
        yandexInput = null

        stepCounterTv.text = S.t(this, "Шаг ${currentStep + 1} из $totalSteps", "Step ${currentStep + 1} of $totalSteps")

        progressRow.removeAllViews()
        for (i in 0 until totalSteps) {
            progressRow.addView(View(this).apply {
                background = roundedBg(if (i <= currentStep) "#00A8E8" else "#1D2638", null, 4)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i < totalSteps - 1) rightMargin = dp(5)
                }
            })
        }

        backBtn.text = S.t(this, "← Назад", "← Back")
        backBtn.visibility = if (currentStep == 0) View.GONE else View.VISIBLE

        nextBtn.text = when (currentStep) {
            totalSteps - 1 -> S.t(this, "Запустить дашборд ▶", "Launch Dashboard ▶")
            else -> S.t(this, "Далее →", "Next →")
        }

        contentBox.removeAllViews()

        when (currentStep) {
            0 -> renderStepLanguage()
            1 -> renderStepProfile()
            2 -> renderStepPermissionsAndAdapter()
            3 -> renderStepAppearance()
            4 -> renderStepSensors()
            5 -> renderStepWeatherAndTank()
            6 -> renderStepFinish()
        }
    }

    private fun addHeader(title: String, subtitle: String) {
        contentBox.addView(TextView(this).apply {
            text = title
            textSize = 23f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(6))
        })
        contentBox.addView(TextView(this).apply {
            text = subtitle
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(18))
        })
    }

    private fun addSelectCard(
        title: String,
        subtitle: String,
        selected: Boolean,
        swatchHexes: List<String> = emptyList(),
        onClick: () -> Unit
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (selected) {
                roundedBg("#152542", "#00A8E8", 16, 2)
            } else {
                roundedBg("#121722", "#222B3E", 16, 1)
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { onClick() }
        }

        if (swatchHexes.isNotEmpty()) {
            val sw = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(14) }
            }
            swatchHexes.forEach { hex ->
                sw.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor(hex))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                })
            }
            card.addView(sw)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        if (subtitle.isNotBlank()) {
            textCol.addView(TextView(this).apply {
                text = subtitle
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(3), 0, 0)
            })
        }
        card.addView(textCol)

        card.addView(TextView(this).apply {
            text = if (selected) "✓" else ""
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00A8E8"))
            setPadding(dp(10), 0, 0, 0)
        })

        contentBox.addView(card)
    }

    private fun addSectionLabel(text: String) {
        contentBox.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(12), 0, dp(8))
        })
    }

    private fun orientationLabel(o: PhoneOrientation): String = when (o) {
        PhoneOrientation.LANDSCAPE -> S.t(this, "Альбомная", "Landscape")
        PhoneOrientation.PORTRAIT -> S.t(this, "Портретная", "Portrait")
        PhoneOrientation.AUTO -> S.t(this, "Авто", "Auto")
    }

    // === Шаг 1: Язык ===
    private fun renderStepLanguage() {
        addHeader(
            S.t(this, "Добро пожаловать в BimmerDesk", "Welcome to BimmerDesk"),
            S.t(
                this,
                "Настроим приборную панель за пару минут — она работает и в Android Auto, и прямо на экране смартфона. Выберите язык интерфейса:",
                "Let's configure your dashboard in a couple of minutes — it works both in Android Auto and directly on your phone. Choose your language:"
            )
        )
        val cur = Prefs.getLang(this)
        AppLang.values().forEach { lang ->
            val sub = if (lang == AppLang.RU) "Русский интерфейс на телефоне и в авто" else "English interface on phone & head unit"
            addSelectCard(lang.nativeName, sub, lang == cur) {
                Prefs.setLang(this, lang)
                renderStep()
            }
        }
    }

    // === Шаг 2: Профиль автомобиля ===
    private fun renderStepProfile() {
        addHeader(
            S.t(this, "Профиль автомобиля", "Vehicle Profile"),
            S.t(
                this,
                "Профиль задаёт пресеты расширенных блоков UDS (АКПП, климат/салон) поверх стандартного OBD-II.",
                "The profile sets extended UDS presets (transmission, cabin climate) on top of standard OBD-II."
            )
        )
        val cur = Prefs.getCarProfile(this)
        CarProfile.values().forEach { p ->
            addSelectCard(S.profileTitle(this, p), S.profileSubtitle(this, p), p == cur) {
                Prefs.setCarProfile(this, p, applyPresetPids = true)
                renderStep()
            }
        }
    }

    // === Шаг 3: Разрешения, OBD-адаптер и Демо ===
    private fun renderStepPermissionsAndAdapter() {
        addHeader(
            S.t(this, "Подключение и разрешения", "Permissions & OBD-II Adapter"),
            S.t(
                this,
                "Выдайте права для чтения OBD-II по Bluetooth и показа обложек треков. Если адаптера сейчас нет под рукой, включите Демо-режим.",
                "Grant permissions for Bluetooth OBD-II telemetry and media artwork. If you don't have an adapter handy yet, enable Demo Mode."
            )
        )

        val btOk = ObdManager.hasBtPermission(this)
        addSelectCard(
            S.t(this, "1. Доступ к Bluetooth", "1. Bluetooth Permission"),
            if (btOk) S.t(this, "Разрешение выдано", "Permission granted")
            else S.t(this, "Нажмите, чтобы разрешить поиск и подключение OBD-II", "Tap to allow OBD-II connection"),
            btOk
        ) {
            if (Build.VERSION.SDK_INT >= 31) {
                requestPermissions(
                    arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
                    201
                )
            } else {
                renderStep()
            }
        }

        val savedAdapter = Prefs.getAdapterName(this)
        addSelectCard(
            S.t(this, "2. Bluetooth-адаптер OBD-II", "2. OBD-II Bluetooth Adapter"),
            if (savedAdapter.isNotBlank()) savedAdapter
            else S.t(this, "Нажмите, чтобы выбрать сопряжённый vLinker / ELM327", "Tap to pick your paired vLinker / ELM327"),
            savedAdapter.isNotBlank()
        ) {
            pickAdapterDialog()
        }

        val mediaOk = MediaManager.hasNotificationAccess(this)
        addSelectCard(
            S.t(this, "3. Доступ к медиа (уведомления)", "3. Media Access (Notifications)"),
            if (mediaOk) S.t(this, "Активен — обложки и управление плеером работают", "Active — album art & playback controls enabled")
            else S.t(this, "Нажмите и включите тумблер для BimmerDesk", "Tap and enable the toggle for BimmerDesk"),
            mediaOk
                        ) {
            pendingNotifCheck = true
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                pendingNotifCheck = false
                Toast.makeText(this, S.t(this, "Откройте Настройки → Доступ к уведомлениям", "Open Settings → Notification Access"), Toast.LENGTH_LONG).show()
            }
        }

        val scannedCnt = Prefs.getSupportedSensors(this).size
        val scanSub = when {
            isScanningSensors -> S.t(this, "Подключение к адаптеру и опрос ЭБУ...", "Connecting to adapter and querying ECUs...")
            scannedCnt > 0 -> S.t(this, "Найдено датчиков: $scannedCnt (сохранено для Демо)", "Sensors detected: $scannedCnt (saved for Demo)")
            else -> S.t(this, "Определит доступные PID и сохранит профиль для Демо", "Detects supported PIDs and saves Demo profile")
        }
        addSelectCard(
            if (isScanningSensors) S.t(this, "4. Сканирую датчики авто...", "4. Scanning Vehicle Sensors...")
            else S.t(this, "4. Сканировать датчики авто (опционально)", "4. Scan Vehicle Sensors (optional)"),
            scanSub,
            scannedCnt > 0 && !isScanningSensors
        ) {
            if (isScanningSensors) return@addSelectCard
            if (Prefs.getAdapterAddress(this).isBlank()) {
                Toast.makeText(this, S.t(this, "Сначала выберите адаптер Bluetooth (пункт 2)", "Select a Bluetooth adapter first (step 2)"), Toast.LENGTH_LONG).show()
                return@addSelectCard
            }
            isScanningSensors = true
            renderStep()
            ObdManager.scanVehicleSensors(this) { result ->
                runOnUiThread {
                    isScanningSensors = false
                    val msg = if (result.error != null) {
                        result.error
                    } else {
                        S.t(
                            this,
                            "Готово! Найдено датчиков: ${result.foundIds.size} (сохранено для Демо)",
                            "Done! Sensors found: ${result.foundIds.size} (saved for Demo)"
                        )
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    renderStep()
                }
            }
        }

        val demoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#121722", "#222B3E", 16)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        demoCard.addView(Switch(this).apply {
            text = S.t(this@SetupWizardActivity, "Включить демонстрационный режим (тест без авто)", "Enable Demo Mode (test without car)")
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = Prefs.isDemoMode(this@SetupWizardActivity)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setDemoMode(this@SetupWizardActivity, checked)
                ObdManager.syncDemoState(this@SetupWizardActivity)
            }
        })
        contentBox.addView(demoCard)
    }

    // === Шаг 4: Оформление, сетка и ориентация смартфона ===
    private fun renderStepAppearance() {
        addHeader(
            S.t(this, "Стиль, сетка и ориентация", "Theme, Grid & Orientation"),
            S.t(
                this,
                "Выберите цветовую тему, количество датчиков и ориентацию экрана при запуске на смартфоне.",
                "Choose a color theme, sensor count, and screen orientation when using the phone dashboard."
            )
        )

        addSectionLabel(S.t(this, "Режим экрана", "Screen Mode"))
        val curMode = Prefs.getDashMode(this)
        DashMode.values().forEach { mode ->
            val mSub = when (mode) {
                DashMode.TELEMETRY -> S.t(this, "Сетка датчиков OBD-II + плеер и погода", "OBD-II gauge grid + player & weather")
                DashMode.LOUNGE -> S.t(this, "Минималистичные часы, дата и погода", "Clean clock, date & weather")
                DashMode.SPORT_DRAG -> S.t(this, "Shift-Light, передача ZF 8HP и таймер 0–100 / 100–200", "Shift-Light, ZF 8HP gear & 0–100 / 100–200 timer")
                DashMode.DYNO -> S.t(this, "G-Force радар, BMW Sport Л.С./Нм и график наддува", "G-Force radar, BMW Sport HP/Nm & boost sparkline")
                DashMode.VIDEO -> S.t(this, "YouTube, IPTV-плейлисты и локальные видео", "YouTube, IPTV playlists & local videos")
            }
            addSelectCard(S.modeTitle(this, mode), mSub, mode == curMode) {
                Prefs.setDashMode(this, mode)
                renderStep()
            }
        }

        addSectionLabel(S.t(this, "Стиль дизайна", "Design Style"))
        val curStyle = Prefs.getStyle(this)
        DashStyle.values().forEach { st ->
            val sub = when (st) {
                DashStyle.STANDARD -> S.t(this, "Карточки, дуги и шкалы с засечкой пика", "Framed cards, arcs & peak gauge notch")
                DashStyle.MINIMAL -> S.t(this, "Открытые неоновые кольца без рамок", "Frameless neon rings & clean layout")
                DashStyle.CONTRAST -> S.t(this, "Чёткие шкалы в стиле BMW Sport без размытия — максимум резкости в AA", "Crisp BMW Sport-style dials without blur — maximum sharpness in AA")
                DashStyle.SPORT_DIALS -> S.t(this, "Круглые аналого-цифровые шкалы со стрелкой (BMW / Porsche)", "Analog-digital circular dials with needle (BMW / Porsche)")
                DashStyle.PRO_BARS -> S.t(this, "Широкие полосы с MIN/MAX за поездку (Audi / Car Scanner Pro)", "Wide segmented bars with trip MIN/MAX (Audi / Car Scanner Pro)")
            }
            addSelectCard(S.styleTitle(this, st), sub, st == curStyle) {
                Prefs.setStyle(this, st)
                renderStep()
            }
        }

        addSectionLabel(S.t(this, "Цветовая тема", "Color Theme"))
        val curTheme = Prefs.getTheme(this)
        val swatches = mapOf(
            DashTheme.TRICOLOR to listOf("#00A8E8", "#16409E", "#E2231A"),
            DashTheme.AMBER to listOf("#FF7A14", "#C45A0A", "#331604"),
            DashTheme.SPORT_BLUE to listOf("#00A8FF", "#16409E", "#09101C"),
            DashTheme.STRICT_BW to listOf("#FFFFFF", "#6E7681", "#121212")
        )
        DashTheme.values().forEach { th ->
            addSelectCard(S.themeTitle(this, th), "", th == curTheme, swatches[th] ?: emptyList()) {
                Prefs.setTheme(this, th)
                renderStep()
            }
        }

        addSectionLabel(S.t(this, "Сетка полного экрана", "Fullscreen Grid"))
        val grid = Prefs.getGridCount(this)
        addSelectCard(
            S.t(this, "3×3 (6 датчиков)", "3×3 (6 sensors)"),
            S.t(this, "3 крупные круглые шкалы сверху + 3 показателя снизу", "3 large circular gauges + 3 bottom values"),
            grid == 3
        ) { Prefs.setGridCount(this, 3); renderStep() }

        addSelectCard(
            S.t(this, "4×4 (8 датчиков)", "4×4 (8 sensors)"),
            S.t(this, "4 круглые шкалы сверху + 4 показателя снизу", "4 circular gauges + 4 bottom values"),
            grid == 4
        ) { Prefs.setGridCount(this, 4); renderStep() }

        addSectionLabel(S.t(this, "Малая плитка Coolwalk (Android Auto)", "Compact Coolwalk Tile (Android Auto)"))
        val cw = Prefs.getCoolwalkCount(this)
        val cwRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(4, 6, 8).forEachIndexed { i, cnt ->
            cwRow.addView(Button(this).apply {
                text = S.t(this@SetupWizardActivity, "$cnt плиток", "$cnt tiles")
                isAllCaps = false
                setTextColor(if (cw == cnt) Color.WHITE else Color.parseColor("#94A3B8"))
                background = if (cw == cnt) roundedBg("#1D4ED8", "#00A8E8", 12, 2) else roundedBg("#121722", "#222B3E", 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) leftMargin = dp(6)
                }
                setOnClickListener { Prefs.setCoolwalkCount(this@SetupWizardActivity, cnt); renderStep() }
            })
        }
        contentBox.addView(cwRow)

        addSectionLabel(S.t(this, "Ориентация дашборда на смартфоне", "Phone Dashboard Orientation"))
        val curOrient = Prefs.getPhoneOrientation(this)
        val orientRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        PhoneOrientation.values().forEachIndexed { i, orient ->
            orientRow.addView(Button(this).apply {
                text = orientationLabel(orient)
                isAllCaps = false
                textSize = 13f
                setTextColor(if (curOrient == orient) Color.WHITE else Color.parseColor("#94A3B8"))
                background = if (curOrient == orient) roundedBg("#1D4ED8", "#00A8E8", 12, 2) else roundedBg("#121722", "#222B3E", 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) leftMargin = dp(6)
                }
                setOnClickListener { Prefs.setPhoneOrientation(this@SetupWizardActivity, orient); renderStep() }
            })
        }
        contentBox.addView(orientRow)

        val optsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#121722", "#222B3E", 16)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        optsCard.addView(Switch(this).apply {
            text = S.t(this@SetupWizardActivity, "Показывать карточку плеера справа", "Show media player card on the right")
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = Prefs.isShowPlayer(this@SetupWizardActivity)
            setOnCheckedChangeListener { _, v -> Prefs.setShowPlayer(this@SetupWizardActivity, v) }
        })
        optsCard.addView(Switch(this).apply {
            text = S.t(this@SetupWizardActivity, "Плавная окраска температур (синий → амбер → красный)", "Smooth thermal colors (blue → amber → red)")
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = Prefs.isTempColoring(this@SetupWizardActivity)
            setPadding(0, dp(8), 0, 0)
            setOnCheckedChangeListener { _, v -> Prefs.setTempColoring(this@SetupWizardActivity, v) }
        })
        contentBox.addView(optsCard)
    }

    // === Шаг 5: Выбор датчиков и длина шкалы наддува ===
    private fun renderStepSensors() {
        val grid = Prefs.getGridCount(this)
        addHeader(
            S.t(this, "Датчики и шкала наддува", "Sensors & Boost Scale"),
            S.t(
                this,
                "Нажмите на любой слот, чтобы назначить нужный датчик, и задайте предел шкалы наддува под ваш двигатель.",
                "Tap any slot to assign a sensor, and set the boost gauge max range for your engine."
            )
        )

        // Ползунок длины шкалы наддува (0.8 .. 3.0 bar)
        val boostCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#121722", "#222B3E", 16)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        }
        val curBoost = Prefs.getBoostMaxBar(this)
        val boostValTv = TextView(this).apply {
            text = S.t(this@SetupWizardActivity, String.format(Locale.US, "Максимум шкалы наддува: %.1f bar", curBoost), String.format(Locale.US, "Boost Gauge Max: %.1f bar", curBoost))
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val boostSubTv = TextView(this).apply {
            text = S.t(this@SetupWizardActivity, String.format(Locale.US, "Красная зона с %.2f bar (80%% шкалы)", curBoost * 0.8), String.format(Locale.US, "Red alert above %.2f bar (80%% of scale)", curBoost * 0.8))
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(2), 0, dp(10))
        }
        val seekBar = SeekBar(this).apply {
            max = 22 // 0.8 + 0..22 * 0.1 = 0.8..3.0 bar
            progress = ((curBoost - 0.8) * 10.0).roundToInt().coerceIn(0, 22)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = 0.8 + prog * 0.1
                    Prefs.setBoostMaxBar(this@SetupWizardActivity, v)
                    boostValTv.text = S.t(this@SetupWizardActivity, String.format(Locale.US, "Максимум шкалы наддува: %.1f bar", v), String.format(Locale.US, "Boost Gauge Max: %.1f bar", v))
                    boostSubTv.text = S.t(this@SetupWizardActivity, String.format(Locale.US, "Красная зона с %.2f bar (80%% шкалы)", v * 0.8), String.format(Locale.US, "Red alert above %.2f bar (80%% of scale)", v * 0.8))
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val rangeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), 0)
        }
        rangeRow.addView(TextView(this).apply {
            text = "0.8 bar"
            textSize = 11f
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rangeRow.addView(TextView(this).apply {
            text = "1.5 bar"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rangeRow.addView(TextView(this).apply {
            text = "3.0 bar"
            textSize = 11f
            gravity = Gravity.END
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        boostCard.addView(boostValTv)
        boostCard.addView(boostSubTv)
        boostCard.addView(seekBar)
        boostCard.addView(rangeRow)
        contentBox.addView(boostCard)

        addSectionLabel(S.t(this, "Верхний ряд (круглые шкалы)", "Top Row (Circular Gauges)"))
        val topIds = Prefs.getTopSlotIds(this)
        for (i in 0 until grid) {
            addSelectCard(
                S.t(this, "Шкала ${i + 1}: ${S.slotShortTitle(this, topIds[i])}", "Gauge ${i + 1}: ${S.slotShortTitle(this, topIds[i])}"),
                S.slotFullTitle(this, topIds[i]),
                false
            ) { pickSensorDialog(isTop = true, slotIdx = i) }
        }

        addSectionLabel(S.t(this, "Нижняя строка показателей", "Bottom Telemetry Bar"))
        val botIds = Prefs.getBottomSlotIds(this)
        for (i in 0 until grid) {
            addSelectCard(
                S.t(this, "Слот ${i + 1}: ${S.slotShortTitle(this, botIds[i])}", "Slot ${i + 1}: ${S.slotShortTitle(this, botIds[i])}"),
                S.slotFullTitle(this, botIds[i]),
                false
            ) { pickSensorDialog(isTop = false, slotIdx = i) }
        }
    }

    // === Шаг 6: Погода и бак ===
    private fun renderStepWeatherAndTank() {
        addHeader(
            S.t(this, "Погода и топливный бак", "Weather & Fuel Tank"),
            S.t(
                this,
                "Погода загружается по названию города без использования GPS. Объём бака нужен для расчёта остатка и свободного места в литрах.",
                "Weather loads by city name with zero GPS usage. Tank capacity is used to calculate fuel remaining and free space in liters."
            )
        )

        fun input(valStr: String, hint: String, num: Boolean = false) = EditText(this).apply {
            setText(valStr)
            this.hint = hint
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#556072"))
            background = roundedBg("#121722", "#263147", 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            if (num) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }

        addSectionLabel(S.t(this, "Город для прогноза погоды", "City for Weather"))
        cityInput = input(Prefs.getCity(this), S.t(this, "Например: Москва", "e.g. Munich"))
        contentBox.addView(cityInput)

        addSectionLabel(S.t(this, "Объём топливного бака (литров)", "Fuel Tank Capacity (Liters)"))
        tankInput = input(Prefs.getTankCapacity(this).toInt().toString(), "60", num = true)
        contentBox.addView(tankInput)

        val presets = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        listOf(52, 60, 68, 85).forEachIndexed { idx, liters ->
            presets.addView(Button(this).apply {
                text = "$liters ${S.unitLiters(this@SetupWizardActivity)}"
                isAllCaps = false
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                background = roundedBg("#161D2B", "#263147", 10)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = dp(6)
                }
                setOnClickListener {
                    tankInput?.setText(liters.toString())
                    Prefs.setTankCapacity(this@SetupWizardActivity, liters.toDouble())
                }
            })
        }
        contentBox.addView(presets)

        addSectionLabel(S.t(this, "API-ключ Яндекс.Погоды (опционально)", "Yandex Weather API Key (optional)"))
        yandexInput = input(Prefs.getYandexKey(this), S.t(this, "Оставьте пустым для Open-Meteo", "Leave blank for Open-Meteo"))
        contentBox.addView(yandexInput)
    }

    // === Шаг 7: Итог ===
    private fun renderStepFinish() {
        Prefs.setSetupCompleted(this, true)
        val grid = Prefs.getGridCount(this)
        val topList = Prefs.getTopSlotIds(this).take(grid).joinToString(" • ") { S.slotShortTitle(this, it) }
        val botList = Prefs.getBottomSlotIds(this).take(grid).joinToString(" • ") { S.slotShortTitle(this, it) }
        val adapter = Prefs.getAdapterName(this).ifBlank {
            if (Prefs.isDemoMode(this)) S.t(this, "Демо-режим", "Demo Mode") else S.t(this, "Не выбран", "Not selected")
        }

        addHeader(
            S.t(this, "Всё готово к поездке!", "All Set to Drive!"),
            S.t(
                this,
                "Настройки сохранены. Можно сразу запустить дашборд или перейти в подробные настройки.",
                "Your preferences are saved. Launch the dashboard right now or open detailed settings."
            )
        )

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#121722", "#00A8E8", 16, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) }
        }
        fun line(k: String, v: String) {
            summary.addView(TextView(this).apply {
                text = "$k:  $v"
                textSize = 14f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(0, dp(4), 0, dp(4))
            })
        }
        line(S.t(this, "Профиль", "Profile"), S.profileTitle(this, Prefs.getCarProfile(this)))
        line(S.t(this, "Адаптер", "Adapter"), adapter)
        line(S.t(this, "Режим экрана", "Screen Mode"), S.modeTitle(this, Prefs.getDashMode(this)))
        line(S.t(this, "Стиль и тема", "Style & Theme"), "${S.styleTitle(this, Prefs.getStyle(this))} • ${S.themeTitle(this, Prefs.getTheme(this))} • ${grid}×${grid}")
        line(S.t(this, "Ориентация", "Orientation"), orientationLabel(Prefs.getPhoneOrientation(this)))
        line(S.t(this, "Шкала наддува", "Boost Scale"), String.format(Locale.US, "до %.1f bar", Prefs.getBoostMaxBar(this)))
        line(S.t(this, "Шкалы", "Gauges"), topList)
        line(S.t(this, "Нижняя строка", "Bottom bar"), botList)
        line(S.t(this, "Город и бак", "City & Tank"), "${Prefs.getCity(this)} • ${Prefs.getTankCapacity(this).toInt()} ${S.unitLiters(this)}")
        contentBox.addView(summary)

        contentBox.addView(Button(this).apply {
            text = S.t(this@SetupWizardActivity, "Перейти в настройки", "Go to Settings")
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg("#161D2B", "#263147", 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { finishWizard(openDashboard = false) }
        })
    }

    private fun finishWizard(openDashboard: Boolean) {
        Prefs.setSetupCompleted(this, true)
        if (openDashboard) {
            startActivity(Intent(this, DashboardActivity::class.java))
        } else {
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra("from_dash", true)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
        }
        finish()
    }

    private fun pickAdapterDialog() {
        if (!ObdManager.hasBtPermission(this)) {
            Toast.makeText(this, S.t(this, "Сначала выдайте доступ к Bluetooth (пункт 1)", "Grant Bluetooth permission first (step 1)"), Toast.LENGTH_SHORT).show()
            return
        }
        val list = ObdManager.getPairedDevices(this)
        if (list.isEmpty()) {
            Toast.makeText(this, S.t(this, "Нет сопряжённых Bluetooth-устройств", "No paired Bluetooth devices"), Toast.LENGTH_SHORT).show()
            return
        }
        val names = list.map { "${it.first}\n${it.second}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(S.t(this, "Выбор адаптера OBD-II", "Select OBD-II Adapter"))
            .setItems(names) { _, which ->
                val (n, a) = list[which]
                Prefs.setAdapter(this, n, a)
                Prefs.setDemoMode(this, false)
                renderStep()
            }
            .show()
    }

    private fun pickSensorDialog(isTop: Boolean, slotIdx: Int) {
        val supported = Prefs.getSupportedSensors(this)
        val allIds = mutableListOf<String>()
        val allLabels = mutableListOf<String>()
        val orderedTypes = if (supported.isNotEmpty()) {
            SensorType.values().sortedByDescending { supported.contains(it.id) }
        } else {
            SensorType.values().toList()
        }
        orderedTypes.forEach {
            allIds.add(it.id)
            val prefix = if (supported.contains(it.id)) "✓ " else ""
            allLabels.add("$prefix${S.sensorFull(this, it)}")
        }
        Prefs.getCustomSensors(this).forEach {
            allIds.add(it.id)
            allLabels.add("${it.name} [${if (it.ecu.isBlank()) "OBD" else "UDS ${it.ecu}"}]")
        }
        AlertDialog.Builder(this)
            .setTitle(if (isTop) S.t(this, "Шкала ${slotIdx + 1}", "Gauge ${slotIdx + 1}") else S.t(this, "Нижний слот ${slotIdx + 1}", "Bottom Slot ${slotIdx + 1}"))
            .setItems(allLabels.toTypedArray()) { _, which ->
                if (isTop) Prefs.setTopSlotId(this, slotIdx, allIds[which])
                else Prefs.setBottomSlotId(this, slotIdx, allIds[which])
                renderStep()
            }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 201 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, S.t(this, "Доступ к Bluetooth выдан", "Bluetooth access granted"), Toast.LENGTH_SHORT).show()
        }
        renderStep()
    }
}