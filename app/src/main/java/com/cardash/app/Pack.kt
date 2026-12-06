package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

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

/** One on/off signal the recorder found and the owner checked: where it is, and the value it has when the thing is on or open. [bit] 0 is the lowest. */
class Heard(val label: String, val id: Int, val byte: Int, val bit: Int, val active: Int)

/**
 * One signal in a page: a single bit ([mask], on when set unless [onWhenClear]) or a number times [scale] plus [offset]
 * (temperatures are often sent 40 or 50 too high so they never go below zero). A number is one byte, or two with the
 * high byte first ([bytes]), and counts below zero when [signed].
 */
class PackSignal(val key: String, val label: String, val byte: Int, val mask: Int, val onWhenClear: Boolean, val scale: Float?, val unit: String, val confirmed: Boolean,
                 val offset: Float = 0f, val bytes: Int = 1, val signed: Boolean = false) {
    val isBit get() = scale == null
    /** The last byte of the answer this signal needs. */
    val end get() = byte + bytes - 1
    /** The number in a whole answer [b]; null when the answer stops short of it. */
    fun number(b: IntArray): Float? {
        val k = scale ?: return null
        if (end >= b.size) return null
        var raw = if (bytes == 2) b[byte] * 256 + b[byte + 1] else b[byte]
        if (signed && raw >= (if (bytes == 2) 0x8000 else 0x80)) raw -= if (bytes == 2) 0x10000 else 0x100
        return raw * k + offset
    }
}

/** One page of live data: the read request, how long a whole answer is, and what is in it. */
class PackPage(val read: String, val minBytes: Int, val signals: List<PackSignal>) {
    /** The start of a good answer: the request's service plus 0x40, then the page number. "2132" answers "6132". */
    val answer: String = String.format("%02X", read.substring(0, 2).toInt(16) + 0x40) + read.substring(2)
}

class PackModule(val name: String, val request: String, val reply: String, val session: String?, val pages: List<PackPage>, val leave: String? = null)

class PackMatch(val make: String, val model: String, val from: Int, val to: Int)

/** Signals in a message the vehicle sends by itself on its network: nothing is asked, it is only overheard. [id] is the message's 11-bit number. */
class PackFrame(val id: Int, val signals: List<PackSignal>)

class Pack(val id: String, val name: String, val match: List<PackMatch>, val modules: List<PackModule>, val frames: List<PackFrame> = emptyList()) {
    fun module(name: String) = modules.firstOrNull { it.name == name }
}

object PackRules {
    const val VERSION = 1
    private val HEX = Regex("[0-9A-F]+")
    /** Module addresses on the diagnostic range of an 11-bit bus. */
    private val ADDRESS = Regex("7[0-9A-F]{2}")
    /** The one way of opening a module that has been used on a real vehicle. It changes nothing in the vehicle. */
    private val SESSIONS = setOf("10C0")
    private const val LEAVE = "1081"
    private val FRAME = Regex("[0-7][0-9A-F]{2}")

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
            // the request that puts a module back to normal after the session, as the scan tool sends it
            val leave = m.optString("leave").uppercase().takeIf { it.isNotEmpty() }
            if (leave != null && (leave != LEAVE || session == null)) throw PackException("$mName: closes the module in a way Otto does not allow")
            val pages = arr(m, "pages").map { p ->
                val read = p.optString("read").uppercase()
                if (!readOnly(read)) throw PackException("$mName: \"$read\" is not a read request")
                val min = p.optInt("minBytes", 0)
                if (min !in 0..4095) throw PackException("$mName: impossible answer length")
                val signals = arr(p, "signals").map { signal(it, mName, 2..4094) }
                // a confirmed signal past the end of the shortest whole answer would be read from bytes that are not there
                if (min > 0) signals.firstOrNull { it.confirmed && it.end >= min }?.let { throw PackException("$mName: ${it.label} lies beyond the answer") }
                PackPage(read, min, signals)
            }
            if (pages.isEmpty()) throw PackException("$mName: nothing to read")
            PackModule(mName, req, rep, session, pages, leave)
        }
        if (modules.map { it.name }.toSet().size != modules.size) throw PackException("two modules share a name")
        val frames = arr(o, "frames").map { f ->
            val fid = f.optString("id").uppercase().takeIf { FRAME.matches(it) }?.toInt(16) ?: throw PackException("a message it listens for has no usable number")
            // the diagnostic range is where modules are asked and answer; an overheard message is never there
            if (fid >= 0x700) throw PackException("a message it listens for is in the range kept for modules")
            val signals = arr(f, "signals").map { signal(it, "message " + f.optString("id").uppercase(), 0..7) }
            if (signals.isEmpty()) throw PackException("a message it listens for has nothing in it")
            PackFrame(fid, signals)
        }
        if (frames.map { it.id }.toSet().size != frames.size) throw PackException("a message is listed twice")
        if (modules.isEmpty() && frames.isEmpty()) throw PackException("nothing in it")
        return Pack(id, name, match, modules, frames)
    }

    private fun signal(s: JSONObject, where: String, bytes: IntRange): PackSignal {
        val label = clean(s.optString("label"), 40).ifEmpty { throw PackException("$where: a signal has no label") }
        val byte = s.optInt("byte", -1)
        if (byte !in bytes) throw PackException("$where: $label is not at a possible place")
        val scale = if (s.has("scale")) s.optDouble("scale").takeIf { !it.isNaN() && it != 0.0 }?.toFloat() ?: throw PackException("$where: $label has no usable scale") else null
        val mask = if (scale == null) s.optString("mask").toIntOrNull(16)?.takeIf { it in 1..255 && it and (it - 1) == 0 } ?: throw PackException("$where: $label is not one bit") else 0xFF
        val offset = if (scale != null && s.has("offset")) s.optDouble("offset").takeIf { !it.isNaN() && it in -100000.0..100000.0 }?.toFloat() ?: throw PackException("$where: $label has no usable offset") else 0f
        val n = if (scale != null && s.has("bytes")) s.optInt("bytes").takeIf { it in 1..2 && byte + it - 1 <= bytes.last } ?: throw PackException("$where: $label is not one or two bytes") else 1
        return PackSignal(clean(s.optString("key"), 30), label, byte, mask, s.optBoolean("onWhenClear"), scale, clean(s.optString("unit"), 8), s.optBoolean("confirmed"), offset, n, scale != null && s.optBoolean("signed"))
    }

    /** A pack as text, the same form [parse] reads. Carries only what a pack holds: no VIN, place, time or recording. */
    fun write(pack: Pack): String {
        fun sig(s: PackSignal) = JSONObject().apply {
            if (s.key.isNotEmpty()) put("key", s.key)
            put("label", s.label); put("byte", s.byte)
            if (s.scale == null) put("mask", String.format("%02X", s.mask)) else { put("scale", s.scale.toDouble()); if (s.offset != 0f) put("offset", s.offset.toDouble()); if (s.bytes == 2) put("bytes", 2); if (s.signed) put("signed", true); if (s.unit.isNotEmpty()) put("unit", s.unit) }
            if (s.onWhenClear) put("onWhenClear", true)
            if (s.confirmed) put("confirmed", true)
        }
        val o = JSONObject()
        o.put("pack", VERSION); o.put("id", pack.id); o.put("name", pack.name)
        o.put("match", JSONArray(pack.match.map { JSONObject().put("make", it.make).put("model", it.model).put("from", it.from).put("to", it.to) }))
        if (pack.modules.isNotEmpty()) o.put("modules", JSONArray(pack.modules.map { m ->
            JSONObject().apply {
                put("name", m.name); put("request", m.request); put("reply", m.reply); m.session?.let { put("session", it) }; m.leave?.let { put("leave", it) }
                put("pages", JSONArray(m.pages.map { p -> JSONObject().put("read", p.read).put("minBytes", p.minBytes).put("signals", JSONArray(p.signals.map(::sig))) }))
            }
        }))
        if (pack.frames.isNotEmpty()) o.put("frames", JSONArray(pack.frames.map { f -> JSONObject().put("id", String.format("%03X", f.id)).put("signals", JSONArray(f.signals.map(::sig))) }))
        return o.toString()
    }

    /** The names the dashboard knows a few signals by; anything else is shown under its label. */
    private val KEYS = mapOf("Driver door" to "door.driver", "Passenger door" to "door.passenger", "Headlights" to "lamp.head", "High beams" to "lamp.high", "Left signal" to "turn.left", "Right signal" to "turn.right")

    /**
     * What one owner found with the recorder and checked, as a small pack ready to pass on. [vehicleName] is the way a
     * VIN decodes ("2016 Ford F-150"); null when it does not give a year, make and model, because a pack that does not
     * say exactly which vehicle it is for would be used on the wrong one. A signal inside a page [known] already
     * reads goes with that module; anything else is a message that was overheard. Signals [known] already has in the
     * same place are left out: there is nothing new in them.
     */
    fun fromFindings(vehicleName: String, heard: List<Heard>, known: Pack?): Pack? {
        val words = clean(vehicleName, 80).split(' ').filter { it.isNotEmpty() }
        val year = words.firstOrNull()?.toIntOrNull()?.takeIf { it in 1996..2100 } ?: return null
        if (words.size < 3) return null
        val make = words[1]; val model = words.drop(2).joinToString(" ")
        val id = (listOf(make, model).joinToString("-") + "-" + year).lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(60)
        if (id.length < 3) return null
        fun sig(h: Heard) = PackSignal(KEYS[h.label] ?: "", clean(h.label, 40), h.byte, 1 shl h.bit, h.active == 0, null, "", true)
        val modules = ArrayList<PackModule>(); val frames = ArrayList<PackFrame>()
        for ((src, list) in heard.filter { it.bit in 0..7 && it.label.isNotBlank() }.distinctBy { it.label }.groupBy { it.id }.toSortedMap()) {
            val m = known?.modules?.firstOrNull { it.request.toInt(16) == src }
            val page = m?.pages?.firstOrNull()
            if (m != null && page != null) {
                val fresh = list.filter { h -> h.byte in 2..4094 && (page.minBytes == 0 || h.byte < page.minBytes) && page.signals.none { it.isBit && it.byte == h.byte && it.mask == 1 shl h.bit } }
                if (fresh.isNotEmpty()) modules += PackModule(m.name, m.request, m.reply, m.session, listOf(PackPage(page.read, page.minBytes, fresh.map(::sig))), m.leave)
            } else if (src in 0 until 0x700) {
                val fresh = list.filter { it.byte in 0..7 }
                if (fresh.isNotEmpty()) frames += PackFrame(src, fresh.map(::sig))
            }
        }
        if (modules.isEmpty() && frames.isEmpty()) return null
        return Pack(id, "$year $make $model", listOf(PackMatch(make, model, year, year)), modules, frames)
    }

    const val CODE = "OTTO-PACK:"

    /** A pack squeezed into one line of letters and digits, short enough for a link or a code to scan. */
    fun code(pack: Pack): String {
        val raw = write(pack).toByteArray(Charsets.UTF_8)
        val d = Deflater(Deflater.BEST_COMPRESSION); d.setInput(raw); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return CODE + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** The pack in a share code, checked by every rule a pack file is. Anything that is not one is refused with the reason. */
    fun fromCode(text: String): Pack {
        val at = text.indexOf(CODE); if (at < 0) throw PackException("no share code in it")
        val body = text.substring(at + CODE.length).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        val out = ByteArrayOutputStream()
        try {
            val inf = Inflater(); inf.setInput(Base64.getUrlDecoder().decode(body)); val buf = ByteArray(1024)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw PackException("share code is cut short")
                out.write(buf, 0, n)
                if (out.size() > Packs.MAX_BYTES) throw PackException("too large to be a pack")
            }
            inf.end()
        } catch (e: PackException) { throw e } catch (e: Exception) { throw PackException("share code is damaged") }
        return parse(String(out.toByteArray(), Charsets.UTF_8))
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
        for (s in page.signals) if (s.confirmed && !s.isBit) s.number(b)?.let { out[s.key.ifEmpty { s.label }] = it }
        return out
    }
}

/**
 * Overheard signals: a pack's messages the vehicle sends by itself. Otto listens for one of them for a moment between
 * its normal readings; nothing is ever sent for this. Only steady things are followed (a door, a lamp): a listen every
 * few seconds would catch a turn signal or a button at random, and showing that would be showing a guess.
 */
object Listen {
    private val STEADY_KEYS = setOf("door.driver", "door.passenger", "lamp.head", "lamp.high")
    private val STEADY_LABELS = setOf("Rear left door", "Rear right door", "Tailgate", "Hood", "Parking lights", "Fog lights")
    /** How many listens in a row may hear nothing before what a message last said is no longer shown. */
    const val MISSES = 3
    /** Set when the adapter did not come back from listening once: Otto stops listening until it is restarted. */
    @Volatile var broken = false

    fun steady(s: PackSignal) = s.confirmed && s.isBit && (s.key in STEADY_KEYS || (s.key.isEmpty() && s.label in STEADY_LABELS))

    /** The messages worth listening for, each cut down to the signals that are followed. */
    fun frames(pack: Pack?): List<PackFrame> = pack?.frames?.mapNotNull { f -> f.signals.filter(::steady).takeIf { it.isNotEmpty() }?.let { PackFrame(f.id, it) } } ?: emptyList()

    /** One line as the adapter reports a message, "3B3 00 20 00 00 00 00 00 00": its number, then its bytes. Null for anything else. */
    fun line(text: String): Pair<Int, IntArray>? {
        val parts = text.trim().split(' ').filter { it.isNotEmpty() }
        if (parts.size !in 2..9 || parts[0].length != 3) return null
        val id = parts[0].toIntOrNull(16) ?: return null
        val data = IntArray(parts.size - 1)
        for (k in 1 until parts.size) data[k - 1] = parts[k].takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
        return id to data
    }

    /** What is known from listening so far. */
    class State {
        private val bits = HashMap<Int, Map<String, Boolean>>()
        private val missed = HashMap<Int, Int>()

        /**
         * Takes what one listen for [frame] heard. The newest whole message counts; one too short to hold every signal
         * is not used. After [MISSES] listens with nothing usable the message's signals are forgotten, not left as they were.
         */
        fun heard(frame: PackFrame, lines: List<String>): Boolean {
            val need = frame.signals.maxOf { it.byte } + 1
            val data = lines.asReversed().firstNotNullOfOrNull { l -> line(l)?.takeIf { it.first == frame.id && it.second.size >= need }?.second }
            if (data == null) {
                val n = (missed[frame.id] ?: 0) + 1
                missed[frame.id] = n
                if (n >= MISSES) bits.remove(frame.id)
                return false
            }
            missed[frame.id] = 0
            bits[frame.id] = frame.signals.associate { s -> s.key.ifEmpty { s.label } to ((data[s.byte] and s.mask != 0) != s.onWhenClear) }
            return true
        }

        /** Every signal currently known, by key or label. */
        fun all(): Map<String, Boolean> = bits.toSortedMap().values.fold(emptyMap()) { a, b -> a + b }
    }
}

/**
 * The packs Otto can use: the ones that come with the app, then any put in the tablet's own packs folder. Every one
 * goes through the same rules; a pack that does not pass is left out and named in [refused] with the reason.
 */
object Packs {
    private val FILES = listOf("nissan-armada-2009", "infiniti-qx56-2012")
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

/**
 * The shared library: packs other owners have sent in, kept as plain files in Otto's public repository. Looking is
 * one download of a list; nothing about this tablet or vehicle is sent. A pack from the library is checked exactly
 * like one put on the tablet by hand, and is never used without the owner saying so.
 */
object PackLibrary {
    const val BASE = "https://raw.githubusercontent.com/MrRobotto512/Otto/main/packs/"
    const val ISSUES = "https://github.com/MrRobotto512/Otto/issues/new"
    /** From this many owners on, a pack is described as checked by several; below it the owner is told it is one person's work. */
    const val SEVERAL = 2

    class Entry(val id: String, val name: String, val sha256: String, val confirmedBy: Int, val match: List<PackMatch>) {
        val url get() = "$BASE$id.json"
    }

    /** The library's list. A line that is not spelled out properly is left out; a list that is not a list is refused. */
    fun entries(text: String): List<Entry> {
        val o = try { JSONObject(text) } catch (e: Exception) { throw PackException("the library's list could not be read") }
        if (o.optInt("index") != 1) throw PackException("the library is for a different version of Otto")
        val a = o.optJSONArray("packs") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { e ->
            val id = e.optString("id").takeIf { it.length in 3..60 && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' } } ?: return@mapNotNull null
            val sha = e.optString("sha256").lowercase().takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: return@mapNotNull null
            val m = e.optJSONArray("match") ?: return@mapNotNull null
            val match = (0 until m.length()).mapNotNull { m.optJSONObject(it) }.mapNotNull { x ->
                val from = x.optInt("from"); val to = x.optInt("to")
                if (x.optString("make").isBlank() || x.optString("model").isBlank() || from !in 1996..2100 || to !in from..2100) null else PackMatch(x.optString("make").trim(), x.optString("model").trim(), from, to)
            }
            if (match.isEmpty()) null else Entry(id, e.optString("name").filter { it >= ' ' }.trim().take(80), sha, e.optInt("confirmedBy", 1).coerceIn(1, 9999), match)
        }
    }

    /** The library's pack for a vehicle named the way a VIN decodes, leaving out any Otto already has ([have]). */
    fun find(list: List<Entry>, vehicleName: String, have: Set<String>): Entry? =
        list.firstOrNull { it.id !in have && PackRules.matches(Pack(it.id, it.name, it.match, emptyList()), vehicleName) }

    /** Line endings and the blank end of a file differ between computers; the fingerprint is taken without them. */
    fun fingerprint(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.replace("\r", "").trim().toByteArray(Charsets.UTF_8)).joinToString("") { String.format("%02x", it) }

    /**
     * A downloaded pack, or the reason it is not used: it must be the very file the list describes, pass every rule a
     * pack must, carry the id it was listed under and be for this vehicle.
     */
    fun check(text: String, entry: Entry, vehicleName: String): Pack {
        if (text.length > Packs.MAX_BYTES) throw PackException("too large to be a pack")
        if (fingerprint(text) != entry.sha256) throw PackException("is not the file the library lists")
        val p = PackRules.parse(text)
        if (p.id != entry.id) throw PackException("is not the pack the library lists")
        if (!PackRules.matches(p, vehicleName)) throw PackException("is for a different vehicle")
        return p
    }

    /** How many signals a pack holds, for telling the owner what they are about to send or use. */
    fun count(p: Pack) = p.modules.sumOf { m -> m.pages.sumOf { it.signals.size } } + p.frames.sumOf { it.signals.size }

    /**
     * The address that opens a ready-filled report on Otto's public page, for the owner to read and send themselves.
     * It holds the vehicle's year, make and model and the signal places, and nothing else.
     */
    fun issueUrl(pack: Pack): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        val body = "Signals found with Otto's recorder on a ${pack.name} and checked against the vehicle (${count(pack)} of them).\n\n" +
            "This holds the year, make and model and where each signal is. No VIN, location, times or recordings.\n\n```\n${PackRules.code(pack)}\n```\n"
        return "$ISSUES?title=${enc("Vehicle pack: ${pack.name}")}&body=${enc(body)}"
    }
}
