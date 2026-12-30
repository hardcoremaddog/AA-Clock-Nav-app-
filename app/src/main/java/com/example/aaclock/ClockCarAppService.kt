package com.example.aaclock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

class ClockCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return ClockSession()
    }
}

class ClockSession : Session() {

    private lateinit var renderer: ClockSurfaceRenderer

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::renderer.isInitialized) {
                renderer.draw()
            }
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                renderer = ClockSurfaceRenderer(carContext)
                carContext.getCarService(AppManager::class.java)
                    .setSurfaceCallback(renderer)

                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
                ContextCompat.registerReceiver(
                    carContext,
                    timeReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }

            override fun onDestroy(owner: LifecycleOwner) {
                try {
                    carContext.unregisterReceiver(timeReceiver)
                } catch (_: IllegalArgumentException) {
                }
                carContext.getCarService(AppManager::class.java)
                    .setSurfaceCallback(null)
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        return ClockScreen(carContext) {
            renderer.cycleTheme()
        }
    }
}

class ClockScreen(
    carContext: CarContext,
    private val onSwitchTheme: () -> String
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Стиль")
                    .setOnClickListener {
                        onSwitchTheme()
                    }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }
}

data class ClockTheme(
    val name: String,
    val bgColor: Int,
    val timeColor: Int,
    val accentColor: Int,
    val dayColor: Int,
    val dateColor: Int
)

class ClockSurfaceRenderer(context: Context) : SurfaceCallback {

    private val prefs = context.getSharedPreferences("clock_prefs", Context.MODE_PRIVATE)
    private val ruLocale = Locale("ru", "RU")

    private val themes = listOf(
        ClockTheme(
            name = "Светлый",
            bgColor = Color.parseColor("#0F1115"),
            timeColor = Color.parseColor("#F4F6F8"),
            accentColor = Color.parseColor("#5C6B7A"),
            dayColor = Color.parseColor("#D0D7DE"),
            dateColor = Color.parseColor("#8B949E")
        ),
        ClockTheme(
            name = "Янтарь",
            bgColor = Color.parseColor("#0D0B0A"),
            timeColor = Color.parseColor("#FF8A1F"),
            accentColor = Color.parseColor("#B84E00"),
            dayColor = Color.parseColor("#FFD2A6"),
            dateColor = Color.parseColor("#A67C58")
        ),
        ClockTheme(
            name = "Лёд",
            bgColor = Color.parseColor("#0B1017"),
            timeColor = Color.parseColor("#E6F4FF"),
            accentColor = Color.parseColor("#38BDF8"),
            dayColor = Color.parseColor("#7DD3FC"),
            dateColor = Color.parseColor("#7E9BB3")
        )
    )

    private var themeIndex = prefs.getInt("theme_idx", 0).coerceIn(themes.indices)
    private var surface: Surface? = null
    private var visibleArea = Rect()

    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }

    private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.14f
    }

    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }

    fun cycleTheme(): String {
        themeIndex = (themeIndex + 1) % themes.size
        prefs.edit().putInt("theme_idx", themeIndex).apply()
        draw()
        return themes[themeIndex].name
    }

    @Synchronized
    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        surface = surfaceContainer.surface
        draw()
    }

    @Synchronized
    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        draw()
    }

    @Synchronized
    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        surface = null
    }

    @Synchronized
    fun draw() {
        val currentSurface = surface ?: return
        if (!currentSurface.isValid) return

        var canvas: Canvas? = null
        try {
            canvas = currentSurface.lockCanvas(null) ?: return
            render(canvas)
        } finally {
            if (canvas != null) {
                currentSurface.unlockCanvasAndPost(canvas)
            }
        }
    }

    private fun render(canvas: Canvas) {
        val theme = themes[themeIndex]
        canvas.drawColor(theme.bgColor)

        val area = if (!visibleArea.isEmpty) {
            visibleArea
        } else {
            Rect(0, 0, canvas.width, canvas.height)
        }

        val availW = area.width().toFloat()
        val availH = area.height().toFloat()
        if (availW <= 0f || availH <= 0f) return

        val now = Date()
        val timeText = SimpleDateFormat("HH:mm", ruLocale).format(now)
        val dayText = SimpleDateFormat("EEEE", ruLocale).format(now).uppercase(ruLocale)
        val dateText = SimpleDateFormat("d MMMM", ruLocale).format(now)

        var timeSize = min(availH * 0.42f, availW * 0.34f)
        timePaint.textSize = timeSize
        val measuredTimeW = timePaint.measureText("00:00")
        if (measuredTimeW > availW * 0.84f) {
            timeSize *= (availW * 0.84f) / measuredTimeW
            timePaint.textSize = timeSize
        }

        var daySize = (timeSize * 0.22f).coerceAtLeast(16f)
        dayPaint.textSize = daySize
        val measuredDayW = dayPaint.measureText(dayText)
        if (measuredDayW > availW * 0.86f) {
            daySize *= (availW * 0.86f) / measuredDayW
            dayPaint.textSize = daySize
        }

        val dateSize = (daySize * 0.90f).coerceAtLeast(14f)
        datePaint.textSize = dateSize

        timePaint.color = theme.timeColor
        dayPaint.color = theme.dayColor
        datePaint.color = theme.dateColor
        linePaint.color = theme.accentColor
        linePaint.strokeWidth = (timeSize * 0.03f).coerceIn(2f, 5f)

        val timeH = -timePaint.fontMetrics.ascent
        val dayH = -dayPaint.fontMetrics.ascent
        val dateH = -datePaint.fontMetrics.ascent

        val gap1 = timeSize * 0.16f
        val gap2 = timeSize * 0.18f
        val gap3 = daySize * 0.45f

        val totalHeight = timeH + gap1 + gap2 + dayH + gap3 + dateH
        val cx = area.exactCenterX()
        var cursorY = area.exactCenterY() - totalHeight / 2f

        cursorY += timeH
        canvas.drawText(timeText, cx, cursorY, timePaint)

        cursorY += gap1
        val lineHalfW = (availW * 0.12f).coerceIn(20f, 70f)
        canvas.drawLine(cx - lineHalfW, cursorY, cx + lineHalfW, cursorY, linePaint)

        cursorY += gap2 + dayH
        canvas.drawText(dayText, cx, cursorY, dayPaint)

        cursorY += gap3 + dateH
        canvas.drawText(dateText, cx, cursorY, datePaint)
    }
}
