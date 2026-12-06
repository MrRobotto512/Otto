package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONObject

/*
 * Vehicle packs: everything Otto knows about one vehicle family beyond standard OBD, kept as a data file and not
 * as code, so a vehicle Otto has never seen can be supported by adding a file. A pack names the modules that can be
 * asked for a page of live data and says which bit or byte of the answer is which signal.
 *
 * Two rules are enforced here and not left to whoever writes a pack:
 *  - a pack can only ask a module to READ. Any other request makes the whole pack unusable.
 *  - a signal is only used once it is marked confirmed on the real vehicle.
 *
 * Nothing here uses Android, so it is tested on the computer (PagesTest.kt).
 */

class PackException(message: String) : Exception(message)

/** One signal in a page: a single bit ([mask], on when set unless [onWhenClear]) or one byte times [scale]. */
class PackSignal(val key: String, val label: String, val byte: Int, val mask: Int, val onWhenClear: Boolean, val scale: Float?, val unit: String, val confirmed: Boolean) {
    val isBit get() = scale == null
}

/** One page of live data: the read request, how long a whole answer is, and what is in it. */
class PackPage(val read: String, val minBytes: Int, val signals: List<PackSignal>) {
    /** The start of a good answer: the request's service plus 0x40, then the page number. "2132" answers "6132". */
    val answer: String = String.format("%02X", read.substring(0, 2).toInt(16) + 0x40) + read.substring(2)
}

class PackModule(val name: String, val request: String, val reply: String, val session: String?, val pages: List<PackPage>)

class PackMatch(val make: String, val model: String, val from: Int, val to: Int)

class Pack(val id: String, val name: String, val match: List<PackMatch>, val modules: List<PackModule>) {
    fun module(name: String) = modules.firstOrNull { it.name == name }
}

object PackRules {
    const val VERSION = 1
    private val HEX = Regex("[0-9A-F]+")
    /** Module addresses on the diagnostic range of an 11-bit bus. */
    private val ADDRESS = Regex("7[0-9A-F]{2}")
    /** The one way of opening a module that has been used on a real vehicle. It changes nothing in the vehicle. */
    private val SESSIONS = setOf("10C0")

    /**
     * True for a request that only reads: service 21 (read a numbered page) with a one-byte number, or service 22
     * (read by identifier) with a two-byte one. Everything else — writing, tests that move things, clearing codes,
     * resets, security access — is refused.
     */
    fun readOnly(request: String): Boolean = HEX.matches(request) && ((request.length == 4 && request.startsWith("21")) || (request.length == 6 && request.startsWith("22")))

    /** Reads a pack, or says exactly why it is refused. A pack with one bad request is refused whole. */
    fun parse(text: String): Pack {
        val o = try { JSONObject(text) } catch (e: Exception) { throw PackException("not a pack file") }
        if (o.optInt("pack") != VERSION) throw PackException("made for a different version of Otto")
        val id = o.optString("id").takeIf { it.length in 3..60 && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' } } ?: throw PackException("no usable id")
        val name = clean(o.optString("name"), 80).ifEmpty { throw PackException("no name") }
        val match = arr(o, "match").map { m ->
            val make = clean(m.optString("make"), 30); val model = clean(m.optString("model"), 40); val from = m.optInt("from"); val to = m.optInt("to")
            if (make.isEmpty() || model.isEmpty() || from !in 1996..2100 || to !in from..2100) throw PackException("a vehicle it is for is not spelled out")
            PackMatch(make, model, from, to)
        }
        if (match.isEmpty()) throw PackException("does not say which vehicle it is for")
        val modules = arr(o, "modules").map { m ->
            val mName = clean(m.optString("name"), 30).ifEmpty { throw PackException("a module has no name") }
            val req = m.optString("request").uppercase(); val rep = m.optString("reply").uppercase()
            if (!ADDRESS.matches(req) || !ADDRESS.matches(rep)) throw PackException("$mName: not a module address")
            val session = m.optString("session").uppercase().takeIf { it.isNotEmpty() }
            if (session != null && session !in SESSIONS) throw PackException("$mName: opens the module in a way Otto does not allow")
            val pages = arr(m, "pages").map { p ->
                val read = p.optString("read").uppercase()
                if (!readOnly(read)) throw PackException("$mName: \"$read\" is not a read request")
                val min = p.optInt("minBytes", 0)
                if (min !in 0..4095) throw PackException("$mName: impossible answer length")
                val signals = arr(p, "signals").map { s ->
                    val label = clean(s.optString("label"), 40).ifEmpty { throw PackException("$mName: a signal has no label") }
                    val byte = s.optInt("byte", -1)
                    if (byte !in 2..4094) throw PackException("$mName: $label is not at a possible place")
                    val scale = if (s.has("scale")) s.optDouble("scale").takeIf { !it.isNaN() && it != 0.0 }?.toFloat() ?: throw PackException("$mName: $label has no usable scale") else null
                    val mask = if (scale == null) s.optString("mask").toIntOrNull(16)?.takeIf { it in 1..255 && it and (it - 1) == 0 } ?: throw PackException("$mName: $label is not one bit") else 0xFF
                    PackSignal(clean(s.optString("key"), 30), label, byte, mask, s.optBoolean("onWhenClear"), scale, clean(s.optString("unit"), 8), s.optBoolean("confirmed"))
                }
                // a confirmed signal past the end of the shortest whole answer would be read from bytes that are not there
                if (min > 0) signals.firstOrNull { it.confirmed && it.byte >= min }?.let { throw PackException("$mName: ${it.label} lies beyond the answer") }
                PackPage(read, min, signals)
            }
            if (pages.isEmpty()) throw PackException("$mName: nothing to read")
            PackModule(mName, req, rep, session, pages)
        }
        if (modules.map { it.name }.toSet().size != modules.size) throw PackException("two modules share a name")
        return Pack(id, name, match, modules)
    }

    private fun clean(s: String, max: Int) = s.filter { it >= ' ' }.trim().take(max)
    private fun arr(o: JSONObject, k: String): List<JSONObject> = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

    /** Whether a pack is for a vehicle named the way a VIN decodes: "2009 Nissan Armada". Year, make and model must all agree. */
    fun matches(pack: Pack, vehicleName: String): Boolean {
        val words = vehicleName.trim().split(' ').filter { it.isNotEmpty() }
        val year = words.firstOrNull()?.toIntOrNull() ?: return false
        val rest = words.drop(1).joinToString(" ").lowercase()
        return pack.match.any { m -> year in m.from..m.to && rest == (m.make + " " + m.model).lowercase() }
    }

    /** The confirmed on/off signals of a page, by key where there is one and by label otherwise. Null when the answer is too short to be whole. */
    fun bits(page: PackPage, b: IntArray): Map<String, Boolean>? {
        if (b.size < page.minBytes) return null
        val out = LinkedHashMap<String, Boolean>()
        for (s in page.signals) if (s.confirmed && s.isBit && s.byte < b.size) out[s.key.ifEmpty { s.label }] = (b[s.byte] and s.mask != 0) != s.onWhenClear
        return out
    }

    /** The confirmed measured values of a page, by key or label. */
    fun numbers(page: PackPage, b: IntArray): Map<String, Float>? {
        if (b.size < page.minBytes) return null
        val out = LinkedHashMap<String, Float>()
        for (s in page.signals) if (s.confirmed && !s.isBit && s.byte < b.size) out[s.key.ifEmpty { s.label }] = b[s.byte] * s.scale!!
        return out
    }
}

/**
 * The packs Otto can use: the ones that come with the app, then any put in the tablet's own packs folder. Every one
 * goes through the same rules; a pack that does not pass is left out and named in [refused] with the reason.
 */
object Packs {
    private val FILES = listOf("nissan-armada-2009")
    /** Refusals, as "file: reason", for the Vehicle page. */
    val refused = androidx.compose.runtime.mutableStateListOf<String>()
    /** Packs from the tablet's packs folder. */
    var added by androidx.compose.runtime.mutableStateOf(listOf<Pack>())
        private set
    const val MAX_BYTES = 200_000L

    /** Reads the packs in [dir]: files ending .json, not absurdly large. One with the id of a pack that came with the app is not used. */
    fun loadFolder(dir: java.io.File?) {
        val files = dir?.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
        val (ok, bad) = read(files.map { f -> f.name to { if (f.length() > MAX_BYTES) throw PackException("too large to be a pack") else f.readText() } }, builtIn.map { it.id }.toSet())
        added = ok; refused.clear(); refused.addAll(bad)
    }

    /** Pure part of [loadFolder], for testing: names and their text, and the ids already taken. */
    fun read(files: List<Pair<String, () -> String>>, taken: Set<String>): Pair<List<Pack>, List<String>> {
        val ok = ArrayList<Pack>(); val bad = ArrayList<String>(); val ids = HashSet(taken)
        for ((name, text) in files.take(50)) {
            try {
                val p = PackRules.parse(text())
                if (!ids.add(p.id)) throw PackException("Otto already has a pack called ${p.id}")
                ok += p
            } catch (e: Exception) { bad += "$name: ${(e as? PackException)?.message ?: "could not be read"}" }
        }
        return ok to bad
    }

    val builtIn: List<Pack> by lazy {
        FILES.mapNotNull { f ->
            try { PackRules.parse(Packs::class.java.getResourceAsStream("/packs/$f.json")!!.bufferedReader().use { it.readText() }) }
            catch (e: Exception) { null }
        }
    }

    fun byId(id: String) = (builtIn + added).firstOrNull { it.id == id }

    /** The pack for a vehicle, from the name its VIN gave or its profile carries. Null when Otto has none: only standard OBD is used. */
    fun forCar(car: Car): Pack? = (builtIn + added).firstOrNull { PackRules.matches(it, car.packName) }
}
