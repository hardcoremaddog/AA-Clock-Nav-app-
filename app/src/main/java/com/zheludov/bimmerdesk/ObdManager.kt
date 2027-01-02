// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk
import android.os.SystemClock
import org.json.JSONObject
import java.io.File

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlin.math.sin

object ObdManager {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

    data class ScanResult(
        val foundIds: Set<String>,
        val log: String,
        val error: String? = null
    )

    private data class UdsProbeTask(
        val items: List<Pair<String, String>>,
        val onDone: (String) -> Unit
    )

    private val OBD_PID_TO_SENSOR = mapOf(
        0x04 to SensorType.LOAD.id,
        0x05 to SensorType.COOLANT.id,
        0x06 to SensorType.STFT.id,
        0x07 to SensorType.LTFT.id,
        0x0B to SensorType.BOOST.id,
        0x0C to SensorType.RPM.id,
        0x0D to SensorType.SPEED.id,
        0x0E to SensorType.TIMING.id,
        0x0F to SensorType.INTAKE.id,
        0x10 to SensorType.MAF.id,
        0x11 to SensorType.THROTTLE.id,
        0x23 to SensorType.FUEL_RAIL.id,
        0x2F to SensorType.FUEL_REM.id,
        0x33 to SensorType.BARO.id,
        0x34 to SensorType.AFR.id,
        0x3C to SensorType.CATALYST.id,
        0x42 to SensorType.VOLTAGE.id,
        0x43 to SensorType.ABS_LOAD.id,
        0x44 to SensorType.AFR.id,
        0x46 to SensorType.AMBIENT.id,
        0x49 to SensorType.PEDAL.id,
        0x5C to SensorType.OIL.id,
        0x62 to SensorType.TORQUE_PCT.id,
        0x78 to SensorType.EGT.id
    )

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    @Volatile var boostAlertBar: Double = 1.2
    private const val TRIP_RESET_IDLE_MS = 4L * 3600L * 1000L

    @Volatile var state: State = State.DISCONNECTED
    @Volatile var errorDetail: String = ""
    @Volatile var compactScreenActive: Boolean = false
    @Volatile var peakBoost: Double = 0.0
    @Volatile private var lowBoostSinceMs: Long = 0L
    @Volatile var lastAtfRaw: String = "—"
    @Volatile var lastCabinRaw: String = "—"
    @Volatile var isInstantFuelLph: Boolean = false
    @Volatile private var running = false
    @Volatile private var demoRunning = false

    private val fuelLock = Any()
    private var fuelStatsLoaded = false
    private var tripFuelL = 0.0
    private var tripDistKm = 0.0
    private var tripLastTs = 0L
    private var totalFuelL = 0.0
    private var totalDistKm = 0.0
    private var lastFuelElapsedMs = 0L
    private var lastFuelSaveMs = 0L

    // Универсальная карта значений по строковому ID (SensorType.id или CustomSensor.id)
    val values = ConcurrentHashMap<String, Double>()
    private val probeQueue = ConcurrentLinkedQueue<UdsProbeTask>()

    private var worker: Thread? = null
    private var demoThread: Thread? = null
    private var socket: BluetoothSocket? = null
    private var baroKpa = 101.0

    private val stateListeners = mutableSetOf<() -> Unit>()
    private val dataListeners = mutableSetOf<() -> Unit>()

    fun addListeners(onState: () -> Unit, onData: () -> Unit) {
        synchronized(stateListeners) { stateListeners.add(onState) }
        synchronized(dataListeners) { dataListeners.add(onData) }
    }

    fun removeListeners(onState: () -> Unit, onData: () -> Unit) {
        synchronized(stateListeners) { stateListeners.remove(onState) }
        synchronized(dataListeners) { dataListeners.remove(onData) }
    }

    fun getStatusText(ctx: Context): String = when (state) {
        State.DISCONNECTED -> S.t(ctx, "Отключено", "Disconnected")
        State.CONNECTING -> S.t(ctx, "Подключение...", "Connecting...")
        State.CONNECTED -> {
            val name = Prefs.getAdapterName(ctx).ifBlank { "OBD-II" }
            S.t(ctx, "Подключено • $name", "Connected • $name")
        }
        State.ERROR -> errorDetail.ifBlank { S.t(ctx, "Нет связи с OBD", "OBD connection error") }
    }

    private fun updateState(newState: State, err: String = "") {
        state = newState
        errorDetail = err
        synchronized(stateListeners) { stateListeners.toList() }.forEach { it.invoke() }
        notifyData()
    }

    private fun notifyData() {
        synchronized(dataListeners) { dataListeners.toList() }.forEach { it.invoke() }
    }

    fun getValue(sensor: SensorType): Double? = values[sensor.id]
    fun getValue(slotId: String): Double? = values[slotId]

    fun isBoostAlertActive(): Boolean = (values[SensorType.BOOST.id] ?: 0.0) > boostAlertBar

    fun resetPeakBoost() {
        peakBoost = 0.0
        lowBoostSinceMs = 0L
        notifyData()
    }

    @Volatile private var peakBoostTs: Long = 0L
    private fun updatePeakBoost(boost: Double) {
        val now = SystemClock.elapsedRealtime()
        if (boost > peakBoost) {
            peakBoost = boost
            peakBoostTs = now
        } else if (peakBoost > 0.0 && now - peakBoostTs > 10_000L) {
            peakBoost = boost.coerceAtLeast(0.0)
            peakBoostTs = now
        }
    }

    private fun ensureFuelLoaded(ctx: Context) {
        synchronized(fuelLock) {
            if (fuelStatsLoaded) return
            tripFuelL = Prefs.getTripFuelL(ctx)
            tripDistKm = Prefs.getTripDistKm(ctx)
            tripLastTs = Prefs.getTripLastTs(ctx)
            totalFuelL = Prefs.getTotalFuelL(ctx)
            totalDistKm = Prefs.getTotalDistKm(ctx)
            fuelStatsLoaded = true
            publishFuelValues()
        }
    }

    private fun publishFuelValues() {
        if (tripDistKm >= 0.1) {
            values[SensorType.FUEL_TRIP.id] = (tripFuelL / tripDistKm * 100.0).coerceIn(0.0, 99.9)
        } else {
            values.remove(SensorType.FUEL_TRIP.id)
        }
        if (totalDistKm >= 0.2) {
            values[SensorType.FUEL_AVG.id] = (totalFuelL / totalDistKm * 100.0).coerceIn(0.0, 99.9)
        } else {
            values.remove(SensorType.FUEL_AVG.id)
        }
    }

    fun resetTripFuel(ctx: Context) {
        synchronized(fuelLock) {
            tripFuelL = 0.0
            tripDistKm = 0.0
            tripLastTs = System.currentTimeMillis()
            Prefs.saveTripFuel(ctx, 0.0, 0.0, tripLastTs)
            values.remove(SensorType.FUEL_TRIP.id)
        }
        notifyData()
    }

    fun resetTotalFuel(ctx: Context) {
        synchronized(fuelLock) {
            totalFuelL = 0.0
            totalDistKm = 0.0
            Prefs.saveTotalFuel(ctx, 0.0, 0.0)
            values.remove(SensorType.FUEL_AVG.id)
        }
        notifyData()
    }

    fun getFuelSummaryText(ctx: Context): String {
        ensureFuelLoaded(ctx)
        synchronized(fuelLock) {
            val uL100 = S.unitL100(ctx)
            val uKm = S.t(ctx, "км", "km")
            val tAvg = if (tripDistKm >= 0.1) String.format(Locale.US, "%.1f %s (%.1f %s)", tripFuelL / tripDistKm * 100.0, uL100, tripDistKm, uKm) else "—"
            val aAvg = if (totalDistKm >= 0.2) String.format(Locale.US, "%.1f %s (%.0f %s)", totalFuelL / totalDistKm * 100.0, uL100, totalDistKm, uKm) else "—"
            return S.t(ctx, "Поездка: $tAvg  •  Общий: $aAvg", "Trip: $tAvg  •  Total: $aAvg")
        }
    }

    fun hasBtPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(ctx: Context): List<Pair<String, String>> {
        if (!hasBtPermission(ctx)) return emptyList()
        val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val adapter = mgr.adapter ?: return emptyList()
        return adapter.bondedDevices
            .map { (it.name ?: it.address) to it.address }
            .sortedByDescending { (name, _) ->
                val l = name.lowercase()
                when {
                    "vlinker" in l -> 3
                    "obd" in l || "elm" in l -> 2
                    else -> 1
                }
            }
    }

    fun isActiveOrDemo(ctx: Context): Boolean = state == State.CONNECTED || Prefs.isDemoMode(ctx)

    fun syncDemoState(ctx: Context) {
        boostAlertBar = (Prefs.getBoostMaxBar(ctx) * 0.8).coerceAtLeast(0.6)
        if (Prefs.isDemoMode(ctx)) {
            disconnect()
            startDemo(ctx.applicationContext)
        } else {
            stopDemo()
        }
    }

    private fun startDemo(appCtx: Context) {
        if (demoRunning) return
        demoRunning = true
        demoThread = Thread {
            var t = 0.0
            while (demoRunning) {
                t += 0.24
                val supported = Prefs.getSupportedSensors(appCtx)
                val filterActive = supported.isNotEmpty()
                fun setDemo(id: String, value: Double) {
                    if (!filterActive || supported.contains(id)) {
                        values[id] = value
                    } else {
                        values.remove(id)
                    }
                }

                val demoLaunch = DragRaceManager.isDemoLaunchActive()
                val speedKmh: Double
                val rpmVal: Double
                val boost: Double
                val gearVal: Double
                if (demoLaunch) {
                    val dt = ((SystemClock.elapsedRealtime() - DragRaceManager.demoLaunchStartMs) / 1000.0)
                    when {
                        dt < 0.0 -> {
                            speedKmh = if (DragRaceManager.state == DragRaceManager.DragState.ARMED_100_200) 88.0 else 0.0
                            rpmVal = if (DragRaceManager.state == DragRaceManager.DragState.ARMED_100_200) 3200.0 else 2200.0
                            boost = 0.25
                        }
                        DragRaceManager.state == DragRaceManager.DragState.ARMED_100_200 ||
                            DragRaceManager.state == DragRaceManager.DragState.RUNNING_100_200 -> {
                            speedKmh = (88.0 + dt * 11.4).coerceAtMost(212.0)
                            rpmVal = 4200.0 + ((speedKmh - 88.0) % 42.0) * 60.0
                            boost = 1.48
                        }
                        else -> {
                            speedKmh = (dt * 21.8).coerceAtMost(112.0)
                            rpmVal = 3400.0 + ((speedKmh) % 36.0) * 85.0
                            boost = 1.42
                        }
                    }
                    gearVal = estimateZf8HpGear(rpmVal, speedKmh).toDouble()
                    DragRaceManager.onSpeedSample(appCtx, speedKmh, SystemClock.elapsedRealtime())
                } else {
                    speedKmh = 86.0 + sin(t * 0.4) * 18.0
                    rpmVal = 2600.0 + sin(t * 0.9) * 1200.0
                    boost = (0.65 + sin(t) * 0.72).coerceAtLeast(0.0)
                    gearVal = estimateZf8HpGear(rpmVal, speedKmh).toDouble()
                }

                if (!filterActive || supported.contains(SensorType.BOOST.id)) {
                    updatePeakBoost(boost)
                }
                isInstantFuelLph = false
                // Показываем в демо все 3 температурные зоны: ОЖ ~91 (амбер), Масло ~108..114 (амбер->красный), АКПП ~54 (синий)
                setDemo(SensorType.COOLANT.id, 91.0 + sin(t * 0.22) * 3.0)
                setDemo(SensorType.OIL.id, 109.0 + sin(t * 0.20) * 6.0)
                setDemo(SensorType.ATF.id, 54.0 + sin(t * 0.16) * 10.0)
                setDemo(SensorType.CABIN.id, 21.0)
                setDemo(SensorType.INTAKE.id, 20.0 + sin(t * 0.35) * 2.0)
                setDemo(SensorType.AMBIENT.id, 1.0)
                setDemo(SensorType.CATALYST.id, 540.0 + sin(t * 0.3) * 45.0)
                setDemo(SensorType.FUEL_FREE.id, 16.0)
                setDemo(SensorType.FUEL_REM.id, 44.0)
                setDemo(SensorType.FUEL_INST.id, 8.4 + sin(t * 0.7) * 3.2)
                setDemo(SensorType.FUEL_TRIP.id, 9.8)
                setDemo(SensorType.FUEL_AVG.id, 10.6)
                setDemo(SensorType.BOOST.id, boost)
                setDemo(SensorType.LOAD.id, 44.0 + sin(t * 0.8) * 26.0)
                setDemo(SensorType.TORQUE_PCT.id, 48.0 + sin(t * 0.8) * 28.0)
                setDemo(SensorType.VOLTAGE.id, 14.3)
                setDemo(SensorType.RPM.id, rpmVal)
                setDemo(SensorType.SPEED.id, speedKmh)
                setDemo(SensorType.THROTTLE.id, 35.0 + sin(t * 0.7) * 18.0)
                setDemo(SensorType.TIMING.id, 14.5 + sin(t * 0.6) * 6.0)
                setDemo(SensorType.FUEL_RAIL.id, 175.0 + sin(t * 0.8) * 75.0)
                setDemo(SensorType.AFR.id, 13.6 - sin(t * 0.8) * 1.1)
                setDemo(SensorType.MAF.id, 52.0 + sin(t * 0.9) * 28.0)
                setDemo(SensorType.BARO.id, 101.0)
                setDemo(SensorType.STFT.id, sin(t * 0.7) * 3.2)
                setDemo(SensorType.LTFT.id, -1.6 + sin(t * 0.15) * 0.8)
                setDemo(SensorType.PEDAL.id, if (demoLaunch) 100.0 else (28.0 + sin(t * 0.65) * 22.0))
                setDemo(SensorType.ABS_LOAD.id, if (demoLaunch) 138.0 else (58.0 + sin(t * 0.8) * 24.0))
                setDemo(SensorType.EGT.id, 620.0 + sin(t * 0.35) * 65.0)
                setDemo(SensorType.GEAR.id, gearVal)

                Prefs.getCustomSensors(appCtx).forEach { cs ->
                    val mid = (cs.minVal + cs.maxVal) / 2.0
                    val amp = (cs.maxVal - cs.minVal) * 0.28
                    values[cs.id] = mid + sin(t * 0.5) * amp
                }

                notifyData()
                val curMode = Prefs.getDashMode(appCtx)
                val sleepMs = if (demoLaunch || curMode == DashMode.SPORT_DRAG || curMode == DashMode.DYNO) 80L else 500L
                try { Thread.sleep(sleepMs) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stopDemo() {
        demoRunning = false
        demoThread?.interrupt()
        demoThread = null
        if (state != State.CONNECTED) values.clear()
        notifyData()
    }

    @SuppressLint("MissingPermission")
    fun scanVehicleSensors(ctx: Context, onDone: (ScanResult) -> Unit) {
        val appCtx = ctx.applicationContext
        val atfPid = Prefs.getAtfPid(appCtx).uppercase().ifBlank { "22DA12" }
        val cabinPid = Prefs.getCabinPid(appCtx).uppercase().ifBlank { "22D95C" }
        val profile = Prefs.getCarProfile(appCtx)

        val dumpItems = mutableListOf(
            "7DF" to "0100",
            "7DF" to "0120",
            "7DF" to "0140",
            "7DF" to "0160",
            "7DF" to "0105",
            "7DF" to "015C",
            "7DF" to "010B",
            "7DF" to "010F",
            "7DF" to "0146",
            "7DF" to "012F",
            "7DF" to "0142",
            "7DF" to "0110",
            "7DF" to "010C",
            "7DF" to "010D",
            "7DF" to "0133"
        )
        if (profile.supportsBmwUds) {
            val atfCandidates = linkedSetOf(atfPid, "22DA12", "221940", "223003", "22D111", "224001")
            atfCandidates.forEach { dumpItems.add("7E1" to it) }
            dumpItems.add("18" to atfPid)
            if (atfPid != "22DA12") dumpItems.add("18" to "22DA12")
            val cabinCandidates = linkedSetOf(cabinPid, "22D95C", "22D905", "22D954")
            cabinCandidates.forEach { dumpItems.add("78" to it) }
            dumpItems.add("60" to "22D10D")
            dumpItems.add("60" to "22D115")
        }

        runUdsBatchProbe(appCtx, dumpItems, forceLive = true) { res ->
            if (res.startsWith("Error:") || res.startsWith("Ошибка:")) {
                onDone(ScanResult(emptySet(), res, res))
                return@runUdsBatchProbe
            }
            saveCarDumpFromLog(appCtx, res)
            val found = detectAndSaveSupportedSensors(appCtx, res)
            val err = if (found.isEmpty()) {
                S.t(
                    appCtx,
                    "Датчики не ответили — убедитесь, что зажигание включено",
                    "No sensors responded — make sure ignition is ON"
                )
            } else null
            onDone(ScanResult(found, res, err))
        }
    }

    @SuppressLint("MissingPermission")
    fun runFullCarDump(ctx: Context, onDone: (String) -> Unit) {
        scanVehicleSensors(ctx) { result ->
            onDone(result.log)
        }
    }

    private fun saveCarDumpFromLog(appCtx: Context, logText: String) {
        try {
            val file = File(appCtx.filesDir, "last_car_dump.json")
            val json = if (file.exists()) JSONObject(file.readText()) else JSONObject()
            val rx = Regex("^\\[([^/]+)/([^\\]]+)]\\s*->\\s*(.*)$")
            logText.lines().forEach { line ->
                val m = rx.find(line.trim()) ?: return@forEach
                val key = "${m.groupValues[1].uppercase()}/${m.groupValues[2].uppercase()}"
                json.put(key, m.groupValues[3].trim())
            }
            file.writeText(json.toString(2))
        } catch (_: Exception) {}
    }

    private fun parseBitmaskResponse(pid: String, raw: String, outFound: MutableSet<String>): Boolean {
        val clean = extractCleanHexPayload(raw)
        val basePid = pid.substring(2, 4).toIntOrNull(16) ?: return false
        val prefix = "41" + pid.substring(2, 4)
        var combinedMask = 0L
        var anyFound = false
        var searchFrom = 0
        while (searchFrom < clean.length) {
            val idx = clean.indexOf(prefix, searchFrom)
            if (idx < 0 || clean.length < idx + prefix.length + 8) break
            val mask = clean.substring(idx + prefix.length, idx + prefix.length + 8).toLongOrNull(16)
            if (mask != null) {
                combinedMask = combinedMask or mask
                anyFound = true
            }
            searchFrom = idx + prefix.length + 8
        }
        if (anyFound) {
            for (bit in 0 until 32) {
                if ((combinedMask and (1L shl (31 - bit))) != 0L) {
                    val p = basePid + bit + 1
                    OBD_PID_TO_SENSOR[p]?.let { outFound.add(it) }
                }
            }
        }
        return anyFound
    }

    private fun addDerivedSensors(found: MutableSet<String>) {
        if (found.isNotEmpty()) {
            // Любой ELM327 / vLinker поддерживает ATRV (напряжение бортсети)
            found.add(SensorType.VOLTAGE.id)
        }
        if (found.contains(SensorType.FUEL_REM.id)) {
            found.add(SensorType.FUEL_FREE.id)
        }
        if (found.contains(SensorType.MAF.id) || found.contains(SensorType.SPEED.id)) {
            found.add(SensorType.FUEL_INST.id)
            found.add(SensorType.FUEL_TRIP.id)
            found.add(SensorType.FUEL_AVG.id)
        }
        if (found.contains(SensorType.RPM.id) && found.contains(SensorType.SPEED.id)) {
            found.add(SensorType.GEAR.id)
        }
    }

    private fun detectAndSaveSupportedSensors(appCtx: Context, logText: String): Set<String> {
        val found = mutableSetOf<String>()
        try {
            val rx = Regex("^\\[([^/]+)/([^\\]]+)]\\s*->\\s*(.*)$")
            logText.lines().forEach { line ->
                val m = rx.find(line.trim()) ?: return@forEach
                val ecu = m.groupValues[1].uppercase()
                val pid = m.groupValues[2].uppercase()
                val raw = m.groupValues[3].uppercase()
                if (raw.contains("NO DATA") || raw.contains("7F22") || raw.contains("7F01") ||
                    raw.contains("ERROR") || raw.contains("TIMEOUT") || raw.contains("UNABLE TO CONNECT") ||
                    raw.contains("BUS INIT") || raw.contains("STOPPED")
                ) return@forEach

                if (ecu == "7DF" && pid.startsWith("01") && pid.length == 4) {
                    if (pid == "0100" || pid == "0120" || pid == "0140" || pid == "0160") {
                        parseBitmaskResponse(pid, raw, found)
                    } else {
                        val pidByte = pid.substring(2, 4).toIntOrNull(16)
                        val clean = extractCleanHexPayload(raw)
                        if (pidByte != null && clean.contains("41" + pid.substring(2, 4))) {
                            OBD_PID_TO_SENSOR[pidByte]?.let { found.add(it) }
                        }
                    }
                } else if ((ecu == "7E1" || ecu == "18") && pid != "22F190") {
                    val expected = if (pid.startsWith("22")) "62" + pid.substring(2) else "62"
                    if (extractCleanHexPayload(raw).contains(expected)) {
                        found.add(SensorType.ATF.id)
                    }
                } else if (ecu == "78") {
                    val expected = if (pid.startsWith("22")) "62" + pid.substring(2) else "62"
                    if (extractCleanHexPayload(raw).contains(expected)) {
                        found.add(SensorType.CABIN.id)
                    }
                }
            }
            addDerivedSensors(found)
            if (found.isNotEmpty()) {
                Prefs.setLastScannedCar(appCtx, Prefs.getAdapterName(appCtx), found)
            }
        } catch (_: Exception) {}
        return found
    }

    private fun replayUdsFromDump(appCtx: Context, items: List<Pair<String, String>>): String {
        val file = File(appCtx.filesDir, "last_car_dump.json")
        if (!file.exists()) {
            return "Демо-дамп не найден. Сначала нажмите «Снять полный дамп авто» в машине."
        }
        return try {
            val json = JSONObject(file.readText())
            items.joinToString("\n") { (ecu, pid) ->
                val key = "${ecu.uppercase()}/${pid.uppercase()}"
                val ans = if (json.has(key)) json.getString(key) else "NO DATA (нет в дампе)"
                "[$key] -> $ans"
            }
        } catch (e: Exception) {
            "Ошибка чтения дампа: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    fun runUdsBatchProbe(
        ctx: Context,
        items: List<Pair<String, String>>,
        forceLive: Boolean = false,
        onDone: (String) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        if (!forceLive && Prefs.isDemoMode(appCtx) && state != State.CONNECTED) {
            onDone(replayUdsFromDump(appCtx, items))
            return
        }
        if (running && state == State.CONNECTED) {
            probeQueue.add(UdsProbeTask(items, onDone))
            return
        }
        val addr = Prefs.getAdapterAddress(appCtx)
        if (addr.isBlank()) {
            onDone(S.t(appCtx, "Ошибка: сначала выберите адаптер Bluetooth", "Error: select a Bluetooth adapter first"))
            return
        }
        if (!hasBtPermission(appCtx)) {
            onDone(S.t(appCtx, "Ошибка: нет прав Bluetooth", "Error: Bluetooth permission missing"))
            return
        }
        val wasConnecting = running && state != State.CONNECTED
        if (wasConnecting) {
            // Освобождаем занятый RFCOMM-канал перед сканированием
            disconnect()
        }
        Thread {
            if (wasConnecting) {
                try { Thread.sleep(300) } catch (_: InterruptedException) {}
            }
            var tmpSock: BluetoothSocket? = null
            try {
                val mgr = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val adapter = mgr.adapter ?: throw IllegalStateException("Bluetooth unavailable")
                if (!adapter.isEnabled) {
                    throw IllegalStateException(S.t(appCtx, "Bluetooth выключен", "Bluetooth is turned off"))
                }
                val dev = adapter.getRemoteDevice(addr)
                tmpSock = dev.createRfcommSocketToServiceRecord(SPP_UUID)
                tmpSock.connect()
                val out = tmpSock.outputStream
                val inp = tmpSock.inputStream
                initElm(out, inp)
                val res = executeProbeItems(out, inp, items, checkRunning = false)
                onDone(res)
            } catch (e: Exception) {
                onDone("Error: ${e.message}")
            } finally {
                try { tmpSock?.close() } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; start() }
    }

    private fun executeProbeItems(
        out: OutputStream,
        inp: InputStream,
        items: List<Pair<String, String>>,
        checkRunning: Boolean
    ): String {
        val sb = StringBuilder()
        var obdModeActive = false
        var firstObdCmd = true
        try {
            for ((ecuRaw, pidRaw) in items) {
                val cleanHex = ecuRaw.uppercase().replace(Regex("[^0-9A-F]"), "")
                val ecu = when {
                    cleanHex.length >= 3 -> cleanHex.takeLast(3)
                    cleanHex.length in 1..2 -> cleanHex.padStart(2, '0')
                    else -> continue
                }
                val pid = pidRaw.uppercase().replace(Regex("[^0-9A-F]"), "")
                if (pid.length < 4) continue

                val ansRaw = if (ecu == "7DF") {
                    if (!obdModeActive) {
                        resetUdsAddressing(out, inp, checkRunning)
                        obdModeActive = true
                    }
                    // Первый запрос после ATSP0 может искать протокол CAN 2-4 сек (SEARCHING...)
                    val timeout = if (firstObdCmd) 4500L else 1500L
                    firstObdCmd = false
                    sendCmdRaw(out, inp, pid, timeout, checkRunning)
                } else {
                    obdModeActive = false
                    queryBmwUdsRaw(out, inp, ecu, pid, 1600, checkRunning)
                }

                val ans = ansRaw
                    ?.replace("\r", " ")?.replace("\n", " ")?.replace(">", "")?.trim()
                    ?: "timeout"
                sb.append("[$ecu/$pid] -> $ans\n")
            }
        } finally {
            resetUdsAddressing(out, inp, checkRunning)
        }
        return sb.toString().trim().ifEmpty { "Empty request" }
    }

    @SuppressLint("MissingPermission")
    fun connect(ctx: Context) {
        stopDemo()
        if (running) return
        val appCtx = ctx.applicationContext
        boostAlertBar = (Prefs.getBoostMaxBar(appCtx) * 0.8).coerceAtLeast(0.6)
        ensureFuelLoaded(appCtx)

        val addr = Prefs.getAdapterAddress(appCtx)
        if (addr.isBlank()) {
            updateState(State.ERROR, S.t(appCtx, "Адаптер не выбран", "Adapter not selected"))
            return
        }
        if (!hasBtPermission(appCtx)) {
            updateState(State.ERROR, S.t(appCtx, "Нет прав Bluetooth", "Bluetooth permission required"))
            return
        }

        running = true
        worker = Thread {
            while (running) {
                try {
                    updateState(State.CONNECTING)
                    val mgr = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                    val adapter = mgr.adapter ?: throw IllegalStateException("BT unavailable")
                    if (!adapter.isEnabled) throw IllegalStateException("Bluetooth off")

                    val device: BluetoothDevice = adapter.getRemoteDevice(addr)
                    val sock = device.createRfcommSocketToServiceRecord(SPP_UUID)
                    socket = sock
                    sock.connect()

                    val out = sock.outputStream
                    val inp = sock.inputStream

                    initElm(out, inp)
                    updateState(State.CONNECTED)

                    autoDiscoverSupportedOnConnect(appCtx, out, inp)
                    val observedSupported = Prefs.getSupportedSensors(appCtx).toMutableSet()

                    sendCmd(out, inp, "0133", 1200)?.let { resp ->
                        parseHex(resp, "41", "33")?.let { h ->
                            baroKpa = h.substring(0, 2).toInt(16).toDouble()
                            values[SensorType.BARO.id] = baroKpa
                        }
                    }

                    var lastSlowPoll = 0L
                    var afrFailCount = 0
                    var useAfr44 = false
                    lastFuelElapsedMs = SystemClock.elapsedRealtime()

                    while (running && sock.isConnected) {
                        val task = probeQueue.poll()
                        if (task != null) {
                            val result = executeProbeItems(out, inp, task.items, checkRunning = true)
                            task.onDone(result)
                        }

                        val curMode = Prefs.getDashMode(appCtx)
                        val isSportDrag = curMode == DashMode.SPORT_DRAG || curMode == DashMode.DYNO
                        val activeIds = when {
                            isSportDrag -> listOf(
                                SensorType.SPEED.id,
                                SensorType.RPM.id,
                                SensorType.BOOST.id,
                                SensorType.TIMING.id,
                                SensorType.OIL.id,
                                SensorType.COOLANT.id,
                                SensorType.ATF.id,
                                SensorType.INTAKE.id,
                                SensorType.AFR.id
                            )
                            compactScreenActive -> Prefs.getCoolwalkSlotIds(appCtx)
                            else -> Prefs.getActiveFullscreenSlotIds(appCtx)
                        }

                        if (activeIds.isEmpty()) {
                            Thread.sleep(600)
                            continue
                        }

                        val needFuel = activeIds.any {
                            it == SensorType.FUEL_INST.id || it == SensorType.FUEL_TRIP.id || it == SensorType.FUEL_AVG.id
                        }
                        val needGear = isSportDrag || activeIds.contains(SensorType.GEAR.id)

                        val now = System.currentTimeMillis()
                        val doSlow = (now - lastSlowPoll) >= 4000L
                        val customMap = Prefs.getCustomSensors(appCtx).associateBy { it.id }

                        val pollBuiltins = linkedSetOf<SensorType>()
                        val pollCustoms = mutableListOf<CustomSensor>()

                        for (id in activeIds) {
                            val st = SensorType.byId(id)
                            if (st != null) {
                                if (doSlow || st.isFast) pollBuiltins.add(st)
                            } else {
                                customMap[id]?.let { cs ->
                                    if (doSlow || cs.ecu.isBlank()) pollCustoms.add(cs)
                                }
                            }
                        }
                        if (doSlow) lastSlowPoll = now

                        if (needFuel) {
                            pollBuiltins.add(SensorType.MAF)
                            pollBuiltins.add(SensorType.SPEED)
                            pollBuiltins.add(SensorType.AFR)
                        }
                        if (needGear) {
                            pollBuiltins.add(SensorType.RPM)
                            pollBuiltins.add(SensorType.SPEED)
                        }

                        val hasFast = isSportDrag || pollBuiltins.any { it.isFast } || needFuel
                        if (pollBuiltins.isEmpty() && pollCustoms.isEmpty()) {
                            Thread.sleep(400)
                            continue
                        }

                        var polledFuelTank = false
                        val tankCap = Prefs.getTankCapacity(appCtx)
                        val profile = Prefs.getCarProfile(appCtx)

                        for (s in pollBuiltins) {
                            if (!running) break
                            when (s) {
                                SensorType.COOLANT -> pollTemp(out, inp, "05", s)
                                SensorType.OIL -> pollTemp(out, inp, "5C", s)
                                SensorType.INTAKE -> pollTemp(out, inp, "0F", s)
                                SensorType.AMBIENT -> pollTemp(out, inp, "46", s)
                                SensorType.CATALYST -> {
                                    sendCmd(out, inp, "013C", 900)?.let { r ->
                                        parseHex(r, "41", "3C")?.takeIf { it.length >= 4 }?.let { h ->
                                            val a = h.substring(0, 2).toInt(16)
                                            val b = h.substring(2, 4).toInt(16)
                                            values[s.id] = (a * 256 + b) / 10.0 - 40.0
                                        }
                                    }
                                }
                                SensorType.BARO -> {
                                    sendCmd(out, inp, "0133", 900)?.let { r ->
                                        parseHex(r, "41", "33")?.let { h ->
                                            baroKpa = h.substring(0, 2).toInt(16).toDouble()
                                            values[s.id] = baroKpa
                                        }
                                    }
                                }
                                SensorType.FUEL_FREE, SensorType.FUEL_REM -> {
                                    if (!polledFuelTank) {
                                        polledFuelTank = true
                                        sendCmd(out, inp, "012F", 1000)?.let { r ->
                                            parseHex(r, "41", "2F")?.let { h ->
                                                val pct = h.substring(0, 2).toInt(16) * 100.0 / 255.0
                                                val rem = tankCap * pct / 100.0
                                                values[SensorType.FUEL_REM.id] = rem
                                                values[SensorType.FUEL_FREE.id] = (tankCap - rem).coerceAtLeast(0.0)
                                            }
                                        }
                                    }
                                }
                                SensorType.BOOST -> {
                                    sendCmd(out, inp, "010B", 900)?.let { r ->
                                        parseHex(r, "41", "0B")?.let { h ->
                                            val mapKpa = h.substring(0, 2).toInt(16).toDouble()
                                            val bar = ((mapKpa - baroKpa) / 100.0).coerceAtLeast(0.0)
                                            values[s.id] = bar
                                            updatePeakBoost(bar)
                                        }
                                    }
                                }
                                SensorType.LOAD -> {
                                    sendCmd(out, inp, "0104", 900)?.let { r ->
                                        parseHex(r, "41", "04")?.let { h ->
                                            values[s.id] = h.substring(0, 2).toInt(16) * 100.0 / 255.0
                                        }
                                    }
                                }
                                SensorType.TORQUE_PCT -> {
                                    sendCmd(out, inp, "0162", 900)?.let { r ->
                                        parseHex(r, "41", "62")?.let { h ->
                                            values[s.id] = h.substring(0, 2).toInt(16) - 125.0
                                        }
                                    }
                                }
                                SensorType.RPM -> {
                                    sendCmd(out, inp, "010C", 900)?.let { r ->
                                        parseHex(r, "41", "0C")?.takeIf { it.length >= 4 }?.let { h ->
                                            val a = h.substring(0, 2).toInt(16)
                                            val b = h.substring(2, 4).toInt(16)
                                            values[s.id] = (a * 256 + b) / 4.0
                                        }
                                    }
                                }
                                SensorType.SPEED -> {
                                    sendCmd(out, inp, "010D", 900)?.let { r ->
                                        parseHex(r, "41", "0D")?.let { h ->
                                            val spd = h.substring(0, 2).toInt(16).toDouble()
                                            values[s.id] = spd
                                            DragRaceManager.onSpeedSample(appCtx, spd, SystemClock.elapsedRealtime())
                                        }
                                    }
                                }
                                SensorType.THROTTLE -> {
                                    sendCmd(out, inp, "0111", 900)?.let { r ->
                                        parseHex(r, "41", "11")?.let { h ->
                                            values[s.id] = h.substring(0, 2).toInt(16) * 100.0 / 255.0
                                        }
                                    }
                                }
                                SensorType.TIMING -> {
                                    sendCmd(out, inp, "010E", 900)?.let { r ->
                                        parseHex(r, "41", "0E")?.let { h ->
                                            values[s.id] = h.substring(0, 2).toInt(16) / 2.0 - 64.0
                                        }
                                    }
                                }
                                SensorType.FUEL_RAIL -> {
                                    sendCmd(out, inp, "0123", 900)?.let { r ->
                                        parseHex(r, "41", "23")?.takeIf { it.length >= 4 }?.let { h ->
                                            val a = h.substring(0, 2).toInt(16)
                                            val b = h.substring(2, 4).toInt(16)
                                            values[s.id] = (a * 256 + b) * 0.1
                                        }
                                    }
                                }
                                SensorType.AFR -> {
                                    val pid = if (useAfr44) "44" else "34"
                                    val parsed = sendCmd(out, inp, "01$pid", 900)?.let { r ->
                                        parseHex(r, "41", pid)?.takeIf { it.length >= 4 }
                                    }
                                    if (parsed != null) {
                                        val a = parsed.substring(0, 2).toInt(16)
                                        val b = parsed.substring(2, 4).toInt(16)
                                        values[s.id] = ((a * 256 + b) / 32768.0) * 14.7
                                    } else if (!useAfr44) {
                                        afrFailCount++
                                        if (afrFailCount >= 2) useAfr44 = true
                                    }
                                }
                                SensorType.MAF -> {
                                    sendCmd(out, inp, "0110", 900)?.let { r ->
                                        parseHex(r, "41", "10")?.takeIf { it.length >= 4 }?.let { h ->
                                            val a = h.substring(0, 2).toInt(16)
                                            val b = h.substring(2, 4).toInt(16)
                                            values[s.id] = (a * 256 + b) / 100.0
                                        }
                                    }
                                }
                                SensorType.VOLTAGE -> {
                                    sendCmd(out, inp, "ATRV", 1000)?.let { r ->
                                        Regex("(\\d+\\.\\d+)").find(r)?.groupValues?.get(1)?.toDoubleOrNull()?.let { v ->
                                            values[s.id] = v
                                        }
                                    }
                                }
                                SensorType.STFT -> {
                                    sendCmd(out, inp, "0106", 900)?.let { r ->
                                        parseHex(r, "41", "06")?.let { h ->
                                            values[s.id] = (h.substring(0, 2).toInt(16) - 128) * 100.0 / 128.0
                                        }
                                    }
                                }
                                SensorType.LTFT -> {
                                    sendCmd(out, inp, "0107", 900)?.let { r ->
                                        parseHex(r, "41", "07")?.let { h ->
                                            values[s.id] = (h.substring(0, 2).toInt(16) - 128) * 100.0 / 128.0
                                        }
                                    }
                                }
                                SensorType.PEDAL -> {
                                    sendCmd(out, inp, "0149", 900)?.let { r ->
                                        parseHex(r, "41", "49")?.let { h ->
                                            values[s.id] = h.substring(0, 2).toInt(16) * 100.0 / 255.0
                                        }
                                    }
                                }
                                SensorType.ABS_LOAD -> {
                                    sendCmd(out, inp, "0143", 900)?.let { r ->
                                        parseHex(r, "41", "43")?.takeIf { it.length >= 4 }?.let { h ->
                                            val a = h.substring(0, 2).toInt(16)
                                            val b = h.substring(2, 4).toInt(16)
                                            values[s.id] = (a * 256 + b) * 100.0 / 255.0
                                        }
                                    }
                                }
                                SensorType.EGT -> {
                                    sendCmd(out, inp, "0178", 900)?.let { r ->
                                        parseHex(r, "41", "78")?.takeIf { it.length >= 6 }?.let { h ->
                                            val a = h.substring(2, 4).toInt(16)
                                            val b = h.substring(4, 6).toInt(16)
                                            values[s.id] = (a * 256 + b) / 10.0 - 40.0
                                        }
                                    }
                                }
                                SensorType.GEAR -> {}
                                SensorType.ATF -> if (profile.supportsBmwUds) pollBmwAtf(appCtx, out, inp)
                                SensorType.CABIN -> if (profile.supportsBmwUds) pollBmwCabin(appCtx, out, inp)
                                SensorType.FUEL_INST, SensorType.FUEL_TRIP, SensorType.FUEL_AVG -> {}
                            }
                        }

                        for (cs in pollCustoms) {
                            if (!running) break
                            pollCustomSensor(cs, out, inp)
                        }

                        if (needGear) {
                            val rVal = values[SensorType.RPM.id]
                            val sVal = values[SensorType.SPEED.id]
                            if (rVal != null && sVal != null) {
                                values[SensorType.GEAR.id] = estimateZf8HpGear(rVal, sVal).toDouble()
                            }
                        }

                        if (needFuel) {
                            updateFuelConsumption(appCtx)
                        }

                        var newDiscovered: MutableSet<String>? = null
                        for (id in values.keys) {
                            if (SensorType.byId(id) != null && !observedSupported.contains(id)) {
                                observedSupported.add(id)
                                if (newDiscovered == null) newDiscovered = mutableSetOf()
                                newDiscovered.add(id)
                            }
                        }
                        if (newDiscovered != null) {
                            Prefs.mergeSupportedSensors(appCtx, newDiscovered)
                        }

                        VoiceAlertManager.checkTelemetry(appCtx)
                        notifyData()
                        val sleepMs = when {
                            isSportDrag -> 70L
                            hasFast -> 200L
                            else -> 600L
                        }
                        Thread.sleep(sleepMs)
                    }
                } catch (_: Exception) {
                    closeSocket()
                    if (!running) break
                    updateState(State.ERROR, S.t(appCtx, "Нет связи с OBD", "OBD connection lost"))
                    if (!Prefs.isAutoConnect(appCtx)) {
                        running = false
                        break
                    }
                    try { Thread.sleep(5000) } catch (_: InterruptedException) { break }
                }
            }
            closeSocket()
            if (state != State.ERROR) updateState(State.DISCONNECTED)
        }.apply { isDaemon = true; start() }
    }

    private fun autoDiscoverSupportedOnConnect(appCtx: Context, out: OutputStream, inp: InputStream) {
        try {
            val found = mutableSetOf<String>()
            val maskPids = listOf("0100" to 4000L, "0120" to 1200L, "0140" to 1200L, "0160" to 1200L)
            for ((pid, timeout) in maskPids) {
                if (!running) return
                val raw = sendCmd(out, inp, pid, timeout) ?: continue
                if (raw.contains("NO DATA", true) || raw.contains("ERROR", true)) continue
                parseBitmaskResponse(pid, raw, found)
            }
            addDerivedSensors(found)
            if (found.isNotEmpty()) {
                val adapterName = Prefs.getAdapterName(appCtx)
                val prevAdapter = Prefs.getLastScannedAdapter(appCtx)
                if (prevAdapter.isNotBlank() && prevAdapter != adapterName) {
                    Prefs.setLastScannedCar(appCtx, adapterName, found)
                } else {
                    val merged = Prefs.getSupportedSensors(appCtx) + found
                    Prefs.setLastScannedCar(appCtx, adapterName, merged)
                }
            }
        } catch (_: Exception) {}
    }

    private fun updateFuelConsumption(ctx: Context) {
        val maf = values[SensorType.MAF.id] ?: return
        val speedKmh = values[SensorType.SPEED.id] ?: 0.0
        val afrRaw = values[SensorType.AFR.id] ?: 14.7
        val nowEl = SystemClock.elapsedRealtime()
        val dtSec = ((nowEl - lastFuelElapsedMs) / 1000.0)
        lastFuelElapsedMs = nowEl
        if (dtSec !in 0.05..6.0) return

        val fuelGps = if (maf < 0.25 || afrRaw > 22.0) 0.0 else maf / afrRaw.coerceIn(10.5, 22.0)
        val litersPerSec = (fuelGps / 745.0) * Prefs.getFuelCorrection(ctx)
        val litersPerHour = litersPerSec * 3600.0

        if (speedKmh >= 5.0) {
            isInstantFuelLph = false
            values[SensorType.FUEL_INST.id] = (litersPerHour / speedKmh * 100.0).coerceIn(0.0, 99.9)
        } else {
            isInstantFuelLph = true
            values[SensorType.FUEL_INST.id] = litersPerHour.coerceIn(0.0, 99.9)
        }

        val dFuelL = litersPerSec * dtSec
        val dDistKm = speedKmh * (dtSec / 3600.0)
        val nowWall = System.currentTimeMillis()

        synchronized(fuelLock) {
            if (tripLastTs > 0L && (nowWall - tripLastTs) > TRIP_RESET_IDLE_MS) {
                tripFuelL = 0.0
                tripDistKm = 0.0
            }
            tripFuelL += dFuelL
            tripDistKm += dDistKm
            tripLastTs = nowWall

            totalFuelL += dFuelL
            totalDistKm += dDistKm

            publishFuelValues()

            if (nowEl - lastFuelSaveMs > 10_000L) {
                lastFuelSaveMs = nowEl
                Prefs.saveTripFuel(ctx, tripFuelL, tripDistKm, tripLastTs)
                Prefs.saveTotalFuel(ctx, totalFuelL, totalDistKm)
            }
        }
    }

    fun disconnect() {
        running = false
        closeSocket()
        worker?.interrupt()
        worker = null
        values.clear()
        updateState(State.DISCONNECTED)
    }

    private fun closeSocket() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    private fun initElm(out: OutputStream, inp: InputStream) {
        sendCmdRaw(out, inp, "ATZ", 2000, false)
        Thread.sleep(300)
        sendCmdRaw(out, inp, "ATE0", 1000, false)
        sendCmdRaw(out, inp, "ATL0", 1000, false)
        sendCmdRaw(out, inp, "ATS0", 1000, false)
        sendCmdRaw(out, inp, "ATH0", 1000, false)
        sendCmdRaw(out, inp, "ATSP0", 1500, false)
    }

    // Расширенная адресация BMW (6F1 + ATCEA) с явным ISO-TP Flow Control для многокадровых ответов KOMBI/IHKA
    private fun queryBmwUdsRaw(
        out: OutputStream,
        inp: InputStream,
        ecuHex: String,
        pidHex: String,
        timeoutMs: Long,
        checkRunning: Boolean
    ): String? {
        val cleanEcu = ecuHex.trim().uppercase()
        if (cleanEcu.length == 3) {
            sendCmdRaw(out, inp, "ATCEA", 500, checkRunning)
            sendCmdRaw(out, inp, "ATSH$cleanEcu", 500, checkRunning)
            val ecuInt = cleanEcu.toIntOrNull(16)
            if (cleanEcu.startsWith("7E") && ecuInt != null && ecuInt in 0x7E0..0x7E7) {
                val rxHex = (ecuInt + 8).toString(16).uppercase()
                sendCmdRaw(out, inp, "ATCRA$rxHex", 500, checkRunning)
                sendCmdRaw(out, inp, "ATFCSH$cleanEcu", 500, checkRunning)
                sendCmdRaw(out, inp, "ATFCSD300000", 500, checkRunning)
                sendCmdRaw(out, inp, "ATFCSM1", 500, checkRunning)
            } else {
                sendCmdRaw(out, inp, "ATCRA", 500, checkRunning)
                sendCmdRaw(out, inp, "ATFCSM0", 500, checkRunning)
            }
            return sendCmdRaw(out, inp, pidHex, timeoutMs, checkRunning)
        }
        sendCmdRaw(out, inp, "ATSH6F1", 500, checkRunning)
        sendCmdRaw(out, inp, "ATCEA$cleanEcu", 500, checkRunning)
        sendCmdRaw(out, inp, "ATCRA6$cleanEcu", 500, checkRunning)
        sendCmdRaw(out, inp, "ATFCSH6F1", 500, checkRunning)
        sendCmdRaw(out, inp, "ATFCSD${cleanEcu}300000", 500, checkRunning)
        sendCmdRaw(out, inp, "ATFCSM1", 500, checkRunning)
        return sendCmdRaw(out, inp, pidHex, timeoutMs, checkRunning)
    }

    private fun resetUdsAddressing(out: OutputStream, inp: InputStream, checkRunning: Boolean) {
        sendCmdRaw(out, inp, "ATFCSM0", 500, checkRunning)
        sendCmdRaw(out, inp, "ATCEA", 500, checkRunning)
        sendCmdRaw(out, inp, "ATCRA", 500, checkRunning)
        sendCmdRaw(out, inp, "ATSH7DF", 500, checkRunning)
    }

    // Очищает префиксы многокадровых ответов ELM327 ("00B 0:62D10D... 1:...") в сплошной HEX
    private fun extractCleanHexPayload(raw: String): String {
        val noIdx = raw.uppercase().replace(Regex("\\b[0-9A-F]:"), " ")
        return noIdx.replace(Regex("[^0-9A-F]"), "")
    }

    private fun pollTemp(out: OutputStream, inp: InputStream, pid: String, sensor: SensorType) {
        sendCmd(out, inp, "01$pid", 1000)?.let { r ->
            parseHex(r, "41", pid)?.let { h ->
                values[sensor.id] = h.substring(0, 2).toInt(16) - 40.0
            }
        }
    }

    private fun pollBmwAtf(ctx: Context, out: OutputStream, inp: InputStream) {
        val pid = Prefs.getAtfPid(ctx)
        if (pid.length < 4) return
        val expectedPrefix = if (pid.startsWith("22")) "62" + pid.substring(2) else pid
        try {
            var r = queryBmwUdsRaw(out, inp, "7E1", pid, 1300, true)
            if (r == null || r.contains("NO DATA", true)) {
                r = queryBmwUdsRaw(out, inp, "18", pid, 1300, true)
            }
            lastAtfRaw = r?.replace("\r", " ")?.replace("\n", " ")?.replace(">", "")?.trim() ?: "timeout"
            if (r != null) {
                val clean = extractCleanHexPayload(r)
                val idx = clean.indexOf(expectedPrefix)
                if (idx >= 0) {
                    val dataHex = clean.substring(idx + expectedPrefix.length)
                    val offset = Prefs.getAtfOffset(ctx)
                    val temp2 = if (dataHex.length >= 4) dataHex.substring(0, 4).toInt(16) + offset else null
                    val temp1 = if (dataHex.length >= 2) dataHex.substring(0, 2).toInt(16) + offset else null
                    val temp = when {
                        temp2 != null && temp2 in -45.0..180.0 -> temp2
                        temp1 != null && temp1 in -45.0..180.0 -> temp1
                        else -> null
                    }
                    if (temp != null) {
                        values[SensorType.ATF.id] = temp
                    }
                }
            }
        } finally {
            resetUdsAddressing(out, inp, true)
        }
    }

    private fun pollBmwCabin(ctx: Context, out: OutputStream, inp: InputStream) {
        val pid = Prefs.getCabinPid(ctx)
        if (pid.length < 4) return
        val expectedPrefix = if (pid.startsWith("22")) "62" + pid.substring(2) else pid
        try {
            val r = queryBmwUdsRaw(out, inp, "78", pid, 1300, true)
            lastCabinRaw = r?.replace("\r", " ")?.replace("\n", " ")?.replace(">", "")?.trim() ?: "timeout"
            if (r != null) {
                val clean = extractCleanHexPayload(r)
                val idx = clean.indexOf(expectedPrefix)
                if (idx >= 0) {
                    val dataHex = clean.substring(idx + expectedPrefix.length)
                    val rawVal = when {
                        dataHex.length >= 4 -> dataHex.substring(0, 4).toInt(16)
                        dataHex.length >= 2 -> dataHex.substring(0, 2).toInt(16)
                        else -> null
                    }
                    if (rawVal != null) {
                        val temp = rawVal * Prefs.getCabinScale(ctx) + Prefs.getCabinOffset(ctx)
                        if (temp in -40.0..85.0) {
                            values[SensorType.CABIN.id] = temp
                        }
                    }
                }
            }
        } finally {
            resetUdsAddressing(out, inp, true)
        }
    }

    private fun pollCustomSensor(cs: CustomSensor, out: OutputStream, inp: InputStream) {
        val pid = cs.pid.uppercase().replace(Regex("[^0-9A-F]"), "")
        if (pid.length < 4) return
        val mode = pid.substring(0, 2).toIntOrNull(16) ?: return
        val expectedPrefix = String.format(Locale.US, "%02X", (mode + 0x40) and 0xFF) + pid.substring(2)

        val rawResp = if (cs.ecu.isBlank()) {
            sendCmd(out, inp, pid, 1100)
        } else {
            val ecu = cs.ecu.uppercase().replace(Regex("[^0-9A-F]"), "").padStart(2, '0').takeLast(2)
            try {
                queryBmwUdsRaw(out, inp, ecu, pid, 1300, true)
            } finally {
                resetUdsAddressing(out, inp, true)
            }
        } ?: return

        val clean = extractCleanHexPayload(rawResp)
        val idx = clean.indexOf(expectedPrefix)
        if (idx < 0) return
        val dataHex = clean.substring(idx + expectedPrefix.length)
        val rawVal = when {
            cs.byteCount >= 2 && dataHex.length >= 4 -> dataHex.substring(0, 4).toInt(16)
            dataHex.length >= 2 -> dataHex.substring(0, 2).toInt(16)
            else -> return
        }
        values[cs.id] = rawVal * cs.scale + cs.offset
    }

    private fun sendCmd(out: OutputStream, inp: InputStream, cmd: String, timeoutMs: Long): String? =
        sendCmdRaw(out, inp, cmd, timeoutMs, true)

    private fun sendCmdRaw(out: OutputStream, inp: InputStream, cmd: String, timeoutMs: Long, checkRunning: Boolean): String? {
        while (inp.available() > 0) inp.read()
        out.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        out.flush()

        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(128)
        while ((!checkRunning || running) && System.currentTimeMillis() < deadline) {
            val avail = inp.available()
            if (avail > 0) {
                val read = inp.read(buf, 0, minOf(avail, buf.size))
                if (read > 0) {
                    val chunk = String(buf, 0, read, Charsets.US_ASCII)
                    sb.append(chunk)
                    if (chunk.contains('>')) break
                }
            } else {
                Thread.sleep(12)
            }
        }
        return sb.toString().ifBlank { null }
    }

    private fun parseHex(raw: String, modeHex: String, pidHex: String): String? {
        val clean = extractCleanHexPayload(raw)
        val marker = "$modeHex$pidHex"
        val idx = clean.indexOf(marker)
        if (idx < 0 || idx + marker.length + 2 > clean.length) return null
        return clean.substring(idx + marker.length)
    }

    // === Расчёт передачи BMW ZF 8HP50 по отношению RPM / SPEED ===
    private val zf8HpRatios = doubleArrayOf(4.714, 3.143, 2.106, 1.667, 1.285, 1.000, 0.839, 0.667)
    private val f30FinalDrives = doubleArrayOf(2.813, 3.150)

    private fun estimateZf8HpGear(rpm: Double, speedKmh: Double): Int {
        if (speedKmh < 4.0 || rpm < 600.0) return 0
        // Средняя длина окружности колеса F30 (225/45 R18 / 225/50 R17) ~ 2.01 м
        val wheelRpm = (speedKmh * 1000.0 / 60.0) / 2.01
        if (wheelRpm <= 1.0) return 0
        val overall = rpm / wheelRpm

        var bestGear = 0
        var bestErr = Double.MAX_VALUE
        for (fd in f30FinalDrives) {
            zf8HpRatios.forEachIndexed { idx, ratio ->
                val expected = ratio * fd
                val err = kotlin.math.abs(overall - expected) / expected
                if (err < bestErr) {
                    bestErr = err
                    bestGear = idx + 1
                }
            }
        }
        return if (bestErr < 0.16) bestGear else 0
    }

    // === Сканер и сброс ошибок ЭБУ (OBD-II Mode 03 / 07 / 04) ===
    private val commonDtcDesc = mapOf(
        "P0171" to "Бедная смесь (Bank 1)",
        "P0172" to "Богатая смесь (Bank 1)",
        "P0299" to "Недодув турбины (Underboost)",
        "P0234" to "Передув турбины (Overboost)",
        "P0300" to "Множественные пропуски зажигания",
        "P0301" to "Пропуск зажигания — цилиндр 1",
        "P0302" to "Пропуск зажигания — цилиндр 2",
        "P0303" to "Пропуск зажигания — цилиндр 3",
        "P0304" to "Пропуск зажигания — цилиндр 4",
        "P0420" to "Низкая эффективность катализатора",
        "P0128" to "Термостат / низкая темп. ОЖ",
        "P0087" to "Низкое давление в топливной рампе (ТНВД)",
        "P0088" to "Высокое давление в топливной рампе (ТНВД)",
        "P0101" to "Сигнал датчика расхода воздуха (MAF)",
        "P0113" to "Датчик температуры впуска (IAT)"
    )

    fun readDtcCodes(ctx: Context, onDone: (List<String>, String?) -> Unit) {
        val appCtx = ctx.applicationContext
        if (Prefs.isDemoMode(appCtx) && state != State.CONNECTED) {
            onDone(
                listOf("P0299 — Недодув турбины (Демо)", "P0420 — Эффективность катализатора (Демо)"),
                null
            )
            return
        }
        runUdsBatchProbe(appCtx, listOf("7DF" to "0300", "7DF" to "0700"), forceLive = true) { rawLog ->
            if (rawLog.startsWith("Error:") || rawLog.startsWith("Ошибка:")) {
                onDone(emptyList(), rawLog)
                return@runUdsBatchProbe
            }
            val codes = linkedSetOf<String>()
            rawLog.lines().forEach { line ->
                val ans = line.substringAfter("->", "")
                if (ans.isBlank() || ans.contains("NO DATA", true) || ans.contains("ERROR", true)) return@forEach
                val modePrefix = if (line.contains("/0700")) "47" else "43"
                parseDtcResponse(ans, modePrefix).forEach { code ->
                    val desc = commonDtcDesc[code]
                    codes.add(if (desc != null) "$code — $desc" else code)
                }
            }
            onDone(codes.toList(), null)
        }
    }

    fun clearDtcCodes(ctx: Context, onDone: (Boolean, String) -> Unit) {
        val appCtx = ctx.applicationContext
        if (Prefs.isDemoMode(appCtx) && state != State.CONNECTED) {
            onDone(true, S.t(appCtx, "Демо: ошибки очищены", "Demo: DTC codes cleared"))
            return
        }
        runUdsBatchProbe(appCtx, listOf("7DF" to "0400"), forceLive = true) { rawLog ->
            if (rawLog.startsWith("Error:") || rawLog.startsWith("Ошибка:")) {
                onDone(false, rawLog)
            } else {
                val ok = rawLog.contains("44", ignoreCase = true) || !rawLog.contains("ERROR", ignoreCase = true)
                onDone(
                    ok,
                    if (ok) S.t(appCtx, "Команда сброса ошибок выполнена (Mode 04)", "DTC clear command sent (Mode 04)")
                    else S.t(appCtx, "Не удалось сбросить ошибки: $rawLog", "Failed to clear DTCs: $rawLog")
                )
            }
        }
    }

    private fun parseDtcResponse(raw: String, modePrefix: String): List<String> {
        val clean = extractCleanHexPayload(raw)
        val out = mutableListOf<String>()
        var searchFrom = 0
        val typeChars = charArrayOf('P', 'C', 'B', 'U')
        while (searchFrom < clean.length) {
            val idx = clean.indexOf(modePrefix, searchFrom)
            if (idx < 0) break
            var pos = idx + modePrefix.length
            // Skip optional count byte on CAN responses (43 XX AAAA BBBB)
            val rem = clean.length - pos
            if (rem >= 6 && (rem % 4 == 2)) {
                pos += 2
            }
            while (pos + 4 <= clean.length) {
                val b1 = clean.substring(pos, pos + 2).toIntOrNull(16) ?: break
                val b2 = clean.substring(pos + 2, pos + 4).toIntOrNull(16) ?: break
                pos += 4
                if (b1 == 0 && b2 == 0) continue
                val prefix = typeChars[(b1 shr 6) and 0x03]
                val d1 = (b1 shr 4) and 0x03
                val d2 = b1 and 0x0F
                out.add(String.format(Locale.US, "%c%d%X%02X", prefix, d1, d2, b2))
            }
            searchFrom = pos.coerceAtLeast(idx + 2)
        }
        return out
    }
}
