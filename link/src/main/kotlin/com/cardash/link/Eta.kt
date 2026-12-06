package com.cardash.link

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The route Otto is guiding along: where to, and when its navigation expects to arrive. */
class RouteNow(val dest: String, val at: Long, val meters: Int)

/**
 * Telling someone when you will arrive. The tablet says where its navigation is headed and its own arrival estimate;
 * the phone puts that into a sentence and hands it to whatever app the owner picks. Nothing is sent by itself, and
 * the position is never part of it.
 */
object EtaRules {
    private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    /** [r] null says there is no route. The time is kept to the minute so the message is not resent every second. */
    fun route(r: RouteNow?): String = JSONObject().put("t", "route").apply {
        if (r != null) { put("dest", r.dest.take(120)); put("at", r.at / 60_000 * 60_000); put("m", r.meters / 100 * 100) }
    }.toString()

    /** Null when no route is under way or the message makes no sense. */
    fun readRoute(o: JSONObject): RouteNow? {
        if (o.optString("t") != "route") return null
        val dest = o.optString("dest").trim().take(120); val at = o.optLong("at", 0); val m = o.optInt("m", -1)
        return if (dest.isEmpty() || at <= 0 || m < 0) null else RouteNow(dest, at, m)
    }

    /** An estimate whose time has passed says nothing useful any more. */
    fun current(r: RouteNow, now: Long): Boolean = r.at > now - 60_000
    fun minutes(r: RouteNow, now: Long): Int = (((r.at - now) + 59_999) / 60_000).toInt().coerceAtLeast(1)
    fun away(min: Int): String = if (min < 60) "$min min" else if (min % 60 == 0) "${min / 60} h" else "${min / 60} h ${min % 60} min"
    fun clock(r: RouteNow, zone: ZoneId): String = Instant.ofEpochMilli(r.at).atZone(zone).format(CLOCK)

    /** For the phone's screen. */
    fun line(r: RouteNow, now: Long, zone: ZoneId): String = "About ${clock(r, zone)} · ${away(minutes(r, now))} away"
    /** What is handed to the messaging app. It is the navigation's estimate and says so with "about". */
    fun text(r: RouteNow, now: Long, zone: ZoneId, withPlace: Boolean): String =
        (if (withPlace) "On my way to ${r.dest}." else "On my way.") + " I should arrive about ${clock(r, zone)}, around ${away(minutes(r, now))} from now."
}
