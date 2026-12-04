package com.cardash.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Restaurant deals, looked up by a live web search when the driver asks. No map service carries deals, so this asks
 * Google's Gemini to search the web and say only what the results state. It is not checked against the restaurant:
 * every answer says where it came from and to confirm before ordering. Only on request, never by itself.
 *
 * What is sent to Google: the restaurant's name and the town the car is in. Nothing else.
 */
object Deals {
    // The model the free allowance lets search the web (checked 2026-12-04; the newer ones refuse it without billing).
    private const val MODEL = "gemini-2.5-flash-lite"
    const val CAVEAT = "That is from a web search just now, so check with the restaurant before you count on it."

    private val SYSTEM = """
        You look up current deals, coupons and specials at one restaurant for a driver. Your answer is read aloud.
        Search the web, then say only what the search results state for this restaurant: at most the three most useful offers, in two or three short plain sentences.
        Give the day or end date of an offer when the results give one. Leave out gift card promotions, anything that has ended, and anything you are not sure is current.
        If an offer needs the restaurant's app or a rewards account, say so. No markdown, no lists, no links.
        If the results show no current deals for it, say exactly: I found no current deals for it.
    """.trimIndent()

    /** Makes a model's answer fit to speak: no markdown marks, one line, not too long. Pure. */
    fun clean(text: String): String {
        val t = text.replace(Regex("""\[(.*?)]\(.*?\)"""), "$1").replace(Regex("""[*_#`]+"""), "").replace(Regex("""\s*\n+\s*"""), " ").replace(Regex(""" {2,}"""), " ").trim()
        if (t.length <= 420) return t
        val cut = t.take(420)
        val end = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
        return if (end > 120) cut.take(end + 1) else "$cut…"
    }

    /** The restaurant in "any deals at dairy queen", "coupons for sonic"; "" when deals are asked about with no name; null when it is not about deals. Pure. */
    fun asked(said: String): String? {
        val t = said.lowercase().trim(' ', '.', '?', '!')
        val m = Regex("""\b(?:deals?|coupons?|specials?|offers?|discounts?)\b(?:\s+(?:at|for|from|on)\s+(.+))?""").find(t) ?: return null
        return m.groupValues[1].removePrefix("the ").removeSuffix(" today").removeSuffix(" right now").removeSuffix(" this week").trim()
            .let { if (it in setOf("there", "this place", "that place", "it", "here", "where we are going", "where we're going")) "" else it }
    }

    // an answer is kept for ten minutes: asking again, or the assistant falling back to its built-in brain, does not search twice
    private var kept: Triple<String, Long, String>? = null

    suspend fun find(restaurant: String): String {
        val key = restaurant.trim().ifEmpty { Nav.route?.dest?.name ?: "" }.lowercase()
        kept?.let { (k, at, said) -> if (k == key && android.os.SystemClock.elapsedRealtime() - at < 600_000) return said }
        return look(restaurant).also { if (it.startsWith("Deals for") || it.startsWith("I found no")) kept = Triple(key, android.os.SystemClock.elapsedRealtime(), it) }
    }

    private suspend fun look(restaurant: String): String {
        val name = restaurant.trim().ifEmpty { Nav.route?.dest?.name ?: "" }
        if (name.isEmpty()) return "Which restaurant? No name was given and no route is under way."
        if (!Gemini.enabled) return "Looking up deals needs the online assistant, which is not set up."
        val town = Weather.place?.let { " near $it" } ?: ""
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Current deals at $name$town, United States. Today is ${java.time.LocalDate.now()}.")))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val (code, text) = withContext(Dispatchers.IO) {
            runCatching {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent").openConnection() as HttpURLConnection
                try {
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 25000
                    c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", BuildConfig.GEMINI_KEY)
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                    val code = c.responseCode
                    code to (if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else "")
                } finally { c.disconnect() }
            }.getOrDefault(0 to "")
        }
        if (code == 429) return "The web search allowance is used up for now, so deals for $name could not be looked up."
        if (code != 200) return "Deals for $name could not be looked up; there may be no connection."
        val cand = runCatching { JSONObject(text).getJSONArray("candidates").getJSONObject(0) }.getOrNull() ?: return "The search gave no answer for $name."
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val said = clean((0 until parts.length()).joinToString(" ") { parts.getJSONObject(it).optString("text") })
        val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
        val sources = (0 until (chunks?.length() ?: 0)).mapNotNull { chunks!!.getJSONObject(it).optJSONObject("web")?.optString("title")?.takeIf { s -> s.isNotBlank() } }.distinct()
        android.util.Log.i("Otto", "deals: $name, ${sources.size} web sources ${sources.take(4)}")
        // an answer with no search behind it is the model talking from memory: not given
        if (said.isEmpty() || sources.isEmpty()) return "I found no current deals for $name."
        if (said.contains("found no current deals", ignoreCase = true)) return "I found no current deals for $name."
        return "Deals for $name, from ${sources.take(2).joinToString(" and ")}: $said $CAVEAT"
    }
}
