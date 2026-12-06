package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A saved video channel: the name to ask for it by, and its secure web address. */
data class Chan(val name: String, val url: String)
/** Someone on Otto's call list as the phone sees them: a reference that only means something to the tablet, and the name Otto says. */
data class Callee(val ref: String, val name: String)

/**
 * Otto's two short lists, tidied from the phone where typing is easy: the video channels (add, rename, remove) and
 * the people Otto may call (rename, reorder, remove; people are added on the tablet, from Messenger's own
 * conversations). The tablet shows what would change and saves it only when the driver agrees there.
 */
object ListRules {
    const val MAX_CHANNELS = 5
    const val MAX_PEOPLE = 6

    /** A typed web address made ready to open, or null when it is not one. Only secure (https) pages are opened. */
    fun cleanUrl(typed: String): String? {
        val t = typed.trim()
        val u = when {
            t.startsWith("https://", ignoreCase = true) -> "https://" + t.substring(8)
            t.startsWith("http://", ignoreCase = true) -> "https://" + t.substring(7)
            t.contains("://") || t.contains(':') && t.substringAfter(':').firstOrNull()?.isDigit() != true -> return null
            else -> "https://$t"
        }
        val host = u.removePrefix("https://").substringBefore('/').substringBefore('?')
        if (u.length > 300 || u.any { it.isWhitespace() || it == '|' } || !Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?::\\d+)?").matches(host)) return null
        return u
    }
    fun name(raw: String): String? = raw.filter { it >= ' ' && it != '|' }.trim().replace(Regex("\\s+"), " ").take(40).takeIf { it.isNotEmpty() }

    /** Stands for a Messenger conversation without naming it: the phone hands it back, the tablet knows which person it means. */
    fun ref(id: String): String = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** Why this channel cannot be added to [held], or null when it can. */
    fun channelProblem(rawName: String, rawUrl: String, held: List<Chan>): String? {
        val n = name(rawName)
        return when {
            held.size >= MAX_CHANNELS -> "Otto keeps $MAX_CHANNELS channels. Remove one first."
            n == null -> "Give the channel a name to ask for it by."
            cleanUrl(rawUrl) == null -> "That is not a web address Otto can open."
            held.any { it.name.equals(n, ignoreCase = true) } -> "There is already a channel with that name."
            else -> null
        }
    }

    private fun chans(a: JSONArray?): List<Chan> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val n = name(o.optString("n")); val u = cleanUrl(o.optString("u"))
        if (n == null || u == null) null else Chan(n, u)
    }.distinctBy { it.name.lowercase() }.take(MAX_CHANNELS)
    private fun callees(a: JSONArray?): List<Callee> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val r = o.optString("r"); val n = name(o.optString("n"))
        if (!LinkRules.validId(r) || n == null) null else Callee(r, n)
    }.distinctBy { it.ref }.take(MAX_PEOPLE)
    private fun put(c: List<Chan>) = JSONArray().apply { c.take(MAX_CHANNELS).forEach { put(JSONObject().put("n", it.name).put("u", it.url)) } }
    private fun putPeople(p: List<Callee>) = JSONArray().apply { p.take(MAX_PEOPLE).forEach { put(JSONObject().put("r", it.ref).put("n", it.name)) } }

    /** Tablet to phone: the two lists as they stand. */
    fun state(channels: List<Chan>, people: List<Callee>): String = JSONObject().put("t", "lists").put("channels", put(channels)).put("people", putPeople(people)).toString()
    fun readState(o: JSONObject): Pair<List<Chan>, List<Callee>>? = if (o.optString("t") != "lists") null else chans(o.optJSONArray("channels")) to callees(o.optJSONArray("people"))

    /** Phone to tablet: make one of the lists this. Exactly one of the two is set. */
    class Change(val id: String, val channels: List<Chan>?, val people: List<Callee>?)
    fun setChannels(id: String, list: List<Chan>): String = JSONObject().put("t", "setlist").put("id", id).put("kind", "channels").put("items", put(list)).toString()
    fun setPeople(id: String, list: List<Callee>): String = JSONObject().put("t", "setlist").put("id", id).put("kind", "people").put("items", putPeople(list)).toString()
    fun readChange(o: JSONObject): Change? {
        if (o.optString("t") != "setlist") return null
        val id = o.optString("id").takeIf { LinkRules.validId(it) } ?: return null
        val a = o.optJSONArray("items") ?: return null
        return when (o.optString("kind")) {
            // an entry that does not read is a reason to refuse the lot, not to save a shorter list by accident
            "channels" -> chans(a).takeIf { it.size == a.length() }?.let { Change(id, it, null) }
            "people" -> callees(a).takeIf { it.size == a.length() }?.let { Change(id, null, it) }
            else -> null
        }
    }

    /** The call list after the phone's change: only people the tablet already has, in the phone's order, under the phone's names. */
    fun <P> applyPeople(held: List<P>, idOf: (P) -> String, change: List<Callee>, rename: (P, String) -> P): List<P> =
        change.mapNotNull { c -> held.firstOrNull { ref(idOf(it)) == c.ref }?.let { rename(it, c.name) } }

    /** "4 channels" / "1 person" */
    fun count(c: Change): String = c.channels?.let { "${it.size} channel${if (it.size == 1) "" else "s"}" } ?: c.people!!.let { "${it.size} ${if (it.size == 1) "person" else "people"}" }

    const val ASKING = "Otto is asking the driver. Tap Save on the tablet."
    const val DENIED = "A guest phone cannot change Otto's lists."
    const val BAD = "Otto could not read that list."
}
