// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class AppLang(val code: String, val nativeName: String) {
    RU("ru", "Русский"),
    EN("en", "English")
}

enum class CarProfile(
    val id: String,
    val defaultAtfEcu: String,
    val defaultAtfPid: String,
    val defaultAtfScale: Double,
    val defaultAtfOffset: Double,
    val defaultCabinEcu: String,
    val defaultCabinPid: String,
    val defaultCabinScale: Double,
    val defaultCabinOffset: Double,
    val supportsBmwUds: Boolean
) {
    E_SERIES("e_series", "18", "221940", 1.0, -48.0, "78", "22D95C", 1.0, 0.0, true),
    F_SERIES("f_series", "18", "22DA12", 1.0, -48.0, "78", "22D95C", 1.0, 0.0, true),
    G_SERIES("g_series", "18", "22DA12", 1.0, -48.0, "78", "22D95C", 1.0, 0.0, true),
    GENERIC_OBD("generic", "", "", 1.0, 0.0, "", "", 1.0, 0.0, false)
}

enum class SensorType(
    val id: String,
    val isTemp: Boolean,
    val isEngineThermal: Boolean, // Плавный градиент: <60 синий -> 60..110 амбер -> >110 красный
    val isFast: Boolean
) {
    COOLANT("coolant", true, true, false),
    OIL("oil", true, true, false),
    ATF("atf", true, true, false),
    CABIN("cabin", true, false, false),
    INTAKE("intake", true, false, false),
    AMBIENT("ambient", true, false, false),
    CATALYST("catalyst", true, false, false),
    BOOST("boost", false, false, true),
    FUEL_REM("fuel_rem", false, false, false),
    FUEL_FREE("fuel_free", false, false, false),
    FUEL_INST("fuel_inst", false, false, true),
    FUEL_TRIP("fuel_trip", false, false, true),
    FUEL_AVG("fuel_avg", false, false, true),
    RPM("rpm", false, false, true),
    SPEED("speed", false, false, true),
    LOAD("load", false, false, true),
    THROTTLE("throttle", false, false, true),
    TORQUE_PCT("torque_pct", false, false, true),
    TIMING("timing", false, false, true),
    FUEL_RAIL("fuel_rail", false, false, true),
    AFR("afr", false, false, true),
    MAF("maf", false, false, true),
    BARO("baro", false, false, false),
    VOLTAGE("voltage", false, false, false),
    STFT("stft", false, false, true),
    LTFT("ltft", false, false, false),
    PEDAL("pedal", false, false, true),
    ABS_LOAD("abs_load", false, false, true),
    EGT("egt", true, false, false),
    GEAR("gear", false, false, true);

    companion object {
        fun byId(id: String): SensorType? = values().firstOrNull { it.id == id }
    }
}

data class CustomSensor(
    val id: String,
    val name: String,
    val unit: String,
    val ecu: String,       // Пусто = стандартный OBD-II; 2 символа hex (напр. "78", "18", "60") = BMW UDS 6F1
    val pid: String,       // Например "0105" или "22D95C"
    val byteCount: Int,    // 1 или 2 байта
    val scale: Double,
    val offset: Double,
    val minVal: Double,
    val maxVal: Double
)

enum class PhoneOrientation(val id: String) { AUTO("auto"), LANDSCAPE("landscape"), PORTRAIT("portrait") }

enum class DashStyle(val id: String) {
    STANDARD("standard"),
    MINIMAL("minimal"),
    CONTRAST("contrast")
}

enum class DashMode(val id: String) {
    TELEMETRY("telemetry"),
    LOUNGE("lounge"),
    SPORT_DRAG("sport_drag"),
    DYNO("dyno"),
    VIDEO("video")
}

enum class BackdropStyle { TRICOLOR, AMBER_GLOW, BLUE_GLOW, NONE }

enum class DashTheme(
    val id: String,
    val bg: Int,
    val cardGlass: Int,
    val border: Int,
    val text: Int,
    val sub: Int,
    val accent: Int,
    val backdrop: BackdropStyle,
    val strictDigits: Boolean
) {
    TRICOLOR(
        "tricolor",
        0xFF000000.toInt(), 0xC40B0F17.toInt(), 0x36FFFFFF.toInt(),
        0xFFFFFFFF.toInt(), 0xFF9AA5B8.toInt(), 0xFF00A8E8.toInt(),
        BackdropStyle.TRICOLOR, false
    ),
    STRICT_BW(
        "strict_bw",
        0xFF000000.toInt(), 0xEB0B0B0B.toInt(), 0x33FFFFFF.toInt(),
        0xFFFFFFFF.toInt(), 0xFF8E8E93.toInt(), 0xFFFFFFFF.toInt(),
        BackdropStyle.NONE, true
    ),
    AMBER(
        "amber",
        0xFF000000.toInt(), 0xD2130A04.toInt(), 0x4DFF8A2B.toInt(),
        0xFFFF7A14.toInt(), 0xFFC4783C.toInt(), 0xFFFF9838.toInt(),
        BackdropStyle.AMBER_GLOW, true
    ),
    SPORT_BLUE(
        "sport_blue",
        0xFF000000.toInt(), 0xCA09101C.toInt(), 0x4038BDF8.toInt(),
        0xFFFFFFFF.toInt(), 0xFF8EA5C6.toInt(), 0xFF00A8FF.toInt(),
        BackdropStyle.BLUE_GLOW, false
    )
}

object Prefs {
    private const val NAME = "bimmerdesk_prefs"

    private val defaultTop3 = listOf("coolant", "oil", "boost", "atf")
    private val defaultTop4 = listOf("coolant", "oil", "atf", "boost")
    private val defaultBottom = listOf("intake", "ambient", "fuel_rem", "fuel_trip")
    private val defaultCoolwalk = listOf("coolant", "oil", "atf", "boost", "intake", "ambient", "cabin", "fuel_rem")

    private val listeners = mutableSetOf<() -> Unit>()

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    fun notifyChanged() {
        synchronized(listeners) { listeners.toList() }.forEach { it.invoke() }
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    // Первый запуск и язык
    fun isSetupCompleted(ctx: Context): Boolean = sp(ctx).getBoolean("setup_done", false)
    fun setSetupCompleted(ctx: Context, done: Boolean) {
        sp(ctx).edit().putBoolean("setup_done", done).apply()
        notifyChanged()
    }

    fun getLang(ctx: Context): AppLang {
        val code = sp(ctx).getString("lang", "ru") ?: "ru"
        return AppLang.values().firstOrNull { it.code == code } ?: AppLang.RU
    }

    fun setLang(ctx: Context, lang: AppLang) {
        sp(ctx).edit().putString("lang", lang.code).apply()
        notifyChanged()
    }

    // Профиль кузова
    fun getCarProfile(ctx: Context): CarProfile {
        val id = sp(ctx).getString("car_profile", CarProfile.F_SERIES.id) ?: CarProfile.F_SERIES.id
        return CarProfile.values().firstOrNull { it.id == id } ?: CarProfile.F_SERIES
    }

    fun setCarProfile(ctx: Context, profile: CarProfile, applyPresetPids: Boolean = true) {
        val ed = sp(ctx).edit().putString("car_profile", profile.id)
        if (applyPresetPids) {
            ed.putString("atf_pid", profile.defaultAtfPid)
            ed.putFloat("atf_offset", profile.defaultAtfOffset.toFloat())
            ed.putString("cabin_pid", profile.defaultCabinPid)
            ed.putFloat("cabin_scale", profile.defaultCabinScale.toFloat())
            ed.putFloat("cabin_offset", profile.defaultCabinOffset.toFloat())
        }
        ed.apply()
        notifyChanged()
    }

    // Тема и сетка
    fun getTheme(ctx: Context): DashTheme {
        val idx = sp(ctx).getInt("theme_v1", 0)
        return DashTheme.values().getOrElse(idx) { DashTheme.TRICOLOR }
    }

    fun setTheme(ctx: Context, theme: DashTheme) {
        sp(ctx).edit().putInt("theme_v1", theme.ordinal).apply()
        notifyChanged()
    }

    fun getStyle(ctx: Context): DashStyle {
        val id = sp(ctx).getString("dash_style_v1", DashStyle.STANDARD.id) ?: DashStyle.STANDARD.id
        return DashStyle.values().firstOrNull { it.id == id } ?: DashStyle.STANDARD
    }

    fun setStyle(ctx: Context, style: DashStyle) {
        sp(ctx).edit().putString("dash_style_v1", style.id).apply()
        notifyChanged()
    }

    fun getGridCount(ctx: Context): Int = sp(ctx).getInt("grid_count", 3).coerceIn(3, 4)

    fun setGridCount(ctx: Context, count: Int) {
        sp(ctx).edit().putInt("grid_count", count.coerceIn(3, 4)).apply()
        notifyChanged()
    }

    // 4, 6 или 8 плиток в малом окне Coolwalk
    fun getCoolwalkCount(ctx: Context): Int {
        val v = sp(ctx).getInt("coolwalk_count", 6)
        return if (v in listOf(4, 6, 8)) v else 6
    }

    fun setCoolwalkCount(ctx: Context, count: Int) {
        val c = if (count in listOf(4, 6, 8)) count else 6
        sp(ctx).edit().putInt("coolwalk_count", c).apply()
        notifyChanged()
    }

    // Слоты хранят строковые ID (встроенные SensorType.id или кастомные custom_*)
    fun getTopSlotIds(ctx: Context): List<String> {
        val count = getGridCount(ctx)
        val defaults = if (count == 4) defaultTop4 else defaultTop3
        val key = if (count == 4) "top_slots_4" else "top_slots_3"
        val raw = sp(ctx).getString(key, null) ?: return defaults
        val ids = raw.split(",")
        return List(4) { idx -> ids.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: defaults[idx] }
    }

    fun setTopSlotId(ctx: Context, slotIdx: Int, sensorId: String) {
        if (slotIdx !in 0..3) return
        val count = getGridCount(ctx)
        val key = if (count == 4) "top_slots_4" else "top_slots_3"
        val list = getTopSlotIds(ctx).toMutableList()
        list[slotIdx] = sensorId
        sp(ctx).edit().putString(key, list.joinToString(",")).apply()
        notifyChanged()
    }

    fun getBottomSlotIds(ctx: Context): List<String> {
        val raw = sp(ctx).getString("bottom_slots", null) ?: return defaultBottom
        val ids = raw.split(",")
        return List(4) { idx -> ids.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: defaultBottom[idx] }
    }

    fun setBottomSlotId(ctx: Context, slotIdx: Int, sensorId: String) {
        if (slotIdx !in 0..3) return
        val list = getBottomSlotIds(ctx).toMutableList()
        list[slotIdx] = sensorId
        sp(ctx).edit().putString("bottom_slots", list.joinToString(",")).apply()
        notifyChanged()
    }

    fun getActiveFullscreenSlotIds(ctx: Context): List<String> {
        val n = getGridCount(ctx)
        return (getTopSlotIds(ctx).take(n) + getBottomSlotIds(ctx).take(n)).distinct()
    }

    fun getCoolwalkSlotIds(ctx: Context): List<String> {
        val target = getCoolwalkCount(ctx)
        val combined = LinkedHashSet<String>()
        combined.addAll(getTopSlotIds(ctx).take(getGridCount(ctx)))
        combined.addAll(getBottomSlotIds(ctx).take(getGridCount(ctx)))
        combined.addAll(defaultCoolwalk)
        return combined.take(target)
    }

    // Пользовательские датчики (Custom PID / UDS)
    fun getCustomSensors(ctx: Context): List<CustomSensor> {
        val raw = sp(ctx).getString("custom_sensors_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<CustomSensor>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    CustomSensor(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        unit = o.optString("unit", ""),
                        ecu = o.optString("ecu", ""),
                        pid = o.getString("pid"),
                        byteCount = o.optInt("bytes", 1).coerceIn(1, 2),
                        scale = o.optDouble("scale", 1.0),
                        offset = o.optDouble("offset", 0.0),
                        minVal = o.optDouble("min", 0.0),
                        maxVal = o.optDouble("max", 100.0)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomSensors(ctx: Context, list: List<CustomSensor>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("unit", s.unit)
                put("ecu", s.ecu)
                put("pid", s.pid)
                put("bytes", s.byteCount)
                put("scale", s.scale)
                put("offset", s.offset)
                put("min", s.minVal)
                put("max", s.maxVal)
            })
        }
        sp(ctx).edit().putString("custom_sensors_json", arr.toString()).apply()
        notifyChanged()
    }

    fun addCustomSensor(ctx: Context, sensor: CustomSensor) {
        val cur = getCustomSensors(ctx).filterNot { it.id == sensor.id } + sensor
        saveCustomSensors(ctx, cur)
    }

    fun removeCustomSensor(ctx: Context, id: String) {
        saveCustomSensors(ctx, getCustomSensors(ctx).filterNot { it.id == id })
    }

    fun findCustomSensor(ctx: Context, id: String): CustomSensor? =
        getCustomSensors(ctx).firstOrNull { it.id == id }

    // Автозапоминание реальных медиа-приложений (включая Record UP)
    fun getRememberedMediaApps(ctx: Context): List<Pair<String, String>> {
        val raw = sp(ctx).getString("seen_media_apps", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val res = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                res.add(o.getString("pkg") to o.getString("name"))
            }
            res
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun rememberMediaApp(ctx: Context, pkg: String, name: String) {
        if (pkg.isBlank() || pkg == ctx.packageName) return
        val cur = getRememberedMediaApps(ctx).filterNot { it.first == pkg }.toMutableList()
        cur.add(0, pkg to name.ifBlank { pkg })
        val trimmed = cur.take(12)
        val arr = JSONArray()
        trimmed.forEach { (p, n) ->
            arr.put(JSONObject().apply { put("pkg", p); put("name", n) })
        }
        sp(ctx).edit().putString("seen_media_apps", arr.toString()).apply()
    }

    // Bluetooth и флаги
    fun getAdapterAddress(ctx: Context): String = sp(ctx).getString("bt_addr", "") ?: ""
    fun getAdapterName(ctx: Context): String = sp(ctx).getString("bt_name", "") ?: ""
    fun setAdapter(ctx: Context, name: String, addr: String) {
        sp(ctx).edit().putString("bt_name", name).putString("bt_addr", addr).apply()
        notifyChanged()
    }

    fun isShowPlayer(ctx: Context): Boolean = sp(ctx).getBoolean("show_player", true)
    fun setShowPlayer(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("show_player", v).apply(); notifyChanged() }

    fun isPlayerFullscreenWithoutObd(ctx: Context): Boolean = sp(ctx).getBoolean("player_full_no_obd", true)
    fun setPlayerFullscreenWithoutObd(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("player_full_no_obd", v).apply(); notifyChanged() }

    fun isAutoConnect(ctx: Context): Boolean = sp(ctx).getBoolean("auto_connect", true)
    fun setAutoConnect(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("auto_connect", v).apply(); notifyChanged() }

    fun isTempColoring(ctx: Context): Boolean = sp(ctx).getBoolean("temp_coloring", true)
    fun setTempColoring(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("temp_coloring", v).apply(); notifyChanged() }

    fun isDemoMode(ctx: Context): Boolean = sp(ctx).getBoolean("demo_mode", false)
    fun setDemoMode(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("demo_mode", v).apply(); notifyChanged() }

    fun getSupportedSensors(ctx: Context): Set<String> {
        val raw = sp(ctx).getString("supported_sensors", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setSupportedSensors(ctx: Context, ids: Set<String>) {
        sp(ctx).edit().putString("supported_sensors", ids.joinToString(",")).apply()
        notifyChanged()
    }

    fun mergeSupportedSensors(ctx: Context, newIds: Set<String>) {
        if (newIds.isEmpty()) return
        val cur = getSupportedSensors(ctx)
        val merged = cur + newIds
        if (merged.size != cur.size) {
            setSupportedSensors(ctx, merged)
        }
    }

    fun getLastScannedAdapter(ctx: Context): String =
        sp(ctx).getString("last_car_adapter", "") ?: ""

    fun setLastScannedCar(ctx: Context, adapterName: String, ids: Set<String>) {
        sp(ctx).edit()
            .putString("supported_sensors", ids.joinToString(","))
            .putString("last_car_adapter", adapterName.trim())
            .putLong("last_car_scan_ts", System.currentTimeMillis())
            .apply()
        notifyChanged()
    }

    fun clearLastCarProfile(ctx: Context) {
        sp(ctx).edit()
            .remove("supported_sensors")
            .remove("last_car_adapter")
            .remove("last_car_scan_ts")
            .apply()
        notifyChanged()
    }

    // Ориентация дашборда на смартфоне
    fun getPhoneOrientation(ctx: Context): PhoneOrientation {
        val id = sp(ctx).getString("phone_orient", PhoneOrientation.AUTO.id) ?: PhoneOrientation.AUTO.id
        return PhoneOrientation.values().firstOrNull { it.id == id } ?: PhoneOrientation.AUTO
    }
    fun getPhoneFontScale(ctx: Context): Float =
        sp(ctx).getFloat("phone_font_scale", 1.0f).coerceIn(0.7f, 2.0f)

    fun setPhoneFontScale(ctx: Context, scale: Float) {
        val clamped = (kotlin.math.round(scale.coerceIn(0.7f, 2.0f) * 10f) / 10f)
        sp(ctx).edit().putFloat("phone_font_scale", clamped).apply()
        notifyChanged()
    }

    fun setPhoneOrientation(ctx: Context, orient: PhoneOrientation) {
        sp(ctx).edit().putString("phone_orient", orient.id).apply()
        notifyChanged()
    }

    // Максимальное значение шкалы наддува (bar, по умолчанию 1.5)
    fun getBoostMaxBar(ctx: Context): Double =
        sp(ctx).getFloat("boost_max_bar", 1.5f).toDouble().coerceIn(0.8, 3.0)
    fun setBoostMaxBar(ctx: Context, maxBar: Double) {
        val clamped = (kotlin.math.round(maxBar.coerceIn(0.8, 3.0) * 10.0) / 10.0)
        sp(ctx).edit().putFloat("boost_max_bar", clamped.toFloat()).apply()
        ObdManager.boostAlertBar = (clamped * 0.8).coerceAtLeast(0.6)
        notifyChanged()
    }

    fun getTankCapacity(ctx: Context): Double = sp(ctx).getFloat("tank_cap", 60f).toDouble()
    fun setTankCapacity(ctx: Context, liters: Double) {
        sp(ctx).edit().putFloat("tank_cap", liters.coerceIn(20.0, 150.0).toFloat()).apply()
        notifyChanged()
    }

    // АКПП (EGS)
    fun getAtfPid(ctx: Context): String = sp(ctx).getString("atf_pid", getCarProfile(ctx).defaultAtfPid) ?: "22DA12"
    fun setAtfPid(ctx: Context, pid: String) {
        sp(ctx).edit().putString("atf_pid", pid.uppercase().replace(Regex("[^0-9A-F]"), "")).apply()
        notifyChanged()
    }
    fun getAtfOffset(ctx: Context): Double = sp(ctx).getFloat("atf_offset", getCarProfile(ctx).defaultAtfOffset.toFloat()).toDouble()
    fun setAtfOffset(ctx: Context, off: Double) {
        sp(ctx).edit().putFloat("atf_offset", off.toFloat()).apply()
        notifyChanged()
    }

    // Салон (IHKA)
    fun getCabinPid(ctx: Context): String = sp(ctx).getString("cabin_pid", getCarProfile(ctx).defaultCabinPid) ?: "22D95C"
    fun setCabinPid(ctx: Context, pid: String) {
        sp(ctx).edit().putString("cabin_pid", pid.uppercase().replace(Regex("[^0-9A-F]"), "")).apply()
        notifyChanged()
    }
    fun getCabinScale(ctx: Context): Double = sp(ctx).getFloat("cabin_scale", getCarProfile(ctx).defaultCabinScale.toFloat()).toDouble()
    fun setCabinScale(ctx: Context, sc: Double) {
        sp(ctx).edit().putFloat("cabin_scale", sc.coerceIn(0.001, 10.0).toFloat()).apply()
        notifyChanged()
    }
    fun getCabinOffset(ctx: Context): Double = sp(ctx).getFloat("cabin_offset", getCarProfile(ctx).defaultCabinOffset.toFloat()).toDouble()
    fun setCabinOffset(ctx: Context, off: Double) {
        sp(ctx).edit().putFloat("cabin_offset", off.toFloat()).apply()
        notifyChanged()
    }

    // Расход топлива
    fun getFuelCorrection(ctx: Context): Double = sp(ctx).getFloat("fuel_corr", 1.0f).toDouble()
    fun setFuelCorrection(ctx: Context, corr: Double) {
        sp(ctx).edit().putFloat("fuel_corr", corr.coerceIn(0.5, 1.5).toFloat()).apply()
        notifyChanged()
    }

    fun getTripFuelL(ctx: Context): Double = sp(ctx).getFloat("trip_fuel_l", 0f).toDouble()
    fun getTripDistKm(ctx: Context): Double = sp(ctx).getFloat("trip_dist_km", 0f).toDouble()
    fun getTripLastTs(ctx: Context): Long = sp(ctx).getLong("trip_last_ts", 0L)
    fun saveTripFuel(ctx: Context, fuelL: Double, distKm: Double, ts: Long) {
        sp(ctx).edit()
            .putFloat("trip_fuel_l", fuelL.toFloat())
            .putFloat("trip_dist_km", distKm.toFloat())
            .putLong("trip_last_ts", ts)
            .apply()
    }

    fun getTotalFuelL(ctx: Context): Double = sp(ctx).getFloat("total_fuel_l", 0f).toDouble()
    fun getTotalDistKm(ctx: Context): Double = sp(ctx).getFloat("total_dist_km", 0f).toDouble()
    fun saveTotalFuel(ctx: Context, fuelL: Double, distKm: Double) {
        sp(ctx).edit()
            .putFloat("total_fuel_l", fuelL.toFloat())
            .putFloat("total_dist_km", distKm.toFloat())
            .apply()
    }

    // Погода
    fun getCity(ctx: Context): String = sp(ctx).getString("weather_city", "Москва") ?: "Москва"
    fun setCity(ctx: Context, city: String) {
        val clean = city.trim().ifEmpty { "Москва" }
        val old = getCity(ctx)
        val ed = sp(ctx).edit().putString("weather_city", clean)
        if (!clean.equals(old, ignoreCase = true)) {
            ed.remove("lat").remove("lon")
        }
        ed.apply()
    }

    fun getYandexKey(ctx: Context): String = sp(ctx).getString("yandex_key", "") ?: ""
    fun setYandexKey(ctx: Context, key: String) = sp(ctx).edit().putString("yandex_key", key.trim()).apply()

    fun getCachedCoords(ctx: Context): Pair<Double, Double>? {
        val p = sp(ctx)
        if (!p.contains("lat") || !p.contains("lon")) return null
        return Pair(p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble())
    }

    fun setCachedCoords(ctx: Context, lat: Double, lon: Double) {
        sp(ctx).edit().putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).apply()
    }

    // === Experimental: Режимы экрана, пресеты, видео/IPTV, спорт/драг ===

    fun getDashMode(ctx: Context): DashMode {
        val raw = sp(ctx).getString("dash_mode", DashMode.TELEMETRY.id) ?: DashMode.TELEMETRY.id
        val id = if (raw == "iptv") DashMode.VIDEO.id else raw
        return DashMode.values().firstOrNull { it.id == id } ?: DashMode.TELEMETRY
    }

    fun setDashMode(ctx: Context, mode: DashMode) {
        val prev = getDashMode(ctx)
        sp(ctx).edit().putString("dash_mode", mode.id).apply()
        if (prev == DashMode.VIDEO && mode != DashMode.VIDEO) {
            VideoEngine.stop()
        }
        notifyChanged()
    }

    fun cycleNextDashMode(ctx: Context): DashMode {
        val all = DashMode.values()
        val cur = getDashMode(ctx)
        var idx = (all.indexOf(cur) + 1) % all.size
        if (!ObdManager.isActiveOrDemo(ctx) && cur == DashMode.TELEMETRY && all[idx] == DashMode.LOUNGE) {
            idx = (idx + 1) % all.size
        }
        val next = all[idx]
        setDashMode(ctx, next)
        return next
    }

    fun isVideoHudEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("video_hud_enabled", true)
    fun setVideoHudEnabled(ctx: Context, v: Boolean) {
        sp(ctx).edit().putBoolean("video_hud_enabled", v).apply()
        notifyChanged()
    }

    fun isVideoFillMode(ctx: Context): Boolean = sp(ctx).getBoolean("video_fill_mode", false)
    fun setVideoFillMode(ctx: Context, v: Boolean) {
        sp(ctx).edit().putBoolean("video_fill_mode", v).apply()
        notifyChanged()
    }

    fun getPreferredYtQuality(ctx: Context): Int = sp(ctx).getInt("yt_preferred_quality", 0)
    fun setPreferredYtQuality(ctx: Context, height: Int) {
        sp(ctx).edit().putInt("yt_preferred_quality", height.coerceAtLeast(0)).apply()
        notifyChanged()
    }

    fun getActiveIptvPlaylist(ctx: Context): String = sp(ctx).getString("iptv_active_playlist", "") ?: ""
    fun setActiveIptvPlaylist(ctx: Context, name: String) {
        sp(ctx).edit().putString("iptv_active_playlist", name.trim()).apply()
        notifyChanged()
    }

    fun getFavoriteIptvUrls(ctx: Context): Set<String> {
        val raw = sp(ctx).getString("iptv_favorites_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "")
                    if (u.isNotBlank()) add(u)
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun isFavoriteIptv(ctx: Context, url: String): Boolean = url.isNotBlank() && url in getFavoriteIptvUrls(ctx)

    fun toggleFavoriteIptv(ctx: Context, url: String): Boolean {
        val clean = url.trim()
        if (clean.isBlank()) return false
        val set = getFavoriteIptvUrls(ctx).toMutableSet()
        val added = if (clean in set) {
            set.remove(clean)
            false
        } else {
            set.add(clean)
            true
        }
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        sp(ctx).edit().putString("iptv_favorites_json", arr.toString()).apply()
        notifyChanged()
        return added
    }

    fun getRecentIptvUrls(ctx: Context): List<String> {
        val raw = sp(ctx).getString("iptv_recent_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "")
                    if (u.isNotBlank()) add(u)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addRecentIptv(ctx: Context, url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        val updated = (listOf(clean) + getRecentIptvUrls(ctx).filterNot { it == clean }).take(10)
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        sp(ctx).edit().putString("iptv_recent_json", arr.toString()).apply()
    }

    fun getShiftLightRpm(ctx: Context): Int = sp(ctx).getInt("shift_light_rpm", 6200).coerceIn(4500, 7500)
    fun setShiftLightRpm(ctx: Context, rpm: Int) {
        sp(ctx).edit().putInt("shift_light_rpm", rpm.coerceIn(4500, 7500)).apply()
        notifyChanged()
    }

    fun isVoiceAlertsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("voice_alerts_enabled", false)
    fun setVoiceAlertsEnabled(ctx: Context, v: Boolean) {
        sp(ctx).edit().putBoolean("voice_alerts_enabled", v).apply()
        notifyChanged()
    }

    fun getIptvPlaylistUrls(ctx: Context): List<Pair<String, String>> {
        val raw = sp(ctx).getString("iptv_playlists_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "IPTV")
                    val url = o.optString("url", "")
                    if (url.isNotBlank()) add(name to url)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setIptvPlaylistUrls(ctx: Context, list: List<Pair<String, String>>) {
        val arr = JSONArray()
        list.forEach { (name, url) ->
            arr.put(JSONObject().put("name", name.trim()).put("url", url.trim()))
        }
        sp(ctx).edit().putString("iptv_playlists_json", arr.toString()).apply()
        notifyChanged()
    }

    fun getLastIptvUrl(ctx: Context): String = sp(ctx).getString("last_iptv_url", "") ?: ""
    fun setLastIptvUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString("last_iptv_url", url.trim()).apply()
    }

    fun getVideoHistory(ctx: Context): List<Pair<String, String>> {
        val raw = sp(ctx).getString("video_history_json", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title", "Video")
                    val url = o.optString("url", "")
                    if (url.isNotBlank()) add(title to url)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addVideoHistory(ctx: Context, title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        val cur = getVideoHistory(ctx).filterNot { it.second == cleanUrl }
        val updated = (listOf(title.trim().ifBlank { cleanUrl } to cleanUrl) + cur).take(20)
        val arr = JSONArray()
        updated.forEach { (t, u) -> arr.put(JSONObject().put("title", t).put("url", u)) }
        sp(ctx).edit().putString("video_history_json", arr.toString()).apply()
        notifyChanged()
    }

    fun getDragBest0100Ms(ctx: Context): Long = sp(ctx).getLong("drag_best_0_100_ms", 0L)
    fun setDragBest0100Ms(ctx: Context, ms: Long) {
        sp(ctx).edit().putLong("drag_best_0_100_ms", ms.coerceAtLeast(0L)).apply()
        notifyChanged()
    }

    fun getDragBest100200Ms(ctx: Context): Long = sp(ctx).getLong("drag_best_100_200_ms", 0L)
    fun setDragBest100200Ms(ctx: Context, ms: Long) {
        sp(ctx).edit().putLong("drag_best_100_200_ms", ms.coerceAtLeast(0L)).apply()
        notifyChanged()
    }

    fun resetDragBests(ctx: Context) {
        sp(ctx).edit().remove("drag_best_0_100_ms").remove("drag_best_100_200_ms").apply()
        notifyChanged()
    }
}