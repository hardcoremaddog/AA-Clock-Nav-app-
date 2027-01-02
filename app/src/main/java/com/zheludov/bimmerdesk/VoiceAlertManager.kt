// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Cooldown-protected TTS voice alerts for warm-up readiness, overheat,
 * overboost, and Dragy finish times over the car's speakers.
 */
object VoiceAlertManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ready = false

    private var warmupAnnounced = false
    private var lastOilAlertMs = 0L
    private var lastCoolantAlertMs = 0L
    private var lastAtfAlertMs = 0L
    private var lastBoostAlertMs = 0L

    private fun ensureTts(ctx: Context) {
        if (tts != null) return
        val appCtx = ctx.applicationContext
        mainHandler.post {
            if (tts != null) return@post
            tts = TextToSpeech(appCtx) { status ->
                ready = (status == TextToSpeech.SUCCESS)
                if (ready) {
                    applyLang(appCtx)
                }
            }
        }
    }

    private fun applyLang(ctx: Context) {
        val locale = if (Prefs.getLang(ctx) == AppLang.EN) Locale.US else Locale("ru", "RU")
        try {
            tts?.language = locale
        } catch (_: Exception) {}
    }

    fun speak(ctx: Context, ru: String, en: String) {
        if (!Prefs.isVoiceAlertsEnabled(ctx)) return
        ensureTts(ctx)
        val text = S.t(ctx, ru, en)
        mainHandler.post {
            if (!ready) return@post
            applyLang(ctx)
            try {
                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "bimmerdesk_${System.currentTimeMillis()}")
            } catch (_: Exception) {}
        }
    }

    fun announceDragResult(ctx: Context, label: String, ms: Long, isNewBest: Boolean) {
        val secStr = String.format(Locale.US, "%.2f", ms / 1000.0)
        val ruPrefix = if (isNewBest) "Новый рекорд! " else ""
        val enPrefix = if (isNewBest) "New record! " else ""
        val ruLabel = if (label == "0-100") "Ноль сто" else "Сто двести"
        val enLabel = if (label == "0-100") "Zero to hundred" else "Hundred to two hundred"
        speak(ctx, "$ruPrefix$ruLabel: $secStr секунды", "$enPrefix$enLabel: $secStr seconds")
    }

    fun checkTelemetry(ctx: Context) {
        if (!Prefs.isVoiceAlertsEnabled(ctx)) return
        if (ObdManager.state != ObdManager.State.CONNECTED) {
            warmupAnnounced = false
            return
        }
        val now = System.currentTimeMillis()
        val coolant = ObdManager.getValue(SensorType.COOLANT.id)
        val oil = ObdManager.getValue(SensorType.OIL.id)
        val atf = ObdManager.getValue(SensorType.ATF.id)
        val boost = ObdManager.getValue(SensorType.BOOST.id)

        if (!warmupAnnounced && coolant != null && oil != null && coolant >= 80.0 && oil >= 80.0) {
            warmupAnnounced = true
            speak(ctx, "Двигатель прогрет, можно наваливать", "Engine warmed up, ready to push")
        }
        if (oil != null && oil >= 115.0 && now - lastOilAlertMs > 60_000L) {
            lastOilAlertMs = now
            speak(ctx, "Внимание, масло ${oil.toInt()} градусов", "Warning, oil temperature ${oil.toInt()} degrees")
        }
        if (coolant != null && coolant >= 108.0 && now - lastCoolantAlertMs > 60_000L) {
            lastCoolantAlertMs = now
            speak(ctx, "Внимание, перегрев антифриза ${coolant.toInt()} градусов", "Warning, coolant ${coolant.toInt()} degrees")
        }
        if (atf != null && atf >= 110.0 && now - lastAtfAlertMs > 60_000L) {
            lastAtfAlertMs = now
            speak(ctx, "Внимание, коробка ${atf.toInt()} градусов", "Warning, gearbox ${atf.toInt()} degrees")
        }
        if (boost != null && boost > ObdManager.boostAlertBar && now - lastBoostAlertMs > 15_000L) {
            lastBoostAlertMs = now
            speak(ctx, "Передув!", "Overboost!")
        }
    }
}
