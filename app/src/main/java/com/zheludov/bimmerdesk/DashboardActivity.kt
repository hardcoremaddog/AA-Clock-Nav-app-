// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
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
    private lateinit var videoTextureView: TextureView
    private lateinit var dashView: DashCanvasView
    private lateinit var prevBtn: ImageButton
    private lateinit var playPauseBtn: ImageButton
    private lateinit var nextBtn: ImageButton
    private lateinit var channelsBtn: ImageButton
    private lateinit var qualityBtn: ImageButton
    private lateinit var modeBtn: ImageButton
    private lateinit var controlsBar: LinearLayout

    private var phoneVideoSurface: Surface? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var insetLeft = 0
    private var insetRight = 0
    private var insetTop = 0
    private var lastKnownPlaying: Boolean? = null

    private val onRedraw: () -> Unit = {
        mainHandler.post {
            syncVideoSurfaceAndVisibility()
            updatePlayIcon()
            refreshPlayerControlsVisibility()
            dashView.invalidate()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            WeatherManager.refreshIfNeeded(this@DashboardActivity)
            dashView.invalidate()
            val mode = Prefs.getDashMode(this@DashboardActivity)
            val videoBusy = mode == DashMode.VIDEO &&
                (VideoEngine.isPlaying || VideoEngine.isBuffering || System.currentTimeMillis() < VideoEngine.bannerUntilMs)
            val delay = when {
                mode == DashMode.SPORT_DRAG || mode == DashMode.DYNO || DragRaceManager.isArmedOrRunning() -> 75L
                ObdManager.isBoostAlertActive() -> 85L
                videoBusy -> 1000L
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

        videoTextureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    phoneVideoSurface?.release()
                    val s = Surface(surface)
                    phoneVideoSurface = s
                    val mode = Prefs.getDashMode(this@DashboardActivity)
                    if (mode == DashMode.VIDEO) {
                        VideoEngine.attachPhoneSurface(s)
                        applyVideoFitTransform()
                    }
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    applyVideoFitTransform()
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    VideoEngine.attachPhoneSurface(null)
                    phoneVideoSurface?.release()
                    phoneVideoSurface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
        root.addView(videoTextureView)

        dashView = DashCanvasView().apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                val mode = Prefs.getDashMode(this@DashboardActivity)
                if (mode == DashMode.SPORT_DRAG) {
                    DragRaceManager.cycleMode(this@DashboardActivity)
                    invalidate()
                    return@setOnClickListener
                }
                if (mode == DashMode.DYNO) {
                    GForceManager.calibrateZero()
                    Toast.makeText(
                        this@DashboardActivity,
                        S.t(this@DashboardActivity, "G-метр откалиброван (0.0G)", "G-Force zero calibrated"),
                        Toast.LENGTH_SHORT
                    ).show()
                    invalidate()
                    return@setOnClickListener
                }
                if (mode == DashMode.VIDEO) {
                    if (!VideoEngine.hasActiveVideo() && IptvRepository.getChannels(this@DashboardActivity).isNotEmpty()) {
                        openIptvPicker()
                    } else {
                        VideoEngine.showBanner(4000L)
                        invalidate()
                    }
                    return@setOnClickListener
                }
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
            setOnLongClickListener {
                when (Prefs.getDashMode(this@DashboardActivity)) {
                    DashMode.DYNO -> {
                        GForceManager.resetPeaks()
                        Toast.makeText(
                            this@DashboardActivity,
                            S.t(this@DashboardActivity, "Пики G-метра и Дино сброшены", "G-Force & Dyno peaks reset"),
                            Toast.LENGTH_SHORT
                        ).show()
                        invalidate()
                        true
                    }
                    else -> false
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

        prevBtn = circleActionBtn(R.drawable.ic_aa_prev) {
            when (Prefs.getDashMode(this)) {
                DashMode.VIDEO -> VideoEngine.prevAction(this)
                else -> MediaManager.previous()
            }
        }
        playPauseBtn = circleActionBtn(R.drawable.ic_aa_play) {
            when (Prefs.getDashMode(this)) {
                DashMode.VIDEO -> VideoEngine.playPause(this)
                else -> MediaManager.playPause()
            }
        }
        nextBtn = circleActionBtn(R.drawable.ic_aa_next) {
            when (Prefs.getDashMode(this)) {
                DashMode.VIDEO -> VideoEngine.nextAction(this)
                else -> MediaManager.next()
            }
        }
        channelsBtn = circleActionBtn(R.drawable.ic_aa_tv_list) {
            openIptvPicker()
        }
        qualityBtn = circleActionBtn(R.drawable.ic_aa_quality) {
            openQualityPicker()
        }
        modeBtn = circleActionBtn(R.drawable.ic_aa_mode) {
            val next = Prefs.cycleNextDashMode(this)
            VideoEngine.ensureModeReady(this, next)
            syncVideoSurfaceAndVisibility()
            updatePlayIcon()
            refreshPlayerControlsVisibility()
            Toast.makeText(this, S.modeTitle(this, next), Toast.LENGTH_SHORT).show()
            dashView.invalidate()
        }
        controlsBar.addView(prevBtn)
        controlsBar.addView(playPauseBtn)
        controlsBar.addView(nextBtn)
        controlsBar.addView(channelsBtn)
        controlsBar.addView(qualityBtn)
        controlsBar.addView(modeBtn)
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
        VideoEngine.addListener(onRedraw)
        Prefs.addListener(onRedraw)

        syncVideoSurfaceAndVisibility()
        val resumeMode = Prefs.getDashMode(this)
        if (resumeMode == DashMode.VIDEO) {
            VideoEngine.ensureModeReady(this, resumeMode)
        }
        updatePlayIcon()
        val dm = resources.displayMetrics
        updateControlsForOrientation(dm.heightPixels > dm.widthPixels)
        mainHandler.removeCallbacks(ticker)
        mainHandler.post(ticker)
        dashView.invalidate()
    }

    private fun openIptvPicker() {
        IptvPickerDialog.show(this) { ch, idx ->
            VideoEngine.playIptvChannel(this, ch, idx)
        }
    }

    private fun openQualityPicker() {
        val opts = VideoEngine.availableQualities
        if (opts.isEmpty()) {
            Toast.makeText(this, "Качество недоступно для этого потока", Toast.LENGTH_SHORT).show()
            return
        }
        val cur = Prefs.getPreferredYtQuality(this)
        val labels = buildList {
            add((if (cur == 0) "✓ " else "") + "Авто (720p)")
            opts.forEach { opt ->
                add((if (cur == opt.height) "✓ " else "") + opt.label)
            }
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Качество YouTube")
            .setItems(labels.toTypedArray()) { _, which ->
                val target = if (which == 0) 0 else opts[which - 1].height
                val pickedLabel = if (target == 0) "Авто (720p)" else opts[which - 1].label
                VideoEngine.selectYouTubeQuality(this, target)
                Toast.makeText(this, "Качество: $pickedLabel", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun syncVideoSurfaceAndVisibility() {
        val mode = Prefs.getDashMode(this)
        val videoMode = mode == DashMode.VIDEO
        val targetVis = if (videoMode) View.VISIBLE else View.GONE
        if (videoTextureView.visibility != targetVis) {
            videoTextureView.visibility = targetVis
        }
        if (videoMode) {
            val st = videoTextureView.surfaceTexture
            if (videoTextureView.isAvailable && st != null) {
                if (phoneVideoSurface == null || phoneVideoSurface?.isValid != true) {
                    phoneVideoSurface?.release()
                    phoneVideoSurface = Surface(st)
                }
                VideoEngine.attachPhoneSurface(phoneVideoSurface)
                applyVideoFitTransform()
            }
        } else if (phoneVideoSurface != null) {
            VideoEngine.attachPhoneSurface(null)
        }
    }

    private fun applyVideoFitTransform() {
        val vw = VideoEngine.videoWidth
        val vh = VideoEngine.videoHeight
        val tw = videoTextureView.width
        val th = videoTextureView.height
        if (vw <= 0 || vh <= 0 || tw <= 0 || th <= 0) {
            videoTextureView.setTransform(Matrix())
            return
        }
        val viewAspect = tw.toFloat() / th.toFloat()
        val videoAspect = vw.toFloat() / vh.toFloat()
        val fillCrop = Prefs.isVideoFillMode(this)
        val scaleX: Float
        val scaleY: Float
        if (!fillCrop) {
            if (videoAspect > viewAspect) {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            } else {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            }
        } else {
            if (videoAspect > viewAspect) {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            } else {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            }
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, tw / 2f, th / 2f)
        videoTextureView.setTransform(matrix)
    }

    private fun refreshPlayerControlsVisibility() {
        val dm = resources.displayMetrics
        updateControlsForOrientation(dm.heightPixels > dm.widthPixels)
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(ticker)
        GForceManager.stop()
        ObdManager.removeListeners(onRedraw, onRedraw)
        WeatherManager.removeListener(onRedraw)
        MediaManager.removeListener(onRedraw)
        VideoEngine.removeListener(onRedraw)
        Prefs.removeListener(onRedraw)
        VideoEngine.attachPhoneSurface(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        phoneVideoSurface?.release()
        phoneVideoSurface = null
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
        val mode = Prefs.getDashMode(this)
        val media = MediaManager.getState(this)
        val showTracks = mode == DashMode.VIDEO ||
            Prefs.isShowPlayer(this) ||
            media.isPlaying ||
            media.title.isNotBlank()
        val vis = if (showTracks) View.VISIBLE else View.GONE
        if (prevBtn.visibility != vis) prevBtn.visibility = vis
        if (playPauseBtn.visibility != vis) playPauseBtn.visibility = vis
        if (nextBtn.visibility != vis) nextBtn.visibility = vis
        val chVis = if (mode == DashMode.VIDEO) View.VISIBLE else View.GONE
        if (channelsBtn.visibility != chVis) channelsBtn.visibility = chVis
        val qVis = if (
            mode == DashMode.VIDEO &&
            VideoEngine.currentSourceKind == VideoEngine.MediaSourceKind.DIRECT &&
            VideoEngine.availableQualities.size > 1
        ) View.VISIBLE else View.GONE
        if (qualityBtn.visibility != qVis) qualityBtn.visibility = qVis
    }

    private fun updatePlayIcon() {
        val mode = Prefs.getDashMode(this)
        val playing = if (mode == DashMode.VIDEO) {
            VideoEngine.isPlaying
        } else {
            MediaManager.getState(this).isPlaying
        }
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
                post {
                    updateControlsForOrientation(h > w)
                    applyVideoFitTransform()
                }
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