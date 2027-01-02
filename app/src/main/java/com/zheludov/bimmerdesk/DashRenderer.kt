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
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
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

    internal val mLightBlue = 0xFF00A8E8.toInt()
    internal val mDarkBlue = 0xFF16409E.toInt()
    internal val mRed = 0xFFE2231A.toInt()
    internal val warmAmber = 0xFFFF9500.toInt()
    private val warmGoldMid = 0xFFFFC857.toInt()
    internal val peakMarkerColor = 0xFFFFDC85.toInt()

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

    // Кэш гауссова свечения и процедурной демо-обложки
    private var cachedGlowFilter: BlurMaskFilter? = null
    private var cachedGlowRadius = -1f
    private var demoArtCache: Bitmap? = null
    private val styleRenderer by lazy { DashStyleRenderer(ctx, this) }

    internal fun currentTimeText(): String = timeFmt.format(Date())

    internal fun getGlowFilter(radius: Float): BlurMaskFilter {
        val r = radius.coerceIn(2f, 48f)
        if (cachedGlowFilter == null || abs(cachedGlowRadius - r) > 0.5f) {
            cachedGlowFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL)
            cachedGlowRadius = r
        }
        return cachedGlowFilter!!
    }

    internal fun isPlayerVisible(isSmallTile: Boolean = false, isSplitCoolwalk: Boolean = false): Boolean {
        if (Prefs.getDashMode(ctx) != DashMode.TELEMETRY) return false
        if (!ObdManager.isActiveOrDemo(ctx)) return false
        return Prefs.isShowPlayer(ctx) && !isSmallTile && !isSplitCoolwalk
    }

    fun draw(canvas: Canvas, width: Int, height: Int, visibleArea: Rect, isPhone: Boolean = false) {
        val mode = Prefs.getDashMode(ctx)
        val theme = Prefs.getTheme(ctx)
        val hasVis = visibleArea.width() > 40 && visibleArea.height() > 40
        val area = if (hasVis) RectF(visibleArea) else RectF(0f, 0f, width.toFloat(), height.toFloat())

        val fullAspect = area.width() / height.toFloat().coerceAtLeast(1f)
        val hasRightCoolwalkCard = hasVis && (width - visibleArea.right) > width * 0.12f
        val isShiftedRightTile = hasVis && visibleArea.left > width * 0.30f

        val isSmallTile = fullAspect < 1.08f || area.width() < 520f || isShiftedRightTile
        val isSplitCoolwalk = !isSmallTile && (hasRightCoolwalkCard || fullAspect < 1.62f)

        ObdManager.compactScreenActive = isSmallTile

        if (mode == DashMode.VIDEO) {
            drawVideoHudOverlay(canvas, area, isPhone)
            return
        }

        if (mode == DashMode.SPORT_DRAG) {
            SportDragRenderer.drawWithContext(ctx, canvas, area, theme, isSmallTile, isPhone)
            return
        }

        if (mode == DashMode.DYNO) {
            DynoRenderer.draw(ctx, canvas, area, isSmallTile, isPhone)
            return
        }

        drawCachedBackdrop(canvas, width, height, theme)

        if (mode == DashMode.LOUNGE || !ObdManager.isActiveOrDemo(ctx)) {
            drawStandbyDashboard(canvas, area, theme, isSmallTile, isPhone)
            return
        }

        val style = Prefs.getStyle(ctx)
        if (isSmallTile) {
            if (style == DashStyle.STANDARD) {
                drawCompactCoolwalk(canvas, area, theme, isPhone)
            } else {
                styleRenderer.drawCompact(canvas, area, theme, style, isPhone)
            }
            return
        }

        val showPlayer = Prefs.isShowPlayer(ctx) && !isSplitCoolwalk
        if (style == DashStyle.STANDARD) {
            drawFullscreenCockpit(canvas, area, height.toFloat(), theme, showPlayer, isPhone)
        } else {
            styleRenderer.drawFullscreen(canvas, area, height.toFloat(), theme, style, showPlayer, isPhone)
        }
    }

    private fun drawVideoHudOverlay(
        canvas: Canvas,
        area: RectF,
        isPhone: Boolean
    ) {
        val hasVideo = VideoEngine.hasActiveVideo()
        val pad = min(area.width(), area.height()) * 0.032f

        if (!hasVideo || VideoEngine.errorText.isNotBlank()) {
            canvas.drawColor(0xFF050608.toInt())
            val title = when (VideoEngine.currentSourceKind) {
                VideoEngine.MediaSourceKind.IPTV -> S.t(ctx, "IPTV / ТВ", "IPTV / Live TV")
                VideoEngine.MediaSourceKind.DIRECT -> S.t(ctx, "Видео / YouTube", "Video / YouTube")
                VideoEngine.MediaSourceKind.NONE -> S.t(ctx, "Видео / ТВ", "Video / TV")
            }
            val hint = when {
                VideoEngine.errorText.isNotBlank() -> VideoEngine.errorText
                VideoEngine.isBuffering -> S.t(ctx, "Буферизация потока...", "Buffering stream...")
                isPhone -> S.t(
                    ctx,
                    "Нажмите ☰ для каналов IPTV, ▶ для запуска или отправьте видео через «Поделиться»",
                    "Tap ☰ for IPTV channels, ▶ to play, or share a video via Share → BimmerDesk"
                )
                else -> S.t(
                    ctx,
                    "Меню ⚙ → IPTV / Видео или «Поделиться → BimmerDesk» на телефоне",
                    "Menu ⚙ → IPTV / Video or Share → BimmerDesk on your phone"
                )
            }
            val boxW = min(area.width() * 0.84f, 680f)
            val boxH = min(area.height() * 0.62f, 260f)
            val box = RectF(
                area.centerX() - boxW / 2f,
                area.centerY() - boxH / 2f,
                area.centerX() + boxW / 2f,
                area.centerY() + boxH / 2f
            )
            cardPaint.color = 0xFF0D1118.toInt()
            canvas.drawRoundRect(box, 18f, 18f, cardPaint)
            borderPaint.color = if (VideoEngine.errorText.isNotBlank()) 0x88FF3B30.toInt() else 0x5500A8E8.toInt()
            borderPaint.strokeWidth = 2f
            canvas.drawRoundRect(box, 18f, 18f, borderPaint)

            headerPaint.textAlign = Paint.Align.CENTER
            headerPaint.textSize = max(20f, min(box.height() * 0.22f, 34f))
            headerPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(title, box.centerX(), box.top + box.height() * 0.36f, headerPaint)

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = max(14f, min(box.height() * 0.13f, 22f))
                color = if (VideoEngine.errorText.isNotBlank()) 0xFFFF8A80.toInt() else 0xFFAEB9C9.toInt()
                textAlign = Paint.Align.LEFT
            }
            val layoutW = (box.width() * 0.88f).toInt().coerceAtLeast(1)
            val layout = StaticLayout.Builder
                .obtain(hint, 0, hint.length, tp, layoutW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(3)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            canvas.save()
            canvas.translate(box.left + box.width() * 0.06f, box.top + box.height() * 0.48f)
            layout.draw(canvas)
            canvas.restore()
            headerPaint.textAlign = Paint.Align.LEFT
            return
        }

        // Video is playing: keep canvas transparent and draw bottom-center mini-HUD (NO clock) + Smart-TV OSD banner!
        val showHud = Prefs.isVideoHudEnabled(ctx)
        val showBanner = System.currentTimeMillis() < VideoEngine.bannerUntilMs || VideoEngine.isBuffering

        var hudTop = area.bottom - pad * 0.7f
        var hudDrawn = false
        if (showHud) {
            val parts = mutableListOf<String>()
            if (ObdManager.isActiveOrDemo(ctx)) {
                ObdManager.getValue(SensorType.COOLANT.id)?.let { parts.add("${S.t(ctx, "ОЖ", "C")} ${it.roundToInt()}°") }
                ObdManager.getValue(SensorType.OIL.id)?.let { parts.add("${S.t(ctx, "Масло", "Oil")} ${it.roundToInt()}°") }
                ObdManager.getValue(SensorType.ATF.id)?.let { parts.add("${S.t(ctx, "АКПП", "ATF")} ${it.roundToInt()}°") }
            }
            if (parts.isNotEmpty()) {
                val hudStr = parts.joinToString("  •  ")
                val ts = if (isPhone) 20f else max(16f, min(area.height() * 0.044f, 23f))
                headerPaint.textAlign = Paint.Align.CENTER
                headerPaint.textSize = ts
                val tw = headerPaint.measureText(hudStr)
                val pillW = min(tw + ts * 1.4f, area.width() - pad * 2f)
                val pillH = ts * 1.75f
                val pill = RectF(
                    area.centerX() - pillW / 2f,
                    area.bottom - pad * 0.65f - pillH,
                    area.centerX() + pillW / 2f,
                    area.bottom - pad * 0.65f
                )
                hudTop = pill.top
                hudDrawn = true
                cardPaint.color = 0xBA06080C.toInt()
                canvas.drawRoundRect(pill, pillH * 0.45f, pillH * 0.45f, cardPaint)
                borderPaint.color = 0x44FFFFFF.toInt()
                borderPaint.strokeWidth = 1.5f
                canvas.drawRoundRect(pill, pillH * 0.45f, pillH * 0.45f, borderPaint)
                headerPaint.color = 0xFFFFFFFF.toInt()
                val ty = pill.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
                canvas.drawText(hudStr, pill.centerX(), ty, headerPaint)
                headerPaint.textAlign = Paint.Align.LEFT
            }
        }

        // Overheat / overboost warning badge even during video!
        val oil = ObdManager.getValue(SensorType.OIL.id)
        val coolant = ObdManager.getValue(SensorType.COOLANT.id)
        val atf = ObdManager.getValue(SensorType.ATF.id)
        val warn = when {
            oil != null && oil >= 115.0 -> S.t(ctx, "⚠ МАСЛО ${oil.roundToInt()}°C", "⚠ OIL ${oil.roundToInt()}°C")
            coolant != null && coolant >= 108.0 -> S.t(ctx, "⚠ ПЕРЕГРЕВ ${coolant.roundToInt()}°C", "⚠ COOLANT ${coolant.roundToInt()}°C")
            atf != null && atf >= 110.0 -> S.t(ctx, "⚠ АКПП ${atf.roundToInt()}°C", "⚠ ATF ${atf.roundToInt()}°C")
            else -> null
        }
        if (warn != null) {
            val ws = max(18f, min(area.height() * 0.052f, 26f))
            headerPaint.textAlign = Paint.Align.RIGHT
            headerPaint.textSize = ws
            val ww = headerPaint.measureText(warn)
            val wp = RectF(area.right - pad - ww - ws * 1.3f, area.top + pad * 0.7f, area.right - pad, area.top + pad * 0.7f + ws * 1.85f)
            cardPaint.color = 0xE6C62828.toInt()
            canvas.drawRoundRect(wp, ws * 0.5f, ws * 0.5f, cardPaint)
            headerPaint.color = 0xFFFFFFFF.toInt()
            val wy = wp.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
            canvas.drawText(warn, wp.right - ws * 0.65f, wy, headerPaint)
            headerPaint.textAlign = Paint.Align.LEFT
        }

        if (showBanner) {
            val isIptv = VideoEngine.currentSourceKind == VideoEngine.MediaSourceKind.IPTV
            val baseTitle = VideoEngine.currentTitle.ifBlank { if (isIptv) "IPTV" else "VIDEO" }
            val isFav = isIptv && Prefs.isFavoriteIptv(ctx, VideoEngine.currentUrl)
            val chNum = if (isIptv && VideoEngine.activeChannelIndex >= 0) "#${VideoEngine.activeChannelIndex + 1}  " else ""
            val favMark = if (isFav) "★ " else ""
            val bannerTitle = "$chNum$favMark$baseTitle"

            val subLeft = if (VideoEngine.isBuffering) {
                S.t(ctx, "Буферизация...", "Buffering...")
            } else {
                VideoEngine.currentSubtitle
            }
            val nextChName = if (isIptv) VideoEngine.getNextIptvChannelName(ctx) else ""
            val qualityBadge = if (!isIptv) VideoEngine.currentQualityLabel else ""

            val bannerH = max(58f, min(area.height() * 0.165f, 88f))
            val bannerW = min(area.width() - pad * 2f, 680f)
            val bannerBot = if (hudDrawn) hudTop - pad * 0.42f else area.bottom - pad * 0.65f
            val banner = RectF(
                area.centerX() - bannerW / 2f,
                bannerBot - bannerH,
                area.centerX() + bannerW / 2f,
                bannerBot
            )
            cardPaint.color = 0xDC06090F.toInt()
            canvas.drawRoundRect(banner, 14f, 14f, cardPaint)
            borderPaint.color = if (isFav) 0x88F59E0B.toInt() else 0x6600A8E8.toInt()
            borderPaint.strokeWidth = 2f
            canvas.drawRoundRect(banner, 14f, 14f, borderPaint)

            var rightReserve = 18f
            if (qualityBadge.isNotBlank()) {
                val qp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = max(12f, bannerH * 0.21f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    color = 0xFFFFFFFF.toInt()
                    textAlign = Paint.Align.CENTER
                }
                val qw = qp.measureText(qualityBadge) + 20f
                val qh = bannerH * 0.36f
                val qRect = RectF(
                    banner.right - 14f - qw,
                    banner.top + bannerH * 0.16f,
                    banner.right - 14f,
                    banner.top + bannerH * 0.16f + qh
                )
                cardPaint.color = 0xFF0070FF.toInt()
                canvas.drawRoundRect(qRect, 8f, 8f, cardPaint)
                val qy = qRect.centerY() - (qp.descent() + qp.ascent()) / 2f
                canvas.drawText(qualityBadge, qRect.centerX(), qy, qp)
                rightReserve = qw + 26f
            }

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = max(16f, bannerH * 0.30f)
                color = 0xFFFFFFFF.toInt()
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            val tStr = TextUtils.ellipsize(bannerTitle, tp, banner.width() - 20f - rightReserve, TextUtils.TruncateAt.END).toString()
            canvas.drawText(tStr, banner.left + 16f, banner.top + bannerH * 0.44f, tp)

            val subSize = max(12f, bannerH * 0.22f)
            val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = subSize
                color = 0xFF9FB0C7.toInt()
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            var subRightW = 0f
            if (nextChName.isNotBlank()) {
                val nextTxt = TextUtils.ellipsize(
                    "${S.t(ctx, "След:", "Next:")} $nextChName",
                    subPaint,
                    banner.width() * 0.46f,
                    TextUtils.TruncateAt.END
                ).toString()
                subPaint.textAlign = Paint.Align.RIGHT
                subPaint.color = 0xFF38BDF8.toInt()
                canvas.drawText(nextTxt, banner.right - 16f, banner.top + bannerH * 0.78f, subPaint)
                subRightW = subPaint.measureText(nextTxt) + 18f
                subPaint.textAlign = Paint.Align.LEFT
                subPaint.color = 0xFF9FB0C7.toInt()
            }
            val sStr = TextUtils.ellipsize(subLeft, subPaint, banner.width() - 32f - subRightW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(sStr, banner.left + 16f, banner.top + bannerH * 0.78f, subPaint)
        }
    }

    private fun drawCachedBackdrop(canvas: Canvas, w: Int, h: Int, theme: DashTheme) {
        if (w <= 0 || h <= 0) return
        if (theme.backdrop == BackdropStyle.NONE) {
            canvas.drawColor(theme.bg)
            return
        }
        if (bgCache == null || bgCacheW != w || bgCacheH != h || bgCacheTheme != theme) {
            bgCache?.recycle()
            val maxDim = max(w, h)
            val scale = if (maxDim > 1080) 1080f / maxDim else 1f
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
        showPlayer: Boolean,
        isPhone: Boolean = false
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

        drawWeatherHeader(canvas, weatherRect, theme, isPhone)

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
            drawPlayerCard(canvas, playerRect, theme, isPhone)
            telemetryRect = RectF(bodyRect.left, bodyRect.top, playerRect.left - gap, bodyRect.bottom)
        } else {
            telemetryRect = bodyRect
        }

        val bottomBarH = max(76f, telemetryRect.height() * 0.285f)
        val gaugesRect = RectF(telemetryRect.left, telemetryRect.top, telemetryRect.right, telemetryRect.bottom - bottomBarH - gap)
        val bottomRect = RectF(telemetryRect.left, gaugesRect.bottom + gap, telemetryRect.right, telemetryRect.bottom)

        val topIds = Prefs.getTopSlotIds(ctx).take(gridCount)
        val bottomIds = Prefs.getBottomSlotIds(ctx).take(gridCount)

        drawArcGaugesRow(canvas, gaugesRect, topIds, theme, gap, isPhone)
        drawBottomSensorBar(canvas, bottomRect, bottomIds, theme, isPhone)
    }

    internal fun drawWeatherHeader(canvas: Canvas, rect: RectF, theme: DashTheme, isPhone: Boolean = false) {
        val w = WeatherManager.current
        val text = if (w != null) {
            val sign = if (w.tempC > 0) "+" else ""
            "$sign${w.tempC}° ${S.weatherDesc(ctx, w.kind)}"
        } else {
            if (Prefs.isDemoMode(ctx)) "+1° ${S.weatherDesc(ctx, WeatherKind.CLOUDY)}" else Prefs.getCity(ctx)
        }
        val kind = w?.kind ?: WeatherKind.CLOUDY
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

        var ts = if (isPhone) {
            (rect.height() * 0.36f * fontScale).coerceIn(18f, rect.height() * 0.68f)
        } else {
            min(rect.height() * 0.46f, 40f).coerceAtLeast(22f)
        }
        val iconR = if (isPhone) {
            (ts * 0.46f).coerceIn(12f, rect.height() * 0.34f)
        } else {
            min(rect.height() * 0.28f, 22f).coerceAtLeast(12f)
        }
        val iconCx = rect.left + iconR * 1.15f
        val iconCy = rect.centerY()
        drawWeatherIcon(canvas, iconCx, iconCy, iconR, kind, theme.text)

        val textLeft = iconCx + iconR * 1.55f
        headerPaint.textSize = ts
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.LEFT

        val maxW = (rect.right - textLeft) * (if (isPhone) 0.56f else 0.45f)
        val tw = headerPaint.measureText(text)
        if (tw > maxW && tw > 0f) {
            ts = max(ts * (maxW / tw), 16f)
            headerPaint.textSize = ts
        }
        val cy = rect.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
        canvas.drawText(text, textLeft, cy, headerPaint)
    }

    internal fun drawWeatherIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, kind: WeatherKind, color: Int) {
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

    private fun getDemoCoverArt(): Bitmap {
        demoArtCache?.let { if (!it.isRecycled) return it }
        val w = 440
        val h = 560
        val wf = w.toFloat()
        val hf = h.toFloat()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        // Ночное небо
        p.shader = LinearGradient(
            0f, 0f, 0f, hf * 0.62f,
            intArrayOf(0xFF060B18.toInt(), 0xFF0E1B36.toInt(), 0xFF1D102D.toInt()),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, wf, hf, p)

        // Неоновое зарево над горизонтом
        val horizonY = hf * 0.54f
        p.shader = RadialGradient(
            wf * 0.5f, horizonY, wf * 0.68f,
            intArrayOf(0x6600A8E8, 0x3A8B2CF5, 0x00000000),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, wf, hf, p)

        // Силуэт ночного города
        p.shader = null
        p.color = 0xFF070C18.toInt()
        val buildings = floatArrayOf(
            0.00f, 0.14f, 0.36f,
            0.13f, 0.25f, 0.42f,
            0.24f, 0.35f, 0.33f,
            0.34f, 0.46f, 0.44f,
            0.55f, 0.67f, 0.41f,
            0.66f, 0.78f, 0.31f,
            0.77f, 0.89f, 0.39f,
            0.88f, 1.00f, 0.35f
        )
        var bi = 0
        while (bi < buildings.size) {
            c.drawRect(wf * buildings[bi], hf * buildings[bi + 2], wf * buildings[bi + 1], horizonY + 4f, p)
            bi += 3
        }
        // Тонкие огоньки окон
        p.color = 0x5538BDF8
        for (i in 0 until 18) {
            val wx = wf * ((i * 37 % 94) / 100f + 0.03f)
            val wy = hf * (0.37f + (i * 19 % 14) / 100f)
            c.drawRect(wx, wy, wx + 4f, wy + 2.5f, p)
        }

        // Ночной мокрый асфальт
        p.shader = LinearGradient(
            0f, horizonY, 0f, hf,
            intArrayOf(0xFF0A0F1D.toInt(), 0xFF070A12.toInt(), 0xFF04060B.toInt()),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, horizonY, wf, hf, p)

        // Перспективные световые полосы M-триколора
        fun drawTrail(startX: Float, endX: Float, ctrlX: Float, color: Int, width: Float) {
            val path = Path().apply {
                moveTo(startX, horizonY + 4f)
                quadTo(ctrlX, hf * 0.72f, endX, hf)
            }
            val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                this.color = color
                strokeWidth = width * 2.4f
                alpha = 110
                maskFilter = BlurMaskFilter(width * 1.4f, BlurMaskFilter.Blur.NORMAL)
            }
            c.drawPath(path, gp)
            gp.maskFilter = null
            gp.strokeWidth = width
            gp.alpha = 235
            c.drawPath(path, gp)
        }
        drawTrail(wf * 0.44f, -wf * 0.06f, wf * 0.20f, mLightBlue, 5.5f)
        drawTrail(wf * 0.46f, wf * 0.05f, wf * 0.27f, mDarkBlue, 4.5f)
        drawTrail(wf * 0.56f, wf * 1.06f, wf * 0.80f, mRed, 5.5f)
        drawTrail(wf * 0.54f, wf * 0.94f, wf * 0.73f, 0xFFFF4D6D.toInt(), 3.8f)

        // Силуэт капота и легендарные "ангельские глазки" BMW
        val carCy = hf * 0.585f
        p.shader = RadialGradient(
            wf * 0.5f, carCy + 14f, wf * 0.34f,
            intArrayOf(0xFF0E1628.toInt(), 0xEE060912.toInt(), 0x00060912),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawOval(RectF(wf * 0.16f, carCy - 46f, wf * 0.84f, carCy + 54f), p)

        // Решётка радиатора ("ноздри")
        val grilleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            color = 0x8894A3B8.toInt()
        }
        c.drawRoundRect(RectF(wf * 0.415f, carCy - 10f, wf * 0.492f, carCy + 14f), 6f, 6f, grilleP)
        c.drawRoundRect(RectF(wf * 0.508f, carCy - 10f, wf * 0.585f, carCy + 14f), 6f, 6f, grilleP)

        // 4 кольца Angel Eyes
        val drlGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            color = 0xFF38BDF8.toInt()
            alpha = 155
            maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
        }
        val drlCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            color = 0xFFEAF7FF.toInt()
        }
        val ringXs = floatArrayOf(wf * 0.285f, wf * 0.355f, wf * 0.645f, wf * 0.715f)
        val ringR = wf * 0.032f
        ringXs.forEach { rx ->
            val oval = RectF(rx - ringR, carCy - ringR * 0.85f, rx + ringR, carCy + ringR * 0.85f)
            c.drawArc(oval, -20f, 220f, false, drlGlow)
            c.drawArc(oval, -20f, 220f, false, drlCore)
        }

        // Отражение фар на асфальте
        p.shader = RadialGradient(
            wf * 0.32f, carCy + 42f, wf * 0.16f,
            intArrayOf(0x4000A8E8, 0x0000A8E8), null, Shader.TileMode.CLAMP
        )
        c.drawOval(RectF(wf * 0.16f, carCy + 24f, wf * 0.48f, carCy + 64f), p)
        p.shader = RadialGradient(
            wf * 0.68f, carCy + 42f, wf * 0.16f,
            intArrayOf(0x4000A8E8, 0x0000A8E8), null, Shader.TileMode.CLAMP
        )
        c.drawOval(RectF(wf * 0.52f, carCy + 24f, wf * 0.84f, carCy + 64f), p)

        // Заголовок на обложке
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD_ITALIC)
            textAlign = Paint.Align.CENTER
            textSize = wf * 0.118f
            shader = LinearGradient(
                wf * 0.18f, 0f, wf * 0.82f, 0f,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFD6F0FF.toInt(), 0xFF6CD4FF.toInt()),
                null, Shader.TileMode.CLAMP
            )
        }
        c.drawText("BIMMERDESK", wf * 0.5f, hf * 0.19f, brandPaint)

        val subCoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = wf * 0.058f
            letterSpacing = 0.22f
            color = 0xCCFF6B81.toInt()
        }
        c.drawText("NIGHT DRIVE", wf * 0.5f, hf * 0.255f, subCoverPaint)

        demoArtCache = bmp
        return bmp
    }

    private fun drawNoMediaCard(canvas: Canvas, rect: RectF, theme: DashTheme, ms: MediaState, isPhone: Boolean) {
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = RadialGradient(
                rect.centerX(), rect.top + rect.height() * 0.36f, max(rect.width(), rect.height()) * 0.75f,
                intArrayOf(
                    when (theme.backdrop) {
                        BackdropStyle.AMBER_GLOW -> 0xFF241206.toInt()
                        BackdropStyle.BLUE_GLOW -> 0xFF0C1A2E.toInt()
                        BackdropStyle.TRICOLOR -> 0xFF101929.toInt()
                        BackdropStyle.NONE -> 0xFF161618.toInt()
                    },
                    (theme.cardGlass and 0x00FFFFFF) or 0xF2000000.toInt()
                ),
                null, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, bgPaint)

        // Стильный винил с дорожками и нотой
        val cx = rect.centerX()
        val cy = rect.top + rect.height() * 0.40f
        val outerR = min(rect.width(), rect.height() * 0.56f) * 0.36f

        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx, cy, outerR,
                intArrayOf(0xFF1B2332.toInt(), 0xFF0E131D.toInt(), 0xFF18202E.toInt()),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, outerR, discPaint)

        val grooveP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.2f, outerR * 0.018f)
            color = 0x26FFFFFF
        }
        canvas.drawCircle(cx, cy, outerR, grooveP)
        canvas.drawCircle(cx, cy, outerR * 0.84f, grooveP)
        canvas.drawCircle(cx, cy, outerR * 0.68f, grooveP)

        val labelR = outerR * 0.40f
        grooveP.color = (theme.accent and 0x00FFFFFF) or 0x66000000
        grooveP.strokeWidth = max(2f, outerR * 0.032f)
        canvas.drawCircle(cx, cy, labelR, grooveP)

        // Иконка двойной ноты в центре винила
        val noteColor = (theme.sub and 0x00FFFFFF) or 0xCC000000.toInt()
        val noteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2.2f, labelR * 0.13f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = noteColor
        }
        val noteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = noteColor
        }
        val nr = labelR * 0.18f
        val x1 = cx - labelR * 0.24f
        val x2 = cx + labelR * 0.22f
        val y1 = cy + labelR * 0.24f
        val y2 = cy + labelR * 0.16f
        val top1 = cy - labelR * 0.26f
        val top2 = cy - labelR * 0.34f
        canvas.drawOval(RectF(x1 - nr * 1.15f, y1 - nr * 0.85f, x1 + nr * 1.15f, y1 + nr * 0.85f), noteFill)
        canvas.drawOval(RectF(x2 - nr * 1.15f, y2 - nr * 0.85f, x2 + nr * 1.15f, y2 + nr * 0.85f), noteFill)
        canvas.drawLine(x1 + nr * 0.85f, y1, x1 + nr * 0.85f, top1, noteStroke)
        canvas.drawLine(x2 + nr * 0.85f, y2, x2 + nr * 0.85f, top2, noteStroke)
        noteStroke.strokeWidth = max(3.2f, labelR * 0.18f)
        canvas.drawLine(x1 + nr * 0.85f, top1, x2 + nr * 0.85f, top2, noteStroke)

        // Заголовок и подзаголовок по центру снизу (без прогресс-бара)
        val padX = rect.width() * 0.08f
        val maxTextW = rect.width() - padX * 2f

        var titleSize = if (isPhone) {
            (rect.height() * 0.062f * fontScale).coerceIn(18f, rect.height() * 0.105f)
        } else {
            (rect.height() * 0.065f).coerceIn(18f, 32f)
        }
        headerPaint.textSize = titleSize
        headerPaint.color = theme.text
        headerPaint.textAlign = Paint.Align.CENTER
        val tw = headerPaint.measureText(ms.title)
        if (tw > maxTextW && tw > 0f) {
            titleSize = max(titleSize * (maxTextW / tw), 14f)
            headerPaint.textSize = titleSize
        }
        val titleY = rect.top + rect.height() * 0.77f
        canvas.drawText(ms.title, cx, titleY, headerPaint)

        var subSize = if (isPhone) {
            (rect.height() * 0.042f * fontScale).coerceIn(13f, rect.height() * 0.070f)
        } else {
            (rect.height() * 0.044f).coerceIn(13f, 22f)
        }
        titlePaint.textSize = subSize
        titlePaint.color = (theme.sub and 0x00FFFFFF) or 0xB8000000.toInt()
        titlePaint.textAlign = Paint.Align.CENTER
        val sw = titlePaint.measureText(ms.artist)
        if (sw > maxTextW && sw > 0f) {
            subSize = max(subSize * (maxTextW / sw), 11f)
            titlePaint.textSize = subSize
        }
        val subY = titleY + subSize * 1.55f
        canvas.drawText(ms.artist, cx, subY, titlePaint)
    }

    internal fun drawPlayerCard(canvas: Canvas, rect: RectF, theme: DashTheme, isPhone: Boolean = false) {
        val radius = min(rect.width(), rect.height()) * 0.065f
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

        cardPaint.color = theme.cardGlass
        canvas.drawRoundRect(rect, radius, radius, cardPaint)

        val ms = MediaManager.getState(ctx)
        val isNoMedia = !ms.hasActiveSession && !Prefs.isDemoMode(ctx)

        canvas.save()
        canvas.clipPath(clipPath)

        if (isNoMedia) {
            drawNoMediaCard(canvas, rect, theme, ms, isPhone)
            canvas.restore()
            borderPaint.color = theme.border
            canvas.drawRoundRect(rect, radius, radius, borderPaint)
            return
        }

        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val artBmp = ms.art ?: if (Prefs.isDemoMode(ctx) && !ms.hasActiveSession) getDemoCoverArt() else null

        // Обложка растягивается на весь блок плеера edge-to-edge
        if (artBmp != null) {
            drawBitmapCenterCrop(canvas, artBmp, rect)
        } else {
            val phPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            phPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    if (theme.backdrop == BackdropStyle.AMBER_GLOW) 0xFF2B1306.toInt() else 0xFF0E1D33.toInt(),
                    0xFF1A1025.toInt(),
                    if (theme.backdrop == BackdropStyle.TRICOLOR) 0xFF2D0D14.toInt() else 0xFF0B0E14.toInt()
                ),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, phPaint)

            val ncx = rect.centerX()
            val ncy = rect.top + rect.height() * 0.38f
            val nr = min(rect.width(), rect.height() * 0.65f) * 0.25f
            strokePaint.color = 0x35FFFFFF
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(ncx, ncy, nr, strokePaint)
            canvas.drawCircle(ncx, ncy, nr * 0.52f, strokePaint)
            fillPaint.color = theme.accent
            canvas.drawCircle(ncx, ncy, nr * 0.14f, fillPaint)
        }

        // Плавная тёмная подложка внизу поверх обложки для контрастности текста
        val solidDark = (theme.cardGlass and 0x00FFFFFF) or 0xF2000000.toInt()
        val midDark = (theme.cardGlass and 0x00FFFFFF) or 0xB8000000.toInt()
        val fadeTop = rect.top + rect.height() * 0.50f
        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        fadePaint.shader = LinearGradient(
            0f, fadeTop, 0f, rect.bottom,
            intArrayOf(0x00000000, midDark, solidDark),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect.left, fadeTop, rect.right, rect.bottom, fadePaint)

        val padX = rect.width() * 0.075f
        val padB = rect.height() * 0.042f
        val maxTextW = rect.width() - padX * 2f

        val posMs = MediaManager.getCurrentPositionMs(ms)
        val durMs = ms.durationMs
        val timeText = if (durMs > 0L) "${formatMs(posMs)} / ${formatMs(durMs)}" else {
            if (ms.hasActiveSession) S.t(ctx, "Прямой эфир", "Live Stream") else ""
        }

        val timeSize = if (isPhone) {
            (rect.height() * 0.038f * fontScale).coerceIn(13f, rect.height() * 0.068f)
        } else {
            (rect.height() * 0.040f).coerceIn(13f, 22f)
        }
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
        val artistSize = if (isPhone) {
            (rect.height() * 0.044f * fontScale).coerceIn(14f, rect.height() * 0.078f)
        } else {
            (rect.height() * 0.046f).coerceIn(14f, 24f)
        }
        titlePaint.textSize = artistSize
        titlePaint.color = theme.sub
        titlePaint.textAlign = Paint.Align.LEFT
        val artistY = barTop - rect.height() * 0.032f
        val ellipsizedArtist = TextUtils.ellipsize(artistLine, TextPaint(titlePaint), maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedArtist, rect.left + padX, artistY, titlePaint)

        val titleSize = if (isPhone) {
            (rect.height() * 0.058f * fontScale).coerceIn(16f, rect.height() * 0.105f)
        } else {
            (rect.height() * 0.060f).coerceIn(17f, 30f)
        }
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
        gap: Float,
        isPhone: Boolean = false
    ) {
        val count = slotIds.size.coerceAtLeast(1)
        val cellW = (rect.width() - gap * (count - 1)) / count
        val radius = min(cellW, rect.height()) * 0.092f
        val tempColoring = Prefs.isTempColoring(ctx)
        val tankCap = Prefs.getTankCapacity(ctx)
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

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
            var lblSize = if (isPhone) {
                (card.height() * 0.105f * fontScale).coerceIn(14f, card.height() * 0.20f)
            } else {
                (card.height() * 0.115f).coerceIn(18f, 36f)
            }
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
                val pkSize = if (isPhone) {
                    (diameter * 0.105f * fontScale).coerceIn(11f, diameter * 0.17f)
                } else {
                    (diameter * 0.105f).coerceIn(11f, 18f)
                }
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
            var vSize = if (isPhone) {
                (diameter * 0.29f * fontScale).coerceIn(16f, diameter * 0.44f)
            } else {
                (diameter * 0.29f).coerceAtLeast(18f)
            }
            valPaint.textSize = vSize
            val maxInnerW = diameter * (if (isPhone) 0.72f else 0.68f)
            val nw = valPaint.measureText(numStr)
            if (nw > maxInnerW && nw > 0f) {
                vSize = max(vSize * (maxInnerW / nw), 14f)
                valPaint.textSize = vSize
            }
            val valY = cy + vSize * 0.14f
            canvas.drawText(numStr, cx, valY, valPaint)

            if (unitStr.isNotEmpty()) {
                val uSize = if (isPhone) {
                    (diameter * 0.13f * fontScale).coerceIn(12f, diameter * 0.22f)
                } else {
                    max(13f, diameter * 0.13f)
                }
                unitPaint.textAlign = Paint.Align.CENTER
                unitPaint.textSize = uSize
                unitPaint.color = theme.sub
                canvas.drawText(unitStr, cx, valY + uSize * 1.38f, unitPaint)
            }
        }
    }

    internal fun drawBottomSensorBar(
        canvas: Canvas,
        rect: RectF,
        slotIds: List<String>,
        theme: DashTheme,
        isPhone: Boolean = false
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
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f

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
            var lblSize = if (isPhone) {
                (rect.height() * 0.23f * fontScale).coerceIn(14f, rect.height() * 0.36f)
            } else {
                (rect.height() * 0.255f).coerceIn(17f, 32f)
            }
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
            var vSize = if (isPhone) {
                (rect.height() * 0.42f * fontScale).coerceIn(20f, rect.height() * 0.60f)
            } else {
                (rect.height() * 0.49f).coerceIn(24f, 62f)
            }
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

    // Компактная плитка Coolwalk (справа) и портретный режим на смартфоне
    private fun drawCompactCoolwalk(canvas: Canvas, area: RectF, theme: DashTheme, isPhone: Boolean = false) {
        val pad = min(area.width(), area.height()) * 0.036f
        val fontScale = if (isPhone) Prefs.getPhoneFontScale(ctx) else 1f
        val headerH = if (isPhone) max(64f, area.height() * 0.074f) else max(40f, min(area.height() * 0.135f, 58f))
        val hRect = RectF(area.left + pad, area.top + pad * 0.45f, area.right - pad, area.top + pad * 0.45f + headerH)

        val timeStr = timeFmt.format(Date())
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
            val totalHeaderW = headerPaint.measureText(timeStr) + headerPaint.measureText(weatherStr) + ts * 1.9f
            val maxHeaderW = hRect.width() * 0.96f
            if (totalHeaderW > maxHeaderW && totalHeaderW > 0f) {
                ts = max(ts * (maxHeaderW / totalHeaderW), 15f)
            }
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

            var lSize = if (isPhone) {
                (cellH * 0.135f * fontScale).coerceIn(14f, cellH * 0.28f)
            } else {
                (cellH * 0.23f).coerceIn(13f, 24f)
            }

            // Пик наддува аккуратным полупрозрачным текстом в правом верхнем углу плитки
            val hasBoostPeak = (sensorType == SensorType.BOOST && ObdManager.peakBoost > 0.08)
            val peakStr = if (hasBoostPeak) {
                "${S.t(ctx, "Пик", "Peak")} ${String.format(Locale.US, "%+.2f", ObdManager.peakBoost)}"
            } else ""
            val peakReserve = if (hasBoostPeak) {
                unitPaint.textSize = lSize * 0.78f
                unitPaint.measureText(peakStr) + padX * 0.45f
            } else 0f
            val titleMaxW = (maxW - peakReserve).coerceAtLeast(maxW * 0.42f)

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
                unitPaint.color = (theme.sub and 0x00FFFFFF) or 0x8C000000.toInt()
                canvas.drawText(peakStr, card.right - padX, titleY, unitPaint)
            }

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

            var vSize = if (isPhone) {
                (cellH * 0.30f * fontScale).coerceIn(22f, cellH * 0.52f)
            } else {
                (cellH * 0.44f).coerceIn(19f, 52f)
            }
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

    private fun drawStandbyDashboard(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        isSmallTile: Boolean,
        isPhone: Boolean
    ) {
        val locale = if (Prefs.getLang(ctx) == AppLang.EN) Locale.US else Locale("ru")
        val dayFmt = SimpleDateFormat("EEEE", locale)
        val dateFmt = SimpleDateFormat("d MMMM", locale)
        val now = Date()
        val timeStr = timeFmt.format(now)
        val dayStr = dayFmt.format(now).uppercase(locale)
        val dateStr = dateFmt.format(now)

        val isWide = !isSmallTile && area.width() >= area.height() * 1.25f && area.width() >= 520f
        if (isWide) {
            drawStandbyWide(canvas, area, theme, timeStr, dayStr, dateStr, isPhone)
        } else {
            drawStandbyCompact(canvas, area, theme, timeStr, dayStr, dateStr, isPhone)
        }

        if (ObdManager.state == ObdManager.State.CONNECTING) {
            subPaint.textAlign = Paint.Align.CENTER
            subPaint.letterSpacing = 0f
            subPaint.textSize = max(14f, min(area.height() * 0.036f, 20f))
            subPaint.color = (theme.sub and 0x00FFFFFF) or (0xB8 shl 24)
            canvas.drawText(
                S.t(ctx, "Подключение к OBD...", "Connecting to OBD..."),
                area.centerX(),
                area.bottom - max(12f, area.height() * 0.028f),
                subPaint
            )
        }
    }

    private fun drawStandbyWide(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        timeStr: String,
        dayStr: String,
        dateStr: String,
        isPhone: Boolean
    ) {
        val padX = min(area.width() * 0.055f, 76f)
        val padY = min(area.height() * 0.085f, 44f)
        val inner = RectF(area.left + padX, area.top + padY, area.right - padX, area.bottom - padY)

        val leftW = inner.width() * 0.50f
        val colGap = inner.width() * 0.045f
        val leftRect = RectF(inner.left, inner.top, inner.left + leftW, inner.bottom)
        val rightRect = RectF(inner.left + leftW + colGap, inner.top, inner.right, inner.bottom)

        val phoneScale = if (isPhone) Prefs.getPhoneFontScale(ctx).coerceIn(0.85f, 1.20f) else 1f

        // 1. Левая колонка: крупные часы, акцентная M-полоска, день недели и дата
        var clockSize = min(inner.height() * 0.44f, leftRect.width() * 0.36f) * phoneScale
        clockPaint.textAlign = Paint.Align.LEFT
        clockPaint.textSize = clockSize
        val cw = clockPaint.measureText(timeStr)
        if (cw > leftRect.width() * 0.94f && cw > 0f) {
            clockSize *= (leftRect.width() * 0.94f / cw)
            clockPaint.textSize = clockSize
        }
        val clockBounds = Rect()
        clockPaint.getTextBounds(timeStr, 0, timeStr.length, clockBounds)
        val clockH = clockBounds.height().toFloat().coerceAtLeast(clockSize * 0.72f)

        val barH = max(4.5f, min(inner.height() * 0.012f, 6.5f))
        val barW = min(leftRect.width() * 0.42f, 184f)

        var daySize = (min(inner.height() * 0.072f, 34f) * phoneScale).coerceIn(18f, 42f)
        subPaint.textAlign = Paint.Align.LEFT
        subPaint.letterSpacing = 0.08f
        subPaint.textSize = daySize
        val dw = subPaint.measureText(dayStr)
        if (dw > leftRect.width() * 0.94f && dw > 0f) {
            daySize *= (leftRect.width() * 0.94f / dw)
            subPaint.textSize = daySize
        }
        val dayBounds = Rect()
        subPaint.getTextBounds(dayStr, 0, dayStr.length, dayBounds)
        val dayH = dayBounds.height().toFloat().coerceAtLeast(daySize * 0.75f)

        var dateSize = (daySize * 0.86f).coerceAtLeast(16f)
        unitPaint.textAlign = Paint.Align.LEFT
        unitPaint.textSize = dateSize
        val dtw = unitPaint.measureText(dateStr)
        if (dtw > leftRect.width() * 0.94f && dtw > 0f) {
            dateSize *= (leftRect.width() * 0.94f / dtw)
            unitPaint.textSize = dateSize
        }
        val dateBounds = Rect()
        unitPaint.getTextBounds(dateStr, 0, dateStr.length, dateBounds)
        val dateH = dateBounds.height().toFloat().coerceAtLeast(dateSize * 0.75f)

        val gap1 = inner.height() * 0.055f
        val gap2 = inner.height() * 0.068f
        val gap3 = inner.height() * 0.032f
        val totalH = clockH + gap1 + barH + gap2 + dayH + gap3 + dateH

        var y = leftRect.centerY() - totalH / 2f
        val x = leftRect.left

        clockPaint.color = theme.text
        canvas.drawText(timeStr, x, y - clockBounds.top, clockPaint)
        y += clockH + gap1

        drawStandbyAccentBar(canvas, x, y, barW, barH, theme)
        y += barH + gap2

        subPaint.color = theme.text
        canvas.drawText(dayStr, x, y - dayBounds.top, subPaint)
        subPaint.letterSpacing = 0f
        y += dayH + gap3

        unitPaint.color = theme.sub
        canvas.drawText(dateStr, x, y - dateBounds.top, unitPaint)

        // Восстанавливаем textAlign по умолчанию
        clockPaint.textAlign = Paint.Align.CENTER
        subPaint.textAlign = Paint.Align.CENTER

        // 2. Правая колонка: стильная стеклянная карточка погоды
        val cardW = min(rightRect.width(), 540f)
        val cardH = min(inner.height() * 0.86f, 340f).coerceAtLeast(min(inner.height(), 190f))
        val card = RectF(
            rightRect.centerX() - cardW / 2f,
            rightRect.centerY() - cardH / 2f,
            rightRect.centerX() + cardW / 2f,
            rightRect.centerY() + cardH / 2f
        )
        drawStandbyWeatherCard(canvas, card, theme, compactSingleRow = false)
    }

    private fun drawStandbyCompact(
        canvas: Canvas,
        area: RectF,
        theme: DashTheme,
        timeStr: String,
        dayStr: String,
        dateStr: String,
        isPhone: Boolean
    ) {
        val padX = min(area.width() * 0.06f, 36f)
        val padY = min(area.height() * 0.055f, 36f)
        val inner = RectF(area.left + padX, area.top + padY, area.right - padX, area.bottom - padY)
        val cx = inner.centerX()
        val isTallPortrait = inner.height() > inner.width() * 1.20f
        val phoneScale = if (isPhone) Prefs.getPhoneFontScale(ctx).coerceIn(0.85f, 1.20f) else 1f

        var clockSize = min(inner.height() * (if (isTallPortrait) 0.22f else 0.30f), inner.width() * 0.32f) * phoneScale
        clockPaint.textAlign = Paint.Align.CENTER
        clockPaint.textSize = clockSize
        val cw = clockPaint.measureText(timeStr)
        if (cw > inner.width() * 0.90f && cw > 0f) {
            clockSize *= (inner.width() * 0.90f / cw)
            clockPaint.textSize = clockSize
        }
        val clockBounds = Rect()
        clockPaint.getTextBounds(timeStr, 0, timeStr.length, clockBounds)
        val clockH = clockBounds.height().toFloat().coerceAtLeast(clockSize * 0.72f)

        val barH = max(4f, min(inner.height() * 0.009f, 5.5f))
        val barW = min(inner.width() * 0.34f, 140f)

        val combineDateLine = !isTallPortrait
        val dayLineText = if (combineDateLine) "$dayStr  •  $dateStr" else dayStr
        var daySize = (min(inner.height() * (if (isTallPortrait) 0.042f else 0.068f), 30f) * phoneScale).coerceIn(15f, 34f)
        subPaint.textAlign = Paint.Align.CENTER
        subPaint.letterSpacing = if (combineDateLine) 0.03f else 0.08f
        subPaint.textSize = daySize
        val dw = subPaint.measureText(dayLineText)
        if (dw > inner.width() * 0.92f && dw > 0f) {
            daySize *= (inner.width() * 0.92f / dw)
            subPaint.textSize = daySize
        }
        val dayBounds = Rect()
        subPaint.getTextBounds(dayLineText, 0, dayLineText.length, dayBounds)
        val dayH = dayBounds.height().toFloat().coerceAtLeast(daySize * 0.75f)

        var dateSize = (daySize * 0.88f).coerceAtLeast(15f)
        var dateH = 0f
        val dateBounds = Rect()
        if (!combineDateLine) {
            unitPaint.textAlign = Paint.Align.CENTER
            unitPaint.textSize = dateSize
            val dtw = unitPaint.measureText(dateStr)
            if (dtw > inner.width() * 0.90f && dtw > 0f) {
                dateSize *= (inner.width() * 0.90f / dtw)
                unitPaint.textSize = dateSize
            }
            unitPaint.getTextBounds(dateStr, 0, dateStr.length, dateBounds)
            dateH = dateBounds.height().toFloat().coerceAtLeast(dateSize * 0.75f)
        }

        val cardW = min(inner.width() * 0.94f, 460f)
        val cardH = if (isTallPortrait) {
            min(inner.height() * 0.36f, 290f).coerceAtLeast(190f)
        } else {
            min(inner.height() * 0.24f, 92f).coerceAtLeast(58f)
        }

        val gap1 = inner.height() * (if (isTallPortrait) 0.035f else 0.045f)
        val gap2 = inner.height() * (if (isTallPortrait) 0.038f else 0.055f)
        val gap3 = if (combineDateLine) 0f else inner.height() * 0.020f
        val gap4 = inner.height() * (if (isTallPortrait) 0.055f else 0.065f)
        val totalH = clockH + gap1 + barH + gap2 + dayH + gap3 + dateH + gap4 + cardH

        var y = inner.centerY() - totalH / 2f

        clockPaint.color = theme.text
        canvas.drawText(timeStr, cx, y - clockBounds.top, clockPaint)
        y += clockH + gap1

        drawStandbyAccentBar(canvas, cx - barW / 2f, y, barW, barH, theme)
        y += barH + gap2

        subPaint.color = theme.text
        canvas.drawText(dayLineText, cx, y - dayBounds.top, subPaint)
        subPaint.letterSpacing = 0f
        y += dayH + gap3

        if (!combineDateLine) {
            unitPaint.color = theme.sub
            canvas.drawText(dateStr, cx, y - dateBounds.top, unitPaint)
            y += dateH
        }
        y += gap4

        val card = RectF(cx - cardW / 2f, y, cx + cardW / 2f, y + cardH)
        drawStandbyWeatherCard(canvas, card, theme, compactSingleRow = !isTallPortrait)
        unitPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawStandbyAccentBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        theme: DashTheme
    ) {
        val r = height / 2f
        val rect = RectF(left, top, left + width, top + height)
        if (theme.backdrop == BackdropStyle.TRICOLOR) {
            val clipPath = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)
            val seg = width / 3f
            fillPaint.color = mLightBlue
            canvas.drawRect(left, top, left + seg, top + height, fillPaint)
            fillPaint.color = mDarkBlue
            canvas.drawRect(left + seg, top, left + seg * 2f, top + height, fillPaint)
            fillPaint.color = mRed
            canvas.drawRect(left + seg * 2f, top, left + width, top + height, fillPaint)
            canvas.restore()
        } else {
            fillPaint.color = theme.accent
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
    }

    private fun drawStandbyWeatherCard(
        canvas: Canvas,
        card: RectF,
        theme: DashTheme,
        compactSingleRow: Boolean
    ) {
        val radius = min(card.height() * (if (compactSingleRow) 0.28f else 0.11f), 26f)
        val glassAlpha = if (theme.backdrop == BackdropStyle.NONE) {
            Color.alpha(theme.cardGlass)
        } else {
            min(Color.alpha(theme.cardGlass), 164)
        }
        cardPaint.color = (theme.cardGlass and 0x00FFFFFF) or (glassAlpha shl 24)
        canvas.drawRoundRect(card, radius, radius, cardPaint)

        borderPaint.color = theme.border
        borderPaint.strokeWidth = 1.5f
        canvas.drawRoundRect(card, radius, radius, borderPaint)

        val w = WeatherManager.current
        val city = Prefs.getCity(ctx)
        val kind = w?.kind ?: WeatherKind.CLOUDY
        val tempStr = if (w != null) {
            "${if (w.tempC > 0) "+" else ""}${w.tempC}°"
        } else {
            "--°"
        }
        val descStr = if (w != null) S.weatherDesc(ctx, w.kind) else S.t(ctx, "Обновление погоды...", "Updating weather...")

        if (compactSingleRow) {
            val padX = card.width() * 0.06f
            val iconR = min(card.height() * 0.28f, 20f).coerceAtLeast(11f)
            val iconCx = card.left + padX + iconR
            val iconCy = card.centerY()
            drawWeatherIcon(canvas, iconCx, iconCy, iconR, kind, theme.accent)

            val textX = iconCx + iconR * 1.45f
            val maxTextW = (card.right - padX - textX).coerceAtLeast(40f)
            val lineText = if (w != null) "$tempStr  $descStr" else "$tempStr  $city"

            var ts = min(card.height() * 0.36f, 28f).coerceAtLeast(15f)
            headerPaint.textAlign = Paint.Align.LEFT
            headerPaint.textSize = ts
            val tw = headerPaint.measureText(lineText)
            if (tw > maxTextW && tw > 0f) {
                ts = max(ts * (maxTextW / tw), 13f)
                headerPaint.textSize = ts
            }
            headerPaint.color = theme.text
            val cy = card.centerY() - (headerPaint.descent() + headerPaint.ascent()) / 2f
            canvas.drawText(lineText, textX, cy, headerPaint)
            return
        }

        val padX = card.width() * 0.075f
        val padY = card.height() * 0.095f
        val innerL = card.left + padX
        val innerR = card.right - padX
        val innerW = (innerR - innerL).coerceAtLeast(60f)

        val hourly = w?.hourly?.take(4).orEmpty()
        val showHourly = hourly.isNotEmpty() && card.height() >= 195f

        val topZoneBottom = card.top + padY + (card.height() - padY * 2f) * (if (showHourly) 0.44f else 0.62f)
        val topCenterY = (card.top + padY + topZoneBottom) / 2f

        // Иконка погоды
        val iconR = min((topZoneBottom - card.top - padY) * 0.34f, 30f).coerceAtLeast(16f)
        val iconCx = innerL + iconR * 1.05f
        drawWeatherIcon(canvas, iconCx, topCenterY, iconR, kind, theme.accent)

        // Температура
        val tempX = iconCx + iconR * 1.55f
        var tempSize = min((topZoneBottom - card.top - padY) * 0.62f, 58f).coerceAtLeast(28f)
        valPaint.textAlign = Paint.Align.LEFT
        valPaint.textSize = tempSize
        val tempW = valPaint.measureText(tempStr)
        if (tempW > innerW * 0.38f && tempW > 0f) {
            tempSize *= (innerW * 0.38f / tempW)
            valPaint.textSize = tempSize
        }
        valPaint.color = theme.text
        val tempBaseline = topCenterY - (valPaint.descent() + valPaint.ascent()) / 2f
        canvas.drawText(tempStr, tempX, tempBaseline, valPaint)

        // Описание и город справа от температуры
        val metaX = tempX + valPaint.measureText(tempStr) + card.width() * 0.045f
        val metaMaxW = (innerR - metaX).coerceAtLeast(40f)
        var descSize = min(tempSize * 0.42f, 24f).coerceAtLeast(14f)
        headerPaint.textAlign = Paint.Align.LEFT
        headerPaint.textSize = descSize
        val descW = headerPaint.measureText(descStr)
        if (descW > metaMaxW && descW > 0f) {
            descSize = max(descSize * (metaMaxW / descW), 13f)
            headerPaint.textSize = descSize
        }
        headerPaint.color = theme.text
        val descY = topCenterY - descSize * 0.18f
        canvas.drawText(descStr, metaX, descY, headerPaint)

        var citySize = (descSize * 0.84f).coerceAtLeast(13f)
        unitPaint.textAlign = Paint.Align.LEFT
        unitPaint.textSize = citySize
        val cityW = unitPaint.measureText(city)
        if (cityW > metaMaxW && cityW > 0f) {
            citySize = max(citySize * (metaMaxW / cityW), 12f)
            unitPaint.textSize = citySize
        }
        unitPaint.color = theme.sub
        val cityY = topCenterY + citySize * 1.15f
        canvas.drawText(city, metaX, cityY, unitPaint)

        // Средняя строка с деталями погоды
        val metricsY = if (showHourly) {
            topZoneBottom + (card.height() - padY * 2f) * 0.12f
        } else {
            card.bottom - padY - 12f
        }
        if (w != null) {
            val fSign = if (w.feelsLikeC > 0) "+" else ""
            val feels = S.t(ctx, "Ощущается $fSign${w.feelsLikeC}°", "Feels $fSign${w.feelsLikeC}°")
            val metricsStr = "$feels  •  ${w.windMs} ${S.unitMs(ctx)}  •  ${w.humidity}%"
            var mSize = min(card.height() * 0.068f, 20f).coerceAtLeast(13f)
            unitPaint.textAlign = Paint.Align.LEFT
            unitPaint.textSize = mSize
            val mw = unitPaint.measureText(metricsStr)
            if (mw > innerW && mw > 0f) {
                mSize = max(mSize * (innerW / mw), 11f)
                unitPaint.textSize = mSize
            }
            unitPaint.color = theme.sub
            canvas.drawText(metricsStr, innerL, metricsY, unitPaint)
        }

        // Почасовой прогноз снизу карточки
        if (showHourly) {
            val dividerY = metricsY + card.height() * 0.055f
            borderPaint.color = theme.border
            borderPaint.strokeWidth = 1.2f
            canvas.drawLine(innerL, dividerY, innerR, dividerY, borderPaint)

            val stripTop = dividerY + card.height() * 0.045f
            val stripBottom = card.bottom - padY * 0.75f
            val stripH = (stripBottom - stripTop).coerceAtLeast(36f)
            val colW = innerW / hourly.size.toFloat()

            val hLabelSize = min(stripH * 0.24f, 16f).coerceAtLeast(11f)
            val hTempSize = min(stripH * 0.28f, 19f).coerceAtLeast(13f)
            val hIconR = min(stripH * 0.16f, 11f).coerceAtLeast(7f)

            hourly.forEachIndexed { idx, pt ->
                val sx = innerL + colW * (idx + 0.5f)
                unitPaint.textAlign = Paint.Align.CENTER
                unitPaint.textSize = hLabelSize
                unitPaint.color = theme.sub
                canvas.drawText(pt.hourLabel, sx, stripTop + hLabelSize, unitPaint)

                val iconCy = stripTop + stripH * 0.52f
                drawWeatherIcon(canvas, sx, iconCy, hIconR, pt.kind, theme.text)

                val pSign = if (pt.tempC > 0) "+" else ""
                subPaint.textAlign = Paint.Align.CENTER
                subPaint.letterSpacing = 0f
                subPaint.textSize = hTempSize
                subPaint.color = theme.text
                canvas.drawText("$pSign${pt.tempC}°", sx, stripBottom - 2f, subPaint)
            }
            unitPaint.textAlign = Paint.Align.LEFT
        }
    }

    // Плавная градация для рабочих температур:
    // <= 54°C: чистый голубой -> 54..66°C: мягкий переход через светлое золото в рабочий амбер ->
    // 66..104°C: тёплый амбер -> 104..114°C: плавный переход в красный -> >= 114°C: красный
    internal fun computeSmoothThermalColor(tempC: Double): Int {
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

    internal fun computeGaugeProgress(slotId: String, v: Double?, tankCap: Double): Float {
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
                SensorType.STFT, SensorType.LTFT -> ((v + 25.0) / 50.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.PEDAL -> (v / 100.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.ABS_LOAD -> (v / 160.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.EGT -> ((v - 100.0) / 900.0).coerceIn(0.0, 1.0).toFloat()
                SensorType.GEAR -> (v / 8.0).coerceIn(0.0, 1.0).toFloat()
            }
        }
        val cs = Prefs.findCustomSensor(ctx, slotId) ?: return 0f
        val span = (cs.maxVal - cs.minVal).takeIf { it > 0.001 } ?: 100.0
        return ((v - cs.minVal) / span).coerceIn(0.0, 1.0).toFloat()
    }

    internal fun formatValueParts(slotId: String, v: Double?): Pair<String, String> {
        if (v == null) return Pair("--", "")
        val st = SensorType.byId(slotId)
        if (st != null) {
            return when (st) {
                SensorType.COOLANT, SensorType.OIL, SensorType.INTAKE, SensorType.AMBIENT,
                SensorType.ATF, SensorType.CABIN, SensorType.CATALYST, SensorType.EGT ->
                    Pair("${v.roundToInt()}", "°C")
                SensorType.FUEL_FREE, SensorType.FUEL_REM ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitLiters(ctx))
                SensorType.FUEL_INST ->
                    Pair(String.format(Locale.US, "%.1f", v), if (ObdManager.isInstantFuelLph) S.unitLph(ctx) else S.unitL100(ctx))
                SensorType.FUEL_TRIP, SensorType.FUEL_AVG ->
                    Pair(String.format(Locale.US, "%.1f", v), S.unitL100(ctx))
                SensorType.BOOST ->
                    Pair(String.format(Locale.US, "%+.2f", v), "bar")
                SensorType.LOAD, SensorType.THROTTLE, SensorType.TORQUE_PCT,
                SensorType.PEDAL, SensorType.ABS_LOAD ->
                    Pair("${v.roundToInt()}", "%")
                SensorType.STFT, SensorType.LTFT ->
                    Pair(String.format(Locale.US, "%+.1f", v), "%")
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
                SensorType.GEAR ->
                    Pair(if (v.roundToInt() in 1..8) "D${v.roundToInt()}" else "N", "")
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