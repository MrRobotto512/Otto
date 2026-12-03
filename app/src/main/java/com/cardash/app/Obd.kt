package com.cardash.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

data class VehicleData(
    val speedKmh: Float? = null,
    val rpm: Float? = null,
    val coolantC: Float? = null,
    val fuelPct: Float? = null,
    val loadPct: Float? = null,
    val throttlePct: Float? = null,
    val voltage: Float? = null,
    val intakeC: Float? = null,
    val ambientC: Float? = null,
    val oilC: Float? = null,
    val mafGs: Float? = null,
    val mapKpa: Float? = null,
    val baroKpa: Float? = null,
    val milOn: Boolean = false,
    val dtcCount: Int = 0,
) {
    /** Manifold pressure relative to atmosphere: positive = boost, negative = vacuum. */
    val boostPsi: Float? get() = mapKpa?.let { (it - (baroKpa ?: 101.3f)) * 0.145038f }
}

enum class ObdStatus { OFF, CONNECTING, CONNECTED, DEMO, ERROR }

/** Fixed-length history of one reading (about a minute at two samples a second). */
class Series(val size: Int = 120) {
    private val v = FloatArray(size)
    private var n = 0
    @Synchronized fun add(x: Float) { v[n % size] = x; n++ }
    @Synchronized fun clear() { n = 0 }
    /** Oldest to newest. */
    @Synchronized fun ordered(): FloatArray {
        val count = minOf(n, size)
        return FloatArray(count) { v[(n - count + it) % size] }
    }
}

/**
 * ELM327 OBD-II client over Bluetooth Classic (SPP). Runs a polling loop on a background
 * coroutine and publishes the latest values as Compose state. Reconnects automatically.
 */
object Obd {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    var status by mutableStateOf(ObdStatus.OFF)
    var statusText by mutableStateOf("No adapter")
    var data by mutableStateOf(VehicleData())
    var protocol by mutableStateOf("")
    /** null = not read yet. */
    var dtcs by mutableStateOf<List<String>?>(null)
    var dtcBusy by mutableStateOf(false)

    /** Vehicle identification number as reported by the car, and what it decodes to (e.g. "2016 Ford F-150"). */
    var vin by mutableStateOf<String?>(null)
    var vehicleName by mutableStateOf<String?>(null)

    val hist = listOf("rpm", "speed", "throttle", "load", "coolant", "boost", "maf", "volt", "intake", "oil").associateWith { Series() }
    /** Bumps whenever [hist] gets a new sample, so graphs redraw. */
    var histTick by mutableIntStateOf(0)
    private var lastHist = 0L

    private fun record(d: VehicleData) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHist < 500) return
        lastHist = now
        fun put(k: String, x: Float?) { if (x != null) hist[k]?.add(x) }
        put("rpm", d.rpm); put("speed", d.speedKmh?.let { if (Prefs.imperial) it * 0.621371f else it }); put("throttle", d.throttlePct); put("load", d.loadPct)
        put("coolant", d.coolantC); put("boost", d.boostPsi); put("maf", d.mafGs); put("volt", d.voltage); put("intake", d.intakeC); put("oil", d.oilC)
        histTick++
    }

    /** Mode 09 PID 02. Handles both multi-frame CAN replies and the older one-line-per-chunk form. */
    private fun readVin(): String? {
        val lines = cmd("0902", 5000).split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        val hex = if (multi.isNotEmpty()) multi.joinToString("") { it.substring(2) }.substringAfter("4902", "").drop(2)
        else lines.filter { it.contains("4902") }.joinToString("") { it.substringAfter("4902").drop(2) }
        val text = StringBuilder()
        var i = 0
        while (i + 2 <= hex.length) {
            val ch = hex.substring(i, i + 2).toIntOrNull(16)?.toChar(); i += 2
            if (ch != null && (ch in 'A'..'Z' || ch in '0'..'9')) text.append(ch)
        }
        return text.toString().takeLast(17).takeIf { it.length == 17 }
    }

    /** Looks the VIN up in the US NHTSA database to get year, make and model. */
    private fun decodeVin(v: String) {
        scope.launch {
            runCatching {
                val r = org.json.JSONObject(Nav.httpGet("https://vpic.nhtsa.dot.gov/api/vehicles/DecodeVinValues/$v?format=json"))
                    .getJSONArray("Results").getJSONObject(0)
                val name = listOf(r.optString("ModelYear"), r.optString("Make").lowercase().replaceFirstChar { it.uppercase() }, r.optString("Model"))
                    .filter { it.isNotBlank() }.joinToString(" ")
                if (name.isNotBlank() && vin == v) { vehicleName = name; Cars.matchFromName(name) }
            }
        }
    }

    var tripKm by mutableStateOf(0.0)
    var tripFuelL by mutableStateOf(0.0)
    var tripStart by mutableStateOf(System.currentTimeMillis())

    val live get() = status == ObdStatus.CONNECTED || status == ObdStatus.DEMO

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var ble: BleLink? = null
    private var inp: InputStream? = null
    private var out: OutputStream? = null
    private val pending = ConcurrentLinkedQueue<String>()
    private var appCtx: Context? = null

    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        restart()
    }

    /** Starts the loop only if it is not already running (does not drop a live connection). */
    fun ensureStarted(ctx: Context) {
        appCtx = ctx.applicationContext
        if (job?.isActive != true) restart()
    }

    /** Call after changing adapter or demo mode. */
    fun restart() {
        val ctx = appCtx ?: return
        runCatching { socket?.close() }; runCatching { ble?.close() }; ble = null
        job?.cancel()
        job = scope.launch { run(ctx) }
    }

    fun resetTrip() {
        tripKm = 0.0; tripFuelL = 0.0; tripStart = System.currentTimeMillis()
    }

    fun readDtcs() { if (live) { dtcBusy = true; pending += "READ" } }
    fun clearDtcs() { if (live) { dtcBusy = true; pending += "CLEAR" } }

    private suspend fun run(ctx: Context) {
        while (coroutineContext.isActive) {
            if (Prefs.demo) { demoLoop(); continue }
            val mac = Prefs.obdMac
            if (mac == null) {
                status = ObdStatus.OFF; statusText = "No adapter"
                delay(1000); continue
            }
            try {
                connectAndPoll(ctx, mac)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A restart closes the socket under a blocked connect, which lands here as an I/O error. That loop is
                // already cancelled and must not write its failure over the state of the one that replaced it.
                coroutineContext.ensureActive()
                status = ObdStatus.ERROR
                statusText = e.message?.takeIf { it.length < 28 } ?: "Adapter not found"
            } finally {
                runCatching { socket?.close() }; runCatching { ble?.close() }; ble = null
                socket = null
            }
            coroutineContext.ensureActive()
            data = VehicleData(); Body.data = null; dtcBusy = false; pending.clear()
            delay(4000)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectAndPoll(ctx: Context, mac: String) {
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) throw IOException("Bluetooth permission needed")
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw IOException("No Bluetooth on this device")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")

        status = ObdStatus.CONNECTING; statusText = "Connecting…"
        val dev = adapter.getRemoteDevice(mac)
        fun openClassic() {
            val s = try {
                dev.createRfcommSocketToServiceRecord(SPP).also { socket = it; it.connect() }
            } catch (e: IOException) {
                try { socket?.close() } catch (_: Exception) {}
                dev.createInsecureRfcommSocketToServiceRecord(SPP).also { socket = it; it.connect() }
            }
            inp = s.inputStream; out = s.outputStream
        }
        fun openBle() {
            val link = BleLink(ctx, dev)
            ble = link
            link.open()
            inp = link.input; out = link.output
        }
        // Adapters that offer both kinds (e.g. Veepeak) are more reliable over classic Bluetooth, so try that first.
        val type = dev.type
        val hasClassic = type == android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC || type == android.bluetooth.BluetoothDevice.DEVICE_TYPE_DUAL
        if (hasClassic) {
            try { openClassic(); android.util.Log.i("Obd", "connected over classic Bluetooth") }
            catch (e: IOException) {
                android.util.Log.w("Obd", "classic Bluetooth failed (${e.message}); trying Bluetooth LE")
                try { socket?.close() } catch (_: Exception) {}
                socket = null
                openBle()
            }
        } else openBle()
        statusText = "Reading car…"
        cmd("ATZ", 3000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) cmd(c)
        val probe = cmd("0100", 10000)
        if (parse(probe, "4100") == null) throw IOException("Ignition off?")
        protocol = cmd("ATDP").trim()
        val pn = cmd("ATDPN").trim().lastOrNull() ?: '0'
        val isCan = pn in "6789ABC"

        status = ObdStatus.CONNECTED; statusText = "Connected"
        hist.values.forEach { it.clear() }
        runCatching { readVin() }.getOrNull()?.let { v -> if (v != vin) { vin = v; vehicleName = null; decodeVin(v) } }
        val miss = HashMap<String, Int>()
        val dead = HashSet<String>()
        fun q(pid: String): IntArray? {
            if (pid in dead) return null
            val r = cmd("01$pid")
            val b = parse(r, "41$pid")
            if (b == null) {
                val n = (miss[pid] ?: 0) + 1
                miss[pid] = n
                if (n >= 3 && r.contains("NO DATA")) dead += pid
            } else miss[pid] = 0
            return b
        }

        // Body computer: only on the truck it was mapped on, and only on 11-bit 500k CAN.
        var bodyFails = if (pn == '6' && Body.supported(Cars.current)) 0 else 99
        var bodySetUp = false
        fun pollBody(): Boolean {
            try {
                cmd("ATSH" + Body.REQUEST_ID); cmd("ATCRA" + Body.REPLY_ID)
                // the reply spans several frames, so the adapter must answer the module's flow-control request
                if (!bodySetUp) { cmd("ATFCSH" + Body.REQUEST_ID); cmd("ATFCSD300000") }
                cmd("ATFCSM1")
                if (!bodySetUp) { cmd(Body.SESSION); bodySetUp = true }
                var p = Body.payload(cmd(Body.LIVE, 1500))
                if (p == null) { cmd(Body.SESSION); p = Body.payload(cmd(Body.LIVE, 1500)) }
                val decoded = p?.let { Body.decode(it) }
                Body.data = decoded
                return decoded != null
            } finally {
                // back to how the standard OBD requests expect the adapter
                cmd("ATFCSM0"); cmd("ATAR"); cmd("ATSH7DF")
            }
        }

        var cycle = 0
        var fails = 0
        var last = SystemClock.elapsedRealtime()
        while (true) {
            coroutineContext.ensureActive()
            if (Can.active) { sniff(); last = SystemClock.elapsedRealtime(); continue }
            when (pending.poll()) {
                "READ" -> { dtcs = parseDtcs(cmd("03", 5000), isCan); dtcBusy = false }
                "CLEAR" -> { cmd("04", 5000); delay(500); dtcs = parseDtcs(cmd("03", 5000), isCan); dtcBusy = false; cycle = 0 }
            }
            var d = data
            val sp = q("0D")
            val rp = q("0C")
            if (sp == null && rp == null) { if (++fails > 8) throw IOException("Lost vehicle data") } else fails = 0
            sp?.let { d = d.copy(speedKmh = it[0].toFloat()) }
            rp?.takeIf { it.size >= 2 }?.let { d = d.copy(rpm = (it[0] * 256 + it[1]) / 4f) }
            q("11")?.let { d = d.copy(throttlePct = it[0] * 100 / 255f) }
            q("04")?.let { d = d.copy(loadPct = it[0] * 100 / 255f) }
            q("10")?.takeIf { it.size >= 2 }?.let { d = d.copy(mafGs = (it[0] * 256 + it[1]) / 100f) }
            if (Prefs.turbo) q("0B")?.let { d = d.copy(mapKpa = it[0].toFloat()) }
            if (cycle % 10 == 0) {
                q("05")?.let { d = d.copy(coolantC = it[0] - 40f) }
                q("2F")?.let { d = d.copy(fuelPct = it[0] * 100 / 255f) }
                q("0F")?.let { d = d.copy(intakeC = it[0] - 40f) }
                q("46")?.let { d = d.copy(ambientC = it[0] - 40f) }
                q("5C")?.let { d = d.copy(oilC = it[0] - 40f) }
                if (Prefs.turbo) q("33")?.let { d = d.copy(baroKpa = it[0].toFloat()) }
                Regex("(\\d+\\.\\d+)").find(cmd("ATRV"))?.let { d = d.copy(voltage = it.value.toFloat()) }
            }
            if (cycle % 80 == 0) {
                q("01")?.let { d = d.copy(milOn = it[0] and 0x80 != 0, dtcCount = it[0] and 0x7F) }
            }
            data = d
            record(d)
            if (bodyFails < 5 && cycle % 3 == 1) {
                if (pollBody()) bodyFails = 0 else if (++bodyFails >= 5) android.util.Log.w("Obd", "body computer not answering; giving up until reconnect")
            }
            val now = SystemClock.elapsedRealtime()
            integrate(d, (now - last) / 1000.0)
            last = now
            cycle++
        }
    }

    /**
     * Listen-only mode for the bus recorder: the adapter reports every message on the car's network
     * until recording stops. Nothing is transmitted onto the bus while monitoring.
     */
    private suspend fun sniff() {
        statusText = "Recording bus"
        for (c in listOf("ATH1", "ATS1", "ATD0", "ATCAF0")) cmd(c)
        val i = inp ?: throw IOException("Not connected")
        val o = out ?: throw IOException("Not connected")
        o.write("ATMA\r".toByteArray()); o.flush()
        val sb = StringBuilder()
        try {
            while (Can.active) {
                coroutineContext.ensureActive()
                if (i.available() > 0) {
                    val b = i.read()
                    if (b < 0) throw IOException("Adapter disconnected")
                    when (val ch = b.toChar()) {
                        '\r', '\n' -> { if (sb.isNotEmpty()) { busLine(sb.toString()); sb.clear() } }
                        // the adapter dropped out of monitoring (usually its buffer filled): start it again
                        '>' -> { sb.clear(); o.write("ATMA\r".toByteArray()); o.flush() }
                        else -> sb.append(ch)
                    }
                } else Thread.sleep(2)
            }
        } finally {
            // any character ends monitoring; then put the adapter back the way OBD polling expects it
            runCatching {
                o.write("\r".toByteArray()); o.flush()
                val end = SystemClock.elapsedRealtime() + 1500
                while (SystemClock.elapsedRealtime() < end) {
                    if (i.available() > 0) { if (i.read() == '>'.code) break } else Thread.sleep(5)
                }
                for (c in listOf("ATCAF1", "ATH0", "ATS0")) cmd(c)
            }
            statusText = "Connected"
        }
    }

    /** One monitor line, e.g. "60D 00 06 00 00 00 00 00 00": an 11-bit message id then its data bytes. */
    private fun busLine(line: String) {
        val parts = line.trim().split(' ').filter { it.isNotEmpty() }
        if (parts.size < 2 || parts[0].length != 3) return
        val id = parts[0].toIntOrNull(16) ?: return
        val data = ByteArray(parts.size - 1)
        for (k in 1 until parts.size) data[k - 1] = (parts[k].toIntOrNull(16) ?: return).toByte()
        if (data.size <= 8) Can.onFrame(id, data)
    }

    /** Sends one command and reads up to the ELM327 '>' prompt. */
    private fun cmd(c: String, timeoutMs: Long = 2000): String {
        val i = inp ?: throw IOException("Not connected")
        val o = out ?: throw IOException("Not connected")
        while (i.available() > 0) i.read()
        o.write((c + "\r").toByteArray()); o.flush()
        val sb = StringBuilder()
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (i.available() > 0) {
                val b = i.read()
                if (b < 0) throw IOException("Adapter disconnected")
                if (b == '>'.code) break
                sb.append(b.toChar())
            } else Thread.sleep(4)
        }
        return sb.toString().uppercase()
    }

    /** Finds a response starting with [prefix] (e.g. "410C") and returns the data bytes after it. */
    private fun parse(resp: String, prefix: String): IntArray? {
        for (raw in resp.split('\r', '\n')) {
            val line = raw.replace(" ", "")
            val idx = line.indexOf(prefix)
            if (idx < 0) continue
            val hex = line.substring(idx + prefix.length)
            val n = hex.length / 2
            if (n == 0) continue
            return try { IntArray(n) { hex.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { null }
        }
        return null
    }

    private fun parseDtcs(resp: String, isCan: Boolean): List<String> {
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val frames = ArrayList<String>()
        // Multi-frame CAN replies come as "0:4304..." "1:...." — stitch them back together.
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        if (multi.isNotEmpty()) frames += multi.joinToString("") { it.substring(2) }
        else frames += lines
        val codes = LinkedHashSet<String>()
        for (f in frames) {
            val idx = f.indexOf("43")
            if (idx < 0) continue
            var hex = f.substring(idx + 2)
            if (isCan && hex.length >= 2) hex = hex.substring(2) // count byte
            var p = 0
            while (p + 4 <= hex.length) {
                val w = hex.substring(p, p + 4); p += 4
                if (w == "0000" || !w.all { it in "0123456789ABCDEF" }) continue
                val first = w[0].digitToInt(16)
                codes += "PCBU"[first shr 2].toString() + (first and 3) + w.substring(1)
            }
        }
        return codes.toList()
    }

    private fun integrate(d: VehicleData, dt: Double) {
        if (dt <= 0 || dt > 5) return
        d.speedKmh?.let { tripKm += it * dt / 3600.0 }
        d.mafGs?.let { tripFuelL += it * dt / 14.7 / 745.0 }
    }

    /** Called by GPS when OBD isn't supplying speed, so the trip meter still works. */
    fun addGpsDistance(km: Double) { if (!live) tripKm += km }

    private suspend fun demoLoop() {
        status = ObdStatus.DEMO; statusText = "Demo mode"; protocol = "Simulated data"
        vin = null; vehicleName = Cars.current.name + " (demo)"; hist.values.forEach { it.clear() }
        var t = 0.0
        var faults = listOf("P0420", "P0171")
        var coolant = 40f
        while (Prefs.demo) {
            coroutineContext.ensureActive()
            when (pending.poll()) {
                "READ" -> { delay(600); dtcs = faults; dtcBusy = false }
                "CLEAR" -> { delay(900); faults = emptyList(); dtcs = faults; dtcBusy = false }
            }
            val speed = max(0.0, 62 + 58 * sin(t / 14) + 7 * sin(t / 2.3)).toFloat()
            val accel = (58 / 14.0 * kotlin.math.cos(t / 14)).toFloat()
            val rpm = 780 + speed * 24 + 500 * abs(sin(t / 3.1)).toFloat() + max(0f, accel) * 220
            coolant = (coolant + 0.08f).coerceAtMost(91f)
            val d = VehicleData(
                speedKmh = speed, rpm = rpm, coolantC = coolant,
                fuelPct = (64 - t / 400).toFloat().coerceAtLeast(5f),
                loadPct = (22 + max(0f, accel) * 14 + speed * 0.15f).coerceIn(0f, 100f),
                throttlePct = (12 + max(0f, accel) * 16).coerceIn(0f, 100f),
                voltage = 14.1f + 0.1f * sin(t / 5).toFloat(),
                intakeC = 28f, ambientC = 19f, oilC = coolant + 6,
                mafGs = 2.6f + speed * 0.11f + max(0f, accel) * 4.5f,
                mapKpa = (38 + speed * 0.35f + max(0f, accel) * 38f).coerceIn(25f, 240f), baroKpa = 100f,
                milOn = faults.isNotEmpty(), dtcCount = faults.size,
            )
            data = d
            if (Body.supported(Cars.current)) {
                val blink = (t * 1.5).toInt() % 2 == 0
                Body.data = BodyData(
                    driverDoorOpen = speed < 4f, leftTurn = blink && (t % 60) in 20.0..26.0, rightTurn = blink && (t % 60) in 44.0..50.0,
                    fanOn = true, acOn = true, lightV = 2.9f,
                )
            } else Body.data = null
            record(d)
            if (Can.active) Can.demoTick()
            integrate(d, 0.2)
            t += 0.2
            delay(200)
        }
        data = VehicleData(); Body.data = null; dtcs = null; vehicleName = null
    }
}
