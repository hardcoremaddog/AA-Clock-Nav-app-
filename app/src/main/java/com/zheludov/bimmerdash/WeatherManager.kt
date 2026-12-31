// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdash

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

enum class WeatherKind { CLEAR, CLOUDY, FOG, RAIN, SNOW, THUNDER }

data class HourlyPoint(
    val hourLabel: String,
    val tempC: Int,
    val kind: WeatherKind
)

data class WeatherData(
    val tempC: Int,
    val feelsLikeC: Int,
    val kind: WeatherKind,
    val windMs: Int,
    val humidity: Int,
    val pressureMm: Int,
    val hourly: List<HourlyPoint>,
    val source: String,
    val updatedAt: Long
)

object WeatherManager {
    @Volatile var current: WeatherData? = null
    @Volatile var lastError: String = ""
    private val executor = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    private fun notifyAllListeners() {
        synchronized(listeners) { listeners.toList() }.forEach { it.invoke() }
    }

    fun refreshIfNeeded(ctx: Context, force: Boolean = false) {
        val c = current
        if (!force && c != null && System.currentTimeMillis() - c.updatedAt < 25 * 60_000L) return
        val appCtx = ctx.applicationContext
        executor.execute {
            try {
                val coords = resolveCoords(appCtx) ?: return@execute
                val yandexKey = Prefs.getYandexKey(appCtx)
                var data: WeatherData? = null
                if (yandexKey.isNotBlank()) {
                    data = fetchYandex(coords.first, coords.second, yandexKey)
                }
                if (data == null) {
                    data = fetchOpenMeteo(coords.first, coords.second)
                }
                if (data != null) {
                    current = data
                    lastError = ""
                    notifyAllListeners()
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
                notifyAllListeners()
            }
        }
    }

    private fun resolveCoords(ctx: Context): Pair<Double, Double>? {
        Prefs.getCachedCoords(ctx)?.let { return it }
        val city = URLEncoder.encode(Prefs.getCity(ctx), "UTF-8")
        val json = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$city&count=1&language=ru&format=json")
            ?: return Pair(55.7558, 37.6173)
        val arr = JSONObject(json).optJSONArray("results") ?: return Pair(55.7558, 37.6173)
        if (arr.length() == 0) return Pair(55.7558, 37.6173)
        val obj = arr.getJSONObject(0)
        val lat = obj.getDouble("latitude")
        val lon = obj.getDouble("longitude")
        Prefs.setCachedCoords(ctx, lat, lon)
        return Pair(lat, lon)
    }

    private fun fetchYandex(lat: Double, lon: Double, key: String): WeatherData? {
        return try {
            val json = httpGet(
                "https://api.weather.yandex.ru/v2/forecast?lat=$lat&lon=$lon&lang=ru_RU&limit=1&hours=true",
                mapOf("X-Yandex-API-Key" to key)
            ) ?: return null
            val root = JSONObject(json)
            val fact = root.getJSONObject("fact")
            val temp = fact.getInt("temp")
            val feels = fact.optInt("feels_like", temp)
            val cond = fact.optString("condition", "")
            val wind = fact.optDouble("wind_speed", 0.0).roundToInt()
            val hum = fact.optInt("humidity", 0)
            val press = fact.optInt("pressure_mm", 750)

            val hourlyList = mutableListOf<HourlyPoint>()
            val nowHour = SimpleDateFormat("HH", Locale.US).format(Date()).toIntOrNull() ?: 0
            val forecasts = root.optJSONArray("forecasts")
            if (forecasts != null && forecasts.length() > 0) {
                val hours = forecasts.getJSONObject(0).optJSONArray("hours")
                if (hours != null) {
                    val targets = listOf(3, 6, 9, 12).map { (nowHour + it) % 24 }
                    for (tHour in targets) {
                        for (i in 0 until hours.length()) {
                            val hObj = hours.getJSONObject(i)
                            if (hObj.optString("hour").toIntOrNull() == tHour) {
                                hourlyList.add(
                                    HourlyPoint(
                                        String.format(Locale.US, "%02d:00", tHour),
                                        hObj.optInt("temp", temp),
                                        mapYandexCond(hObj.optString("condition", ""))
                                    )
                                )
                                break
                            }
                        }
                    }
                }
            }
            WeatherData(temp, feels, mapYandexCond(cond), wind, hum, press, hourlyList, "Yandex", System.currentTimeMillis())
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchOpenMeteo(lat: Double, lon: Double): WeatherData? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,surface_pressure" +
            "&hourly=temperature_2m,weather_code&wind_speed_unit=ms&forecast_days=2&timezone=auto"
        val json = httpGet(url) ?: return null
        val root = JSONObject(json)
        val cur = root.getJSONObject("current")
        val temp = cur.getDouble("temperature_2m").roundToInt()
        val feels = cur.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
        val code = cur.optInt("weather_code", 0)
        val wind = cur.optDouble("wind_speed_10m", 0.0).roundToInt()
        val hum = cur.optInt("relative_humidity_2m", 0)
        val pressMm = (cur.optDouble("surface_pressure", 1013.0) * 0.75006).roundToInt()
        val curTimeStr = cur.optString("time", "")

        val hourlyList = mutableListOf<HourlyPoint>()
        val hourlyObj = root.optJSONObject("hourly")
        if (hourlyObj != null) {
            val times = hourlyObj.optJSONArray("time")
            val temps = hourlyObj.optJSONArray("temperature_2m")
            val codes = hourlyObj.optJSONArray("weather_code")
            if (times != null && temps != null && codes != null) {
                var startIdx = 0
                val prefix = curTimeStr.take(13)
                for (i in 0 until times.length()) {
                    if (times.getString(i).startsWith(prefix)) {
                        startIdx = i
                        break
                    }
                }
                for (step in listOf(3, 6, 9, 12)) {
                    val idx = startIdx + step
                    if (idx < times.length()) {
                        val tStr = times.getString(idx)
                        val hh = tStr.substringAfter("T", "00:00").take(5)
                        val hTemp = temps.getDouble(idx).roundToInt()
                        hourlyList.add(HourlyPoint(hh, hTemp, mapWmoCode(codes.getInt(idx))))
                    }
                }
            }
        }
        return WeatherData(temp, feels, mapWmoCode(code), wind, hum, pressMm, hourlyList, "Open-Meteo", System.currentTimeMillis())
    }

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 6000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun mapYandexCond(c: String): WeatherKind = when {
        c.contains("thunder") -> WeatherKind.THUNDER
        c.contains("snow") || c.contains("hail") -> WeatherKind.SNOW
        c.contains("rain") || c.contains("drizzle") || c.contains("showers") -> WeatherKind.RAIN
        c == "clear" -> WeatherKind.CLEAR
        else -> WeatherKind.CLOUDY
    }

    private fun mapWmoCode(code: Int): WeatherKind = when (code) {
        0 -> WeatherKind.CLEAR
        1, 2, 3 -> WeatherKind.CLOUDY
        45, 48 -> WeatherKind.FOG
        in 51..67, in 80..82 -> WeatherKind.RAIN
        in 71..77, 85, 86 -> WeatherKind.SNOW
        in 95..99 -> WeatherKind.THUNDER
        else -> WeatherKind.CLOUDY
    }
}