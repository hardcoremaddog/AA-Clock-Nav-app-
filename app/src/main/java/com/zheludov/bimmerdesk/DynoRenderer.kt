// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Razor-sharp BMW M Motorsport G-Force Radar + Live Sport Displays (HP / Nm) + Sparkline.
 * Designed for H.264 4:2:0 anti-blur clarity: obsidian #050608 background, crisp 2px borders.
 */
object DynoRenderer {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val medPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val regPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val sparkPath = Path()

    private const val BG_OBSIDIAN = 0xFF050608.toInt()
    private const val CARD_BG = 0xFF0D1118.toInt()
    private const val CARD_BORDER = 0xFF243044.toInt()
    private const val CYAN = 0xFF00C2FF.toInt()
    private const val BLUE_M = 0xFF0070FF.toInt()
    private const val AMBER = 0xFFFFB020.toInt()
    private const val RED_M = 0xFFFF3B30.toInt()
    private const val SUB = 0xFF8FA1B8.toInt()
    private const val SEG_OFF = 0xFF1A2230.toInt()

    fun draw(ctx: Context, canvas: Canvas, area: RectF, isSmallTile: Boolean, isPhone: Boolean) {
        val snap = GForceManager.sample(ctx)
        canvas.drawColor(BG_OBSIDIAN)

        val pad = min(area.width(), area.height()) * 0.032f
        val inner = RectF(area.left + pad, area.top + pad * 0.7f, area.right - pad, area.bottom - pad * 0.7f)
        val isWide = !isSmallTile && inner.width() >= inner.height() * 1.25f

        val gearNum = ObdManager.getValue(SensorType.GEAR.id)?.roundToInt() ?: 0
        val coolant = ObdManager.getValue(SensorType.COOLANT.id)
        val oil = ObdManager.getValue(SensorType.OIL.id)
        val atf = ObdManager.getValue(SensorType.ATF.id)

        when {
            isSmallTile -> drawCompact(ctx, canvas, inner, snap)
            isWide -> drawWide(ctx, canvas, inner, snap, gearNum, coolant, oil, atf, isPhone)
            else -> drawPortrait(ctx, canvas, inner, snap, gearNum, coolant, oil, atf)
        }
    }

    private fun drawCard(canvas: Canvas, rect: RectF, radius: Float = 16f, borderColor: Int = CARD_BORDER) {
        fillPaint.color = CARD_BG
        canvas.drawRoundRect(rect, radius, radius, fillPaint)
        strokePaint.color = borderColor
        strokePaint.strokeWidth = 2f
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun drawWide(
        ctx: Context,
        canvas: Canvas,
        inner: RectF,
        snap: DynoSnapshot,
        gearNum: Int,
        coolant: Double?,
        oil: Double?,
        atf: Double?,
        isPhone: Boolean
    ) {
        val gap = min(inner.width(), inner.height()) * 0.025f
        val leftW = (inner.width() - gap) * 0.44f
        val leftCard = RectF(inner.left, inner.top, inner.left + leftW, inner.bottom)
        drawGRadarCard(ctx, canvas, leftCard, snap, compact = false, isPhone = isPhone)

        val rightL = leftCard.right + gap
        val rightW = inner.right - rightL
        val hAvail = inner.height() - gap * 2f
        val hpH = hAvail * 0.34f
        val nmH = hAvail * 0.34f
        val hpCard = RectF(rightL, inner.top, inner.right, inner.top + hpH)
        val nmCard = RectF(rightL, hpCard.bottom + gap, inner.right, hpCard.bottom + gap + nmH)
        val sparkCard = RectF(rightL, nmCard.bottom + gap, inner.right, inner.bottom)

        drawMetricBarCard(
            canvas, hpCard,
            label = S.t(ctx, "МОЩНОСТЬ", "POWER"),
            value = snap.hp,
            unit = S.t(ctx, "Л.С.", "HP"),
            peak = snap.peakHp,
            maxScale = 360.0,
            isPower = true
        )
        drawMetricBarCard(
            canvas, nmCard,
            label = S.t(ctx, "МОМЕНТ", "TORQUE"),
            value = snap.nm,
            unit = S.t(ctx, "Нм", "Nm"),
            peak = snap.peakNm,
            maxScale = 500.0,
            isPower = false
        )
        drawSparklineCard(ctx, canvas, sparkCard, snap, gearNum, coolant, oil, atf, widthHint = rightW)
    }

    private fun drawPortrait(
        ctx: Context,
        canvas: Canvas,
        inner: RectF,
        snap: DynoSnapshot,
        gearNum: Int,
        coolant: Double?,
        oil: Double?,
        atf: Double?
    ) {
        val gap = min(inner.width(), inner.height()) * 0.024f
        val hAvail = inner.height() - gap * 2f
        val radarH = hAvail * 0.45f
        val midH = hAvail * 0.32f

        val radarCard = RectF(inner.left, inner.top, inner.right, inner.top + radarH)
        drawGRadarCard(ctx, canvas, radarCard, snap, compact = false, isPhone = true)

        val midTop = radarCard.bottom + gap
        val halfW = (inner.width() - gap) / 2f
        val hpCard = RectF(inner.left, midTop, inner.left + halfW, midTop + midH)
        val nmCard = RectF(hpCard.right + gap, midTop, inner.right, midTop + midH)

        drawMetricBarCard(
            canvas, hpCard,
            label = S.t(ctx, "МОЩНОСТЬ", "POWER"),
            value = snap.hp,
            unit = S.t(ctx, "Л.С.", "HP"),
            peak = snap.peakHp,
            maxScale = 360.0,
            isPower = true
        )
        drawMetricBarCard(
            canvas, nmCard,
            label = S.t(ctx, "МОМЕНТ", "TORQUE"),
            value = snap.nm,
            unit = S.t(ctx, "Нм", "Nm"),
            peak = snap.peakNm,
            maxScale = 500.0,
            isPower = false
        )

        val sparkCard = RectF(inner.left, nmCard.bottom + gap, inner.right, inner.bottom)
        drawSparklineCard(ctx, canvas, sparkCard, snap, gearNum, coolant, oil, atf, widthHint = inner.width())
    }

    private fun drawCompact(ctx: Context, canvas: Canvas, inner: RectF, snap: DynoSnapshot) {
        val gap = min(inner.width(), inner.height()) * 0.03f
        val radarH = (inner.height() - gap) * 0.66f
        val radarCard = RectF(inner.left, inner.top, inner.right, inner.top + radarH)
        drawGRadarCard(ctx, canvas, radarCard, snap, compact = true, isPhone = false)

        val botCard = RectF(inner.left, radarCard.bottom + gap, inner.right, inner.bottom)
        drawCard(canvas, botCard, radius = 14f)

        val midX = botCard.centerX()
        strokePaint.color = CARD_BORDER
        strokePaint.strokeWidth = 2f
        canvas.drawLine(midX, botCard.top + botCard.height() * 0.18f, midX, botCard.bottom - botCard.height() * 0.18f, strokePaint)

        val valSize = max(18f, min(botCard.height() * 0.44f, botCard.width() * 0.15f))
        val lblSize = max(10f, valSize * 0.34f)

        boldPaint.textAlign = Paint.Align.CENTER
        boldPaint.textSize = valSize
        boldPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawText("${snap.hp.roundToInt()}", botCard.left + botCard.width() * 0.25f, botCard.centerY() + valSize * 0.14f, boldPaint)
        canvas.drawText("${snap.nm.roundToInt()}", botCard.left + botCard.width() * 0.75f, botCard.centerY() + valSize * 0.14f, boldPaint)

        medPaint.textAlign = Paint.Align.CENTER
        medPaint.textSize = lblSize
        medPaint.color = CYAN
        canvas.drawText(S.t(ctx, "Л.С.", "HP"), botCard.left + botCard.width() * 0.25f, botCard.bottom - lblSize * 0.9f, medPaint)
        medPaint.color = AMBER
        canvas.drawText(S.t(ctx, "Нм", "Nm"), botCard.left + botCard.width() * 0.75f, botCard.bottom - lblSize * 0.9f, medPaint)
    }

    private fun drawGRadarCard(
        ctx: Context,
        canvas: Canvas,
        card: RectF,
        snap: DynoSnapshot,
        compact: Boolean,
        isPhone: Boolean
    ) {
        drawCard(canvas, card, radius = 16f)
        val pad = min(card.width(), card.height()) * 0.06f

        val hdrSize = if (compact) max(12f, card.height() * 0.08f) else max(14f, min(card.height() * 0.062f, 22f))
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = hdrSize
        boldPaint.color = 0xFFFFFFFF.toInt()
        val hdrText = if (snap.isDemoSim) "G-FORCE  DEMO" else "G-FORCE"
        canvas.drawText(hdrText, card.left + pad, card.top + pad + hdrSize * 0.85f, boldPaint)

        boldPaint.textAlign = Paint.Align.RIGHT
        boldPaint.textSize = hdrSize * 1.1f
        boldPaint.color = gColor(snap.totalG)
        canvas.drawText(String.format(Locale.US, "%.2f G", snap.totalG), card.right - pad, card.top + pad + hdrSize * 0.85f, boldPaint)

        val footerReserve = if (compact) pad else hdrSize * 2.1f
        val availTop = card.top + pad + hdrSize * 1.4f
        val availBot = card.bottom - footerReserve
        val cx = card.centerX()
        val cy = (availTop + availBot) / 2f
        val radius = min(card.width() - pad * 2.4f, availBot - availTop) * 0.45f
        if (radius <= 16f) return

        // Radar rings: 0.5G, 1.0G, 1.5G
        val scaleG = 1.5f
        strokePaint.strokeWidth = 2f
        val rings = listOf(0.5f, 1.0f, 1.5f)
        rings.forEachIndexed { idx, g ->
            val r = radius * (g / scaleG)
            strokePaint.color = if (idx == 2) 0xFF33435C.toInt() else 0xFF1E293B.toInt()
            canvas.drawCircle(cx, cy, r, strokePaint)
        }

        // Crosshairs
        strokePaint.color = 0xFF233044.toInt()
        strokePaint.strokeWidth = 1.5f
        canvas.drawLine(cx - radius, cy, cx + radius, cy, strokePaint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, strokePaint)

        // Ring scale labels
        regPaint.textAlign = Paint.Align.LEFT
        regPaint.textSize = max(9f, radius * 0.11f)
        regPaint.color = 0xFF566882.toInt()
        canvas.drawText("0.5", cx + 4f, cy - radius * (0.5f / scaleG) + regPaint.textSize, regPaint)
        canvas.drawText("1.0", cx + 4f, cy - radius * (1.0f / scaleG) + regPaint.textSize, regPaint)

        // 18-point fading cyan trail
        val tr = snap.trail
        if (tr.size > 1) {
            for (i in 1 until tr.size) {
                val frac = i.toFloat() / tr.size
                val p0 = tr[i - 1]
                val p1 = tr[i]
                val x0 = cx + (p0.first / scaleG).coerceIn(-1f, 1f) * radius
                val y0 = cy - (p0.second / scaleG).coerceIn(-1f, 1f) * radius
                val x1 = cx + (p1.first / scaleG).coerceIn(-1f, 1f) * radius
                val y1 = cy - (p1.second / scaleG).coerceIn(-1f, 1f) * radius
                linePaint.color = ((frac * 210).toInt().coerceIn(20, 210) shl 24) or 0x00C2FF
                linePaint.strokeWidth = max(2f, radius * 0.048f * frac)
                canvas.drawLine(x0, y0, x1, y1, linePaint)
            }
        }

        // G-Ball dot (crisp double ring, zero blur for H.264)
        val dotX = cx + (snap.gx / scaleG).coerceIn(-1f, 1f) * radius
        val dotY = cy - (snap.gy / scaleG).coerceIn(-1f, 1f) * radius
        val dotR = max(7f, radius * 0.105f)
        val col = gColor(snap.totalG)
        fillPaint.color = (0x55 shl 24) or (col and 0x00FFFFFF)
        canvas.drawCircle(dotX, dotY, dotR * 1.65f, fillPaint)
        fillPaint.color = col
        canvas.drawCircle(dotX, dotY, dotR, fillPaint)
        fillPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(dotX, dotY, dotR * 0.42f, fillPaint)

        // 4 directional peak labels
        if (!compact) {
            val pkSize = max(11f, min(radius * 0.125f, if (isPhone) 18f else 17f))
            medPaint.textSize = pkSize
            medPaint.color = SUB
            medPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(String.format(Locale.US, "↑ %.2f", snap.maxAccelG), cx, cy - radius - pkSize * 0.35f, medPaint)
            canvas.drawText(String.format(Locale.US, "↓ %.2f", snap.maxBrakeG), cx, cy + radius + pkSize * 1.05f, medPaint)

            medPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(String.format(Locale.US, "← %.2f", snap.maxLeftG), card.left + pad, cy + pkSize * 0.35f, medPaint)
            medPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(String.format(Locale.US, "%.2f →", snap.maxRightG), card.right - pad, cy + pkSize * 0.35f, medPaint)

            // Footer MAX G + hint
            regPaint.textAlign = Paint.Align.LEFT
            regPaint.textSize = max(10f, hdrSize * 0.72f)
            regPaint.color = SUB
            canvas.drawText(
                String.format(Locale.US, "MAX %.2f G", snap.maxTotalG),
                card.left + pad,
                card.bottom - pad * 0.75f,
                regPaint
            )
            if (isPhone) {
                regPaint.textAlign = Paint.Align.RIGHT
                regPaint.color = 0xFF5D708A.toInt()
                canvas.drawText(S.t(ctx, "Тап: 0.0G • Долгий: сброс", "Tap: 0.0G • Hold: reset"), card.right - pad, card.bottom - pad * 0.75f, regPaint)
            }
        }
    }

    private fun drawMetricBarCard(
        canvas: Canvas,
        card: RectF,
        label: String,
        value: Double,
        unit: String,
        peak: Double,
        maxScale: Double,
        isPower: Boolean
    ) {
        drawCard(canvas, card, radius = 16f)
        val pad = min(card.width(), card.height()) * 0.09f

        val lblSize = max(11f, min(card.height() * 0.145f, 18f))
        medPaint.textAlign = Paint.Align.LEFT
        medPaint.textSize = lblSize
        medPaint.color = SUB
        canvas.drawText(label, card.left + pad, card.top + pad + lblSize * 0.85f, medPaint)

        boldPaint.textAlign = Paint.Align.RIGHT
        boldPaint.textSize = lblSize
        boldPaint.color = if (isPower) CYAN else AMBER
        canvas.drawText("MAX ${peak.roundToInt()}", card.right - pad, card.top + pad + lblSize * 0.85f, boldPaint)

        // Giant white value + unit
        val valSize = max(28f, min(card.height() * 0.50f, card.width() * 0.24f))
        val valText = "${value.roundToInt()}"
        val valY = card.top + card.height() * 0.64f
        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.textSize = valSize
        boldPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawText(valText, card.left + pad, valY, boldPaint)
        val valW = boldPaint.measureText(valText)

        medPaint.textAlign = Paint.Align.LEFT
        medPaint.textSize = max(13f, valSize * 0.36f)
        medPaint.color = SUB
        canvas.drawText(unit, card.left + pad + valW + 8f, valY - valSize * 0.05f, medPaint)

        // 20-segment crisp M bar with peak tick
        val barTop = card.bottom - pad - max(12f, card.height() * 0.17f)
        val barBot = card.bottom - pad * 0.85f
        val barLeft = card.left + pad
        val barRight = card.right - pad
        val segs = 20
        val segGap = 4f
        val segW = (barRight - barLeft - segGap * (segs - 1)) / segs
        val filledCount = ((value / maxScale).coerceIn(0.0, 1.0) * segs).roundToInt()
        val peakIdx = ((peak / maxScale).coerceIn(0.0, 1.0) * (segs - 1)).roundToInt()

        for (i in 0 until segs) {
            val l = barLeft + i * (segW + segGap)
            val r = l + segW
            val frac = i.toFloat() / (segs - 1)
            fillPaint.color = when {
                i < filledCount -> {
                    if (isPower) {
                        when {
                            frac < 0.45f -> CYAN
                            frac < 0.78f -> BLUE_M
                            else -> RED_M
                        }
                    } else {
                        when {
                            frac < 0.60f -> AMBER
                            else -> RED_M
                        }
                    }
                }
                else -> SEG_OFF
            }
            canvas.drawRoundRect(RectF(l, barTop, r, barBot), 4f, 4f, fillPaint)
            if (peak > 1.0 && i == peakIdx) {
                fillPaint.color = 0xFFFFFFFF.toInt()
                canvas.drawRect(l + segW * 0.35f, barTop - 3f, r - segW * 0.35f, barBot + 3f, fillPaint)
            }
        }
    }

    private fun drawSparklineCard(
        ctx: Context,
        canvas: Canvas,
        card: RectF,
        snap: DynoSnapshot,
        gearNum: Int,
        coolant: Double?,
        oil: Double?,
        atf: Double?,
        widthHint: Float
    ) {
        drawCard(canvas, card, radius = 16f)
        val pad = min(card.width(), card.height()) * 0.10f

        val topStripH = max(20f, card.height() * 0.28f)
        val txtSize = max(11f, min(topStripH * 0.66f, widthHint * 0.036f))

        // Top telemetry strip: BOOST, GEAR, COOLANT/OIL/ATF
        medPaint.textAlign = Paint.Align.LEFT
        medPaint.textSize = txtSize
        medPaint.color = CYAN
        val boostStr = String.format(Locale.US, "%s %.2f bar", S.t(ctx, "НАДДУВ", "BOOST"), snap.boostBar)
        canvas.drawText(boostStr, card.left + pad, card.top + pad + txtSize * 0.7f, medPaint)

        val gearLabel = if (gearNum > 0) "M$gearNum" else "D/N"
        boldPaint.textAlign = Paint.Align.CENTER
        boldPaint.textSize = txtSize * 1.05f
        boldPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawText(gearLabel, card.centerX(), card.top + pad + txtSize * 0.7f, boldPaint)

        val thermParts = mutableListOf<String>()
        coolant?.let { thermParts.add("${S.t(ctx, "ОЖ", "C")} ${it.roundToInt()}°") }
        oil?.let { thermParts.add("${S.t(ctx, "М", "O")} ${it.roundToInt()}°") }
        atf?.let { thermParts.add("${S.t(ctx, "АКПП", "ATF")} ${it.roundToInt()}°") }
        medPaint.textAlign = Paint.Align.RIGHT
        medPaint.textSize = txtSize * 0.92f
        medPaint.color = SUB
        canvas.drawText(thermParts.joinToString("  "), card.right - pad, card.top + pad + txtSize * 0.7f, medPaint)

        // Graph bounds
        val gLeft = card.left + pad
        val gRight = card.right - pad
        val gTop = card.top + pad + topStripH
        val gBot = card.bottom - pad * 0.85f
        val gW = gRight - gLeft
        val gH = gBot - gTop
        if (gW <= 20f || gH <= 14f) return

        // Baseline grid
        strokePaint.color = 0xFF1A2434.toInt()
        strokePaint.strokeWidth = 1.5f
        canvas.drawLine(gLeft, gBot, gRight, gBot, strokePaint)
        canvas.drawLine(gLeft, (gTop + gBot) / 2f, gRight, (gTop + gBot) / 2f, strokePaint)

        // HP polyline (amber)
        drawPolyline(canvas, snap.hpHistory, 360f, gLeft, gTop, gW, gH, AMBER, 3.5f)
        // Boost polyline (cyan)
        drawPolyline(canvas, snap.boostHistory, 2.2f, gLeft, gTop, gW, gH, CYAN, 3.0f)
    }

    private fun drawPolyline(
        canvas: Canvas,
        data: List<Float>,
        maxVal: Float,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        color: Int,
        strokeWidth: Float
    ) {
        if (data.size < 2) return
        sparkPath.reset()
        val denom = (data.size - 1).coerceAtLeast(1)
        data.forEachIndexed { idx, v ->
            val x = left + width * (idx.toFloat() / denom)
            val norm = (v / maxVal).coerceIn(0f, 1f)
            val y = top + height * (1f - norm)
            if (idx == 0) sparkPath.moveTo(x, y) else sparkPath.lineTo(x, y)
        }
        linePaint.color = color
        linePaint.strokeWidth = strokeWidth
        canvas.drawPath(sparkPath, linePaint)
    }

    private fun gColor(totalG: Float): Int = when {
        totalG >= 0.95f -> RED_M
        totalG >= 0.60f -> AMBER
        else -> CYAN
    }
}
