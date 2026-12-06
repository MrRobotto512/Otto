package com.cardash.link

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A guest phone: paired for a day so a passenger can send places and trips and work the music remote. It is told
 * nothing about the vehicle (no summary, no position) and cannot change the service log. The tablet decides who is a
 * guest and enforces it; the phone is only told, so it can explain itself.
 */
object GuestRules {
    const val MS = 24L * 3600 * 1000
    /** The message kinds a guest's phone may send. */
    private val MAY = setOf("hello", "ping", "pong", "dest", "trip", "remote")
    const val DENIED = "A guest phone cannot change the service log."

    fun may(kind: String, guest: Boolean): Boolean = !guest || kind in MAY
    fun expired(until: Long, now: Long): Boolean = until in 1..now
    /** "until Sun 8:30 PM" */
    fun until(t: Long, zone: ZoneId): String = "until " + Instant.ofEpochMilli(t).atZone(zone).format(DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US))

    /** [until] is 0 for a phone paired in full. */
    fun role(until: Long): String = JSONObject().put("t", "role").put("guest", until > 0).put("until", until).toString()
    /** When the guest pairing ends, 0 for a phone paired in full, null when the message is not a sensible role. */
    fun readRole(o: JSONObject): Long? {
        if (o.optString("t") != "role") return null
        val until = o.optLong("until", 0)
        return if (!o.optBoolean("guest")) 0L else until.takeIf { it > 0 }
    }
}
