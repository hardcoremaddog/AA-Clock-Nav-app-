// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.content.Context

object S {
    private fun isEn(ctx: Context): Boolean = Prefs.getLang(ctx) == AppLang.EN

    fun t(ctx: Context, ru: String, en: String): String = if (isEn(ctx)) en else ru

    fun themeTitle(ctx: Context, theme: DashTheme): String = when (theme) {
        DashTheme.TRICOLOR -> t(ctx, "Триколор", "Motorsport")
        DashTheme.STRICT_BW -> t(ctx, "Строгий Ч/Б", "Monochrome")
        DashTheme.AMBER -> t(ctx, "Амбер", "Classic Amber")
        DashTheme.SPORT_BLUE -> t(ctx, "Спорт Синий", "Sport Blue")
    }

    fun styleTitle(ctx: Context, style: DashStyle): String = when (style) {
        DashStyle.STANDARD -> t(ctx, "Стандартный", "Standard")
        DashStyle.MINIMAL -> t(ctx, "Минимализм", "Minimalism")
        DashStyle.CONTRAST -> t(ctx, "Контрастный", "Contrast")
    }

    fun modeTitle(ctx: Context, mode: DashMode): String = when (mode) {
        DashMode.TELEMETRY -> t(ctx, "Телеметрия", "Telemetry")
        DashMode.LOUNGE -> t(ctx, "Лаунж (часы)", "Lounge (Clock)")
        DashMode.SPORT_DRAG -> t(ctx, "Спорт / Драг", "Sport / Drag")
        DashMode.IPTV -> t(ctx, "IPTV / ТВ", "IPTV / Live TV")
        DashMode.VIDEO -> t(ctx, "Видео / YouTube", "Video / YouTube")
    }

    fun presetTitle(ctx: Context, preset: DashPreset): String = when (preset) {
        DashPreset.CITY -> t(ctx, "Город", "City")
        DashPreset.HIGHWAY -> t(ctx, "Трасса / Ночь", "Highway / Night")
        DashPreset.ATTACK -> t(ctx, "Наваливаем (Stage 2)", "Attack (Stage 2)")
        DashPreset.CINEMA -> t(ctx, "Парковка / Кино", "Parked / Cinema")
    }

    fun presetSubtitle(ctx: Context, preset: DashPreset): String = when (preset) {
        DashPreset.CITY -> t(ctx, "Контрастный 3×3: ОЖ, Масло, Наддув + плеер", "Contrast 3×3: Coolant, Oil, Boost + player")
        DashPreset.HIGHWAY -> t(ctx, "Лаунж: крупные часы, дата и погода", "Lounge: crisp clock, date & weather")
        DashPreset.ATTACK -> t(ctx, "Спорт / Драг: Shift-Light, передача и 0–100", "Sport / Drag: Shift-Light, gear & 0–100")
        DashPreset.CINEMA -> t(ctx, "IPTV / Видео с мини-HUD температур", "IPTV / Video with mini thermal HUD")
    }

    fun profileTitle(ctx: Context, profile: CarProfile): String = when (profile) {
        CarProfile.F_SERIES -> t(ctx, "BMW F-серия", "BMW F-Series")
        CarProfile.G_SERIES -> t(ctx, "BMW G-серия", "BMW G-Series")
        CarProfile.E_SERIES -> t(ctx, "BMW E-серия", "BMW E-Series")
        CarProfile.GENERIC_OBD -> t(ctx, "Универсальный OBD-II", "Generic OBD-II")
    }

    fun profileSubtitle(ctx: Context, profile: CarProfile): String = when (profile) {
        CarProfile.F_SERIES -> t(ctx, "Стандарт OBD-II + блоки UDS (EGS / IHKA)", "Standard OBD-II + UDS modules (EGS / IHKA)")
        CarProfile.G_SERIES -> t(ctx, "Стандарт OBD-II + расширенные UDS", "Standard OBD-II + extended UDS")
        CarProfile.E_SERIES -> t(ctx, "Стандарт OBD-II + ранняя адресация UDS", "Standard OBD-II + legacy UDS")
        CarProfile.GENERIC_OBD -> t(ctx, "Только стандартные PID OBD-II", "Standard OBD-II PIDs only")
    }

    // Короткие названия на плитках и шкалах
    fun sensorShort(ctx: Context, type: SensorType): String = when (type) {
        SensorType.COOLANT -> t(ctx, "ОЖ", "Coolant")
        SensorType.OIL -> t(ctx, "Масло", "Oil")
        SensorType.ATF -> t(ctx, "АКПП", "Trans")
        SensorType.CABIN -> t(ctx, "В салоне", "Cabin")
        SensorType.INTAKE -> t(ctx, "На впуске", "Intake")
        SensorType.AMBIENT -> t(ctx, "На улице", "Ambient")
        SensorType.CATALYST -> t(ctx, "Катализатор", "Catalyst")
        SensorType.BOOST -> t(ctx, "Наддув", "Boost")
        SensorType.FUEL_REM -> t(ctx, "Топливо", "Fuel")
        SensorType.FUEL_FREE -> t(ctx, "Свободно в баке", "Tank Free")
        SensorType.FUEL_INST -> t(ctx, "Мгн. расход", "Inst. Fuel")
        SensorType.FUEL_TRIP -> t(ctx, "Расход (поездка)", "Trip Fuel")
        SensorType.FUEL_AVG -> t(ctx, "Средний расход", "Avg. Fuel")
        SensorType.RPM -> t(ctx, "Обороты", "RPM")
        SensorType.SPEED -> t(ctx, "Скорость", "Speed")
        SensorType.LOAD -> t(ctx, "Нагрузка", "Load")
        SensorType.THROTTLE -> t(ctx, "Дроссель", "Throttle")
        SensorType.TORQUE_PCT -> t(ctx, "Момент", "Torque")
        SensorType.TIMING -> t(ctx, "УОЗ", "Timing")
        SensorType.FUEL_RAIL -> t(ctx, "ТНВД", "Fuel Rail")
        SensorType.AFR -> t(ctx, "Смесь AFR", "AFR")
        SensorType.MAF -> t(ctx, "Воздух MAF", "MAF")
        SensorType.BARO -> t(ctx, "Атм. давл.", "Baro")
        SensorType.VOLTAGE -> t(ctx, "АКБ", "Battery")
        SensorType.STFT -> t(ctx, "Корр. STFT", "STFT")
        SensorType.LTFT -> t(ctx, "Корр. LTFT", "LTFT")
        SensorType.PEDAL -> t(ctx, "Педаль газа", "Pedal")
        SensorType.ABS_LOAD -> t(ctx, "Абс. нагр.", "Abs Load")
        SensorType.EGT -> t(ctx, "Выхлоп EGT", "EGT")
        SensorType.GEAR -> t(ctx, "Передача", "Gear")
    }

    // Полные названия в списках выбора и настройках
    fun sensorFull(ctx: Context, type: SensorType): String = when (type) {
        SensorType.COOLANT -> t(ctx, "Температура охлаждающей жидкости", "Coolant Temperature")
        SensorType.OIL -> t(ctx, "Температура масла двигателя", "Engine Oil Temperature")
        SensorType.ATF -> t(ctx, "Температура масла АКПП", "Transmission Oil Temperature")
        SensorType.CABIN -> t(ctx, "Температура в салоне", "Cabin Temperature")
        SensorType.INTAKE -> t(ctx, "Температура воздуха на впуске", "Intake Air Temperature")
        SensorType.AMBIENT -> t(ctx, "Температура на улице", "Ambient Temperature")
        SensorType.CATALYST -> t(ctx, "Температура катализатора", "Catalyst Temperature")
        SensorType.BOOST -> t(ctx, "Давление наддува (bar)", "Boost Pressure (bar)")
        SensorType.FUEL_REM -> t(ctx, "Топливо (остаток в баке)", "Fuel Remaining")
        SensorType.FUEL_FREE -> t(ctx, "Свободное место в баке", "Tank Free Space")
        SensorType.FUEL_INST -> t(ctx, "Мгновенный расход топлива", "Instant Fuel Consumption")
        SensorType.FUEL_TRIP -> t(ctx, "Расход топлива (поездка)", "Trip Fuel Consumption")
        SensorType.FUEL_AVG -> t(ctx, "Средний расход топлива (общий)", "Average Fuel Consumption")
        SensorType.RPM -> t(ctx, "Обороты двигателя", "Engine RPM")
        SensorType.SPEED -> t(ctx, "Скорость автомобиля (OBD)", "Vehicle Speed (OBD)")
        SensorType.LOAD -> t(ctx, "Расчётная нагрузка двигателя", "Engine Load")
        SensorType.THROTTLE -> t(ctx, "Положение дроссельной заслонки", "Throttle Position")
        SensorType.TORQUE_PCT -> t(ctx, "Крутящий момент (%)", "Engine Torque (%)")
        SensorType.TIMING -> t(ctx, "Угол опережения зажигания", "Ignition Timing Advance")
        SensorType.FUEL_RAIL -> t(ctx, "Давление в топливной рампе (ТНВД)", "Fuel Rail Pressure")
        SensorType.AFR -> t(ctx, "Состав смеси (AFR)", "Air-Fuel Ratio (AFR)")
        SensorType.MAF -> t(ctx, "Массовый расход воздуха (MAF)", "Mass Air Flow (MAF)")
        SensorType.BARO -> t(ctx, "Атмосферное давление", "Barometric Pressure")
        SensorType.VOLTAGE -> t(ctx, "Напряжение бортовой сети", "Battery Voltage")
        SensorType.STFT -> t(ctx, "Короткая коррекция топлива (STFT)", "Short Term Fuel Trim (STFT)")
        SensorType.LTFT -> t(ctx, "Долгая коррекция топлива (LTFT)", "Long Term Fuel Trim (LTFT)")
        SensorType.PEDAL -> t(ctx, "Положение педали газа (D)", "Accelerator Pedal Position")
        SensorType.ABS_LOAD -> t(ctx, "Абсолютная нагрузка двигателя", "Absolute Engine Load")
        SensorType.EGT -> t(ctx, "Температура выхлопных газов (EGT)", "Exhaust Gas Temperature (EGT)")
        SensorType.GEAR -> t(ctx, "Расчётная передача (ZF 8HP)", "Estimated Gear (ZF 8HP)")
    }

    fun slotShortTitle(ctx: Context, slotId: String): String {
        SensorType.byId(slotId)?.let { return sensorShort(ctx, it) }
        Prefs.findCustomSensor(ctx, slotId)?.let { return it.name }
        return slotId
    }

    fun slotFullTitle(ctx: Context, slotId: String): String {
        SensorType.byId(slotId)?.let { return sensorFull(ctx, it) }
        Prefs.findCustomSensor(ctx, slotId)?.let { return "${it.name} [Custom]" }
        return slotId
    }

    fun weatherDesc(ctx: Context, kind: WeatherKind): String = when (kind) {
        WeatherKind.CLEAR -> t(ctx, "Ясно", "Clear")
        WeatherKind.CLOUDY -> t(ctx, "Облачно", "Cloudy")
        WeatherKind.FOG -> t(ctx, "Туман", "Fog")
        WeatherKind.RAIN -> t(ctx, "Дождь", "Rain")
        WeatherKind.SNOW -> t(ctx, "Снег", "Snow")
        WeatherKind.THUNDER -> t(ctx, "Гроза", "Thunderstorm")
    }

    fun unitLiters(ctx: Context) = t(ctx, "л", "L")
    fun unitL100(ctx: Context) = t(ctx, "л/100", "L/100")
    fun unitLph(ctx: Context) = t(ctx, "л/ч", "L/h")
    fun unitRpm(ctx: Context) = t(ctx, "об", "rpm")
    fun unitKmh(ctx: Context) = t(ctx, "км/ч", "km/h")
    fun unitVolt(ctx: Context) = t(ctx, "В", "V")
    fun unitGs(ctx: Context) = t(ctx, "г/с", "g/s")
    fun unitKpa(ctx: Context) = t(ctx, "кПа", "kPa")
    fun unitMs(ctx: Context) = t(ctx, "м/с", "m/s")
    fun unitMmHg(ctx: Context) = t(ctx, "мм рт. ст.", "mmHg")
}