package com.cardash.link

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One calendar entry as the phone reads it. An all-day entry's times are midnights in UTC, as Android keeps them. */
class CalEvent(val title: String, val where: String, val start: Long, val end: Long, val allDay: Boolean)

/**
 * Choosing which calendar entries are worth offering as places to drive to. The calendar is read on the phone and
 * stays there: only the place of an entry the owner taps is sent on.
 */
object CalRules {
    const val AHEAD_MS = 7L * 24 * 3600 * 1000
    const val MAX = 6
    /** What calendar apps write in the place of an online meeting. These are not somewhere to drive. */
    private val ONLINE = Regex("\\b(zoom|teams|meet|webex|skype|online|virtual|video call|phone call|conference call|tbd|tba)\\b", RegexOption.IGNORE_CASE)

    /** The entry's place as something Otto can take, or null when it has none worth sending. */
    fun dest(e: CalEvent): Dest? {
        val w = e.where.trim()
        if (w.length < 3 || (ONLINE.containsMatchIn(w) && w.none { it.isDigit() })) return null
        return DestRules.fromShare(w)
    }

    private fun day(e: CalEvent, zone: ZoneId): LocalDate = Instant.ofEpochMilli(e.start).atZone(if (e.allDay) ZoneOffset.UTC else zone).toLocalDate()
    private fun over(e: CalEvent, now: Long, zone: ZoneId): Boolean =
        if (e.allDay) !Instant.ofEpochMilli(e.end).atZone(ZoneOffset.UTC).toLocalDate().isAfter(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) else e.end <= now

    /** Entries not yet over that start within a week and have a place, soonest first, the same one listed once. */
    fun upcoming(all: List<CalEvent>, now: Long, zone: ZoneId): List<CalEvent> =
        all.filter { !over(it, now, zone) && it.start < now + AHEAD_MS && dest(it) != null }
            .distinctBy { Triple(it.title.trim().lowercase(), it.where.trim().lowercase(), it.start) }
            .sortedWith(compareBy({ it.start }, { it.title })).take(MAX)

    /** "Now", "Today 3:30 PM", "Tomorrow 9:00 AM", "Tue 9:00 AM"; a day alone for an all-day entry. */
    fun whenText(e: CalEvent, now: Long, zone: ZoneId): String {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val d = day(e, zone)
        val dayText = when {
            !d.isAfter(today) -> "Today"
            d == today.plusDays(1) -> "Tomorrow"
            else -> d.format(DateTimeFormatter.ofPattern("EEE", Locale.US))
        }
        if (e.allDay) return dayText
        if (e.start <= now) return "Now"
        return dayText + " " + Instant.ofEpochMilli(e.start).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
    }
}
