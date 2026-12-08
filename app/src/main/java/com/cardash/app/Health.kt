package com.cardash.app

import androidx.compose.ui.graphics.graphicsLayer
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The health brain. Every drive is boiled down to a handful of figures (charging voltage, running temperature,
 * fuel trims, warm idle speed, warm-up time). The figures from past drives are what "normal" means for this
 * particular truck, and the newest drives are compared against them, so a slow drift shows up before it
 * becomes a breakdown. Fixed limits that apply to any healthy engine work from the first drive; the
 * comparisons against this truck's own normal start once there is enough history.
 *
 * It only reads what the engine computer already reports. It is an early warning, not a diagnosis.
 */

/** The two clocks the checks read. On the tablet they are the real ones; a replay on a computer sets them to the
 *  times in the recording, so every "for ten seconds" and "after a minute" rule behaves as it did on the road. */
object Clock {
    /** Milliseconds that only ever count up (time since the tablet started). */
    var up: () -> Long = { SystemClock.elapsedRealtime() }
    /** The date and time, in milliseconds. */
    var wall: () -> Long = { System.currentTimeMillis() }
}

/** One drive, summarised. A figure is null when that drive did not give enough good samples for it. */
class TripRec(val start: Long, val car: String) {
    var runS = 0
    /** Fault codes the engine computer was holding during the drive. */
    var codes = 0
    /** Transmission events the tablet caught during the drive. */
    var flares = 0
    var slips = 0
    var chargeV: Float? = null
    /** The highest voltage the alternator held for a while on this drive (95th percentile). Nissan lowers the charging
     *  voltage on purpose when little power is needed, so the typical figure alone cannot tell a weak alternator from a
     *  resting one; an alternator that reaches full voltage when asked is working. */
    var peakV: Float? = null
    var restV: Float? = null
    var warmC: Float? = null
    var ltft1: Float? = null
    var ltft2: Float? = null
    var idleRpm: Float? = null
    var warmUpS: Float? = null
    var startC: Float? = null
    /** True when this drive's voltages are the engine computer's own figure, not the adapter's reading at the plug. */
    var ecuV = false

    fun json() = JSONObject().apply {
        put("start", start); put("car", car); put("runS", runS); put("codes", codes); put("flares", flares); put("slips", slips); if (ecuV) put("ecuV", true)
        fun p(k: String, v: Float?) { if (v != null) put(k, v.toDouble()) }
        p("chargeV", chargeV); p("peakV", peakV); p("restV", restV); p("warmC", warmC); p("ltft1", ltft1); p("ltft2", ltft2); p("idleRpm", idleRpm); p("warmUpS", warmUpS); p("startC", startC)
    }

    companion object {
        fun from(o: JSONObject) = TripRec(o.optLong("start"), o.optString("car")).apply {
            runS = o.optInt("runS"); codes = o.optInt("codes"); flares = o.optInt("flares"); slips = o.optInt("slips"); ecuV = o.optBoolean("ecuV")
            fun g(k: String) = if (o.has(k)) o.optDouble(k).toFloat() else null
            chargeV = g("chargeV"); peakV = g("peakV"); restV = g("restV"); warmC = g("warmC"); ltft1 = g("ltft1"); ltft2 = g("ltft2"); idleRpm = g("idleRpm"); warmUpS = g("warmUpS"); startC = g("startC")
        }
    }
}

/** Fuel going into the tank, noticed from the gauge reading higher at the next start. */
class Fill(val at: Long, val car: String, val fromPct: Float, val toPct: Float, val km: Double, val gal: Float, val kmPerL: Float?) {
    fun json() = JSONObject().apply { put("at", at); put("car", car); put("from", fromPct.toDouble()); put("to", toPct.toDouble()); put("km", km); put("gal", gal.toDouble()); if (kmPerL != null) put("kmPerL", kmPerL.toDouble()) }
    companion object {
        fun from(o: JSONObject) = Fill(o.optLong("at"), o.optString("car"), o.optDouble("from").toFloat(), o.optDouble("to").toFloat(), o.optDouble("km"), o.optDouble("gal").toFloat(), if (o.has("kmPerL")) o.optDouble("kmPerL").toFloat() else null)
    }
}

/** Something that happened once and would otherwise be gone at key-off: a slip, a flared shift, a warning. Kept with the readings at that moment. */
class Event(val at: Long, val car: String, val kind: String, val title: String, val detail: String) {
    fun json() = JSONObject().apply { put("at", at); put("car", car); put("kind", kind); put("title", title); put("detail", detail) }
    companion object { fun from(o: JSONObject) = Event(o.optLong("at"), o.optString("car"), o.optString("kind"), o.optString("title"), o.optString("detail")) }
}

/** One stretch of time during which the health check kept reporting the same thing: when it was first and last reported,
 *  on how many start-ups, what it said at first and what it said last, and when it stopped being reported. */
class Warned(val car: String, val title: String, val first: Long, val firstDetail: String) {
    var level = 0
    var last = first
    var count = 1
    var detail = firstDetail
    /** When it stopped being reported; 0 while it still is. */
    var cleared = 0L
    fun json() = JSONObject().apply { put("car", car); put("title", title); put("first", first); put("firstDetail", firstDetail); put("level", level); put("last", last); put("count", count); put("detail", detail); put("cleared", cleared) }
    companion object {
        fun from(o: JSONObject) = Warned(o.optString("car"), o.optString("title"), o.optLong("first"), o.optString("firstDetail")).apply {
            level = o.optInt("level"); last = o.optLong("last"); count = o.optInt("count", 1); detail = o.optString("detail"); cleared = o.optLong("cleared")
        }
    }
}

/** A service or repair the owner logged, with the tablet's distance and engine-hours counters at that moment. */
class LogEntry(
    val at: Long, val car: String, val key: String, val km: Double, val engineS: Long,
    /** Entered for an earlier date without saying how far the truck has gone since: distance only counts from the day it was entered. */
    val partial: Boolean = false,
    /** What the job cost, in dollars, when the owner said; 0 otherwise. Kept for the owner's records only. */
    val cost: Float = 0f,
    val note: String = "",
) {
    fun json() = JSONObject().apply { put("at", at); put("car", car); put("key", key); put("km", km); put("engineS", engineS); if (partial) put("partial", true); if (cost > 0f) put("cost", cost.toDouble()); if (note.isNotBlank()) put("note", note) }
    companion object { fun from(o: JSONObject) = LogEntry(o.optLong("at"), o.optString("car"), o.optString("key"), o.optDouble("km"), o.optLong("engineS"), o.optBoolean("partial"), com.cardash.link.SvcRules.okCost(o.optDouble("cost", 0.0)), o.optString("note").take(com.cardash.link.SvcRules.MAX_NOTE)) }
}

/** A routine job and how long it is good for: miles, months and (where idling matters) engine hours, whichever runs out first. */
class ServiceItem(val key: String, val name: String, val miles: Int, val months: Int, val hours: Int)

class ServiceState(val used: Float?, val text: String, val by: String)

/** Something the brain wants the driver to know. level: 0 keep an eye on it, 1 have it checked this week, 2 stop and deal with it. */
class HealthNote(val level: Int, val title: String, val detail: String)

/** One of the tracked figures, for the page. */
class Metric(val name: String, val about: String, val get: (TripRec) -> Float?, val show: (Float) -> String)

object Health {
    /** Finished drives plus the one in progress, oldest first, all cars. */
    var trips by mutableStateOf(listOf<TripRec>())
        private set
    var open by mutableStateOf(false)

    private var file: File? = null
    private const val KEEP = 300
    /** Drives needed before comparisons against this truck's own normal begin. */
    const val LEARN = 5
    private const val RECENT = 3

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "health.json")
        DriveLog.init(File(ctx.filesDir, "drives"))
        runCatching {
            val text = file!!.readText()
            // the first version of the file was just the list of drives
            val o = if (text.trimStart().startsWith("[")) JSONObject().put("trips", JSONArray(text)) else JSONObject(text)
            fun <T> list(k: String, f: (JSONObject) -> T): List<T> = o.optJSONArray(k)?.let { a -> List(a.length()) { f(a.getJSONObject(it)) } } ?: emptyList()
            trips = list("trips") { TripRec.from(it) }; fills = list("fills") { Fill.from(it) }; log = list("log") { LogEntry.from(it) }; jobs = com.cardash.link.JobRules.unpack(o.optJSONArray("jobs")); events = list("events") { Event.from(it) }; warned = list("warned") { Warned.from(it) }
            counts.clear()
            val cs = o.optJSONObject("counts")
            if (cs != null) cs.keys().forEach { k -> cs.optJSONObject(k)?.let { c -> counts[k] = Count(c.optDouble("km", 0.0), c.optLong("engineS"), c.optLong("idleS")) } }
            // before the counters were kept per vehicle there was one set: it belongs to the vehicle the tablet was in
            else if (o.has("km")) counts[Cars.current.id] = Count(o.optDouble("km", 0.0), o.optLong("engineS"), o.optLong("idleS"))
            lastFuelCar = o.optString("lastFuelCar")
            if (o.has("lastFuel")) lastFuel = o.optDouble("lastFuel").toFloat()
            lastFuelAt = o.optLong("lastFuelAt")
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.writeText(JSONObject().apply {
                put("trips", JSONArray().apply { trips.forEach { put(it.json()) } })
                put("fills", JSONArray().apply { fills.forEach { put(it.json()) } })
                put("log", JSONArray().apply { log.forEach { put(it.json()) } })
                put("jobs", com.cardash.link.JobRules.pack(jobs))
                put("events", JSONArray().apply { events.forEach { put(it.json()) } })
                put("warned", JSONArray().apply { warned.forEach { put(it.json()) } })
                put("counts", JSONObject().apply { counts.forEach { (k, c) -> put(k, JSONObject().put("km", c.km).put("engineS", c.engineS).put("idleS", c.idleS)) } })
                put("lastFuelCar", lastFuelCar)
                lastFuel?.let { put("lastFuel", it.toDouble()) }
                if (lastFuelAt > 0) put("lastFuelAt", lastFuelAt)
            }.toString())
        }
    }

    // ------------------------------------------------------------ gathering a drive

    private class Acc(val rec: TripRec) {
        var runMs = 0L
        val volts = ArrayList<Float>(); val cool = ArrayList<Float>(); val l1 = ArrayList<Float>(); val l2 = ArrayList<Float>(); val idle = ArrayList<Float>()
        var minThrottle = Float.MAX_VALUE
        var savedAt = 0L
        var ecuN = 0; var portN = 0
    }

    private var acc: Acc? = null
    private var lastRunAt = 0L
    private var lastSampleAt = 0L
    private var restV: Float? = null
    private var restAt = 0L

    private fun median(l: List<Float>): Float? = if (l.size < 5) null else l.sorted()[l.size / 2]
    private fun thin(l: ArrayList<Float>) { if (l.size > 3000) { val k = l.filterIndexed { i, _ -> i % 2 == 0 }; l.clear(); l.addAll(k) } }

    /** What the climate system reports right now, in the recording's column order; null when none of it is read on this vehicle. */
    private fun climateNow(): FloatArray? {
        val s = Climate.sensors; val r = Climate.read
        if (s == null && r == null) return null
        fun x(v: Float?) = v ?: Float.NaN
        return floatArrayOf(x(s?.get("temp.cabin")), x(s?.get("temp.outside")), x(s?.get("sun.driver")), x(s?.get("sun.passenger")), x(r?.driverC), x(r?.passengerC), x(r?.rearC), x(r?.fan?.toFloat()))
    }

    /** Called with every fresh set of readings from the real truck (never with demo data). */
    @Synchronized
    fun feed(d: VehicleData) {
        // the full record of the drive, for replaying the checks later
        DriveLog.write(Cars.current.id, d, Trans.tcm?.let { t -> floatArrayOf(t.slipRpm?.toFloat() ?: Float.NaN, t.ratio ?: Float.NaN, t.lockAmps ?: Float.NaN, t.fluidC ?: Float.NaN) }, climate = climateNow())
        watch(d)
        d.fuelPct?.let { fuelSeen(it, d.speedKmh ?: 0f) }
        if (d.milOn || d.dtcCount > 0) lastCodes = d.dtcCount.coerceAtLeast(1) else lastCodes = 0
        val now = Clock.up()
        // three minutes without a running engine closes the drive
        if (acc != null && now - lastRunAt > 180_000) finish()
        val running = (d.rpm ?: 0f) > 400f
        if (!running) {
            // key on, engine off: the battery on its own
            if (acc == null) d.battV?.let { restV = it; restAt = now }
            return
        }
        val a = acc ?: Acc(TripRec(Clock.wall(), Cars.current.id)).also {
            if (restV != null && now - restAt < 120_000) it.rec.restV = restV
            restV = null; acc = it; lastSampleAt = now
        }
        lastRunAt = now
        val dt = now - lastSampleAt
        if (dt < 2000) return
        lastSampleAt = now
        a.runMs += minOf(dt, 5000)
        // the tablet's own counters: distance, engine time and time spent idling
        val step = minOf(dt, 5000) / 1000.0
        totalKm += (d.speedKmh ?: 0f) * step / 3600.0
        engineS += step.toLong()
        if (d.speedKmh == 0f) idleS += step.toLong()
        val runS = a.runMs / 1000f
        // how long the engine has really been running, even if the tablet joined the drive late
        val engineS = maxOf(runS, d.runtimeS ?: 0f)
        val c = d.coolantC
        if (c != null) {
            if (a.rec.startC == null) a.rec.startC = c
            if (a.rec.warmUpS == null && (a.rec.startC ?: 99f) <= 45f && c >= 80f) a.rec.warmUpS = engineS
            if (engineS > 900f) { a.cool += c; thin(a.cool) }
        }
        if (engineS > 60f) d.battV?.let { a.volts += it; thin(a.volts); if (d.ecuVolts != null) a.ecuN++ else a.portN++ }
        if (c != null && c >= 75f) {
            d.ltft1?.let { a.l1 += it; thin(a.l1) }
            d.ltft2?.let { a.l2 += it; thin(a.l2) }
            val th = d.throttlePct
            if (th != null) {
                a.minThrottle = minOf(a.minThrottle, th)
                // stopped, foot off the pedal, engine at a believable idle
                if (d.speedKmh == 0f && th < a.minThrottle + 1.5f && (d.rpm ?: 0f) in 450f..1300f) { a.idle += d.rpm!!; thin(a.idle) }
            }
        }
        if (now - a.savedAt > 60_000) { a.savedAt = now; snapshot(a) }
    }

    /** Writes the drive so far into the list (so nothing is lost if the tablet loses power at key-off). */
    private fun snapshot(a: Acc) {
        val r = a.rec
        r.runS = (a.runMs / 1000).toInt()
        r.codes = lastCodes
        r.ecuV = a.ecuN > a.portN
        if (r.runS < 300) { save(); return } // too short to say anything about, but the counters are kept
        r.chargeV = median(a.volts); r.peakV = if (a.volts.size < 20) null else a.volts.sorted()[(a.volts.size * 95) / 100]; r.warmC = median(a.cool); r.ltft1 = median(a.l1); r.ltft2 = median(a.l2); r.idleRpm = median(a.idle)
        trips = (trips.filter { it.start != r.start } + r).takeLast(KEEP)
        save()
    }

    @Synchronized
    fun finish() { acc?.let { snapshot(it) }; acc = null; DriveLog.close() }

    // ------------------------------------------------------------ fuel, service and repairs

    var fills by mutableStateOf(listOf<Fill>())
        private set
    var log by mutableStateOf(listOf<LogEntry>())
        private set
    /** Counted by this tablet while it is connected: distance, engine running time, and the part of that spent stopped. */
    private class Count(var km: Double = 0.0, var engineS: Long = 0, var idleS: Long = 0)
    /** One set of counters for each vehicle, so moving the tablet between vehicles does not mix their distances. */
    private val counts = HashMap<String, Count>()
    private fun count(car: String = Cars.current.id) = counts.getOrPut(car) { Count() }
    var totalKm: Double
        get() = count().km
        private set(v) { count().km = v }
    var engineS: Long
        get() = count().engineS
        private set(v) { count().engineS = v }
    var idleS: Long
        get() = count().idleS
        private set(v) { count().idleS = v }
    /** Which vehicle the last fuel reading came from: a reading from another vehicle says nothing about this one's tank. */
    private var lastFuelCar = ""
    private var lastFuel: Float? = null
    private var lastFuelAt = 0L
    /** The last steady fuel reading from the real truck and when it was taken; null until one has been timed. */
    fun fuelKnown(car: String = Cars.current.id): Pair<Float, Long>? = lastFuel?.let { f -> if (lastFuelAt > 0 && lastFuelCar == car) f to lastFuelAt else null }
    private var fuelChecked = false
    private var lastCodes = 0

    val SERVICE = listOf(
        ServiceItem("oil", "Engine oil and filter", 5000, 6, 200),
        ServiceItem("rotate", "Tire rotation", 7500, 12, 0),
        ServiceItem("air", "Engine air filter", 30000, 36, 0),
        ServiceItem("brake", "Brake fluid", 30000, 24, 0),
        ServiceItem("diff", "Differential fluid", 30000, 36, 0),
        ServiceItem("atf", "Transmission fluid", 60000, 60, 0),
        ServiceItem("coolant", "Engine coolant", 60000, 60, 0),
    )
    /** Routine jobs the owner added, each for one vehicle. Counted like the built-in ones. */
    var jobs by mutableStateOf(listOf<com.cardash.link.CustomJob>())
        private set
    /** The built-in jobs and the owner's own for [car]. */
    fun serviceFor(car: String): List<ServiceItem> = SERVICE + jobs.filter { it.car == car }.map { ServiceItem(it.key, it.name, it.miles, it.months, 0) }
    fun addJob(car: String, name: String, miles: Int, months: Int): Boolean { jobs = com.cardash.link.JobRules.add(jobs, car, name, miles, months) ?: return false; save(); return true }
    /** Takes one of the owner's jobs off the list. What was logged for it stays in the file. */
    fun removeJob(car: String, key: String): Boolean { val left = jobs.filterNot { it.car == car && it.key == key }; if (left.size == jobs.size) return false; jobs = left; save(); return true }
    val REPAIRS = listOf("fix-charge" to "Charging or battery", "fix-cool" to "Cooling system", "fix-fuel" to "Fuel or air mixture", "fix-spark" to "Ignition or misfire", "fix-other" to "Other repair")

    /** The first steady fuel reading after a start is compared with the last one before: clearly higher means fuel went in. */
    private fun fuelSeen(f: Float, speed: Float) {
        if (f < 1f || f > 100f) return
        if (!fuelChecked) {
            if (Clock.up() - upAt < 20_000) return // let the gauge settle
            fuelChecked = true
            val was = lastFuel.takeIf { lastFuelCar == Cars.current.id }
            if (was != null && f - was >= (if (speed > 0f) 12f else 8f)) {
                val car = Cars.current
                val prev = fills.lastOrNull { it.car == car.id }
                val usedL = prev?.let { (it.toPct - was) / 100f * car.tankGal * 3.785f }
                val dist = prev?.let { totalKm - it.km }
                val perL = if (usedL != null && dist != null && usedL > 8f && dist > 50) (dist / usedL).toFloat() else null
                val fill = Fill(Clock.wall(), car.id, was, f, totalKm, (f - was) / 100f * car.tankGal, perL)
                fills = (fills + fill).takeLast(200)
                Moments.note = Moment("Fuel added", String.format(Locale.US, "About %.0f gal · tank at %.0f%%", fill.gal, f), Good, flourish = true)
            }
            lastFuel = f; lastFuelAt = Clock.wall(); lastFuelCar = Cars.current.id
            save()
        } else { lastFuel = (lastFuel ?: f) * 0.9f + f * 0.1f; lastFuelAt = Clock.wall() }
    }

    fun shownFills(): List<Fill> = if (Prefs.demo) demoFills else fills.filter { it.car == Cars.current.id }
    var events by mutableStateOf(listOf<Event>())
        private set

    /** Writes a one-off event to the history straight away, so it is still there after the key is off. Never from demo data. */
    @Synchronized
    fun note(kind: String, title: String, detail: String) {
        DriveLog.mark("$kind | $title | $detail")
        if (Prefs.demo || Obd.status == ObdStatus.DEMO) return
        events = (events + Event(Clock.wall(), Cars.current.id, kind, title, detail)).takeLast(300)
        acc?.rec?.let { if (kind == "flare") it.flares++ else if (kind == "slip") it.slips++ }
        save()
    }

    /** Everything the health check has reported, one entry per stretch, so it can be looked back on long after the banner has gone. */
    var warned by mutableStateOf(listOf<Warned>())
        private set

    /** Called once per start-up with everything the health check is reporting now. Never from demo data. */
    @Synchronized
    private fun keep(notes: List<HealthNote>) {
        if (Prefs.demo || Obd.status == ObdStatus.DEMO) return
        val now = Clock.wall(); val car = Cars.current.id
        val list = ArrayList(warned)
        notes.forEach { n ->
            val open = list.lastOrNull { it.car == car && it.title == n.title && it.cleared == 0L }
            if (open != null) { open.last = now; open.count++; open.detail = n.detail; open.level = maxOf(open.level, n.level) }
            else list += Warned(car, n.title, now, n.detail).apply { level = n.level }
        }
        list.forEach { w -> if (w.car == car && w.cleared == 0L && notes.none { it.title == w.title }) w.cleared = now }
        warned = list.takeLast(400)
        save()
    }

    fun shownWarned(): List<Warned> = if (Prefs.demo) demoWarned else warned.filter { it.car == Cars.current.id }
    private val demoWarned by lazy { listOf(
        Warned("demo", "Fuel trim on bank 1 is high", Clock.wall() - 40 * 86_400_000L, "Adding 14% fuel on recent drives.").apply { level = 1; last = first + 33 * 86_400_000L; count = 41; detail = "Adding 17% fuel on recent drives."; cleared = Clock.wall() - 5 * 86_400_000L },
        Warned("demo", "Charging is weak", Clock.wall() - 3 * 86_400_000L, "Usually 13.2 V with the engine running and never above 13.4 V on recent drives.").apply { level = 1; last = Clock.wall() - 3_600_000L; count = 6; detail = "Usually 13.1 V with the engine running and never above 13.3 V on recent drives." },
    ) }

    fun shownEvents(): List<Event> = if (Prefs.demo) demoEvents else events.filter { it.car == Cars.current.id }
    private val demoEvents = listOf(
        Event(Clock.wall() - 9 * 86_400_000L, "demo", "warn", "The check-engine light just came on", "1 fault code stored · coolant 196°F · 14.1 V · 38 mph"),
        Event(Clock.wall() - 2 * 86_400_000L, "demo", "flare", "Upshift flare, 2nd to 3rd", "Engine speed jumped about 310 rpm before the shift took hold · 30 mph · throttle 22% · 2450 rpm"),
    )

    fun shownLog(): List<LogEntry> = if (Prefs.demo) demoLog else log.filter { it.car == Cars.current.id }
    fun km(): Double = if (Prefs.demo) 9650.0 else totalKm
    fun hours(): Float = if (Prefs.demo) 310f else engineS / 3600f
    /** The real counters and log for one vehicle, whichever vehicle the tablet is in now. Never demo figures. */
    fun kmOf(car: String): Double = counts[car]?.km ?: 0.0
    fun hoursOf(car: String): Float = (counts[car]?.engineS ?: 0L) / 3600f
    fun logOf(car: String): List<LogEntry> = log.filter { it.car == car }
    /** Every vehicle this tablet holds anything about. */
    fun carsSeen(): Set<String> = (trips.map { it.car } + fills.map { it.car } + log.map { it.car } + counts.keys).toSet()

    /** A job logged from the phone for [car]. [kmSince] and the engine time since are what that vehicle has done since [at]. Returns false when it is already there. */
    fun logFor(car: String, key: String, at: Long, kmSince: Double, ranSince: Long, cost: Float = 0f, note: String = ""): Boolean {
        if (log.any { it.car == car && it.key == key && abs(it.at - at) < 60_000 }) return false
        log = (log + LogEntry(at, car, key, (kmOf(car) - kmSince).coerceAtLeast(0.0), ((counts[car]?.engineS ?: 0L) - ranSince).coerceAtLeast(0), cost = cost, note = note)).sortedBy { it.at }
        save()
        return true
    }
    /** When the drive being recorded now began; null when none is. */
    fun driveStart(): Long? = acc?.rec?.start
    fun idleShare(): Float? = if (Prefs.demo) 0.31f else if (engineS > 3600) idleS.toFloat() / engineS else null

    /** The owner logging a job as done today. */
    /**
     * The owner logging a job: done today, or on an earlier date [at]. For an earlier date the distance since is what the
     * owner gives ([kmSince]); engine hours since are taken from the drives recorded after that date.
     */
    fun logDone(key: String, at: Long = Clock.wall(), kmSince: Double? = null, note: String = "") {
        val past = Clock.wall() - at > 43_200_000L
        val ranSince = if (past) shown().filter { it.start >= at }.sumOf { it.runS }.toLong() else 0L
        val e = LogEntry(
            at, if (Prefs.demo) "demo" else Cars.current.id, key, km() - (if (past) kmSince ?: 0.0 else 0.0),
            (hours() * 3600).toLong() - ranSince, past && kmSince == null, note = note,
        )
        if (Prefs.demo) demoLog = (demoLog + e).sortedBy { it.at } else { log = (log + e).sortedBy { it.at }; save() }
    }

    fun undo(e: LogEntry) { if (Prefs.demo) demoLog = demoLog - e else { log = log - e; save() } }

    /** How much of a job's interval has been used since it was last logged. */
    fun serviceState(item: ServiceItem, car: String? = null): ServiceState {
        val last = (if (car == null) shownLog() else logOf(car)).lastOrNull { it.key == item.key } ?: return ServiceState(null, "Not logged yet. Log the next one to start tracking it.", "")
        val mi = (((if (car == null) km() else kmOf(car)) - last.km) * 0.621371).coerceAtLeast(0.0)
        val months = (Clock.wall() - last.at) / 2_629_800_000.0
        val hrs = ((if (car == null) hours() else hoursOf(car)) - last.engineS / 3600f).coerceAtLeast(0f)
        val parts = listOf("distance" to if (item.miles > 0) (mi / item.miles).toFloat() else 0f, "time" to if (item.months > 0) (months / item.months).toFloat() else 0f, "engine hours" to if (item.hours > 0) hrs / item.hours else 0f)
        val (by, used) = parts.maxByOrNull { it.second }!!
        val since = (if (Prefs.imperial) String.format(Locale.US, "%,.0f mi", mi) else String.format(Locale.US, "%,.0f km", mi / 0.621371)) +
            (if (months >= 1) String.format(Locale.US, ", %.0f months", months) else "") + (if (item.hours > 0) String.format(Locale.US, ", %.0f engine hours", hrs) else "")
        val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(last.at))
        return ServiceState(used, "Last done $day · $since ago · ${(used * 100).roundToInt()}% used, by $by" + (if (last.partial) " · distance counted only since it was entered" else ""), by)
    }

    /** What the health figures did across a repair: the three drives before it against the drives since. */
    fun verdict(e: LogEntry, all: List<TripRec>): List<String> {
        val before = all.filter { it.start < e.at }.takeLast(3)
        val after = all.filter { it.start >= e.at }
        if (after.size < 3) return listOf("Waiting for drives since the repair: ${after.size} of 3.")
        if (before.isEmpty()) return listOf("No drives were recorded before this repair, so there is nothing to compare.")
        val out = ArrayList<String>()
        val steps = listOf(0.3f, 0.2f, 4f, 4f, 4f, 60f, 120f)
        metrics.forEachIndexed { i, m ->
            val b = med(before, m.get) ?: return@forEachIndexed
            val a = med(after, m.get) ?: return@forEachIndexed
            if (abs(a - b) >= steps[i]) out += "${m.name}: ${m.show(b)} before, ${m.show(a)} since"
        }
        val cb = before.maxOf { it.codes }; val ca = after.takeLast(3).maxOf { it.codes }
        if (cb != ca || cb > 0) out += if (ca == 0) "Fault codes: $cb before, none on the last three drives" else "Fault codes: $cb before, $ca still stored"
        if (out.isEmpty()) out += "None of the tracked figures changed across this repair."
        return out
    }

    private var demoFills by mutableStateOf(List(4) { i ->
        Fill(Clock.wall() - (26 - i * 7) * 86_400_000L, "demo", 18f + i, 96f, 8000.0 + i * 480, 21.5f + i * 0.3f, if (i == 0) null else 6.1f - i * 0.15f)
    })
    private var demoLog by mutableStateOf(listOf(
        LogEntry(Clock.wall() - 150 * 86_400_000L, "demo", "oil", 3200.0, 150 * 3600L),
        LogEntry(Clock.wall() - 400 * 86_400_000L, "demo", "rotate", 600.0, 20 * 3600L),
        LogEntry(Clock.wall() - 5 * 86_400_000L, "demo", "fix-fuel", 9400.0, 300 * 3600L),
    ))

    // ------------------------------------------------------------ speaking up

    private var last: VehicleData? = null
    private val KEPT = setOf("The engine is overheating", "The battery is not charging", "The check-engine light just came on")

    /** The note on the dashboard right now, if any. */
    var alert by mutableStateOf<HealthNote?>(null)
    /** Whether that note came from demo data. */
    var alertDemo = false
        private set
    private var upAt = 0L
    private var briefed = false
    private val told = HashSet<String>()
    private var hotSince = 0L
    private var lowSince = 0L
    private var milWas: Boolean? = null
    private var milSeenAt = 0L

    /** The link to the truck has just come up: a new key-on. */
    fun linkUp() {
        upAt = Clock.up(); briefed = false; fuelChecked = false; told.clear(); hotSince = 0; lowSince = 0; milWas = null; milSeenAt = 0; alert = null
    }

    /** Takes back a warning whose cause has gone (a door that has been closed), so it can be given again. */
    fun clear(title: String) { told.remove(title); if (alert?.title == title) alert = null }

    /** Whether this warning has already been given since the key was turned. */
    fun wasTold(title: String) = title in told

    /** How a warning is spoken. A replay on a computer has no voice and sets this to collect the words instead. */
    var speak: (String) -> Unit = { Tts.announce(it) }

    /** The tone that goes with a warning, given its level. Set by the app once it is up; a replay on a computer has none. */
    var chime: (Int) -> Unit = {}

    /** For replays: told about every warning as it is raised. */
    var onRaise: ((HealthNote) -> Unit)? = null

    /** For replays: forget everything, as on a tablet that has never seen a drive. Nothing is written to storage. */
    @Synchronized
    fun wipe() {
        check(file == null) { "wipe() is for replays only; this tablet has stored data" }
        trips = emptyList(); fills = emptyList(); log = emptyList(); events = emptyList(); warned = emptyList()
        acc = null; restV = null; counts.clear(); lastFuelCar = ""; lastFuel = null; lastFuelAt = 0; lastCodes = 0; last = null
        linkUp()
    }

    fun raise(n: HealthNote, spoken: String) {
        if (!told.add(n.title)) return // once per key-on
        onRaise?.invoke(n)
        if (n.title in KEPT) last?.let { d ->
            note("warn", n.title, listOfNotNull(
                if (d.milOn || d.dtcCount > 0) "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored" else null,
                d.coolantC?.let { if (Prefs.imperial) "coolant ${(it * 1.8f + 32).roundToInt()}°F" else "coolant ${it.roundToInt()}°C" },
                d.battV?.let { String.format(Locale.US, "%.1f V", it) },
                d.speedKmh?.let { if (Prefs.imperial) "${(it * 0.621371f).roundToInt()} mph" else "${it.roundToInt()} km/h" },
            ).joinToString(" · "))
        }
        if ((alert?.level ?: -1) <= n.level) { alert = n; alertDemo = Prefs.demo }
        if (n.level >= 1) chime(n.level)
        if (n.level >= 2 || Prefs.healthVoice) speak(spoken)
    }

    /** Looks at the live readings for things that cannot wait for a trend, and gives the start-up check once. */
    fun watch(d: VehicleData) {
        last = d
        val now = Clock.up()
        val running = (d.rpm ?: 0f) > 400f
        // overheating: ten seconds at or above 110°C / 230°F
        val c = d.coolantC
        if (c != null && c >= 110f) { if (hotSince == 0L) hotSince = now } else hotSince = 0
        if (hotSince != 0L && now - hotSince > 10_000) raise(
            HealthNote(2, "The engine is overheating", "Pull over when it is safe, switch the engine off and let it cool. Do not open the radiator cap while it is hot."),
            "Warning. The engine is overheating. Pull over when it is safe and switch the engine off.",
        )
        // not charging: two full minutes under 12.5 V with the engine running, after the first minute. The limit sits below
        // what the truck's own charging control settles at when it is resting the alternator (about 12.8 to 13.2 V).
        val v = d.battV
        if (running && v != null && v < 12.5f && (d.runtimeS ?: 0f) > 60f) { if (lowSince == 0L) lowSince = now } else lowSince = 0
        if (lowSince != 0L && now - lowSince > 120_000) raise(
            HealthNote(2, "The battery is not charging", "The truck is running off the battery and will stop when it is empty. Switch off what you do not need and head somewhere safe."),
            "Warning. The battery is not charging. The truck will only run until the battery is empty. Head somewhere safe.",
        )
        // the check-engine light coming on during the drive (its state is only trusted a while after the link comes up)
        if (milSeenAt == 0L && now - upAt > 20_000) { milSeenAt = now; milWas = d.milOn }
        else if (milSeenAt != 0L) {
            if (milWas == false && d.milOn) raise(
                HealthNote(1, "The check-engine light just came on", "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored. If the light is flashing or the engine runs rough, ease off and stop soon. Otherwise have it read: Fault finder can do that when parked."),
                "The check-engine light just came on. If it is flashing or the engine runs rough, ease off and stop soon.",
            )
            milWas = d.milOn
        }
        if (!briefed && now - upAt > 12_000 && c != null) { briefed = true; brief(d) }
    }

    /** The start-up check: the most serious thing the recent drives show, or that all is well. */
    private fun brief(d: VehicleData) {
        val list = shown()
        val all = ArrayList(findings(list))
        val notes = ArrayList(all.filter { it.level >= 1 })
        if (d.milOn || d.dtcCount > 0) notes += HealthNote(1, "The check-engine light is on", "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored. Fault finder can read ${if (d.dtcCount > 1) "them" else "it"} when parked.")
        notes.sortByDescending { it.level }
        keep(all.filter { it.level == 0 } + notes) // everything reported at this start-up goes into the history
        val worst = notes.firstOrNull()
        if (worst != null) {
            val more = notes.size - 1
            raise(worst, "Health check. ${worst.title}." + (if (more > 0) " And $more other thing${if (more > 1) "s" else ""} to look at." else "") +
                if (worst.level >= 2) " Please deal with this before driving far." else " Details are on the vehicle page.")
        } else if (list.isNotEmpty() && Prefs.healthVoice) speak("Health check: nothing unusual.")
    }

    // ------------------------------------------------------------ what it has learned

    /** Said once above the findings instead of at the end of each one. */
    const val VOLT_NOTE = "Voltages are read at the diagnostic port; a meter at the battery confirms them."
    const val VOLT_NOTE_ECU = "Voltages are the engine computer's own reading; a meter at the battery confirms them."
    private val VOLT_METRICS = setOf("Charging voltage", "Charging peak", "Battery, key on")
    fun isVolt(m: Metric) = m.name in VOLT_METRICS
    /** The drives a voltage figure is judged from: once any drive has the engine computer's voltage, only those, so the
     *  adapter's lower reading on older drives is not mixed in. Until then, all of them. */
    fun voltDrives(list: List<TripRec>): List<TripRec> = list.filter { it.ecuV }.ifEmpty { list }
    fun voltsFromEcu(list: List<TripRec>) = list.any { it.ecuV }
    fun aboutVolts(title: String) = title.contains("harging") || title.contains("attery")

    /** A charging fault and a low battery are shown as one finding: the second is listed inside the first. */
    private val CHARGE_FAULTS = setOf("Charging is weak", "The battery is not being charged")
    fun group(finds: List<HealthNote>): List<Pair<HealthNote, HealthNote?>> {
        val lead = finds.firstOrNull { it.title in CHARGE_FAULTS }
        val batt = finds.firstOrNull { it.title.endsWith("low before starting") }
        if (lead == null || batt == null) return finds.map { it to null }
        return finds.filter { it !== batt }.map { it to if (it === lead) batt else null }
    }

    val metrics = listOf(
        Metric("Charging voltage", "Engine running · diagnostic port", { it.chargeV }) { String.format(Locale.US, "%.1f V", it) },
        Metric("Charging peak", "Healthy is about 14 V", { it.peakV }) { String.format(Locale.US, "%.1f V", it) },
        Metric("Battery, key on", "Before starting · diagnostic port", { it.restV }) { String.format(Locale.US, "%.1f V", it) },
        Metric("Coolant, warm", "Once fully warm", { it.warmC }) { Fmt.temp(it) + Fmt.tempUnit },
        Metric("Fuel trim, bank 1", "Fuel added or removed", { it.ltft1 }) { String.format(Locale.US, "%+.0f%%", it) },
        Metric("Fuel trim, bank 2", "The other side of the engine", { it.ltft2 }) { String.format(Locale.US, "%+.0f%%", it) },
        Metric("Warm idle", "Stopped, foot off, engine warm", { it.idleRpm }) { "${it.roundToInt()} rpm" },
        Metric("Warm-up time", "Cold start to 80°C / 176°F", { it.warmUpS }) { String.format(Locale.US, "%.0f min", it / 60f) },
    )

    /** The drives for the car in use; made-up ones in demo mode so the page can be tried. */
    fun shown(): List<TripRec> = if (Prefs.demo) demoTrips else trips.filter { it.car == Cars.current.id }

    private fun med(l: List<TripRec>, get: (TripRec) -> Float?): Float? = l.mapNotNull(get).let { if (it.isEmpty()) null else it.sorted()[it.size / 2] }

    /** This truck's own normal for a figure: the middle value of its earlier drives. Null until there are enough. */
    fun normal(list: List<TripRec>, get: (TripRec) -> Float?): Float? {
        val base = list.dropLast(RECENT).mapNotNull(get)
        return if (base.size < LEARN) null else base.sorted()[base.size / 2]
    }

    fun recent(list: List<TripRec>, get: (TripRec) -> Float?): Float? = med(list.takeLast(RECENT), get)

    fun findings(list: List<TripRec>, car: String? = null): List<HealthNote> {
        val out = ArrayList<HealthNote>()
        fun v(x: Float) = String.format(Locale.US, "%.1f V", x)
        fun t(x: Float) = Fmt.temp(x) + Fmt.tempUnit

        // ---- fixed limits. docs/CHECKS.md is the reference: a limit that is general practice and not yet proven for the
        // vehicle stays at level 0 (a note and a history entry, no banner)
        val vl = voltDrives(list)
        recent(vl) { it.chargeV }?.let { c ->
            // this truck's computer lowers the charging voltage on purpose when little power is needed, so a low typical
            // figure is only a fault when the alternator also never reaches full voltage during the drive
            val peak = recent(vl) { it.peakV }
            when {
                c < 13.3f && peak != null && peak >= 13.8f -> out += HealthNote(0, "Charging runs low, and the alternator is working", "Usually ${v(c)} with the engine running, reaching ${v(peak)} on recent drives. This truck lowers its charging voltage on purpose when little power is needed. Nothing to do; noted here for whoever looks after the truck.")
                c < 12.8f && (peak == null || peak < 13.3f) -> out += HealthNote(2, "The battery is not being charged", "Only ${v(c)} with the engine running on recent drives. The truck is running off the battery and will stop when it is empty. Have the alternator and belt checked before the next trip.")
                c < 13.3f && peak != null -> out += HealthNote(1, "Charging is weak", "Usually ${v(c)} with the engine running, never above ${v(peak)} on recent drives. A healthy alternator reaches about 14 V. Have the alternator and battery connections tested.")
                c < 13.3f -> out += HealthNote(0, "Charging voltage is low; the alternator is not judged yet", "Usually ${v(c)} with the engine running on recent drives. This truck lowers its charging voltage on purpose when little power is needed, so this can be normal. The highest voltage on each drive is now recorded: a working alternator reaches about 14 V. After a few more drives this note becomes either all clear or a warning. Until then, slow cranking or dimming lights mean have it tested.")
                c > 15.1f -> out += HealthNote(0, "Charging voltage is too high", "${v(c)} with the engine running. Overcharging damages the battery and electronics; have the voltage regulator checked.")
            }
        }
        recent(vl) { it.restV }?.let { r ->
            if (r < 11.9f) out += HealthNote(0, "The battery is low before starting", "${v(r)} with the key on and the engine off, which reads lower than a rested battery. It may not start on a cold morning; have the battery tested.")
            else if (r < 12.2f) out += HealthNote(0, "The battery is a little low before starting", "${v(r)} with the key on and the engine off, which reads lower than a battery left to rest. Short trips can cause this; a battery test will tell.")
        }
        recent(list) { it.warmC }?.let { w ->
            if (w > 106f) out += HealthNote(0, "The engine is running hot", "About ${t(w)} once warm on recent drives. Check the coolant level with the engine cold and have the cooling system looked at before a long trip.")
            else if (w < 74f) out += HealthNote(0, "The engine never fully warms up", "It settles at about ${t(w)}. A thermostat stuck open is the usual cause; it wastes fuel and weakens the heater.")
        }
        for ((bank, get) in listOf<Pair<Int, (TripRec) -> Float?>>(1 to { it.ltft1 }, 2 to { it.ltft2 })) {
            val f = recent(list, get) ?: continue
            val way = if (f > 0) "adding" else "removing"
            val why = if (f > 0) "An air leak, a dirty air-flow sensor or weak fuel delivery are the usual causes." else "A leaking injector, high fuel pressure or a dirty air-flow sensor are the usual causes."
            if (abs(f) >= 20f) out += HealthNote(0, "Fuel mixture is far off on bank $bank", "The computer is $way ${abs(f).roundToInt()}% fuel to compensate; a check-engine light is likely soon. $why")
            else if (abs(f) >= 10f) out += HealthNote(0, "Fuel mixture is drifting on bank $bank", "The computer is $way ${abs(f).roundToInt()}% fuel to compensate. $why")
        }
        val f1 = recent(list) { it.ltft1 }; val f2 = recent(list) { it.ltft2 }
        if (f1 != null && f2 != null && abs(f1 - f2) >= 9f && abs(f1) < 10f && abs(f2) < 10f)
            out += HealthNote(0, "The two sides of the engine disagree on fuel", String.format(Locale.US, "Bank 1 is at %+.0f%% and bank 2 at %+.0f%%. A problem on one side only (an air leak or an injector) is the usual cause.", f1, f2))

        // ---- changes against this truck's own normal
        fun drift(get: (TripRec) -> Float?, by: Float, say: (now: Float, was: Float) -> HealthNote?) {
            val was = normal(list, get) ?: return
            val now = recent(list, get) ?: return
            if (abs(now - was) >= by) say(now, was)?.let { n -> if (out.none { it.title == n.title }) out += n }
        }
        drift({ it.chargeV }, 0.4f) { now, was -> if (now < was && now >= 13.3f) HealthNote(0, "Charging voltage has dropped", "${v(now)} on recent drives; this truck normally holds ${v(was)}. Worth a look at the belt and battery connections.") else null }
        drift({ it.restV }, 0.3f) { now, was -> if (now < was && now >= 12.2f) HealthNote(0, "The battery is resting lower than it used to", "${v(now)} before starting; it used to sit at ${v(was)}. An ageing battery does this before it fails.") else null }
        drift({ it.warmC }, 6f) { now, was -> if (now in 74f..106f) HealthNote(0, if (now > was) "The engine is running warmer than it used to" else "The engine is running cooler than it used to", "About ${t(now)} once warm; this truck normally settles at ${t(was)}.") else null }
        drift({ it.ltft1 }, 6f) { now, was -> if (abs(now) < 10f) HealthNote(0, "Fuel trim on bank 1 has shifted", String.format(Locale.US, "Now %+.0f%%, normally %+.0f%% for this truck.", now, was)) else null }
        drift({ it.ltft2 }, 6f) { now, was -> if (abs(now) < 10f) HealthNote(0, "Fuel trim on bank 2 has shifted", String.format(Locale.US, "Now %+.0f%%, normally %+.0f%% for this truck.", now, was)) else null }
        drift({ it.idleRpm }, 80f) { now, was -> HealthNote(0, if (now > was) "The engine is idling faster than it used to" else "The engine is idling slower than it used to", "${now.roundToInt()} rpm warm; this truck normally idles at ${was.roundToInt()} rpm.") }
        list.takeLast(RECENT).let { rec ->
            val fl = rec.sumOf { it.flares }; val sl = rec.sumOf { it.slips }
            if (fl + sl > 0) out += HealthNote(if (fl + sl >= 3) 1 else 0, "The transmission slipped or flared",
                "$fl flared upshift${if (fl == 1) "" else "s"} and $sl slip${if (sl == 1) "" else "s"} at steady load over the last ${rec.size} drive${if (rec.size == 1) "" else "s"}. Each one is in the Logbook with the readings at that moment. Once or twice on a grade can be normal; a pattern is worth a fluid check.")
        }
        for (item in serviceFor(car ?: Cars.current.id)) {
            val st = serviceState(item, car)
            val u = st.used ?: continue
            if (u >= 1.1f) out += HealthNote(0, "${item.name} is overdue", st.text)
            else if (u >= 0.9f) out += HealthNote(0, "${item.name} is due soon", st.text)
        }
        return out.sortedByDescending { it.level }
    }

    /** Made-up history for demo mode: a charging system slowly weakening and a lean bank 1. */
    private val demoTrips: List<TripRec> by lazy {
        List(14) { i ->
            TripRec(Clock.wall() - (14 - i) * 86_400_000L, "demo").apply {
                runS = 1500 + i * 40
                val late = (i - 8).coerceAtLeast(0)
                chargeV = 14.2f - late * 0.14f; peakV = 14.4f - late * 0.16f; restV = 12.6f - late * 0.03f; warmC = 90f + (i % 3) - 1
                ltft1 = 2f + late * 2.1f; ltft2 = 2.5f - (i % 2); idleRpm = 655f + (i % 4) * 6; warmUpS = 420f + (i % 5) * 20; startC = 18f
            }
        }
    }
}

private val LEVEL_COLOR = listOf(Dim, Warn, Bad)
private val LEVEL_NAME = listOf("Keep an eye on it", "Have it checked this week", "Deal with this before driving far")

@Composable
fun HealthPage(onClose: (() -> Unit)? = null) {
    val list = Health.shown()
    val finds = Health.findings(list)
    var tab by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize(), color = tc(0xFF0B0D10), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onClose != null) RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("History", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    val learned = (list.size - 3).coerceAtLeast(0)
                    Text(
                        (if (Prefs.demo) "Demo mode: made-up history  ·  " else "") + when {
                            list.isEmpty() -> "No drives yet  ·  a drive counts after five minutes running"
                            learned < Health.LEARN -> "${list.size} drive${if (list.size == 1) "" else "s"} recorded  ·  its own normal is learned after ${Health.LEARN + 3}"
                            else -> "Normal learned from ${list.size} drives, compared with the last three"
                        },
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                var saved by remember { mutableStateOf<String?>(null) }
                androidx.compose.runtime.LaunchedEffect(saved) { if (saved != null) { kotlinx.coroutines.delay(8000); saved = null } }
                OutlinedButton({ saved = Export.report(ctx)?.let { "Saved in Download/CarDash" } ?: "Could not save" }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) { Text(saved ?: "Export", fontSize = 16.sp) }
                Spacer(Modifier.width(10.dp))
                VSwitch(listOf("Trends", "Drives", "Logbook"), tab) { tab = it }
            }
            Spacer(Modifier.height(10.dp))
            if (tab == 2) Logbook(list) else if (tab == 1) Drives(list) else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // ---- what it has noticed
                Column(Modifier.weight(0.42f).fillMaxHeight().vpanel().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("What it has noticed", fontSize = 12.sp, color = Dim)
                    if (finds.any { Health.aboutVolts(it.title) }) Text(if (Health.voltsFromEcu(list)) Health.VOLT_NOTE_ECU else Health.VOLT_NOTE, fontSize = 13.sp, lineHeight = 17.sp, color = Dim)
                    if (finds.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(34.dp), tint = if (list.isEmpty()) Dim else Good)
                        Spacer(Modifier.width(10.dp))
                        Text(if (list.isEmpty()) "Nothing to compare yet." else "Nothing unusual in the recent drives.", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    }
                    Health.group(finds).forEach { (f, with) ->
                        val c = LEVEL_COLOR[f.level]
                        Column(Modifier.fillMaxWidth().vpanel(if (f.level == 0) Look.Edge else c.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (f.level == 0) Icons.Filled.Visibility else Icons.Filled.Warning, null, Modifier.size(20.dp), tint = c)
                                Spacer(Modifier.width(8.dp))
                                Text(LEVEL_NAME[f.level], fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c)
                            }
                            Text(f.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp, modifier = Modifier.padding(top = 4.dp))
                            Text(f.detail, fontSize = 15.sp, lineHeight = 20.sp, color = tc(0xFFCDD3DB), modifier = Modifier.padding(top = 2.dp))
                            if (with != null) {
                                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(Look.Edge))
                                Text("Seen with it: ${with.title.replaceFirstChar { it.lowercase() }}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp, modifier = Modifier.padding(top = 8.dp))
                                // its own advice is covered by the finding it sits in, so only the reading is repeated
                                Text(with.detail.substringBefore(". ").trimEnd('.') + ".", fontSize = 13.sp, lineHeight = 17.sp, color = Dim, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                    Text("An early warning, not a diagnosis. A warning light or a gauge in the red always comes first.", fontSize = 12.sp, lineHeight = 15.sp, color = Dim)
                }
                // ---- the figures it tracks
                // two columns of four, so every figure is in view without scrolling
                Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Health.metrics.chunked(2).forEach { pair ->
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { m ->
                                val from = if (Health.isVolt(m)) Health.voltDrives(list) else list
                                val now = Health.recent(from, m.get)
                                val was = Health.normal(from, m.get)
                                val series = from.takeLast(30).mapNotNull(m.get)
                                Column(Modifier.weight(1f).fillMaxHeight().vpanel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(m.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text(now?.let(m.show) ?: "—", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (now == null) Dim else Color.White, maxLines = 1)
                                    }
                                    Text(if (Health.isVolt(m) && Health.voltsFromEcu(list)) m.about.replace("diagnostic port", "engine computer") else m.about, fontSize = 12.sp, lineHeight = 15.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(Modifier.weight(1f).padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                                        Spark(series, Modifier.weight(1f).fillMaxHeight())
                                        Spacer(Modifier.width(10.dp))
                                        Text(if (was != null) "normally ${m.show(was)}" else if (now != null) "still learning" else "not seen yet", fontSize = 12.sp, color = Dim, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The last drives side by side, newest first: what each one recorded, exactly as kept. A dash is a figure that drive never reached. */
@Composable
private fun ColumnScope.Drives(trips: List<TripRec>) {
    val fmt = remember { java.text.SimpleDateFormat("MMM d, h:mm a", Locale.US) }
    val heads = listOf("Charging", "Peak", "Key on", "Warm", "Trim 1", "Trim 2", "Idle rpm", "Warm-up")
    Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text("Started", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(2.2f))
            Text("Ran", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1f))
            heads.forEach { Text(it, fontSize = 13.sp, color = Dim, maxLines = 1, modifier = Modifier.weight(1.15f)) }
            Text("Codes", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(0.8f))
        }
        if (trips.isEmpty()) Text("No drives recorded yet. A drive counts once the engine has run for five minutes.", fontSize = 15.sp, color = Dim, modifier = Modifier.padding(10.dp))
        trips.takeLast(DriveRules.ROWS).reversed().forEach { t ->
            Row(Modifier.fillMaxWidth().padding(top = 5.dp).clip(RoundedCornerShape(10.dp)).background(tc(0x12FFFFFF)).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(fmt.format(java.util.Date(t.start)), fontSize = 15.sp, color = tc(0xFFD5DAE1), maxLines = 1, modifier = Modifier.weight(2.2f))
                Text(DriveRules.ran(t.runS), fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                Health.metrics.forEach { m -> val v = m.get(t); Text(v?.let(m.show)?.removeSuffix(" rpm") ?: "—", fontSize = 15.sp, color = if (v == null) tc(0xFF6C7582) else Color.White, maxLines = 1, modifier = Modifier.weight(1.15f)) }
                Text(if (t.codes > 0) "${t.codes}" else "0", fontSize = 15.sp, fontWeight = if (t.codes > 0) FontWeight.Bold else FontWeight.Normal, color = if (t.codes > 0) Warn else tc(0xFF6C7582), modifier = Modifier.weight(0.8f))
            }
        }
        Spacer(Modifier.weight(1f))
        Text("The last ${DriveRules.ROWS} drives at most. Trends compares these against this vehicle's own normal; nothing here is judged.", fontSize = 13.sp, color = Dim)
    }
}

object DriveRules {
    /** As many drives as fit the page without scrolling. */
    const val ROWS = 9
    /** How long the engine ran, in whole minutes, or hours and minutes past an hour. */
    fun ran(s: Int): String = (s / 60).let { m -> if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
}

/** Service due, fill-ups and repairs: the part of the history the owner acts on. */
/** The calendar day picked (which the picker gives as midnight UTC) as noon of that day here. */
private fun localNoon(utc: Long): Long {
    val u = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
    return java.util.Calendar.getInstance().apply {
        set(u.get(java.util.Calendar.YEAR), u.get(java.util.Calendar.MONTH), u.get(java.util.Calendar.DAY_OF_MONTH), 12, 0, 0)
    }.timeInMillis
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.Logbook(trips: List<TripRec>) {
    var pickFor by remember { mutableStateOf<String?>(null) }
    var pickedAt by remember { mutableStateOf<Long?>(null) }
    pickFor?.let { key ->
        val at = pickedAt
        if (at == null) {
            val st = androidx.compose.material3.rememberDatePickerState()
            // today or earlier only
            val day = st.selectedDateMillis?.let { localNoon(it) }?.takeIf { it - 43_200_000L <= Clock.wall() }
            androidx.compose.material3.DatePickerDialog(
                onDismissRequest = { pickFor = null },
                confirmButton = { androidx.compose.material3.TextButton({ pickedAt = minOf(day!!, Clock.wall()) }, enabled = day != null) { Text("Next", fontSize = 18.sp) } },
                dismissButton = { androidx.compose.material3.TextButton({ pickFor = null }) { Text("Cancel", fontSize = 18.sp) } },
            ) { androidx.compose.material3.DatePicker(st, title = { Text("When was it done?", Modifier.padding(start = 24.dp, top = 16.dp), fontSize = 18.sp) }) }
        } else {
            var dist by remember { mutableStateOf("") }
            val unit = if (Prefs.imperial) "Miles" else "Kilometres"
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pickFor = null; pickedAt = null },
                title = { Text("$unit driven since then") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Leave it blank if you don't know. Without it, time still counts from that date, but distance only counts from today.", fontSize = 15.sp, lineHeight = 20.sp)
                        androidx.compose.material3.OutlinedTextField(
                            dist, { v -> dist = v.filter { it.isDigit() }.take(6) }, singleLine = true, label = { Text(unit) },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton({
                        Health.logDone(key, at, dist.toDoubleOrNull()?.let { if (Prefs.imperial) it / 0.621371 else it })
                        pickFor = null; pickedAt = null
                    }) { Text("Save", fontSize = 18.sp) }
                },
                dismissButton = { androidx.compose.material3.TextButton({ pickFor = null; pickedAt = null }) { Text("Cancel", fontSize = 18.sp) } },
            )
        }
    }

    val log = Health.shownLog()
    val fills = Health.shownFills()
    var confirm by remember { mutableStateOf<String?>(null) }
    fun date(t: Long) = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(t))
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // ---- routine service
        Column(Modifier.weight(0.52f).fillMaxHeight().vpanel().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            val km = Health.km()
            Text(
                "Service  ·  this tablet has counted " + (if (Prefs.imperial) String.format(Locale.US, "%,.0f mi", km * 0.621371) else String.format(Locale.US, "%,.0f km", km)) +
                    String.format(Locale.US, " and %.0f engine hours", Health.hours()) + (Health.idleShare()?.let { " (${(it * 100).roundToInt()}% of them stopped)" } ?: ""),
                fontSize = 12.sp, color = Dim,
            )
            Health.serviceFor(Cars.current.id).forEach { item ->
                val st = Health.serviceState(item)
                val c = when { st.used == null -> Dim; st.used >= 1.1f -> Bad; st.used >= 0.9f -> Warn; else -> Good }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(st.text, fontSize = 13.sp, lineHeight = 16.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(tc(0xFF242B35))) {
                            if (st.used != null) Box(Modifier.fillMaxWidth(st.used.coerceIn(0.02f, 1f)).fillMaxHeight().background(c))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    if (confirm == item.key) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button({ Health.logDone(item.key); confirm = null }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) { Text("Done today", fontSize = 15.sp) }
                        OutlinedButton({ pickFor = item.key; pickedAt = null; confirm = null }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) { Text("Other date", fontSize = 15.sp) }
                    }
                    else OutlinedButton({ confirm = item.key }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) { Text("Log it", fontSize = 15.sp) }
                }
            }
            Text("The truck cannot sense a fluid change, so each one is logged here with two taps, for today or an earlier date. The intervals are general ones, not Nissan's published schedule. Distance and engine hours are only counted while this tablet is connected.", fontSize = 13.sp, lineHeight = 17.sp, color = Dim)
        }
        Column(Modifier.weight(0.48f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---- full recordings
            Column(Modifier.fillMaxWidth().vpanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val (n, bytes) = remember(trips.size) { DriveLog.stored(Cars.current.id) }
                Text("Drives recorded in full", fontSize = 12.sp, color = Dim)
                Text(if (n == 0) "None yet. From now on every reading is saved once a second for each drive, so a check can be tried against past driving." else String.format(Locale.US, "%d drive%s, %.1f MB. Every reading once a second; no positions are saved.", n, if (n == 1) "" else "s", bytes / 1048576.0),
                    fontSize = 15.sp, lineHeight = 20.sp, color = tc(0xFFCDD3DB))
            }
            // ---- what the health check has reported over time
            Column(Modifier.fillMaxWidth().vpanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ws = Health.shownWarned()
                Text("Warning history  ·  everything the health check has reported, kept after it stops", fontSize = 12.sp, color = Dim)
                if (ws.isEmpty()) Text("Nothing yet. Each thing the health check reports at start-up is written here: when it was first and last reported, on how many start-ups, what it read at first and what it reads now, and when it stopped.", fontSize = 15.sp, lineHeight = 20.sp, color = tc(0xFFCDD3DB))
                val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                ws.sortedByDescending { it.last }.take(12).forEach { w ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = LEVEL_COLOR[w.level.coerceIn(0, 2)], modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (w.cleared == 0L) "Still reported" else "Stopped ${day.format(java.util.Date(w.cleared))}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (w.cleared == 0L) Warn else Dim)
                        }
                        Text("First ${day.format(java.util.Date(w.first))}  ·  last ${day.format(java.util.Date(w.last))}  ·  on ${w.count} start-up${if (w.count == 1) "" else "s"}", fontSize = 13.sp, color = Dim)
                        if (w.firstDetail != w.detail) Text("At first: ${w.firstDetail}", fontSize = 14.sp, lineHeight = 18.sp, color = tc(0xFFCDD3DB))
                        Text((if (w.firstDetail != w.detail) "Latest: " else "") + w.detail, fontSize = 14.sp, lineHeight = 18.sp, color = tc(0xFFCDD3DB))
                    }
                }
            }
            // ---- one-off events
            Column(Modifier.fillMaxWidth().vpanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val ev = Health.shownEvents()
                Text("Events  ·  saved the moment they happen, kept after the key is off", fontSize = 12.sp, color = Dim)
                if (ev.isEmpty()) Text("Nothing yet. A transmission slip or flared shift, overheating, a charging fault or the check-engine light coming on is written here with the readings at that moment.", fontSize = 15.sp, lineHeight = 20.sp, color = tc(0xFFCDD3DB))
                val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                ev.takeLast(8).reversed().forEach { e ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (e.kind == "warn") Warn else Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmt.format(java.util.Date(e.at)), fontSize = 13.sp, color = Dim)
                        }
                        Text(e.detail, fontSize = 14.sp, lineHeight = 18.sp, color = tc(0xFFCDD3DB))
                    }
                }
            }
            // ---- fill-ups
            Column(Modifier.fillMaxWidth().vpanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Fuel  ·  noticed by itself", fontSize = 12.sp, color = Dim)
                if (fills.isEmpty()) Text("A fill-up is logged when the gauge reads clearly higher at the next start. Economy per tank appears from the second one.", fontSize = 15.sp, lineHeight = 20.sp, color = tc(0xFFCDD3DB))
                fills.takeLast(5).reversed().forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(date(f.at), fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(String.format(Locale.US, "+%.0f gal", f.gal), fontSize = 16.sp, color = tc(0xFFCDD3DB))
                        Text(
                            f.kmPerL?.let { if (Prefs.imperial) String.format(Locale.US, "%.1f mpg", it * 2.352f) else String.format(Locale.US, "%.1f L/100km", 100f / it) } ?: "—",
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(120.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        )
                    }
                }
            }
            // ---- repairs
            Column(Modifier.fillMaxWidth().vpanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Repairs  ·  log one, and the drives after it are compared with the drives before", fontSize = 12.sp, color = Dim)
                Health.REPAIRS.chunked(2).forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        line.forEach { (key, name) ->
                            if (confirm == key) Button({ Health.logDone(key); confirm = null }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { Text("Log today?", fontSize = 14.sp) }
                            else OutlinedButton({ confirm = key }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { Text(name, fontSize = 14.sp, maxLines = 1) }
                        }
                    }
                }
                confirm?.takeIf { it.startsWith("fix-") }?.let { key ->
                    OutlinedButton({ pickFor = key; pickedAt = null; confirm = null }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { Text("It was on another date", fontSize = 14.sp) }
                }
                log.filter { it.key.startsWith("fix-") }.takeLast(4).reversed().forEach { e ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tc(0x12FFFFFF)).padding(10.dp)) {
                        Text("${e.note.ifBlank { Health.REPAIRS.firstOrNull { it.first == e.key }?.second ?: "Repair" }}  ·  ${date(e.at)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        (OttoHealth.followLines(e) + Health.verdict(e, trips)).take(4).forEach { Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = tc(0xFFCDD3DB)) }
                    }
                }
            }
        }
    }
}

/** 0 at rest, up to 1 and back. Once for a note, five times for a caution, and without end for an urgent warning. */
@Composable
private fun warnBeat(key: Any?, level: Int): Float {
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(key) {
        a.snapTo(0f)
        val half = if (level >= 2) 420 else 700
        var left = when (level) { 2 -> Int.MAX_VALUE; 1 -> 5; else -> 1 }
        while (left-- > 0) { a.animateTo(1f, androidx.compose.animation.core.tween(half)); a.animateTo(0f, androidx.compose.animation.core.tween(half)) }
    }
    return a.value
}

/**
 * A warning, given by Otto: his card and orb in the warning's colour, what is wrong, what to do, and a way to the
 * details. The more urgent it is the harder it shows: a note beats once, a caution five times, and an urgent warning
 * keeps beating, with the edges of the screen lit, until it is dismissed. The driver can answer by touch or by voice.
 */
@Composable
fun OttoWarning() {
    val n = Health.alert ?: return
    // a warning made from demo data must not outlive demo mode
    if (Health.alertDemo && !Prefs.demo) return
    val c = LEVEL_COLOR[n.level]
    val urgent = n.level >= 2
    val beat = warnBeat(n, n.level)
    // a note that can wait takes itself away after a while; an urgent one stays
    androidx.compose.runtime.LaunchedEffect(n) { if (n.level < 2) { kotlinx.coroutines.delay(45_000); if (Health.alert === n) Health.alert = null } }
    val shape = RoundedCornerShape(26.dp)
    Box(Modifier.fillMaxSize()) {
        if (urgent) Canvas(Modifier.fillMaxSize()) {
            val w = 70.dp.toPx()
            val on = c.copy(alpha = 0.22f + 0.40f * beat)
            val off = Color.Transparent
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(on, off), 0f, w), size = androidx.compose.ui.geometry.Size(size.width, w))
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(off, on), size.height - w, size.height), Offset(0f, size.height - w), androidx.compose.ui.geometry.Size(size.width, w))
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(on, off), 0f, w), size = androidx.compose.ui.geometry.Size(w, size.height))
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(off, on), size.width - w, size.width), Offset(size.width - w, 0f), androidx.compose.ui.geometry.Size(w, size.height))
        }
        Row(
            Modifier.align(Alignment.TopCenter).dropIn(n, urgent).padding(top = 10.dp).widthIn(max = 800.dp)
                .graphicsLayer { val s = 1f + (if (urgent) 0.012f else 0f) * beat; scaleX = s; scaleY = s }
                .shadow(if (urgent) 30.dp else 18.dp, shape, ambientColor = c, spotColor = c)
                .clip(shape)
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tc(0xF71A1F2E), tc(0xF70D1019))))
                .border(if (urgent) 4.dp else if (n.level == 1) 2.5.dp else 1.5.dp, c.copy(alpha = 0.55f + 0.45f * beat), shape)
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(72.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2
                    drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(c.copy(alpha = 0.6f), Color.Transparent), center, r), r)
                    drawCircle(c.copy(alpha = 0.8f * (1f - beat)), r * (0.55f + 0.45f * beat), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.09f))
                    // Otto's own colours, with the warning's colour turned into them
                    drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(tc(0xFF22E4FF), tc(0xFF4F8DFF), tc(0xFF9B5CFF), c, c, tc(0xFF22E4FF)), center), r * (0.50f + 0.06f * beat))
                }
                Icon(Icons.Filled.Warning, null, Modifier.align(Alignment.BottomEnd).size(30.dp).background(tc(0xFF0D1019), CircleShape).padding(4.dp), tint = c)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("OTTO  ·  " + (if (Prefs.demo) "DEMO  ·  " else "") + LEVEL_NAME[n.level], fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c)
                Text(n.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(n.detail, fontSize = 16.sp, lineHeight = 21.sp, color = tc(0xFFCDD3DB), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text("Tell Otto “details” or “dismiss”", fontSize = 13.sp, color = tc(0xFF8B94A1), modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(10.dp))
            androidx.compose.material3.OutlinedButton(
                { Health.alert = null; Ui.overlay = Overlay.VEHICLE; Ui.vehicleTab = VehicleTab.HISTORY },
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            ) { Text("Details", fontSize = 18.sp) }
            Spacer(Modifier.width(4.dp))
            RoundIcon(Icons.Filled.Close, "Dismiss", 60) { Health.alert = null }
        }
    }
}

/** A small line of one figure across the recorded drives, newest on the right. */
@Composable
private fun Spark(v: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        if (v.size < 2) return@Canvas
        val lo = v.min(); val hi = v.max()
        val span = (hi - lo).coerceAtLeast(abs(hi) * 0.04f).coerceAtLeast(0.001f)
        val mid = (hi + lo) / 2
        fun pt(i: Int) = Offset(size.width * i / (v.size - 1), size.height / 2 - (v[i] - mid) / span * size.height * 0.8f)
        for (i in 1 until v.size) drawLine(Look.Soft, pt(i - 1), pt(i), strokeWidth = 2.5.dp.toPx())
        drawCircle(Color.White, 3.5.dp.toPx(), pt(v.size - 1))
    }
}
