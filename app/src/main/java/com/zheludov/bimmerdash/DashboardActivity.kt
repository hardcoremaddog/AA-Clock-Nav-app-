// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdash

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast

class DashboardActivity : Activity() {

    private lateinit var renderer: DashRenderer
    private lateinit var dashView: DashCanvasView
    private lateinit var prevBtn: ImageButton
    private lateinit var playPauseBtn: ImageButton
    private lateinit var nextBtn: ImageButton
    private lateinit var controlsBar: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private var insetLeft = 0
    private var insetRight = 0
    private var insetTop = 0
    private var lastKnownPlaying: Boolean? = null

    private val onRedraw: () -> Unit = {
        mainHandler.post {
            updatePlayIcon()
            refreshPlayerControlsVisibility()
            dashView.invalidate()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            WeatherManager.refreshIfNeeded(this@DashboardActivity)
            dashView.invalidate()
            val delay = when {
                ObdManager.isBoostAlertActive() -> 85L
                MediaManager.getState(this@DashboardActivity).isPlaying && Prefs.isShowPlayer(this@DashboardActivity) -> 1000L
                else -> 2000L
            }
            mainHandler.postDelayed(this, delay)
        }
    }

    private fun applyOrientation() {
        requestedOrientation = when (Prefs.getPhoneOrientation(this)) {
            PhoneOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            PhoneOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PhoneOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyOrientation()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        renderer = DashRenderer(this)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        dashView = DashCanvasView().apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                if (!ObdManager.isActiveOrDemo(this@DashboardActivity)) {
                    if (Prefs.getAdapterAddress(this@DashboardActivity).isNotBlank()) {
                        ObdManager.connect(this@DashboardActivity)
                        Toast.makeText(
                            this@DashboardActivity,
                            S.t(this@DashboardActivity, "Подключение к OBD-II...", "Connecting to OBD-II..."),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        openSettings()
                    }
                }
            }
        }
        root.addView(dashView)

        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(8)
                rightMargin = dp(16)
            }
        }

        prevBtn = circleActionBtn(R.drawable.ic_aa_prev) { MediaManager.previous() }
        playPauseBtn = circleActionBtn(R.drawable.ic_aa_play) { MediaManager.playPause() }
        nextBtn = circleActionBtn(R.drawable.ic_aa_next) { MediaManager.next() }
        controlsBar.addView(prevBtn)
        controlsBar.addView(playPauseBtn)
        controlsBar.addView(nextBtn)
        controlsBar.addView(circleActionBtn(R.drawable.ic_aa_settings, last = true) { openSettings() })
        val dm = resources.displayMetrics
        updateControlsForOrientation(dm.heightPixels > dm.widthPixels)

        root.addView(controlsBar)

        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val cutout = insets.displayCutout
                insetLeft = cutout?.safeInsetLeft ?: 0
                insetRight = cutout?.safeInsetRight ?: 0
                insetTop = cutout?.safeInsetTop ?: 0
                (controlsBar.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.topMargin = dp(8) + insetTop
                    lp.rightMargin = dp(14) + insetRight
                    controlsBar.layoutParams = lp
                }
                dashView.invalidate()
            }
            v.onApplyWindowInsets(insets)
        }

        setContentView(root)
        hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        applyOrientation()
        hideSystemBars()
        ObdManager.boostAlertBar = (Prefs.getBoostMaxBar(this) * 0.8).coerceAtLeast(0.6)
        MediaManager.init(this)
        MediaManager.refreshSessions(this)
        WeatherManager.refreshIfNeeded(this)
        ObdManager.syncDemoState(this)
        if (!Prefs.isDemoMode(this) && Prefs.isAutoConnect(this) && Prefs.getAdapterAddress(this).isNotBlank()) {
            ObdManager.connect(this)
        }

        ObdManager.addListeners(onRedraw, onRedraw)
        WeatherManager.addListener(onRedraw)
        MediaManager.addListener(onRedraw)
        Prefs.addListener(onRedraw)

        updatePlayIcon()
        val dm = resources.displayMetrics
        updateControlsForOrientation(dm.heightPixels > dm.widthPixels)
        mainHandler.removeCallbacks(ticker)
    }

    private fun refreshPlayerControlsVisibility() {
        val dm = resources.displayMetrics
        updateControlsForOrientation(dm.heightPixels > dm.widthPixels)
    }
        mainHandler.post(ticker)
        dashView.invalidate()
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(ticker)
        ObdManager.removeListeners(onRedraw, onRedraw)
        WeatherManager.removeListener(onRedraw)
        MediaManager.removeListener(onRedraw)
        Prefs.removeListener(onRedraw)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun openSettings() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("from_dash", true)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
    }

    private fun updateControlsForOrientation(isPortrait: Boolean) {
        val playerShown = renderer.isPlayerVisible()
        val vis = if (isPortrait || !playerShown) View.GONE else View.VISIBLE
        if (prevBtn.visibility != vis) prevBtn.visibility = vis
        if (playPauseBtn.visibility != vis) playPauseBtn.visibility = vis
        if (nextBtn.visibility != vis) nextBtn.visibility = vis
    }

    private fun updatePlayIcon() {
        val playing = MediaManager.getState(this).isPlaying
        if (lastKnownPlaying != playing) {
            lastKnownPlaying = playing
            playPauseBtn.setImageResource(if (playing) R.drawable.ic_aa_pause else R.drawable.ic_aa_play)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun circleActionBtn(iconRes: Int, last: Boolean = false, onClick: () -> Unit): ImageButton {
        val size = dp(46)
        return ImageButton(this).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC1B212D"))
                setStroke(dp(1), Color.parseColor("#3DFFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (!last) rightMargin = dp(10)
            }
            setOnClickListener { onClick() }
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { ctrl ->
                ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }

    private inner class DashCanvasView : View(this@DashboardActivity) {
        private val visRect = Rect()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                post { updateControlsForOrientation(h > w) }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return

            val topBar = dp(60) + insetTop
            val safeL = insetLeft.coerceAtMost((w * 0.06f).toInt())
            val safeR = insetRight.coerceAtMost((w * 0.06f).toInt())
            visRect.set(safeL, topBar, w - safeR, h)
            try {
                renderer.draw(canvas, w, h, visRect, isPhone = true)
            } catch (t: Throwable) {
                t.printStackTrace()
            }
        }
    }
}