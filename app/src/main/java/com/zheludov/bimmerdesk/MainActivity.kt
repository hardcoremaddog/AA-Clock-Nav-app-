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
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {

    private data class StatusItemUi(val text: TextView, val checkMark: TextView)

    private lateinit var btRow: StatusItemUi
    private lateinit var adapterRow: StatusItemUi
    private lateinit var mediaRow: StatusItemUi
    private lateinit var profileRow: StatusItemUi
    private lateinit var obdConnectBtn: Button
    private lateinit var scanSensorsBtn: Button
    private lateinit var demoProfileTv: TextView
    private lateinit var resetCarProfileBtn: Button

    private lateinit var weatherRowTv: TextView
    private lateinit var fuelSummaryTv: TextView
    private lateinit var diagStatusTv: TextView
    private lateinit var udsLogTv: TextView
    private lateinit var boostValTv: TextView
    private lateinit var fontScaleValTv: TextView

    private lateinit var grid3Btn: Button
    private lateinit var grid4Btn: Button
    private lateinit var cw4Btn: Button
    private lateinit var cw6Btn: Button
    private lateinit var cw8Btn: Button
    private lateinit var orientBtns: Map<PhoneOrientation, Button>
    private lateinit var styleBtns: Map<DashStyle, Button>
    private lateinit var themeBtns: Map<DashTheme, Button>
    private lateinit var topSlotBtns: List<Button>
    private lateinit var bottomSlotBtns: List<Button>
    private lateinit var customListBox: LinearLayout
    private lateinit var engBox: LinearLayout

    private lateinit var modeBtns: Map<DashMode, Button>
    private lateinit var videoUrlEt: EditText
    private lateinit var iptvStatusTv: TextView
    private lateinit var pickIptvBtn: Button
    private lateinit var videoHudSwitch: Switch
    private lateinit var videoFillSwitch: Switch
    private lateinit var voiceAlertsSwitch: Switch
    private lateinit var shiftLightValTv: TextView
    private lateinit var dtcResultTv: TextView

    private lateinit var cityEt: EditText
    private lateinit var yandexEt: EditText
    private lateinit var tankEt: EditText
    private lateinit var fuelCorrEt: EditText
    private lateinit var atfPidEt: EditText
    private lateinit var atfOffsetEt: EditText
    private lateinit var cabinPidEt: EditText
    private lateinit var cabinScaleEt: EditText
    private lateinit var cabinOffsetEt: EditText
    private lateinit var probeEcuEt: EditText
    private lateinit var probePidEt: EditText

    private val weatherListener: () -> Unit = { runOnUiThread { updateWeatherUi() } }
    private var pendingNotifCheck = false
    private var isScanningSensors = false
    private var isReadingDtc = false
    private val obdStateListener: () -> Unit = { runOnUiThread { if (::obdConnectBtn.isInitialized) refreshAllUi() } }

    private fun isAutoLaunchDash(): Boolean =
        getSharedPreferences("bimmerdesk_prefs", MODE_PRIVATE).getBoolean("auto_launch_phone_dash", false)

    private fun setAutoLaunchDash(enabled: Boolean) {
        getSharedPreferences("bimmerdesk_prefs", MODE_PRIVATE)
            .edit().putBoolean("auto_launch_phone_dash", enabled).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val fromDash = intent?.getBooleanExtra("from_dash", false) ?: false

        if (!Prefs.isSetupCompleted(this)) {
            startActivity(Intent(this, SetupWizardActivity::class.java))
            finish()
            return
        }

        if (!fromDash && isAutoLaunchDash()) {
            startActivity(Intent(this, DashboardActivity::class.java))
            finish()
            return
        }

        buildUi()

        WeatherManager.addListener(weatherListener)
        WeatherManager.refreshIfNeeded(this)
        updateWeatherUi()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::obdConnectBtn.isInitialized) refreshAllUi()
    }

    override fun onResume() {
        super.onResume()
        MediaManager.init(this)
        ObdManager.addListeners(obdStateListener, {})
        if (::obdConnectBtn.isInitialized) refreshAllUi()
    }

    override fun onPause() {
        super.onPause()
        ObdManager.removeListeners(obdStateListener, {})
    }

    override fun onDestroy() {
        super.onDestroy()
        WeatherManager.removeListener(weatherListener)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun buildUi() {
        val root = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#090B10")) }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(40))
        }
        root.addView(container)

        val accentBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply {
                bottomMargin = dp(16)
            }
        }
        listOf("#00A8E8", "#16409E", "#E2231A").forEach { hex ->
            accentBar.addView(View(this).apply {
                setBackgroundColor(Color.parseColor(hex))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            })
        }
        container.addView(accentBar)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        headerRow.addView(TextView(this).apply {
            text = "BimmerDesk"
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        val langToggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg("#131823", "#263044", 20)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val curLang = Prefs.getLang(this)
        AppLang.values().forEach { lang ->
            val selected = lang == curLang
            langToggle.addView(TextView(this).apply {
                text = lang.code.uppercase()
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#8E9AAF"))
                background = if (selected) roundedBg("#1E5EFF", null, 16) else null
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    if (Prefs.getLang(this@MainActivity) != lang) {
                        Prefs.setLang(this@MainActivity, lang)
                        recreate()
                    }
                }
            })
        }
        headerRow.addView(langToggle)
        container.addView(headerRow)

        // Главная кнопка запуска дашборда
        container.addView(Button(this).apply {
            text = S.t(this@MainActivity, "▶   Запустить дашборд", "▶   Launch Dashboard")
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg("#0070C9", "#00A8E8", 16)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, DashboardActivity::class.java))
            }
        })

        fun createCard(title: String): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg("#121722", "#222B3E", 18)
                setPadding(dp(16), dp(16), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, dp(10))
            })
            container.addView(card)
            return card
        }

        // Строка статуса: если активно — зелёная галочка справа
        fun createStatusRow(parent: LinearLayout, onClick: () -> Unit): StatusItemUi {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#0C1018", "#1D2536", 12)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { onClick() }
            }
            val tv = TextView(this).apply {
                textSize = 14f
                setTextColor(Color.parseColor("#E2E8F0"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val check = TextView(this).apply {
                text = "\u2713"
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#22C55E"))
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, 0, 0)
            }
            wrap.addView(tv)
            wrap.addView(check)
            parent.addView(wrap)
            return StatusItemUi(tv, check)
        }

        fun primaryBtn(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg("#1D64F2", "#3B82F6", 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            setOnClickListener { onClick() }
        }

        fun secondaryBtn(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg("#161D2B", "#273247", 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }

        fun fieldLabel(text: String) = TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.parseColor("#8E9AAF"))
            setPadding(0, dp(10), 0, dp(4))
        }

        fun inputField(value: String, hint: String, num: Boolean = false) = EditText(this).apply {
            setText(value)
            this.hint = hint
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#556072"))
            background = roundedBg("#0B0E15", "#242D40", 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (num) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        }

        fun switchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = checked
            setPadding(0, dp(10), 0, dp(6))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

        // === Карточка 1: Состояние подключения ===
        val connCard = createCard(S.t(this, "Состояние подключения", "Connection Status"))
        btRow = createStatusRow(connCard) { requestBtPermission() }
        adapterRow = createStatusRow(connCard) { pickAdapter() }
        mediaRow = createStatusRow(connCard) { openNotificationAccess() }
        profileRow = createStatusRow(connCard) { pickCarProfile() }

        // Кнопка ручного подключения / отключения OBD-II прямо из настроек смартфона
        obdConnectBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(4) }
            setOnClickListener {
                val isConn = ObdManager.state == ObdManager.State.CONNECTED || ObdManager.state == ObdManager.State.CONNECTING
                if (isConn) {
                    ObdManager.disconnect()
                } else if (Prefs.getAdapterAddress(this@MainActivity).isBlank()) {
                    pickAdapter()
                } else {
                    Prefs.setDemoMode(this@MainActivity, false)
                    ObdManager.connect(this@MainActivity)
                }
                refreshAllUi()
            }
        }
        connCard.addView(obdConnectBtn)

        scanSensorsBtn = secondaryBtn("") {
            if (isScanningSensors) return@secondaryBtn
            if (Prefs.getAdapterAddress(this).isBlank()) {
                pickAdapter()
                return@secondaryBtn
            }
            isScanningSensors = true
            refreshAllUi()
            ObdManager.scanVehicleSensors(this) { result ->
                runOnUiThread {
                    isScanningSensors = false
                    if (::udsLogTv.isInitialized) udsLogTv.text = result.log
                    val msg = if (result.error != null) {
                        result.error
                    } else {
                        S.t(
                            this,
                            "Найдено датчиков: ${result.foundIds.size} (сохранено для Демо)",
                            "Sensors found: ${result.foundIds.size} (saved for Demo)"
                        )
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    refreshAllUi()
                }
            }
        }
        connCard.addView(scanSensorsBtn)

        connCard.addView(secondaryBtn(S.t(this, "Мастер быстрой настройки (7 шагов)", "Quick Setup Wizard (7 Steps)")) {
            startActivity(Intent(this, SetupWizardActivity::class.java))
        })

        // === Карточка Experimental: Режимы, IPTV, YouTube и Спорт ===
        val expCard = createCard(S.t(this, "Experimental: Режимы, IPTV, YouTube и Спорт", "Experimental: Modes, IPTV, YouTube & Sport"))

        expCard.addView(fieldLabel(S.t(this, "Режим экрана", "Screen Mode")))
        val modeRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modeRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val mMap = mutableMapOf<DashMode, Button>()
        DashMode.values().forEachIndexed { idx, mode ->
            val b = Button(this).apply {
                text = S.modeTitle(this@MainActivity, mode)
                isAllCaps = false
                textSize = 12f
                maxLines = 1
                setPadding(dp(6), dp(10), dp(6), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx != 0 && idx != 3) leftMargin = dp(5)
                }
                setOnClickListener {
                    Prefs.setDashMode(this@MainActivity, mode)
                    refreshAllUi()
                }
            }
            mMap[mode] = b
            if (idx < 3) modeRow1.addView(b) else modeRow2.addView(b)
        }
        modeBtns = mMap
        expCard.addView(modeRow1)
        expCard.addView(modeRow2)

        expCard.addView(fieldLabel(S.t(this, "YouTube / M3U8 / RTSP / Прямая ссылка", "YouTube / M3U8 / RTSP / Direct URL")))
        videoUrlEt = inputField("", "https://youtu.be/... / .m3u8 / rtsp://")
        expCard.addView(videoUrlEt)
        expCard.addView(primaryBtn(S.t(this, "▶   Смотреть сейчас", "▶   Watch Now")) {
            val url = videoUrlEt.text.toString().trim()
            if (url.isBlank()) {
                Toast.makeText(this, S.t(this, "Вставьте ссылку на видео или поток", "Enter a video or stream URL"), Toast.LENGTH_SHORT).show()
                return@primaryBtn
            }
            if (url.substringBefore('?').endsWith(".m3u", ignoreCase = true)) {
                IptvRepository.addPlaylistUrl(this, "IPTV", url)
                Toast.makeText(this, S.t(this, "Загрузка плейлиста M3U...", "Loading M3U playlist..."), Toast.LENGTH_SHORT).show()
                IptvRepository.refreshPlaylists(this) { count, err ->
                    runOnUiThread {
                        if (err != null) {
                            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, S.t(this, "Загружено каналов: $count", "Channels loaded: $count"), Toast.LENGTH_SHORT).show()
                            VideoEngine.playLastOrFirstIptvChannel(this)
                            startActivity(Intent(this, DashboardActivity::class.java))
                        }
                        refreshAllUi()
                    }
                }
                return@primaryBtn
            }
            VideoEngine.playSharedOrDirectUrl(this, url)
            Toast.makeText(this, S.t(this, "Загрузка потока...", "Loading stream..."), Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, DashboardActivity::class.java))
        })

        expCard.addView(fieldLabel(S.t(this, "IPTV плейлисты (M3U)", "IPTV Playlists (M3U)")))
        iptvStatusTv = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(2), 0, dp(4))
        }
        expCard.addView(iptvStatusTv)
        pickIptvBtn = primaryBtn(S.t(this, "Выбрать канал IPTV", "Pick IPTV Channel")) {
            IptvPickerDialog.show(this) { ch, idx ->
                VideoEngine.playIptvChannel(this, ch, idx)
                startActivity(Intent(this, DashboardActivity::class.java))
            }
        }
        expCard.addView(pickIptvBtn)
        expCard.addView(secondaryBtn(S.t(this, "Менеджер плейлистов M3U", "Manage M3U Playlists")) {
            IptvPlaylistManagerDialog.show(this) { refreshAllUi() }
        })
        expCard.addView(secondaryBtn(S.t(this, "+ Добавить IPTV плейлист (M3U URL)", "+ Add IPTV Playlist (M3U URL)")) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(10), dp(20), dp(4))
            }
            val nameEt = inputField("IPTV", S.t(this, "Название плейлиста", "Playlist name"))
            val urlEt = inputField("", "https://example.com/playlist.m3u")
            box.addView(nameEt)
            box.addView(urlEt.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
            AlertDialog.Builder(this)
                .setTitle(S.t(this, "Новый плейлист M3U", "New M3U Playlist"))
                .setView(box)
                .setPositiveButton(S.t(this, "Добавить и загрузить", "Add & Refresh")) { _, _ ->
                    val plUrl = urlEt.text.toString().trim()
                    if (plUrl.isBlank()) {
                        Toast.makeText(this, S.t(this, "Укажите URL плейлиста", "Enter playlist URL"), Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    IptvRepository.addPlaylistUrl(this, nameEt.text.toString().trim(), plUrl)
                    IptvRepository.refreshPlaylists(this) { count, err ->
                        runOnUiThread {
                            val msg = err ?: S.t(this, "Загружено каналов: $count", "Channels loaded: $count")
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                            refreshAllUi()
                        }
                    }
                    refreshAllUi()
                }
                .setNegativeButton(S.t(this, "Отмена", "Cancel"), null)
                .show()
        })

        val iptvBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        iptvBtnRow.addView(secondaryBtn(S.t(this, "Обновить каналы", "Refresh Channels")) {
            IptvRepository.refreshPlaylists(this) { count, err ->
                runOnUiThread {
                    val msg = err ?: S.t(this, "Обновлено каналов: $count", "Channels updated: $count")
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    refreshAllUi()
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(8); rightMargin = dp(4)
            }
        })
        iptvBtnRow.addView(secondaryBtn(S.t(this, "Тестовые каналы", "Demo Channels")) {
            val total = IptvRepository.addDemoChannels(this)
            Toast.makeText(this, S.t(this, "Добавлены тестовые HLS! Всего: $total", "Demo HLS added! Total: $total"), Toast.LENGTH_SHORT).show()
            refreshAllUi()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(8); leftMargin = dp(4)
            }
        })
        expCard.addView(iptvBtnRow)

        videoHudSwitch = switchRow(S.t(this, "Мини-HUD поверх видео", "Mini-HUD Overlay on Video"), Prefs.isVideoHudEnabled(this)) {
            Prefs.setVideoHudEnabled(this, it)
        }
        expCard.addView(videoHudSwitch)

        videoFillSwitch = switchRow(S.t(this, "Заполнить экран видео (Crop)", "Fill Video Screen (Crop)"), Prefs.isVideoFillMode(this)) {
            Prefs.setVideoFillMode(this, it)
        }
        expCard.addView(videoFillSwitch)

        voiceAlertsSwitch = switchRow(S.t(this, "Голосовые алерты (TTS)", "Voice Alerts (TTS)"), Prefs.isVoiceAlertsEnabled(this)) {
            Prefs.setVoiceAlertsEnabled(this, it)
        }
        expCard.addView(voiceAlertsSwitch)

        expCard.addView(fieldLabel(S.t(this, "Порог M Shift-Light (RPM)", "M Shift-Light Threshold (RPM)")))
        val shiftRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#0C1018", "#1D2536", 12)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        shiftRow.addView(Button(this).apply {
            text = "−"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                val next = (Prefs.getShiftLightRpm(this@MainActivity) - 200).coerceIn(4600, 7400)
                Prefs.setShiftLightRpm(this@MainActivity, next)
                refreshAllUi()
            }
        })
        shiftLightValTv = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        shiftRow.addView(shiftLightValTv)
        shiftRow.addView(Button(this).apply {
            text = "+"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                val next = (Prefs.getShiftLightRpm(this@MainActivity) + 200).coerceIn(4600, 7400)
                Prefs.setShiftLightRpm(this@MainActivity, next)
                refreshAllUi()
            }
        })
        expCard.addView(shiftRow)

        expCard.addView(fieldLabel(S.t(this, "Диагностика ошибок (OBD DTC)", "OBD DTC Diagnostics")))
        val dtcBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dtcBtnRow.addView(secondaryBtn(S.t(this, "Прочитать ошибки", "Read DTC Codes")) {
            if (isReadingDtc) return@secondaryBtn
            isReadingDtc = true
            dtcResultTv.text = S.t(this, "Читаю ошибки ЭБУ (Mode 03 / 07)...", "Reading ECU DTCs (Mode 03 / 07)...")
            ObdManager.readDtcCodes(this) { codes, err ->
                runOnUiThread {
                    isReadingDtc = false
                    dtcResultTv.text = when {
                        err != null -> err
                        codes.isEmpty() -> S.t(this, "Ошибок не найдено (0 DTC)", "No DTC codes found")
                        else -> codes.joinToString("\n")
                    }
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(4); rightMargin = dp(4)
            }
        })
        dtcBtnRow.addView(secondaryBtn(S.t(this, "Сбросить ошибки", "Clear DTC Codes")) {
            AlertDialog.Builder(this)
                .setTitle(S.t(this, "Сбросить ошибки ЭБУ?", "Clear ECU DTC Codes?"))
                .setMessage(S.t(this, "Будет отправлена команда OBD-II Mode 04. Выполнять при включённом зажигании и заглушенном двигателе.", "Sends OBD-II Mode 04 command. Run with ignition ON and engine OFF."))
                .setPositiveButton(S.t(this, "Сбросить", "Clear")) { _, _ ->
                    dtcResultTv.text = S.t(this, "Отправка команды сброса (Mode 04)...", "Sending clear command (Mode 04)...")
                    ObdManager.clearDtcCodes(this) { _, msg ->
                        runOnUiThread {
                            dtcResultTv.text = msg
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton(S.t(this, "Отмена", "Cancel"), null)
                .show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(4); leftMargin = dp(4)
            }
        })
        expCard.addView(dtcBtnRow)

        dtcResultTv = TextView(this).apply {
            text = S.t(this@MainActivity, "Нажмите «Прочитать ошибки» для проверки", "Tap 'Read DTC Codes' to scan")
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextIsSelectable(true)
            background = roundedBg("#090C12", "#1E2636", 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        expCard.addView(dtcResultTv)

        // === Карточка 2: Вид панели, сетка и датчики ===
        val uiCard = createCard(S.t(this, "Вид панели и сетка", "Dashboard Layout & Sensors"))

        uiCard.addView(fieldLabel(S.t(this, "Сетка полного экрана", "Fullscreen Grid")))
        val gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        grid3Btn = Button(this).apply {
            text = "3×3"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
            setOnClickListener { Prefs.setGridCount(this@MainActivity, 3); refreshAllUi() }
        }
        grid4Btn = Button(this).apply {
            text = "4×4"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) }
            setOnClickListener { Prefs.setGridCount(this@MainActivity, 4); refreshAllUi() }
        }
        gridRow.addView(grid3Btn)
        gridRow.addView(grid4Btn)
        uiCard.addView(gridRow)

        uiCard.addView(fieldLabel(S.t(this, "Количество плиток в малом Coolwalk", "Compact Coolwalk Tile Count")))
        val cwRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cw4Btn = Button(this).apply {
            text = S.t(this@MainActivity, "4 плитки", "4 tiles")
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) }
            setOnClickListener { Prefs.setCoolwalkCount(this@MainActivity, 4); refreshAllUi() }
        }
        cw6Btn = Button(this).apply {
            text = S.t(this@MainActivity, "6 плиток", "6 tiles")
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) }
            setOnClickListener { Prefs.setCoolwalkCount(this@MainActivity, 6); refreshAllUi() }
        }
        cw8Btn = Button(this).apply {
            text = S.t(this@MainActivity, "8 плиток", "8 tiles")
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) }
            setOnClickListener { Prefs.setCoolwalkCount(this@MainActivity, 8); refreshAllUi() }
        }
        cwRow.addView(cw4Btn); cwRow.addView(cw6Btn); cwRow.addView(cw8Btn)
        uiCard.addView(cwRow)

        uiCard.addView(fieldLabel(S.t(this, "Ориентация дашборда на смартфоне", "Phone Dashboard Orientation")))
        val orientRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val oMap = mutableMapOf<PhoneOrientation, Button>()
        PhoneOrientation.values().forEachIndexed { idx, orient ->
            val label = when (orient) {
                PhoneOrientation.LANDSCAPE -> S.t(this, "Альбомная", "Landscape")
                PhoneOrientation.PORTRAIT -> S.t(this, "Портретная", "Portrait")
                PhoneOrientation.AUTO -> S.t(this, "Авто", "Auto")
            }
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = dp(6)
                }
                setOnClickListener { Prefs.setPhoneOrientation(this@MainActivity, orient); refreshAllUi() }
            }
            oMap[orient] = b
            orientRow.addView(b)
        }
        orientBtns = oMap
        uiCard.addView(orientRow)

        uiCard.addView(fieldLabel(S.t(this, "Размер шрифта на смартфоне", "Phone Font Size")))
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#0C1018", "#1D2536", 12)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val fMinusBtn = Button(this).apply {
            text = "−"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                Prefs.setPhoneFontScale(this@MainActivity, Prefs.getPhoneFontScale(this@MainActivity) - 0.1f)
                refreshAllUi()
            }
        }
        fontScaleValTv = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val fPlusBtn = Button(this).apply {
            text = "+"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                Prefs.setPhoneFontScale(this@MainActivity, Prefs.getPhoneFontScale(this@MainActivity) + 0.1f)
                refreshAllUi()
            }
        }
        fontRow.addView(fMinusBtn)
        fontRow.addView(fontScaleValTv)
        fontRow.addView(fPlusBtn)
        uiCard.addView(fontRow)

        // Длина шкалы наддува (− / значение / +)
        uiCard.addView(fieldLabel(S.t(this, "Максимум шкалы наддува (bar)", "Boost Gauge Max Scale (bar)")))
        val boostRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#0C1018", "#1D2536", 12)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val minusBtn = Button(this).apply {
            text = "−"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                Prefs.setBoostMaxBar(this@MainActivity, Prefs.getBoostMaxBar(this@MainActivity) - 0.1)
                refreshAllUi()
            }
        }
        boostValTv = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val plusBtn = Button(this).apply {
            text = "+"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = roundedBg("#161D2B", "#273247", 10)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(42))
            setOnClickListener {
                Prefs.setBoostMaxBar(this@MainActivity, Prefs.getBoostMaxBar(this@MainActivity) + 0.1)
                refreshAllUi()
            }
        }
        boostRow.addView(minusBtn)
        boostRow.addView(boostValTv)
        boostRow.addView(plusBtn)
        uiCard.addView(boostRow)

        uiCard.addView(fieldLabel(S.t(this, "Стиль дизайна", "Design Style")))
        val styleRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val styleRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val sMap = mutableMapOf<DashStyle, Button>()
        DashStyle.values().forEachIndexed { idx, st ->
            val b = Button(this).apply {
                text = S.styleTitle(this@MainActivity, st)
                isAllCaps = false
                textSize = 12f
                maxLines = 1
                setPadding(dp(4), dp(10), dp(4), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx != 0 && idx != 3) leftMargin = dp(4)
                }
                setOnClickListener { Prefs.setStyle(this@MainActivity, st); refreshAllUi() }
            }
            sMap[st] = b
            if (idx < 3) styleRow1.addView(b) else styleRow2.addView(b)
        }
        styleBtns = sMap
        uiCard.addView(styleRow1)
        uiCard.addView(styleRow2)

        uiCard.addView(fieldLabel(S.t(this, "Цветовая тема", "Color Theme")))
        val themeRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val themeRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val tMap = mutableMapOf<DashTheme, Button>()
        DashTheme.values().forEachIndexed { idx, th ->
            val b = Button(this).apply {
                text = S.themeTitle(this@MainActivity, th)
                isAllCaps = false
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx % 2 == 0) rightMargin = dp(4) else leftMargin = dp(4)
                }
                setOnClickListener { Prefs.setTheme(this@MainActivity, th); refreshAllUi() }
            }
            tMap[th] = b
            if (idx < 2) themeRow1.addView(b) else themeRow2.addView(b)
        }
        themeBtns = tMap
        uiCard.addView(themeRow1)
        uiCard.addView(themeRow2)

        uiCard.addView(fieldLabel(S.t(this, "Верхний ряд (круглые шкалы)", "Top Row (Circular Gauges)")))
        topSlotBtns = (0..3).map { idx ->
            secondaryBtn("") { pickSensorForSlot(isTop = true, slotIdx = idx) }.also { uiCard.addView(it) }
        }

        uiCard.addView(fieldLabel(S.t(this, "Нижняя строка показателей", "Bottom Telemetry Bar")))
        bottomSlotBtns = (0..3).map { idx ->
            secondaryBtn("") { pickSensorForSlot(isTop = false, slotIdx = idx) }.also { uiCard.addView(it) }
        }

        uiCard.addView(fieldLabel(S.t(this, "Пользовательские датчики (PID / UDS)", "Custom Sensors (PID / UDS)")))
        customListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        uiCard.addView(customListBox)
        uiCard.addView(secondaryBtn(S.t(this, "+ Добавить свой датчик (PID / UDS)", "+ Add Custom Sensor (PID / UDS)")) {
            showAddCustomSensorDialog()
        })

        // === Карточка 3: Погода, топливо и поведение ===
        val envCard = createCard(S.t(this, "Погода, топливо и поведение", "Weather, Fuel & Behavior"))

        envCard.addView(fieldLabel(S.t(this, "Город для прогноза (без использования GPS)", "City for Weather (GPS-free)")))
        cityEt = inputField(Prefs.getCity(this), S.t(this, "Например: Москва", "e.g. Munich"))
        envCard.addView(cityEt)

        envCard.addView(fieldLabel(S.t(this, "API-ключ Яндекс.Погоды (опционально, пусто = Open-Meteo)", "Yandex Weather API Key (optional, blank = Open-Meteo)")))
        yandexEt = inputField(Prefs.getYandexKey(this), "X-Yandex-API-Key")
        envCard.addView(yandexEt)

        weatherRowTv = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(8), 0, dp(4))
        }
        envCard.addView(weatherRowTv)

        envCard.addView(fieldLabel(S.t(this, "Объём топливного бака (л)", "Fuel Tank Capacity (L)")))
        tankEt = inputField(Prefs.getTankCapacity(this).toInt().toString(), "60", num = true)
        envCard.addView(tankEt)

        envCard.addView(fieldLabel(S.t(this, "Поправочный коэффициент расхода (1.00 = стандарт)", "Fuel Consumption Correction (1.00 = default)")))
        fuelCorrEt = inputField(String.format(Locale.US, "%.2f", Prefs.getFuelCorrection(this)), "1.00", num = true)
        envCard.addView(fuelCorrEt)

        fuelSummaryTv = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(8), 0, dp(4))
        }
        envCard.addView(fuelSummaryTv)

        envCard.addView(primaryBtn(S.t(this, "Сохранить параметры и обновить погоду", "Save Settings & Refresh Weather")) {
            Prefs.setCity(this, cityEt.text.toString())
            Prefs.setYandexKey(this, yandexEt.text.toString())
            Prefs.setTankCapacity(this, tankEt.text.toString().toDoubleOrNull() ?: 60.0)
            Prefs.setFuelCorrection(this, fuelCorrEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 1.0)
            WeatherManager.refreshIfNeeded(this, force = true)
            Toast.makeText(this, S.t(this, "Настройки сохранены", "Settings saved"), Toast.LENGTH_SHORT).show()
            refreshAllUi()
        })

        val resetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        resetRow.addView(secondaryBtn(S.t(this, "Сброс поездки", "Reset Trip")) {
            ObdManager.resetTripFuel(this)
            refreshAllUi()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(8); rightMargin = dp(4) }
        })
        resetRow.addView(secondaryBtn(S.t(this, "Сброс общего", "Reset Total")) {
            ObdManager.resetTotalFuel(this)
            refreshAllUi()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(8); leftMargin = dp(4) }
        })
        envCard.addView(resetRow)

        envCard.addView(switchRow(S.t(this, "Сразу открывать дашборд при запуске", "Auto-launch dashboard on app open"), isAutoLaunchDash()) {
            setAutoLaunchDash(it)
        })
        envCard.addView(switchRow(S.t(this, "Показывать плеер в полном экране", "Show Media Player in Fullscreen"), Prefs.isShowPlayer(this)) {
            Prefs.setShowPlayer(this, it)
        })
        envCard.addView(switchRow(S.t(this, "Автоподключение к адаптеру OBD-II", "Auto-connect to OBD-II Adapter"), Prefs.isAutoConnect(this)) {
            Prefs.setAutoConnect(this, it)
        })
        envCard.addView(switchRow(S.t(this, "Плавная цветовая градация температур", "Smooth Thermal Color Gradient"), Prefs.isTempColoring(this)) {
            Prefs.setTempColoring(this, it)
        })
        envCard.addView(switchRow(S.t(this, "Демонстрационный режим (без адаптера)", "Demo Mode (No Adapter Needed)"), Prefs.isDemoMode(this)) {
            Prefs.setDemoMode(this, it)
            ObdManager.syncDemoState(this)
            refreshAllUi()
        })

        demoProfileTv = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(2), 0, dp(4))
        }
        envCard.addView(demoProfileTv)

        resetCarProfileBtn = secondaryBtn(S.t(this, "Сбросить профиль датчиков последнего авто", "Reset Last Car Sensor Profile")) {
            Prefs.clearLastCarProfile(this)
            Toast.makeText(this, S.t(this, "Профиль авто сброшен — Демо покажет все датчики", "Car profile cleared — Demo will show all sensors"), Toast.LENGTH_SHORT).show()
            refreshAllUi()
        }
        envCard.addView(resetCarProfileBtn)

        // === Скрываемая инженерная диагностика (UDS) ===
        val toggleEngBtn = secondaryBtn(S.t(this, "Инженерная диагностика (UDS / Raw) ▾", "Engineering Diagnostics (UDS / Raw) ▾")) {
            engBox.visibility = if (engBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        container.addView(toggleEngBtn)

        engBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundedBg("#10141E", "#222B3E", 16)
            setPadding(dp(16), dp(14), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        diagStatusTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#94A3B8"))
            setTextIsSelectable(true)
        }
        engBox.addView(diagStatusTv)

        engBox.addView(fieldLabel(S.t(this, "АКПП (EGS 6F1/18): PID и сдвиг", "Transmission (EGS 6F1/18): PID & Offset")))
        atfPidEt = inputField(Prefs.getAtfPid(this), "22DA12")
        atfOffsetEt = inputField(Prefs.getAtfOffset(this).toInt().toString(), "-48", num = true)
        engBox.addView(atfPidEt)
        engBox.addView(atfOffsetEt.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) } })

        engBox.addView(fieldLabel(S.t(this, "Салон (IHKA 6F1/78): PID, множитель, сдвиг", "Cabin (IHKA 6F1/78): PID, Scale, Offset")))
        cabinPidEt = inputField(Prefs.getCabinPid(this), "22D95C")
        cabinScaleEt = inputField(String.format(Locale.US, "%.2f", Prefs.getCabinScale(this)), "1.00", num = true)
        cabinOffsetEt = inputField(Prefs.getCabinOffset(this).toInt().toString(), "0", num = true)
        engBox.addView(cabinPidEt)
        engBox.addView(cabinScaleEt.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) } })
        engBox.addView(cabinOffsetEt.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) } })

        engBox.addView(secondaryBtn(S.t(this, "Применить параметры UDS", "Save UDS Overrides")) {
            Prefs.setAtfPid(this, atfPidEt.text.toString())
            Prefs.setAtfOffset(this, atfOffsetEt.text.toString().replace(',', '.').toDoubleOrNull() ?: -48.0)
            Prefs.setCabinPid(this, cabinPidEt.text.toString())
            Prefs.setCabinScale(this, cabinScaleEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 1.0)
            Prefs.setCabinOffset(this, cabinOffsetEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0)
            Toast.makeText(this, S.t(this, "Параметры UDS сохранены", "UDS settings saved"), Toast.LENGTH_SHORT).show()
        })

        engBox.addView(fieldLabel(S.t(this, "Ручной UDS-запрос (ECU hex и PID hex)", "Manual UDS Query (ECU hex & PID hex)")))
        probeEcuEt = inputField("7E1", "7E1 / 78 / 60 / 18")
        probePidEt = inputField("22D95C", "22D95C")
        engBox.addView(probeEcuEt)
        engBox.addView(probePidEt.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) } })

        engBox.addView(secondaryBtn(S.t(this, "Отправить UDS-запрос", "Send UDS Query")) {
            val ecu = probeEcuEt.text.toString().trim()
            val pid = probePidEt.text.toString().trim()
            udsLogTv.text = "Query $ecu / $pid ..."
            ObdManager.runUdsBatchProbe(this, listOf(ecu to pid)) { res ->
                runOnUiThread { udsLogTv.text = res }
            }
        })

        engBox.addView(secondaryBtn(S.t(this, "Разведка IHKA (78) и KOMBI (60) с Flow Control", "Probe IHKA (78) & KOMBI (60) w/ Flow Control")) {
            udsLogTv.text = "Scanning IHKA (78) & KOMBI (60)..."
            val probes = listOf(
                "78" to "22D95C",
                "78" to "22D905",
                "78" to "22D954",
                "60" to "22D10D",
                "60" to "22D115"
            )
            ObdManager.runUdsBatchProbe(this, probes) { res ->
                runOnUiThread { udsLogTv.text = res }
            }
        })

        engBox.addView(secondaryBtn(S.t(this, "Снять полный дамп авто (для Демо)", "Capture Full Car Dump (for Demo)")) {
            udsLogTv.text = S.t(this, "Снимаю дамп OBD + 7E1 + UDS...", "Capturing OBD + 7E1 + UDS dump...")
            ObdManager.runFullCarDump(this) { res ->
                runOnUiThread { udsLogTv.text = res }
            }
        })

        engBox.addView(secondaryBtn(S.t(this, "Скопировать лог / дамп", "Copy Log / Dump")) {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("BimmerDesk Dump", udsLogTv.text.toString()))
            android.widget.Toast.makeText(this, S.t(this, "Скопировано в буфер", "Copied to clipboard"), android.widget.Toast.LENGTH_SHORT).show()
        })

        udsLogTv = TextView(this).apply {
            text = S.t(this@MainActivity, "Лог UDS появится здесь", "UDS log will appear here")
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextIsSelectable(true)
            background = roundedBg("#090C12", "#1E2636", 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        engBox.addView(udsLogTv)
        container.addView(engBox)

        container.addView(TextView(this).apply {
            text = S.t(
                this@MainActivity,
                "BimmerDesk v1.1.0 • GPL-3.0\nНезависимый open-source проект, не связанный с BMW AG.",
                "BimmerDesk v1.1.0 • GPL-3.0\nIndependent open-source project, not affiliated with BMW AG."
            )
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#5C677A"))
            setPadding(0, dp(22), 0, 0)
        })

        setContentView(root)
        refreshAllUi()
    }

    private fun refreshAllUi() {
        val btOk = ObdManager.hasBtPermission(this)
        val mediaOk = MediaManager.hasNotificationAccess(this)
        val adapterSaved = Prefs.getAdapterAddress(this).isNotBlank()
        val adapterName = Prefs.getAdapterName(this).ifBlank { S.t(this, "Не выбран (нажмите)", "Not selected (tap)") }

        // Без галочек — активные пункты подсвечены зелёной полоской снизу
        btRow.text.text = if (btOk) {
            S.t(this, "Доступ к Bluetooth — Активен", "Bluetooth Access — Granted")
        } else {
            S.t(this, "Доступ к Bluetooth — Нажмите для выдачи", "Bluetooth Access — Tap to grant")
        }
        btRow.checkMark.visibility = if (btOk) View.VISIBLE else View.INVISIBLE

        adapterRow.text.text = S.t(this, "OBD-II адаптер — $adapterName", "OBD-II Adapter — $adapterName")
        adapterRow.checkMark.visibility = if (adapterSaved) View.VISIBLE else View.INVISIBLE

        mediaRow.text.text = if (mediaOk) {
            S.t(this, "Доступ к медиа — Активен", "Media Access — Active")
        } else {
            S.t(this, "Доступ к медиа — Нажмите для включения", "Media Access — Tap to enable")
        }
        mediaRow.checkMark.visibility = if (mediaOk) View.VISIBLE else View.INVISIBLE

        profileRow.text.text = S.t(this, "Профиль автомобиля — ${S.profileTitle(this, Prefs.getCarProfile(this))}", "Vehicle Profile — ${S.profileTitle(this, Prefs.getCarProfile(this))}")
        profileRow.checkMark.visibility = View.VISIBLE

        // Кнопка ручного подключения OBD-II
        when (ObdManager.state) {
            ObdManager.State.CONNECTED -> {
                obdConnectBtn.text = S.t(this, "OBD-II подключён — Отключить", "OBD-II Connected — Disconnect")
                obdConnectBtn.background = roundedBg("#14532D", "#22C55E", 14)
            }
            ObdManager.State.CONNECTING -> {
                obdConnectBtn.text = S.t(this, "Подключение к OBD-II... (Отмена)", "Connecting to OBD-II... (Cancel)")
                obdConnectBtn.background = roundedBg("#1E3A8A", "#3B82F6", 14)
            }
            else -> {
                obdConnectBtn.text = S.t(this, "Подключить OBD-II", "Connect OBD-II")
                obdConnectBtn.background = roundedBg("#1D64F2", "#3B82F6", 14)
            }
        }

        val scannedIds = Prefs.getSupportedSensors(this)
        val scannedCnt = scannedIds.size
        val lastAdapter = Prefs.getLastScannedAdapter(this).ifBlank { Prefs.getAdapterName(this) }
        scanSensorsBtn.isEnabled = !isScanningSensors
        scanSensorsBtn.text = when {
            isScanningSensors -> S.t(this, "Сканирую датчики авто...", "Scanning Vehicle Sensors...")
            scannedCnt > 0 -> S.t(this, "Проверить датчики авто (найдено: $scannedCnt)", "Scan Vehicle Sensors (found: $scannedCnt)")
            else -> S.t(this, "Проверить датчики авто (OBD-II / UDS)", "Scan Vehicle Sensors (OBD-II / UDS)")
        }

        if (scannedCnt > 0) {
            val adapterSuffix = if (lastAdapter.isNotBlank()) " ($lastAdapter)" else ""
            demoProfileTv.text = S.t(
                this,
                "Демо-режим использует датчики последнего авто: $scannedCnt$adapterSuffix",
                "Demo mode uses last connected car's sensors: $scannedCnt$adapterSuffix"
            )
            demoProfileTv.setTextColor(Color.parseColor("#38BDF8"))
            resetCarProfileBtn.visibility = View.VISIBLE
        } else {
            demoProfileTv.text = S.t(
                this,
                "Авто ещё не сканировалось — Демо показывает все датчики",
                "No car scanned yet — Demo simulates all sensors"
            )
            demoProfileTv.setTextColor(Color.parseColor("#94A3B8"))
            resetCarProfileBtn.visibility = View.GONE
        }

        fun styleToggle(btn: Button, active: Boolean) {
            btn.setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
            btn.background = if (active) roundedBg("#1D4ED8", "#3B82F6", 12) else roundedBg("#0D111A", "#222B3E", 12)
        }

        val curMode = Prefs.getDashMode(this)
        modeBtns.forEach { (m, btn) -> styleToggle(btn, m == curMode) }

        val plCount = Prefs.getIptvPlaylistUrls(this).size
        val chCount = IptvRepository.getChannels(this).size
        iptvStatusTv.text = S.t(
            this,
            "Плейлистов: $plCount • Каналов в кэше: $chCount",
            "Playlists: $plCount • Cached channels: $chCount"
        )
        pickIptvBtn.text = S.t(
            this,
            "Выбрать канал IPTV ($chCount)",
            "Pick IPTV Channel ($chCount)"
        )

        val hudOn = Prefs.isVideoHudEnabled(this)
        if (videoHudSwitch.isChecked != hudOn) videoHudSwitch.isChecked = hudOn
        val fillOn = Prefs.isVideoFillMode(this)
        if (videoFillSwitch.isChecked != fillOn) videoFillSwitch.isChecked = fillOn
        val ttsOn = Prefs.isVoiceAlertsEnabled(this)
        if (voiceAlertsSwitch.isChecked != ttsOn) voiceAlertsSwitch.isChecked = ttsOn

        shiftLightValTv.text = "${Prefs.getShiftLightRpm(this)} RPM"

        val grid = Prefs.getGridCount(this)
        styleToggle(grid3Btn, grid == 3)
        styleToggle(grid4Btn, grid == 4)

        val cw = Prefs.getCoolwalkCount(this)
        styleToggle(cw4Btn, cw == 4)
        styleToggle(cw6Btn, cw == 6)
        styleToggle(cw8Btn, cw == 8)

        val curOrient = Prefs.getPhoneOrientation(this)
        orientBtns.forEach { (o, btn) -> styleToggle(btn, o == curOrient) }

        fontScaleValTv.text = "${(Prefs.getPhoneFontScale(this) * 100f).toInt()}%"
        val boostMax = Prefs.getBoostMaxBar(this)
        boostValTv.text = String.format(Locale.US, "%.1f bar", boostMax)

        val curStyle = Prefs.getStyle(this)
        styleBtns.forEach { (st, btn) -> styleToggle(btn, st == curStyle) }

        val curTheme = Prefs.getTheme(this)
        themeBtns.forEach { (th, btn) -> styleToggle(btn, th == curTheme) }

        val topIds = Prefs.getTopSlotIds(this)
        topSlotBtns.forEachIndexed { i, btn ->
            btn.text = S.t(this, "Шкала ${i + 1}: ${S.slotFullTitle(this, topIds[i])}", "Gauge ${i + 1}: ${S.slotFullTitle(this, topIds[i])}")
            btn.visibility = if (i < grid) View.VISIBLE else View.GONE
        }

        val botIds = Prefs.getBottomSlotIds(this)
        bottomSlotBtns.forEachIndexed { i, btn ->
            btn.text = S.t(this, "Слот ${i + 1}: ${S.slotFullTitle(this, botIds[i])}", "Slot ${i + 1}: ${S.slotFullTitle(this, botIds[i])}")
            btn.visibility = if (i < grid) View.VISIBLE else View.GONE
        }

        customListBox.removeAllViews()
        val customs = Prefs.getCustomSensors(this)
        customs.forEach { cs ->
            val mode = if (cs.ecu.isBlank()) "OBD ${cs.pid}" else "UDS ${cs.ecu}/${cs.pid}"
            customListBox.addView(TextView(this).apply {
                text = "${cs.name} (${cs.unit}) — $mode   [✕]"
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                background = roundedBg("#0C1018", "#1F293B", 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(S.t(this@MainActivity, "Удалить датчик?", "Delete custom sensor?"))
                        .setMessage("${cs.name} ($mode)")
                        .setPositiveButton(S.t(this@MainActivity, "Удалить", "Delete")) { _, _ ->
                            Prefs.removeCustomSensor(this@MainActivity, cs.id)
                            refreshAllUi()
                        }
                        .setNegativeButton(S.t(this@MainActivity, "Отмена", "Cancel"), null)
                        .show()
                }
            })
        }

        fuelSummaryTv.text = ObdManager.getFuelSummaryText(this)

        val ms = MediaManager.getState(this)
        val mediaPkg = ms.packageName.ifBlank { "—" }
        val playersFound = MediaManager.getAvailablePlayers(this).joinToString(", ") { it.name }.ifBlank { "—" }
        diagStatusTv.text = "OBD: ${ObdManager.getStatusText(this)}\nEGS (ATF): ${ObdManager.lastAtfRaw}\nIHKA (Cabin): ${ObdManager.lastCabinRaw}\nActive Media pkg: $mediaPkg\nDetected players: $playersFound"
    }

    private fun updateWeatherUi() {
        val w = WeatherManager.current
        weatherRowTv.text = when {
            w != null -> S.t(
                this,
                "Погода (${w.source}): ${if (w.tempC > 0) "+" else ""}${w.tempC}°C, ${S.weatherDesc(this, w.kind)}",
                "Weather (${w.source}): ${if (w.tempC > 0) "+" else ""}${w.tempC}°C, ${S.weatherDesc(this, w.kind)}"
            )
            WeatherManager.lastError.isNotBlank() -> "Error: ${WeatherManager.lastError}"
            else -> S.t(this, "Погода обновляется...", "Loading weather...")
        }
    }

    private fun pickCarProfile() {
        val profiles = CarProfile.values()
        val items = profiles.map { "${S.profileTitle(this, it)} — ${S.profileSubtitle(this, it)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(S.t(this, "Профиль автомобиля", "Vehicle Profile"))
            .setItems(items) { _, which ->
                Prefs.setCarProfile(this, profiles[which], applyPresetPids = true)
                refreshAllUi()
            }
            .show()
    }

    private fun pickSensorForSlot(isTop: Boolean, slotIdx: Int) {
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
                refreshAllUi()
            }
            .show()
    }

    private fun showAddCustomSensorDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        fun et(hint: String, def: String = "", num: Boolean = false) = EditText(this).apply {
            this.hint = hint
            setText(def)
            if (num) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            box.addView(this)
        }
        val nameEt = et(S.t(this, "Название (напр. Сажа DPF)", "Name (e.g. DPF Soot)"))
        val unitEt = et(S.t(this, "Единица (напр. г, °C, bar)", "Unit (e.g. g, °C, bar)"), "")
        val ecuEt = et(S.t(this, "ECU hex (пусто = OBD-II; 18/78/60 = UDS)", "ECU hex (blank = OBD-II; 18/78/60 = UDS)"), "")
        val pidEt = et(S.t(this, "PID hex (напр. 015C или 22D95C)", "PID hex (e.g. 015C or 22D95C)"), "")
        val bytesEt = et(S.t(this, "Байт данных (1 или 2)", "Data bytes (1 or 2)"), "1", num = true)
        val scaleEt = et(S.t(this, "Множитель (scale, напр. 0.1)", "Scale (e.g. 1.0 or 0.1)"), "1.0", num = true)
        val offsetEt = et(S.t(this, "Сдвиг (offset, напр. -40)", "Offset (e.g. 0 or -40)"), "0", num = true)
        val maxEt = et(S.t(this, "Максимум шкалы (напр. 100)", "Max gauge value (e.g. 100)"), "100", num = true)

        AlertDialog.Builder(this)
            .setTitle(S.t(this, "Новый датчик (PID / UDS)", "New Custom Sensor (PID / UDS)"))
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(S.t(this, "Добавить", "Add")) { _, _ ->
                val name = nameEt.text.toString().trim()
                val pid = pidEt.text.toString().uppercase().replace(Regex("[^0-9A-F]"), "")
                if (name.isBlank() || pid.length < 4) {
                    Toast.makeText(this, S.t(this, "Укажите название и корректный PID", "Enter valid name and hex PID"), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val ecu = ecuEt.text.toString().uppercase().replace(Regex("[^0-9A-F]"), "").take(2)
                val sensor = CustomSensor(
                    id = "custom_${System.currentTimeMillis()}",
                    name = name,
                    unit = unitEt.text.toString().trim(),
                    ecu = ecu,
                    pid = pid,
                    byteCount = (bytesEt.text.toString().toIntOrNull() ?: 1).coerceIn(1, 2),
                    scale = scaleEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 1.0,
                    offset = offsetEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0,
                    minVal = 0.0,
                    maxVal = (maxEt.text.toString().replace(',', '.').toDoubleOrNull() ?: 100.0).coerceAtLeast(1.0)
                )
                Prefs.addCustomSensor(this, sensor)
                refreshAllUi()
            }
            .setNegativeButton(S.t(this, "Отмена", "Cancel"), null)
            .show()
    }

    private fun requestBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
                101
            )
        } else {
            refreshAllUi()
        }
    }

    private fun openNotificationAccess() {
        pendingNotifCheck = true
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            pendingNotifCheck = false
            Toast.makeText(this, S.t(this, "Откройте Настройки → Доступ к уведомлениям → BimmerDesk", "Open Settings → Notification access → BimmerDesk"), Toast.LENGTH_LONG).show()
        }
    }

    private fun showRestrictedSettingsHelp() {
        AlertDialog.Builder(this)
            .setTitle(S.t(this, "Android заблокировал тумблер?", "Toggle Blocked by Android?"))
            .setMessage(S.t(
                this,
                "Теперь в настройках появилась кнопка разблокировки:\n1. Нажмите «О приложении».\n2. Нажмите ⋮ справа вверху → «Разрешить доступ к настройкам».\n3. Вернитесь и снова включите доступ к уведомлениям.",
                "The unlock option is now available:\n1. Tap 'App Info'.\n2. Tap ⋮ top-right → 'Allow restricted settings'.\n3. Return and enable Notification Access again."
            ))
            .setPositiveButton(S.t(this, "О приложении", "App Info")) { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                } catch (_: Exception) {}
            }
            .setNeutralButton(S.t(this, "К уведомлениям", "Notifications")) { _, _ -> openNotificationAccess() }
            .setNegativeButton(S.t(this, "Закрыть", "Close"), null)
            .show()
    }

    private fun pickAdapter() {
        if (!ObdManager.hasBtPermission(this)) {
            Toast.makeText(this, S.t(this, "Сначала выдайте доступ к Bluetooth", "Grant Bluetooth permission first"), Toast.LENGTH_SHORT).show()
            return
        }
        val list = ObdManager.getPairedDevices(this)
        if (list.isEmpty()) {
            Toast.makeText(this, S.t(this, "Нет сопряжённых устройств Bluetooth", "No paired Bluetooth devices"), Toast.LENGTH_SHORT).show()
            return
        }
        val names = list.map { "${it.first}\n${it.second}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(S.t(this, "Выбор адаптера OBD-II", "Select OBD-II Adapter"))
            .setItems(names) { _, which ->
                val (n, a) = list[which]
                Prefs.setAdapter(this, n, a)
                refreshAllUi()
            }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, S.t(this, "Доступ к Bluetooth выдан", "Bluetooth access granted"), Toast.LENGTH_SHORT).show()
        }
        refreshAllUi()
    }
}