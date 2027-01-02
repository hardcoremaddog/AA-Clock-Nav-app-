// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.os.SystemClock

/**
 * Dragy-style 0-100 / 100-200 km/h timer with linear sub-sample interpolation,
 * best-time persistence, and TTS finish announcements.
 */
object DragRaceManager {
    enum class DragState {
        IDLE,
        ARMED_0_100,
        ARMED_100_200,
        RUNNING_0_100,
        RUNNING_100_200,
        FINISHED
    }

    @Volatile var state: DragState = DragState.IDLE
    @Volatile var elapsedMs: Long = 0L
    @Volatile var last0100Ms: Long = 0L
    @Volatile var last100200Ms: Long = 0L
    @Volatile var currentSpeedKmh: Double = 0.0
    @Volatile var peakSpeedKmh: Double = 0.0
    @Volatile var statusNote: String = ""

    private var startElapsedMs: Long = 0L
    private var prevSpeedKmh: Double = 0.0
    private var prevSampleMs: Long = 0L
    @Volatile var demoLaunchStartMs: Long = 0L

    fun arm0100(ctx: Context) {
        state = DragState.ARMED_0_100
        elapsedMs = 0L
        peakSpeedKmh = 0.0
        prevSpeedKmh = 0.0
        prevSampleMs = 0L
        demoLaunchStartMs = SystemClock.elapsedRealtime() + 800L
        statusNote = S.t(ctx, "Ожидание старта (0 → 100)", "Waiting for launch (0 → 100)")
    }

    fun arm100200(ctx: Context) {
        state = DragState.ARMED_100_200
        elapsedMs = 0L
        peakSpeedKmh = 0.0
        prevSpeedKmh = 0.0
        prevSampleMs = 0L
        demoLaunchStartMs = SystemClock.elapsedRealtime() + 800L
        statusNote = S.t(ctx, "Разгонитесь до 100 км/ч", "Accelerate past 100 km/h")
    }

    fun cycleMode(ctx: Context) {
        when (state) {
            DragState.IDLE, DragState.FINISHED -> arm0100(ctx)
            DragState.ARMED_0_100 -> arm100200(ctx)
            else -> reset()
        }
    }

    fun reset() {
        state = DragState.IDLE
        elapsedMs = 0L
        peakSpeedKmh = 0.0
        prevSpeedKmh = 0.0
        prevSampleMs = 0L
        demoLaunchStartMs = 0L
        statusNote = ""
    }

    fun isArmedOrRunning(): Boolean =
        state == DragState.ARMED_0_100 || state == DragState.ARMED_100_200 ||
            state == DragState.RUNNING_0_100 || state == DragState.RUNNING_100_200

    fun isDemoLaunchActive(): Boolean = demoLaunchStartMs > 0L && isArmedOrRunning()

    fun onSpeedSample(ctx: Context, speedKmh: Double, nowMs: Long = SystemClock.elapsedRealtime()) {
        currentSpeedKmh = speedKmh
        if (speedKmh > peakSpeedKmh) peakSpeedKmh = speedKmh

        val prevSpd = prevSpeedKmh
        val prevMs = prevSampleMs
        prevSpeedKmh = speedKmh
        prevSampleMs = nowMs

        when (state) {
            DragState.ARMED_0_100 -> {
                if (speedKmh >= 3.0) {
                    startElapsedMs = nowMs
                    state = DragState.RUNNING_0_100
                    elapsedMs = 0L
                    statusNote = S.t(ctx, "ЗАЕЗД 0 → 100", "RUN 0 → 100")
                }
            }
            DragState.RUNNING_0_100 -> {
                elapsedMs = (nowMs - startElapsedMs).coerceAtLeast(0L)
                if (speedKmh >= 100.0) {
                    val finishMs = interpolateCrossMs(prevSpd, prevMs, speedKmh, nowMs, 100.0)
                    val total = (finishMs - startElapsedMs).coerceAtLeast(100L)
                    elapsedMs = total
                    last0100Ms = total
                    val best = Prefs.getDragBest0100Ms(ctx)
                    val isNewBest = (best == 0L || total < best)
                    if (isNewBest) Prefs.setDragBest0100Ms(ctx, total)
                    state = DragState.FINISHED
                    statusNote = if (isNewBest) {
                        S.t(ctx, "НОВЫЙ РЕКОРД 0–100!", "NEW BEST 0–100!")
                    } else {
                        S.t(ctx, "ФИНИШ 0–100", "FINISH 0–100")
                    }
                    VoiceAlertManager.announceDragResult(ctx, "0-100", total, isNewBest)
                }
            }
            DragState.ARMED_100_200 -> {
                if (prevMs > 0L && prevSpd < 100.0 && speedKmh >= 100.0) {
                    startElapsedMs = interpolateCrossMs(prevSpd, prevMs, speedKmh, nowMs, 100.0)
                    state = DragState.RUNNING_100_200
                    elapsedMs = (nowMs - startElapsedMs).coerceAtLeast(0L)
                    statusNote = S.t(ctx, "ЗАЕЗД 100 → 200", "RUN 100 → 200")
                }
            }
            DragState.RUNNING_100_200 -> {
                elapsedMs = (nowMs - startElapsedMs).coerceAtLeast(0L)
                if (speedKmh >= 200.0) {
                    val finishMs = interpolateCrossMs(prevSpd, prevMs, speedKmh, nowMs, 200.0)
                    val total = (finishMs - startElapsedMs).coerceAtLeast(100L)
                    elapsedMs = total
                    last100200Ms = total
                    val best = Prefs.getDragBest100200Ms(ctx)
                    val isNewBest = (best == 0L || total < best)
                    if (isNewBest) Prefs.setDragBest100200Ms(ctx, total)
                    state = DragState.FINISHED
                    statusNote = if (isNewBest) {
                        S.t(ctx, "НОВЫЙ РЕКОРД 100–200!", "NEW BEST 100–200!")
                    } else {
                        S.t(ctx, "ФИНИШ 100–200", "FINISH 100–200")
                    }
                    VoiceAlertManager.announceDragResult(ctx, "100-200", total, isNewBest)
                }
            }
            else -> {}
        }
    }

    private fun interpolateCrossMs(
        v1: Double,
        t1: Long,
        v2: Double,
        t2: Long,
        target: Double
    ): Long {
        if (t1 <= 0L || t2 <= t1 || v2 <= v1) return t2
        val frac = ((target - v1) / (v2 - v1)).coerceIn(0.0, 1.0)
        return t1 + ((t2 - t1) * frac).toLong()
    }
}
