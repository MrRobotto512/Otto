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

    private fun okId(s: String) = s.length in 1..40 && s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    fun undo(u: SvcUndo): String = JSONObject().put("t", "svcundo").put("id", u.id).put("car", u.car).put("key", u.key).put("at", u.at).toString()
    fun readUndo(o: JSONObject): SvcUndo? {
        if (o.optString("t") != "svcundo") return null
        val id = o.optString("id"); val car = o.optString("car"); val key = o.optString("key"); val at = o.optLong("at", -1)
        return if (!LinkRules.validId(id) || !okId(car) || !okId(key) || at <= 0) null else SvcUndo(id, car, key, at)
    }
}
