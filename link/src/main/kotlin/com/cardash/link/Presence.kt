package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject

/** A stretch of time one paired phone was linked to the tablet. */
class Seen(val id: String, val name: String, val from: Long, val to: Long)

/**
 * Which paired phones were linked during a drive. The tablet notes when each phone is linked; a drive is then tagged
 * with the phones that were there for at least a minute of it. This says who was aboard, not who was at the wheel:
 * Otto cannot know that, and does not claim to.
 */
object PresenceRules {
    const val KEEP_MS = 40L * 24 * 3600 * 1000
    /** A link that drops and comes back within this is one stretch. */
    const val GAP_MS = 120_000L
    const val MIN_MS = 60_000L
    const val MAX = 2000
    const val MAX_NAMES = 5

    /** [id]'s phone is linked at [now]: its current stretch grows, or a new one starts. Old stretches are dropped. */
    fun note(list: List<Seen>, id: String, name: String, now: Long): List<Seen> {
        val i = list.indexOfLast { it.id == id }
        val last = list.getOrNull(i)
        val next = if (last != null && now >= last.to && now - last.to <= GAP_MS) list.toMutableList().apply { this[i] = Seen(id, name, last.from, now) }
        else list + Seen(id, name, now, now)
        return next.filter { it.to >= now - KEEP_MS }.takeLast(MAX)
    }

    /** Names of the phones linked for at least a minute between [start] and [end], by the name each goes by now. */
    fun aboard(list: List<Seen>, start: Long, end: Long): List<String> =
        list.groupBy { it.id }.mapNotNull { (_, s) ->
            val overlap = s.sumOf { (minOf(it.to, end) - maxOf(it.from, start)).coerceAtLeast(0) }
            if (overlap >= MIN_MS) s.last().name else null
        }.distinct().sorted().take(MAX_NAMES)

    fun pack(list: List<Seen>): String = JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("from", it.from).put("to", it.to)) } }.toString()
    fun unpack(text: String): List<Seen> = runCatching {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val from = o.optLong("from", 0); val to = o.optLong("to", 0)
            if (o.optString("id").isBlank() || from <= 0 || to < from) null else Seen(o.optString("id"), o.optString("name").take(40).ifBlank { "Phone" }, from, to)
        }.takeLast(MAX)
    }.getOrDefault(emptyList())
}
