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
