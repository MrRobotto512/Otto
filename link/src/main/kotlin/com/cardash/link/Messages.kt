package com.cardash.link

import org.json.JSONObject
import java.net.URLDecoder

/**
 * A place sent from the phone. Either exact coordinates (then [lat] and [lon] are set) or words to search for on the
 * tablet ([query]); never a guess at coordinates. [id] lets the tablet's answer be matched to the request.
 */
class Dest(val id: String, val label: String, val query: String?, val lat: Double?, val lon: Double?) {
    val exact get() = lat != null && lon != null
}

/** Several stops to drive to in the order given. */
class Trip(val id: String, val stops: List<Dest>)

/** Where the tablet is in a trip: the stop [at] is either on offer to the driver or being driven to. */
class TripState(val trip: Trip, val at: Int, val driving: Boolean) {
    val stop get() = trip.stops[at]
    val last get() = at == trip.stops.size - 1
}

/**
 * How a trip moves along on the tablet. The driver is asked before each stop; nothing is routed without a tap.
 * Pure, so it is tested on the computer.
 */
object TripRules {
    const val MIN = 2
    const val MAX = 8

    fun start(t: Trip) = TripState(t, 0, false)
    /** The driver tapped Go or Find on the stop on offer. */
    fun accepted(s: TripState) = TripState(s.trip, s.at, true)
    /** The stop after this one, on offer; null when this was the last. */
    fun next(s: TripState): TripState? = if (s.last) null else TripState(s.trip, s.at + 1, false)
    /**
     * Guidance ended, by arriving or by the driver ending the route. If it was the trip's stop being driven to, the
     * next one comes on offer. If the stop was only on offer (the route that ended was some other one), nothing changes.
     */
    fun legEnded(s: TripState): TripState? = if (s.driving) next(s) else s

    fun caption(s: TripState): String = "Trip from your phone · stop ${s.at + 1} of ${s.trip.stops.size}" + if (s.stop.exact) "" else " · Otto will search for it"
    fun taken(t: Trip): String = "Trip with ${t.stops.size} stops is on Otto's screen, starting with ${t.stops.first().label}."
    /** One line for a list: "Home Depot → Costco → Home". */
    fun line(stops: List<Dest>): String = stops.joinToString(" → ") { it.label }

    /** Kept across a restart of the tablet. */
    fun pack(s: TripState): String = JSONObject(Msg.trip(s.trip)).put("at", s.at).put("driving", s.driving).toString()
    fun unpack(text: String): TripState? {
        val o = Msg.parse(text) ?: return null
        val t = Msg.readTrip(o) ?: return null
        val at = o.optInt("at", -1)
        return if (at in t.stops.indices) TripState(t, at, o.optBoolean("driving")) else null
    }

    /** A stop moved one place up or down in the plan; the list unchanged when it cannot move. */
    fun <T> moved(list: List<T>, i: Int, by: Int): List<T> {
        val j = i + by
        if (i !in list.indices || j !in list.indices) return list
        return list.toMutableList().apply { val x = this[i]; this[i] = this[j]; this[j] = x }
    }
}

/** Turning what another phone app shares (an address, a map link, a geo: address) into a [Dest]. */
object DestRules {
    private val URL = Regex("https?://\\S+")
    private const val NUM = "(-?\\d{1,3}\\.\\d{3,})"
    private val AT = Regex("@$NUM,$NUM")
    private val Q = Regex("[?&](?:q|query|ll|destination|daddr)=$NUM(?:,|%2C)$NUM")
    private val GEO = Regex("^geo:(-?\\d{1,3}(?:\\.\\d+)?),(-?\\d{1,3}(?:\\.\\d+)?)(?:[;?].*)?$", RegexOption.IGNORE_CASE)
    private val GEO_Q = Regex("[?&]q=([^&]+)")

    private fun ok(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    /**
     * Null when there is nothing to go on. A short map link (maps.app.goo.gl) carries no place in itself and is not
     * followed: the words shared alongside it are used as a search instead.
     */
    fun fromShare(shared: String, id: String = LinkRules.newId()): Dest? {
        val text = shared.trim().take(2000)
        if (text.isEmpty()) return null
        GEO.find(text)?.let { m ->
            val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
            val q = GEO_Q.find(text)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.substringBefore('(')?.trim().orEmpty()
            val qPoint = Regex("^$NUM,\\s*$NUM$").find(q)
            return when {
                ok(lat, lon) -> Dest(id, q.ifBlank { "Dropped pin" }.take(120), null, lat, lon)
                qPoint != null && ok(qPoint.groupValues[1].toDouble(), qPoint.groupValues[2].toDouble()) -> Dest(id, "Dropped pin", null, qPoint.groupValues[1].toDouble(), qPoint.groupValues[2].toDouble())
                q.isNotBlank() -> Dest(id, q.take(120), q.take(200), null, null)
                else -> null
            }
        }
        val url = URL.find(text)?.value
        val words = text.replace(URL, " ").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").take(200)
        val point = url?.let { u -> (AT.find(u) ?: Q.find(u))?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() } }?.takeIf { ok(it.first, it.second) }
        val place = url?.let { Regex("/maps/place/([^/@?]+)").find(it)?.groupValues?.get(1) }?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.trim()
        val label = words.ifBlank { place.orEmpty() }
        return when {
            point != null -> Dest(id, label.ifBlank { "Dropped pin" }.take(120), null, point.first, point.second)
            label.isNotBlank() -> Dest(id, label.take(120), label, null, null)
            else -> null
        }
    }
}

/** The messages that cross the link, as text. Unknown kinds are ignored by both ends, so old and new copies can talk. */
object Msg {
    fun dest(d: Dest): String = JSONObject().put("t", "dest").put("id", d.id).put("label", d.label).apply {
        if (d.exact) { put("lat", d.lat); put("lon", d.lon) } else put("query", d.query)
    }.toString()

    fun trip(t: Trip): String = JSONObject().put("t", "trip").put("id", t.id).put("stops", org.json.JSONArray().apply { t.stops.forEach { put(JSONObject(dest(it))) } }).toString()

    /** Null unless it is a trip of [TripRules.MIN] to [TripRules.MAX] stops. One stop that does not read as a destination spoils the whole trip: the order is the point. */
    fun readTrip(o: JSONObject): Trip? {
        if (o.optString("t") != "trip") return null
        val id = o.optString("id"); if (!LinkRules.validId(id)) return null
        val a = o.optJSONArray("stops") ?: return null
        if (a.length() !in TripRules.MIN..TripRules.MAX) return null
        val stops = (0 until a.length()).map { i -> a.optJSONObject(i)?.let { readDest(it) } ?: return null }
        return Trip(id, stops)
    }

    /** Null unless it is a well-formed destination: coordinates in range, or a non-empty search. */
    fun readDest(o: JSONObject): Dest? {
        if (o.optString("t") != "dest") return null
        val id = o.optString("id"); if (!LinkRules.validId(id)) return null
        val label = o.optString("label").take(120).filter { it >= ' ' }
        if (o.has("lat") && o.has("lon")) {
            val lat = o.optDouble("lat"); val lon = o.optDouble("lon")
            if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return Dest(id, label.ifBlank { "Dropped pin" }, null, lat, lon)
        }
        val q = o.optString("query").take(200).filter { it >= ' ' }.trim()
        return if (q.isEmpty()) null else Dest(id, label.ifBlank { q }, q, null, null)
    }

    /** The tablet's answer to a request: whether it was taken, and one sentence to show on the phone. */
    fun ack(id: String, ok: Boolean, text: String): String = JSONObject().put("t", "ack").put("id", id).put("ok", ok).put("text", text.take(200)).toString()
    fun hello(name: String, app: String): String = JSONObject().put("t", "hello").put("v", LinkRules.VERSION).put("name", name.take(40)).put("app", app.take(20)).toString()
    fun ping(): String = JSONObject().put("t", "ping").toString()
    fun pong(): String = JSONObject().put("t", "pong").toString()
    fun parse(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optString("t").isNotEmpty() }
}

/**
 * Where the tablet is, as its own GPS reports it. [at] is on the receiving phone's clock: the moment the fix was
 * taken, worked out from how old the tablet said it was. [speed] in metres a second, [acc] in metres.
 */
class Pos(val lat: Double, val lon: Double, val acc: Float, val speed: Float, val at: Long)

/** Deciding where the truck was left, from the positions the tablet sent before the link dropped. */
object ParkRules {
    /** Slower than this (about 3 mph) counts as standing still. */
    const val STILL = 1.5f
    /** A fix older than this when the link dropped says nothing about where the truck stopped. */
    const val FRESH_MS = 90_000L
    /** A fix vaguer than this is not shown as a spot to walk to. */
    const val MAX_ACC = 50f
    /** Further than this from the remembered spot, the truck has plainly been moved. */
    const val MOVED_M = 150.0

    /** The spot to remember when the link drops at [dropAt]: the last fix, if it is recent, sharp and standing still. */
    fun parked(last: Pos?, dropAt: Long): Pos? = last?.takeIf { dropAt - it.at in 0..FRESH_MS && it.speed < STILL && it.acc <= MAX_ACC }

    /**
     * What to remember after a link ends. A good last fix replaces the old spot. With no good fix, the old spot is
     * kept only if nothing this time showed the truck somewhere else; otherwise it is forgotten, since it is known wrong.
     */
    fun after(old: Pos?, seen: List<Pos>, dropAt: Long): Pos? {
        parked(seen.lastOrNull(), dropAt)?.let { return it }
        if (old == null) return null
        return if (seen.any { metres(old.lat, old.lon, it.lat, it.lon) > MOVED_M + it.acc }) null else old
    }

    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** A note, photo or meter timer made longer ago than this belongs to the last stop, once the phone is back at the truck. */
    const val KEEP_EXTRAS_MS = 10 * 60_000L
    /** How long before the meter runs out the reminder comes. */
    const val WARN_MS = 10 * 60_000L
    val METER_CHOICES = listOf(15, 30, 60, 90, 120)
    const val MAX_METER_MIN = 24 * 60

    /**
     * Whether the things kept for a stop are finished with when the phone links to the tablet again at [linkedAt].
     * Ones made in the last few minutes are kept: they were made sitting in the truck, for the stop about to begin.
     */
    fun finished(madeAt: Long, linkedAt: Long): Boolean = madeAt > 0 && linkedAt - madeAt > KEEP_EXTRAS_MS

    fun note(text: String): String = text.filter { it >= ' ' }.take(200)

    /** When the meter runs out, for a timer of [minutes] started at [now]; null for a length that makes no sense. */
    fun meterUntil(now: Long, minutes: Int): Long? = if (minutes in 1..MAX_METER_MIN) now + minutes * 60_000L else null

    /** When to remind ahead of time; null when the meter is so short, or so nearly out, that only the final reminder is left. */
    fun warnAt(until: Long, now: Long): Long? = (until - WARN_MS).takeIf { it > now }

    /** "42 min left", "1 h 5 min left", "Under a minute left", "Time is up". Minutes are rounded down: never more time than there is. */
    fun left(until: Long, now: Long): String {
        val ms = until - now
        if (ms <= 0) return "Time is up"
        val min = ms / 60_000
        return when { min < 1 -> "Under a minute left"; min < 60 -> "$min min left"; else -> "${min / 60} h ${min % 60} min left" }
    }

    /** "12 minutes ago", "3 hours ago", "2 days ago": how long since the spot was recorded. */
    fun ago(at: Long, now: Long): String {
        val min = ((now - at) / 60_000).coerceAtLeast(0)
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min minute${if (min == 1L) "" else "s"} ago"
            min < 48 * 60 -> "${min / 60} hour${if (min / 60 == 1L) "" else "s"} ago"
            else -> "${min / 1440} days ago"
        }
    }
}

/** Position messages, kept beside [Msg]. */
object PosMsg {
    /** [ageMs]: how old the fix already was when the tablet sent it. */
    fun pos(lat: Double, lon: Double, acc: Float, speed: Float, ageMs: Long): String =
        JSONObject().put("t", "pos").put("lat", lat).put("lon", lon).put("acc", acc.toDouble()).put("speed", speed.toDouble()).put("age", ageMs).toString()

    /** Null unless every figure is present and possible. [now] is the receiver's clock. */
    fun read(o: JSONObject, now: Long): Pos? {
        if (o.optString("t") != "pos") return null
        val lat = o.optDouble("lat"); val lon = o.optDouble("lon"); val acc = o.optDouble("acc"); val speed = o.optDouble("speed"); val age = o.optLong("age", -1)
        if (lat.isNaN() || lon.isNaN() || acc.isNaN() || speed.isNaN()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
        if (acc <= 0 || acc > 10_000 || speed < 0 || speed > 120 || age < 0 || age > 3_600_000) return null
        return Pos(lat, lon, acc.toFloat(), speed.toFloat(), now - age)
    }
}
