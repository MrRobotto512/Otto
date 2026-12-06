package com.cardash.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import java.io.BufferedWriter
import java.io.File
import java.util.Locale

/**
 * Bus recorder: finds where things like door and light states are reported. The owner taps a label
 * ("Tailgate"), works that thing a few times, and the recorder reports which bits changed then but
 * sat still while nothing was happening.
 *
 * Two ways of getting data. On a truck whose modules are known, it asks them for their live-data
 * blocks (read requests only) because that is where these trucks report body states. Otherwise, or
 * when the owner chooses, it only listens to the traffic that passes the diagnostic connector.
 *
 * Everything received is also written to a log file so it can be analysed afterwards.
 */
object Can {
    enum class Phase { IDLE, BASELINE, READY, CAPTURING }

    /** A module that answers [live] with a block of live data. Byte numbers count from the reply's service byte. */
    class Source(val name: String, val req: String, val rep: String, val live: String) { val id = req.toInt(16) }

    /** One signal that moved during an action. [bit] 7 is the top bit; [active] is the value it takes when the thing is on or open. */
    data class Bit(val id: Int, val byte: Int, val bit: Int, val flips: Int, val active: Int = 1) {
        override fun toString() = "${sourceName(id) ?: String.format(Locale.US, "%03X", id)} · byte $byte · bit $bit"
    }

    val ACTIONS = listOf(
        "Driver door", "Passenger door", "Rear left door", "Rear right door",
        "Tailgate", "Hood", "Lock button", "Unlock button",
        "Headlights", "Parking lights", "High beams", "Fog lights",
        "Left signal", "Right signal", "Brake pedal", "Reverse gear",
    )
    /**
     * Climate controls. Recording one marks its window in the log, which is what lets the set temperatures, fan speed
     * and mode be decoded afterwards; the bits found on the tablet are not used for anything.
     */
    val CLIMATE = listOf(
        "Driver temp", "Passenger temp", "Rear climate", "Fan speed",
        "Air mode", "A/C button", "Recirculate", "Front defrost",
    )
    /**
     * The track buttons on the steering wheel or the radio. Recording one shows whether a press can be seen from the
     * diagnostic connector at all; on many vehicles these buttons are wired straight to the radio and it cannot.
     */
    val BUTTONS = listOf("Next track button", "Previous track button")
    /** Everything the recorder page offers. */
    val ALL = ACTIONS + CLIMATE + BUTTONS

    /** Learned signals the dashboard reports as "open". */
    val OPENABLE = listOf("Passenger door", "Rear left door", "Rear right door", "Tailgate", "Hood")
    val LAMPS = listOf("Headlights", "Parking lights", "High beams", "Fog lights")

    /** The owner's choice to only listen even where the modules could be asked. */
    var listenOnly by mutableStateOf(false)

    /** The modules this vehicle's pack says can be asked for a page of live data. None without a pack. */
    fun sources(car: Car): List<Source> = Packs.forCar(car)?.modules?.mapNotNull { m -> m.pages.firstOrNull()?.takeIf { it.read.startsWith("21") }?.let { Source(m.name, m.request, m.reply, it.read) } } ?: emptyList()
    /** True when recording means asking modules rather than listening. */
    val asking get() = !listenOnly && sources(Cars.current).isNotEmpty()
    private fun sourceName(id: Int) = Cars.list.flatMap { sources(it) }.firstOrNull { it.id == id }?.name

    /** True while the adapter should be recording instead of polling OBD. */
    @Volatile var active = false
        private set
    var phase by mutableStateOf(Phase.IDLE)
    var status by mutableStateOf("Not recording")
    var frames by mutableIntStateOf(0)
    var ids by mutableIntStateOf(0)
    var countdown by mutableIntStateOf(0)
    var current by mutableStateOf<String?>(null)
    /** Candidates per action, best first, for the vehicle currently selected. */
    var findings by mutableStateOf(mapOf<String, List<Bit>>())
    /** Actions whose first candidate the owner has checked and wants shown on the dashboard. */
    var used by mutableStateOf(setOf<String>())
    var logPath by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val last = HashMap<Int, ByteArray>()
    /** What everything read before the action started, so the resting value of each bit is known. */
    private val rest = HashMap<Int, ByteArray>()
    /** Bits seen changing while nothing was being done: counters, sensors, clocks. Ignored as noise. */
    private val noisy = HashMap<Int, BooleanArray>()
    private val flips = HashMap<Int, IntArray>()
    private var log: BufferedWriter? = null
    private var t0 = 0L
    private var dir: File? = null
    private var loadedCar: String? = null
    private var frameCount = 0
    /** The step-by-step teacher is taking a still reading: which sources were heard and which bits changed meanwhile. */
    private var sampling = false
    private val moved = HashMap<Int, BooleanArray>()
    private val heard = HashSet<Int>()

    fun sampleStart() = synchronized(this) { moved.clear(); heard.clear(); sampling = true }

    /** Ends the still reading and returns it: only sources heard during it, so nothing stale is compared. */
    fun sampleEnd(): TeachRules.Snap = synchronized(this) {
        sampling = false
        TeachRules.Snap(heard.mapNotNull { id -> last[id]?.let { id to it.clone() } }.toMap(), moved.mapValues { it.value.clone() })
    }

    /** Stores what the teacher found for [label], best first, in place of any earlier recording of it. Not in demo mode. */
    fun keep(label: String, bits: List<Bit>) {
        if (Obd.status == ObdStatus.DEMO) return
        if (findings[label] != bits) { findings = findings + (label to bits); used = used - label }
        save()
    }

    /** Folder on the tablet where recordings and test logs are kept; null until the app has started its vehicle link. */
    val logDir: File? get() = dir

    private fun findingsFile() = File(dir, "${Prefs.car}-findings.json")

    fun load(ctx: Context) {
        dir = ctx.getExternalFilesDir("canlogs")
        Packs.loadFolder(ctx.getExternalFilesDir("packs"))
        reload()
    }

    private fun reload() {
        loadedCar = Prefs.car
        runCatching {
            val o = JSONObject(findingsFile().readText())
            used = o.optJSONArray("_used")?.let { a -> List(a.length()) { a.getString(it) }.toSet() } ?: emptySet()
            findings = o.keys().asSequence().filter { it != "_used" }.associateWith { k ->
                val a = o.getJSONArray(k)
                List(a.length()) { a.getJSONObject(it).let { b -> Bit(b.getInt("id"), b.getInt("byte"), b.getInt("bit"), b.getInt("flips"), b.optInt("active", 1)) } }
            }
        }.onFailure { findings = emptyMap(); used = emptySet() }
    }

    private fun save() {
        // demo recordings are made-up: never keep them as findings for the real truck
        if (Obd.status == ObdStatus.DEMO) return
        val o = JSONObject()
        findings.forEach { (k, v) ->
            o.put(k, JSONArray().apply { v.forEach { put(JSONObject().put("id", it.id).put("byte", it.byte).put("bit", it.bit).put("flips", it.flips).put("active", it.active)) } })
        }
        o.put("_used", JSONArray(used.toList()))
        runCatching { findingsFile().writeText(o.toString(2)) }
    }

    fun start(ctx: Context) {
        if (active) return
        load(ctx)
        synchronized(this) { last.clear(); rest.clear(); noisy.clear(); flips.clear(); frameCount = 0 }
        frames = 0; ids = 0
        t0 = SystemClock.elapsedRealtime()
        val f = File(dir, "${Prefs.car}-${android.text.format.DateFormat.format("yyyyMMdd-HHmmss", System.currentTimeMillis())}.csv")
        log = runCatching { f.bufferedWriter().also { it.write("ms,id,data\n") } }.getOrNull()
        logPath = f.absolutePath
        active = true
        phase = Phase.BASELINE
        status = "Learning what it looks like at rest. Everything closed and off, don't touch anything…"
        job?.cancel()
        job = scope.launch {
            for (s in 10 downTo 1) { countdown = s; delay(1000) }
            countdown = 0
            phase = Phase.READY
            status = when {
                frames > 0 -> "Ready. Pick something below, then work it three times."
                asking -> "No module has answered yet. Is the ignition on?"
                else -> "No traffic heard yet. Is the ignition on?"
            }
        }
    }

    fun stop() {
        job?.cancel()
        // stopped part-way through an action: keep what was seen rather than throwing it away
        current?.takeIf { phase == Phase.CAPTURING }?.let { finish(it) }
        active = false
        phase = Phase.IDLE; current = null; countdown = 0
        status = if (frames > 0) "Stopped. $frames readings saved." else "Not recording"
        runCatching { log?.close() }
        log = null
    }

    /** Record one action, then work out which bits belong to it. */
    fun capture(label: String) {
        if (phase != Phase.READY) return
        synchronized(this) { flips.clear(); rest.clear(); last.forEach { (k, v) -> rest[k] = v.clone() } }
        mark("start", label)
        current = label
        phase = Phase.CAPTURING
        job?.cancel()
        job = scope.launch {
            val climate = label in CLIMATE
            for (s in (if (climate) 30 else 15) downTo 1) {
                countdown = s
                status = if (climate) "$label: change it one step, wait 5 seconds, change it back, wait 5 seconds. Twice. $s s left" else if (label in BUTTONS) "$label: press and hold it for a full second, let go, 3 times. $s s left" else "$label: work it 3 times, slowly. $s s left"
                delay(1000)
            }
            countdown = 0
            val found = finish(label)
            status = if (found.isEmpty()) "Nothing stood out for $label. It may be reported somewhere else."
            else "$label → ${found.first()}" + if (found.size > 1) "  (+${found.size - 1} other candidates)" else ""
            current = null
            phase = Phase.READY
        }
    }

    private fun finish(label: String): List<Bit> {
        mark("end", label)
        val found = analyse()
        if (found.isNotEmpty() || findings[label] == null) findings = findings + (label to found)
        used = used - label
        save()
        return found
    }

    fun mark(what: String, label: String) {
        synchronized(this) { runCatching { log?.write("${SystemClock.elapsedRealtime() - t0},#$what,$label\n") } }
    }

    /**
     * A switch that was worked three times flips about six times and ends where it began. Prefer bits
     * like that, and drop anything that flipped once or dozens of times (counters and analogue values).
     */
    private fun analyse(): List<Bit> = synchronized(this) {
        val out = ArrayList<Bit>()
        for ((id, counts) in flips) for (i in counts.indices) {
            val n = counts[i]
            if (n !in 1..14) continue
            val resting = rest[id]?.getOrNull(i / 8)?.let { (it.toInt() shr (7 - i % 8)) and 1 } ?: 0
            out += Bit(id, i / 8, 7 - i % 8, n, 1 - resting)
        }
        // a single change ranks last; among equals the body computer first, then the lowest byte (later bytes are often copies)
        val body = Body.REQUEST_ID.toInt(16)
        out.sortedWith(compareBy({ if (it.flips == 1) 20 else kotlin.math.abs(it.flips - 6) + it.flips % 2 }, { if (it.id == body) 0 else 1 }, { it.id }, { it.byte }, { -it.bit })).take(4)
    }

    /** Moves the next candidate for [label] to the front, for when the first one does not follow the switch. */
    fun next(label: String) {
        val l = findings[label] ?: return
        if (l.size < 2) return
        findings = findings + (label to (l.drop(1) + l.first()))
        used = used - label
        save()
    }

    fun toggleUse(label: String) {
        used = if (label in used) used - label else used + label
        save()
    }

    /** Whether a found signal is on right now, from the latest reading; null when there is none. */
    fun isOn(b: Bit): Boolean? = synchronized(this) {
        last[b.id]?.getOrNull(b.byte)?.let { ((it.toInt() shr b.bit) and 1) == b.active }
    }

    /** The checked signals that live in module [id]'s block [b], for the dashboard. */
    fun learned(id: Int, b: IntArray): Map<String, Boolean> {
        if (dir != null && loadedCar != Prefs.car) reload()
        if (used.isEmpty()) return emptyMap()
        val out = HashMap<String, Boolean>()
        for (label in used) {
            val bit = findings[label]?.firstOrNull()?.takeIf { it.id == id && it.byte < b.size } ?: continue
            out[label] = ((b[bit.byte] shr bit.bit) and 1) == bit.active
        }
        return out
    }

    /** The data block in a module's answer to [live], starting at the reply's service byte. */
    fun block(resp: String, live: String): ByteArray? {
        val hex = Diag.stitched(resp)
        val head = String.format(Locale.US, "%02X", live.substring(0, 2).toInt(16) + 0x40) + live.substring(2)
        val at = hex.indexOf(head); if (at < 0) return null
        val s = hex.substring(at)
        return try { ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } } catch (e: NumberFormatException) { null }
    }

    /** Called from the adapter thread for every message heard or block read. */
    fun onFrame(id: Int, data: ByteArray) {
        synchronized(this) {
            frameCount++
            runCatching {
                log?.write("${SystemClock.elapsedRealtime() - t0},${Integer.toHexString(id).uppercase()},${data.joinToString("") { String.format("%02X", it) }}\n")
            }
            if (sampling) heard += id
            val prev = last[id]
            if (prev != null && prev.size == data.size) {
                val capturing = phase == Phase.CAPTURING
                val size = data.size * 8
                for (b in data.indices) {
                    val diff = (prev[b].toInt() xor data[b].toInt()) and 0xFF
                    if (diff == 0) continue
                    for (bit in 0..7) if (diff and (0x80 shr bit) != 0) {
                        val idx = b * 8 + bit
                        if (sampling) moved.getOrPut(id) { BooleanArray(size) }.let { if (idx < it.size) it[idx] = true }
                        if (capturing) {
                            if (noisy[id]?.getOrNull(idx) != true) flips.getOrPut(id) { IntArray(size) }.let { if (idx < it.size) it[idx]++ }
                        } else noisy.getOrPut(id) { BooleanArray(size) }.let { if (idx < it.size) it[idx] = true }
                    }
                }
            }
            last[id] = data
            // blocks arrive a few times a second, bus traffic by the thousand: publish accordingly
            if (frameCount < 20 || frameCount % (if (asking) 1 else 100) == 0) { frames = frameCount; ids = last.size }
        }
    }

    // ---- demo mode: made-up data so the recorder can be tried without a car
    private var demoN = 0
    /** Set by the teacher in demo mode: which thing the made-up data should follow, and whether it is open or on now. */
    @Volatile var demoOn: Boolean? = null
    @Volatile var demoFor: String? = null

    fun demoTick() {
        demoN++
        // a module block with a rolling counter and a changing sensor value (the noise the recorder
        // must learn to ignore) and one bit that follows whatever is being "done" right now
        val idx = ACTIONS.indexOf(demoFor ?: current)
        val on = idx >= 0 && (demoOn ?: (phase == Phase.CAPTURING && (demoN / 14) % 2 == 1))
        val body = ByteArray(76)
        body[0] = 0x61; body[1] = 0x32
        body[60] = (demoN and 0xFF).toByte(); body[61] = ((demoN * 7) and 0xFF).toByte()
        if (on) body[10 + idx / 8] = (0x80 shr (idx % 8)).toByte()
        onFrame(Body.REQUEST_ID.toInt(16), body)
        onFrame(0x1F9, byteArrayOf(0, 0, ((demoN / 3) and 0xFF).toByte(), ((demoN * 13) and 0xFF).toByte(), 0, 0, 0, 0))
    }
}
