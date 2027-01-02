// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class DashStyleRenderer(
    private val ctx: Context,
    private val base: DashRenderer
) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val needlePath = Path()
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private val minVals = HashMap<String, Double>()
    private val maxVals = HashMap<String, Double>()

    private fun trackMinMax(slotId: String, v: Double?): Pair<Double?, Double?> {
        if (v == null || v.isNaN() || v.isInfinite()) return minVals[slotId] to maxVals[slotId]
        val prevMin = minVals[slotId]
        val prevMax = maxVals[slotId]
        val nextMin = if (prevMin == null || v < prevMin) v else prevMin
        val nextMax = if (prevMax == null || v > prevMax) v else prevMax
        minVals[slotId] = nextMin
        maxVals[slotId] = nextMax
        return nextMin to nextMax
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun sensorAccentColor(slotId: String, rawVal: Double?, theme: DashTheme): Int {
        val st = SensorType.byId(slotId)
        if (st == SensorType.BOOST && (rawVal ?: 0.0) > ObdManager.boostAlertBar) {
            return base.mRed
        }
        if (st != null && st.isEngineThermal && rawVal != null && Prefs.isTempColoring(ctx) && !theme.strictDigits) {
            return base.computeSmoothThermalColor(rawVal)
        }
        return theme.accent
    }

    private fun contrastAccentColor(slotId: String, rawVal: Double?, theme: DashTheme): Int {
        val baseAccent = sensorAccentColor(slotId, rawVal, theme)
        return if (theme == DashTheme.STRICT_BW && baseAccent == 0xFFFFFFFF.toInt()) {
            0xFFFF451A.toInt()
        } else {
            baseAccent
        }
    }

    private fun sensorDigitColor(slotId: String, rawVal: Double?, theme: DashTheme): Int {
        if (rawVal == null) return theme.sub
        val st = SensorType.byId(slotId)
        if (st == SensorType.BOOST && rawVal > ObdManager.boostAlertBar) return base.mRed
        if (st != null && st.isEngineThermal && Prefs.isTempColoring(ctx) && !theme.strictDigits) {
            return base.computeSmoothThermalColor(rawVal)
        }
        return theme.text
    }

    fun drawFullscreen(
        canvas: Canvas,
        area: RectF,
        fullH: Float,
        theme: DashTheme,
        style: DashStyle,
        showPlayer: Boolean,
        isPhone: Boolean
    ) {
        when (style) {
            DashStyle.CONTRAST -> {
                drawContrastFullscreen(canvas, area, fullH, theme, showPlayer, isPhone)
                return
            }
            DashStyle.SPORT_DIALS -> {
                drawSportDialsFullscreen(canvas, area, fullH, theme, showPlayer, isPhone)
                return
            }
            DashStyle.PRO_BARS -> {
                drawProBarsFullscreen(canvas, area, fullH, theme, showPlayer, isPhone)
                return
            }
            DashStyle.MINIMAL -> {}
            else -> return
        }

        val pad = min(area.width(), fullH) * 0.026f
        val bodyTop: Float
        val weatherRect: RectF
        if (area.top >= 46f) {
            weatherRect = RectF(area.left + pad, pad * 0.25f, area.right - pad, area.top)
            bodyTop = area.top + pad * 0.30f
        } else {
            val topBarH = max(44f, min(area.height() * 0.13f, 64f))
            weatherRect = RectF(area.left + pad, area.top + pad * 0.25f, area.right - pad, area.top + pad * 0.25f + topBarH)
            bodyTop = weatherRect.bottom + pad * 0.35f
        }

        base.drawWeatherHeader(canvas, weatherRect, theme, isPhone)

        val bodyRect = RectF(area.left + pad, bodyTop, area.right - pad, area.bottom - pad * 0.70f)
        val gap = min(bodyRect.width(), bodyRect.height()) * 0.024f
        val gridCount = Prefs.getGridCount(ctx)
        val telemetryRect: RectF

        if (showPlayer) {
            val maxPlayerFrac = if (gridCount == 4) 0.30f else 0.34f
            val targetSquare = bodyRect.height() * 0.71f
            val playerW = targetSquare.coerceIn(bodyRect.width() * 0.23f, bodyRect.width() * maxPlayerFrac)
            val playerRect = RectF(bodyRect.right - playerW, bodyRect.top, bodyRect.right, bodyRect.bottom)
            base.drawPlayerCard(canvas, playerRect, theme, isPhone)
            telemetryRect = RectF(bodyRect.left, bodyRect.top, playerRect.left - gap, bodyRect.bottom)
        } else {
            telemetryRect = bodyRect
        }

        val topIds = Prefs.getTopSlotIds(ctx).take(gridCount)
        val bottomIds = Prefs.getBottomSlotIds(ctx).take(gridCount)
        drawMinimalFullscreen(canvas, telemetryRect, topIds, bottomIds, theme, gap, isPhone)
    }

    private fun drawMinimalFullscreen(
        canvas: Canvas,
        rect: RectF,
        topIds: List<String>,
        bottomIds: List<String>,
        theme: DashTheme,
        gap: Float,
        isPhone: Boolean
    ) {
        val bottomBarH = max(68f, rect.height() * 0.24f)
        val gaugesRect = RectF(rect.left, rect.top, rect.right, rect.bottom - bottomBarH - gap)
        val bottomRect = RectF(rect.left, gaugesRect.bottom + gap, rect.right, rect.bottom)

        val count = topIds.size.coerceAtLeast(1)
        val cellW = (gaugesRect.width() - gap * (count - 1)) / count
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

        topIds.forEachIndexed { idx, slotId ->
            val left = gaugesRect.left + idx * (cellW + gap)
            val cell = RectF(left, gaugesRect.top, left + cellW, gaugesRect.bottom)
            val title = S.slotShortTitle(ctx, slotId)
            val rawVal = ObdManager.getValue(slotId)
            val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
            val accent = sensorAccentColor(slotId, rawVal, theme)
            val isBoost = SensorType.byId(slotId) == SensorType.BOOST

            var lblSize = if (isPhone) {
                (cell.height() * 0.095f * fontScale).coerceIn(13f, cell.height() * 0.18f)
            } else {
                (cell.height() * 0.105f).coerceIn(15f, 28f)
            }
            titlePaint.textSize = lblSize
            titlePaint.color = theme.sub
            titlePaint.textAlign = Paint.Align.CENTER
            val lw = titlePaint.measureText(title)
            if (lw > cell.width() * 0.92f && lw > 0f) {
                lblSize = max(lblSize * (cell.width() * 0.92f / lw), 12f)
                titlePaint.textSize = lblSize
            }
            val lblY = cell.top + lblSize * 1.15f
            canvas.drawText(title, cell.centerX(), lblY, titlePaint)

            val availH = cell.bottom - (lblY + cell.height() * 0.06f)
            val diameter = min(cell.width() * 0.86f, availH * 0.88f).coerceAtLeast(48f)
            val r = diameter / 2f
            val cx = cell.centerX()
            val cy = lblY + cell.height() * 0.06f + availH / 2f
            val ringRect = RectF(cx - r, cy - r, cx + r, cy + r)
            val ringStroke = max(5.5f, diameter * 0.070f)

            strokePaint.strokeWidth = ringStroke
            strokePaint.color = withAlpha(0xFFFFFFFF.toInt(), 26)
            canvas.drawCircle(cx, cy, r, strokePaint)

            val sweep = (360f * progress).coerceAtLeast(if (rawVal != null) 14f else 0f)
            if (sweep > 1f) {
                val glowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    color = accent
                    strokeWidth = ringStroke * 1.55f
                    alpha = 140
                    maskFilter = base.getGlowFilter(ringStroke * 1.45f)
                }
                canvas.drawArc(ringRect, -90f, sweep, false, glowP)
                glowP.maskFilter = null
                glowP.strokeWidth = ringStroke
                glowP.alpha = 255
                canvas.drawArc(ringRect, -90f, sweep, false, glowP)
            }

            if (isBoost && ObdManager.peakBoost > 0.08) {
                drawArcPeakNotch(canvas, cx, cy, r, ringStroke, -90f, 360f, tankCap)
            }

            drawCenteredDialValue(canvas, cx, cy, diameter, slotId, rawVal, theme, fontScale, isPhone)
        }

        val bCount = bottomIds.size.coerceAtLeast(1)
        val segW = bottomRect.width() / bCount
        bottomIds.forEachIndexed { i, slotId ->
            val segLeft = bottomRect.left + i * segW
            val cx = segLeft + segW / 2f
            val maxW = segW * 0.88f
            val title = S.slotShortTitle(ctx, slotId)
            val rawVal = ObdManager.getValue(slotId)

            var lblSize = if (isPhone) {
                (bottomRect.height() * 0.22f * fontScale).coerceIn(13f, bottomRect.height() * 0.34f)
            } else {
                (bottomRect.height() * 0.25f).coerceIn(16f, 30f)
            }
            titlePaint.textSize = lblSize
            titlePaint.color = theme.sub
            titlePaint.textAlign = Paint.Align.CENTER
            val lw = titlePaint.measureText(title)
            if (lw > maxW && lw > 0f) {
                lblSize = max(lblSize * (maxW / lw), 12f)
                titlePaint.textSize = lblSize
            }
            canvas.drawText(title, cx, bottomRect.top + bottomRect.height() * 0.36f, titlePaint)

            val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
            var vSize = if (isPhone) {
                (bottomRect.height() * 0.42f * fontScale).coerceIn(20f, bottomRect.height() * 0.58f)
            } else {
                (bottomRect.height() * 0.48f).coerceIn(24f, 60f)
            }
            var uSize = vSize * 0.48f
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
            valPaint.textAlign = Paint.Align.LEFT
            unitPaint.textAlign = Paint.Align.LEFT
            val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
            if (tot > maxW && tot > 0f) {
                val sc = maxW / tot
                vSize = max(vSize * sc, 16f)
                uSize = max(uSize * sc, 11f)
                valPaint.textSize = vSize
                unitPaint.textSize = uSize
            }
            val finalGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val numW = valPaint.measureText(numStr)
            val startX = cx - (numW + finalGap + unitPaint.measureText(unitStr)) / 2f
            val valY = bottomRect.bottom - bottomRect.height() * 0.14f
            valPaint.color = sensorDigitColor(slotId, rawVal, theme)
            unitPaint.color = theme.sub
            canvas.drawText(numStr, startX, valY, valPaint)
            if (unitStr.isNotEmpty()) {
                canvas.drawText(unitStr, startX + numW + finalGap, valY, unitPaint)
            }
        }
    }

    fun drawCompact(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        style: DashStyle,
        isPhone: Boolean
    ) {
        when (style) {
            DashStyle.CONTRAST -> {
                drawContrastCompact(canvas, area, theme, isPhone)
                return
            }
            DashStyle.SPORT_DIALS -> {
                drawSportDialsCompact(canvas, area, theme, isPhone)
                return
            }
            DashStyle.PRO_BARS -> {
                drawProBarsCompact(canvas, area, theme, isPhone)
                return
            }
            DashStyle.MINIMAL -> {}
            else -> return
        }

        val pad = min(area.width(), area.height()) * 0.036f
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val headerH = if (isPhone) max(64f, area.height() * 0.074f) else max(40f, min(area.height() * 0.135f, 58f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.45f, area.right - pad, area.top + pad * 0.45f + headerH)

        val timeStr = base.currentTimeText()
        val w = WeatherManager.current
        val weatherStr = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}° ${S.weatherDesc(ctx, w.kind)}"
        } else {
            if (Prefs.isDemoMode(ctx)) "+1° ${S.weatherDesc(ctx, WeatherKind.CLOUDY)}" else ""
        }

        var ts = if (isPhone) {
            (hRect.height() * 0.48f * fontScale).coerceIn(18f, hRect.height() * 0.82f)
        } else {
            (hRect.height() * 0.56f).coerceIn(18f, 34f)
        }
        headerPaint.textSize = ts
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.LEFT
        if (weatherStr.isNotEmpty()) {
            val totalW = headerPaint.measureText(timeStr) + headerPaint.measureText(weatherStr) + ts * 1.9f
            val maxW = hRect.width() * 0.96f
            if (totalW > maxW && totalW > 0f) ts = max(ts * (maxW / totalW), 15f)
        }
        headerPaint.textSize = ts
        val cy = hRect.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
        canvas.drawText(timeStr, hRect.left, cy, headerPaint)

        if (weatherStr.isNotEmpty()) {
            headerPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(weatherStr, hRect.right, cy, headerPaint)
            val ww = headerPaint.measureText(weatherStr)
            val rIcon = ts * 0.38f
            base.drawWeatherIcon(canvas, hRect.right - ww - rIcon * 1.45f, hRect.centerY(), rIcon, w?.kind ?: WeatherKind.CLOUDY, theme.text)
        }

        val gridRect = RectF(area.left + pad, hRect.bottom + pad * 0.45f, area.right - pad, area.bottom - pad * 0.85f)
        val slotIds = Prefs.getCoolwalkSlotIds(ctx)
        val count = slotIds.size.coerceAtLeast(1)
        val cols = 2
        val rows = ceil(count.toDouble() / cols).toInt().coerceAtLeast(1)
        val gap = min(gridRect.width(), gridRect.height()) * (if (rows >= 4) 0.024f else 0.030f)
        val cellW = (gridRect.width() - gap * (cols - 1)) / cols
        val cellH = (gridRect.height() - gap * (rows - 1)) / rows
        val tankCap = Prefs.getTankCapacity(ctx)

        slotIds.forEachIndexed { i, slotId ->
            val r = i / cols
            val c = i % cols
            val card = RectF(
                gridRect.left + c * (cellW + gap),
                gridRect.top + r * (cellH + gap),
                gridRect.left + c * (cellW + gap) + cellW,
                gridRect.top + r * (cellH + gap) + cellH
            )
            val padX = cellW * 0.095f
            val padY = cellH * 0.125f
            val rawVal = ObdManager.getValue(slotId)
            val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
            val accent = sensorAccentColor(slotId, rawVal, theme)
            val st = SensorType.byId(slotId)
            val hasBoostPeak = (st == SensorType.BOOST && ObdManager.peakBoost > 0.08)

            val lineY = card.bottom - padY * 0.35f
            strokePaint.strokeWidth = max(2.5f, cellH * 0.016f)
            strokePaint.color = withAlpha(0xFFFFFFFF.toInt(), 28)
            canvas.drawLine(card.left + padX * 0.4f, lineY, card.right - padX * 0.4f, lineY, strokePaint)
            if (progress > 0.01f) {
                val lineW = (card.width() - padX * 0.8f) * progress
                strokePaint.color = accent
                canvas.drawLine(card.left + padX * 0.4f, lineY, card.left + padX * 0.4f + lineW, lineY, strokePaint)
            }

            val maxW = card.width() - padX * 2f
            val title = S.slotShortTitle(ctx, slotId)
            var lSize = if (isPhone) {
                (cellH * 0.135f * fontScale).coerceIn(13f, cellH * 0.27f)
            } else {
                (cellH * 0.22f).coerceIn(13f, 24f)
            }

            val peakStr = if (hasBoostPeak) {
                "${S.t(ctx, "Пик", "Peak")} ${String.format(Locale.US, "%+.2f", ObdManager.peakBoost)}"
            } else ""
            val rightReserve = if (hasBoostPeak) {
                unitPaint.textSize = lSize * 0.78f
                unitPaint.measureText(peakStr) + padX * 0.35f
            } else 0f

            val titleMaxW = (maxW - rightReserve).coerceAtLeast(maxW * 0.42f)
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.color = theme.sub
            titlePaint.textSize = lSize
            val lw = titlePaint.measureText(title)
            if (lw > titleMaxW && lw > 0f) {
                lSize = max(lSize * (titleMaxW / lw), 11f)
                titlePaint.textSize = lSize
            }
            val titleY = card.top + padY - titlePaint.ascent() * 0.85f
            canvas.drawText(title, card.left + padX, titleY, titlePaint)

            if (hasBoostPeak) {
                unitPaint.textAlign = Paint.Align.RIGHT
                unitPaint.textSize = lSize * 0.78f
                unitPaint.color = withAlpha(theme.sub, 140)
                canvas.drawText(peakStr, card.right - padX, titleY, unitPaint)
            }

            val bottomPad = padY * 1.35f
            drawLeftAlignedTileValue(
                canvas,
                RectF(card.left, card.top, card.right, card.bottom - (bottomPad - padY)),
                slotId, rawVal, theme, padX, padY, fontScale, isPhone,
                bigRatio = if (isPhone) 0.29f else 0.42f
            )
        }
    }

    private fun drawArcPeakNotch(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        arcStroke: Float,
        startAngle: Float,
        sweepTotal: Float,
        tankCap: Double
    ) {
        val peakProg = base.computeGaugeProgress(SensorType.BOOST.id, ObdManager.peakBoost, tankCap)
        val peakDeg = startAngle + sweepTotal * peakProg
        val rad = Math.toRadians(peakDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val inR = r - arcStroke * 1.2f
        val outR = r + arcStroke * 1.1f
        strokePaint.color = base.peakMarkerColor
        strokePaint.strokeWidth = max(2.4f, arcStroke * 0.40f)
        canvas.drawLine(cx + cosA * inR, cy + sinA * inR, cx + cosA * outR, cy + sinA * outR, strokePaint)
    }

    private fun drawCenteredDialValue(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diameter: Float,
        slotId: String,
        rawVal: Double?,
        theme: DashTheme,
        fontScale: Float,
        isPhone: Boolean
    ) {
        val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
        valPaint.textAlign = Paint.Align.CENTER
        valPaint.color = if (rawVal == null) theme.sub else theme.text
        var vSize = if (isPhone) {
            (diameter * 0.28f * fontScale).coerceIn(16f, diameter * 0.42f)
        } else {
            (diameter * 0.28f).coerceAtLeast(18f)
        }
        valPaint.textSize = vSize
        val maxW = diameter * 0.72f
        val nw = valPaint.measureText(numStr)
        if (nw > maxW && nw > 0f) {
            vSize = max(vSize * (maxW / nw), 14f)
            valPaint.textSize = vSize
        }
        val valY = cy + vSize * 0.14f
        canvas.drawText(numStr, cx, valY, valPaint)

        if (unitStr.isNotEmpty()) {
            val uSize = if (isPhone) {
                (diameter * 0.125f * fontScale).coerceIn(11f, diameter * 0.20f)
            } else {
                max(12f, diameter * 0.125f)
            }
            unitPaint.textAlign = Paint.Align.CENTER
            unitPaint.textSize = uSize
            unitPaint.color = theme.sub
            canvas.drawText(unitStr, cx, valY + uSize * 1.38f, unitPaint)
        }
    }

    private fun drawLeftAlignedTileValue(
        canvas: Canvas,
        card: RectF,
        slotId: String,
        rawVal: Double?,
        theme: DashTheme,
        padX: Float,
        padY: Float,
        fontScale: Float,
        isPhone: Boolean,
        bigRatio: Float
    ) {
        val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
        val maxW = card.width() - padX * 2f
        valPaint.textAlign = Paint.Align.LEFT
        unitPaint.textAlign = Paint.Align.LEFT
        valPaint.color = sensorDigitColor(slotId, rawVal, theme)
        unitPaint.color = theme.sub

        var vSize = if (isPhone) {
            (card.height() * bigRatio * fontScale).coerceIn(18f, card.height() * 0.50f)
        } else {
            (card.height() * (bigRatio + 0.06f)).coerceIn(18f, 56f)
        }
        var uSize = vSize * 0.48f
        valPaint.textSize = vSize
        unitPaint.textSize = uSize
        val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.13f
        val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
        if (tot > maxW && tot > 0f) {
            val sc = maxW / tot
            vSize = max(vSize * sc, 14f)
            uSize = max(uSize * sc, 10f)
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
        }
        val valY = card.bottom - padY
        canvas.drawText(numStr, card.left + padX, valY, valPaint)
        if (unitStr.isNotEmpty()) {
            canvas.drawText(unitStr, card.left + padX + valPaint.measureText(numStr) + vSize * 0.13f, valY, unitPaint)
        }
    }

    // === Стиль «Контрастный»: вдохновлён BMW F30 NBT Sport Displays, оптимизирован под H.264 4:2:0 ===
    // Чистый глубокий чёрный фон (без бандинга), ноль blur/glow, резкие 2px линии и ярко-белые цифры.

    private fun contrastDigitColor(slotId: String, rawVal: Double?): Int {
        if (rawVal == null) return 0xFF7B8798.toInt()
        val st = SensorType.byId(slotId)
        if (st == SensorType.BOOST && rawVal > ObdManager.boostAlertBar) return 0xFFFF3B30.toInt()
        return 0xFFFFFFFF.toInt()
    }

    private fun drawContrastFullscreen(
        canvas: Canvas,
        area: RectF,
        fullH: Float,
        theme: DashTheme,
        showPlayer: Boolean,
        isPhone: Boolean
    ) {
        canvas.drawColor(0xFF050608.toInt())

        val pad = min(area.width(), fullH) * 0.026f
        val bodyTop: Float
        val weatherRect: RectF
        if (area.top >= 46f) {
            weatherRect = RectF(area.left + pad, pad * 0.25f, area.right - pad, area.top)
            bodyTop = area.top + pad * 0.36f
        } else {
            val topBarH = max(44f, min(area.height() * 0.13f, 64f))
            weatherRect = RectF(area.left + pad, area.top + pad * 0.25f, area.right - pad, area.top + pad * 0.25f + topBarH)
            bodyTop = weatherRect.bottom + pad * 0.42f
        }

        base.drawWeatherHeader(canvas, weatherRect, theme, isPhone)

        // Тонкая металлическая полоса-разделитель с акцентом в духе OEM BMW iDrive 4
        val divY = (weatherRect.bottom + (bodyTop - weatherRect.bottom) * 0.42f).roundToInt().toFloat()
        val divLeft = (area.left + pad).roundToInt().toFloat()
        val divRight = (area.right - pad).roundToInt().toFloat()
        val divAccent = contrastAccentColor("", null, theme)
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = 2f
        strokePaint.color = 0x44CBD5E1.toInt()
        canvas.drawLine(divLeft, divY, divRight, divY, strokePaint)
        val accentLen = ((divRight - divLeft) * 0.22f).roundToInt().toFloat()
        strokePaint.color = divAccent
        strokePaint.strokeWidth = 3f
        canvas.drawLine(divLeft, divY, divLeft + accentLen, divY, strokePaint)

        val bodyRect = RectF(area.left + pad, bodyTop, area.right - pad, area.bottom - pad * 0.72f)
        val gap = min(bodyRect.width(), bodyRect.height()) * 0.024f
        val gridCount = Prefs.getGridCount(ctx)
        val telemetryRect: RectF

        if (showPlayer) {
            val maxPlayerFrac = if (gridCount == 4) 0.30f else 0.34f
            val targetSquare = bodyRect.height() * 0.71f
            val playerW = targetSquare.coerceIn(bodyRect.width() * 0.23f, bodyRect.width() * maxPlayerFrac)
            val playerRect = RectF(bodyRect.right - playerW, bodyRect.top, bodyRect.right, bodyRect.bottom)
            base.drawPlayerCard(canvas, playerRect, theme, isPhone)
            telemetryRect = RectF(bodyRect.left, bodyRect.top, playerRect.left - gap, bodyRect.bottom)
        } else {
            telemetryRect = bodyRect
        }

        val topIds = Prefs.getTopSlotIds(ctx).take(gridCount)
        val bottomIds = Prefs.getBottomSlotIds(ctx).take(gridCount)
        val bottomBarH = max(68f, telemetryRect.height() * 0.24f)
        val gaugesRect = RectF(telemetryRect.left, telemetryRect.top, telemetryRect.right, telemetryRect.bottom - bottomBarH - gap)
        val bottomRect = RectF(
            telemetryRect.left.roundToInt().toFloat(),
            (gaugesRect.bottom + gap).roundToInt().toFloat(),
            telemetryRect.right.roundToInt().toFloat(),
            telemetryRect.bottom.roundToInt().toFloat()
        )

        val count = topIds.size.coerceAtLeast(1)
        val cellW = (gaugesRect.width() - gap * (count - 1)) / count
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

        topIds.forEachIndexed { idx, slotId ->
            val left = gaugesRect.left + idx * (cellW + gap)
            val cell = RectF(left, gaugesRect.top, left + cellW, gaugesRect.bottom)
            drawContrastDial(canvas, cell, slotId, theme, tankCap, fontScale, isPhone)
        }

        drawContrastBottomBar(canvas, bottomRect, bottomIds, theme, tankCap, fontScale, isPhone)
    }

    private fun drawContrastDial(
        canvas: Canvas,
        cell: RectF,
        slotId: String,
        theme: DashTheme,
        tankCap: Double,
        fontScale: Float,
        isPhone: Boolean
    ) {
        val rawVal = ObdManager.getValue(slotId)
        val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
        val accent = contrastAccentColor(slotId, rawVal, theme)
        val isBoost = SensorType.byId(slotId) == SensorType.BOOST
        val isOverboost = isBoost && (rawVal ?: 0.0) > ObdManager.boostAlertBar

        val diameter = min(cell.width() * 0.90f, cell.height() * 0.88f).coerceAtLeast(56f)
        val r = diameter / 2f
        val cx = cell.centerX().roundToInt().toFloat()
        val cy = (cell.top + cell.height() * 0.50f).roundToInt().toFloat()

        // Тёмный антрацитовый циферблат без размытия и градиентов
        fillPaint.color = 0xFF0C0F14.toInt()
        canvas.drawCircle(cx, cy, r, fillPaint)

        val startAngle = 150f
        val sweepTotal = 240f
        val arcStroke = max(7f, diameter * 0.062f)
        val trackR = r - arcStroke * 0.55f
        val trackRect = RectF(cx - trackR, cy - trackR, cx + trackR, cy + trackR)

        // Внешний серебристый металлический ободок (2px, чёткая кромка)
        val rimRect = RectF(cx - r, cy - r, cx + r, cy + r)
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = 2f
        strokePaint.color = 0x88CBD5E1.toInt()
        canvas.drawArc(rimRect, 146f, 248f, false, strokePaint)

        // Подложка рабочей дуги
        strokePaint.strokeWidth = arcStroke
        strokePaint.color = 0x26FFFFFF.toInt()
        canvas.drawArc(trackRect, startAngle, sweepTotal, false, strokePaint)

        // Риски шкалы (0..24: каждые 6 — крупные белые, последние 2 — красная зона)
        val totalTicks = 24
        val outerTickR = r * 0.96f
        for (i in 0..totalTicks) {
            val isMajor = (i % 6 == 0)
            val isRedZone = (i >= totalTicks - 2)
            val deg = startAngle + sweepTotal * (i.toFloat() / totalTicks)
            val rad = Math.toRadians(deg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            val tickLen = if (isMajor) r * 0.13f else r * 0.075f
            val innerTickR = outerTickR - tickLen
            strokePaint.strokeWidth = if (isMajor) max(2.4f, diameter * 0.015f) else max(1.5f, diameter * 0.0085f)
            strokePaint.color = when {
                isRedZone -> 0xCCE2231A.toInt()
                isMajor -> 0xFFE8EEF5.toInt()
                else -> 0x6694A3B8.toInt()
            }
            canvas.drawLine(
                cx + cosA * innerTickR, cy + sinA * innerTickR,
                cx + cosA * outerTickR, cy + sinA * outerTickR,
                strokePaint
            )
        }

        // Толстая контрастная дуга прогресса (без blur)
        val sweep = (sweepTotal * progress).coerceAtLeast(if (rawVal != null) 4f else 0f)
        if (sweep > 0.5f) {
            strokePaint.strokeCap = Paint.Cap.BUTT
            strokePaint.strokeWidth = arcStroke
            strokePaint.color = accent
            canvas.drawArc(trackRect, startAngle, sweep, false, strokePaint)
        }

        // Засечка пикового наддува
        if (isBoost && ObdManager.peakBoost > 0.08) {
            drawArcPeakNotch(canvas, cx, cy, trackR, arcStroke, startAngle, sweepTotal, tankCap)
        }

        // Острая стрелка-клин по ободу в духе BMW Sport Displays
        if (rawVal != null) {
            val pointerDeg = startAngle + sweepTotal * progress
            val rad = Math.toRadians(pointerDeg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            val perpX = -sinA
            val perpY = cosA
            val outerR = r * 0.97f
            val tipR = r * 0.66f
            val halfBase = max(4.5f, diameter * 0.032f)

            val tipX = cx + cosA * tipR
            val tipY = cy + sinA * tipR
            val baseCx = cx + cosA * outerR
            val baseCy = cy + sinA * outerR

            needlePath.reset()
            needlePath.moveTo(tipX, tipY)
            needlePath.lineTo(baseCx + perpX * halfBase, baseCy + perpY * halfBase)
            needlePath.lineTo(baseCx - perpX * halfBase, baseCy - perpY * halfBase)
            needlePath.close()

            fillPaint.color = if (isOverboost || accent != theme.accent) accent else 0xFFFF3B1F.toInt()
            canvas.drawPath(needlePath, fillPaint)

            strokePaint.strokeCap = Paint.Cap.BUTT
            strokePaint.strokeWidth = 1.5f
            strokePaint.color = 0xFFFFFFFF.toInt()
            canvas.drawLine(tipX, tipY, baseCx, baseCy, strokePaint)
        }

        // Центральное значение (чистый белый канал яркости Y — не мылится в H.264 4:2:0)
        val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
        valPaint.textAlign = Paint.Align.CENTER
        valPaint.color = contrastDigitColor(slotId, rawVal)
        var vSize = if (isPhone) {
            (diameter * 0.27f * fontScale).coerceIn(16f, diameter * 0.40f)
        } else {
            (diameter * 0.27f).coerceAtLeast(18f)
        }
        valPaint.textSize = vSize
        val maxValW = diameter * 0.68f
        val nw = valPaint.measureText(numStr)
        if (nw > maxValW && nw > 0f) {
            vSize = max(vSize * (maxValW / nw), 14f)
            valPaint.textSize = vSize
        }
        val valY = cy + vSize * 0.14f
        canvas.drawText(numStr, cx, valY, valPaint)

        if (unitStr.isNotEmpty()) {
            val uSize = if (isPhone) {
                (diameter * 0.115f * fontScale).coerceIn(11f, diameter * 0.18f)
            } else {
                max(12f, diameter * 0.115f)
            }
            unitPaint.textAlign = Paint.Align.CENTER
            unitPaint.textSize = uSize
            unitPaint.color = 0xFFB8C4D4.toInt()
            canvas.drawText(unitStr, cx, valY + uSize * 1.38f, unitPaint)
        }

        // Название датчика в открытом нижнем проёме шкалы
        val title = S.slotShortTitle(ctx, slotId)
        var lblSize = if (isPhone) {
            (cell.height() * 0.088f * fontScale).coerceIn(12f, cell.height() * 0.16f)
        } else {
            (cell.height() * 0.095f).coerceIn(14f, 24f)
        }
        titlePaint.textAlign = Paint.Align.CENTER
        titlePaint.color = 0xFFD8E2EE.toInt()
        titlePaint.textSize = lblSize
        val lw = titlePaint.measureText(title)
        if (lw > cell.width() * 0.92f && lw > 0f) {
            lblSize = max(lblSize * (cell.width() * 0.92f / lw), 11f)
            titlePaint.textSize = lblSize
        }
        val lblY = min(cy + r * 0.72f, cell.bottom - 4f)
        canvas.drawText(title, cx, lblY, titlePaint)
    }

    private fun drawContrastBottomBar(
        canvas: Canvas,
        bottomRect: RectF,
        bottomIds: List<String>,
        theme: DashTheme,
        tankCap: Double,
        fontScale: Float,
        isPhone: Boolean
    ) {
        val radius = 14f
        cardPaint.color = 0xFF0C0F14.toInt()
        canvas.drawRoundRect(bottomRect, radius, radius, cardPaint)
        borderPaint.color = 0x44CBD5E1.toInt()
        borderPaint.strokeWidth = 2f
        canvas.drawRoundRect(bottomRect, radius, radius, borderPaint)

        val bCount = bottomIds.size.coerceAtLeast(1)
        val segW = bottomRect.width() / bCount
        bottomIds.forEachIndexed { i, slotId ->
            val segLeft = bottomRect.left + i * segW
            val segRight = segLeft + segW
            val cx = (segLeft + segRight) / 2f
            val maxW = segW * 0.86f
            val rawVal = ObdManager.getValue(slotId)
            val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
            val accent = contrastAccentColor(slotId, rawVal, theme)

            if (i > 0) {
                val lx = segLeft.roundToInt().toFloat()
                strokePaint.strokeCap = Paint.Cap.BUTT
                strokePaint.strokeWidth = 2f
                strokePaint.color = 0x33CBD5E1.toInt()
                canvas.drawLine(lx, bottomRect.top + 10f, lx, bottomRect.bottom - 10f, strokePaint)
            }

            val title = S.slotShortTitle(ctx, slotId)
            var lblSize = if (isPhone) {
                (bottomRect.height() * 0.21f * fontScale).coerceIn(12f, bottomRect.height() * 0.32f)
            } else {
                (bottomRect.height() * 0.23f).coerceIn(15f, 26f)
            }
            titlePaint.textAlign = Paint.Align.CENTER
            titlePaint.color = 0xFFA8B6C8.toInt()
            titlePaint.textSize = lblSize
            val lw = titlePaint.measureText(title)
            if (lw > maxW && lw > 0f) {
                lblSize = max(lblSize * (maxW / lw), 11f)
                titlePaint.textSize = lblSize
            }
            canvas.drawText(title, cx, bottomRect.top + bottomRect.height() * 0.32f, titlePaint)

            val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
            var vSize = if (isPhone) {
                (bottomRect.height() * 0.40f * fontScale).coerceIn(19f, bottomRect.height() * 0.56f)
            } else {
                (bottomRect.height() * 0.45f).coerceIn(22f, 56f)
            }
            var uSize = vSize * 0.46f
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
            valPaint.textAlign = Paint.Align.LEFT
            unitPaint.textAlign = Paint.Align.LEFT
            val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
            if (tot > maxW && tot > 0f) {
                val sc = maxW / tot
                vSize = max(vSize * sc, 15f)
                uSize = max(uSize * sc, 11f)
                valPaint.textSize = vSize
                unitPaint.textSize = uSize
            }
            val finalGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val numW = valPaint.measureText(numStr)
            val startX = cx - (numW + finalGap + unitPaint.measureText(unitStr)) / 2f
            val valY = bottomRect.bottom - bottomRect.height() * 0.21f
            valPaint.color = contrastDigitColor(slotId, rawVal)
            unitPaint.color = 0xFFB8C4D4.toInt()
            canvas.drawText(numStr, startX, valY, valPaint)
            if (unitStr.isNotEmpty()) {
                canvas.drawText(unitStr, startX + numW + finalGap, valY, unitPaint)
            }

            // Нижняя индикаторная полоса прогресса (чёткая 4px линия)
            val barPad = max(12f, segW * 0.10f)
            val barL = (segLeft + barPad).roundToInt().toFloat()
            val barR = (segRight - barPad).roundToInt().toFloat()
            val barY = (bottomRect.bottom - max(8f, bottomRect.height() * 0.085f)).roundToInt().toFloat()
            strokePaint.strokeCap = Paint.Cap.BUTT
            strokePaint.strokeWidth = 4f
            strokePaint.color = 0x22FFFFFF.toInt()
            canvas.drawLine(barL, barY, barR, barY, strokePaint)
            if (progress > 0.01f) {
                strokePaint.color = accent
                canvas.drawLine(barL, barY, barL + (barR - barL) * progress, barY, strokePaint)
            }
        }
    }

    private fun drawContrastCompact(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        isPhone: Boolean
    ) {
        canvas.drawColor(0xFF050608.toInt())

        val pad = min(area.width(), area.height()) * 0.036f
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val headerH = if (isPhone) max(64f, area.height() * 0.074f) else max(40f, min(area.height() * 0.135f, 58f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.45f, area.right - pad, area.top + pad * 0.45f + headerH)

        val timeStr = base.currentTimeText()
        val w = WeatherManager.current
        val weatherStr = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}° ${S.weatherDesc(ctx, w.kind)}"
        } else {
            if (Prefs.isDemoMode(ctx)) "+1° ${S.weatherDesc(ctx, WeatherKind.CLOUDY)}" else ""
        }

        var ts = if (isPhone) {
            (hRect.height() * 0.48f * fontScale).coerceIn(18f, hRect.height() * 0.82f)
        } else {
            (hRect.height() * 0.56f).coerceIn(18f, 34f)
        }
        headerPaint.textSize = ts
        headerPaint.color = 0xFFFFFFFF.toInt()
        headerPaint.textAlign = Paint.Align.LEFT
        if (weatherStr.isNotEmpty()) {
            val totalW = headerPaint.measureText(timeStr) + headerPaint.measureText(weatherStr) + ts * 1.9f
            val maxW = hRect.width() * 0.96f
            if (totalW > maxW && totalW > 0f) ts = max(ts * (maxW / totalW), 15f)
        }
        headerPaint.textSize = ts
        val cy = hRect.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
        canvas.drawText(timeStr, hRect.left, cy, headerPaint)

        if (weatherStr.isNotEmpty()) {
            headerPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(weatherStr, hRect.right, cy, headerPaint)
            val ww = headerPaint.measureText(weatherStr)
            val rIcon = ts * 0.38f
            base.drawWeatherIcon(canvas, hRect.right - ww - rIcon * 1.45f, hRect.centerY(), rIcon, w?.kind ?: WeatherKind.CLOUDY, 0xFFFFFFFF.toInt())
        }

        val sepY = (hRect.bottom + pad * 0.25f).roundToInt().toFloat()
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = 2f
        strokePaint.color = 0x44CBD5E1.toInt()
        canvas.drawLine(hRect.left.roundToInt().toFloat(), sepY, hRect.right.roundToInt().toFloat(), sepY, strokePaint)

        val gridRect = RectF(area.left + pad, sepY + pad * 0.45f, area.right - pad, area.bottom - pad * 0.85f)
        val slotIds = Prefs.getCoolwalkSlotIds(ctx)
        val count = slotIds.size.coerceAtLeast(1)
        val cols = 2
        val rows = ceil(count.toDouble() / cols).toInt().coerceAtLeast(1)
        val gap = min(gridRect.width(), gridRect.height()) * (if (rows >= 4) 0.024f else 0.030f)
        val cellW = (gridRect.width() - gap * (cols - 1)) / cols
        val cellH = (gridRect.height() - gap * (rows - 1)) / rows
        val tankCap = Prefs.getTankCapacity(ctx)

        slotIds.forEachIndexed { i, slotId ->
            val r = i / cols
            val c = i % cols
            val card = RectF(
                (gridRect.left + c * (cellW + gap)).roundToInt().toFloat(),
                (gridRect.top + r * (cellH + gap)).roundToInt().toFloat(),
                (gridRect.left + c * (cellW + gap) + cellW).roundToInt().toFloat(),
                (gridRect.top + r * (cellH + gap) + cellH).roundToInt().toFloat()
            )
            cardPaint.color = 0xFF0D1016.toInt()
            canvas.drawRoundRect(card, 12f, 12f, cardPaint)
            borderPaint.color = 0x48CBD5E1.toInt()
            borderPaint.strokeWidth = 2f
            canvas.drawRoundRect(card, 12f, 12f, borderPaint)

            val padX = cellW * 0.095f
            val padY = cellH * 0.125f
            val rawVal = ObdManager.getValue(slotId)
            val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
            val accent = contrastAccentColor(slotId, rawVal, theme)
            val st = SensorType.byId(slotId)
            val hasBoostPeak = (st == SensorType.BOOST && ObdManager.peakBoost > 0.08)

            val maxW = card.width() - padX * 2f
            val title = S.slotShortTitle(ctx, slotId)
            var lSize = if (isPhone) {
                (cellH * 0.135f * fontScale).coerceIn(13f, cellH * 0.27f)
            } else {
                (cellH * 0.22f).coerceIn(13f, 24f)
            }

            val peakStr = if (hasBoostPeak) {
                "${S.t(ctx, "Пик", "Peak")} ${String.format(Locale.US, "%+.2f", ObdManager.peakBoost)}"
            } else ""
            val rightReserve = if (hasBoostPeak) {
                unitPaint.textSize = lSize * 0.78f
                unitPaint.measureText(peakStr) + padX * 0.35f
            } else 0f

            val titleMaxW = (maxW - rightReserve).coerceAtLeast(maxW * 0.42f)
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.color = 0xFFB0BDD0.toInt()
            titlePaint.textSize = lSize
            val lw = titlePaint.measureText(title)
            if (lw > titleMaxW && lw > 0f) {
                lSize = max(lSize * (titleMaxW / lw), 11f)
                titlePaint.textSize = lSize
            }
            val titleY = card.top + padY - titlePaint.ascent() * 0.85f
            canvas.drawText(title, card.left + padX, titleY, titlePaint)

            if (hasBoostPeak) {
                unitPaint.textAlign = Paint.Align.RIGHT
                unitPaint.textSize = lSize * 0.78f
                unitPaint.color = 0xCC94A3B8.toInt()
                canvas.drawText(peakStr, card.right - padX, titleY, unitPaint)
            }

            // Крупное чисто-белое значение + серебристые единицы
            val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)
            val bigRatio = if (isPhone) 0.29f else 0.42f
            val valAreaH = card.height() - padY * 0.65f
            var vSize = if (isPhone) {
                (valAreaH * bigRatio * fontScale).coerceIn(18f, valAreaH * 0.50f)
            } else {
                (valAreaH * (bigRatio + 0.06f)).coerceIn(18f, 56f)
            }
            var uSize = vSize * 0.46f
            valPaint.textAlign = Paint.Align.LEFT
            unitPaint.textAlign = Paint.Align.LEFT
            valPaint.color = contrastDigitColor(slotId, rawVal)
            unitPaint.color = 0xFFB8C4D4.toInt()
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
            val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.13f
            val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
            if (tot > maxW && tot > 0f) {
                val sc = maxW / tot
                vSize = max(vSize * sc, 14f)
                uSize = max(uSize * sc, 10f)
                valPaint.textSize = vSize
                unitPaint.textSize = uSize
            }
            val valY = card.bottom - padY * 1.25f
            canvas.drawText(numStr, card.left + padX, valY, valPaint)
            if (unitStr.isNotEmpty()) {
                canvas.drawText(unitStr, card.left + padX + valPaint.measureText(numStr) + vSize * 0.13f, valY, unitPaint)
            }

            // Чёткая 5px плоская полоса прогресса внизу карточки (без blur)
            val barL = (card.left + padX * 0.45f).roundToInt().toFloat()
            val barR = (card.right - padX * 0.45f).roundToInt().toFloat()
            val barY = (card.bottom - max(6f, cellH * 0.045f)).roundToInt().toFloat()
            strokePaint.strokeCap = Paint.Cap.BUTT
            strokePaint.strokeWidth = 5f
            strokePaint.color = 0x24FFFFFF.toInt()
            canvas.drawLine(barL, barY, barR, barY, strokePaint)
            if (progress > 0.01f) {
                strokePaint.color = accent
                canvas.drawLine(barL, barY, barL + (barR - barL) * progress, barY, strokePaint)
            }
        }
    }

    // === SPORT_DIALS: BMW Sport Displays / Porsche GT3 analog-digital circular dials ===
    private fun drawSportDialsFullscreen(
        canvas: Canvas,
        area: RectF,
        fullH: Float,
        theme: DashTheme,
        showPlayer: Boolean,
        isPhone: Boolean
    ) {
        val pad = min(area.width(), fullH) * 0.024f
        val weatherRect: RectF
        val bodyTop: Float
        if (area.top >= 46f) {
            weatherRect = RectF(area.left + pad, pad * 0.25f, area.right - pad, area.top)
            bodyTop = area.top + pad * 0.30f
        } else {
            val topBarH = max(44f, min(area.height() * 0.13f, 64f))
            weatherRect = RectF(area.left + pad, area.top + pad * 0.3f, area.right - pad, area.top + topBarH)
            bodyTop = weatherRect.bottom + pad * 0.4f
        }
        base.drawWeatherHeader(canvas, weatherRect, theme, isPhone)

        val gridCount = Prefs.getGridCount(ctx)
        val topIds = Prefs.getTopSlotIds(ctx).take(gridCount)
        val bottomIds = Prefs.getBottomSlotIds(ctx).take(gridCount)
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val bodyBot = area.bottom - pad * 0.7f
        val bodyH = (bodyBot - bodyTop).coerceAtLeast(100f)

        val playerH = if (showPlayer) max(64f, min(bodyH * 0.22f, 92f)) else 0f
        val botBarH = max(56f, min(bodyH * 0.23f, 92f))
        val dialsBot = bodyBot - playerH - botBarH - pad * (if (showPlayer) 1.0f else 0.55f)
        val dialsH = (dialsBot - bodyTop).coerceAtLeast(80f)

        val gap = pad * 0.65f
        val cellW = (area.width() - pad * 2f - gap * (gridCount - 1)) / gridCount
        for (i in 0 until gridCount) {
            val l = area.left + pad + i * (cellW + gap)
            val rect = RectF(l, bodyTop, l + cellW, bodyTop + dialsH)
            drawSportDial(canvas, rect, topIds[i], theme, tankCap, fontScale, isPhone, compact = false)
        }

        val barTop = dialsBot + pad * 0.55f
        val barRect = RectF(area.left + pad, barTop, area.right - pad, barTop + botBarH)
        base.drawBottomSensorBar(canvas, barRect, bottomIds, theme, isPhone)

        if (showPlayer) {
            val pRect = RectF(area.left + pad, barRect.bottom + pad * 0.45f, area.right - pad, bodyBot)
            base.drawPlayerCard(canvas, pRect, theme, isPhone)
        }
    }

    private fun drawSportDialsCompact(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        isPhone: Boolean
    ) {
        val pad = min(area.width(), area.height()) * 0.032f
        val headerH = if (isPhone) max(60f, area.height() * 0.072f) else max(40f, min(area.height() * 0.13f, 56f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.4f, area.right - pad, area.top + pad * 0.4f + headerH)
        base.drawWeatherHeader(canvas, hRect, theme, isPhone)

        val slotIds = Prefs.getCoolwalkSlotIds(ctx)
        val count = slotIds.size
        val cols = 2
        val rows = (count + 1) / 2
        val gridTop = hRect.bottom + pad * 0.5f
        val gridBot = area.bottom - pad * 0.6f
        val gap = pad * 0.55f
        val cellW = (area.width() - pad * 2f - gap) / cols
        val cellH = ((gridBot - gridTop) - gap * (rows - 1)) / rows
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

        for (i in 0 until count) {
            val r = i / cols
            val c = i % cols
            val l = area.left + pad + c * (cellW + gap)
            val t = gridTop + r * (cellH + gap)
            drawSportDial(canvas, RectF(l, t, l + cellW, t + cellH), slotIds[i], theme, tankCap, fontScale, isPhone, compact = true)
        }
    }

    private fun drawSportDial(
        canvas: Canvas,
        cell: RectF,
        slotId: String,
        theme: DashTheme,
        tankCap: Double,
        fontScale: Float,
        isPhone: Boolean,
        compact: Boolean
    ) {
        val rawVal = ObdManager.getValue(slotId)
        val (_, maxV) = trackMinMax(slotId, rawVal)
        val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
        val peakProgress = base.computeGaugeProgress(slotId, maxV, tankCap)
        val accent = sensorAccentColor(slotId, rawVal, theme)
        val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)

        val r = min(cell.width() * 0.45f, cell.height() * 0.46f).coerceAtLeast(28f)
        val cx = cell.centerX()
        val cy = cell.centerY() + r * 0.04f

        // Crisp dark dial backing
        cardPaint.color = withAlpha(theme.cardGlass, 225)
        canvas.drawCircle(cx, cy, r, cardPaint)
        borderPaint.color = withAlpha(theme.border, 160)
        borderPaint.strokeWidth = 2f
        canvas.drawCircle(cx, cy, r, borderPaint)

        // 270° swept track (135° to 405°)
        val startDeg = 135f
        val sweepMax = 270f
        val arcR = r * 0.84f
        val arcRect = RectF(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        val arcW = max(5f, r * 0.09f)
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = arcW
        strokePaint.color = 0x26FFFFFF.toInt()
        canvas.drawArc(arcRect, startDeg, sweepMax, false, strokePaint)

        // Active colored arc
        if (progress > 0.01f) {
            strokePaint.color = accent
            canvas.drawArc(arcRect, startDeg, sweepMax * progress, false, strokePaint)
        }

        // 18 radial tick marks
        val tickOuter = r * 0.92f
        val tickInner = r * 0.77f
        val ticks = 18
        for (i in 0..ticks) {
            val frac = i.toFloat() / ticks
            val ang = Math.toRadians((startDeg + sweepMax * frac).toDouble())
            val cosA = cos(ang).toFloat()
            val sinA = sin(ang).toFloat()
            val isMajor = i % 3 == 0
            strokePaint.strokeWidth = if (isMajor) 2.5f else 1.2f
            strokePaint.color = when {
                frac > 0.83f -> base.mRed
                isMajor -> withAlpha(theme.text, 195)
                else -> withAlpha(theme.sub, 120)
            }
            val inR = if (isMajor) tickInner * 0.94f else tickInner
            canvas.drawLine(cx + cosA * inR, cy + sinA * inR, cx + cosA * tickOuter, cy + sinA * tickOuter, strokePaint)
        }

        // Peak notch tick (white)
        if (peakProgress > 0.02f) {
            val pAng = Math.toRadians((startDeg + sweepMax * peakProgress).toDouble())
            strokePaint.strokeWidth = 3f
            strokePaint.color = 0xFFFFFFFF.toInt()
            canvas.drawLine(
                cx + cos(pAng).toFloat() * (arcR - arcW * 0.8f),
                cy + sin(pAng).toFloat() * (arcR - arcW * 0.8f),
                cx + cos(pAng).toFloat() * (arcR + arcW * 0.8f),
                cy + sin(pAng).toFloat() * (arcR + arcW * 0.8f),
                strokePaint
            )
        }

        // Crisp pointer needle
        val nAng = Math.toRadians((startDeg + sweepMax * progress).toDouble())
        val tipR = arcR * 0.90f
        val backR = r * 0.14f
        val perpA = nAng + Math.PI / 2.0
        val baseHalf = max(2.2f, r * 0.042f)
        needlePath.reset()
        needlePath.moveTo(cx + cos(nAng).toFloat() * tipR, cy + sin(nAng).toFloat() * tipR)
        needlePath.lineTo(
            cx - cos(nAng).toFloat() * backR + cos(perpA).toFloat() * baseHalf,
            cy - sin(nAng).toFloat() * backR + sin(perpA).toFloat() * baseHalf
        )
        needlePath.lineTo(
            cx - cos(nAng).toFloat() * backR - cos(perpA).toFloat() * baseHalf,
            cy - sin(nAng).toFloat() * backR - sin(perpA).toFloat() * baseHalf
        )
        needlePath.close()
        fillPaint.color = withAlpha(theme.text, 235)
        canvas.drawPath(needlePath, fillPaint)

        // Center hub
        fillPaint.color = accent
        canvas.drawCircle(cx, cy, max(4f, r * 0.075f), fillPaint)
        fillPaint.color = 0xFF0A0D12.toInt()
        canvas.drawCircle(cx, cy, max(2f, r * 0.036f), fillPaint)

        // Digital value + unit below center
        val vSize = max(14f, r * (if (compact) 0.36f else 0.34f) * (if (isPhone) fontScale.coerceAtMost(1.25f) else 1f))
        valPaint.textAlign = Paint.Align.CENTER
        valPaint.textSize = vSize
        valPaint.color = sensorDigitColor(slotId, rawVal, theme)
        val valY = cy + r * 0.44f
        canvas.drawText(numStr, cx, valY, valPaint)

        if (unitStr.isNotEmpty()) {
            unitPaint.textAlign = Paint.Align.CENTER
            unitPaint.textSize = max(9f, vSize * 0.44f)
            unitPaint.color = theme.sub
            canvas.drawText(unitStr, cx, valY + unitPaint.textSize * 1.08f, unitPaint)
        }

        // Sensor label at bottom arc opening
        titlePaint.textAlign = Paint.Align.CENTER
        titlePaint.textSize = max(10f, r * (if (compact) 0.17f else 0.155f))
        titlePaint.color = withAlpha(theme.text, 215)
        canvas.drawText(S.slotShortTitle(ctx, slotId).uppercase(), cx, cy - r * 0.32f, titlePaint)
    }

    // === PRO_BARS: Audi Virtual Cockpit / Car Scanner Pro horizontal bar cards with MIN/MAX ===
    private fun drawProBarsFullscreen(
        canvas: Canvas,
        area: RectF,
        fullH: Float,
        theme: DashTheme,
        showPlayer: Boolean,
        isPhone: Boolean
    ) {
        val pad = min(area.width(), fullH) * 0.024f
        val weatherRect: RectF
        val bodyTop: Float
        if (area.top >= 46f) {
            weatherRect = RectF(area.left + pad, pad * 0.25f, area.right - pad, area.top)
            bodyTop = area.top + pad * 0.30f
        } else {
            val topBarH = max(44f, min(area.height() * 0.13f, 64f))
            weatherRect = RectF(area.left + pad, area.top + pad * 0.3f, area.right - pad, area.top + topBarH)
            bodyTop = weatherRect.bottom + pad * 0.4f
        }
        base.drawWeatherHeader(canvas, weatherRect, theme, isPhone)

        val gridCount = Prefs.getGridCount(ctx)
        val slotIds = (Prefs.getTopSlotIds(ctx).take(gridCount) + Prefs.getBottomSlotIds(ctx).take(gridCount))
        val cols = 2
        val rows = (slotIds.size + 1) / 2
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val bodyBot = area.bottom - pad * 0.7f
        val playerH = if (showPlayer) max(64f, min((bodyBot - bodyTop) * 0.20f, 88f)) else 0f
        val gridBot = bodyBot - playerH - (if (showPlayer) pad * 0.5f else 0f)
        val gap = pad * 0.55f
        val cellW = (area.width() - pad * 2f - gap) / cols
        val cellH = ((gridBot - bodyTop) - gap * (rows - 1)) / rows

        for (i in slotIds.indices) {
            val r = i / cols
            val c = i % cols
            val l = area.left + pad + c * (cellW + gap)
            val t = bodyTop + r * (cellH + gap)
            drawProBarCard(canvas, RectF(l, t, l + cellW, t + cellH), slotIds[i], theme, tankCap, fontScale, isPhone)
        }

        if (showPlayer) {
            base.drawPlayerCard(canvas, RectF(area.left + pad, gridBot + pad * 0.5f, area.right - pad, bodyBot), theme, isPhone)
        }
    }

    private fun drawProBarsCompact(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        isPhone: Boolean
    ) {
        val pad = min(area.width(), area.height()) * 0.032f
        val headerH = if (isPhone) max(60f, area.height() * 0.072f) else max(40f, min(area.height() * 0.13f, 56f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.4f, area.right - pad, area.top + pad * 0.4f + headerH)
        base.drawWeatherHeader(canvas, hRect, theme, isPhone)

        val slotIds = Prefs.getCoolwalkSlotIds(ctx)
        val cols = 2
        val rows = (slotIds.size + 1) / 2
        val gridTop = hRect.bottom + pad * 0.5f
        val gridBot = area.bottom - pad * 0.6f
        val gap = pad * 0.5f
        val cellW = (area.width() - pad * 2f - gap) / cols
        val cellH = ((gridBot - gridTop) - gap * (rows - 1)) / rows
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

        for (i in slotIds.indices) {
            val r = i / cols
            val c = i % cols
            val l = area.left + pad + c * (cellW + gap)
            val t = gridTop + r * (cellH + gap)
            drawProBarCard(canvas, RectF(l, t, l + cellW, t + cellH), slotIds[i], theme, tankCap, fontScale, isPhone)
        }
    }

    private fun drawProBarCard(
        canvas: Canvas,
        card: RectF,
        slotId: String,
        theme: DashTheme,
        tankCap: Double,
        fontScale: Float,
        isPhone: Boolean
    ) {
        val rawVal = ObdManager.getValue(slotId)
        val (minV, maxV) = trackMinMax(slotId, rawVal)
        val progress = base.computeGaugeProgress(slotId, rawVal, tankCap)
        val accent = sensorAccentColor(slotId, rawVal, theme)
        val (numStr, unitStr) = base.formatValueParts(slotId, rawVal)

        cardPaint.color = withAlpha(0xFF0D1118.toInt(), 215)
        canvas.drawRoundRect(card, 14f, 14f, cardPaint)
        borderPaint.color = withAlpha(accent, 90)
        borderPaint.strokeWidth = 2f
        canvas.drawRoundRect(card, 14f, 14f, borderPaint)

        val padX = max(10f, card.width() * 0.055f)
        val padY = max(8f, card.height() * 0.11f)

        // Top row: Title left, MIN/MAX right
        val tSize = max(10f, min(card.height() * 0.18f, 16f))
        titlePaint.textAlign = Paint.Align.LEFT
        titlePaint.textSize = tSize
        titlePaint.color = theme.sub
        canvas.drawText(S.slotShortTitle(ctx, slotId).uppercase(), card.left + padX, card.top + padY + tSize * 0.78f, titlePaint)

        if (minV != null && maxV != null && card.width() >= 180f) {
            val (minS, _) = base.formatValueParts(slotId, minV)
            val (maxS, _) = base.formatValueParts(slotId, maxV)
            unitPaint.textAlign = Paint.Align.RIGHT
            unitPaint.textSize = max(9f, tSize * 0.85f)
            unitPaint.color = withAlpha(theme.sub, 190)
            canvas.drawText("$minS / $maxS", card.right - padX, card.top + padY + tSize * 0.78f, unitPaint)
        }

        // Giant value + unit
        var vSize = max(18f, min(card.height() * 0.44f, card.width() * 0.22f) * (if (isPhone) fontScale.coerceAtMost(1.2f) else 1f))
        var uSize = max(11f, vSize * 0.40f)
        valPaint.textAlign = Paint.Align.LEFT
        unitPaint.textAlign = Paint.Align.LEFT
        valPaint.color = sensorDigitColor(slotId, rawVal, theme)
        unitPaint.color = theme.sub
        valPaint.textSize = vSize
        unitPaint.textSize = uSize
        val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.12f
        val maxW = card.width() - padX * 2f
        val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
        if (tot > maxW && tot > 0f) {
            val sc = maxW / tot
            vSize = max(vSize * sc, 14f)
            uSize = max(uSize * sc, 9f)
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
        }
        val barH = max(8f, card.height() * 0.13f)
        val barTop = card.bottom - padY - barH
        val valY = barTop - max(6f, card.height() * 0.08f)
        canvas.drawText(numStr, card.left + padX, valY, valPaint)
        if (unitStr.isNotEmpty()) {
            canvas.drawText(unitStr, card.left + padX + valPaint.measureText(numStr) + vSize * 0.12f, valY, unitPaint)
        }

        // Crisp 16-segment horizontal bar
        val segs = 16
        val segGap = 3.5f
        val barL = card.left + padX
        val barW = card.right - padX - barL
        val segW = (barW - segGap * (segs - 1)) / segs
        val filled = (progress * segs).roundToInt()
        for (i in 0 until segs) {
            val l = barL + i * (segW + segGap)
            fillPaint.color = if (i < filled) accent else 0x22FFFFFF.toInt()
            canvas.drawRoundRect(RectF(l, barTop, l + segW, barTop + barH), 3f, 3f, fillPaint)
        }
    }
}