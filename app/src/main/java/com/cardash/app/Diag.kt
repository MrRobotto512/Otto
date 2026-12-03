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

    private var file: File? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "diag.json")
        runCatching { load() }
    }

    // ---------------------------------------------------------------- modules

    fun modules(car: Car): List<ModuleDef> = when (car.id) {
        // 2015 Armada: older Nissan request, reply is count then (code hi, code lo, status) each
        "armada" -> listOf(
            ModuleDef("Body control", "745", "765", "17FF00"), ModuleDef("Instrument cluster", "743", "763", "17FF00"),
            ModuleDef("Climate control", "744", "764", "17FF00"), ModuleDef("IPDM engine room", "74D", "76D", "17FF00"),
            ModuleDef("Module 74C", "74C", "76C", "17FF00"), ModuleDef("Module 747", "747", "767", "17FF00"),
        )
        // 2012 QX56: UDS request, reply is (code hi, code mid, code lo, status) each
        "qx56" -> listOf(
            ModuleDef("Transmission", "7E1", "7E9", "1902AF"), ModuleDef("ABS / stability", "740", "760", "1902FF"),
            ModuleDef("Body control", "745", "765", "1902FF"), ModuleDef("Instrument cluster", "743", "763", "19023B"),
            ModuleDef("Climate control", "744", "764", "1902FF"), ModuleDef("IPDM engine room", "74D", "76D", "1902FF"),
            ModuleDef("Cruise / driver assist", "75D", "77D", "1902FF"), ModuleDef("Driver seat", "74F", "76F", "1902FF"),
            ModuleDef("Suspension", "704", "724", "1902FF"),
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
        if (r != null) scan = r
        scanning = false; scanStep = ""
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

    fun stopTest() { testJob?.cancel(); testJob = null; testRunning = false; testPhase = ""; testProgress = 0f }

    fun runTest(code: String, kind: TestKind) {
        stopTest()
        testFor = code; testResult = null
        testRunning = true
        testJob = scope.launch {
            try {
                testResult = when (kind) {
                    TestKind.FUEL_TRIM -> fuelTrimTest(code)
                    TestKind.CATALYST -> catalystTest(code)
                }
            } finally { testRunning = false; testPhase = ""; testProgress = 0f }
        }
    }

    /** Waits for [want] samples that satisfy [ok], reporting progress. Samples are taken as the data changes. */
    private suspend fun collect(phase: String, want: Int, ok: (VehicleData) -> Boolean): List<VehicleData> {
        val out = ArrayList<VehicleData>()
        var last: VehicleData? = null
        testPhase = phase; testProgress = 0f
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
        // causes are listed in the guide in this order: 0 vacuum leak, 1 MAF, 2 fuel delivery, 3 bank-specific, 4 exhaust leak / sensor
        return when {
            idleWorst < 8f && revWorst < 8f -> TestResult(f, "Trims are in range on both banks right now, so the $word condition is not present at this moment. Use the freeze frame to see the load and temperature it set at, and re-test under those conditions.", listOf(0, 2, 1, 3, 4))
            rich -> TestResult(f, "The computer is pulling fuel (${pct(-idleWorst)} at idle). Look for excess fuel or under-reported air: leaking injector, fuel pressure too high, purge valve stuck open, or a contaminated air-flow sensor.", listOf(2, 1, 3, 4, 0))
            oneBank && idleWorst - revWorst > 6f -> TestResult(f, "One bank only, and the correction falls as engine speed rises: unmetered air on that bank. Smoke-test that bank's intake runners and gasket first.", listOf(0, 3, 4, 2, 1))
            oneBank -> TestResult(f, "One bank only, so the cause is not shared: a restricted injector, an intake leak at that bank, or an exhaust leak ahead of its air-fuel sensor.", listOf(3, 4, 0, 2, 1))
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
        val bank = if (bank2) "bank 2" else "bank 1"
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

    // ---------------------------------------------------------------- storage

    private fun save() {
        val f = file ?: return
        runCatching {
            val o = JSONObject()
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
        val a = o.optJSONArray("snapshots") ?: return
        snapshots = (0 until a.length()).map { i ->
            val s = a.getJSONObject(i); val ser = s.getJSONObject("series")
            Snapshot(s.getLong("at"), s.getString("reason"), s.optString("summary"), ser.keys().asSequence().associateWith { k -> val v = ser.getJSONArray(k); FloatArray(v.length()) { v.getDouble(it).toFloat() } })
        }
    }
}
