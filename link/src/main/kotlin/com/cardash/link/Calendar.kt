package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject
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

/** A reminder to leave for a calendar entry, a set number of minutes before it starts. */
class Leave(val id: String, val title: String, val where: String, val start: Long, val lead: Int) {
    /** When the reminder comes. */
    val at: Long get() = start - lead * 60_000L
}

/**
 * Leave-by reminders. The owner says how long before the start to be reminded: Otto does not work out a driving time
 * here, since a guess at traffic an hour from now would be shown as if it were known.
 */
object LeaveRules {
    val CHOICES = listOf(10, 20, 30, 45, 60, 90)
    const val MAX = 5
    private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    /** Names an entry by what it is and when: one that is moved in the calendar is a different entry. */
    fun id(e: CalEvent): String = java.lang.Long.toHexString(e.start) + "-" + Integer.toHexString((e.title.trim().lowercase() + "|" + e.where.trim().lowercase()).hashCode())

    /** The lead times still ahead for this entry. None for an all-day entry, which has no start to leave for. */
    fun choices(e: CalEvent, now: Long): List<Int> = if (e.allDay) emptyList() else CHOICES.filter { e.start - it * 60_000L > now }
    fun make(e: CalEvent, lead: Int, now: Long): Leave? = if (lead in choices(e, now)) Leave(id(e), e.title.trim().take(80), e.where.trim().take(200), e.start, lead) else null

    /** Reminders still worth keeping: once the entry has started there is nothing left to be reminded of. */
    fun live(list: List<Leave>, now: Long): List<Leave> = list.filter { it.start > now }.sortedBy { it.at }
    /** One reminder per entry; setting it again changes it. Null when the list is full. */
    fun put(list: List<Leave>, l: Leave): List<Leave>? = (list.filter { it.id != l.id } + l).sortedBy { it.at }.takeIf { it.size <= MAX }

    fun lead(m: Int): String = if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60}"
    fun clock(t: Long, zone: ZoneId): String = Instant.ofEpochMilli(t).atZone(zone).format(CLOCK)
    /** For a list: "Leave by 3:00 PM · Dentist". */
    fun line(l: Leave, zone: ZoneId): String = "Leave by ${clock(l.at, zone)} · ${l.title}"
    fun title(l: Leave): String = "Time to leave for ${l.title}"
    fun text(l: Leave, zone: ZoneId): String = "It starts at ${clock(l.start, zone)} at ${l.where.replace('\n', ' ')}. You asked to be reminded ${lead(l.lead)} before."

    fun pack(list: List<Leave>): String = JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("where", it.where).put("start", it.start).put("lead", it.lead)) } }.toString()
    fun unpack(text: String): List<Leave> = runCatching {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id"); val lead = o.optInt("lead"); val start = o.optLong("start")
            if (id.isBlank() || lead !in CHOICES || start <= 0 || o.optString("where").isBlank()) null else Leave(id, o.optString("title").take(80), o.optString("where").take(200), start, lead)
        }.take(MAX)
    }.getOrDefault(emptyList())
}
