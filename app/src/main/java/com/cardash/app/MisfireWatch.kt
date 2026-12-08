package com.cardash.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One drive's misfires. [counts] is the engine computer's own count for each cylinder at the last reading.
 * [bands] and [cold] split the part of it Otto saw building up (docs/CHECKS.md 5h).
 */
class MisfireDrive(val start: Long, val last: Long, val car: String, val counts: Map<Int, Int>, val bands: Map<Int, Map<String, Int>>, val cold: Map<Int, Int>) {
    /** How much of a cylinder's count Otto saw building up. */
    fun seen(cyl: Int) = bands[cyl]?.values?.sum() ?: 0
}

object WatchRules {
    const val EVERY_MS = 30_000L
    const val IDLE = "at idle"
    const val LOAD = "under load"
    const val LIGHT = "at light throttle"

    /** What the engine is doing in one reading; null without an engine speed. */
    fun band(rpm: Float?, load: Float?): String? = when {
        rpm == null -> null
        (load ?: 0f) >= 60f || rpm > 3000f -> LOAD
        rpm < 1000f -> IDLE
        else -> LIGHT
    }

    /** The readings of one half minute, sorted by what the engine was doing. */
    class Tally {
        private val n = HashMap<String, Int>()
        private var coolant: Float? = null
        fun add(d: VehicleData) { band(d.rpm, d.loadPct)?.let { n[it] = (n[it] ?: 0) + 1 }; d.coolantC?.let { coolant = it } }
        /** What the engine did most; null with no readings. */
        fun most(): String? = n.maxByOrNull { it.value }?.key
        fun cold(): Boolean = coolant?.let { it < 50f } ?: false
        fun clear() { n.clear() }
    }

    /** Each cylinder's "this drive" count in a set of monitor results. */
    fun counts(results: List<M06>): Map<Int, Int> = results.filter { it.cylinder != null && it.tid == 0x0C }.associate { it.cylinder!! to it.value.toInt() }

    /** The first misfire monitor result outside the engine computer's own limits. */
    fun failing(results: List<M06>): M06? = results.firstOrNull { it.mid in 0xA1..0xAD && !it.pass }

    /** The rise in each cylinder's count between two readings; null when any count fell (the computer began a new count). */
    fun gains(prev: Map<Int, Int>, now: Map<Int, Int>): Map<Int, Int>? {
        if (now.any { (c, v) -> v < (prev[c] ?: 0) }) return null
        return now.mapValues { (c, v) -> v - (prev[c] ?: v) }.filterValues { it > 0 }
    }

    /**
     * The record after one more reading. [drive] is the drive in progress (null starts one); [gains] the rise
     * since the reading before, put down to [band] and, when [cold], to a cold engine.
     */
    fun update(drive: MisfireDrive?, start: Long, at: Long, car: String, now: Map<Int, Int>, gains: Map<Int, Int>, band: String?, cold: Boolean): MisfireDrive {
        val bands = HashMap(drive?.bands.orEmpty()); val c = HashMap(drive?.cold.orEmpty())
        if (band != null) for ((cyl, g) in gains) {
            bands[cyl] = bands[cyl].orEmpty() + (band to ((bands[cyl]?.get(band) ?: 0) + g))
            if (cold) c[cyl] = (c[cyl] ?: 0) + g
        }
        return MisfireDrive(drive?.start ?: start, at, car, now, bands, c)
    }

    /** Whether a reading from an engine started at [started] belongs to [drive]: not if it started after that drive's last reading. */
    fun sameDrive(drive: MisfireDrive, started: Long?) = started == null || started <= drive.last

    /** Where most of the rise Otto saw on a cylinder was counted; null when it saw none. */
    fun mostly(d: MisfireDrive, cyl: Int): String? = d.bands[cyl]?.filterValues { it > 0 }?.maxByOrNull { it.value }?.key

    /** The cylinder with the highest count, when any is above zero. */
    fun worst(counts: Map<Int, Int>): Int? = counts.filterValues { it > 0 }.maxByOrNull { it.value }?.key
}

/**
 * Reads the engine computer's misfire counters every half minute while the engine runs and keeps each drive's
 * totals (docs/CHECKS.md 5h). Fed from the adapter thread; the screen reads the state.
 */
object MisfireWatch {
    /** Drives, oldest first, all vehicles. */
    var drives by mutableStateOf(listOf<MisfireDrive>())
        private set
    /** The rise in each cylinder's count in the newest half minute. */
    var rate by mutableStateOf<Map<Int, Int>>(emptyMap())
        private set
    /** The newest misfire monitor results, and when they were read. */
    var results by mutableStateOf<List<M06>>(emptyList())
        private set
    var at by mutableStateOf(0L)
        private set
    var failing by mutableStateOf<M06?>(null)
        private set

    private var file: File? = null
    private var prev: Map<Int, Int>? = null
    private val tally = WatchRules.Tally()
    private var lastUp = 0L
    private var empty = 0

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "misfire.json")
        runCatching { load() }
    }

    /** A new connection to the vehicle: the next reading is a fresh start, not a rise. */
    fun linkUp() { prev = null; rate = emptyMap(); empty = 0; lastUp = 0; tally.clear() }

    /** One round of engine readings. */
    fun seen(d: VehicleData) = tally.add(d)

    fun due(up: Long, d: VehicleData) = empty < 3 && (d.rpm ?: 0f) > 400f && up - lastUp >= WatchRules.EVERY_MS

    /** The drive in progress for this vehicle, if its last reading is recent. */
    fun current(car: String, wall: Long): MisfireDrive? = drives.lastOrNull()?.takeIf { it.car == car && wall - it.last < 10 * 60_000L }

    /** One reading of the misfire monitors, taken at [up] (tablet clock) and [wall] (date and time). */
    fun took(list: List<M06>, d: VehicleData, up: Long, wall: Long) {
        lastUp = up
        val now = WatchRules.counts(list)
        if (now.isEmpty()) { empty++; return }
        empty = 0
        val demo = Prefs.demo || Obd.status == ObdStatus.DEMO
        results = list; at = wall
        val car = Cars.current.id
        val gains = prev?.let { WatchRules.gains(it, now) }
        val fell = prev != null && gains == null
        // the engine's own running time dates its start; an engine started after the last reading is a new drive
        val started = d.runtimeS?.let { wall - (it * 1000).toLong() }
        val cur = if (fell) null else current(car, wall)?.takeIf { WatchRules.sameDrive(it, started) }
        val next = WatchRules.update(cur, started ?: wall, wall, car, now, gains.orEmpty(), tally.most(), tally.cold())
        rate = gains.orEmpty()
        prev = now; tally.clear()
        if (!demo) {
            drives = ((if (cur != null) drives.dropLast(1) else drives) + next).takeLast(40)
            save()
        }
        val f = WatchRules.failing(list)
        failing = f
        if (f != null) {
            val w = WatchRules.worst(now)
            Health.raise(
                HealthNote(1, "Misfire test failing", "The engine computer's own ${f.name.lowercase(Locale.US)} test reads ${f.valueText} against its limit of ${f.limitText}." +
                    (w?.let { " Cylinder $it has the most: ${now[it]} this drive." } ?: "") + (if (demo) "" else OttoHealth.misfireContext(w, now)) + " Fault finder, Misfire watch, has the counts."),
                "The engine is misfiring." + (w?.let { " Cylinder $it has the most." } ?: "") + (if (demo) "" else OttoHealth.misfireContext(w, now)),
            )
        }
    }

    private fun map(o: JSONObject?): Map<Int, Int> = o?.keys()?.asSequence()?.associate { it.toInt() to o.getInt(it) } ?: emptyMap()
    private fun json(m: Map<Int, Int>) = JSONObject().apply { m.forEach { (k, v) -> put(k.toString(), v) } }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.writeText(JSONArray().apply {
                drives.forEach { d ->
                    put(JSONObject().put("start", d.start).put("last", d.last).put("car", d.car).put("counts", json(d.counts)).put("cold", json(d.cold))
                        .put("bands", JSONObject().apply { d.bands.forEach { (c, b) -> put(c.toString(), JSONObject().apply { b.forEach { (k, v) -> put(k, v) } }) } }))
                }
            }.toString())
        }
    }

    private fun load() {
        val f = file?.takeIf { it.exists() } ?: return
        val a = JSONArray(f.readText())
        drives = (0 until a.length()).map { i ->
            val o = a.getJSONObject(i); val b = o.optJSONObject("bands")
            MisfireDrive(o.getLong("start"), o.getLong("last"), o.getString("car"), map(o.optJSONObject("counts")),
                b?.keys()?.asSequence()?.associate { c -> val x = b.getJSONObject(c); c.toInt() to x.keys().asSequence().associateWith { x.getInt(it) } } ?: emptyMap(), map(o.optJSONObject("cold")))
        }
    }
}

/** The Engine section's Misfires view: this drive split by what the engine was doing, and the last drives side by side. */
@Composable
fun MisfireWatchView() {
    val car = Cars.current
    val mine = MisfireWatch.drives.filter { it.car == car.id }
    val cur = MisfireWatch.current(car.id, System.currentTimeMillis())
    val cyls = (mine.flatMap { it.counts.keys }.maxOrNull() ?: EngineRules.art(car)?.cylinders ?: 0)
    Column(Modifier.fillMaxSize().panel().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Misfire watch", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text("The engine computer's own misfire counters, read every half minute while the engine runs. Otto counts nothing itself.", fontSize = 14.sp, color = Dim)
        MisfireWatch.failing?.let {
            Spacer(Modifier.height(10.dp))
            Text("The engine computer's own ${it.name.lowercase(Locale.US)} test is failing: ${it.valueText} against its limit of ${it.limitText}.", fontSize = 15.sp, color = Warn)
        }
        Spacer(Modifier.height(14.dp))
        Text("THIS DRIVE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
        Spacer(Modifier.height(6.dp))
        val hit = cur?.counts?.filterValues { it > 0 }?.keys?.sorted().orEmpty()
        when {
            cur == null -> Text(if (Obd.live) "No reading yet. The first comes within half a minute of the engine running." else VehicleRules.OFFLINE, fontSize = 15.sp, color = Dim)
            hit.isEmpty() -> Text("No misfires counted on any cylinder.", fontSize = 15.sp, color = Good)
            else -> {
                WatchRow("Cylinder", "Counted", "Last half minute", "Seen building up", "Of that, cold", Dim, true)
                for (c in hit) {
                    val seen = cur.seen(c)
                    WatchRow(
                        "Cylinder $c", String.format(Locale.US, "%,d", cur.counts[c]), MisfireWatch.rate[c]?.let { "+$it" } ?: "—",
                        if (seen == 0) "—" else "$seen, mostly ${WatchRules.mostly(cur, c)}", if (seen == 0) "—" else "${cur.cold[c] ?: 0}", Color.White, false,
                    )
                }
                Text("\"Mostly\" is what the engine did most in the half minutes when the count rose. It is a pointer, not a measurement.", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("LAST DRIVES", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
        Spacer(Modifier.height(6.dp))
        if (mine.isEmpty() || cyls == 0) Text("Nothing recorded yet for this vehicle.", fontSize = 15.sp, color = Dim)
        else {
            val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.US)
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                Text("Started", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(2.4f))
                for (c in 1..cyls) Text("$c", fontSize = 13.sp, color = Dim, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
            for (d in mine.takeLast(10).reversed()) Row(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).background(tc(0x12FFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text(fmt.format(Date(d.start)), fontSize = 15.sp, color = tc(0xFFD5DAE1), maxLines = 1, modifier = Modifier.weight(2.4f))
                for (c in 1..cyls) {
                    val v = d.counts[c]
                    Text(v?.let { String.format(Locale.US, "%,d", it) } ?: "·", fontSize = 15.sp, fontWeight = if ((v ?: 0) > 0) FontWeight.Bold else FontWeight.Normal,
                        color = when { v == null -> Dim; v > 0 -> Warn; else -> tc(0xFF6C7582) }, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun WatchRow(a: String, b: String, c: String, d: String, e: String, color: Color, head: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (head) 2.dp else 5.dp)) {
        val size = if (head) 13.sp else 16.sp
        Text(a, fontSize = size, color = color, fontWeight = if (head) FontWeight.Normal else FontWeight.SemiBold, modifier = Modifier.weight(1.1f), maxLines = 1)
        Text(b, fontSize = size, color = if (head) color else Warn, fontWeight = if (head) FontWeight.Normal else FontWeight.Bold, modifier = Modifier.weight(0.9f), maxLines = 1)
        Text(c, fontSize = size, color = color, modifier = Modifier.weight(1.2f), maxLines = 1)
        Text(d, fontSize = size, color = color, modifier = Modifier.weight(2.4f), maxLines = 1)
        Text(e, fontSize = size, color = color, modifier = Modifier.weight(1f), maxLines = 1)
        Spacer(Modifier.width(2.dp))
    }
}
