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
class SnapService(val name: String, val used: Float?, val text: String)

/** One recorded drive. Fuel is estimated from air flow. */
class SnapDrive(val start: Long, val km: Double, val fuelL: Double, val runS: Int, val idleS: Int)

/** Fuel going in, noticed by the tablet from the gauge. */
class SnapFill(val at: Long, val gal: Float, val toPct: Float, val kmPerL: Float?)

class Snap(
    /** The vehicle's name, e.g. "Armada". */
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
)

object SnapMsg {
    const val MAX_NOTES = 20
    const val MAX_SERVICE = 16
    const val MAX_DRIVES = 120
    const val MAX_FILLS = 30

    private fun clean(s: String, max: Int) = s.filter { it >= ' ' }.trim().take(max)

    fun write(s: Snap): String = JSONObject().apply {
        put("t", "snap"); put("car", s.car); put("imperial", s.imperial); put("km", s.km); put("engineH", s.engineH.toDouble())
        if (s.fuelPct != null) { put("fuelPct", s.fuelPct.toDouble()); put("fuelAt", s.fuelAt) }
        if (s.rangeKm != null) put("rangeKm", s.rangeKm)
        if (s.restV != null) { put("restV", s.restV.toDouble()); put("restAt", s.restAt) }
        if (s.codes != null) { put("codes", s.codes); put("codesAt", s.codesAt) }
        put("notes", JSONArray().apply { s.notes.take(MAX_NOTES).forEach { put(JSONObject().put("level", it.level).put("title", it.title).put("detail", it.detail)) } })
        put("service", JSONArray().apply { s.service.take(MAX_SERVICE).forEach { put(JSONObject().put("name", it.name).put("text", it.text).apply { if (it.used != null) put("used", it.used.toDouble()) }) } })
        put("drives", JSONArray().apply { s.drives.takeLast(MAX_DRIVES).forEach { put(JSONObject().put("start", it.start).put("km", it.km).put("fuelL", it.fuelL).put("runS", it.runS).put("idleS", it.idleS)) } })
        put("fills", JSONArray().apply { s.fills.takeLast(MAX_FILLS).forEach { put(JSONObject().put("at", it.at).put("gal", it.gal.toDouble()).put("toPct", it.toPct.toDouble()).apply { if (it.kmPerL != null) put("kmPerL", it.kmPerL.toDouble()) }) } })
    }.toString()

    /** Null unless it is a summary. A figure that is missing or impossible is dropped on its own; the rest stands. */
    fun read(o: JSONObject): Snap? {
        if (o.optString("t") != "snap") return null
        val car = clean(o.optString("car"), 40); if (car.isEmpty()) return null
        fun num(j: JSONObject, k: String, range: ClosedFloatingPointRange<Double>): Double? = if (!j.has(k)) null else j.optDouble(k).takeIf { !it.isNaN() && it in range }
        fun time(j: JSONObject, k: String): Long? = j.optLong(k, -1).takeIf { it > 0 }
        fun <T> list(k: String, max: Int, f: (JSONObject) -> T?): List<T> = o.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), max)).mapNotNull { i -> a.optJSONObject(i)?.let(f) } } ?: emptyList()
        val fuelAt = time(o, "fuelAt"); val fuel = num(o, "fuelPct", 0.0..100.0)?.takeIf { fuelAt != null }
        val restAt = time(o, "restAt"); val rest = num(o, "restV", 6.0..18.0)?.takeIf { restAt != null }
        val codesAt = time(o, "codesAt"); val codes = if (o.has("codes") && codesAt != null) o.optInt("codes", -1).takeIf { it in 0..200 } else null
        return Snap(
            car, o.optBoolean("imperial", true),
            fuel?.toFloat(), fuelAt ?: 0, num(o, "rangeKm", 0.0..3000.0)?.takeIf { fuel != null },
            rest?.toFloat(), restAt ?: 0, codes, codesAt ?: 0,
            num(o, "km", 0.0..5_000_000.0) ?: 0.0, (num(o, "engineH", 0.0..500_000.0) ?: 0.0).toFloat(),
            list("notes", MAX_NOTES) { j -> clean(j.optString("title"), 120).takeIf { it.isNotEmpty() }?.let { SnapNote(j.optInt("level").coerceIn(0, 2), it, clean(j.optString("detail"), 600)) } },
            list("service", MAX_SERVICE) { j -> clean(j.optString("name"), 60).takeIf { it.isNotEmpty() }?.let { SnapService(it, num(j, "used", 0.0..100.0)?.toFloat(), clean(j.optString("text"), 300)) } },
            list("drives", MAX_DRIVES) { j ->
                val start = time(j, "start"); val km = num(j, "km", 0.0..5000.0); val fuelL = num(j, "fuelL", 0.0..1000.0); val run = j.optInt("runS", -1); val idle = j.optInt("idleS", -1)
                if (start == null || km == null || fuelL == null || run !in 0..604_800 || idle !in 0..run) null else SnapDrive(start, km, fuelL, run, idle)
            }.sortedBy { it.start },
            list("fills", MAX_FILLS) { j ->
                val at = time(j, "at"); val gal = num(j, "gal", 0.1..200.0); val to = num(j, "toPct", 0.0..100.0)
                if (at == null || gal == null || to == null) null else SnapFill(at, gal.toFloat(), to.toFloat(), num(j, "kmPerL", 0.5..50.0)?.toFloat())
            }.sortedBy { it.at },
        )
    }
}

/** Several drives added up. */
class DriveTotal(val drives: Int, val km: Double, val fuelL: Double, val runS: Long, val idleS: Long)

/** How the phone words a summary. Pure, so it is tested on the computer. */
object SnapRules {
    const val WEEK_MS = 7 * 86_400_000L
    private const val MI = 0.621371
    private const val GAL = 3.78541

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
