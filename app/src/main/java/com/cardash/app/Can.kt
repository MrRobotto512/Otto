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
 * Bus recorder: listens to the car's own network (read-only) to find where things like door and
 * light states live. The owner taps a label ("Driver door"), does that thing a few times, and the
 * recorder reports which bits changed then but sat still while nothing was happening.
 *
 * Everything heard is also written to a log file so it can be analysed afterwards.
 */
object Can {
    enum class Phase { IDLE, BASELINE, READY, CAPTURING }

    /** One signal that moved during an action: message id, byte, bit, and how many times it flipped. */
    data class Bit(val id: Int, val byte: Int, val bit: Int, val flips: Int) {
        override fun toString() = String.format(Locale.US, "%03X · byte %d · bit %d", id, byte, bit)
    }

    val ACTIONS = listOf(
        "Driver door", "Passenger door", "Rear left door", "Rear right door",
        "Tailgate", "Headlights", "Parking lights", "Door locks",
        "Left signal", "Right signal", "Brake pedal", "Parking brake",
    )

    /** True while the adapter should be monitoring the bus instead of polling OBD. */
    @Volatile var active = false
        private set
    var phase by mutableStateOf(Phase.IDLE)
    var status by mutableStateOf("Not recording")
    var frames by mutableIntStateOf(0)
    var ids by mutableIntStateOf(0)
    var countdown by mutableIntStateOf(0)
    var current by mutableStateOf<String?>(null)
    /** Best candidates per action, for the vehicle currently selected. */
    var findings by mutableStateOf(mapOf<String, List<Bit>>())
    var logPath by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val last = HashMap<Int, ByteArray>()
    /** Bits seen changing while nothing was being done: counters, sensors, clocks. Ignored as noise. */
    private val noisy = HashMap<Int, BooleanArray>()
    private val flips = HashMap<Int, IntArray>()
    private var log: BufferedWriter? = null
    private var t0 = 0L
    private var dir: File? = null
    private var frameCount = 0

    private fun findingsFile() = File(dir, "${Prefs.car}-findings.json")

    fun load(ctx: Context) {
        dir = ctx.getExternalFilesDir("canlogs")
        runCatching {
            val o = JSONObject(findingsFile().readText())
            findings = o.keys().asSequence().associateWith { k ->
                val a = o.getJSONArray(k)
                List(a.length()) { a.getJSONObject(it).let { b -> Bit(b.getInt("id"), b.getInt("byte"), b.getInt("bit"), b.getInt("flips")) } }
            }
        }.onFailure { findings = emptyMap() }
    }

    private fun save() {
        val o = JSONObject()
        findings.forEach { (k, v) ->
            o.put(k, JSONArray().apply { v.forEach { put(JSONObject().put("id", it.id).put("byte", it.byte).put("bit", it.bit).put("flips", it.flips)) } })
        }
        runCatching { findingsFile().writeText(o.toString(2)) }
    }

    fun start(ctx: Context) {
        if (active) return
        load(ctx)
        synchronized(this) { last.clear(); noisy.clear(); flips.clear(); frameCount = 0 }
        frames = 0; ids = 0
        t0 = SystemClock.elapsedRealtime()
        val f = File(dir, "${Prefs.car}-${android.text.format.DateFormat.format("yyyyMMdd-HHmmss", System.currentTimeMillis())}.csv")
        log = runCatching { f.bufferedWriter().also { it.write("ms,id,data\n") } }.getOrNull()
        logPath = f.absolutePath
        active = true
        phase = Phase.BASELINE
        status = "Learning what the bus looks like at rest. Don't touch anything…"
        job?.cancel()
        job = scope.launch {
            for (s in 8 downTo 1) { countdown = s; delay(1000) }
            countdown = 0
            phase = Phase.READY
            status = if (frames == 0) "No traffic heard yet. Is the ignition on?" else "Ready. Pick something below, then do it three times."
        }
    }

    fun stop() {
        job?.cancel()
        active = false
        phase = Phase.IDLE; current = null; countdown = 0
        status = if (frames > 0) "Stopped. $frames messages saved." else "Not recording"
        runCatching { log?.close() }
        log = null
    }

    /** Record one action for ten seconds, then work out which bits belong to it. */
    fun capture(label: String) {
        if (phase != Phase.READY) return
        synchronized(this) { flips.clear() }
        mark("start", label)
        current = label
        phase = Phase.CAPTURING
        job?.cancel()
        job = scope.launch {
            for (s in 10 downTo 1) { countdown = s; status = "$label: do it three times now"; delay(1000) }
            countdown = 0
            mark("end", label)
            val found = analyse()
            findings = findings + (label to found)
            save()
            status = if (found.isEmpty()) "Nothing stood out for $label. It may not be on this bus."
            else "$label → ${found.first()}" + if (found.size > 1) "  (+${found.size - 1} other candidates)" else ""
            current = null
            phase = Phase.READY
        }
    }

    private fun mark(what: String, label: String) {
        synchronized(this) { runCatching { log?.write("${SystemClock.elapsedRealtime() - t0},#$what,$label\n") } }
    }

    /**
     * A switch that was worked three times flips about six times. Prefer bits near that, and drop
     * anything that flipped only once or dozens of times (those are counters and analogue values).
     */
    private fun analyse(): List<Bit> = synchronized(this) {
        val out = ArrayList<Bit>()
        for ((id, counts) in flips) for (i in counts.indices) {
            val n = counts[i]
            if (n in 2..14) out += Bit(id, i / 8, 7 - i % 8, n)
        }
        out.sortedBy { kotlin.math.abs(it.flips - 6) }.take(4)
    }

    /** Called from the adapter thread for every message heard. */
    fun onFrame(id: Int, data: ByteArray) {
        synchronized(this) {
            frameCount++
            runCatching {
                log?.write("${SystemClock.elapsedRealtime() - t0},${Integer.toHexString(id).uppercase()},${data.joinToString("") { String.format("%02X", it) }}\n")
            }
            val prev = last[id]
            if (prev != null && prev.size == data.size) {
                val capturing = phase == Phase.CAPTURING
                for (b in data.indices) {
                    val diff = (prev[b].toInt() xor data[b].toInt()) and 0xFF
                    if (diff == 0) continue
                    for (bit in 0..7) if (diff and (0x80 shr bit) != 0) {
                        val idx = b * 8 + bit
                        if (capturing) {
                            if (noisy[id]?.get(idx) != true) flips.getOrPut(id) { IntArray(64) }.let { if (idx < 64) it[idx]++ }
                        } else if (idx < 64) noisy.getOrPut(id) { BooleanArray(64) }[idx] = true
                    }
                }
            }
            last[id] = data
            // publish counts now and then rather than on every message
            if (frameCount % 200 == 0 || frameCount < 20) { frames = frameCount; ids = last.size }
        }
    }

    // ---- demo mode: made-up traffic so the recorder can be tried without a car
    private var demoN = 0

    fun demoTick() {
        demoN++
        // a rolling counter and a changing sensor value: the noise the recorder must learn to ignore
        onFrame(0x180, byteArrayOf((demoN and 0xFF).toByte(), ((demoN * 7) and 0xFF).toByte(), 0x10, 0, 0, 0, 0, 0))
        onFrame(0x1F9, byteArrayOf(0, 0, ((demoN / 3) and 0xFF).toByte(), ((demoN * 13) and 0xFF).toByte(), 0, 0, 0, 0))
        // a body-computer style message: one bit follows whatever is being "done" right now
        val idx = ACTIONS.indexOf(current)
        val on = phase == Phase.CAPTURING && idx >= 0 && (demoN / 14) % 2 == 1
        val body = ByteArray(8)
        if (on) body[idx / 8] = (0x80 shr (idx % 8)).toByte()
        onFrame(0x60D, body)
    }
}
