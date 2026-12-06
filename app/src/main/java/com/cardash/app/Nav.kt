package com.cardash.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 6371000.0 * 2 * asin(sqrt(a))
}

/** GPS position source. */
object Gps {
    var loc by mutableStateOf<Location?>(null)
    private var started = false
    private var lastGpsFix = 0L
    private var lastForTrip: Location? = null
    /** True when there has been no satellite fix good enough to steer by for a few seconds. Guidance stops rather than guess. */
    var lost by mutableStateOf(false)
        private set
    private var goodAt = 0L
    private var lostAt = 0L
    private var lostTold = false

    /** Called once a second. */
    fun check() {
        val now = SystemClock.elapsedRealtime()
        val was = lost
        lost = started && now - goodAt > 6000
        if (!lost) { lostTold = false; return }
        if (!was) lostAt = now
        // a speed limit and road name for where the truck was are not ones to keep showing
        SpeedLimit.kmh = null; SpeedLimit.street = null
        if (Nav.route != null) {
            Nav.pause()
            if (!lostTold && now - lostAt > 8000) { lostTold = true; Tts.say("GPS signal lost. Directions are paused.") }
        }
    }
    private var manager: LocationManager? = null
    private var listening: LocationListener? = null

    /** True while a demo drive is supplying a made-up position. Real fixes are kept aside until it ends. */
    var simulated by mutableStateOf(false)
        private set
    private var real: Location? = null

    /** Demo drive only: use this made-up position. */
    fun simulate(l: Location) {
        if (!simulated) { real = loc; simulated = true }
        loc = l
        goodAt = SystemClock.elapsedRealtime()
        Nav.onLocation(l)
    }

    /** The demo drive is over: back to the real position (or none), at once. */
    fun endSimulation() {
        if (!simulated) return
        simulated = false
        loc = real; real = null
        goodAt = 0
    }

    /** Stops position updates (the truck is off and the screen is dark); [start] brings them back. */
    fun pause() {
        val l = listening ?: return
        runCatching { manager?.removeUpdates(l) }
        listening = null; started = false
    }

    @SuppressLint("MissingPermission")
    fun start(ctx: Context) {
        if (started) return
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = ctx.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = LocationListener { l -> onFix(l) }
        manager = lm; listening = listener
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (p in lm.allProviders) {
                runCatching { lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper()) }
                if (loc == null) runCatching { lm.getLastKnownLocation(p) }.getOrNull()?.let { loc = it }
            }
        }
        started = true
        Nav.watchdog()
    }

    private fun onFix(l: Location) {
        val now = SystemClock.elapsedRealtime()
        if (l.provider == LocationManager.GPS_PROVIDER) {
            // a wildly inaccurate satellite fix right after a good one is noise
            if (l.hasAccuracy() && l.accuracy > 60f && now - lastGpsFix < 5_000) return
            lastGpsFix = now
        } else {
            // WiFi/cell positions jump around; use them only when GPS has been silent for a while, and never while moving
            if (lastGpsFix != 0L && now - lastGpsFix < 30_000) return
            if ((loc?.speed ?: 0f) > 2f && now - lastGpsFix < 120_000) return
        }
        if (simulated) { real = l; return } // a demo drive is on: remember where the tablet really is, and use it afterwards
        lastForTrip?.let { p ->
            if (l.hasSpeed() && l.speed > 1f && l.provider == LocationManager.GPS_PROVIDER) {
                val d = haversine(p.latitude, p.longitude, l.latitude, l.longitude)
                if (d < 200) Obd.addGpsDistance(d / 1000.0)
            }
        }
        lastForTrip = l
        loc = l
        if (Nav.steerable(l)) goodAt = now
        Weather.maybeRefresh(l)
        SpeedLimit.maybeUpdate(l)
        Nav.onLocation(l)
    }
}

object Tts {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val callbacks = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    private var counter = 0
    private var audio: android.media.AudioManager? = null
    private val attrs = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
    /** Asks other sound (music) to drop its volume while a prompt is spoken. */
    private val duck = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
    @Volatile private var speaking: String? = null
    /** Health announcements not yet finished, so one cut short by an urgent turn prompt is said again after it. */
    private val health = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun ended(id: String?) {
        if (id == null) return
        health.remove(id)
        if (id == speaking) { speaking = null; runCatching { audio?.abandonAudioFocusRequest(duck) } }
    }

    fun init(ctx: Context) {
        if (tts != null) return
        audio = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        open(ctx.applicationContext, "com.google.android.tts")
    }

    /** English voices installed on the tablet that work without a connection, women's voices first. */
    var voices by mutableStateOf(listOf<android.speech.tts.Voice>())
        private set
    var currentName by mutableStateOf<String?>(null)
        private set
    private var labels = mapOf<String, String>()
    // Google's voices are only known by a three-letter code; these are the ones known to be women's and men's voices
    private val WOMEN = setOf("sfg", "iob", "iog", "tpc", "tpf", "gba", "gbc", "gbg", "fis", "aua", "auc", "ena", "enc", "ahp", "cxx")
    private val MEN = setOf("iol", "iom", "tpd", "gbb", "gbd", "rjs", "aub", "aud", "end", "ene")
    private fun kind(v: android.speech.tts.Voice) = when (Regex("-x-([a-z]{3})-").find(v.name)?.groupValues?.get(1)) { in WOMEN -> "Woman"; in MEN -> "Man"; else -> "Voice" }
    fun label(v: android.speech.tts.Voice) = labels[v.name] ?: v.name
    const val SAMPLE = "Hi, I'm Otto. In a quarter mile, turn right onto Main Street."

    /** Reads the installed voices and switches to the chosen one; without a choice, a US woman's voice. */
    fun applyVoice() {
        val t = tts ?: return
        if (!ready) return
        val all = runCatching {
            t.voices?.filter { it.locale.language == "en" && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
        }.getOrNull().orEmpty()
        val sorted = all.sortedWith(compareBy({ listOf("Woman", "Voice", "Man").indexOf(kind(it)) }, { it.locale.country != "US" }, { it.locale.country }, { it.name }))
        val n = HashMap<String, Int>()
        labels = sorted.associate { v -> val k = kind(v) + " · " + v.locale.country.ifBlank { "EN" }; val i = (n[k] ?: 0) + 1; n[k] = i; v.name to "$k $i" }
        voices = sorted
        val pick = sorted.firstOrNull { it.name == Prefs.voiceName }
            ?: sorted.firstOrNull { kind(it) == "Woman" && it.locale.country == "US" && "-tpf-" in it.name }
            ?: sorted.firstOrNull { kind(it) == "Woman" && it.locale.country == "US" }
        if (pick != null) runCatching { t.voice = pick }
        currentName = runCatching { t.voice?.name }.getOrNull()
        t.setSpeechRate(Prefs.voiceRate)
    }

    /** Picks a voice, keeps it and says a sample line with it. */
    fun choose(v: android.speech.tts.Voice) { Prefs.voiceName = v.name; Prefs.save(); applyVoice(); speak(SAMPLE) {} }
    fun rate(r: Float) { Prefs.voiceRate = r; Prefs.save(); applyVoice(); speak(SAMPLE) {} }

    /** Google's speech engine has the more natural voices; the tablet's own engine is the fallback. */
    private fun open(ctx: Context, engine: String?) {
        tts = TextToSpeech(ctx, {
            if (it != TextToSpeech.SUCCESS && engine != null) { runCatching { tts?.shutdown() }; open(ctx, null) }
            else {
            ready = it == TextToSpeech.SUCCESS
            applyVoice()
            runCatching { tts?.setAudioAttributes(attrs) }
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    speaking = utteranceId
                    // Otto handles the sound for its own replies
                    if (utteranceId != null && !utteranceId.startsWith("otto")) runCatching { audio?.requestAudioFocus(duck) }
                }
                override fun onDone(utteranceId: String?) { ended(utteranceId); utteranceId?.let { id -> callbacks.remove(id)?.invoke() } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { ended(utteranceId); utteranceId?.let { id -> callbacks.remove(id)?.invoke() } }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { ended(utteranceId) }
            })
            }
        }, engine)
    }

    /** Navigation prompts: queued, and silenced by the Voice guidance setting. */
    fun say(text: String) {
        if (!ready || !Prefs.voice) return
        if (CloudVoice.playing) { held += text to false; return }
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "nav")
    }

    /** One voice at a time: lines that came up while Otto's online voice was talking wait here and are said when it finishes. */
    private val held = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, Boolean>>()
    /** The built-in voice is saying something right now. */
    val busy get() = speaking != null || tts?.isSpeaking == true

    fun release() {
        while (true) { val (text, health) = held.poll() ?: break; if (health) announce(text) else say(text) }
    }

    /**
     * The prompt at the turn itself: it cannot wait behind other speech, so it replaces what is being said.
     * A health announcement it cuts off is said again afterwards; Otto mid-reply is left to finish.
     */
    fun sayNow(text: String) {
        if (!ready || !Prefs.voice) return
        if (speaking?.startsWith("otto") == true) { tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "nav"); return }
        CloudVoice.stop() // the turn is now: Otto's online voice gives way
        val pending = health.values.toList()
        health.clear()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav")
        pending.forEach { announce(it) }
        release()
    }

    /** Health announcements: queued behind whatever is being said, and not silenced by the navigation voice setting. */
    fun announce(text: String) {
        if (!ready) return
        if (CloudVoice.playing) { held += text to true; return }
        val id = "health-${counter++}"
        health[id] = text
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, id)
    }

    /** Otto's replies: always spoken, replacing anything in progress; [onDone] runs when speech ends (or can't start). */
    fun speak(text: String, onDone: () -> Unit) {
        val engine = tts
        if (!ready || engine == null) { onDone(); return }
        val id = "otto-${counter++}"
        callbacks[id] = onDone
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() {
        callbacks.clear()
        held.clear()
        tts?.stop()
        CloudVoice.stop()
    }
}

class Step(val text: String, val type: String, val modifier: String, val lat: Double, val lon: Double) {
    var idx = 0
    /** Where the routing service says the manoeuvre sits on the route line, when it says (-1 otherwise). */
    var pointIdx = -1
    /** Road to take, its numbers, the exit number and the signpost wording, where the routing service gives them. */
    var street = ""
    var roads = ""
    var exit = ""
    var sign = ""
    /** Turn lanes at this manoeuvre, when the routing service puts them on the step itself. */
    var lanes: List<Lane>? = null
}

/** One lane at a junction: the arrows painted on it, and whether the route uses it. */
/**
 * One lane at a junction: the ways its road markings point, whether the route uses it, and (when the routing
 * service says) which of those ways the route takes from it.
 */
class Lane(val dirs: List<String>, val go: Boolean, val follow: String = "") {
    /** The arrows to draw for this lane: the route's own direction when known, otherwise every marked direction. */
    fun arrows(stepModifier: String?): List<String> = when {
        !go -> dirs
        follow.isNotEmpty() -> listOf(follow)
        dirs.size == 1 -> dirs
        stepModifier != null && stepModifier in dirs -> listOf(stepModifier)
        else -> dirs
    }
}

/** A stretch of the route (vertex numbers) over which a set of lanes applies. */
class LaneSec(val start: Int, val end: Int, val lanes: List<Lane>)

/** A stop along the route: 0 = fuel, 1 = food, 2 = coffee or rest. [atM] is how far along the route it is. */
class AheadStop(val kind: Int, val place: Place, val atM: Double)

class Route(
    val lat: DoubleArray, val lon: DoubleArray, val steps: List<Step>,
    val distM: Double, val durS: Double, val dest: Place,
    /** Seconds of the trip time caused by current traffic (0 when unknown). */
    val delayS: Double = 0.0,
    val liveTraffic: Boolean = false,
    laneSections: List<LaneSec> = emptyList(),
    /** Metres of toll road on the route as the routing service reports them; null when it did not say. */
    val tollM: Double? = null,
) {
    var laneSecs: List<LaneSec> = laneSections
        private set

    /** Cumulative distance along the line to each vertex. */
    val cum = DoubleArray(lat.size).also {
        for (i in 1 until lat.size) it[i] = it[i - 1] + haversine(lat[i - 1], lon[i - 1], lat[i], lon[i])
    }

    init {
        var k = 0
        for (s in steps) {
            var best = k
            var bd = Double.MAX_VALUE
            for (i in k until lat.size) {
                val d = haversine(s.lat, s.lon, lat[i], lon[i])
                if (d < bd) { bd = d; best = i }
                if (d < 1.0) break
            }
            // the service's own position on the line beats a nearest-point guess when it is plausible
            if (s.pointIdx in k until lat.size && haversine(s.lat, s.lon, lat[s.pointIdx], lon[s.pointIdx]) < 60) best = s.pointIdx
            s.idx = best; k = best
        }
        // lanes that came attached to a step apply over the last 300 m before it
        val extra = steps.filter { !it.lanes.isNullOrEmpty() }.map { s ->
            var a = s.idx
            while (a > 0 && cum[s.idx] - cum[a] < 300) a--
            LaneSec(a, s.idx, s.lanes!!)
        }
        if (extra.isNotEmpty()) laneSecs = laneSecs + extra
    }
}

/** Place search (Photon), routing (OSRM) and turn-by-turn progress tracking. */
object Nav {
    var route by mutableStateOf<Route?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var progressM by mutableStateOf(0.0)
    var nextStep by mutableStateOf<Step?>(null)
    var nextDistM by mutableStateOf(0.0)
    /** Length of the stretch that ends at the next manoeuvre, for a "how far through it" bar. */
    var nextSpanM by mutableStateOf(0.0)
    /** The manoeuvre straight after the next one, when it follows within 250 m. */
    var thenStep by mutableStateOf<Step?>(null)
    /** Lanes for the junction being approached; empty when there is nothing to show. */
    var lanes by mutableStateOf(listOf<Lane>())
    /** Fuel, food and coffee stops along the route ahead. */
    var ahead by mutableStateOf(listOf<AheadStop>())
    var aheadBusy by mutableStateOf(false)
    private var aheadFromM = -1.0
    private var aheadRoute: Route? = null

    /** Category / free-text search shown as numbered pins on the map. */
    var results by mutableStateOf(listOf<Place>())
    var resultsQuery by mutableStateOf("")
    var selected by mutableStateOf<Place?>(null)
    var searching by mutableStateOf(false)

    fun showOnMap(q: String) {
        searching = true; error = null
        scope.launch {
            try {
                val near = Gps.loc
                val r = withContext(Dispatchers.IO) {
                    val all = searchNear(q, near).let { l -> if (near == null) l else l.filter { haversine(near.latitude, near.longitude, it.lat, it.lon) < 50_000 }.sortedBy { haversine(near.latitude, near.longitude, it.lat, it.lon) } }
                // the two sources often both list a place: one pin for each spot
                val kept = ArrayList<Place>(); for (x in all) if (kept.none { haversine(it.lat, it.lon, x.lat, x.lon) < 120 }) kept += x
                kept.take(15)
                }
                if (r.isEmpty()) error = "Nothing found nearby for “$q”"
                selected = null; resultsQuery = q; results = r
            } catch (e: Exception) {
                error = "Search failed — check the internet connection"
            }
            searching = false
        }
    }

    fun clearResults() { results = emptyList(); selected = null }

    /** Same as [showOnMap] but waits and returns the results (for the voice assistant). */
    suspend fun findNearby(q: String): List<Place> {
        searching = true; error = null
        try {
            val near = Gps.loc
            val r = withContext(Dispatchers.IO) {
                val all = searchNear(q, near).let { l -> if (near == null) l else l.filter { haversine(near.latitude, near.longitude, it.lat, it.lon) < 50_000 }.sortedBy { haversine(near.latitude, near.longitude, it.lat, it.lon) } }
                // the two sources often both list a place: one pin for each spot
                val kept = ArrayList<Place>(); for (x in all) if (kept.none { haversine(it.lat, it.lon, x.lat, x.lon) < 120 }) kept += x
                kept.take(15)
            }
            selected = null; resultsQuery = q; results = r
            return r
        } finally {
            searching = false
        }
    }

    val remainingM get() = route?.let { max(0.0, it.distM - progressM) } ?: 0.0
    val remainingS get() = route?.let { if (it.distM > 0) it.durS * remainingM / it.distM else 0.0 } ?: 0.0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var segIdx = 0
    private var offCount = 0
    private val said = HashSet<String>()

    fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", "CarDash/0.1 (Android)")
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun httpPost(url: String, json: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", "CarDash/0.1 (Android)")
        c.setRequestProperty("Content-Type", "application/json")
        try {
            c.outputStream.use { it.write(json.toByteArray()) }
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private val key get() = Keys.tomtom
    private var lastFetch = 0L

    private val AHEAD_QUERIES = listOf("gas station", "restaurant", "coffee shop")

    /**
     * Looks up the next fuel, food and coffee stops along the route ahead. Skips the work when the last
     * answer is still good (same route, less than 3 km further on, stops still ahead) unless [force].
     */
    fun refreshAhead(force: Boolean = false) {
        val r = route ?: run { ahead = emptyList(); return }
        val from = progressM
        val stale = aheadRoute !== r || aheadFromM < 0 || from - aheadFromM > 3000 ||
            (0..2).any { k -> ahead.none { it.kind == k && it.atM > from + 60 } && ahead.any { it.kind == k } }
        if (aheadBusy || (!force && !stale)) return
        aheadBusy = true
        scope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    AHEAD_QUERIES.flatMapIndexed { kind, q ->
                        (runCatching { alongRoute(q, r, from) }.getOrNull() ?: runCatching { corridor(q, r, from) }.getOrDefault(emptyList()))
                            .sortedBy { it.second }.take(2).map { AheadStop(kind, it.first, it.second) }
                    }
                }
                if (route === r) { ahead = found; aheadFromM = from; aheadRoute = r }
            } finally {
                aheadBusy = false
            }
        }
    }

    /** Index of the last vertex at or before [m] metres along the route. */
    private fun vertexAt(r: Route, m: Double): Int {
        var i = r.cum.binarySearch(m)
        if (i < 0) i = -i - 2
        return i.coerceIn(0, r.lat.size - 1)
    }

    /** TomTom's along-the-route search over the next 80 km: places a short detour off the line, with where the detour starts. */
    private fun alongRoute(q: String, r: Route, fromM: Double): List<Pair<Place, Double>> {
        if (key.isEmpty()) throw IOException("no key")
        val a = vertexAt(r, fromM)
        val b = vertexAt(r, fromM + 80_000)
        if (b - a < 1) return emptyList()
        val stride = max(1, (b - a) / 180)
        val pts = JSONArray()
        var i = a
        while (i < b) { pts.put(JSONObject().put("lat", r.lat[i]).put("lon", r.lon[i])); i += stride }
        pts.put(JSONObject().put("lat", r.lat[b]).put("lon", r.lon[b]))
        val url = "https://api.tomtom.com/search/2/searchAlongRoute/" + URLEncoder.encode(q, "UTF-8").replace("+", "%20") +
            ".json?maxDetourTime=240&limit=8&detourOffset=true&sortBy=detourOffset&language=en-US&key=$key"
        val rs = JSONObject(httpPost(url, JSONObject().put("route", JSONObject().put("points", pts)).toString())).getJSONArray("results")
        val out = ArrayList<Pair<Place, Double>>()
        for (n in 0 until rs.length()) {
            val o = rs.getJSONObject(n)
            val pos = o.optJSONObject("position") ?: continue
            val name = o.optJSONObject("poi")?.optString("name")?.takeIf { it.isNotBlank() } ?: continue
            val off = o.optDouble("detourOffset", Double.NaN)
            // the offset is measured from the first point sent, which is the vertex just behind the car
            val at = if (off.isNaN()) onRoute(r, pos.getDouble("lat"), pos.getDouble("lon"), a, b)?.first ?: continue else r.cum[a] + off
            if (at <= fromM + 60) continue
            out += Place(name, o.optJSONObject("address")?.optString("freeformAddress") ?: "", pos.getDouble("lat"), pos.getDouble("lon")) to at
        }
        return out
    }

    /** Without the along-route service: ordinary searches at points ahead, kept only if within 350 m of the route line. */
    private fun corridor(q: String, r: Route, fromM: Double): List<Pair<Place, Double>> {
        val a = vertexAt(r, fromM)
        val b = vertexAt(r, fromM + 60_000)
        val out = ArrayList<Pair<Place, Double>>()
        for (aheadM in listOf(2_000.0, 12_000.0, 30_000.0)) {
            if (fromM + aheadM > r.distM) break
            val v = vertexAt(r, fromM + aheadM)
            val near = Location("route").apply { latitude = r.lat[v]; longitude = r.lon[v] }
            val found = runCatching { if (key.isNotEmpty()) searchTomTom(q, near, 15, false) else searchPhoton(q, near) }.getOrDefault(emptyList())
            for (p in found) {
                val hit = onRoute(r, p.lat, p.lon, a, b) ?: continue
                if (hit.second <= 350 && hit.first > fromM + 60 && out.none { it.first.name == p.name && abs(it.second - hit.first) < 200 }) out += p to hit.first
            }
            if (out.size >= 2) break
        }
        return out
    }

    /** Nearest route vertex to a point between vertices [a]..[b]: (metres along the route, metres away). */
    private fun onRoute(r: Route, lat: Double, lon: Double, a: Int, b: Int): Pair<Double, Double>? {
        var bi = -1; var bd = Double.MAX_VALUE
        val kx = 111320.0 * cos(Math.toRadians(lat)); val ky = 110540.0
        for (i in a..b) {
            val dx = (r.lon[i] - lon) * kx; val dy = (r.lat[i] - lat) * ky
            val d = dx * dx + dy * dy
            if (d < bd) { bd = d; bi = i }
        }
        return if (bi < 0) null else r.cum[bi] to sqrt(bd)
    }

    private fun laneDir(s: String): String = when (s.uppercase().replace('_', ' ')) {
        "STRAIGHT", "NONE", "" -> "straight"
        "SLIGHT RIGHT" -> "slight right"; "RIGHT" -> "right"; "SHARP RIGHT" -> "sharp right"
        "SLIGHT LEFT" -> "slight left"; "LEFT" -> "left"; "SHARP LEFT" -> "sharp left"
        "RIGHT U TURN", "LEFT U TURN", "UTURN" -> "uturn"
        else -> "?" // not a direction this app knows: the lane picture is dropped instead of guessed
    }

    /**
     * Blocking; call from a background dispatcher. What is typed or said is looked up in both place sources, because
     * each one is missing businesses the other has. The map service's matches come first, in its own order; then the
     * OpenStreetMap ones it did not have. When what was asked for is the name of a business, the closest one of
     * that name goes to the top.
     */
    fun search(q: String, near: Location?): List<Place> {
        val a = if (key.isNotEmpty()) runCatching { searchTomTom(q, near, 7, true) }.getOrDefault(emptyList()) else emptyList()
        val b = runCatching { searchPhoton(q, near) }.getOrDefault(emptyList())
        return merge(q, a, b, near?.latitude, near?.longitude)
    }

    /** Pure, so it is tested on the PC: [a] then whatever of [b] is not the same spot, the closest of the asked-for name first. */
    fun merge(q: String, a: List<Place>, b: List<Place>, lat: Double?, lon: Double?): List<Place> {
        val all = ArrayList(a)
        for (x in b) if (all.none { haversine(it.lat, it.lon, x.lat, x.lon) < 120 }) all += x
        val best = if (lat != null && lon != null) nearestNamed(q, all.filter { haversine(lat, lon, it.lat, it.lon) < 50_000 }, lat, lon) else null
        return (listOfNotNull(best) + all.filter { it !== best }).take(8)
    }

    /** Blocking. Places around [near] from both place sources, for picking the closest one of a name. */
    fun searchNear(q: String, near: Location?): List<Place> {
        // both place sources are asked: each one is missing businesses the other has
        val a = if (key.isNotEmpty()) runCatching { searchTomTom(q, near, 30, false) }.getOrDefault(emptyList()) else emptyList()
        val b = runCatching { searchPhoton(q, near) }.getOrDefault(emptyList())
        return a + b
    }

    private val FILLER = setOf("the", "a", "an", "nearest", "closest", "local", "nearby", "near", "me", "my", "in", "town", "to")

    /**
     * The closest place whose name holds the words asked for, in that order. A driver who names a business means the one nearby,
     * and the search service's own first answer is its best text match, which can be a branch in another town.
     * Null when nothing matches by name, or the request is an address (it has a number in it).
     */
    fun nearestNamed(q: String, found: List<Place>, lat: Double, lon: Double): Place? {
        fun words(s: String) = s.lowercase().replace("'", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val want = words(q).filter { it !in FILLER }
        if (want.isEmpty() || want.any { w -> w.any { it.isDigit() } }) return null
        return found.filter { p -> (" " + words(p.name).joinToString(" ") + " ").contains(" " + want.joinToString(" ") + " ") }.minByOrNull { haversine(lat, lon, it.lat, it.lon) }
    }
    private fun searchTomTom(q: String, near: Location?, limit: Int, typeahead: Boolean): List<Place> {
        var url = "https://api.tomtom.com/search/2/search/" + URLEncoder.encode(q, "UTF-8").replace("+", "%20") +
            ".json?limit=$limit&typeahead=$typeahead&language=en-US&key=$key"
        if (near != null) url += String.format(Locale.US, "&lat=%.5f&lon=%.5f", near.latitude, near.longitude) + (if (typeahead) "" else "&radius=50000")
        val rs = JSONObject(httpGet(url)).getJSONArray("results")
        val out = ArrayList<Place>()
        for (i in 0 until rs.length()) {
            val r = rs.getJSONObject(i)
            val addr = r.optJSONObject("address")?.optString("freeformAddress") ?: ""
            val name = r.optJSONObject("poi")?.optString("name")?.takeIf { it.isNotBlank() } ?: addr
            val pos = r.optJSONObject("position") ?: continue
            if (name.isBlank()) continue
            val poi = r.optJSONObject("poi")
            val tags = ArrayList<String>()
            poi?.optJSONArray("categories")?.let { a -> for (k in 0 until a.length()) tags += a.optString(k) }
            poi?.optJSONArray("classifications")?.let { a -> for (k in 0 until a.length()) tags += a.optJSONObject(k)?.optString("code") ?: "" }
            out += Place(name, if (addr == name) "" else addr, pos.getDouble("lat"), pos.getDouble("lon"), Deals.isFood(tags))
        }
        return out
    }

    /** Traffic-aware route from TomTom: live delays are baked into the path choice and the ETA. */
    private fun fetchRouteTomTom(fromLat: Double, fromLon: Double, dest: Place, heading: Int? = null): Route {
        val url = String.format(
            Locale.US,
            "https://api.tomtom.com/routing/1/calculateRoute/%.6f,%.6f:%.6f,%.6f/json?traffic=true&routeType=fastest&instructionsType=text&language=en-US&travelMode=car&key=%s",
            fromLat, fromLon, dest.lat, dest.lon, key,
        )
        // ask for lane sections as well; if the service objects to that, the plain request still gives a route
        // the direction of travel keeps a moving truck from being routed back the way it came
        val head = (heading?.let { "&vehicleHeading=${it.coerceIn(0, 359)}" } ?: "") + (if (Nav.avoidTolls) "&avoid=tollRoads" else "")
        // the avoid-tolls wish is in every fallback: a route that ignores it is not an acceptable substitute
        val keep = if (Nav.avoidTolls) "&avoid=tollRoads" else ""
        var askedTolls = true
        val body = try { httpGet("$url$head&sectionType=lanes&sectionType=travelMode&sectionType=tollRoad") } catch (e: IOException) {
            askedTolls = false
            try { httpGet("$url$head&sectionType=lanes&sectionType=travelMode") } catch (e1: IOException) {
                try { httpGet(url + head) } catch (e2: IOException) { httpGet(url + keep) }
            }
        }
        val r = JSONObject(body).getJSONArray("routes").getJSONObject(0)
        val lat = ArrayList<Double>()
        val lon = ArrayList<Double>()
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val pts = legs.getJSONObject(l).getJSONArray("points")
            for (i in 0 until pts.length()) {
                val p = pts.getJSONObject(i)
                lat += p.getDouble("latitude"); lon += p.getDouble("longitude")
            }
        }
        val steps = ArrayList<Step>()
        val ins = r.optJSONObject("guidance")?.optJSONArray("instructions")
        if (ins != null) for (i in 0 until ins.length()) {
            val s = ins.getJSONObject(i)
            val m = s.optString("maneuver")
            val type = when {
                m.startsWith("ARRIVE") -> "arrive"
                m == "DEPART" -> "depart"
                m.contains("ROUNDABOUT") -> "roundabout"
                m.startsWith("ENTER_") || m == "ENTRANCE_RAMP" -> "merge"
                m == "TAKE_EXIT" || m.startsWith("MOTORWAY_EXIT") -> "off ramp"
                m.startsWith("KEEP_") -> "fork"
                else -> "turn"
            }
            val angle = s.optDouble("turnAngleInDecimalDegrees", 0.0)
            val side = if (m.contains("LEFT")) "left" else if (m.contains("RIGHT")) "right"
                else if (type == "off ramp" && angle != 0.0) (if (angle < 0) "left" else "right") else ""
            val mod = when {
                m.contains("UTURN") -> "uturn"
                side.isEmpty() -> "straight"
                m.startsWith("SHARP") -> "sharp $side"
                m.startsWith("TURN") -> side
                else -> "slight $side" // KEEP_*, BEAR_*, exits
            }
            val p = s.getJSONObject("point")
            steps += Step(s.optString("message").ifBlank { "Continue" }, type, mod, p.getDouble("latitude"), p.getDouble("longitude")).apply {
                pointIdx = s.optInt("pointIndex", -1)
                street = s.optString("street")
                roads = s.optJSONArray("roadNumbers")?.let { a -> List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }.joinToString(" / ") } ?: ""
                exit = s.optString("exitNumber")
                sign = s.optString("signpostText")
            }
        }
        val secs = ArrayList<LaneSec>()
        r.optJSONArray("sections")?.let { ss ->
            for (i in 0 until ss.length()) {
                val o = ss.optJSONObject(i) ?: continue
                if (!o.optString("sectionType").equals("LANES", ignoreCase = true)) continue
                val ls = o.optJSONArray("lanes") ?: continue
                val a = o.optInt("startPointIndex", -1); val b = o.optInt("endPointIndex", -1)
                if (a < 0 || b < a || b >= lat.size) continue
                val lanes = List(ls.length()) { n ->
                    val l = ls.optJSONObject(n)
                    val dirs = l?.optJSONArray("directions")?.let { d -> List(d.length()) { laneDir(d.optString(it)) } } ?: emptyList()
                    val follow = if (l?.has("follow") == true) laneDir(l.optString("follow")) else ""
                    // a lane that is missing, or whose route direction is not one of its own markings, makes the whole set untrustworthy
                    if (l == null || (follow.isNotEmpty() && dirs.isNotEmpty() && follow !in dirs)) Lane(listOf("?"), false)
                    else Lane(dirs.ifEmpty { listOf("straight") }, follow.isNotEmpty(), follow)
                }
                // only shown when every lane was understood, and when it tells the driver something: some lanes to take, some not
                val clean = lanes.none { "?" in it.dirs || it.follow == "?" }
                if (clean && lanes.size >= 2 && lanes.any { it.go } && lanes.any { !it.go }) secs += LaneSec(a, b, lanes)
            }
        }
        // toll stretches, so the driver is told when a route has them (most of all when asked to avoid them)
        var tollM = 0.0
        r.optJSONArray("sections")?.let { ss ->
            for (i in 0 until ss.length()) {
                val o = ss.optJSONObject(i) ?: continue
                if (!o.optString("sectionType").contains("TOLL", ignoreCase = true)) continue
                val a = o.optInt("startPointIndex", -1); val b = o.optInt("endPointIndex", -1)
                if (a < 0 || b <= a || b >= lat.size) continue
                for (k in a until b) tollM += haversine(lat[k], lon[k], lat[k + 1], lon[k + 1])
            }
        }
        val sum = r.getJSONObject("summary")
        return Route(
            lat.toDoubleArray(), lon.toDoubleArray(), steps,
            sum.getDouble("lengthInMeters"), sum.getDouble("travelTimeInSeconds"), dest,
            sum.optDouble("trafficDelayInSeconds", 0.0), true, secs, if (askedTolls) tollM else null,
        )
    }

    private fun searchPhoton(q: String, near: Location?): List<Place> {
        var url = "https://photon.komoot.io/api/?limit=7&q=" + URLEncoder.encode(q, "UTF-8")
        if (near != null) url += String.format(Locale.US, "&lat=%.5f&lon=%.5f", near.latitude, near.longitude)
        val feats = JSONObject(httpGet(url)).getJSONArray("features")
        val out = ArrayList<Place>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val p = f.getJSONObject("properties")
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotBlank() }.joinToString(" ")
            val name = p.optString("name").ifBlank { street }
            if (name.isBlank()) continue
            val detail = listOf(street.takeIf { it != name } ?: "", p.optString("city"), p.optString("state"), p.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            out += Place(name, detail, c.getDouble(1), c.getDouble(0), p.optString("osm_key") == "amenity" && Deals.isFood(listOf(p.optString("osm_value"))))
        }
        return out
    }

    private fun fetchRoute(fromLat: Double, fromLon: Double, dest: Place, heading: Int? = null): Route {
        if (key.isNotEmpty()) try { return fetchRouteTomTom(fromLat, fromLon, dest, heading) } catch (e: Exception) {
            // the fallback service cannot be asked to stay off toll roads, so with that wish set there is no fallback
            if (Nav.avoidTolls) throw e
        }
        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
            fromLon, fromLat, dest.lon, dest.lat,
        )
        val j = JSONObject(httpGet(url))
        if (j.optString("code") != "Ok") throw IOException("No route")
        val r = j.getJSONArray("routes").getJSONObject(0)
        val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
        val n = coords.length()
        val lat = DoubleArray(n) { coords.getJSONArray(it).getDouble(1) }
        val lon = DoubleArray(n) { coords.getJSONArray(it).getDouble(0) }
        val steps = ArrayList<Step>()
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val ss = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until ss.length()) {
                val s = ss.getJSONObject(i)
                val m = s.getJSONObject("maneuver")
                val loc = m.getJSONArray("location")
                val type = m.optString("type")
                val mod = m.optString("modifier")
                steps += Step(instruction(type, mod, s.optString("name"), m.optInt("exit", 0)), type, mod, loc.getDouble(1), loc.getDouble(0)).apply {
                    street = s.optString("name"); roads = s.optString("ref"); exit = s.optString("exits"); sign = s.optString("destinations")
                    // the first intersection of a step is the junction its manoeuvre happens at
                    val ls = s.optJSONArray("intersections")?.optJSONObject(0)?.optJSONArray("lanes")
                    if (ls != null && ls.length() >= 2) {
                        val all = List(ls.length()) { n ->
                            val l = ls.optJSONObject(n)
                            val dirs = l?.optJSONArray("indications")?.let { d -> List(d.length()) { laneDir(d.optString(it)) } } ?: emptyList()
                            if (l == null) Lane(listOf("?"), false) else Lane(dirs.ifEmpty { listOf("straight") }, l.optBoolean("valid"))
                        }
                        if (all.none { "?" in it.dirs } && all.any { it.go } && all.any { !it.go }) lanes = all
                    }
                }
            }
        }
        return Route(lat, lon, steps, r.getDouble("distance"), r.getDouble("duration"), dest)
    }

    private fun instruction(type: String, mod: String, name: String, exit: Int): String {
        val onto = if (name.isNotBlank()) " onto $name" else ""
        val side = if (mod.contains("left")) "left" else "right"
        val turn = when (mod) {
            "left" -> "Turn left"; "right" -> "Turn right"
            "slight left" -> "Bear left"; "slight right" -> "Bear right"
            "sharp left" -> "Sharp left"; "sharp right" -> "Sharp right"
            "uturn" -> "Make a U-turn"
            else -> "Continue"
        }
        return when (type) {
            "depart" -> if (name.isNotBlank()) "Head out on $name" else "Head out"
            "arrive" -> "Arrive at your destination"
            "roundabout", "rotary" -> if (exit > 0) "At the roundabout, take exit $exit$onto" else "Enter the roundabout"
            "merge" -> "Merge$onto"
            "on ramp" -> "Take the ramp on the $side$onto"
            "off ramp" -> "Take the exit on the $side$onto"
            "fork" -> "Keep $side$onto"
            else -> turn + onto
        }
    }

    /** [quiet] = background refresh for fresher traffic: no spinner, no spoken intro, keep the old route on failure. */
    /** The truck has left the route and no new one is in hand yet: the old turn is taken off the screen. */
    var offRoute by mutableStateOf(false)
        private set
    var rerouteFailed by mutableStateOf(false)
        private set
    private var rerouteAt = 0L
    private var dog = false

    /** A fix is good enough to steer by when it is from the satellites and within 50 m. */
    fun steerable(l: Location) = l.provider == LocationManager.GPS_PROVIDER && (!l.hasAccuracy() || l.accuracy <= 50f)

    /** Once a second, whether or not fixes are arriving: this is what notices that they have stopped. */
    fun watchdog() {
        if (dog) return
        dog = true
        scope.launch { while (true) { kotlinx.coroutines.delay(1000); DemoDrive.tick(); Gps.check() } }
    }

    /** The driver's wish for this trip only ("avoid tolls this time"); null means follow the setting. Forgotten when the trip ends. */
    var tripTolls: Boolean? = null
    val avoidTolls get() = tripTolls ?: Prefs.avoidTolls

    /** What to say about tolls when a route starts: only when the driver asked to avoid them and the route could not, or it is not known. */
    fun tollNote(r: Route): String = when {
        !Nav.avoidTolls -> ""
        r.tollM == null -> "I could not check this route for tolls. "
        r.tollM > 50 -> "This route still uses a toll road. There was no way around it. "
        else -> ""
    }

    /** Position lost: lane and follow-on guidance come off the screen until it is back. */
    fun pause() { thenStep = null; lanes = emptyList() }

    fun navigateTo(p: Place, quiet: Boolean = false, reroute: Boolean = false, announce: Boolean = true, tolls: Boolean? = null) {
        val l = Gps.loc
        if (l == null) { if (!quiet) error = "Waiting for a GPS fix"; return }
        if (!quiet && !reroute) tripTolls = tolls // a new trip starts from the setting unless told otherwise
        if (!quiet) { busy = true; error = null }
        lastFetch = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val old = route
                val head = if (l.hasBearing() && l.hasSpeed() && l.speed > 4f) l.bearing.toInt() else null
                val r = withContext(Dispatchers.IO) { fetchRoute(l.latitude, l.longitude, p, head) }
                if (quiet && route !== old) return@launch // user ended or changed the trip meanwhile
                if (reroute && route !== old) { busy = false; return@launch }
                segIdx = 0; offCount = 0; progressM = 0.0
                said.clear()
                if (quiet) { said.add("1-far"); said.add("1-early") } // don't repeat the heads-up for the turn we're already approaching
                route = r
                offRoute = false; rerouteFailed = false
                if (reroute) { if (announce) Tts.say(tollNote(r) + "New route.") }
                else if (!quiet) {
                    Prefs.setTrip(p); Prefs.pendingTrip = null
                    clearResults()
                    Prefs.addRecent(p)
                    val delay = if (r.delayS >= 120) " Including ${Fmt.duration(r.delayS).replace("min", "minutes")} of traffic." else ""
                    if (announce) Tts.say(tollNote(r) + "Starting route to ${p.name}. ${Fmt.duration(r.durS).replace("min", "minutes").replace(" h ", " hours ")}.$delay")
                }
                Gps.loc?.let { onLocation(it) }
            } catch (e: Exception) {
                if (reroute) {
                    if (!rerouteFailed) { rerouteFailed = true; Tts.say("I can't get a new route. I will keep trying.") }
                } else if (!quiet) error = "Couldn't get a route — check the internet connection"
            }
            if (!quiet) busy = false
        }
    }

    fun stop() {
        route = null; nextStep = null; error = null; offRoute = false; rerouteFailed = false
        Prefs.setTrip(null) // arrived or ended by the driver: nothing to resume
        tripTolls = null
        thenStep = null; lanes = emptyList(); ahead = emptyList(); aheadFromM = -1.0; aheadRoute = null
        // on a trip sent from a phone, the next stop is now put to the driver
        PhoneLink.legEnded()
    }

    fun onLocation(l: Location) {
        val r = route ?: return
        if (r.lat.size < 2) return
        // a coarse or WiFi position can be hundreds of metres out: never steer, reroute or announce arrival from one
        if (!steerable(l)) return
        var best = scan(r, l, max(0, segIdx - 3), min(r.lat.size - 2, segIdx + 150))
        if (best.third > 80) best = scan(r, l, 0, r.lat.size - 2)
        val (i, t, dist) = best
        segIdx = i
        progressM = r.cum[i] + t * (r.cum[i + 1] - r.cum[i])

        // Off route: away from the line, or on it but driving against it. The old turn comes off the screen
        // and a new route is asked for from where the truck is, again every 12 s until one arrives.
        val far = dist > 50 && (!l.hasAccuracy() || l.accuracy < 40)
        val wrongWay = against(r, i, l)
        if (far || wrongWay) {
            offCount += if (far) 2 else 1
            if (offCount >= 8) {
                if (!offRoute) { offRoute = true; rerouteFailed = false; rerouteAt = 0; nextStep = null; thenStep = null; lanes = emptyList(); Tts.say("Rerouting") }
                val now = SystemClock.elapsedRealtime()
                if (!busy && now - rerouteAt > 12_000) { rerouteAt = now; navigateTo(r.dest, reroute = true) }
            }
            if (far || offRoute) return
        } else {
            offCount = 0
            if (offRoute) { offRoute = false; rerouteFailed = false } // back on the line by itself
        }

        if (r.cum.last() - progressM < 35) {
            runCatching { Chime.play(Chime.ARRIVE) }
            Tts.say("You have arrived at ${r.dest.name}")
            Moments.note = Moment("You have arrived", r.dest.name, Good, flourish = true)
            stop(); return
        }

        // Re-plan every 5 minutes so the route and ETA track changing traffic.
        // (not in the run-up to a turn, where swapping the instructions would be a distraction)
        if (r.liveTraffic && !busy && SystemClock.elapsedRealtime() - lastFetch > 300_000 && (nextStep == null || nextDistM > 800)) navigateTo(r.dest, quiet = true)

        val nIdx = r.steps.indexOfFirst { it.type != "depart" && r.cum[it.idx] > progressM + 5 }
        val ns = r.steps.getOrNull(nIdx)
        nextStep = ns
        thenStep = if (ns == null) null else r.steps.getOrNull(nIdx + 1)?.takeIf { r.cum[it.idx] - r.cum[ns.idx] < 250 }
        lanes = if (ns == null) emptyList() else r.laneSecs.firstOrNull {
            r.cum[it.start] - progressM < 400 && r.cum[it.end] > progressM - 5 && r.cum[it.end] < r.cum[ns.idx] + 80
        }?.lanes ?: emptyList()
        if (ns != null) {
            val d = r.cum[ns.idx] - progressM
            nextDistM = d
            nextSpanM = r.cum[ns.idx] - (r.steps.getOrNull(nIdx - 1)?.let { r.cum[it.idx] } ?: 0.0)
            val v = if (l.hasSpeed()) l.speed.toDouble() else 0.0
            // at road speed: a first call about a minute out, so there is time to change lanes
            if (v > 18 && d < v * 60 && d > v * 35 && said.add("$nIdx-early"))
                Tts.say("In ${Fmt.spokenDist(d)}, ${ns.text.replaceFirstChar { it.lowercase() }}")
            else if (d < max(300.0, v * 22) && d > max(120.0, v * 8) && said.add("$nIdx-far")) {
                said.add("$nIdx-early"); Tts.say("In ${Fmt.spokenDist(d)}, ${ns.text.replaceFirstChar { it.lowercase() }}")
            }
            // at the turn: seven seconds out, ahead of anything else being said, with the next one when it follows closely
            else if (d < max(45.0, v * 7) && said.add("$nIdx-near")) {
                said.add("$nIdx-far"); said.add("$nIdx-early")
                Tts.sayNow(ns.text.trimEnd('.') + (thenStep?.let { ", then ${it.text.replaceFirstChar { c -> c.lowercase() }}" } ?: ""))
            }
        }
    }

    /** Degrees between two compass directions, 0..180. */
    private fun turn(a: Double, b: Double) = kotlin.math.abs(((a - b + 720) % 360) - 180).let { 180 - it }

    /** Moving at road speed in roughly the opposite direction to this piece of the route. */
    private fun against(r: Route, i: Int, l: Location): Boolean {
        if (!l.hasBearing() || !l.hasSpeed() || l.speed <= 6f) return false
        val dx = (r.lon[i + 1] - r.lon[i]) * 111320.0 * cos(Math.toRadians(l.latitude)); val dy = (r.lat[i + 1] - r.lat[i]) * 110540.0
        if (dx * dx + dy * dy < 1.0) return false
        return turn(l.bearing.toDouble(), Math.toDegrees(kotlin.math.atan2(dx, dy))) > 120
    }

    /** Nearest point on the route between segments [a]..[b]: (segment, fraction, metres away). */
    private fun scan(r: Route, l: Location, a: Int, b: Int): Triple<Int, Double, Double> {
        val kx = 111320.0 * cos(Math.toRadians(l.latitude))
        val ky = 110540.0
        var bi = a; var bt = 0.0; var bd = Double.MAX_VALUE; var bp = Double.MAX_VALUE
        // where the route passes the same spot twice (out and back, a U-turn), the leg running the truck's way wins
        val brg = if (l.hasBearing() && l.hasSpeed() && l.speed > 6f) l.bearing.toDouble() else null
        for (i in a..b) {
            val ax = (r.lon[i] - l.longitude) * kx; val ay = (r.lat[i] - l.latitude) * ky
            val bx = (r.lon[i + 1] - l.longitude) * kx; val by = (r.lat[i + 1] - l.latitude) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 < 1e-9) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            val p = if (brg != null && len2 > 1.0 && turn(brg, Math.toDegrees(kotlin.math.atan2(dx, dy))) > 100) d + 40 else d
            if (p < bp) { bp = p; bd = d; bi = i; bt = t }
        }
        return Triple(bi, bt, bd)
    }
}
