package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A copy of one tablet's settings: which tablet made it, when, and the settings by name. Values are Boolean, Int, Double or String. */
data class Backup(val from: String, val at: Long, val items: Map<String, Any>)

/**
 * The tablet's settings, kept on a phone paired in full so they can be handed back after a reinstall or on a new
 * tablet. Only the settings named here travel: no keys, no pairing secrets, no adapter address, and nothing recorded
 * about the vehicle. The tablet applies a copy only after the driver agrees to it on the tablet.
 */
object BackupRules {
    enum class Kind { BOOL, INT, NUM, TEXT }
    /** Every setting that may be in a copy, and what it has to be. Anything else is dropped on the way out and on the way in. */
    val KEYS: Map<String, Kind> = mapOf(
        "imperial" to Kind.BOOL, "darkMap" to Kind.BOOL, "voice" to Kind.BOOL, "traffic" to Kind.BOOL, "turbo" to Kind.BOOL,
        "nav3d" to Kind.BOOL, "wake" to Kind.BOOL, "healthVoice" to Kind.BOOL, "avoidTolls" to Kind.BOOL, "dealsAsk" to Kind.BOOL,
        "chimes" to Kind.BOOL, "onlineVoice" to Kind.BOOL,
        "wakeLevel" to Kind.INT, "mapLayout" to Kind.INT, "mapMode" to Kind.INT, "theme" to Kind.INT,
        "gasPrice" to Kind.NUM, "gasPremium" to Kind.NUM, "voiceRate" to Kind.NUM,
        "car" to Kind.TEXT, "otherGrade" to Kind.TEXT, "voiceName" to Kind.TEXT, "cloudVoiceName" to Kind.TEXT, "pinned" to Kind.TEXT,
        "channels" to Kind.TEXT, "call_people" to Kind.TEXT, "favorites" to Kind.TEXT, "recents" to Kind.TEXT,
        // the vehicles the owner added, from their own store
        "cars" to Kind.TEXT,
    )
    const val MAX_TEXT = 40_000
    const val MAX_ALL = 200_000
    /** How many tablets' copies a phone keeps. */
    const val KEEP = 3

    private fun fit(kind: Kind, v: Any?): Any? = when (kind) {
        Kind.BOOL -> v as? Boolean
        Kind.INT -> (v as? Int) ?: (v as? Long)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        Kind.NUM -> (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
        Kind.TEXT -> (v as? String)?.takeIf { it.length <= MAX_TEXT }
    }

    /** A copy made from whatever the tablet holds: only the named settings, only when they are the right kind. */
    fun make(from: String, at: Long, values: Map<String, Any?>): Backup =
        Backup(from, at, KEYS.mapNotNull { (k, kind) -> fit(kind, values[k])?.let { k to it } }.toMap())

    private fun body(b: Backup): JSONObject = JSONObject().put("v", 1).put("from", b.from).put("at", b.at)
        .put("s", JSONObject().apply { b.items.toSortedMap().forEach { (k, v) -> put(k, v) } })

    private fun readBody(o: JSONObject): Backup? {
        if (o.optInt("v") != 1) return null
        val from = o.optString("from").takeIf { LinkRules.validId(it) } ?: return null
        val at = o.optLong("at", 0).takeIf { it > 0 } ?: return null
        val s = o.optJSONObject("s") ?: return null
        val b = make(from, at, KEYS.keys.associateWith { k -> if (s.has(k) && !s.isNull(k)) s.get(k) else null })
        return b.takeIf { it.items.isNotEmpty() }
    }

    /** Tablet to phone: here is my copy, keep it. */
    fun msg(b: Backup): String = body(b).put("t", "backup").toString()
    /** Phone to tablet: put this copy back, if the driver agrees. */
    fun restore(id: String, b: Backup): String = body(b).put("t", "restore").put("id", id).toString()
    fun read(o: JSONObject): Backup? = if (o.toString().length > MAX_ALL) null else readBody(o)

    /** Whether two copies hold the same settings, whenever they were made. */
    fun same(a: Backup?, b: Backup?): Boolean = a != null && b != null && body(a.copy(from = b.from, at = b.at)).toString() == body(b).toString()

    /**
     * The copies a phone holds after [b] arrives: one per tablet, newest first, at most [KEEP]. A copy with the same
     * settings as the one already held for that tablet changes nothing, so its date stays the day the settings last changed.
     */
    fun keep(held: List<Backup>, b: Backup): List<Backup> {
        val was = held.firstOrNull { it.from == b.from }
        if (same(was, b)) return held
        return (listOf(b) + held.filter { it.from != b.from }).sortedByDescending { it.at }.take(KEEP)
    }

    fun pack(list: List<Backup>): String = JSONArray().apply { list.forEach { put(body(it)) } }.toString()
    fun unpack(text: String): List<Backup> = runCatching {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::readBody) }.distinctBy { it.from }.take(KEEP)
    }.getOrDefault(emptyList())

    /** "29 settings · saved Sun 6 Dec" */
    fun line(b: Backup, zone: ZoneId): String =
        "${b.items.size} setting${if (b.items.size == 1) "" else "s"} · saved " + Instant.ofEpochMilli(b.at).atZone(zone).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.US))

    const val ASKING = "Otto is asking the driver. Tap Restore on the tablet."
    const val DENIED = "A guest phone cannot restore Otto's settings."
}
