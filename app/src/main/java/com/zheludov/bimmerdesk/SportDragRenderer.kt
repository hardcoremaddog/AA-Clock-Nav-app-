// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Razor-sharp BMW M Motorsport combat screen for F30 LCI B48 Stage 2 + xHP Stage 3.
 * Optimized for H.264 4:2:0: solid obsidian background, crisp 2px borders, zero blur.
 */
object SportDragRenderer {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val medPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val regPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    fun draw(canvas: Canvas, area: RectF, theme: DashTheme, isSmallTile: Boolean, isPhone: Boolean) {
        canvas.drawColor(0xFF050608.toInt())

        val pad = min(area.width(), area.height()) * 0.032f
        val inner = RectF(area.left + pad, area.top + pad * 0.7f, area.right - pad, area.bottom - pad * 0.7f)
        val isWide = !isSmallTile && inner.width() >= inner.height() * 1.25f

        val rpm = ObdManager.getValue(SensorType.RPM.id) ?: 0.0
        val speed = ObdManager.getValue(SensorType.SPEED.id) ?: 0.0
        val gearNum = ObdManager.getValue(SensorType.GEAR.id)?.roundToInt() ?: 0
        val oil = ObdManager.getValue(SensorType.OIL.id)
        val coolant = ObdManager.getValue(SensorType.COOLANT.id)
        val atf = ObdManager.getValue(SensorType.ATF.id)
        val boost = ObdManager.getValue(SensorType.BOOST.id)
        val timing = ObdManager.getValue(SensorType.TIMING.id)
        val intake = ObdManager.getValue(SensorType.INTAKE.id)
        val shiftRpm = Prefs.getShiftLightRpm(getContextFallback()).takeIf { it > 0 } ?: 6200

        // 1. M Shift-Light bar across the top
        val barH = max(18f, min(inner.height() * 0.095f, 34f))
        val barRect = RectF(inner.left, inner.top, inner.right, inner.top + barH)
        drawShiftLightBar(canvas, barRect, rpm, shiftRpm)

        val bodyTop = barRect.bottom + pad * 0.75f
        val bottomH = max(62f, inner.height() * 0.22f)
        val bottomRect = RectF(inner.left, inner.bottom - bottomH, inner.right, inner.bottom)
        val mainRect = RectF(inner.left, bodyTop, inner.right, bottomRect.top - pad * 0.65f)

        val isWarm = (oil == null || oil >= 80.0) && (coolant == null || coolant >= 78.0) && (atf == null || atf >= 45.0)
        val hasTemps = oil != null || coolant != null || atf != null

        if (isWide) {
            val leftW = mainRect.width() * 0.44f
            val gearCard = RectF(mainRect.left, mainRect.top, mainRect.left + leftW, mainRect.bottom)
            val dragCard = RectF(gearCard.right + pad * 0.7f, mainRect.top, mainRect.right, mainRect.bottom)
            drawGearSpeedBlock(canvas, gearCard, gearNum, rpm, speed, isWarm && hasTemps)
            drawDragPanel(canvas, dragCard, theme, isPhone)
        } else {
            val topH = mainRect.height() * 0.50f
            val gearCard = RectF(mainRect.left, mainRect.top, mainRect.right, mainRect.top + topH)
            val dragCard = RectF(mainRect.left, gearCard.bottom + pad * 0.6f, mainRect.right, mainRect.bottom)
            drawGearSpeedBlock(canvas, gearCard, gearNum, rpm, speed, isWarm && hasTemps)
            drawDragPanel(canvas, dragCard, theme, isPhone)
        }

        drawCombatBottomStrip(canvas, bottomRect, boost, oil, atf, timing, intake, theme)
    }

    private var ctxRef: Context? = null
    fun attachContext(ctx: Context) { ctxRef = ctx.applicationContext }
    private fun getContextFallback(): Context = ctxRef!!

    fun drawWithContext(
        ctx: Context,
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        isSmallTile: Boolean,
        isPhone: Boolean
    ) {
        ctxRef = ctx.applicationContext
        draw(canvas, area, theme, isSmallTile, isPhone)
    }

    private fun drawShiftLightBar(canvas: Canvas, rect: RectF, rpm: Double, shiftRpm: Int) {
        val segments = 24
        val gap = 4f
        val segW = (rect.width() - gap * (segments - 1)) / segments
        val maxRpm = (shiftRpm + 500).toDouble()
        val prog = (rpm / maxRpm).coerceIn(0.0, 1.0)
        val activeCount = (prog * segments).roundToInt()
        val flashing = rpm >= shiftRpm && ((System.currentTimeMillis() / 90L) % 2L == 0L)

        for (i in 0 until segments) {
            val l = (rect.left + i * (segW + gap)).roundToInt().toFloat()
            val r = (l + segW).roundToInt().toFloat()
            val seg = RectF(l, rect.top, r, rect.bottom)
            val frac = i.toFloat() / segments.toFloat()
            val litColor = when {
                frac < 0.50f -> 0xFF00C853.toInt() // Green
                frac < 0.75f -> 0xFFFFB300.toInt() // Amber
                else -> 0xFFFF2A1A.toInt()         // M Red
            }
            fillPaint.color = when {
                flashing -> 0xFFFF2A1A.toInt()
                i < activeCount -> litColor
                else -> 0xFF151922.toInt()
            }
            canvas.drawRoundRect(seg, 4f, 4f, fillPaint)
        }
    }

    private fun drawGearSpeedBlock(
        canvas: Canvas,
        rect: RectF,
        gearNum: Int,
        rpm: Double,
        speed: Double,
        readyWarm: Boolean
    ) {
        val ctx = getContextFallback()
        fillPaint.color = 0xFF0C0F14.toInt()
        canvas.drawRoundRect(rect, 14f, 14f, fillPaint)
        strokePaint.color = 0x44CBD5E1.toInt()
        canvas.drawRoundRect(rect, 14f, 14f, strokePaint)

        // Warm-up guard pill top-left
        val pillText = if (readyWarm) {
            S.t(ctx, "● READY", "● READY")
        } else {
            S.t(ctx, "● ПРОГРЕВ", "● WARM-UP")
        }
        val pillSize = max(12f, min(rect.height() * 0.11f, 20f))
        boldPaint.textSize = pillSize
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.color = if (readyWarm) 0xFF22C55E.toInt() else 0xFF38BDF8.toInt()
        canvas.drawText(pillText, rect.left + rect.width() * 0.06f, rect.top + pillSize * 1.45f, boldPaint)

        // Gear box on left
        val gearLabel = if (gearNum in 1..8) "$gearNum" else "N"
        val gearBoxSize = min(rect.height() * 0.62f, rect.width() * 0.42f).coerceAtLeast(52f)
        val gearBox = RectF(
            rect.left + rect.width() * 0.06f,
            rect.centerY() - gearBoxSize * 0.42f,
            rect.left + rect.width() * 0.06f + gearBoxSize,
            rect.centerY() + gearBoxSize * 0.58f
        )
        fillPaint.color = 0xFF141923.toInt()
        canvas.drawRoundRect(gearBox, 12f, 12f, fillPaint)
        strokePaint.color = if (gearNum in 1..8) 0xFF00A8E8.toInt() else 0x6694A3B8.toInt()
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(gearBox, 12f, 12f, strokePaint)
        strokePaint.strokeWidth = 2f

        boldPaint.textAlign = Paint.Align.CENTER
        boldPaint.textSize = gearBoxSize * 0.66f
        boldPaint.color = 0xFFFFFFFF.toInt()
        val gBase = gearBox.centerY() - (boldPaint.descent() + boldPaint.ascent()) / 2f
        canvas.drawText(gearLabel, gearBox.centerX(), gBase, boldPaint)

        // Speed & RPM on right
        val rx = gearBox.right + rect.width() * 0.06f
        val rw = (rect.right - rect.width() * 0.05f - rx).coerceAtLeast(40f)

        var spdSize = min(rect.height() * 0.42f, rw * 0.55f).coerceAtLeast(28f)
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = spdSize
        val spdStr = "${speed.roundToInt()}"
        val sw = boldPaint.measureText(spdStr)
        if (sw > rw * 0.72f && sw > 0f) {
            spdSize *= (rw * 0.72f / sw)
            boldPaint.textSize = spdSize
        }
        boldPaint.color = 0xFFFFFFFF.toInt()
        val spdY = rect.centerY() + spdSize * 0.05f
        canvas.drawText(spdStr, rx, spdY, boldPaint)

        regPaint.textAlign = Paint.Align.LEFT
        regPaint.textSize = max(13f, spdSize * 0.28f)
        regPaint.color = 0xFFB8C4D4.toInt()
        canvas.drawText(S.unitKmh(ctx), rx + boldPaint.measureText(spdStr) + 8f, spdY, regPaint)

        medPaint.textAlign = Paint.Align.LEFT
        medPaint.textSize = max(14f, spdSize * 0.34f)
        medPaint.color = 0xFF94A3B8.toInt()
        canvas.drawText("${rpm.roundToInt()} ${S.unitRpm(ctx)}", rx, spdY + medPaint.textSize * 1.35f, medPaint)
    }

    private fun drawDragPanel(canvas: Canvas, rect: RectF, theme: DashTheme, isPhone: Boolean) {
        val ctx = getContextFallback()
        fillPaint.color = 0xFF0C0F14.toInt()
        canvas.drawRoundRect(rect, 14f, 14f, fillPaint)
        val armed = DragRaceManager.isArmedOrRunning()
        strokePaint.color = when (DragRaceManager.state) {
            DragRaceManager.DragState.RUNNING_0_100, DragRaceManager.DragState.RUNNING_100_200 -> 0xFFFFB300.toInt()
            DragRaceManager.DragState.FINISHED -> 0xFF22C55E.toInt()
            DragRaceManager.DragState.ARMED_0_100, DragRaceManager.DragState.ARMED_100_200 -> 0xFF00A8E8.toInt()
            else -> 0x44CBD5E1.toInt()
        }
        canvas.drawRoundRect(rect, 14f, 14f, strokePaint)

        val padX = rect.width() * 0.06f
        val stateLabel = when (DragRaceManager.state) {
            DragRaceManager.DragState.IDLE -> S.t(ctx, "DRAGY • НАЖМИТЕ ДЛЯ СТАРТА", "DRAGY • TAP TO ARM")
            DragRaceManager.DragState.ARMED_0_100 -> S.t(ctx, "ГОТОВ: 0 → 100 КМ/Ч", "ARMED: 0 → 100 KM/H")
            DragRaceManager.DragState.ARMED_100_200 -> S.t(ctx, "ГОТОВ: 100 → 200 КМ/Ч", "ARMED: 100 → 200 KM/H")
            DragRaceManager.DragState.RUNNING_0_100 -> S.t(ctx, "ЗАМЕР 0 → 100...", "TIMING 0 → 100...")
            DragRaceManager.DragState.RUNNING_100_200 -> S.t(ctx, "ЗАМЕР 100 → 200...", "TIMING 100 → 200...")
            DragRaceManager.DragState.FINISHED -> DragRaceManager.statusNote.ifBlank { S.t(ctx, "ФИНИШ", "FINISHED") }
        }
        var lblSize = max(12f, min(rect.height() * 0.115f, 22f))
        medPaint.textAlign = Paint.Align.LEFT
        medPaint.textSize = lblSize
        medPaint.color = if (armed) 0xFF38BDF8.toInt() else 0xFFB0BDD0.toInt()
        val lw = medPaint.measureText(stateLabel)
        if (lw > rect.width() - padX * 2f && lw > 0f) {
            lblSize *= ((rect.width() - padX * 2f) / lw)
            medPaint.textSize = lblSize
        }
        canvas.drawText(stateLabel, rect.left + padX, rect.top + lblSize * 1.45f, medPaint)

        // Live timer
        val secStr = String.format(Locale.US, "%.2f s", DragRaceManager.elapsedMs / 1000.0)
        var tSize = min(rect.height() * 0.42f, rect.width() * 0.24f).coerceAtLeast(26f)
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = tSize
        boldPaint.color = 0xFFFFFFFF.toInt()
        val tw = boldPaint.measureText(secStr)
        if (tw > rect.width() - padX * 2f && tw > 0f) {
            tSize *= ((rect.width() - padX * 2f) / tw)
            boldPaint.textSize = tSize
        }
        canvas.drawText(secStr, rect.left + padX, rect.centerY() + tSize * 0.16f, boldPaint)

        // Best 0-100 & 100-200 row
        val b0100 = Prefs.getDragBest0100Ms(ctx)
        val b100200 = Prefs.getDragBest100200Ms(ctx)
        val s0100 = if (b0100 > 0L) String.format(Locale.US, "%.2f s", b0100 / 1000.0) else "—"
        val s100200 = if (b100200 > 0L) String.format(Locale.US, "%.2f s", b100200 / 1000.0) else "—"

        val rowY = rect.bottom - max(12f, rect.height() * 0.12f)
        var bSize = max(13f, min(rect.height() * 0.125f, if (isPhone) 22f else 24f))
        medPaint.textSize = bSize
        medPaint.color = 0xFFD8E2EE.toInt()
        medPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("0–100: $s0100", rect.left + padX, rowY, medPaint)

        medPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("100–200: $s100200", rect.right - padX, rowY, medPaint)
    }

    private fun drawCombatBottomStrip(
        canvas: Canvas,
        rect: RectF,
        boost: Double?,
        oil: Double?,
        atf: Double?,
        timing: Double?,
        intake: Double?,
        theme: DashTheme
    ) {
        val ctx = getContextFallback()
        fillPaint.color = 0xFF0C0F14.toInt()
        canvas.drawRoundRect(rect, 14f, 14f, fillPaint)
        strokePaint.color = 0x44CBD5E1.toInt()
        canvas.drawRoundRect(rect, 14f, 14f, strokePaint)

        val cells = listOf(
            Triple(
                S.t(ctx, "НАДДУВ", "BOOST"),
                if (boost != null) String.format(Locale.US, "%+.2f bar", boost) else "--",
                if (boost != null && boost > ObdManager.boostAlertBar) 0xFFFF3B30.toInt() else theme.accent
            ),
            Triple(
                S.t(ctx, "МАСЛО", "OIL"),
                if (oil != null) "${oil.roundToInt()} °C" else "--",
                if ((oil ?: 0.0) >= 115.0) 0xFFFF3B30.toInt() else 0xFFFFFFFF.toInt()
            ),
            Triple(
                S.t(ctx, "АКПП", "TRANS"),
                if (atf != null) "${atf.roundToInt()} °C" else "--",
                if ((atf ?: 0.0) >= 110.0) 0xFFFF3B30.toInt() else 0xFFFFFFFF.toInt()
            ),
            Triple(
                if (timing != null) S.t(ctx, "УОЗ", "TIMING") else S.t(ctx, "ВПУСК", "INTAKE"),
                when {
                    timing != null -> String.format(Locale.US, "%.1f°", timing)
                    intake != null -> "${intake.roundToInt()} °C"
                    else -> "--"
                },
                0xFFFFFFFF.toInt()
            )
        )

        val segW = rect.width() / cells.size
        cells.forEachIndexed { i, (label, value, color) ->
            val left = rect.left + i * segW
            val cx = left + segW / 2f
            if (i > 0) {
                val lx = left.roundToInt().toFloat()
                strokePaint.color = 0x33CBD5E1.toInt()
                canvas.drawLine(lx, rect.top + 10f, lx, rect.bottom - 10f, strokePaint)
            }
            val lSize = max(12f, min(rect.height() * 0.24f, 20f))
            medPaint.textAlign = Paint.Align.CENTER
            medPaint.textSize = lSize
            medPaint.color = 0xFF9AA8BC.toInt()
            canvas.drawText(label, cx, rect.top + rect.height() * 0.34f, medPaint)

            var vSize = max(16f, min(rect.height() * 0.42f, 34f))
            boldPaint.textAlign = Paint.Align.CENTER
            boldPaint.textSize = vSize
            val vw = boldPaint.measureText(value)
            if (vw > segW * 0.88f && vw > 0f) {
                vSize *= (segW * 0.88f / vw)
                boldPaint.textSize = vSize
            }
            boldPaint.color = color
            canvas.drawText(value, cx, rect.bottom - rect.height() * 0.20f, boldPaint)
        }
    }
}
