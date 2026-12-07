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
import java.io.File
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
    /** Battery voltage as the engine computer measures it. [voltage] is the adapter's own reading at the plug, which can sit lower. */
    val ecuVolts: Float? = null,
    val intakeC: Float? = null,
    val ambientC: Float? = null,
    val oilC: Float? = null,
    val mafGs: Float? = null,
    val mapKpa: Float? = null,
    val baroKpa: Float? = null,
    val milOn: Boolean = false,
    val dtcCount: Int = 0,
    /** Short- and long-term fuel trim per bank, percent. Positive = adding fuel. */
    val stft1: Float? = null,
    val ltft1: Float? = null,
    val stft2: Float? = null,
    val ltft2: Float? = null,
    /** Oxygen sensors after the catalytic converters, volts. */
    val o2b1s2: Float? = null,
    val o2b2s2: Float? = null,
    /** Seconds since the engine was started. */
    val runtimeS: Float? = null,
    /** Commanded EVAP purge, percent. */
    val purgePct: Float? = null,
) {
    /** Manifold pressure relative to atmosphere: positive = boost, negative = vacuum. */
    val boostPsi: Float? get() = mapKpa?.let { (it - (baroKpa ?: 101.3f)) * 0.145038f }
    /** The battery voltage the checks and tiles use: the engine computer's own figure when it gives one, otherwise the
     *  adapter's reading at the plug (which sat about 0.75 V lower on both trucks; docs/CHECKS.md section 2). */
    val battV: Float? get() = ecuVolts ?: voltage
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

    val hist = listOf("rpm", "speed", "throttle", "load", "coolant", "boost", "maf", "volt", "intake", "oil", "trim1", "trim2").associateWith { Series() }
    /** Bumps whenever [hist] gets a new sample, so graphs redraw. */
    var histTick by mutableIntStateOf(0)
    private var lastHist = 0L

    private fun record(d: VehicleData) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHist < 500) return
        lastHist = now
        fun put(k: String, x: Float?) { if (x != null) hist[k]?.add(x) }
        put("rpm", d.rpm); put("speed", d.speedKmh?.let { if (Prefs.imperial) it * 0.621371f else it }); put("throttle", d.throttlePct); put("load", d.loadPct)
        Diag.watch(d); Trans.watch(d)
        put("coolant", d.coolantC); put("boost", d.boostPsi); put("maf", d.mafGs); put("volt", d.battV); put("intake", d.intakeC); put("oil", d.oilC); put("trim1", d.ltft1); put("trim2", d.ltft2)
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

    /** The truck is off: the link is closed and only looks at the adapter now and then. See [Power]. */
    var asleep by mutableStateOf(false)
        private set
    @Volatile private var reached = false
    /** The engine computer is silent and the battery is not at charging level. */
    private class KeyOff(msg: String) : IOException(msg)
    private const val CHARGING_V = 13.2f

    private fun sleepLink(on: Boolean) {
        if (asleep == on) return
        asleep = on
        if (on) Trans.direct = false
        Power.sleeping(on)
    }
    private fun volts(): Float? = Regex("(\\d+\\.\\d+)").find(cmd("ATRV"))?.value?.toFloat()
    /** Silence from the engine computer means key off unless the alternator is plainly charging. */
    private fun silent(msg: String): IOException {
        val v = runCatching { volts() }.getOrNull()
        return if (v != null && v >= CHARGING_V) IOException(msg) else KeyOff(msg)
    }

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
        Diag.init(ctx.applicationContext); Can.load(ctx.applicationContext); Trans.init(ctx.applicationContext); Health.init(ctx.applicationContext); MisfireWatch.init(ctx.applicationContext); Power.register(ctx)
        restart()
    }

    /** Starts the loop only if it is not already running (does not drop a live connection). */
    fun ensureStarted(ctx: Context) {
        appCtx = ctx.applicationContext
        Diag.init(ctx.applicationContext); Can.load(ctx.applicationContext); Trans.init(ctx.applicationContext); Health.init(ctx.applicationContext); MisfireWatch.init(ctx.applicationContext); Power.register(ctx)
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
    /** Full fault scan: every kind of engine code, freeze frame, monitors and the other modules. Result goes to [Diag]. */
    fun requestScan() { pending += "SCAN" }
    fun requestMode06() { pending += "M06" }
    fun requestTransProbe() { pending += "TPROBE" }
    fun requestBodySweep() { pending += "BSWEEP" }
    fun requestClimateSweep() { pending += "CSWEEP" }
    fun requestClimateListen() { pending += "CLISTEN" }
    fun requestVentDoors() { pending += "VDOORS" }

    private suspend fun run(ctx: Context) {
        var misses = 0
        var sleptAt = 0L
        while (coroutineContext.isActive) {
            if (Prefs.demo) { sleepLink(false); demoLoop(); continue }
            val mac = Prefs.obdMac
            if (mac == null) {
                sleepLink(false)
                status = ObdStatus.OFF; statusText = "No adapter"
                delay(1000); continue
            }
            if (asleep) {
                status = ObdStatus.OFF; statusText = "Asleep · key off"
                // look often just after key off, then rarely
                val now = SystemClock.elapsedRealtime()
                val next = now + if (now - sleptAt < 600_000) 30_000 else 150_000
                Power.schedule(next)
                val k = Power.kick
                while (Power.kick == k && SystemClock.elapsedRealtime() < next) delay(500)
                if (Power.kick == k) {
                    // a scheduled look: only the adapter's own voltage reading, nothing is sent to the truck
                    val v = try { openLink(ctx, mac); cmd("ATE0", 1500); volts() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    runCatching { socket?.close() }; runCatching { ble?.close() }; ble = null; socket = null
                    coroutineContext.ensureActive()
                    if (v == null || v < CHARGING_V) continue
                }
                // otherwise something suggested the truck is on (movement, a touch, the screen, a charger): try properly
            }
            reached = false
            var off = false
            try {
                connectAndPoll(ctx, mac)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A restart closes the socket under a blocked connect, which lands here as an I/O error. That loop is
                // already cancelled and must not write its failure over the state of the one that replaced it.
                coroutineContext.ensureActive()
                android.util.Log.w("Obd", "link ended: ${e.message}")
                status = ObdStatus.ERROR
                statusText = e.message?.takeIf { it.length < 28 } ?: "Adapter not found"
                if (reached) misses = 0
                // key off, or the adapter cannot be found three times running (tablet away from the truck)
                off = e is KeyOff || (!reached && ++misses >= 3)
            } finally {
                runCatching { socket?.close() }; runCatching { ble?.close() }; ble = null
                socket = null
            }
            coroutineContext.ensureActive()
            data = VehicleData(); Body.reset(); Climate.read = null; Climate.sensors = null; Climate.rearDefrost = null; Climate.rearDial = null; dtcBusy = false; pending.clear(); Diag.finishScan(null)
            if (off && !asleep) { sleptAt = SystemClock.elapsedRealtime(); sleepLink(true) }
            if (asleep) continue
            delay(4000)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openLink(ctx: Context, mac: String) {
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) throw IOException("Bluetooth permission needed")
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw IOException("No Bluetooth on this device")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")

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
    }

    private suspend fun connectAndPoll(ctx: Context, mac: String) {
        status = ObdStatus.CONNECTING; statusText = "Connecting…"
        openLink(ctx, mac)
        statusText = "Reading car…"
        cmd("ATZ", 3000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) cmd(c)
        val probe = cmd("0100", 10000)
        if (parse(probe, "4100") == null) throw silent("Ignition off?")
        protocol = cmd("ATDP").trim()
        val pn = cmd("ATDPN").trim().lastOrNull() ?: '0'
        val isCan = pn in "6789ABC"

        status = ObdStatus.CONNECTED; statusText = "Connected"; Health.linkUp()
        reached = true; sleepLink(false)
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
        /** Talks to one control module by address, then puts the adapter back to standard OBD addressing. */
        fun <T> module(req: String, rep: String, block: () -> T): T {
            try {
                cmd("ATSH$req"); cmd("ATCRA$rep")
                // replies can span several frames, so the adapter must answer the module's flow-control request
                cmd("ATFCSH$req"); cmd("ATFCSD300000"); cmd("ATFCSM1")
                return block()
            } finally {
                cmd("ATFCSM0"); cmd("ATAR"); cmd("ATSH7DF")
            }
        }
        fun pollBody(): Boolean = module(Body.REQUEST_ID, Body.REPLY_ID) {
            if (!bodySetUp) { cmd(Body.SESSION); bodySetUp = true }
            var p = Body.payload(cmd(Body.LIVE, 1500))
            if (p == null) { cmd(Body.SESSION); p = Body.payload(cmd(Body.LIVE, 1500)) }
            val decoded = p?.let { Body.decode(it) }
            Body.asked = decoded; Body.publish()
            decoded != null
        }
        /**
         * Read test for finding the tire pressures: asks the body computer for each of its live-data blocks in turn
         * (the same kind of read request as the door and lamp block, 21 xx) and saves every answer to a file.
         * Nothing is written to the module.
         */
        fun bodySweep(): String {
            val sb = StringBuilder("Body computer read test\n")
            var hits = 0
            module(Body.REQUEST_ID, Body.REPLY_ID) {
                cmd(Body.SESSION)
                for (id in 1..0xFF) {
                    val r = cmd(String.format("21%02X", id), 1200).trim().replace('\r', '|').replace('\n', '|')
                    val ok = r.replace(" ", "").contains(String.format("61%02X", id))
                    if (ok) hits++
                    sb.append(String.format("21%02X", id)).append(if (ok) " OK " else " -- ").append(r).append('\n')
                    if (id % 16 == 0) Tires.status = "Reading the body computer… ${id * 100 / 255}%"
                }
            }
            bodySetUp = false
            val f = Can.logDir?.let { File(it, "armada-body-sweep-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".txt") }
            val saved = f != null && runCatching { f.writeText(sb.toString()) }.isSuccess
            return if (saved) "Read test done: $hits answers saved" else "Read test done: $hits answers, but they could not be saved"
        }
        /**
         * Read test for finding where the climate settings are reported: asks the climate module for each of its
         * live-data pages in turn (21 xx, the same kind of read request as the one page the bus recorder already
         * reads) and saves every answer to a file. No session change is asked for and nothing is written.
         */
        fun climateSweep(): String {
            val sb = StringBuilder("Climate module read test\n")
            var hits = 0
            module("744", "764") {
                for (id in 1..0xFF) {
                    val r = cmd(String.format("21%02X", id), 1200).trim().replace('\r', '|').replace('\n', '|')
                    val ok = r.replace(" ", "").contains(String.format("61%02X", id))
                    if (ok) hits++
                    sb.append(String.format("21%02X", id)).append(if (ok) " OK " else " -- ").append(r).append('\n')
                    if (id % 16 == 0) Climate.status = "Climate read… ${id * 100 / 255}%"
                }
            }
            val f = Can.logDir?.let { File(it, "armada-climate-sweep-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".txt") }
            val saved = f != null && runCatching { f.writeText(sb.toString()) }.isSuccess
            return if (saved) "Climate read: $hits pages saved" else "Climate read: $hits pages, not saved"
        }
        fun stamp() = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        /** Listens to the network for [ms] and returns the lines heard. Nothing is transmitted. */
        fun monitor(ms: Long): List<String> {
            val i = inp ?: throw IOException("Not connected")
            val o = out ?: throw IOException("Not connected")
            val lines = ArrayList<String>(); val sb = StringBuilder()
            while (i.available() > 0) i.read()
            o.write("ATMA\r".toByteArray()); o.flush()
            val end = SystemClock.elapsedRealtime() + ms
            try {
                while (SystemClock.elapsedRealtime() < end) {
                    if (i.available() > 0) {
                        val b = i.read()
                        if (b < 0) throw IOException("Adapter disconnected")
                        when (val ch = b.toChar()) {
                            '\r', '\n' -> { if (sb.isNotEmpty()) { if (lines.size < 4000) lines += sb.toString(); sb.clear() } }
                            // the adapter dropped out of monitoring (usually its buffer filled): start it again
                            '>' -> { sb.clear(); o.write("ATMA\r".toByteArray()); o.flush() }
                            else -> sb.append(ch)
                        }
                    } else Thread.sleep(2)
                }
            } finally {
                // any character ends monitoring
                o.write("\r".toByteArray()); o.flush()
                val stop = SystemClock.elapsedRealtime() + 1500
                while (SystemClock.elapsedRealtime() < stop) { if (i.available() > 0) { if (i.read() == '>'.code) break } else Thread.sleep(5) }
            }
            return lines
        }
        /**
         * The climate settings the Armada broadcasts (docs/CHECKS.md 5d): listens for 54A and 54B for a quarter of a
         * second, then puts the adapter back to normal readings. Listen-only: nothing is transmitted.
         */
        fun climateGlance(rear: Boolean) {
            try {
                for (c in listOf("ATH1", "ATS1", "ATCAF0") + if (rear) listOf("ATCF35D", "ATCM7FF") else listOf("ATCF54A", "ATCM7FE")) cmd(c)
                if (rear) Climate.heardRear(monitor(260)) else Climate.heard(monitor(260))
            } finally {
                for (c in listOf("ATCAF1", "ATH0", "ATS0", "ATCRA", "ATAR")) cmd(c)
            }
            // the engine must still answer afterwards; if it does not, the adapter did not come back: stop listening for good
            if (parse(cmd("010C"), "410C") == null && parse(cmd("010C"), "410C") == null) {
                Climate.liveBroken = true; Climate.read = null
                throw IOException("Reconnecting: the adapter did not return from listening")
            }
        }
        /**
         * Signals a vehicle pack says can be overheard (doors, lamps): listens for one message for a quarter of a
         * second, the same way as the climate glance, then puts the adapter back. Listen-only: nothing is transmitted.
         */
        val listenFor = if (pn == '6') Listen.frames(Packs.forCar(Cars.current)) else emptyList()
        val listened = Listen.State()
        var listens = 0
        fun packGlance() {
            val f = listenFor[listens++ % listenFor.size]
            try {
                for (c in listOf("ATH1", "ATS1", "ATCAF0", "ATCF" + String.format("%03X", f.id), "ATCM7FF")) cmd(c)
                listened.heard(f, monitor(260))
            } finally {
                for (c in listOf("ATCAF1", "ATH0", "ATS0", "ATCRA", "ATAR")) cmd(c)
            }
            // the engine must still answer afterwards; if it does not, the adapter did not come back: stop listening for good
            if (parse(cmd("010C"), "410C") == null && parse(cmd("010C"), "410C") == null) {
                Listen.broken = true; Body.heard = emptyMap(); Body.publish()
                throw IOException("Reconnecting: the adapter did not return from listening")
            }
            Body.heard = listened.all(); Body.publish()
        }
        /** The climate module's sensors where the pack reads them: one read request to the page the pack names. Nothing is written. */
        val sensorPage = if (pn == '6') Climate.sensorPage(Cars.current) else null
        var sensorFails = if (sensorPage != null) 0 else 99
        var sensorSetUp = false
        fun pollSensors(): Boolean {
            val (m, page) = sensorPage ?: return false
            return module(m.request, m.reply) {
                if (!sensorSetUp) { m.session?.let { cmd(it) }; sensorSetUp = true }
                var v = Climate.sensorsIn(cmd(page.read, 1500), page)
                if (v == null && m.session != null) { cmd(m.session); v = Climate.sensorsIn(cmd(page.read, 1500), page) }
                Climate.sensors = v
                v != null
            }
        }
        /**
         * The pack's other readings, for the list on the Vehicle page: up to eight read requests to one module a round,
         * then on to the next. A module that does not answer is left after one try; twenty empty rounds end it.
         */
        val readJobs = if (pn == '6') Readings.jobs(Packs.forCar(Cars.current)) else emptyList()
        var readAt = 0
        var readEmpty = 0
        val readOpened = HashSet<String>()
        fun readSome(m: PackModule, took: () -> Unit) {
            var got = 0
            run {
                var n = 0
                while (n < 8 && readJobs[readAt % readJobs.size].module === m) {
                    val j = readJobs[readAt % readJobs.size]
                    var p = Body.payload(cmd(j.page.read, 1500), j.page.answer)
                    if (p == null && got == 0 && n == 0 && m.session != null) { cmd(m.session); p = Body.payload(cmd(j.page.read, 1500), j.page.answer) }
                    readAt++; n++
                    if (p == null) {
                        // not answering: skip the rest of this module for this round
                        if (got == 0) while (readAt % readJobs.size != 0 && readJobs[readAt % readJobs.size].module === m) readAt++
                        break
                    }
                    got++; took()
                    Readings.took(Readings.decode(j, p))
                }
            }
        }
        val readSilent = HashMap<String, Int>()
        fun pollReadings() {
            // a module that stayed silent three rounds running is left alone until the next connection
            var skip = 0
            while (skip++ < readJobs.size && readJobs[readAt % readJobs.size].module.let { (readSilent[it.request] ?: 0) >= 3 || !Readings.wants(it.name) }) readAt++
            val m = readJobs[readAt % readJobs.size].module
            if (!Readings.wants(m.name)) return // nothing on screen belongs to another module
            if ((readSilent[m.request] ?: 0) >= 3) { if (++readEmpty == 20) Readings.note = "The modules are not answering on this vehicle"; return }
            var got = 0
            module(m.request, m.reply) {
                // a module the pack says must be put back to normal (the QX56 engine computer stops answering the
                // everyday speed and rpm requests while its session is open) gets the session each visit and is
                // returned to normal before leaving; the others keep theirs
                if (m.leave != null || readOpened.add(m.request)) m.session?.let { cmd(it) }
                try { readSome(m) { got++ } } finally { m.leave?.let { cmd(it) } }
            }
            if (got > 0) { readEmpty = 0; readSilent.remove(m.request) } else {
                readSilent[m.request] = (readSilent[m.request] ?: 0) + 1
                if (++readEmpty == 20) Readings.note = "The modules are not answering on this vehicle"
            }
        }
        /**
         * Engine torque for the Performance view (docs/CHECKS.md 5g): one read request to the page the pack names,
         * each round while that view is open. Five rounds without an answer end it until the next connection.
         */
        MisfireWatch.linkUp()
        val perfJob = if (pn == '6') PerfRules.torqueJob(Packs.forCar(Cars.current)) else null
        var perfFails = 0
        val shiftJob = if (pn == '6') ShiftRules.job(Packs.forCar(Cars.current)) else null
        fun readPage(job: Pair<PackModule, PackPage>): IntArray? {
            val (m, page) = job
            return module(m.request, m.reply) {
                if (m.leave != null || readOpened.add(m.request)) m.session?.let { cmd(it) }
                try {
                    var p = Body.payload(cmd(page.read, 1500), page.answer)
                    if (p == null && m.session != null) { cmd(m.session); p = Body.payload(cmd(page.read, 1500), page.answer) }
                    p
                } finally { m.leave?.let { cmd(it) } }
            }
        }
        /** The same read serves the Performance section (torque) and the Drivetrain section's shifting panel (4a); one page shared is read once. */
        fun pollPerf(rpm: Float?) {
            val torque = perfJob.takeIf { Perf.watching }
            val shift = shiftJob.takeIf { Trans.open && !Trans.direct }
            if (shift == null) Trans.shifting = null
            if ((torque == null && shift == null) || perfFails >= 5) return
            val pT = torque?.let { readPage(it) }
            val pS = shift?.let { if (torque != null && torque.first.request == it.first.request && torque.second.read == it.second.read) pT else readPage(it) }
            if ((torque != null && pT == null) || (shift != null && pS == null)) {
                if (++perfFails >= 5) { Perf.note = "The transmission computer is not answering, so torque is not read"; Trans.shiftNote = "The transmission computer is not answering, so its readings are not shown" }
            } else { perfFails = 0; Perf.note = null; Trans.shiftNote = null }
            if (torque != null) Perf.torque(pT?.let { PerfRules.torque(torque.second, it) }, rpm)
            if (shift != null) Trans.shifting = pS?.let { ShiftRules.view(shift.second, it) }
        }
        /** The rear temperature dial: one read request (21 02) to the climate module, the one the bus recorder already uses. Nothing is written. */
        fun pollRearDial(): Boolean = module("744", "764") {
            val v = ClimateBus.rearDial(ClimateTests.page(cmd("2102", 1500)))
            Climate.rearDial = v
            v != null
        }
        /**
         * Listen test (checklist C12): hears whether the climate computer broadcasts its settings and whether a head
         * unit sends button presses, by listening for six message ids, then for anything at all so that hearing none
         * of them means something. Listen-only: the adapter transmits nothing. Every line heard is saved to a file.
         */
        fun climateListen(): String {
            val sb = StringBuilder("Climate listen test, ${Cars.current.name}. Nothing was sent.\n")
            val counts = HashMap<Int, Int>()
            for (c in listOf("ATH1", "ATS1", "ATD0", "ATCAF0")) cmd(c)
            fun pass(title: String, filter: String, mask: String, ms: Long): List<String> {
                cmd("ATCF$filter"); cmd("ATCM$mask")
                val l = monitor(ms)
                sb.append("-- ").append(title).append(": ").append(l.size).append(" lines\n")
                l.take(600).forEach { sb.append(it).append('\n') }
                return l
            }
            Climate.testNote = "Listening… change the driver temperature one step now"
            val heard = pass("540 to 54F", "540", "7F0", 14000) + pass("35D", "35D", "7FF", 3000) + pass("625", "625", "7FF", 3000)
            for (l in heard) ClimateTests.frameId(l)?.let { if (it in ClimateTests.LISTEN_IDS) counts[it] = (counts[it] ?: 0) + 1 }
            Climate.testNote = "Listening to everything for a moment…"
            val all = pass("everything", "000", "000", 3000).mapNotNull { ClimateTests.frameId(it) }.toSet()
            val result = ClimateTests.listenSummary(counts, all.size)
            sb.append(result).append("\nKinds heard in the last pass: ").append(all.sorted().joinToString(" ") { String.format("%03X", it) }).append('\n')
            val f = Can.logDir?.let { File(it, "${Cars.current.id}-climate-listen-${stamp()}.txt") }
            val saved = f != null && runCatching { f.writeText(sb.toString()) }.isSuccess
            return result + if (saved) "" else " (not saved)"
        }
        /**
         * Vent door test (checklist C13): names each air direction in turn and, while the driver sets it, reads the
         * climate page the recorder already reads (21 02), which carries the mode-door and defrost-door positions.
         * Read-only: nothing is written to the module. Every reading is saved to a file.
         */
        fun ventDoors(): String {
            val sb = StringBuilder("ms,step,reply\n")
            val t0 = SystemClock.elapsedRealtime()
            val mode = ArrayList<List<Int>>(); val defrost = ArrayList<List<Int>>()
            var n = 0
            module("744", "764") {
                var opened = false
                for ((k, step) in ClimateTests.STEPS.withIndex()) {
                    val m = ArrayList<Int>(); val d = ArrayList<Int>()
                    val end = SystemClock.elapsedRealtime() + 12000
                    Climate.asking = true
                    while (SystemClock.elapsedRealtime() < end) {
                        Climate.testNote = "Set the air to ${step.label.uppercase()} now  ·  ${(end - SystemClock.elapsedRealtime()) / 1000 + 1} s  ·  step ${k + 1} of ${ClimateTests.STEPS.size}"
                        val r = cmd("2102", 1500)
                        var p = ClimateTests.page(r)
                        // the module answers its pages only once its diagnostic session is open, as the recorder does
                        if (p == null && !opened) { cmd(Body.SESSION); opened = true; p = ClimateTests.page(cmd("2102", 1500)) }
                        if (p != null && p.size > ClimateTests.DEFROST_BYTE) {
                            m += p[ClimateTests.MODE_BYTE]; d += p[ClimateTests.DEFROST_BYTE]; n++
                            sb.append(SystemClock.elapsedRealtime() - t0).append(',').append(step.name).append(',').append(p.joinToString("") { String.format("%02X", it) }).append('\n')
                        }
                        Thread.sleep(150)
                    }
                    mode += m; defrost += d
                }
            }
            Climate.asking = false
            if (n == 0) return "Vent door test: the climate module did not answer"
            val result = ClimateTests.doorSummary(mode)
            sb.append("# ").append(result).append("\n# defrost door ").append(ClimateTests.doorSummary(defrost).removePrefix("mode door ")).append('\n')
            val f = Can.logDir?.let { File(it, "armada-ventdoors-${stamp()}.csv") }
            val saved = f != null && runCatching { f.writeText(sb.toString()) }.isSuccess
            return "Vent doors: $n readings" + (if (saved) " saved, " else " not saved, ") + result
        }
        /** Monitor test results (mode 06), asked of the engine computer directly so no other module's answer mixes in. */
        fun readMode06(): List<M06> {
            if (pn != '6') return emptyList()
            return module("7E0", "7E8") {
                val mids = ArrayList<Int>()
                var base = 0
                while (base <= 0xE0) {
                    val b = parse(cmd(String.format("06%02X", base), 2000), String.format("46%02X", base)) ?: break
                    mids += Mode06.supported(base, b)
                    if (b.size < 4 || b[3] and 1 == 0) break
                    base += 0x20
                }
                mids.take(48).flatMap { mid -> Mode06.parse(Diag.stitched(cmd(String.format("06%02X", mid), 3000)), mid) }
            }
        }
        /**
         * The misfire monitors only, for the misfire watch (docs/CHECKS.md 5h): which of A1 to AD the engine computer
         * has (asked once a connection), then one read request for each.
         */
        var watchMids: List<Int>? = null
        fun readMisfire(): List<M06> = module("7E0", "7E8") {
            val mids = watchMids ?: parse(cmd("06A0", 2000), "46A0")?.let { b -> Mode06.supported(0xA0, b).filter { it in 0xA1..0xAD } }?.also { watchMids = it }
            mids.orEmpty().flatMap { mid -> Mode06.parse(Diag.stitched(cmd(String.format("06%02X", mid), 3000)), mid) }
        }
        fun fullScan(): ScanResult {
            val faults = ArrayList<Fault>()
            fun engine(mode: String, reply: String, state: String, label: String): List<String> {
                Diag.scanStep = "Engine: $label codes"
                val codes = parseDtcs(cmd(mode, 5000), isCan, reply)
                codes.forEach { c -> if (faults.none { it.code == c }) faults += Fault(c, "Engine", state) }
                return codes
            }
            val stored = engine("03", "43", "Stored", "stored")
            engine("07", "47", "Pending", "pending")
            engine("0A", "4A", "Permanent", "permanent")
            dtcs = stored
            Diag.scanStep = "Engine: freeze frame"
            fun ff(pid: String) = parse(cmd("02${pid}00"), "42${pid}00")
            fun trim(pid: String) = ff(pid)?.let { (it[0] - 128) * 100f / 128f }
            val ffCode = ff("02")?.takeIf { it.size >= 2 && (it[0] != 0 || it[1] != 0) }
            val freeze = ffCode?.let { c ->
                FreezeFrame(
                    Diag.codeText(c[0], c[1]), ff("0C")?.takeIf { it.size >= 2 }?.let { (it[0] * 256 + it[1]) / 4f }, ff("0D")?.let { it[0].toFloat() },
                    ff("04")?.let { it[0] * 100f / 255f }, ff("05")?.let { it[0] - 40f }, trim("06"), trim("07"), trim("08"), trim("09"), ff("0B")?.let { it[0].toFloat() },
                    ff("03")?.let { when { it[0] and 2 != 0 -> "Closed loop"; it[0] and 1 != 0 -> "Open loop (cold)"; it[0] and 4 != 0 -> "Open loop (load)"; it[0] and 24 != 0 -> "Fault mode"; else -> null } },
                )
            }
            Diag.scanStep = "Engine: readiness monitors"
            val m = parse(cmd("0101"), "4101")
            Diag.scanStep = "Engine: monitor test results"
            Diag.gotMode06(runCatching { readMode06() }.getOrDefault(emptyList()))
            val engineCount = faults.size
            val checked = ArrayList<Pair<String, String>>()
            checked += "Engine" to (if (engineCount == 0) "No codes" else "$engineCount code${if (engineCount > 1) "s" else ""}")
            if (pn == '6') for (md in Diag.modules(Cars.current)) {
                Diag.scanStep = md.name
                val found = runCatching { Diag.moduleFaults(md.name, md.service, module(md.req, md.rep) { cmd("10C0"); cmd(md.service, 3000) }) }.getOrNull()
                checked += md.name to (when { found == null -> "No answer"; found.isEmpty() -> "No codes"; else -> "${found.size} code${if (found.size > 1) "s" else ""}" })
                if (found != null) faults += found
            }
            return ScanResult(System.currentTimeMillis(), faults, freeze, m?.let { Diag.monitors(it) } ?: emptyList(), checked, m?.let { it[0] and 0x80 != 0 } ?: false)
        }

        var cycle = 0
        var glances = 0
        var rearFails = if (pn == '6' && Cars.current.id == "armada") 0 else 99
        var fails = 0
        var last = SystemClock.elapsedRealtime()
        while (true) {
            coroutineContext.ensureActive()
            if (Can.active) { if (Can.asking && pn == '6') ask() else sniff(); last = SystemClock.elapsedRealtime(); continue }
            if (Trans.direct && Cars.current.id == "armada") {
                try { transLive() } finally { Trans.directStopped() }
                // the adapter is set up for the other diagnostic line: start the link again from scratch
                throw IOException("Reconnecting after reading the transmission")
            }
            when (pending.poll()) {
                "READ" -> { dtcs = parseDtcs(cmd("03", 5000), isCan); dtcBusy = false }
                "CLEAR" -> { cmd("04", 5000); delay(500); dtcs = parseDtcs(cmd("03", 5000), isCan); dtcBusy = false; cycle = 0; if (Diag.open) { Diag.scanning = true; pending += "SCAN" } }
                "SCAN" -> { var r: ScanResult? = null; try { r = fullScan() } finally { Diag.finishScan(r) } }
                "M06" -> Diag.gotMode06(runCatching { readMode06() }.getOrDefault(emptyList()))
                "BSWEEP" -> Tires.done(runCatching { bodySweep() }.getOrElse { "The read test stopped: ${it.message}" })
                "CSWEEP" -> Climate.done(runCatching { climateSweep() }.getOrElse { "Climate read stopped: ${it.message}" })
                "VDOORS" -> Climate.testDone(runCatching { ventDoors() }.getOrElse { "Vent door test stopped: ${it.message}" })
                "CLISTEN" -> {
                    Climate.testDone(runCatching { climateListen() }.getOrElse { "Climate listen stopped: ${it.message}" })
                    // the adapter was left set up for listening: start the link again from scratch
                    throw IOException("Reconnecting after the listen test")
                }
                "TPROBE" -> {
                    Trans.probeDone(transProbe())
                    // the adapter is now set up for the other diagnostic line: start the link again from scratch
                    throw IOException("Reconnecting after the transmission test")
                }
            }
            if (Diag.quick) {
                // battery, alternator, throttle and air-flow tests: only engine speed and the one reading the test is
                // about, several times a second, so a cranking dip or a throttle dropout of a second is not missed.
                // The engine computer may not answer while the starter turns; the adapter's own voltage reading still does.
                var e = data
                q("0C")?.takeIf { it.size >= 2 }?.let { e = e.copy(rpm = (it[0] * 256 + it[1]) / 4f) }
                when (Diag.quickMode) {
                    2 -> q("11")?.let { e = e.copy(throttlePct = it[0] * 100 / 255f) }
                    3 -> q("10")?.takeIf { it.size >= 2 }?.let { e = e.copy(mafGs = (it[0] * 256 + it[1]) / 100f) }
                    else -> Regex("(\\d+\\.\\d+)").find(cmd("ATRV"))?.let { e = e.copy(voltage = it.value.toFloat()) }
                }
                data = e
                record(e)
                last = SystemClock.elapsedRealtime()
                continue
            }
            var d = data
            val sp = q("0D")
            val spAt = SystemClock.elapsedRealtime()
            val rp = q("0C")
            if (sp == null && rp == null) { if (++fails > 8) throw silent("Lost vehicle data") } else fails = 0
            sp?.let { d = d.copy(speedKmh = it[0].toFloat()) }
            rp?.takeIf { it.size >= 2 }?.let { d = d.copy(rpm = (it[0] * 256 + it[1]) / 4f) }
            q("11")?.let { d = d.copy(throttlePct = it[0] * 100 / 255f) }
            q("04")?.let { d = d.copy(loadPct = it[0] * 100 / 255f) }
            q("10")?.takeIf { it.size >= 2 }?.let { d = d.copy(mafGs = (it[0] * 256 + it[1]) / 100f) }
            if (Prefs.turbo) q("0B")?.let { d = d.copy(mapKpa = it[0].toFloat()) }
            if (Diag.fast || cycle % 10 == 0) {
                fun trim(pid: String) = q(pid)?.let { (it[0] - 128) * 100f / 128f }
                d = d.copy(stft1 = trim("06"), ltft1 = trim("07"), stft2 = trim("08"), ltft2 = trim("09"), o2b1s2 = q("15")?.let { it[0] / 200f }, o2b2s2 = q("19")?.let { it[0] / 200f })
            }
            if (cycle % 10 == 0) {
                q("05")?.let { d = d.copy(coolantC = it[0] - 40f) }
                q("2F")?.let { d = d.copy(fuelPct = it[0] * 100 / 255f) }
                q("0F")?.let { d = d.copy(intakeC = it[0] - 40f) }
                q("1F")?.takeIf { it.size >= 2 }?.let { d = d.copy(runtimeS = it[0] * 256f + it[1]) }
                q("2E")?.let { d = d.copy(purgePct = it[0] * 100 / 255f) }
                q("46")?.let { d = d.copy(ambientC = it[0] - 40f) }
                q("5C")?.let { d = d.copy(oilC = it[0] - 40f) }
                if (Prefs.turbo) q("33")?.let { d = d.copy(baroKpa = it[0].toFloat()) }
                Regex("(\\d+\\.\\d+)").find(cmd("ATRV"))?.let { d = d.copy(voltage = it.value.toFloat()) }
                q("42")?.takeIf { it.size >= 2 }?.let { d = d.copy(ecuVolts = (it[0] * 256 + it[1]) / 1000f) }
            }
            if (cycle % 40 == 0) {
                q("01")?.let { d = d.copy(milOn = it[0] and 0x80 != 0, dtcCount = it[0] and 0x7F) }
            }
            data = d
            record(d)
            Health.feed(d)
            sp?.let { Perf.speed(spAt / 1000.0, it[0].toFloat()) }
            Perf.drive(d.runtimeS)
            if (Perf.watching) {
                q("0E")?.let { Perf.timing = it[0] / 2f - 64f }
            }
            pollPerf(if (rp != null) d.rpm else null)
            MisfireWatch.seen(d)
            if (pn == '6' && MisfireWatch.due(SystemClock.elapsedRealtime(), d)) MisfireWatch.took(readMisfire(), d, SystemClock.elapsedRealtime(), System.currentTimeMillis())
            if (bodyFails < 5 && cycle % 3 == 1) {
                if (pollBody()) bodyFails = 0 else if (++bodyFails >= 5) android.util.Log.w("Obd", "body computer not answering; giving up until reconnect")
            }
            if (pn == '6' && Cars.current.id == "armada" && !Climate.liveBroken && cycle % (if (Climate.eager) 3 else 6) == 2) climateGlance(glances++ % 3 == 2)
            if (listenFor.isNotEmpty() && !Listen.broken && cycle % 3 == 0) packGlance()
            if (Readings.watching && readJobs.isNotEmpty() && readEmpty < 20) pollReadings() else if (!Readings.watching) readEmpty = 0
            if (sensorFails < 5 && cycle % (if (Climate.watching) 4 else 16) == 1) { if (pollSensors()) sensorFails = 0 else if (++sensorFails >= 5) Climate.sensors = null }
            if (rearFails < 5 && cycle % (if (Climate.eager) 4 else 16) == 3) { if (pollRearDial()) rearFails = 0 else rearFails++ }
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

    /**
     * Reads the Armada's transmission computer for as long as direct readings are switched on
     * on the transmission page. The computer sits on the single-wire diagnostic line, and the
     * adapter can only work one line at a time, so engine data stops until this returns. Every
     * request is a read of one value; the quick-changing ones are read each round and the slow
     * ones take turns. Each round is also written to a file in the recordings folder.
     */
    private suspend fun transLive() {
        var up = false
        for (attempt in 1..2) {
            cmd("ATPC"); cmd("ATSP5"); cmd("ATIIA18"); cmd("ATSH8118FC"); cmd("ATWM8118FC3E")
            if (cmd("ATFI", 9000).contains("OK")) { up = true; break }
            delay(1500)
        }
        if (!up) {
            Trans.directError = "The transmission computer did not answer."
            Health.note("link", "Transmission direct readings would not start", "The transmission computer did not answer when direct readings were switched on.")
            return
        }
        Trans.directError = null
        val log = runCatching {
            Can.logDir?.let { File(it, "armada-trans-${android.text.format.DateFormat.format("yyyyMMdd-HHmmss", System.currentTimeMillis())}.csv").bufferedWriter() }
        }.getOrNull()
        val all = Trans.FAST + Trans.SLOW
        runCatching { log?.write("ms," + all.joinToString(",") { "%02X".format(it) } + "\n") }
        val raw = HashMap<Int, Int>()
        var round = 0
        var fails = 0
        val t0 = SystemClock.elapsedRealtime()
        try {
            while (Trans.direct) {
                coroutineContext.ensureActive()
                val ids = Trans.FAST + (if (round == 0) Trans.SLOW else listOf(Trans.SLOW[round % Trans.SLOW.size]))
                var got = 0
                for (id in ids) {
                    val h = "%02X".format(id)
                    parse(cmd("2211${h}0401", 1500), "6211$h")?.let { raw[id] = it[0]; got++ }
                }
                if (got == 0) {
                    if (++fails > 4) {
                        Trans.directError = "The transmission computer stopped answering."
                        Health.note("link", "Transmission direct readings stopped", "The transmission computer stopped answering after ${(SystemClock.elapsedRealtime() - t0) / 1000} s of readings. This is the link to it, not a fault it reported.")
                        break
                    }
                } else fails = 0
                round++
                if (got > 0) {
                    val t = Trans.Tcm(System.currentTimeMillis(), HashMap(raw))
                    Trans.tcm = t
                    // keep the dashboard's speed and rev gauges alive from the transmission's own figures
                    data = VehicleData(speedKmh = t.roadKmh(Trans.box(Cars.current)), rpm = t.engineRpm?.toFloat())
                    runCatching { log?.write("${SystemClock.elapsedRealtime() - t0}," + all.joinToString(",") { raw[it]?.toString() ?: "" } + "\n") }
                }
            }
        } finally {
            runCatching { log?.close() }
            runCatching { cmd("ATPC") }
        }
    }

    /**
     * One-off test: can this adapter reach the transmission computer? On the Armada it is not on the
     * network the engine uses but on the older single-wire diagnostic line, at address 18, and the
     * scan tool talks to it as tester FC. This tries the fast and slow wake-ups, asks for the module's
     * identification and a few live values (all read requests), and keeps every command and answer.
     */
    private fun transProbe(): String {
        val log = StringBuilder()
        fun c(s: String, ms: Long = 2500): String {
            val r = runCatching { cmd(s, ms) }.getOrElse { "!" + it.message }
            log.append(s).append(" -> ").append(r.trim().replace('\r', '|').replace('\n', '|')).append('\n')
            return r
        }
        var verdict = "No answer from the transmission computer."
        for (s in listOf("ATI", "AT@1", "ATRV", "ATH1", "ATS1", "ATAT0", "ATSTFF")) c(s)
        // wake-up type (5 = fast, 4 = slow) and the first header byte to try
        for ((proto, hdr) in listOf("5" to "8118FC", "5" to "8018FC", "4" to "8118FC")) {
            log.append("--- protocol ").append(proto).append(", header ").append(hdr).append('\n')
            c("ATPC"); c("ATSP$proto"); c("ATIIA18"); c("ATSH$hdr"); c("ATWM${hdr}3E")
            c(if (proto == "5") "ATFI" else "ATSI", 9000)
            val id = c("1A84", 9000)
            if (Regex("5A[0-9A-F]{4}").containsMatchIn(id.replace(" ", "").uppercase())) {
                verdict = "The transmission computer answered (${if (proto == "5") "fast" else "slow"} wake-up)."
                for (q in listOf("2100 04 01", "2211 00 04 01", "2213 00 04 01", "2213 11 04 01", "2213 06 04 01", "2213 09 04 01")) c(q.replace(" ", ""), 4000)
                c("ATPC")
                break
            }
        }
        val text = verdict + "\n" + log
        runCatching {
            val dir = Can.logDir ?: return@runCatching
            File(dir, "transprobe-${android.text.format.DateFormat.format("yyyyMMdd-HHmmss", System.currentTimeMillis())}.txt").writeText(text)
        }
        return verdict
    }

    /**
     * The bus recorder's other way of working: ask the truck's modules for their live-data blocks in turn
     * (the body computer every other time, since most switches live there). Read requests only.
     */
    private suspend fun ask() {
        statusText = "Recording modules"
        val src = Can.sources(Cars.current)
        val opened = HashSet<String>()
        var n = 0
        var at: Can.Source? = null
        try {
            while (Can.active && Can.asking && src.isNotEmpty()) {
                coroutineContext.ensureActive()
                // five reads of the first module for each read of another: switching address costs several commands
                // while a climate control is being recorded, the climate module is read every time
                val clim = if (Can.current in Can.CLIMATE) src.firstOrNull { it.name == "Climate" } else null
                val s = clim ?: if (n % 6 != 5 || src.size == 1) src[0] else src[1 + (n / 6) % (src.size - 1)]
                n++
                if (s !== at) {
                    cmd("ATSH${s.req}"); cmd("ATCRA${s.rep}")
                    // replies span several frames, so the adapter must answer the module's flow-control request
                    cmd("ATFCSH${s.req}"); cmd("ATFCSD300000"); cmd("ATFCSM1")
                    at = s
                }
                if (opened.add(s.req)) cmd(Body.SESSION)
                var p = Can.block(cmd(s.live, 1500), s.live)
                if (p == null && n <= 24) { cmd(Body.SESSION); p = Can.block(cmd(s.live, 1500), s.live) }
                if (p != null) Can.onFrame(s.id, p)
            }
        } finally {
            runCatching { cmd("ATFCSM0"); cmd("ATAR"); cmd("ATSH7DF") }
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

    private fun parseDtcs(resp: String, isCan: Boolean, reply: String = "43"): List<String> {
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val frames = ArrayList<String>()
        // Multi-frame CAN replies come as "0:4304..." "1:...." — stitch them back together.
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        if (multi.isNotEmpty()) frames += multi.joinToString("") { it.substring(2) }
        else frames += lines
        val codes = LinkedHashSet<String>()
        for (f in frames) {
            val idx = f.indexOf(reply)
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
        status = ObdStatus.DEMO; statusText = "Demo mode"; protocol = "Simulated data"; Health.linkUp()
        vin = null; vehicleName = Cars.current.name + " (demo)"; hist.values.forEach { it.clear() }
        var t = 0.0
        var faults = listOf("P0420", "P0171")
        var coolant = 40f
        val began = SystemClock.elapsedRealtime()
        // the real trip meter is set aside while the made-up truck drives, and put back afterwards
        val keptKm = tripKm; val keptFuel = tripFuelL; val keptStart = tripStart
        try {
        while (Prefs.demo) {
            coroutineContext.ensureActive()
            when (pending.poll()) {
                "READ" -> { delay(600); dtcs = faults; dtcBusy = false }
                "CLEAR" -> { delay(900); faults = emptyList(); dtcs = faults; dtcBusy = false; if (Diag.open) { Diag.scanning = true; pending += "SCAN" } }
                "M06" -> { delay(500); Diag.gotMode06(Mode06.demo(faults.isNotEmpty())) }
                "SCAN" -> {
                    for (s in listOf("Engine: stored codes", "Engine: freeze frame", "Engine: monitor test results", "Body control", "Climate control")) { Diag.scanStep = s; delay(450) }
                    dtcs = faults
                    Diag.gotMode06(Mode06.demo(faults.isNotEmpty()))
                    val found = faults.map { Fault(it, "Engine", "Stored") } +
                        (if (faults.isNotEmpty()) listOf(Fault("P0430", "Engine", "Pending"), Fault("P0303", "Engine", "Pending"), Fault("P0456", "Engine", "Stored"), Fault("P0037", "Engine", "Stored"), Fault("P0128", "Engine", "Stored")) else emptyList()) +
                        listOf(Fault("U1000", "Body control", "Stored"), Fault("C1729", "Body control", "Stored"), Fault("B2579", "Climate control", "Stored"))
                    Diag.finishScan(ScanResult(
                        System.currentTimeMillis(), found,
                        if (faults.isNotEmpty()) FreezeFrame("P0171", 1840f, 61f, 34f, 88f, 9.4f, 17.2f, 2.3f, 3.1f, 41f, "Closed loop") else null,
                        listOf("Misfire", "Fuel system", "Components", "Oxygen sensor", "O2 sensor heater").map { Monitor(it, true) } +
                            listOf(Monitor("Catalyst", faults.isNotEmpty()), Monitor("EVAP system", false), Monitor("EGR / VVT", true)),
                        listOf("Engine" to (if (faults.isEmpty()) "No codes" else "${found.count { it.engine }} codes"), "Body control" to "2 codes", "Instrument cluster" to "No codes", "Climate control" to "1 code", "IPDM engine room" to "No codes", "Module 74C" to "No answer"),
                        faults.isNotEmpty(),
                    ))
                }
            }
            // a lean bank 1 that improves with engine speed, and a tired bank 1 converter, so the guided tests have something to find
            val lean = if (faults.contains("P0171")) 1f else 0f
            // while a guided test is asking for a steady engine speed, the simulated truck is parked and holds it
            val phT = (SystemClock.elapsedRealtime() - Diag.testPhaseAt) / 1000f
            // the battery and alternator tests: a made-up engine-off rest, a start with its dip, and charging under load
            val demoVolts = Diag.testPhase.let { p -> when {
                p.contains("engine off") || p.contains("slowly") -> 12.5f
                p.contains("Start the engine") -> if (phT < 3f) 12.5f else if (phT < 4.4f) 10.3f else 14.0f
                p.contains("fan off") -> 13.1f
                p.contains("fan on high") -> 13.7f
                p.contains("Loads still on") -> 14.0f
                else -> null
            } }
            val hold = Diag.testPhase.let { p -> when { p.isEmpty() -> null; p.contains("engine off") -> 0f; p.contains("slowly") -> 0f; p.contains("A/C on") -> 640f; p.contains("Start the engine") -> if (phT < 3f) 0f else if (phT < 4.4f) 210f else 720f; p.contains("idle") -> 700f; p.contains("2,500 rpm") -> 2500f; p.contains("rpm") -> 2300f; else -> null } }
            val speed = if (hold != null) 0f else max(0.0, 62 + 58 * sin(t / 14) + 7 * sin(t / 2.3)).toFloat()
            val accel = if (hold != null) 0f else (58 / 14.0 * kotlin.math.cos(t / 14)).toFloat()
            // the throttle sweep: a made-up pedal going down over four seconds, held, and let up over three
            val demoThrottle = if (Diag.testPhase.contains("slowly")) (when { phT < 1f -> 12f; phT < 5f -> 12f + (phT - 1f) * 19f; phT < 6f -> 88f; phT < 9f -> 88f - (phT - 6f) * 25.3f; else -> 12f }) else null
            val rpm = if (hold == 0f) 0f else if (hold != null) hold + 25 * sin(t * 3).toFloat() else Trans.demoRpm(speed, accel)
            coolant = if (hold != null) max(coolant, 86f) else (coolant + 0.08f).coerceAtMost(91f)
            val d = VehicleData(
                speedKmh = speed, rpm = rpm, coolantC = coolant,
                fuelPct = (64 - t / 400).toFloat().coerceAtLeast(5f),
                loadPct = (22 + max(0f, accel) * 14 + speed * 0.15f).coerceIn(0f, 100f),
                throttlePct = demoThrottle ?: (12 + max(0f, accel) * 16).coerceIn(0f, 100f),
                voltage = demoVolts ?: (14.1f + 0.1f * sin(t / 5).toFloat()),
                intakeC = 28f, ambientC = 19f, oilC = coolant + 6,
                mafGs = if (hold != null) rpm * 0.0072f else 2.6f + speed * 0.11f + max(0f, accel) * 4.5f,
                mapKpa = (38 + speed * 0.35f + max(0f, accel) * 38f).coerceIn(25f, 240f), baroKpa = 100f,
                milOn = faults.isNotEmpty(), dtcCount = faults.size,
                stft1 = lean * (11f - (rpm - 800f) / 260f).coerceIn(1f, 11f) + sin(t * 2.1).toFloat() * 1.5f, ltft1 = lean * 12.5f + 1.5f,
                stft2 = sin(t * 1.7).toFloat() * 2f, ltft2 = 2.3f,
                o2b1s2 = if (faults.contains("P0420")) 0.45f + 0.36f * sin(t * 4.0).toFloat() else 0.71f + 0.03f * sin(t).toFloat(),
                o2b2s2 = 0.72f + 0.04f * sin(t * 0.9).toFloat(),
                runtimeS = 700f + (SystemClock.elapsedRealtime() - began) / 1000f, purgePct = if (hold != null) 0f else 18f,
            )
            data = d
            Health.watch(d)
            if (Body.supported(Cars.current)) {
                val blink = (t * 1.5).toInt() % 2 == 0
                Body.data = BodyData(
                    driverDoorOpen = speed < 4f, leftTurn = blink && (t % 60) in 20.0..26.0, rightTurn = blink && (t % 60) in 44.0..50.0,
                    fanOn = true, acOn = true, lightV = 2.9f, headlightsOn = (t % 60) >= 30.0, passengerDoorOpen = speed < 4f && (t % 60) in 8.0..14.0,
                )
            } else Body.data = null
            record(d)
            DriveLog.write("demo", d)
            if (Can.active) Can.demoTick()
            integrate(d, 0.2)
            t += 0.2
            delay(200)
        }
        } finally {
            // leaving demo mode stops this loop from outside, so the tidying up has to happen here to be sure of running
            data = VehicleData(); Body.reset(); dtcs = null; vehicleName = null; Health.alert = null
            hist.values.forEach { it.clear() }
            tripKm = keptKm; tripFuelL = keptFuel; tripStart = keptStart
            Trans.demoEnded()
            DriveLog.close()
        }
    }
}
