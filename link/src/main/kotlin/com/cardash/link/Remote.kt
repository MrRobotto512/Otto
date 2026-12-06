package com.cardash.link

import org.json.JSONObject

/** What is playing on the tablet and how loud, as the phone is told. */
class NowPlaying(val title: String?, val artist: String?, val playing: Boolean, val vol: Int, val max: Int, val canPrev: Boolean)

/**
 * The passenger remote: a paired phone can pause, skip and change the volume of what the tablet is playing.
 * It is the same handful of buttons the dashboard has; nothing else on the tablet can be worked from a phone this way.
 */
object Remote {
    const val TOGGLE = "toggle"; const val NEXT = "next"; const val PREV = "prev"; const val VOL_UP = "volup"; const val VOL_DOWN = "voldown"
    val ACTS = setOf(TOGGLE, NEXT, PREV, VOL_UP, VOL_DOWN)
    /** Taps closer together than this are one tap: a held or bouncing button must not run the volume to the stop. */
    const val GAP_MS = 120L

    fun act(a: String): String = JSONObject().put("t", "remote").put("act", a).toString()
    /** Null for anything that is not one of the buttons. */
    fun readAct(o: JSONObject): String? = o.optString("act").takeIf { o.optString("t") == "remote" && it in ACTS }
    fun allowed(lastAt: Long, now: Long): Boolean = now - lastAt >= GAP_MS || now < lastAt

    fun now(n: NowPlaying): String = JSONObject().put("t", "now").put("playing", n.playing).put("vol", n.vol).put("max", n.max).put("prev", n.canPrev).apply {
        n.title?.takeIf { it.isNotBlank() }?.let { put("title", it.take(120)) }
        n.artist?.takeIf { it.isNotBlank() }?.let { put("artist", it.take(120)) }
    }.toString()

    /** Null when the volume it carries makes no sense, so a wrong level is never drawn. */
    fun readNow(o: JSONObject): NowPlaying? {
        if (o.optString("t") != "now") return null
        val max = o.optInt("max", -1); val vol = o.optInt("vol", -1)
        if (max !in 1..1000 || vol !in 0..max) return null
        return NowPlaying(o.optString("title").take(120).ifBlank { null }, o.optString("artist").take(120).ifBlank { null }, o.optBoolean("playing"), vol, max, o.optBoolean("prev"))
    }
}
