package com.cardash.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** One trouble code as a module reported it. */
data class Fault(val code: String, val module: String, val state: String) {
    val engine get() = module == "Engine"
}

/** The engine computer's own snapshot from the moment a code set (OBD mode 02). */
data class FreezeFrame(
    val code: String?, val rpm: Float?, val speedKmh: Float?, val loadPct: Float?, val coolantC: Float?,
    val stft1: Float?, val ltft1: Float?, val stft2: Float?, val ltft2: Float?, val mapKpa: Float?, val fuelStatus: String?,
)

/** A readiness monitor: supported by this engine, and whether it has finished since codes were last cleared. */
data class Monitor(val name: String, val complete: Boolean)

/** A control module CarDash knows how to ask for codes. [service] is the read request, e.g. "17FF00" or "1902FF". */
class ModuleDef(val name: String, val req: String, val rep: String, val service: String)

/** What a full scan found. */
data class ScanResult(
    val at: Long, val faults: List<Fault>, val freeze: FreezeFrame?, val monitors: List<Monitor>,
    /** Modules asked and how each answered: "OK", "n codes", or "No answer". */
    val modules: List<Pair<String, String>>,
    val milOn: Boolean,
)

/** Live data kept from the minute before something went wrong. */
class Snapshot(val at: Long, val reason: String, val summary: String, val series: Map<String, FloatArray>)

/** Codes that were cleared after a repair, watched until the fix is proven or the code returns. */
data class Repair(val codes: List<String>, val at: Long)

/** One measured line of a guided test. [level] 0 = normal, 1 = marginal, 2 = out of range, -1 = information only. */
class Finding(val label: String, val value: String, val spec: String, val level: Int)

class TestResult(val findings: List<Finding>, val conclusion: String, /** indexes into the guide's causes, most likely first */ val ranked: List<Int>)

object Diag {
    /** Fault finder screen is showing. */
    var open by mutableStateOf(false)
    var scan by mutableStateOf<ScanResult?>(null)
    var scanning by mutableStateOf(false)
    var scanStep by mutableStateOf("")
    var snapshots by mutableStateOf<List<Snapshot>>(emptyList())
    var repair by mutableStateOf<Repair?>(null)

    /** While true the OBD loop reads fuel trims and oxygen sensors every cycle instead of now and then. */
    val fast get() = open || testRunning
    @Volatile private var testRunning = false
    /** A hand-run test is in progress. Tests ask for lamps and the fan to be switched, so no "Headlights on" card is shown over their instructions. */
    val testing get() = testRunning
    /** While true the OBD loop reads only engine speed and battery voltage, several times a second (battery and alternator tests). */
    val quick get() = quickMode != 0
    /** Which pair of readings the quick loop takes: 1 engine speed and voltage, 2 and throttle, 3 and air flow. 0 = the normal loop. */
    @Volatile var quickMode = 0
        private set
    /** When the current test instruction went up, for the demo truck to act it out. */
    @Volatile var testPhaseAt = 0L
        private set

    private var file: File? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "diag.json")
        runCatching { load() }
    }

    // ---------------------------------------------------------------- modules

    fun modules(car: Car): List<ModuleDef> = when (car.id) {
        // 2009 Armada: older Nissan request, reply is count then (code hi, code lo, status) each
        "armada" -> listOf(
            ModuleDef("Body control", "745", "765", "17FF00"), ModuleDef("Instrument cluster", "743", "763", "17FF00"),
            ModuleDef("Climate control", "744", "764", "17FF00"), ModuleDef("IPDM engine room", "74D", "76D", "17FF00"),
            ModuleDef("Module 74C", "74C", "76C", "17FF00"), ModuleDef("Module 747", "747", "767", "17FF00"),
        )
        // 2012 QX56: every address and request here is one the truck answered in a scan-tool log on 2026-12-06.
        // Most take the UDS request, reply (code hi, code mid, code lo, status) each; three take the older one.
        // A module is named only where its live data in the same log showed what it is.
        // the 2019 QX80 is asked the same way as the QX56 it replaced; not yet tried on it
        "qx56", "qx80" -> listOf(
            ModuleDef("Transmission", "7E1", "7E9", "1902AF"), ModuleDef("ABS / stability", "740", "760", "1902FF"),
            ModuleDef("Body control", "745", "765", "1902FF"), ModuleDef("Instrument cluster", "743", "763", "19023B"),
            ModuleDef("Climate control", "744", "764", "1902FF"), ModuleDef("IPDM engine room", "74D", "76D", "1902FF"),
            ModuleDef("Cruise / driver assist", "75D", "77D", "1902FF"), ModuleDef("Driver seat", "74F", "76F", "1902FF"),
            ModuleDef("Suspension", "704", "724", "1902FF"),
            ModuleDef("Cruise radar", "723", "735", "17FF00"), ModuleDef("Headlight aiming", "75C", "77C", "17FF00"),
            ModuleDef("Lane camera", "707", "727", "1902FF"), ModuleDef("Accelerator pedal actuator", "71A", "73A", "1902FF"),
            ModuleDef("Side radar 73D", "73D", "73E", "1902FF"), ModuleDef("Side radar 7D4", "7D4", "7D5", "1902FF"),
            ModuleDef("Module 752", "752", "772", "190208"), ModuleDef("Module 758", "758", "778", "17FF00"),
            ModuleDef("Module 710", "710", "730", "1902FF"), ModuleDef("Module 747", "747", "767", "1902FF"),
            ModuleDef("Module 713", "713", "733", "1902FF"), ModuleDef("Module 754", "754", "774", "1902FF"),
        )
        else -> emptyList()
    }

    /** Joins an ELM327 answer (single line or numbered multi-frame lines) into one hex string. */
    fun stitched(resp: String): String {
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        return if (multi.isNotEmpty()) multi.joinToString("") { it.substring(2) } else lines.joinToString("")
    }

    fun codeText(hi: Int, lo: Int): String =
        "PCBU"[hi shr 6].toString() + ((hi shr 4) and 3) + String.format("%X%02X", hi and 15, lo)

    /** Codes in a module's answer to [service], or null when the module did not give a usable answer. */
    fun moduleFaults(module: String, service: String, resp: String): List<Fault>? {
        val hex = stitched(resp)
        fun bytes(from: Int): IntArray? {
            val s = hex.substring(from)
            return try { IntArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { null }
        }
        if (service.startsWith("17")) {
            val at = hex.indexOf("57"); if (at < 0) return null
            val b = bytes(at) ?: return null
            if (b.size < 2) return null
            return (0 until b[1]).mapNotNull { i -> val p = 2 + i * 3; if (p + 1 < b.size) Fault(codeText(b[p], b[p + 1]), module, "Stored") else null }
        }
        val at = hex.indexOf("5902"); if (at < 0) return null
        val b = bytes(at) ?: return null
        val out = ArrayList<Fault>()
        var p = 3
        while (p + 3 < b.size) {
            if (b[p] != 0 || b[p + 1] != 0) out += Fault(codeText(b[p], b[p + 1]), module, if (b[p + 3] and 1 != 0) "Current" else "Past")
            p += 4
        }
        return out
    }

    /** Readiness monitors from mode 01 PID 01 (bytes A-D). */
    fun monitors(b: IntArray): List<Monitor> {
        if (b.size < 4) return emptyList()
        val out = ArrayList<Monitor>()
        listOf("Misfire", "Fuel system", "Components").forEachIndexed { i, n -> if (b[1] and (1 shl i) != 0) out += Monitor(n, b[1] and (1 shl (i + 4)) == 0) }
        val names = if (b[1] and 0x08 == 0) listOf("Catalyst", "Heated catalyst", "EVAP system", "Secondary air", "A/C refrigerant", "Oxygen sensor", "O2 sensor heater", "EGR / VVT")
        else listOf("NMHC catalyst", "NOx aftertreatment", "", "Boost pressure", "", "Exhaust gas sensor", "Particulate filter", "EGR / VVT")
        names.forEachIndexed { i, n -> if (n.isNotEmpty() && b[2] and (1 shl i) != 0) out += Monitor(n, b[3] and (1 shl i) == 0) }
        return out
    }

    // ---------------------------------------------------------------- scan

    fun startScan() { if (Obd.live && !scanning) { scanning = true; scanStep = "Starting"; Obd.requestScan() } }

    fun finishScan(r: ScanResult?) {
        if (r != null) {
            scan = r
            // kept for the vehicle it was run on, in words, so the phone can show it when the truck is elsewhere
            if (!Prefs.demo) { kept = kept + (Prefs.car to KeptScan(r.at, r.milOn, r.faults.map(::codeInWords))); save() }
        }
        scanning = false; scanStep = ""; mode06Busy = false
    }

    // ---------------------------------------------------------------- repair watch

    fun markCleared(codes: List<String>) {
        if (codes.isEmpty()) return
        repair = Repair(codes, System.currentTimeMillis()); save()
    }

    fun dismissRepair() { repair = null; save() }

    /** Headline and detail for the repair being watched, and 0 = watching, 1 = confirmed, 2 = came back. */
    fun repairStatus(): Triple<String, String, Int>? {
        val r = repair ?: return null
        val s = scan?.takeIf { it.at > r.at }
        val back = s?.faults?.filter { it.engine && it.code in r.codes }.orEmpty()
        val names = r.codes.joinToString(", ")
        return when {
            back.isNotEmpty() -> Triple("${back.joinToString(", ") { it.code }} came back", "It returned as ${back.first().state.lowercase()} after the clear. The fault is still present.", 2)
            s == null -> Triple("Watching $names", "Cleared. Drive it, then scan again to see whether it stays away.", 0)
            s.monitors.isNotEmpty() && s.monitors.all { it.complete } -> Triple("$names: fix confirmed", "Every readiness monitor has re-run since the clear and the code has not returned.", 1)
            else -> {
                val left = s.monitors.filter { !it.complete }
                Triple("Watching $names", "No return so far. Still to run: ${left.joinToString(", ") { it.name }.ifEmpty { "monitors not reported" }}.", 0)
            }
        }
    }

    // ---------------------------------------------------------------- snapshots

    private val lastTrip = HashMap<String, Long>()
    private var lastCount = -1
    private var lowVolt = 0
    private var trimOut = 0

    /** Called twice a second with fresh data: saves the last minute when something goes out of range. */
    fun watch(d: VehicleData) {
        val running = (d.rpm ?: 0f) > 400f
        if (lastCount >= 0 && d.dtcCount > lastCount) trip("New trouble code stored", d)
        lastCount = d.dtcCount
        if ((d.coolantC ?: 0f) > 108f) trip("Coolant over 108 °C", d)
        lowVolt = if (running && (d.voltage ?: 14f) < 12.8f) lowVolt + 1 else 0
        if (lowVolt == 20) trip("Charging voltage low with engine running", d)
        val worst = listOfNotNull(total(d.stft1, d.ltft1), total(d.stft2, d.ltft2)).maxOfOrNull { abs(it) } ?: 0f
        trimOut = if (running && (d.coolantC ?: 0f) > 70f && worst > 25f) trimOut + 1 else 0
        if (trimOut == 20) trip("Fuel trim beyond ±25%", d)
    }

    fun total(st: Float?, lt: Float?): Float? = if (st == null && lt == null) null else (st ?: 0f) + (lt ?: 0f)

    private fun trip(reason: String, d: VehicleData) {
        val now = SystemClock.elapsedRealtime()
        if (now - (lastTrip[reason] ?: -3_600_000L) < 600_000) return
        lastTrip[reason] = now
        val snap = Snapshot(System.currentTimeMillis(), reason, summary(d), Obd.hist.mapValues { it.value.ordered() })
        snapshots = (listOf(snap) + snapshots).take(8)
        if (Obd.status != ObdStatus.DEMO) save()
    }

    fun summary(d: VehicleData): String = listOfNotNull(
        d.rpm?.let { "${it.toInt()} rpm" }, d.speedKmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" }, d.loadPct?.let { "load ${it.toInt()}%" },
        d.coolantC?.let { "ECT ${Fmt.temp(it)}${Fmt.tempUnit}" }, d.voltage?.let { String.format("%.1f V", it) },
        total(d.stft1, d.ltft1)?.let { String.format("B1 trim %+.0f%%", it) }, total(d.stft2, d.ltft2)?.let { String.format("B2 trim %+.0f%%", it) },
    ).joinToString(" · ")

    // ---------------------------------------------------------------- guided tests

    var testFor by mutableStateOf<String?>(null)
    var testPhase by mutableStateOf("")
    var testProgress by mutableStateOf(0f)
    var testResult by mutableStateOf<TestResult?>(null)
    private var testJob: Job? = null

    fun stopTest() { testJob?.cancel(); testJob = null; testRunning = false; quickMode = 0; testPhase = ""; testProgress = 0f }

    fun runTest(code: String, kind: TestKind) {
        stopTest()
        testFor = code; testResult = null
        testRunning = true
        quickMode = when (kind) { TestKind.BATTERY, TestKind.ALTERNATOR -> 1; TestKind.THROTTLE -> 2; TestKind.MAF -> 3; else -> 0 }
        testJob = scope.launch {
            try {
                testResult = when (kind) {
                    TestKind.BATTERY -> batteryTest().also { log(kind, it) }
                    TestKind.ALTERNATOR -> alternatorTest().also { log(kind, it) }
                    TestKind.IDLE -> idleTest().also { log(kind, it) }
                    TestKind.THROTTLE -> throttleTest().also { log(kind, it) }
                    TestKind.MAF -> mafTest().also { log(kind, it) }
                    TestKind.READINESS -> readinessTest().also { log(kind, it) }
                    TestKind.FUEL_TRIM -> fuelTrimTest(code)
                    TestKind.CATALYST -> catalystTest(code)
                    TestKind.MISFIRE -> misfireTest(code)
                    TestKind.WARMUP -> warmupTest(code)
                    TestKind.EVAP -> evapTest(code)
                    TestKind.O2_HEATER -> heaterTest(code)
                    TestKind.NETWORK -> networkTest(code)
                }
            } finally { testRunning = false; quickMode = 0; testPhase = ""; testProgress = 0f }
        }
    }

    /** A finished battery or alternator test goes in the Events list with its figures, so results can be compared over the months. */
    private fun log(kind: TestKind, r: TestResult) {
        runCatching { Health.note("test", kind.title, r.findings.joinToString(" · ") { "${it.label} ${it.value}" } + " | " + r.conclusion.substringBefore(". ") + ".") }
    }

    /** Shows [phase] for [ms], handing every new reading to [each]. */
    private suspend fun timed(phase: String, ms: Long, each: (VehicleData) -> Unit) {
        testPhase = phase; testPhaseAt = SystemClock.elapsedRealtime(); testProgress = 0f
        var last: VehicleData? = null
        val t0 = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t0 < ms) {
            if (!Obd.live) throw kotlinx.coroutines.CancellationException("disconnected")
            val d = Obd.data
            if (d !== last) each(d)
            last = d
            testProgress = (SystemClock.elapsedRealtime() - t0) / ms.toFloat()
            delay(50)
        }
    }

    private suspend fun idleTest(): TestResult {
        // the ranges are wide on purpose: a sag or a near stall has to be seen, not filtered out
        val base = collect("Engine warm, at idle in Park. A/C switched off.", 40) { (it.coolantC ?: 100f) >= 70f && (it.rpm ?: 0f) in 350f..1300f }
        var seen: Boolean? = null
        val ac = collect("Now switch the A/C on with the fan on high. Stay at idle.", 70) { d ->
            // only where this vehicle's pack reads the A/C request: a body computer that is read for nothing proves nothing
            Body.data?.ac?.let { on -> seen = seen == true || on }
            (d.rpm ?: 0f) in 200f..1300f
        }.takeLast(45)
        val b = base.mapNotNull { it.rpm }; val a = ac.mapNotNull { it.rpm }
        return EngineTests.idle(EngineTests.Idle(
            b.takeIf { it.isNotEmpty() }?.average()?.toFloat(), if (b.isEmpty()) null else b.max() - b.min(),
            a.takeIf { it.isNotEmpty() }?.average()?.toFloat(), if (a.isEmpty()) null else a.max() - a.min(), a.minOrNull(),
            mid(ac.mapNotNull { it.voltage }), seen,
        ))
    }

    private suspend fun throttleTest(): TestResult {
        if (Obd.data.throttlePct == null) return EngineTests.throttle(null, emptyList())
        val rest = collect("Key on, engine off. Foot off the pedal.", 15) { (it.rpm ?: 0f) < 50f && it.throttlePct != null }
        val sweep = ArrayList<Float>()
        timed("Press the pedal slowly to the floor, hold it a moment, then let it up slowly.", 12_000) { d -> d.throttlePct?.let { sweep += it } }
        return EngineTests.throttle(mid(rest.mapNotNull { it.throttlePct }), sweep)
    }

    private suspend fun mafTest(): TestResult {
        if (Obd.data.mafGs == null) return EngineTests.maf(Cars.current.litres, null, null, null)
        val idle = collect("Engine warm, at idle in Park. A/C switched off.", 30) { (it.rpm ?: 0f) in 450f..1050f && it.mafGs != null }
        val rev = collect("Now hold 2,500 rpm in Park.", 30) { (it.rpm ?: 0f) in 2200f..2900f && it.mafGs != null }
        var peak: Float? = null
        timed("Let it settle, then press the pedal quickly to the floor and release. Once.", 8_000) { d -> d.mafGs?.let { peak = maxOf(peak ?: it, it) } }
        return EngineTests.maf(Cars.current.litres, idle.avg { it.mafGs }, rev.avg { it.mafGs }, peak)
    }

    private fun readinessTest(): TestResult {
        val sc = scan ?: return TestResult(emptyList(), "Scan all modules first (the button at the top right): the readiness figures come from the scan.", emptyList())
        val r = EngineTests.readiness(sc.milOn, sc.monitors, sc.faults.count { it.engine })
        val mins = (System.currentTimeMillis() - sc.at) / 60_000
        return if (mins >= 10) TestResult(r.findings, r.conclusion + " These figures are from the scan $mins minutes ago: scan again for the latest.", r.ranked) else r
    }

    private fun mid(v: List<Float>): Float? = v.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    private suspend fun batteryTest(): TestResult {
        val rest = collect("Key on, engine off. Lights and fan off. Hold still.", 30) { (it.rpm ?: 0f) < 50f && it.voltage != null }
        testPhase = "Start the engine now."; testPhaseAt = SystemClock.elapsedRealtime(); testProgress = 0f
        var low: Float? = null
        var running = 0
        var last: VehicleData? = null
        val t0 = SystemClock.elapsedRealtime()
        // until the engine has plainly caught, or a minute has passed without a start
        while (running < 6 && SystemClock.elapsedRealtime() - t0 < 60_000) {
            if (!Obd.live) throw kotlinx.coroutines.CancellationException("disconnected")
            val d = Obd.data
            if (d !== last) {
                d.voltage?.let { low = minOf(low ?: it, it) }
                running = if ((d.rpm ?: 0f) > 400f) running + 1 else 0
            }
            last = d
            testProgress = (SystemClock.elapsedRealtime() - t0) / 60_000f
            delay(50)
        }
        val started = running >= 6
        val after = if (started) collect("Engine running. Hold still.", 30) { (it.rpm ?: 0f) > 400f && it.voltage != null } else emptyList()
        return Electrical.battery(Electrical.Battery(mid(rest.mapNotNull { it.voltage }), low.takeIf { started }, mid(after.mapNotNull { it.voltage }), Weather.tempC?.let { (it as Number).toFloat() }))
    }

    private suspend fun alternatorTest(): TestResult {
        val atIdle = { d: VehicleData -> (d.rpm ?: 0f) in 450f..1100f && d.voltage != null }
        val idle = collect("Engine at idle, in Park. Headlights, rear defrost and fan off.", 40, atIdle)
        // the first readings after the switches go on are the voltage settling, so only the later ones count
        val load = collect("Now switch on the headlights, rear defrost and the fan on high. Stay at idle.", 90, atIdle).takeLast(40)
        val rev = collect("Loads still on: hold 2,000 rpm in Park.", 60) { (it.rpm ?: 0f) in 1700f..2600f && it.voltage != null }.takeLast(40)
        val rv = rev.mapNotNull { it.voltage }
        return Electrical.alternator(Electrical.Alternator(mid(idle.mapNotNull { it.voltage }), mid(load.mapNotNull { it.voltage }), mid(rv), if (rv.isEmpty()) null else rv.max() - rv.min()))
    }

    /** Waits for [want] samples that satisfy [ok], reporting progress. Samples are taken as the data changes. */
    private suspend fun collect(phase: String, want: Int, ok: (VehicleData) -> Boolean): List<VehicleData> {
        val out = ArrayList<VehicleData>()
        var last: VehicleData? = null
        testPhase = phase; testPhaseAt = SystemClock.elapsedRealtime(); testProgress = 0f
        while (out.size < want) {
            val d = Obd.data
            if (!Obd.live) throw kotlinx.coroutines.CancellationException("disconnected")
            if (d !== last && ok(d)) { out += d; testProgress = out.size / want.toFloat() }
            last = d
            delay(120)
        }
        return out
    }

    private fun List<VehicleData>.avg(f: (VehicleData) -> Float?): Float? = mapNotNull(f).takeIf { it.isNotEmpty() }?.average()?.toFloat()
    private fun pct(v: Float?) = v?.let { String.format("%+.1f%%", it) } ?: "not reported"
    private fun trimLevel(v: Float?) = when { v == null -> -1; abs(v) > 15f -> 2; abs(v) > 8f -> 1; else -> 0 }

    private suspend fun fuelTrimTest(code: String): TestResult {
        val warm = { d: VehicleData -> (d.coolantC ?: 0f) >= 70f }
        val idle = collect("Engine warm, in Park, at idle. Hold still.", 20) { warm(it) && (it.rpm ?: 0f) in 450f..1050f }
        val revs = collect("Now hold 2,500 rpm in Park.", 16) { warm(it) && (it.rpm ?: 0f) in 2200f..2900f }
        val i1 = idle.avg { total(it.stft1, it.ltft1) }; val i2 = idle.avg { total(it.stft2, it.ltft2) }
        val r1 = revs.avg { total(it.stft1, it.ltft1) }; val r2 = revs.avg { total(it.stft2, it.ltft2) }
        val mafIdle = idle.avg { it.mafGs }; val mafRev = revs.avg { it.mafGs }
        val litres = Cars.current.litres
        val f = ArrayList<Finding>()
        f += Finding("B1 trim, idle", pct(i1), "±8%", trimLevel(i1))
        f += Finding("B1 trim, 2,500", pct(r1), "±8%", trimLevel(r1))
        f += Finding("B2 trim, idle", pct(i2), "±8%", trimLevel(i2))
        f += Finding("B2 trim, 2,500", pct(r2), "±8%", trimLevel(r2))
        val mafLo = litres * 0.8f; val mafHi = litres * 1.4f
        f += Finding("MAF idle / 2,500", (mafIdle?.let { String.format("%.1f", it) } ?: "—") + " / " + (mafRev?.let { String.format("%.1f g/s", it) } ?: "—"), String.format("idle %.1f–%.1f", mafLo, mafHi),
            when { mafIdle == null -> -1; mafIdle < mafLo * 0.85f || mafIdle > mafHi * 1.2f -> 2; mafIdle < mafLo || mafIdle > mafHi -> 1; else -> 0 })

        if (i1 == null && i2 == null) return TestResult(f, "This engine computer does not report fuel trims on the standard requests, so the test cannot judge it.", emptyList())
        val rich = code == "P0172" || code == "P0175"
        val sign = if (rich) -1f else 1f
        val a = listOfNotNull(i1, i2).map { it * sign }; val b = listOfNotNull(r1, r2).map { it * sign }
        val idleWorst = a.max(); val revWorst = b.maxOrNull() ?: idleWorst
        val oneBank = i1 != null && i2 != null && abs(i1 - i2) > 8f
        val word = if (rich) "rich" else "lean"
        val ob = if (i1 != null && i2 != null) (if (i1 * sign > i2 * sign) 1 else 2).let { "Bank $it (${bankSide(it)})" } else "One bank"
        // causes are listed in the guide in this order: 0 vacuum leak, 1 MAF, 2 fuel delivery, 3 bank-specific, 4 exhaust leak / sensor
        return when {
            idleWorst < 8f && revWorst < 8f && code.startsWith("TEST:") -> TestResult(f, "Fuel mixture is in range on both banks, at idle and at 2,500 rpm. Nothing here points to a vacuum leak, a fuel-delivery fault or a misreading air-flow sensor.", emptyList())
            idleWorst < 8f && revWorst < 8f -> TestResult(f, "Trims are in range on both banks right now, so the $word condition is not present at this moment. Use the freeze frame to see the load and temperature it set at, and re-test under those conditions.", listOf(0, 2, 1, 3, 4))
            rich -> TestResult(f, "The computer is pulling fuel (${pct(-idleWorst)} at idle). Look for excess fuel or under-reported air: leaking injector, fuel pressure too high, purge valve stuck open, or a contaminated air-flow sensor.", listOf(2, 1, 3, 4, 0))
            oneBank && idleWorst - revWorst > 6f -> TestResult(f, "$ob only, and correction falls as revs rise: unmetered air on that bank. Smoke-test its intake runners and gasket.", listOf(0, 3, 4, 2, 1))
            oneBank -> TestResult(f, "$ob only, so the cause is not shared: a restricted injector, an intake leak at that bank, or an exhaust leak ahead of its air-fuel sensor.", listOf(3, 4, 0, 2, 1))
            idleWorst - revWorst > 6f -> TestResult(f, "Both banks: correction is large at idle and falls as engine speed rises. That is unmetered air, a vacuum leak. Smoke-test the intake, PCV and brake-booster hose.", listOf(0, 3, 1, 2, 4))
            mafIdle != null && mafIdle < mafLo -> TestResult(f, "Both banks lean at idle and at speed, and air flow reads low for this engine. Suspect an under-reading air-flow sensor first; clean or substitute it and re-test.", listOf(1, 2, 0, 3, 4))
            else -> TestResult(f, "Both banks stay lean as engine speed rises, which points away from a vacuum leak. Check fuel pressure under load, then the air-flow sensor.", listOf(2, 1, 0, 3, 4))
        }
    }

    private suspend fun catalystTest(code: String): TestResult {
        val s = collect("Engine fully warm. Hold 2,000–2,500 rpm in Park for about 20 seconds.", 36) { (it.coolantC ?: 0f) >= 75f && (it.rpm ?: 0f) in 1800f..2900f }
        val bank2 = code == "P0430"
        fun stats(get: (VehicleData) -> Float?): Triple<Float, Float, Float>? {
            val v = s.mapNotNull(get); if (v.size < 8) return null
            return Triple(v.min(), v.max(), v.average().toFloat())
        }
        val b1 = stats { it.o2b1s2 }; val b2 = stats { it.o2b2s2 }
        fun level(t: Triple<Float, Float, Float>?) = when { t == null -> -1; t.second - t.first > 0.45f -> 2; t.second - t.first > 0.25f -> 1; else -> 0 }
        fun text(t: Triple<Float, Float, Float>?) = t?.let { String.format("%.2f–%.2f V", it.first, it.second) } ?: "not reported"
        val f = ArrayList<Finding>()
        f += Finding("B1 rear O2", text(b1), "swing < 0.25 V", level(b1))
        f += Finding("B2 rear O2", text(b2), "swing < 0.25 V", level(b2))
        val t1 = s.avg { total(it.stft1, it.ltft1) }; val t2 = s.avg { total(it.stft2, it.ltft2) }
        f += Finding("B1 total trim", pct(t1), "±8%", trimLevel(t1))
        f += Finding("B2 total trim", pct(t2), "±8%", trimLevel(t2))
        val mine = if (bank2) b2 else b1; val other = if (bank2) b1 else b2
        val trim = if (bank2) t2 else t1
        val bank = if (bank2) "bank 2 (${bankSide(2)})" else "bank 1 (${bankSide(1)})"
        // guide order: 0 converter worn, 1 fuelling fault upstream, 2 exhaust leak, 3 rear sensor, 4 misfire / oil damage
        return when {
            mine == null -> TestResult(f, "The rear oxygen sensor for $bank is not reported on the standard requests, so the converter cannot be judged from here. Compare front and rear sensor traces with a scope or the factory tool.", listOf(0, 1, 2, 3, 4))
            level(mine) == 2 && trimLevel(trim) == 2 -> TestResult(f, "The $bank rear sensor is switching like a front sensor, so the converter is not storing oxygen. But $bank fuel trim is also out of range: fix that first, since it can cause and mimic converter failure.", listOf(1, 0, 4, 2, 3))
            level(mine) == 2 -> TestResult(f, "The $bank rear sensor is switching like a front sensor" + (if (other != null && level(other) == 0) " while the other bank stays steady" else "") + ". The converter on $bank has lost its oxygen storage. Rule out an exhaust leak ahead of the rear sensor, then replace the converter.", listOf(0, 2, 4, 3, 1))
            level(mine) == 1 -> TestResult(f, "The $bank rear sensor is moving more than a healthy converter allows but is not fully switching. The converter is marginal; check for exhaust leaks and re-test fully hot after a highway run.", listOf(0, 2, 1, 3, 4))
            mine.second - mine.first < 0.03f && (mine.third < 0.1f || mine.third > 0.95f) -> TestResult(f, "The $bank rear sensor is flat at ${String.format("%.2f", mine.third)} V and not responding. Suspect the sensor or its wiring before the converter.", listOf(3, 2, 0, 1, 4))
            else -> TestResult(f, "The $bank rear sensor is steady, which is how a working converter looks at this moment. The code may have set under different conditions (see the freeze frame) or the converter is borderline when hot.", listOf(0, 2, 3, 1, 4))
        }
    }

    // ---------------------------------------------------------------- monitor test results (mode 06)

    var mode06 by mutableStateOf<List<M06>>(emptyList())
    var mode06At by mutableStateOf(0L)
    var mode06Busy by mutableStateOf(false)

    fun requestMode06() { if (Obd.live && !mode06Busy) { mode06Busy = true; Obd.requestMode06() } }
    fun gotMode06(l: List<M06>) { mode06 = l; mode06At = System.currentTimeMillis(); mode06Busy = false }

    /** Asks the engine computer for its monitor results again and waits for them. */
    private suspend fun freshMode06(): List<M06> {
        testPhase = "Reading the computer's monitor test results."; testProgress = 0f
        val before = mode06At
        requestMode06()
        var n = 0
        while (mode06At == before && n++ < 150) { delay(100); testProgress = n / 150f }
        return mode06
    }

    private fun temp(c: Float) = "${Fmt.temp(c)}${Fmt.tempUnit}"

    /** Gathers the evidence, then leaves the reasoning to [Misfire.judge] (rules in docs/CHECKS.md, section 5a). */
    private suspend fun misfireTest(code: String): TestResult {
        val m = freshMode06().filter { it.cylinder != null }
        val idle = collect("Engine in Park, at idle. Hold still.", 24) { (it.rpm ?: 0f) in 450f..1100f }
        val rpms = idle.mapNotNull { it.rpm }
        val swing = rpms.max() - rpms.min()
        val t1 = idle.avg { total(it.stft1, it.ltft1) }; val t2 = idle.avg { total(it.stft2, it.ltft2) }
        // only a lean idle needs the second reading: it separates a vacuum leak from fuel delivery
        val revs = if (listOfNotNull(t1, t2).any { it >= Misfire.LEAN }) collect("Idle is lean. Now hold 2,500 rpm in Park.", 16) { (it.rpm ?: 0f) in 2200f..2900f } else emptyList()
        val r1 = revs.avg { total(it.stft1, it.ltft1) }; val r2 = revs.avg { total(it.stft2, it.ltft2) }
        val now = m.filter { it.tid == 0x0C }.associate { it.cylinder!! to it.raw }
        val avg = m.filter { it.tid == 0x0B }.associate { it.cylinder!! to it.raw }
        val counts = if (m.isEmpty()) null else (now.keys + avg.keys).associateWith { (now[it] ?: 0) to (avg[it] ?: 0) }
        val ff = scan?.freeze?.takeIf { it.code?.startsWith("P030") == true }
        val low = (idle + revs).mapNotNull { it.voltage }.minOrNull()
        val v = Misfire.judge(Misfire.Evidence(
            counts = counts, named = code.takeIf { it.startsWith("P030") }?.last()?.digitToIntOrNull()?.takeIf { it in 1..8 },
            idleTrim1 = t1, idleTrim2 = t2, revTrim1 = r1, revTrim2 = r2,
            freezeCoolantC = ff?.coolantC, freezeRpm = ff?.rpm, freezeLoadPct = ff?.loadPct,
            lowestVolts = low, otherCodes = scan?.faults.orEmpty().filter { it.engine && it.code != code }.map { it.code },
        ))
        val f = ArrayList<Finding>()
        val bad = counts?.filter { it.value.first > 0 || it.value.second > 0 }?.entries?.sortedByDescending { it.value.first * 10 + it.value.second }.orEmpty()
        when {
            counts == null -> f += Finding("Misfire counters", "not reported", "", -1)
            bad.isEmpty() -> f += Finding("Misfire counters", "0 on all ${counts.size} cyl", "0", 0)
            else -> bad.take(2).forEach { (c, n) -> f += Finding("Cyl $c", "${n.first} now / ${n.second} avg", "0 misfires", 2) }
        }
        f += Finding("Idle speed swing", String.format("%.0f rpm", swing), "< 100 rpm", when { swing > 150f -> 2; swing > 100f -> 1; else -> 0 })
        f += Finding("B1 trim, idle", pct(t1), "±8%", trimLevel(t1))
        f += Finding("B2 trim, idle", pct(t2), "±8%", trimLevel(t2))
        if (revs.isNotEmpty()) f += Finding("Trims at 2,500", pct(r1) + " / " + pct(r2), "±8%", maxOf(trimLevel(r1), trimLevel(r2)))
        if (low != null) f += Finding("Lowest voltage", String.format("%.1f V", low), "12.0 V or more", if (low < Misfire.LOW_VOLTS) 1 else 0)
        v.setWhen?.let { f += Finding("Code set", it, "", -1) }
        return TestResult(f, v.text, v.guideOrder)
    }

    private suspend fun warmupTest(code: String): TestResult {
        val s = collect("Engine running. Reading coolant temperature.", 10) { (it.rpm ?: 0f) > 400f }
        val ect = s.last().coolantC; val run = s.last().runtimeS; val iat = s.last().intakeC
        val ffc = scan?.freeze?.takeIf { it.code == code }?.coolantC
        val mins = run?.let { it / 60f }
        val cold = ect != null && ect < 70f
        val f = ArrayList<Finding>()
        f += Finding("Coolant now", ect?.let { temp(it) } ?: "not reported", "${temp(75f)} or more", when { ect == null -> -1; cold && mins != null && mins >= 10f -> 2; cold -> 1; else -> 0 })
        f += Finding("Engine run time", run?.let { String.format("%d:%02d", it.toInt() / 60, it.toInt() % 60) } ?: "not reported", "10 min to judge", -1)
        f += Finding("Intake air", iat?.let { temp(it) } ?: "—", "", -1)
        if (ffc != null) f += Finding("Coolant when it set", temp(ffc), "", if (ffc < 70f) 1 else -1)
        // guide order: 0 thermostat stuck open, 1 sensor reading low, 2 coolant level
        return when {
            ect == null -> TestResult(f, "Coolant temperature is not reported, so the warm-up cannot be judged.", emptyList())
            !cold -> TestResult(f, "The engine is at ${temp(ect)} now, so it does reach temperature. If the code keeps returning, the thermostat is opening early: watch a warm-up from a cold start, it should pass ${temp(70f)} within about ten minutes of driving.", listOf(0, 1, 2))
            mins == null -> TestResult(f, "Coolant is at ${temp(ect)} and the computer does not report run time. If the engine has been driven ten minutes or more, the thermostat is stuck open.", listOf(0, 1, 2))
            mins < 10f -> TestResult(f, String.format("Only %.0f minutes of running so far, at ${temp(ect)}. Run this again after ten minutes of driving: a good thermostat has it past ${temp(70f)} by then.", mins), listOf(0, 1, 2))
            iat != null && ect - iat < 8f -> TestResult(f, String.format("After %.0f minutes the coolant reading is still close to intake air temperature. An engine cannot stay that cold: suspect the coolant temperature sensor or low coolant before the thermostat.", mins), listOf(1, 2, 0))
            else -> TestResult(f, String.format("After %.0f minutes of running the coolant is only at ${temp(ect)}. The thermostat is stuck open. Confirm with an infrared reading at the housing, then replace it.", mins), listOf(0, 1, 2))
        }
    }

    private suspend fun evapTest(code: String): TestResult {
        val m = freshMode06().filter { it.mid in 0x39..0x3D }
        val s = collect("Reading fuel level and purge.", 6) { true }
        val d = s.last()
        val mon = scan?.monitors?.firstOrNull { it.name == "EVAP system" }
        val failed = m.filter { !it.pass }
        val f = ArrayList<Finding>()
        if (m.isEmpty()) f += Finding("Leak test results", "not reported", "", -1)
        (failed + m.filter { it.pass }).take(3).forEach { f += Finding(it.name, it.valueText, it.limitText, if (it.pass) 0 else 2) }
        val fuel = d.fuelPct
        f += Finding("Fuel level", fuel?.let { String.format("%.0f%%", it) } ?: "—", "15–85% to run", when { fuel == null -> -1; fuel < 15f || fuel > 85f -> 1; else -> 0 })
        f += Finding("EVAP monitor", when { mon == null -> "not reported"; mon.complete -> "complete"; else -> "not run yet" }, "", if (mon?.complete == false) 1 else -1)
        // guide order: 0 fuel cap, 1 vent valve, 2 purge valve, 3 hose / canister
        val purgeCode = code in setOf("P0441", "P0443", "P0444", "P0445")
        val ventCode = code in setOf("P0446", "P0447", "P0448", "P0449")
        val bigCode = code in setOf("P0455", "P0457")
        val byCode = when { purgeCode -> listOf(2, 1, 3, 0); ventCode -> listOf(1, 3, 2, 0); bigCode -> listOf(0, 3, 1, 2); else -> listOf(1, 0, 3, 2) }
        val fuelNote = if (fuel != null && (fuel < 15f || fuel > 85f)) " Fuel level is outside 15–85%, so the monitor will not run until that changes." else ""
        return when {
            failed.any { it.mid == 0x3D } -> TestResult(f, "The computer's purge-flow test failed (${failed.first { it.mid == 0x3D }.valueText}, limit ${failed.first { it.mid == 0x3D }.limitText}). Check the purge valve clicks and passes vacuum when commanded, and the line from the valve to the intake.", listOf(2, 3, 1, 0))
            failed.any { it.mid in 0x39..0x3A } -> TestResult(f, "The computer's large-leak test failed. Start at the fuel cap and filler neck, then the vent valve at the canister, then smoke-test the system.", listOf(0, 1, 3, 2))
            failed.isNotEmpty() -> TestResult(f, "The computer's small-leak test failed (${failed.first().valueText}, limit ${failed.first().limitText}). On these trucks the vent control valve at the canister is the usual leak; then the cap seal. Smoke-test to find it.", listOf(1, 0, 3, 2))
            m.isEmpty() -> TestResult(f, "This engine computer does not report its leak-test results on the standard request, so the order below comes from the code itself. A smoke test is the direct check.$fuelNote", byCode)
            mon?.complete == false -> TestResult(f, "The stored leak-test results are within limits, but the EVAP monitor has not re-run since codes were cleared. It needs a cold start and a steady drive.$fuelNote Re-check after it completes.", byCode)
            else -> TestResult(f, "The computer's last leak tests passed, so the leak is not present now: a cap left loose at a fill-up or a vent valve that sticks now and then. Check the cap seal and re-check after the next cold-start drive.", byCode)
        }
    }

    private suspend fun heaterTest(code: String): TestResult {
        val (bank, sensor) = when (code) {
            "P0030", "P0031", "P0032", "P0135" -> 1 to 1
            "P0036", "P0037", "P0038", "P0141" -> 1 to 2
            "P0050", "P0051", "P0052", "P0155" -> 2 to 1
            else -> 2 to 2
        }
        val all = freshMode06()
        val s = collect("Engine running. Reading sensor and battery.", 8) { (it.rpm ?: 0f) > 400f }
        val d = s.last()
        val mid = 0x41 + (bank - 1) * 4 + (sensor - 1); val otherMid = 0x41 + (2 - bank) * 4 + (sensor - 1)
        val mine = all.filter { it.mid == mid }; val other = all.filter { it.mid == otherMid }
        val name = "B${bank} S${sensor}"
        val where = "$name (${bankSide(bank)})"
        val f = ArrayList<Finding>()
        if (mine.isEmpty()) f += Finding("$name heater test", "not reported", "", -1)
        mine.sortedBy { it.pass }.take(2).forEach { f += Finding("$name heater", it.valueText, it.limitText, if (it.pass) 0 else 2) }
        other.take(1).forEach { f += Finding("B${3 - bank} S${sensor} heater", it.valueText, it.limitText, if (it.pass) 0 else 2) }
        if (sensor == 2) {
            val v = if (bank == 1) d.o2b1s2 else d.o2b2s2
            f += Finding("$name signal", v?.let { String.format("%.2f V", it) } ?: "not reported", "0.1–0.9 V", when { v == null -> -1; v < 0.03f || v > 1.1f -> 1; else -> 0 })
        }
        val volt = d.voltage
        f += Finding("Battery, running", volt?.let { String.format("%.1f V", it) } ?: "—", "12.5 V or more; lowered on purpose at light load", when { volt == null -> -1; volt < 12.5f -> 1; else -> 0 })
        val failed = mine.firstOrNull { !it.pass }
        val low = code in setOf("P0031", "P0037", "P0051", "P0057")
        val high = code in setOf("P0032", "P0038", "P0052", "P0058")
        // guide order: 0 heater open, 1 fuse / wiring, 2 computer driver
        return when {
            failed != null -> TestResult(f, "The computer's own heater test for $where is out of limits (${failed.valueText}, limit ${failed.limitText})" + (if (other.isNotEmpty() && other.all { it.pass }) " while the other bank passes" else "") + ". Unplug the sensor and measure heater resistance across the two same-colour wires; an open reading means replace the sensor.", if (high) listOf(1, 0, 2) else listOf(0, 1, 2))
            mine.isNotEmpty() -> TestResult(f, "The heater test for $where passes right now, so the fault comes and goes. That is usually the connector or harness near the exhaust rather than the sensor: wiggle-test the wiring with the engine running and check the heater fuse.", listOf(1, 0, 2))
            else -> TestResult(f, "This engine computer does not report the heater test for $where on the standard request. " + (if (low) "A circuit-low code is most often an open heater or a blown fuse" else if (high) "A circuit-high code is most often a wire shorted to power" else "Start with heater resistance at the sensor connector") + ", then check supply voltage at the connector with the engine running.", if (low || !high) listOf(0, 1, 2) else listOf(1, 0, 2))
        }
    }

    private suspend fun networkTest(code: String): TestResult {
        val s = collect("Reading battery voltage and module status.", 4) { true }
        val d = s.last()
        val sc = scan ?: return TestResult(emptyList(), "Scan all modules first, so there is a record of which modules answer.", emptyList())
        // unnamed addresses that stay silent may simply not be fitted to this truck, so they do not count as missing
        val asked = sc.modules.filter { it.first != "Engine" && !(it.second == "No answer" && it.first.startsWith("Module ")) }
        val silent = asked.filter { it.second == "No answer" && !it.first.startsWith("Module ") }.map { it.first }
        val holders = sc.faults.filter { it.code.startsWith("U") }.map { it.module }.distinct()
        val running = (d.rpm ?: 0f) > 400f
        val volt = d.voltage
        val lowest = Obd.hist["volt"]?.ordered()?.takeIf { it.isNotEmpty() }?.min()
        val vLevel = when { volt == null -> -1; running && volt < 12.8f -> 2; running && volt < 13.2f -> 1; !running && volt < 11.8f -> 2; !running && volt < 12.2f -> 1; else -> 0 }
        val f = ArrayList<Finding>()
        f += Finding(if (running) "Battery, running" else "Battery, engine off", volt?.let { String.format("%.1f V", it) } ?: "—", if (running) "13.2 V or more" else "12.2 V or more", vLevel)
        if (lowest != null) f += Finding("Lowest, last minute", String.format("%.1f V", lowest), "", if (lowest < 11f) 1 else -1)
        f += Finding("Modules answering", "${asked.count { it.second != "No answer" }} of ${asked.size}", "", if (silent.isEmpty()) 0 else 2)
        if (silent.isNotEmpty()) f += Finding("No answer from", silent.joinToString(", "), "", 2)
        f += Finding("U codes in", holders.joinToString(", ").ifEmpty { "none" }, "", -1)
        // guide order: 0 low battery voltage, 1 module dropped off, 2 CAN wiring
        return when {
            silent.isNotEmpty() -> TestResult(f, "${silent.joinToString(" and ")} did not answer the scan. A module that is offline makes every other module log a network code. Check that module's fuses, grounds and connector before anything else.", listOf(1, 2, 0))
            vLevel == 2 -> TestResult(f, "Every module answers, but battery voltage is low right now. Modules drop off the network when voltage sags. Charge and load-test the battery and check the terminals, then clear and re-scan.", listOf(0, 1, 2))
            holders.size >= 2 -> TestResult(f, "Every module answers now and several logged the code together, which is how a past voltage dip or a brief bus fault looks. Load-test the battery; if the code returns with good voltage, check CAN resistance (about 60 ohms) at the diagnostic connector.", listOf(0, 2, 1))
            else -> TestResult(f, "Every module answers now and voltage is good, so this is a past event, most often low voltage while cranking. Load-test the battery, clear the code in that module with the factory tool and see whether it returns.", listOf(0, 1, 2))
        }
    }

    // ---------------------------------------------------------------- storage

    /** The last full scan of each vehicle, as it was worded when it ran. */
    class KeptScan(val at: Long, val milOn: Boolean, val codes: List<com.cardash.link.SnapCode>)
    @Volatile var kept: Map<String, KeptScan> = emptyMap()
        private set

    private fun save() {
        val f = file ?: return
        runCatching {
            val o = JSONObject()
            o.put("scans", JSONObject().apply { kept.forEach { (car, k) -> put(car, JSONObject().put("at", k.at).put("milOn", k.milOn).put("codes", com.cardash.link.SnapMsg.codesJson(k.codes))) } })
            repair?.let { o.put("repair", JSONObject().put("codes", JSONArray(it.codes)).put("at", it.at)) }
            o.put("snapshots", JSONArray().apply {
                snapshots.forEach { s ->
                    put(JSONObject().put("at", s.at).put("reason", s.reason).put("summary", s.summary).put("series", JSONObject().apply {
                        s.series.forEach { (k, v) -> put(k, JSONArray().apply { v.forEach { put(it.toDouble()) } }) }
                    }))
                }
            })
            f.writeText(o.toString())
        }
    }

    private fun load() {
        val f = file?.takeIf { it.exists() } ?: return
        val o = JSONObject(f.readText())
        o.optJSONObject("repair")?.let { r -> val c = r.getJSONArray("codes"); repair = Repair((0 until c.length()).map { c.getString(it) }, r.getLong("at")) }
        o.optJSONObject("scans")?.let { s -> kept = s.keys().asSequence().mapNotNull { car -> s.optJSONObject(car)?.takeIf { it.optLong("at") > 0 }?.let { car to KeptScan(it.optLong("at"), it.optBoolean("milOn"), com.cardash.link.SnapMsg.readCodes(it.optJSONArray("codes"))) } }.toMap() }
        val a = o.optJSONArray("snapshots") ?: return
        snapshots = (0 until a.length()).map { i ->
            val s = a.getJSONObject(i); val ser = s.getJSONObject("series")
            Snapshot(s.getLong("at"), s.getString("reason"), s.optString("summary"), ser.keys().asSequence().associateWith { k -> val v = ser.getJSONArray(k); FloatArray(v.length()) { v.getDouble(it).toFloat() } })
        }
    }
}
