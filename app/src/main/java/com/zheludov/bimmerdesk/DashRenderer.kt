// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class DashRenderer(private val ctx: Context) {

    private val mLightBlue = 0xFF00A8E8.toInt()
    private val mDarkBlue = 0xFF16409E.toInt()
    private val mRed = 0xFFE2231A.toInt()
    private val warmAmber = 0xFFFF9500.toInt()
    private val warmGoldMid = 0xFFFFC857.toInt()
    private val peakMarkerColor = 0xFFFFDC85.toInt()

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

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
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    // Кэш фона с микро-дизерингом (пересчитывается 1 раз при смене темы/размера)
    private var bgCache: Bitmap? = null
    private var bgCacheW = 0
    private var bgCacheH = 0
    private var bgCacheTheme: DashTheme? = null

    // Кэш гауссова свечения
    private var cachedGlowFilter: BlurMaskFilter? = null
    private var cachedGlowRadius = -1f

    private fun getGlowFilter(radius: Float): BlurMaskFilter {
        val r = radius.coerceIn(2f, 48f)
        if (cachedGlowFilter == null || abs(cachedGlowRadius - r) > 0.5f) {
            cachedGlowFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL)
            cachedGlowRadius = r
        }
        return cachedGlowFilter!!
    }

    fun draw(canvas: Canvas, width: Int, height: Int, visibleArea: Rect) {
        val theme = Prefs.getTheme(ctx)
        drawCachedBackdrop(canvas, width, height, theme)

        val hasVis = visibleArea.width() > 40 && visibleArea.height() > 40
        val area = if (hasVis) RectF(visibleArea) else RectF(0f, 0f, width.toFloat(), height.toFloat())

        val fullAspect = area.width() / height.toFloat().coerceAtLeast(1f)
        val hasRightCoolwalkCard = hasVis && (width - visibleArea.right) > width * 0.12f
        val isShiftedRightTile = hasVis && visibleArea.left > width * 0.30f

        val isSmallTile = fullAspect < 1.08f || area.width() < 520f || isShiftedRightTile
        val isSplitCoolwalk = !isSmallTile && (hasRightCoolwalkCard || fullAspect < 1.62f)

        ObdManager.compactScreenActive = isSmallTile

        if (!ObdManager.isActiveOrDemo(ctx)) {
            drawClockOnly(canvas, area, theme, isSmallTile)
            return
        }

        if (isSmallTile) {
            drawCompactCoolwalk(canvas, area, theme)
            return
        }

        val showPlayer = Prefs.isShowPlayer(ctx) && !isSplitCoolwalk
        drawFullscreenCockpit(canvas, area, height.toFloat(), theme, showPlayer)
    }

    private fun drawCachedBackdrop(canvas: Canvas, w: Int, h: Int, theme: DashTheme) {
        if (w <= 0 || h <= 0) return
        if (theme.backdrop == BackdropStyle.NONE) {
            canvas.drawColor(theme.bg)
            return
        }
        if (bgCache == null || bgCacheW != w || bgCacheH != h || bgCacheTheme != theme) {
            bgCache?.recycle()
            val scale = if (w > 1280) 1280f / w else 1f
            val cw = (w * scale).roundToInt().coerceAtLeast(64)
            val ch = (h * scale).roundToInt().coerceAtLeast(64)

            val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(theme.bg)

            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            when (theme.backdrop) {
                BackdropStyle.TRICOLOR -> {
                    val x0 = cw * 0.14f
                    val y0 = ch * 0.08f
                    val x1 = cw * 0.90f
                    val y1 = ch * 0.90f
                    p.shader = LinearGradient(
                        x0, y0, x1, y1,
                        intArrayOf(
                            0x00000000,
                            0x3800A8E8,
                            0x4800A8E8,
                            0x5216409E,
                            0x4C16409E,
                            0x4CE2231A,
                            0x30E2231A,
                            0x00000000
                        ),
                        floatArrayOf(0.0f, 0.18f, 0.30f, 0.45f, 0.56f, 0.72f, 0.85f, 1.0f),
                        Shader.TileMode.CLAMP
                    )
                    c.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), p)

                    p.shader = LinearGradient(
                        0f, 0f, cw * 0.24f, 0f,
                        intArrayOf(0xFF000000.toInt(), 0x00000000),
                        null, Shader.TileMode.CLAMP
                    )
                    c.drawRect(0f, 0f, cw * 0.24f, ch.toFloat(), p)

                    p.shader = LinearGradient(
                        cw * 0.82f, 0f, cw.toFloat(), 0f,
                        intArrayOf(0x00000000, 0xE6000000.toInt()),
                        null, Shader.TileMode.CLAMP
                    )
                    c.drawRect(cw * 0.82f, 0f, cw.toFloat(), ch.toFloat(), p)
                }
                BackdropStyle.AMBER_GLOW -> {
                    p.shader = LinearGradient(
                        cw * 0.2f, 0f, cw * 0.85f, ch.toFloat(),
                        intArrayOf(0x00000000, 0x2EFF7A14, 0x22FF5500, 0x00000000),
                        floatArrayOf(0f, 0.38f, 0.65f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    c.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), p)
                }
                BackdropStyle.BLUE_GLOW -> {
                    p.shader = LinearGradient(
                        cw * 0.2f, 0f, cw * 0.85f, ch.toFloat(),
                        intArrayOf(0x00000000, 0x3600A8FF, 0x3816409E, 0x00000000),
                        floatArrayOf(0f, 0.35f, 0.65f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    c.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), p)
                }
                BackdropStyle.NONE -> {}
            }

            applyMicroDither(bmp)

            bgCache = bmp
            bgCacheW = w
            bgCacheH = h
            bgCacheTheme = theme
        }
        bgCache?.let {
            canvas.drawBitmap(it, null, Rect(0, 0, w, h), bitmapPaint)
        }
    }

    private fun applyMicroDither(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var seed = 0x13579BDF
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r + g + b <= 4) continue
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val n = ((seed and 3) - ((seed ushr 2) and 3))
            val nr = (r + n).coerceIn(0, 255)
            val ng = (g + n).coerceIn(0, 255)
            val nb = (b + n).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun drawFullscreenCockpit(
        canvas: Canvas,
        area: RectF,
        fullH: Float,
        theme: DashTheme,
        showPlayer: Boolean
    ) {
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

        drawWeatherHeader(canvas, weatherRect, theme)

        val bodyRect = RectF(area.left + pad, bodyTop, area.right - pad, area.bottom - pad * 0.70f)
        val gap = min(bodyRect.width(), bodyRect.height()) * 0.024f

        val gridCount = Prefs.getGridCount(ctx)
        val telemetryRect: RectF

        // Телеметрия слева (ближе к водителю), плеер справа (под кнопками управления)
        if (showPlayer) {
            val maxPlayerFrac = if (gridCount == 4) 0.30f else 0.34f
            val targetSquare = bodyRect.height() * 0.71f
            val playerW = targetSquare.coerceIn(bodyRect.width() * 0.23f, bodyRect.width() * maxPlayerFrac)
            val playerRect = RectF(bodyRect.right - playerW, bodyRect.top, bodyRect.right, bodyRect.bottom)
            drawPlayerCard(canvas, playerRect, theme)
            telemetryRect = RectF(bodyRect.left, bodyRect.top, playerRect.left - gap, bodyRect.bottom)
        } else {
            telemetryRect = bodyRect
        }

        val bottomBarH = max(76f, telemetryRect.height() * 0.285f)
        val gaugesRect = RectF(telemetryRect.left, telemetryRect.top, telemetryRect.right, telemetryRect.bottom - bottomBarH - gap)
        val bottomRect = RectF(telemetryRect.left, gaugesRect.bottom + gap, telemetryRect.right, telemetryRect.bottom)

        val topIds = Prefs.getTopSlotIds(ctx).take(gridCount)
        val bottomIds = Prefs.getBottomSlotIds(ctx).take(gridCount)

        drawArcGaugesRow(canvas, gaugesRect, topIds, theme, gap)
        drawBottomSensorBar(canvas, bottomRect, bottomIds, theme)
    }

    private fun drawWeatherHeader(canvas: Canvas, rect: RectF, theme: DashTheme) {
        val w = WeatherManager.current
        val text = if (w != null) {
            val sign = if (w.tempC > 0) "+" else ""
            "$sign${w.tempC}° ${S.weatherDesc(ctx, w.kind)}"
        } else {
            if (Prefs.isDemoMode(ctx)) "+1° ${S.weatherDesc(ctx, WeatherKind.CLOUDY)}" else Prefs.getCity(ctx)
        }
        val kind = w?.kind ?: WeatherKind.CLOUDY

        val iconR = min(rect.height() * 0.28f, 22f).coerceAtLeast(12f)
        val iconCx = rect.left + iconR * 1.15f
        val iconCy = rect.centerY()
        drawWeatherIcon(canvas, iconCx, iconCy, iconR, kind, theme.text)

        val textLeft = iconCx + iconR * 1.55f
        var ts = min(rect.height() * 0.46f, 40f).coerceAtLeast(22f)
        headerPaint.textSize = ts
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.LEFT

        val maxW = (rect.right - textLeft) * 0.45f
        val tw = headerPaint.measureText(text)
        if (tw > maxW && tw > 0f) {
            ts = max(ts * (maxW / tw), 17f)
            headerPaint.textSize = ts
        }
        val cy = rect.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
        canvas.drawText(text, textLeft, cy, headerPaint)
    }

    private fun drawWeatherIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, kind: WeatherKind, color: Int) {
        strokePaint.color = color
        strokePaint.strokeWidth = max(2.0f, r * 0.16f)
        when (kind) {
            WeatherKind.CLEAR -> {
                canvas.drawCircle(cx, cy, r * 0.46f, strokePaint)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    canvas.drawLine(
                        cx + (cos(a) * r * 0.68f).toFloat(), cy + (sin(a) * r * 0.68f).toFloat(),
                        cx + (cos(a) * r * 0.95f).toFloat(), cy + (sin(a) * r * 0.95f).toFloat(),
                        strokePaint
                    )
                }
            }
            else -> {
                val path = Path().apply {
                    val baseY = cy + r * 0.35f
                    moveTo(cx - r * 0.55f, baseY)
                    lineTo(cx + r * 0.62f, baseY)
                    cubicTo(cx + r * 0.98f, baseY, cx + r * 0.98f, cy - r * 0.18f, cx + r * 0.52f, cy - r * 0.18f)
                    cubicTo(cx + r * 0.42f, cy - r * 0.72f, cx - r * 0.25f, cy - r * 0.72f, cx - r * 0.36f, cy - r * 0.18f)
                    cubicTo(cx - r * 0.92f, cy - r * 0.18f, cx - r * 0.95f, baseY, cx - r * 0.55f, baseY)
                    close()
                }
                canvas.drawPath(path, strokePaint)
                if (kind == WeatherKind.RAIN || kind == WeatherKind.THUNDER) {
                    canvas.drawLine(cx - r * 0.28f, cy + r * 0.55f, cx - r * 0.40f, cy + r * 0.85f, strokePaint)
                    canvas.drawLine(cx + r * 0.18f, cy + r * 0.55f, cx + r * 0.06f, cy + r * 0.85f, strokePaint)
                } else if (kind == WeatherKind.SNOW) {
                    fillPaint.color = color
                    canvas.drawCircle(cx - r * 0.25f, cy + r * 0.68f, r * 0.10f, fillPaint)
                    canvas.drawCircle(cx + r * 0.22f, cy + r * 0.68f, r * 0.10f, fillPaint)
                }
            }
        }
    }

    private fun drawPlayerCard(canvas: Canvas, rect: RectF, theme: DashTheme) {
        val radius = min(rect.width(), rect.height()) * 0.065f
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

        cardPaint.color = theme.cardGlass
        canvas.drawRoundRect(rect, radius, radius, cardPaint)

        val ms = MediaManager.getState(ctx)

        canvas.save()
        canvas.clipPath(clipPath)

        val artSize = min(rect.width(), rect.height() * 0.72f)
        val artBottom = rect.top + artSize
        val artRect = RectF(rect.left, rect.top, rect.right, artBottom)

        if (ms.art != null) {
            drawBitmapCenterCrop(canvas, ms.art, artRect)
        } else {
            val phPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            phPaint.shader = LinearGradient(
                artRect.left, artRect.top, artRect.right, artRect.bottom,
                intArrayOf(
                    if (theme.backdrop == BackdropStyle.AMBER_GLOW) 0xFF2B1306.toInt() else 0xFF0E1D33.toInt(),
                    0xFF1A1025.toInt(),
                    if (theme.backdrop == BackdropStyle.TRICOLOR) 0xFF2D0D14.toInt() else 0xFF0B0E14.toInt()
                ),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(artRect, phPaint)

            val ncx = artRect.centerX()
            val ncy = artRect.centerY()
            val nr = min(artRect.width(), artRect.height()) * 0.22f
            strokePaint.color = 0x35FFFFFF
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(ncx, ncy, nr, strokePaint)
            canvas.drawCircle(ncx, ncy, nr * 0.52f, strokePaint)
            fillPaint.color = theme.accent
            canvas.drawCircle(ncx, ncy, nr * 0.14f, fillPaint)
        }

        val solidDark = (theme.cardGlass and 0x00FFFFFF) or 0xF0000000.toInt()
        val midDark = (theme.cardGlass and 0x00FFFFFF) or 0x99000000.toInt()
        val fadeTop = rect.top + artSize * 0.74f
        val fadeBot = artBottom + 2f
        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        fadePaint.shader = LinearGradient(
            0f, fadeTop, 0f, fadeBot,
            intArrayOf(0x00000000, midDark, solidDark),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect.left, fadeTop, rect.right, fadeBot, fadePaint)
        fillPaint.color = solidDark
        canvas.drawRect(rect.left, artBottom, rect.right, rect.bottom, fillPaint)

        val padX = rect.width() * 0.075f
        val padB = rect.height() * 0.042f
        val maxTextW = rect.width() - padX * 2f

        val posMs = MediaManager.getCurrentPositionMs(ms)
        val durMs = ms.durationMs
        val timeText = if (durMs > 0L) "${formatMs(posMs)} / ${formatMs(durMs)}" else {
            if (ms.hasActiveSession) S.t(ctx, "Прямой эфир", "Live Stream") else ""
        }

        val timeSize = (rect.height() * 0.040f).coerceIn(13f, 22f)
        unitPaint.textSize = timeSize
        unitPaint.color = theme.sub
        unitPaint.textAlign = Paint.Align.LEFT
        val timeY = rect.bottom - padB
        if (timeText.isNotEmpty()) {
            canvas.drawText(timeText, rect.left + padX, timeY, unitPaint)
        }

        val barH = max(3.5f, rect.height() * 0.011f)
        val barBottom = timeY - (if (timeText.isNotEmpty()) timeSize * 1.28f else 0f)
        val barTop = barBottom - barH
        val barRect = RectF(rect.left + padX, barTop, rect.right - padX, barBottom)
        fillPaint.color = 0x38FFFFFF
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, fillPaint)

        val progress = if (durMs > 0L) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else {
            if (ms.isPlaying) 1f else 0f
        }
        if (progress > 0f) {
            fillPaint.color = theme.accent
            val fillRect = RectF(barRect.left, barRect.top, barRect.left + barRect.width() * progress, barRect.bottom)
            canvas.drawRoundRect(fillRect, barH / 2f, barH / 2f, fillPaint)
        }

        val artistLine = listOf(ms.artist, ms.sourceName).filter { it.isNotBlank() }.joinToString(" • ")
        val artistSize = (rect.height() * 0.046f).coerceIn(14f, 24f)
        titlePaint.textSize = artistSize
        titlePaint.color = theme.sub
        titlePaint.textAlign = Paint.Align.LEFT
        val artistY = barTop - rect.height() * 0.032f
        val ellipsizedArtist = TextUtils.ellipsize(artistLine, TextPaint(titlePaint), maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedArtist, rect.left + padX, artistY, titlePaint)

        val titleSize = (rect.height() * 0.060f).coerceIn(17f, 30f)
        headerPaint.textSize = titleSize
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.LEFT
        val titleY = artistY - artistSize * 1.32f
        val ellipsizedTitle = TextUtils.ellipsize(ms.title, TextPaint(headerPaint), maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedTitle, rect.left + padX, titleY, headerPaint)

        canvas.restore()

        borderPaint.color = theme.border
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
    }

    private fun drawBitmapCenterCrop(canvas: Canvas, bmp: Bitmap, dst: RectF) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        if (bw <= 0f || bh <= 0f) return
        val scale = max(dst.width() / bw, dst.height() / bh)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val sx = (bw - sw) / 2f
        val sy = (bh - sh) / 2f
        val src = Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt())
        canvas.drawBitmap(bmp, src, dst, bitmapPaint)
    }

    private fun drawArcGaugesRow(
        canvas: Canvas,
        rect: RectF,
        slotIds: List<String>,
        theme: DashTheme,
        gap: Float
    ) {
        val count = slotIds.size.coerceAtLeast(1)
        val cellW = (rect.width() - gap * (count - 1)) / count
        val radius = min(cellW, rect.height()) * 0.092f
        val tempColoring = Prefs.isTempColoring(ctx)
        val tankCap = Prefs.getTankCapacity(ctx)

        slotIds.forEachIndexed { idx, slotId ->
            val left = rect.left + idx * (cellW + gap)
            val card = RectF(left, rect.top, left + cellW, rect.bottom)

            cardPaint.color = theme.cardGlass
            borderPaint.color = theme.border
            canvas.drawRoundRect(card, radius, radius, cardPaint)
            canvas.drawRoundRect(card, radius, radius, borderPaint)

            val sensorType = SensorType.byId(slotId)
            val title = S.slotShortTitle(ctx, slotId)
            val rawVal = ObdManager.getValue(slotId)
            val isBoost = (sensorType == SensorType.BOOST)
            val isBoostAlert = (isBoost && (rawVal ?: 0.0) > ObdManager.boostAlertBar)
            val thermalColor = if (sensorType != null && sensorType.isEngineThermal && rawVal != null && tempColoring && !theme.strictDigits) {
                computeSmoothThermalColor(rawVal)
            } else null

            // Крупный заголовок
            var lblSize = (card.height() * 0.115f).coerceIn(18f, 36f)
            titlePaint.textSize = lblSize
            titlePaint.color = theme.sub
            titlePaint.textAlign = Paint.Align.CENTER
            val maxLblW = card.width() * 0.88f
            val lw = titlePaint.measureText(title)
            if (lw > maxLblW && lw > 0f) {
                lblSize = max(lblSize * (maxLblW / lw), 14f)
                titlePaint.textSize = lblSize
            }
            val lblY = card.top + card.height() * 0.075f - titlePaint.ascent() * 0.72f
            canvas.drawText(title, card.centerX(), lblY, titlePaint)

            // Нижний запас теперь одинаковый у всех (надписи "пик" внизу больше нет)
            val bottomReserve = card.height() * 0.065f
            val topStart = lblY + card.height() * 0.04f
            val availH = (card.bottom - bottomReserve) - topStart
            val availW = card.width() * 0.84f

            // Строго круг 1:1
            val diameter = min(availW, availH).coerceAtLeast(40f)
            val r = diameter / 2f
            val cx = card.centerX()
            val cy = topStart + availH / 2f + r * 0.04f
            val arcRect = RectF(cx - r, cy - r, cx + r, cy + r)

            val arcStroke = max(4.5f, diameter * 0.056f)
            val startAngle = 140f
            val sweepTotal = 260f

            // Мелкие радиальные риски
            val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            val tickCount = 24
            val outerTickR = r - arcStroke * 0.95f
            for (t in 0..tickCount) {
                val frac = t.toFloat() / tickCount
                val deg = startAngle + frac * sweepTotal
                val rad = Math.toRadians(deg.toDouble())
                val isMajor = (t % 4 == 0)
                val innerTickR = outerTickR - (if (isMajor) diameter * 0.068f else diameter * 0.042f)
                tickPaint.strokeWidth = if (isMajor) max(1.6f, diameter * 0.012f) else max(1f, diameter * 0.008f)
                tickPaint.color = if (isMajor) 0x88FFFFFF.toInt() else 0x3DFFFFFF
                canvas.drawLine(
                    cx + (cos(rad) * innerTickR).toFloat(), cy + (sin(rad) * innerTickR).toFloat(),
                    cx + (cos(rad) * outerTickR).toFloat(), cy + (sin(rad) * outerTickR).toFloat(),
                    tickPaint
                )
            }

            // Фоновая дуга
            val bgArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = arcStroke
                strokeCap = Paint.Cap.ROUND
                color = 0x2EFFFFFF
            }
            canvas.drawArc(arcRect, startAngle, sweepTotal, false, bgArcPaint)

            // Активная дуга с плавным гауссовым glow
            val progress = computeGaugeProgress(slotId, rawVal, tankCap)
            val activeSweep = sweepTotal * progress

            if (activeSweep > 1f) {
                val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                }

                if (isBoostAlert) {
                    val pulse = 0.55 + 0.45 * sin(System.currentTimeMillis() / 110.0)
                    val glowAlpha = (115 + 100 * pulse).roundToInt().coerceIn(90, 225)
                    val coreAlpha = (165 + 90 * pulse).roundToInt().coerceIn(135, 255)

                    arcPaint.color = mRed
                    arcPaint.maskFilter = getGlowFilter(arcStroke * 1.45f)
                    arcPaint.strokeWidth = arcStroke * 1.75f
                    arcPaint.alpha = glowAlpha
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)

                    arcPaint.maskFilter = null
                    arcPaint.strokeWidth = arcStroke
                    arcPaint.alpha = coreAlpha
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)
                } else if (thermalColor != null) {
                    // Плавный термо-цвет (<60 синий -> 60..110 амбер -> >110 красный)
                    arcPaint.color = thermalColor
                    arcPaint.maskFilter = getGlowFilter(arcStroke * 1.30f)
                    arcPaint.strokeWidth = arcStroke * 1.52f
                    arcPaint.alpha = 160
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)

                    arcPaint.maskFilter = null
                    arcPaint.strokeWidth = arcStroke
                    arcPaint.alpha = 255
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)
                } else {
                    if (theme.backdrop == BackdropStyle.TRICOLOR) {
                        val sg = SweepGradient(
                            cx, cy,
                            intArrayOf(mLightBlue, 0xFF6CD4FF.toInt(), 0xFFFFFFFF.toInt(), mLightBlue),
                            floatArrayOf(0.0f, 0.42f, 0.72f, 1.0f)
                        )
                        val m = Matrix()
                        m.setRotate(startAngle - 4f, cx, cy)
                        sg.setLocalMatrix(m)
                        arcPaint.shader = sg
                    } else {
                        arcPaint.color = theme.accent
                    }

                    arcPaint.maskFilter = getGlowFilter(arcStroke * 1.25f)
                    arcPaint.strokeWidth = arcStroke * 1.48f
                    arcPaint.alpha = 150
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)

                    arcPaint.maskFilter = null
                    arcPaint.strokeWidth = arcStroke
                    arcPaint.alpha = 255
                    canvas.drawArc(arcRect, startAngle, activeSweep, false, arcPaint)
                }
            }

            // Засечка пика наддува на шкале + маленькое число рядом (вместо текста внизу)
            if (isBoost && ObdManager.peakBoost > 0.08) {
                val peakProg = computeGaugeProgress(SensorType.BOOST.id, ObdManager.peakBoost, tankCap)
                val peakDeg = startAngle + sweepTotal * peakProg
                val peakRad = Math.toRadians(peakDeg.toDouble())
                val cosA = cos(peakRad).toFloat()
                val sinA = sin(peakRad).toFloat()

                val innerR = r - arcStroke * 1.35f
                val outerR = r + arcStroke * 1.25f
                val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                }
                // Лёгкий ореол риски
                notchPaint.color = peakMarkerColor
                notchPaint.strokeWidth = max(4.2f, arcStroke * 0.72f)
                notchPaint.alpha = 100
                canvas.drawLine(cx + cosA * innerR, cy + sinA * innerR, cx + cosA * outerR, cy + sinA * outerR, notchPaint)

                // Чёткая яркая риска-ограничитель
                notchPaint.color = peakMarkerColor
                notchPaint.strokeWidth = max(2.4f, arcStroke * 0.38f)
                notchPaint.alpha = 255
                canvas.drawLine(cx + cosA * innerR, cy + sinA * innerR, cx + cosA * outerR, cy + sinA * outerR, notchPaint)

                // Маленькая подпись значения пика рядом с засечкой
                val pkText = String.format(Locale.US, "%.2f", ObdManager.peakBoost)
                val pkSize = (diameter * 0.105f).coerceIn(11f, 18f)
                unitPaint.textSize = pkSize
                unitPaint.textAlign = Paint.Align.CENTER
                unitPaint.color = 0xFFE2E8F0.toInt()

                val pkW = unitPaint.measureText(pkText)
                val labelDist = outerR + pkSize * 0.92f
                val rawTx = cx + cosA * labelDist
                val rawTy = cy + sinA * labelDist + pkSize * 0.34f
                val tx = rawTx.coerceIn(card.left + pkW / 2f + 6f, card.right - pkW / 2f - 6f)
                val ty = rawTy.coerceIn(lblY + pkSize + 4f, card.bottom - 6f)
                canvas.drawText(pkText, tx, ty, unitPaint)
            }

            // Значение в центре шкалы (всегда чистое и читаемое)
            val (numStr, unitStr) = formatValueParts(slotId, rawVal)
            valPaint.textAlign = Paint.Align.CENTER
            valPaint.color = if (rawVal == null) theme.sub else theme.text
            var vSize = (diameter * 0.29f).coerceAtLeast(18f)
            valPaint.textSize = vSize
            val maxInnerW = diameter * 0.68f
            val nw = valPaint.measureText(numStr)
            if (nw > maxInnerW && nw > 0f) {
                vSize = max(vSize * (maxInnerW / nw), 14f)
                valPaint.textSize = vSize
            }
            val valY = cy + vSize * 0.14f
            canvas.drawText(numStr, cx, valY, valPaint)

            if (unitStr.isNotEmpty()) {
                val uSize = max(13f, diameter * 0.13f)
                unitPaint.textAlign = Paint.Align.CENTER
                unitPaint.textSize = uSize
                unitPaint.color = theme.sub
                canvas.drawText(unitStr, cx, valY + uSize * 1.38f, unitPaint)
            }
        }
    }

    private fun drawBottomSensorBar(
        canvas: Canvas,
        rect: RectF,
        slotIds: List<String>,
        theme: DashTheme
    ) {
        val radius = min(rect.width(), rect.height()) * 0.19f
        cardPaint.color = theme.cardGlass
        borderPaint.color = theme.border
        canvas.drawRoundRect(rect, radius, radius, cardPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val count = slotIds.size.coerceAtLeast(1)
        val segW = rect.width() / count
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.border
            strokeWidth = 1.4f
        }
        val tempColoring = Prefs.isTempColoring(ctx)

        slotIds.forEachIndexed { i, slotId ->
            val segLeft = rect.left + i * segW
            val cx = segLeft + segW / 2f

            if (i > 0) {
                canvas.drawLine(segLeft, rect.top + rect.height() * 0.20f, segLeft, rect.bottom - rect.height() * 0.20f, divPaint)
            }

            val sensorType = SensorType.byId(slotId)
            val title = S.slotShortTitle(ctx, slotId)
            val rawVal = ObdManager.getValue(slotId)

            val maxW = segW * 0.88f
            var lblSize = (rect.height() * 0.255f).coerceIn(17f, 32f)
            titlePaint.textSize = lblSize
            titlePaint.color = theme.sub
            titlePaint.textAlign = Paint.Align.CENTER
            val lw = titlePaint.measureText(title)
            if (lw > maxW && lw > 0f) {
                lblSize = max(lblSize * (maxW / lw), 13f)
                titlePaint.textSize = lblSize
            }
            val lblY = rect.top + rect.height() * 0.35f
            canvas.drawText(title, cx, lblY, titlePaint)

            val (numStr, unitStr) = formatValueParts(slotId, rawVal)
            var vSize = (rect.height() * 0.49f).coerceIn(24f, 62f)
            var uSize = vSize * 0.48f
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
            valPaint.textAlign = Paint.Align.LEFT
            unitPaint.textAlign = Paint.Align.LEFT

            val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val totalW = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
            if (totalW > maxW && totalW > 0f) {
                val sc = maxW / totalW
                vSize = max(vSize * sc, 17f)
                uSize = max(uSize * sc, 11f)
                valPaint.textSize = vSize
                unitPaint.textSize = uSize
            }
            val finalGap = if (unitStr.isEmpty()) 0f else vSize * 0.14f
            val numW = valPaint.measureText(numStr)
            val finalW = numW + finalGap + unitPaint.measureText(unitStr)
            val startX = cx - finalW / 2f
            val valY = rect.bottom - rect.height() * 0.15f

            valPaint.color = when {
                rawVal == null -> theme.sub
                sensorType != null && sensorType.isEngineThermal && tempColoring && !theme.strictDigits ->
                    computeSmoothThermalColor(rawVal)
                else -> theme.text
            }
            unitPaint.color = theme.sub

            canvas.drawText(numStr, startX, valY, valPaint)
            if (unitStr.isNotEmpty()) {
                canvas.drawText(unitStr, startX + numW + finalGap, valY, unitPaint)
            }
        }
    }

    // Компактная плитка Coolwalk (справа): 4, 6 или 8 карточек с нормальным масштабированием
    private fun drawCompactCoolwalk(canvas: Canvas, area: RectF, theme: DashTheme) {
        val pad = min(area.width(), area.height()) * 0.036f
        val headerH = max(40f, min(area.height() * 0.135f, 58f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.45f, area.right - pad, area.top + pad * 0.45f + headerH)

        val timeStr = timeFmt.format(Date())
        val w = WeatherManager.current
        val weatherStr = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}° ${S.weatherDesc(ctx, w.kind)}"
        } else {
            if (Prefs.isDemoMode(ctx)) "+1° ${S.weatherDesc(ctx, WeatherKind.CLOUDY)}" else ""
        }

        var ts = (hRect.height() * 0.56f).coerceIn(18f, 34f)
        headerPaint.textSize = ts
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.LEFT
        val iconR = ts * 0.42f
        if (weatherStr.isNotEmpty()) {
            val ww = headerPaint.measureText(weatherStr) + iconR * 2.5f
            val maxW = hRect.width() * 0.62f
            if (ww > maxW && ww > 0f) ts = max(ts * (maxW / ww), 15f)
        }
        headerPaint.textSize = ts
        val cy = hRect.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
        canvas.drawText(timeStr, hRect.left, cy, headerPaint)

        if (weatherStr.isNotEmpty()) {
            headerPaint.color = theme.text
            headerPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(weatherStr, hRect.right, cy, headerPaint)
            val ww = headerPaint.measureText(weatherStr)
            val rIcon = ts * 0.38f
            drawWeatherIcon(canvas, hRect.right - ww - rIcon * 1.45f, hRect.centerY(), rIcon, w?.kind ?: WeatherKind.CLOUDY, theme.text)
        }

        val gridRect = RectF(area.left + pad, hRect.bottom + pad * 0.45f, area.right - pad, area.bottom - pad * 0.85f)
        val slotIds = Prefs.getCoolwalkSlotIds(ctx)
        val count = slotIds.size.coerceAtLeast(1)
        val cols = 2
        val rows = ceil(count.toDouble() / cols).toInt().coerceAtLeast(1)
        val gap = min(gridRect.width(), gridRect.height()) * (if (rows >= 4) 0.024f else 0.030f)
        val cellW = (gridRect.width() - gap * (cols - 1)) / cols
        val cellH = (gridRect.height() - gap * (rows - 1)) / rows
        val tempColoring = Prefs.isTempColoring(ctx)

        cardPaint.color = theme.cardGlass
        borderPaint.color = theme.border

        slotIds.forEachIndexed { i, slotId ->
            val r = i / cols
            val c = i % cols
            val card = RectF(
                gridRect.left + c * (cellW + gap),
                gridRect.top + r * (cellH + gap),
                gridRect.left + c * (cellW + gap) + cellW,
                gridRect.top + r * (cellH + gap) + cellH
            )
            val rad = min(cellW, cellH) * 0.14f
            canvas.drawRoundRect(card, rad, rad, cardPaint)
            canvas.drawRoundRect(card, rad, rad, borderPaint)

            val padX = cellW * 0.095f
            val padY = cellH * 0.13f
            val maxW = cellW - padX * 2f

            val sensorType = SensorType.byId(slotId)
            val title = S.slotShortTitle(ctx, slotId)

            var lSize = (cellH * 0.23f).coerceIn(13f, 24f)
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.color = theme.sub
            titlePaint.textSize = lSize
            val lw = titlePaint.measureText(title)
            if (lw > maxW && lw > 0f) {
                lSize = max(lSize * (maxW / lw), 11f)
                titlePaint.textSize = lSize
            }
            canvas.drawText(title, card.left + padX, card.top + padY - titlePaint.ascent() * 0.85f, titlePaint)

            val rawVal = ObdManager.getValue(slotId)
            val (numStr, unitStr) = formatValueParts(slotId, rawVal)
            valPaint.textAlign = Paint.Align.LEFT
            unitPaint.textAlign = Paint.Align.LEFT

            valPaint.color = when {
                rawVal == null -> theme.sub
                sensorType == SensorType.BOOST && rawVal > ObdManager.boostAlertBar -> mRed
                sensorType != null && sensorType.isEngineThermal && tempColoring && !theme.strictDigits ->
                    computeSmoothThermalColor(rawVal)
                else -> theme.text
            }
            unitPaint.color = theme.sub

            var vSize = (cellH * 0.44f).coerceIn(19f, 52f)
            var uSize = vSize * 0.50f
            valPaint.textSize = vSize
            unitPaint.textSize = uSize
            val uGap = if (unitStr.isEmpty()) 0f else vSize * 0.13f
            val tot = valPaint.measureText(numStr) + uGap + unitPaint.measureText(unitStr)
            if (tot > maxW && tot > 0f) {
                val sc = maxW / tot
                vSize = max(vSize * sc, 15f)
                uSize = max(uSize * sc, 10f)
                valPaint.textSize = vSize
                unitPaint.textSize = uSize
            }
            val valY = card.bottom - padY * 1.15f
            canvas.drawText(numStr, card.left + padX, valY, valPaint)
            if (unitStr.isNotEmpty()) {
                val fGap = vSize * 0.13f
                canvas.drawText(unitStr, card.left + padX + valPaint.measureText(numStr) + fGap, valY, unitPaint)
            }
        }
    }

    private fun drawClockOnly(canvas: Canvas, area: RectF, theme: DashTheme, isCompact: Boolean) {
        val locale = if (Prefs.getLang(ctx) == AppLang.EN) Locale.US else Locale("ru")
        val dayFmt = SimpleDateFormat("EEEE", locale)
        val dateFmt = SimpleDateFormat("d MMMM", locale)
        val now = Date()
        val timeStr = timeFmt.format(now)
        val dayStr = dayFmt.format(now).uppercase(locale)
        val dateStr = dateFmt.format(now)

        val cx = area.centerX()
        val cy = area.centerY()

        var clockSize = min(area.height() * 0.34f, area.width() * 0.28f)
        clockPaint.textSize = clockSize
        val cw = clockPaint.measureText(timeStr)
        if (cw > area.width() * 0.86f) {
            clockSize *= (area.width() * 0.86f / cw)
            clockPaint.textSize = clockSize
        }
        clockPaint.color = theme.text
        canvas.drawText(timeStr, cx, cy - area.height() * 0.04f, clockPaint)

        val lineW = min(area.width() * 0.24f, 132f)
        val lineY = cy + area.height() * 0.03f
        if (theme.backdrop == BackdropStyle.TRICOLOR) {
            val seg = lineW / 3f
            val left = cx - lineW / 2f
            fillPaint.color = mLightBlue
            canvas.drawRect(left, lineY, left + seg, lineY + 4.5f, fillPaint)
            fillPaint.color = mDarkBlue
            canvas.drawRect(left + seg, lineY, left + seg * 2f, lineY + 4.5f, fillPaint)
            fillPaint.color = mRed
            canvas.drawRect(left + seg * 2f, lineY, left + lineW, lineY + 4.5f, fillPaint)
        } else {
            fillPaint.color = theme.accent
            canvas.drawRoundRect(RectF(cx - lineW / 2f, lineY, cx + lineW / 2f, lineY + 4f), 2f, 2f, fillPaint)
        }

        val daySize = max(20f, min(area.height() * 0.075f, 34f))
        subPaint.textSize = daySize
        subPaint.color = theme.text
        canvas.drawText(dayStr, cx, lineY + daySize * 1.55f, subPaint)

        subPaint.textSize = daySize * 0.88f
        subPaint.color = theme.sub
        canvas.drawText(dateStr, cx, lineY + daySize * 2.75f, subPaint)

        val w = WeatherManager.current
        if (w != null) {
            val sign = if (w.tempC > 0) "+" else ""
            subPaint.textSize = max(20f, daySize * 0.95f)
            subPaint.color = theme.accent
            canvas.drawText("$sign${w.tempC}°C  •  ${S.weatherDesc(ctx, w.kind)}", cx, lineY + daySize * 4.15f, subPaint)
        }

        if (!isCompact) {
            subPaint.textSize = max(16f, daySize * 0.65f)
            subPaint.color = theme.sub
            canvas.drawText("OBD: ${ObdManager.getStatusText(ctx)}", cx, area.bottom - 22f, subPaint)
        }
    }

    // Плавная градация для рабочих температур:
    // <= 54°C: чистый голубой -> 54..66°C: мягкий переход через светлое золото в рабочий амбер ->
    // 66..104°C: тёплый амбер -> 104..114°C: плавный переход в красный -> >= 114°C: красный
    private fun computeSmoothThermalColor(tempC: Double): Int {
        return when {
            tempC <= 54.0 -> mLightBlue
            tempC < 60.0 -> lerpColor(mLightBlue, warmGoldMid, ((tempC - 54.0) / 6.0).toFloat())
            tempC < 66.0 -> lerpColor(warmGoldMid, warmAmber, ((tempC - 60.0) / 6.0).toFloat())
            tempC <= 104.0 -> warmAmber
            tempC < 114.0 -> lerpColor(warmAmber, mRed, ((tempC - 104.0) / 10.0).toFloat())
            else -> mRed
        }
    }

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).roundToInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).roundToInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).roundToInt()
        return Color.rgb(r, g, b)
    }

    private fun computeGaugeProgress(slotId: String, v: Double?, tankCap: Double): Float {
        if (v == null) return 0f
        val st = SensorType.byId(slotId)
        if (st != null) {
            return when (st) {
                SensorType.COOLANT -> ((v - 20.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.OIL -> ((v - 20.0) / 115.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.ATF -> ((v - 20.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.CABIN -> ((v + 10.0) / 50.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.INTAKE -> ((v + 10.0) / 80.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.AMBIENT -> ((v + 30.0) / 70.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.CATALYST -> ((v - 100.0) / 800.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.BOOST -> (v / Prefs.getBoostMaxBar(ctx).coerceAtLeast(0.5)).coerceIn(0.0, 1.0).toFloat()
                SensorType.FUEL_FREE, SensorType.FUEL_REM -> (v / tankCap.coerceAtLeast(1.0)).coerceIn(0.0, 1.0).toFloat()
                SensorType.FUEL_INST, SensorType.FUEL_TRIP, SensorType.FUEL_AVG -> (v / 25.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.LOAD, SensorType.THROTTLE, SensorType.TORQUE_PCT -> (v / 100.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.RPM -> (v / 7000.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.SPEED -> (v / 260.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.VOLTAGE -> ((v - 11.0) / 4.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.TIMING -> ((v + 10.0) / 50.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.FUEL_RAIL -> (v / 350.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.AFR -> ((v - 10.0) / 8.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.MAF -> (v / 250.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.BARO -> ((v - 85.0) / 25.0).coerceIn(0.0, 1.0).toFloat()
            }
        }
        val cs = Prefs.findCustomSensor(ctx, slotId) ?: return 0f
        val span = (cs.maxVal - cs.minVal).takeIf { it > 0.001 } ?: 100.0
        return ((v - cs.minVal) / span).coerceIn(0.0, 1.0).toFloat()
    }

    private fun formatValueParts(slotId: String, v: Double?): Pair<String, String> {
        if (v == null) return Pair("--", "")
        val st = SensorType.byId(slotId)
        if (st != null) {
            return when (st) {
                SensorType.COOLANT, SensorType.OIL, SensorType.INTAKE, SensorType.AMBIENT,
                SensorType.ATF, SensorType.CABIN, SensorType.CATALYST ->
                    Pair("${v.roundToInt()}", "°C")
                SensorType.FUEL_FREE, SensorType.FUEL_REM ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitLiters(ctx))
                SensorType.FUEL_INST ->
                    Pair(String.format(Locale.US, "%.1f", v), if (ObdManager.isInstantFuelLph) S.unitLph(ctx) else S.unitL100(ctx))
                SensorType.FUEL_TRIP, SensorType.FUEL_AVG ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitL100(ctx))
                SensorType.BOOST ->
                    Pair(String.format(Locale.US, "%+.2f", v), "bar")
                SensorType.LOAD, SensorType.THROTTLE, SensorType.TORQUE_PCT ->
                    Pair("${v.roundToInt()}", "%")
                SensorType.VOLTAGE ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitVolt(ctx))
                SensorType.RPM ->
                    Pair("${v.roundToInt()}", S.unitRpm(ctx))
                SensorType.SPEED ->
                    Pair("${v.roundToInt()}", S.unitKmh(ctx))
                SensorType.TIMING ->
                    Pair(String.format(Locale.US, "%.1f", v), "°")
                SensorType.FUEL_RAIL ->
                    Pair("${v.roundToInt()}", "bar")
                SensorType.AFR ->
                    Pair(String.format(Locale.US, "%.1f", v), "AFR")
                SensorType.MAF ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitGs(ctx))
                SensorType.BARO ->
                    Pair("${v.roundToInt()}", S.unitKpa(ctx))
            }
        }
        val cs = Prefs.findCustomSensor(ctx, slotId)
        val num = if (abs(v) >= 100.0 || (cs != null && cs.scale >= 1.0 && cs.scale % 1.0 == 0.0)) {
            "${v.roundToInt()}"
        } else {
            String.format(Locale.US, "%.1f", v)
        }
        return Pair(num, cs?.unit ?: "")
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }
}