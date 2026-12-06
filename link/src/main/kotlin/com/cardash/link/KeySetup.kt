package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject

/** How one of Otto's service keys stands on the tablet. The key itself is never in here. */
data class KeyState(val kind: String, val set: Boolean, val ok: Boolean?, val text: String)

/**
 * Setting up Otto's service keys from the phone, where signing in to a website and copying a key is easier than on
 * the tablet. The phone sends a key once over the encrypted link and does not keep it. The tablet stores it only
 * after the driver agrees there, and tells the phone no more than whether each key is set and working.
 */
object KeySetup {
    class Kind(val id: String, val label: String, val powers: String, val how: String, val site: String)
    val KINDS = listOf(
        Kind("tomtom", "TomTom", "Place search, traffic on routes and the map, speed limits.", "Free at developer.tomtom.com: make an account and copy the key from its dashboard.", "https://developer.tomtom.com/"),
        Kind("gemini", "Gemini", "Otto understanding everyday speech, and deals.", "Free at aistudio.google.com: sign in with a Google account and choose Get API key.", "https://aistudio.google.com/apikey"),
        Kind("youtube", "YouTube", "Finding a video by name.", "Free in the Google Cloud console: make a project, enable YouTube Data API v3, create an API key.", "https://console.cloud.google.com/apis/library/youtube.googleapis.com"),
    )
    fun kind(id: String) = KINDS.firstOrNull { it.id == id }

    /** A pasted or scanned key: spaces, line breaks and quotes off, and the key picked out of a "key=..." link. */
    fun clean(raw: String): String {
        var s = raw.filterNot { it.isWhitespace() }.trim('"', '\'', '`')
        Regex("[?&]key=([^&#]+)").find(s)?.let { s = it.groupValues[1] }
        return s
    }

    /** Why this cannot be a key, or null when it could be one. Whether it works is for the service to say. */
    fun problem(key: String): String? = when {
        key.isEmpty() -> "nothing to save."
        key.length < 16 -> "that is too short to be a key."
        key.length > 200 -> "that is too long to be a key."
        !key.all { it.isLetterOrDigit() || it in "_-." } -> "a key has only letters, digits, dots and dashes."
        else -> null
    }

    /** Phone to tablet: a key for one service. Null when [raw] could not be a key or the service is not one of Otto's. */
    fun send(id: String, kind: String, raw: String): String? {
        val k = clean(raw)
        if (kind(kind) == null || problem(k) != null) return null
        return JSONObject().put("t", "key").put("id", id).put("kind", kind).put("key", k).toString()
    }
    /** The service and the key, or null when the message is not a sensible one. */
    fun readSend(o: JSONObject): Pair<String, String>? {
        if (o.optString("t") != "key") return null
        val kind = o.optString("kind").takeIf { kind(it) != null } ?: return null
        val k = o.optString("key")
        return if (k != clean(k) || problem(k) != null) null else kind to k
    }

    /** Tablet to phone: how each key stands. */
    fun state(list: List<KeyState>): String = JSONObject().put("t", "keys").put("k", JSONArray().apply {
        list.filter { kind(it.kind) != null }.forEach { s -> put(JSONObject().put("kind", s.kind).put("set", s.set).put("text", s.text.take(160)).apply { s.ok?.let { put("ok", it) } }) }
    }).toString()
    fun readState(o: JSONObject): List<KeyState>? {
        if (o.optString("t") != "keys") return null
        val a = o.optJSONArray("k") ?: return null
        return (0 until a.length()).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val kind = e.optString("kind").takeIf { kind(it) != null } ?: return@mapNotNull null
            KeyState(kind, e.optBoolean("set"), if (e.has("ok")) e.optBoolean("ok") else null, e.optString("text").take(160))
        }.distinctBy { it.kind }
    }

    /** One line for the phone: what Otto says about this key. */
    fun line(s: KeyState?): String = when {
        s == null -> "Otto has not said yet"
        !s.set -> "Not set"
        s.ok == true -> "Working"
        s.text.isNotBlank() -> s.text
        else -> "Set, not checked yet"
    }
    /** How many of Otto's keys are known to be working. */
    fun working(list: List<KeyState>): Int = list.count { it.set && it.ok == true }

    const val ASKING = "Otto is asking the driver. Tap Save on the tablet."
    const val DENIED = "A guest phone cannot set Otto's keys."
    const val BAD = "Otto could not read that key."
}
