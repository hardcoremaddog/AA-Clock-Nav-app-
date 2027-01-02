// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class DynoSnapshot(
    val gx: Float,
    val gy: Float,
    val totalG: Float,
    val maxAccelG: Float,
    val maxBrakeG: Float,
    val maxLeftG: Float,
    val maxRightG: Float,
    val maxTotalG: Float,
    val trail: List<Pair<Float, Float>>,
    val hp: Double,
    val nm: Double,
    val peakHp: Double,
    val peakNm: Double,
    val boostBar: Double,
    val peakBoost: Double,
    val hpHistory: List<Float>,
    val boostHistory: List<Float>,
    val isDemoSim: Boolean
)

/**
 * Hardware accelerometer G-Force radar (zero permissions) + live OBD-II power/torque
 * calculator for BMW M Sport Displays & Dyno sparkline.
 */
object GForceManager : SensorEventListener {
    private const val GRAVITY = 9.80665f
    private const val MAX_G = 2.0f
    private const val AUTO_STOP_MS = 4500L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var registered = false
    private var usingLinearAccel = false
    private val gravityEst = FloatArray(3)

    private var rawX = 0f
    private var rawY = 0f
    private var zeroX = 0f
    private var zeroY = 0f

    private var smoothGx = 0f
    private var smoothGy = 0f
    private var maxAccelG = 0f
    private var maxBrakeG = 0f
    private var maxLeftG = 0f
    private var maxRightG = 0f
    private var maxTotalG = 0f

    private var smoothHp = 0.0
    private var smoothNm = 0.0
    private var peakHp = 0.0
    private var peakNm = 0.0
    private var peakBoost = 0.0

    private val trail = ArrayDeque<Pair<Float, Float>>()
    private val hpHistory = ArrayDeque<Float>()
    private val boostHistory = ArrayDeque<Float>()
    private var lastTrailMs = 0L
    private var lastHistMs = 0L
    private var lastSampleMs = 0L

    private val autoStopRunnable = Runnable {
        if (System.currentTimeMillis() - lastSampleMs >= AUTO_STOP_MS) {
            stop()
        }
    }

    private fun ensureStarted(ctx: Context) {
        if (registered) return
        val sm = ctx.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sensorManager = sm
        val lin = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val sensor = lin ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        usingLinearAccel = (lin != null)
        registered = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        mainHandler.removeCallbacks(autoStopRunnable)
        if (registered) {
            try {
                sensorManager?.unregisterListener(this)
            } catch (_: Exception) {}
            registered = false
        }
    }

    fun calibrateZero() {
        synchronized(this) {
            zeroX = rawX
            zeroY = rawY
            smoothGx = 0f
            smoothGy = 0f
            trail.clear()
        }
    }

    fun resetPeaks() {
        synchronized(this) {
            maxAccelG = 0f
            maxBrakeG = 0f
            maxLeftG = 0f
            maxRightG = 0f
            maxTotalG = 0f
            peakHp = 0.0
            peakNm = 0.0
            peakBoost = 0.0
            trail.clear()
            hpHistory.clear()
            boostHistory.clear()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val ax: Float
        val ay: Float
        if (usingLinearAccel) {
            ax = event.values[0]
            ay = event.values[1]
        } else {
            val alpha = 0.85f
            gravityEst[0] = alpha * gravityEst[0] + (1f - alpha) * event.values[0]
            gravityEst[1] = alpha * gravityEst[1] + (1f - alpha) * event.values[1]
            gravityEst[2] = alpha * gravityEst[2] + (1f - alpha) * event.values[2]
            ax = event.values[0] - gravityEst[0]
            ay = event.values[1] - gravityEst[1]
        }
        synchronized(this) {
            rawX = ax
            rawY = ay
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    fun sample(ctx: Context): DynoSnapshot {
        val now = System.currentTimeMillis()
        lastSampleMs = now
        ensureStarted(ctx)
        mainHandler.removeCallbacks(autoStopRunnable)
        mainHandler.postDelayed(autoStopRunnable, AUTO_STOP_MS + 200L)

        val demo = Prefs.isDemoMode(ctx)
        val rpm = ObdManager.getValue(SensorType.RPM.id) ?: 0.0
        val maf = ObdManager.getValue(SensorType.MAF.id)
        val boost = (ObdManager.getValue(SensorType.BOOST.id) ?: 0.0).coerceAtLeast(0.0)
        val load = ObdManager.getValue(SensorType.LOAD.id) ?: ObdManager.getValue(SensorType.ABS_LOAD.id)

        synchronized(this) {
            val rawGx = ((rawX - zeroX) / GRAVITY).coerceIn(-MAX_G, MAX_G)
            val rawGy = ((rawY - zeroY) / GRAVITY).coerceIn(-MAX_G, MAX_G)
            val isDemoSim = demo && abs(rawGx) < 0.08f && abs(rawGy) < 0.08f

            val targetGx: Float
            val targetGy: Float
            if (isDemoSim) {
                val t = now / 1000.0
                val boostG = (boost.coerceIn(-0.2, 2.0) * 0.24).toFloat()
                targetGx = (sin(t * 0.85) * 0.62 + sin(t * 2.1) * 0.16).toFloat().coerceIn(-1.2f, 1.2f)
                targetGy = (cos(t * 0.62) * 0.52 + boostG * 0.45).toFloat().coerceIn(-1.1f, 1.1f)
            } else {
                targetGx = rawGx
                targetGy = rawGy
            }

            smoothGx += (targetGx - smoothGx) * 0.28f
            smoothGy += (targetGy - smoothGy) * 0.28f

            val totalG = hypot(smoothGx, smoothGy)
            if (smoothGy > maxAccelG) maxAccelG = smoothGy
            if (-smoothGy > maxBrakeG) maxBrakeG = -smoothGy
            if (smoothGx > maxRightG) maxRightG = smoothGx
            if (-smoothGx > maxLeftG) maxLeftG = -smoothGx
            if (totalG > maxTotalG) maxTotalG = totalG

            val rawHp = when {
                maf != null && maf > 1.5 -> (maf * 1.26).coerceIn(0.0, 600.0)
                rpm > 500.0 -> {
                    val loadFrac = ((load ?: 28.0) / 100.0).coerceIn(0.08, 1.4)
                    val boostFactor = (1.0 + boost.coerceIn(-0.6, 2.2) * 0.65).coerceAtLeast(0.45)
                    val rpmFrac = (rpm / 6200.0).coerceIn(0.05, 1.15)
                    (rpmFrac * loadFrac * boostFactor * 235.0).coerceIn(0.0, 520.0)
                }
                else -> 0.0
            }
            smoothHp += (rawHp - smoothHp) * 0.25
            smoothNm = if (rpm >= 600.0) (smoothHp * 7023.5 / rpm).coerceIn(0.0, 800.0) else 0.0

            if (smoothHp > peakHp) peakHp = smoothHp
            if (smoothNm > peakNm) peakNm = smoothNm
            if (boost > peakBoost) peakBoost = boost

            if (now - lastTrailMs >= 60L) {
                lastTrailMs = now
                trail.addLast(smoothGx to smoothGy)
                while (trail.size > 18) trail.removeFirst()
            }
            if (now - lastHistMs >= 250L) {
                lastHistMs = now
                hpHistory.addLast(smoothHp.toFloat())
                boostHistory.addLast(boost.coerceAtLeast(0.0).toFloat())
                while (hpHistory.size > 36) hpHistory.removeFirst()
                while (boostHistory.size > 36) boostHistory.removeFirst()
            }

            return DynoSnapshot(
                gx = smoothGx,
                gy = smoothGy,
                totalG = totalG,
                maxAccelG = maxAccelG,
                maxBrakeG = maxBrakeG,
                maxLeftG = maxLeftG,
                maxRightG = maxRightG,
                maxTotalG = maxTotalG,
                trail = trail.toList(),
                hp = smoothHp,
                nm = smoothNm,
                peakHp = peakHp,
                peakNm = peakNm,
                boostBar = boost,
                peakBoost = peakBoost,
                hpHistory = hpHistory.toList(),
                boostHistory = boostHistory.toList(),
                isDemoSim = isDemoSim
            )
        }
    }
}
