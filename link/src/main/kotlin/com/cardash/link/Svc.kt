package com.cardash.link

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A service-log entry the owner wants taken out again: which vehicle, which job, and the exact moment it was logged for. */
class SvcUndo(val id: String, val car: String, val key: String, val at: Long)

/**
 * The service log worked from the phone beyond "done today": a job logged for the day it was really done, and an
 * entry made by mistake taken out again. The log lives on the tablet; these are requests it checks for itself.
 */
object SvcRules {
    /** How far back a job may be dated from the phone. */
    const val MAX_DAYS = 3650L

    /**
     * The moment to log a job for when it was done on [day]: now when that is today, otherwise midday of that day so a
     * change of time zone cannot move it to the day before or after. Null for a day still to come or too long ago.
     */
    fun at(day: LocalDate, now: Long, zone: ZoneId): Long? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (day.isAfter(today) || day.isBefore(today.minusDays(MAX_DAYS))) return null
        return if (day == today) now else day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    }

    /** "today", "yesterday", or "on Sat 28 Nov 2026" */
    fun label(at: Long, now: Long, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (day) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> "on " + day.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.US))
        }
    }

    const val MAX_NOTE = 80
    const val MAX_COST = 100_000.0
    /** A cost worth keeping, in dollars to the cent, or 0 for one that is missing or makes no sense. */
    fun okCost(v: Double): Float = if (v.isFinite() && v > 0 && v <= MAX_COST) (Math.round(v * 100) / 100.0).toFloat() else 0f
    /** What the owner typed as a cost: "45", "45.50", "$1,250". Null when it is not an amount; 0 when left empty. */
    fun cost(typed: String): Float? {
        val t = typed.trim().removePrefix("$").replace(",", "").trim()
        if (t.isEmpty()) return 0f
        if (!Regex("\\d{1,6}(\\.\\d{1,2})?").matches(t)) return null
        return okCost(t.toDouble()).takeIf { it > 0f }
    }
    /** "$45" or "$45.50" */
    fun money(v: Float): String = "$" + if (Math.round(v * 100) % 100 == 0) String.format(java.util.Locale.US, "%,d", Math.round(v)) else String.format(java.util.Locale.US, "%,.2f", v)
    /** What the entries with a cost in the [days] before [now] add up to, and how many there are. Null when none has one. */
    fun spent(log: List<SnapLog>, now: Long, days: Int = 365): Pair<Float, Int>? {
        val l = log.filter { it.cost > 0f && it.at <= now && it.at >= now - days * 86_400_000L }
        return if (l.isEmpty()) null else l.sumOf { it.cost.toDouble() }.toFloat() to l.size
    }
    fun spentLine(log: List<SnapLog>, now: Long): String? = spent(log, now)?.let { (sum, n) -> "${money(sum)} over $n job${if (n == 1) "" else "s"} in the last 12 months" }

    /** How many receipt photos a phone keeps; the oldest go first. */
    const val MAX_RECEIPTS = 60
    /** The file a receipt photo for one log entry is kept in, or null when the entry is not a sensible one. */
    fun receiptName(car: String, key: String, at: Long): String? = if (okId(car) && okId(key) && at > 0) "${car}_${key}_$at.jpg" else null
    /** The receipt files to delete so that no more than [MAX_RECEIPTS] are kept: the ones for the oldest entries. */
    fun receiptsOver(names: List<String>): List<String> =
        names.filter { it.endsWith(".jpg") }.sortedBy { it.removeSuffix(".jpg").substringAfterLast('_').toLongOrNull() ?: 0L }.let { it.take((it.size - MAX_RECEIPTS).coerceAtLeast(0)) }

    private fun okId(s: String) = s.length in 1..40 && s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    fun undo(u: SvcUndo): String = JSONObject().put("t", "svcundo").put("id", u.id).put("car", u.car).put("key", u.key).put("at", u.at).toString()
    fun readUndo(o: JSONObject): SvcUndo? {
        if (o.optString("t") != "svcundo") return null
        val id = o.optString("id"); val car = o.optString("car"); val key = o.optString("key"); val at = o.optLong("at", -1)
        return if (!LinkRules.validId(id) || !okId(car) || !okId(key) || at <= 0) null else SvcUndo(id, car, key, at)
    }
}
