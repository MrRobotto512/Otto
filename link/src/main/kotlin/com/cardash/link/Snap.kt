package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/*
 * The vehicle summary the tablet sends the phone: what Otto last knew about the truck, so the phone can show it
 * when the truck is nowhere near. Every figure carries the time it was read, and a figure Otto does not have is
 * left out, never filled in. The phone keeps the last summary it was given and says how old it is.
 */

/** Something Otto's health check wants the owner to know. level: 0 keep an eye on it, 1 have it checked, 2 deal with it. */
class SnapNote(val level: Int, val title: String, val detail: String)

/** A routine job: how much of its interval is used (1.0 = due), or null when it was never logged. */
class SnapService(val key: String, val name: String, val used: Float?, val text: String)

/** A job or repair the owner logged as done. */
class SnapLog(val key: String, val name: String, val at: Long, /** What it cost, in dollars; 0 when the owner did not say. */ val cost: Float = 0f, val note: String = "")

/** A likely cause of a trouble code and the check that confirms or rules it out. */
class SnapCause(val what: String, val check: String)

/**
 * One trouble code from the tablet's last full scan, already put into words there: which module holds it, whether it
 * is current or stored, what it means, and the likely causes with the commonest first.
 */
class SnapCode(val code: String, val module: String, val state: String, val meaning: String, val causes: List<SnapCause>)

/** One recorded drive. Fuel is estimated from air flow. */
/** [who] names the paired phones that were linked for at least a minute of the drive; empty when none were or it is not known. */
class SnapDrive(val start: Long, val km: Double, val fuelL: Double, val runS: Int, val idleS: Int, val who: List<String> = emptyList(),
    /** How it was driven; null for a drive recorded before Otto counted this. */
    val style: SnapStyle? = null)

/** Fuel going in, noticed by the tablet from the gauge. */
class SnapFill(val at: Long, val gal: Float, val toPct: Float, val kmPerL: Float?)

class Snap(
    /** The tablet's own short name for the vehicle, used to tell vehicles apart; and the name shown, e.g. "2009 Nissan Armada". */
    val id: String,
    val car: String,
    val imperial: Boolean,
    val fuelPct: Float?, val fuelAt: Long,
    /** Range worked out from the fuel level, tank size and usual economy: an estimate. */
    val rangeKm: Double?,
    /** Battery voltage with the key on and the engine off, before a recent start. */
    val restV: Float?, val restAt: Long,
    /** Fault codes the engine computer held when last asked; null when it was never asked. */
    val codes: Int?, val codesAt: Long,
    /** Distance and engine hours this tablet has counted in this vehicle. */
    val km: Double, val engineH: Float,
    val notes: List<SnapNote>, val service: List<SnapService>,
    /** Oldest first. */
    val drives: List<SnapDrive>, val fills: List<SnapFill>,
    /** Jobs logged as done, oldest first. */
    val log: List<SnapLog> = emptyList(),
    /** What a gallon of the fuel this vehicle runs on costs, as set on the tablet; null when no price is set. */
    val price: Float? = null,
    /** The codes found by the last full scan and when it ran (0 = never scanned), and whether the check-engine light was commanded on then. */
    val faults: List<SnapCode> = emptyList(), val faultsAt: Long = 0, val milOn: Boolean = false,
)

/** Every vehicle the tablet holds something about, and which one it is in now. */
class Garage(val cars: List<Snap>, val current: String)

/** A job the owner marks as done from the phone, for the tablet to put in that vehicle's service log. */
class SvcDone(val id: String, val car: String, val key: String, val name: String, val at: Long, /** What it cost, in dollars; 0 = not given. */ val cost: Float = 0f, /** Where it was done, a part number, anything worth keeping. */ val note: String = "")

object SnapMsg {
    const val MAX_NOTES = 20
    const val MAX_SERVICE = 16
    const val MAX_DRIVES = 120
    const val MAX_FILLS = 30

    private fun clean(s: String, max: Int) = s.filter { it >= ' ' }.trim().take(max)

    const val MAX_LOG = 40
    const val MAX_CARS = 12
    private fun okId(s: String) = s.length in 1..40 && s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    fun writeAll(g: Garage): String = JSONObject().put("t", "garage").put("current", g.current).put("cars", JSONArray().apply { g.cars.take(MAX_CARS).forEach { put(JSONObject(write(it))) } }).toString()

    /** Null unless it is a garage. A vehicle that does not read as a summary is left out; the rest stand. */
    fun readAll(o: JSONObject): Garage? {
        if (o.optString("t") != "garage") return null
        val a = o.optJSONArray("cars") ?: return null
        val cars = (0 until minOf(a.length(), MAX_CARS)).mapNotNull { i -> a.optJSONObject(i)?.let { read(it) } }.distinctBy { it.id }
        return Garage(cars, o.optString("current").takeIf { c -> cars.any { it.id == c } } ?: "")
    }

    fun done(d: SvcDone): String = JSONObject().put("t", "svc").put("id", d.id).put("car", d.car).put("key", d.key).put("name", d.name).put("at", d.at).apply { if (d.cost > 0f) put("cost", d.cost.toDouble()); if (d.note.isNotBlank()) put("note", d.note) }.toString()

    /** Null unless it names a vehicle, a job and a moment that is not in the future ([now] is the reader's clock; a day of slack for clocks that disagree). */
    fun readDone(o: JSONObject, now: Long): SvcDone? {
        if (o.optString("t") != "svc") return null
        val id = o.optString("id"); val car = o.optString("car"); val key = o.optString("key"); val at = o.optLong("at", -1)
        if (!LinkRules.validId(id) || !okId(car) || !okId(key) || at <= 0 || at > now + 86_400_000L || at < now - 20 * 365 * 86_400_000L) return null
        return SvcDone(id, car, key, clean(o.optString("name"), 60), at, SvcRules.okCost(o.optDouble("cost", 0.0)), clean(o.optString("note"), SvcRules.MAX_NOTE))
    }

    fun write(s: Snap): String = JSONObject().apply {
        put("t", "snap"); put("id", s.id); put("car", s.car); put("imperial", s.imperial); put("km", s.km); put("engineH", s.engineH.toDouble())
        if (s.fuelPct != null) { put("fuelPct", s.fuelPct.toDouble()); put("fuelAt", s.fuelAt) }
        if (s.rangeKm != null) put("rangeKm", s.rangeKm)
        if (s.restV != null) { put("restV", s.restV.toDouble()); put("restAt", s.restAt) }
        if (s.codes != null) { put("codes", s.codes); put("codesAt", s.codesAt) }
        put("notes", JSONArray().apply { s.notes.take(MAX_NOTES).forEach { put(JSONObject().put("level", it.level).put("title", it.title).put("detail", it.detail)) } })
        put("service", JSONArray().apply { s.service.take(MAX_SERVICE).forEach { put(JSONObject().put("key", it.key).put("name", it.name).put("text", it.text).apply { if (it.used != null) put("used", it.used.toDouble()) }) } })
        put("drives", JSONArray().apply { s.drives.takeLast(MAX_DRIVES).forEach { put(driveJson(it)) } })
        put("fills", JSONArray().apply { s.fills.takeLast(MAX_FILLS).forEach { put(fillJson(it)) } })
        if (s.price != null) put("price", s.price.toDouble())
        if (s.faultsAt > 0) { put("faultsAt", s.faultsAt); put("milOn", s.milOn); put("faults", codesJson(s.faults)) }
        put("log", JSONArray().apply { s.log.takeLast(MAX_LOG).forEach { put(JSONObject().put("key", it.key).put("name", it.name).put("at", it.at).apply { if (it.cost > 0f) put("cost", it.cost.toDouble()); if (it.note.isNotBlank()) put("note", it.note) }) } })
    }.toString()

    const val MAX_FAULTS = 30
    const val MAX_CAUSES = 6
    private val CODE = Regex("[PCBU][0-9A-F]{4}")

    fun codesJson(list: List<SnapCode>): JSONArray = JSONArray().apply {
        list.take(MAX_FAULTS).forEach { c ->
            put(JSONObject().put("code", c.code).put("module", c.module).put("state", c.state).put("meaning", c.meaning)
                .put("causes", JSONArray().apply { c.causes.take(MAX_CAUSES).forEach { put(JSONObject().put("what", it.what).put("check", it.check)) } }))
        }
    }

    /** A code that is not shaped like one is dropped; a code with no meaning or causes still stands, since the code itself is the fact. */
    fun readCodes(a: JSONArray?): List<SnapCode> {
        a ?: return emptyList()
        return (0 until minOf(a.length(), MAX_FAULTS)).mapNotNull { i ->
            val j = a.optJSONObject(i) ?: return@mapNotNull null
            val code = j.optString("code").uppercase().takeIf { CODE.matches(it) } ?: return@mapNotNull null
            val causes = j.optJSONArray("causes")?.let { c -> (0 until minOf(c.length(), MAX_CAUSES)).mapNotNull { k -> c.optJSONObject(k)?.let { x -> clean(x.optString("what"), 120).takeIf { it.isNotEmpty() }?.let { SnapCause(it, clean(x.optString("check"), 300)) } } } } ?: emptyList()
            SnapCode(code, clean(j.optString("module"), 40), clean(j.optString("state"), 20), clean(j.optString("meaning"), 200), causes)
        }
    }

    private fun num(j: JSONObject, k: String, range: ClosedFloatingPointRange<Double>): Double? = if (!j.has(k)) null else j.optDouble(k).takeIf { !it.isNaN() && it in range }
    private fun time(j: JSONObject, k: String): Long? = j.optLong(k, -1).takeIf { it > 0 }
    private fun drive(j: JSONObject): SnapDrive? {
        val start = time(j, "start"); val km = num(j, "km", 0.0..5000.0); val fuelL = num(j, "fuelL", 0.0..1000.0); val run = j.optInt("runS", -1); val idle = j.optInt("idleS", -1)
        return if (start == null || km == null || fuelL == null || run !in 0..604_800 || idle !in 0..run) null else SnapDrive(start, km, fuelL, run, idle,
            j.optJSONArray("who")?.let { a -> (0 until a.length()).map { a.optString(it).filter { c -> c >= ' ' }.trim().take(40) }.filter { it.isNotEmpty() }.distinct().take(PresenceRules.MAX_NAMES) } ?: emptyList(),
            j.optJSONObject("style")?.let { o ->
                val top = o.optInt("top", -1); val hb = o.optInt("hb", -1); val ha = o.optInt("ha", -1); val fast = o.optInt("fast", -1)
                if (top !in 0..300 || hb !in 0..10_000 || ha !in 0..10_000 || fast !in 0..604_800) null else SnapStyle(top, hb, ha, fast)
            })
    }
    private fun fill(j: JSONObject): SnapFill? {
        val at = time(j, "at"); val gal = num(j, "gal", 0.1..200.0); val to = num(j, "toPct", 0.0..100.0)
        return if (at == null || gal == null || to == null) null else SnapFill(at, gal.toFloat(), to.toFloat(), num(j, "kmPerL", 0.5..50.0)?.toFloat())
    }
    private fun driveJson(d: SnapDrive) = JSONObject().put("start", d.start).put("km", d.km).put("fuelL", d.fuelL).put("runS", d.runS).put("idleS", d.idleS).apply {
        if (d.who.isNotEmpty()) put("who", org.json.JSONArray(d.who))
        d.style?.let { put("style", JSONObject().put("top", it.topKmh).put("hb", it.hardStops).put("ha", it.hardStarts).put("fast", it.fastS)) }
    }
    private fun fillJson(f: SnapFill) = JSONObject().put("at", f.at).put("gal", f.gal.toDouble()).put("toPct", f.toPct.toDouble()).apply { if (f.kmPerL != null) put("kmPerL", f.kmPerL.toDouble()) }

    /** The phone's own long record of one vehicle's drives and fill-ups, as text to keep in a file. */
    fun history(h: History): String = JSONObject().put("drives", JSONArray().apply { h.drives.forEach { put(driveJson(it)) } }).put("fills", JSONArray().apply { h.fills.forEach { put(fillJson(it)) } }).toString()

    /** Reads it back by the same rules as a summary: an impossible entry is dropped on its own. Anything unreadable is an empty record. */
    fun readHistory(text: String): History {
        val o = try { JSONObject(text) } catch (e: Exception) { return History(emptyList(), emptyList()) }
        fun <T> all(k: String, f: (JSONObject) -> T?): List<T> = o.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), SnapRules.KEEP_DRIVES)).mapNotNull { i -> a.optJSONObject(i)?.let(f) } } ?: emptyList()
        return History(all("drives", ::drive).sortedBy { it.start }, all("fills", ::fill).sortedBy { it.at })
    }

    /** Null unless it is a summary. A figure that is missing or impossible is dropped on its own; the rest stands. */
    fun read(o: JSONObject): Snap? {
        if (o.optString("t") != "snap") return null
        val car = clean(o.optString("car"), 40); if (car.isEmpty()) return null
        val id = o.optString("id").takeIf { okId(it) } ?: return null
        fun <T> list(k: String, max: Int, f: (JSONObject) -> T?): List<T> = o.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), max)).mapNotNull { i -> a.optJSONObject(i)?.let(f) } } ?: emptyList()
        val fuelAt = time(o, "fuelAt"); val fuel = num(o, "fuelPct", 0.0..100.0)?.takeIf { fuelAt != null }
        val restAt = time(o, "restAt"); val rest = num(o, "restV", 6.0..18.0)?.takeIf { restAt != null }
        val codesAt = time(o, "codesAt"); val codes = if (o.has("codes") && codesAt != null) o.optInt("codes", -1).takeIf { it in 0..200 } else null
        return Snap(
            id, car, o.optBoolean("imperial", true),
            fuel?.toFloat(), fuelAt ?: 0, num(o, "rangeKm", 0.0..3000.0)?.takeIf { fuel != null },
            rest?.toFloat(), restAt ?: 0, codes, codesAt ?: 0,
            num(o, "km", 0.0..5_000_000.0) ?: 0.0, (num(o, "engineH", 0.0..500_000.0) ?: 0.0).toFloat(),
            list("notes", MAX_NOTES) { j -> clean(j.optString("title"), 120).takeIf { it.isNotEmpty() }?.let { SnapNote(j.optInt("level").coerceIn(0, 2), it, clean(j.optString("detail"), 600)) } },
            list("service", MAX_SERVICE) { j -> clean(j.optString("name"), 60).takeIf { it.isNotEmpty() }?.let { n -> j.optString("key").takeIf { k -> okId(k) }?.let { k -> SnapService(k, n, num(j, "used", 0.0..100.0)?.toFloat(), clean(j.optString("text"), 300)) } } },
            list("drives", MAX_DRIVES, ::drive).sortedBy { it.start },
            list("fills", MAX_FILLS, ::fill).sortedBy { it.at },
            list("log", MAX_LOG) { j -> val at = time(j, "at"); val n = clean(j.optString("name"), 60); val k = j.optString("key"); if (at == null || n.isEmpty() || !okId(k)) null else SnapLog(k, n, at, SvcRules.okCost(j.optDouble("cost", 0.0)), clean(j.optString("note"), SvcRules.MAX_NOTE)) }.sortedBy { it.at },
            num(o, "price", 0.5..15.0)?.toFloat(),
            if (time(o, "faultsAt") != null) readCodes(o.optJSONArray("faults")) else emptyList(), time(o, "faultsAt") ?: 0, time(o, "faultsAt") != null && o.optBoolean("milOn"),
        )
    }
}

/** Drives and fill-ups kept on the phone for longer than a summary carries. Oldest first. */
class History(val drives: List<SnapDrive>, val fills: List<SnapFill>)

/** Several drives added up. */
class DriveTotal(val drives: Int, val km: Double, val fuelL: Double, val runS: Long, val idleS: Long)

/** How the phone words a summary. Pure, so it is tested on the computer. */
object SnapRules {
    const val WEEK_MS = 7 * 86_400_000L
    private const val MI = 0.621371
    private const val GAL = 3.78541

    /** How much the phone keeps per vehicle: several years of ordinary driving. The oldest go first. */
    const val KEEP_DRIVES = 4000
    const val KEEP_FILLS = 600

    /**
     * Adds a summary's drives and fill-ups to what the phone already keeps. The tablet's newer account of the same
     * drive (same start) replaces the older one, since a drive in progress grows. Nothing is made up between them.
     */
    fun merge(kept: History, drives: List<SnapDrive>, fills: List<SnapFill>): History = History(
        (kept.drives.associateBy { it.start } + drives.associateBy { it.start }).values.sortedBy { it.start }.takeLast(KEEP_DRIVES),
        (kept.fills.associateBy { it.at } + fills.associateBy { it.at }).values.sortedBy { it.at }.takeLast(KEEP_FILLS),
    )

    /** For each phone, how many drives it was linked on and how far, between [from] and [to]; most distance first. */
    fun byPhone(drives: List<SnapDrive>, from: Long, to: Long): List<Triple<String, Int, Double>> =
        drives.filter { it.start in from until to }.flatMap { d -> d.who.map { it to d } }.groupBy({ it.first }, { it.second })
            .map { (n, ds) -> Triple(n, ds.size, ds.sumOf { it.km }) }.sortedWith(compareByDescending<Triple<String, Int, Double>> { it.third }.thenBy { it.first })

    fun money(v: Double): String = String.format(Locale.US, "$%.2f", v)

    /** What the fuel a stretch of driving used would cost at [price] a gallon. Null with no price: no price, no cost. */
    fun cost(fuelL: Double, price: Float?): Double? = if (price != null && price > 0f && fuelL > 0) fuelL / GAL * price else null

    /** Fuel cost for each mile or kilometre, e.g. "21¢ a mile". Null until there is a price and enough driving for it to mean anything. */
    fun perDist(km: Double, fuelL: Double, price: Float?, imperial: Boolean): String? {
        val c = cost(fuelL, price) ?: return null
        if (mpg(km, fuelL) == null) return null
        return String.format(Locale.US, "%.0f¢ a %s", c / (if (imperial) km * MI else km) * 100, if (imperial) "mile" else "km")
    }

    /** What a fill-up of [gal] gallons costs at [price]. The price is the one set now, not the one paid that day. */
    fun fillCost(gal: Float, price: Float?): Double? = if (price != null && price > 0f) gal.toDouble() * price else null

    private fun stamp(zone: java.util.TimeZone, pattern: String) = java.text.SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }
    private fun f(v: Double, places: Int) = String.format(Locale.US, "%.${places}f", v)

    /**
     * The drives as a spreadsheet file, oldest first. Estimates are named as estimates in the column headings, and a
     * figure there is no basis for is left empty.
     */
    fun drivesCsv(drives: List<SnapDrive>, imperial: Boolean, price: Float?, zone: java.util.TimeZone): String {
        val day = stamp(zone, "yyyy-MM-dd"); val hm = stamp(zone, "HH:mm")
        val sb = StringBuilder("Date,Start,${if (imperial) "Miles" else "Km"},Engine on (min),Standing (min),${if (imperial) "Fuel est. (gal)" else "Fuel est. (L)"},${if (imperial) "Economy est. (mpg)" else "Economy est. (L/100 km)"},Fuel cost est.,Phones linked,${if (imperial) "Top speed (mph)" else "Top speed (km/h)"},Hard stops,Hard starts\r\n")
        for (d in drives.sortedBy { it.start }) {
            val t = java.util.Date(d.start)
            val eco = mpg(d.km, d.fuelL)?.let { if (imperial) f(it, 1) else f(d.fuelL / d.km * 100, 1) } ?: ""
            sb.append(day.format(t)).append(',').append(hm.format(t)).append(',').append(f(if (imperial) d.km * MI else d.km, 1)).append(',')
                .append(f(d.runS / 60.0, 0)).append(',').append(f(d.idleS / 60.0, 0)).append(',').append(f(if (imperial) d.fuelL / GAL else d.fuelL, 2)).append(',')
                .append(eco).append(',').append(cost(d.fuelL, price)?.let { f(it, 2) } ?: "").append(',')
                .append(d.who.joinToString(" + ") { it.replace(',', ' ').replace('"', ' ') }).append(',')
                .append(d.style?.let { s -> "${if (imperial) Math.round(s.topKmh * MI) else s.topKmh},${s.hardStops},${s.hardStarts}" } ?: ",,").append("\r\n")
        }
        return sb.toString()
    }

    fun fillsCsv(fills: List<SnapFill>, imperial: Boolean, zone: java.util.TimeZone): String {
        val day = stamp(zone, "yyyy-MM-dd"); val hm = stamp(zone, "HH:mm")
        val sb = StringBuilder("Date,Time,Added est. (gal),Tank after (%),${if (imperial) "Economy since last fill (mpg)" else "Economy since last fill (L/100 km)"}\r\n")
        for (x in fills.sortedBy { it.at }) {
            val t = java.util.Date(x.at)
            sb.append(day.format(t)).append(',').append(hm.format(t)).append(',').append(f(x.gal.toDouble(), 1)).append(',').append(f(x.toPct.toDouble(), 0)).append(',')
                .append(x.kmPerL?.let { if (imperial) f(it * 2.35215, 1) else f(100.0 / it, 1) } ?: "").append("\r\n")
        }
        return sb.toString()
    }

    /** The drives that started in [from, to). */
    fun total(drives: List<SnapDrive>, from: Long, to: Long): DriveTotal {
        val l = drives.filter { it.start in from until to }
        return DriveTotal(l.size, l.sumOf { it.km }, l.sumOf { it.fuelL }, l.sumOf { it.runS.toLong() }, l.sumOf { it.idleS.toLong() })
    }

    /** Miles per gallon, or null until there is enough driving and fuel for the figure to mean anything (the tablet's own rule). */
    fun mpg(km: Double, fuelL: Double): Double? = if (km > 3 && fuelL > 0.2) (km * MI) / (fuelL / GAL) else null

    fun economy(km: Double, fuelL: Double, imperial: Boolean): String? = mpg(km, fuelL)?.let {
        if (imperial) String.format(Locale.US, "%.1f mpg", it) else String.format(Locale.US, "%.1f L/100 km", fuelL / km * 100)
    }

    fun dist(km: Double, imperial: Boolean): String {
        val v = if (imperial) km * MI else km
        return String.format(Locale.US, if (v < 100) "%.1f %s" else "%,.0f %s", v, if (imperial) "mi" else "km")
    }

    fun duration(sec: Long): String {
        val min = ((sec + 30) / 60)
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    /**
     * The line above the list of codes. The count from the last drive and the list from the last scan are two
     * readings taken at different times; when they disagree the line says so instead of picking one.
     */
    fun codesLine(s: Snap): String {
        val n = s.faults.size
        return when {
            s.faultsAt == 0L && s.codes == null -> "Otto has not read this vehicle for codes yet"
            s.faultsAt == 0L -> if (s.codes == 0) "No codes on the last drive" else "${s.codes} stored, not yet scanned"
            n == 0 -> "No codes at the last scan"
            else -> if (n == 1) "One code at the last scan" else "$n codes at the last scan"
        }
    }

    /** Null when the count from the last drive and the scan agree or cannot be compared; otherwise what changed since the scan. */
    fun codesChanged(s: Snap): String? {
        val now = s.codes ?: return null
        if (s.faultsAt == 0L || s.codesAt <= s.faultsAt) return null
        val engine = s.faults.count { it.module == "Engine" }
        return when {
            now == 0 && engine > 0 -> "On a drive since that scan the engine computer reported no codes. They may have been cleared or have cleared themselves. Scan again on the tablet to be sure."
            now > engine -> "On a drive since that scan the engine computer reported $now. Something new may be stored. Scan again on the tablet to see what."
            else -> null
        }
    }

    /** The worst level among the notes, or -1 when there are none. */
    fun worst(s: Snap): Int = s.notes.maxOfOrNull { it.level } ?: -1

    /** One line for the top of the screen. It never says "all clear" about things Otto has not read. */
    fun headline(s: Snap): String {
        val n = s.notes.size
        return when {
            worst(s) == 2 -> "Deal with this before driving far"
            worst(s) == 1 -> "Have it checked this week"
            n > 0 -> if (n == 1) "One thing to keep an eye on" else "$n things to keep an eye on"
            (s.codes ?: 0) > 0 -> if (s.codes == 1) "One fault code stored" else "${s.codes} fault codes stored"
            s.codes == null && s.drives.isEmpty() -> "Otto has not read the truck yet"
            else -> "Nothing to report"
        }
    }

    /** How old a reading is, in the fewest words: "now", "today 6:12 PM" is left to the phone; this is the coarse form. */
    fun age(at: Long, now: Long): String {
        val min = ((now - at) / 60_000).coerceAtLeast(0)
        return when {
            min < 2 -> "just now"
            min < 60 -> "$min min ago"
            min < 36 * 60 -> "${(min + 30) / 60} h ago"
            else -> "${min / 1440} days ago"
        }
    }

    /** Jobs worth showing first: the ones being tracked, most used first. */
    fun tracked(s: Snap): List<SnapService> = s.service.filter { it.used != null }.sortedByDescending { it.used }
}
