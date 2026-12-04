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
import org.json.JSONObject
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
    private var manager: LocationManager? = null
    private var listening: LocationListener? = null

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
        lastForTrip?.let { p ->
            if (l.hasSpeed() && l.speed > 1f && l.provider == LocationManager.GPS_PROVIDER) {
                val d = haversine(p.latitude, p.longitude, l.latitude, l.longitude)
                if (d < 200) Obd.addGpsDistance(d / 1000.0)
            }
        }
        lastForTrip = l
        loc = l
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

    fun init(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) {
            ready = it == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { utteranceId?.let { id -> callbacks.remove(id)?.invoke() } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { utteranceId?.let { id -> callbacks.remove(id)?.invoke() } }
            })
        }
    }

    /** Navigation prompts: queued, and silenced by the Voice guidance setting. */
    fun say(text: String) {
        if (ready && Prefs.voice) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "nav")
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
        tts?.stop()
    }
}

class Step(val text: String, val type: String, val modifier: String, val lat: Double, val lon: Double) {
    var idx = 0
}

class Route(
    val lat: DoubleArray, val lon: DoubleArray, val steps: List<Step>,
    val distM: Double, val durS: Double, val dest: Place,
    /** Seconds of the trip time caused by current traffic (0 when unknown). */
    val delayS: Double = 0.0,
    val liveTraffic: Boolean = false,
) {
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
            s.idx = best; k = best
        }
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
                    if (key.isNotEmpty()) try { searchTomTom(q, near, 15, false) } catch (e: Exception) { searchPhoton(q, near) } else searchPhoton(q, near)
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
                if (key.isNotEmpty()) try { searchTomTom(q, near, 15, false) } catch (e: Exception) { searchPhoton(q, near) } else searchPhoton(q, near)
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

    private val key get() = BuildConfig.TOMTOM_KEY
    private var lastFetch = 0L

    /** Blocking; call from a background dispatcher. TomTom when a key is configured, else Photon. */
    fun search(q: String, near: Location?): List<Place> {
        if (key.isNotEmpty()) try { return searchTomTom(q, near, 7, true) } catch (e: Exception) { /* fall through */ }
        return searchPhoton(q, near)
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
            out += Place(name, if (addr == name) "" else addr, pos.getDouble("lat"), pos.getDouble("lon"))
        }
        return out
    }

    /** Traffic-aware route from TomTom: live delays are baked into the path choice and the ETA. */
    private fun fetchRouteTomTom(fromLat: Double, fromLon: Double, dest: Place): Route {
        val url = String.format(
            Locale.US,
            "https://api.tomtom.com/routing/1/calculateRoute/%.6f,%.6f:%.6f,%.6f/json?traffic=true&routeType=fastest&instructionsType=text&language=en-US&travelMode=car&key=%s",
            fromLat, fromLon, dest.lat, dest.lon, key,
        )
        val r = JSONObject(httpGet(url)).getJSONArray("routes").getJSONObject(0)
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
                m.contains("MOTORWAY") && m.contains("ENTER") -> "merge"
                else -> "turn"
            }
            val side = if (m.contains("LEFT")) "left" else if (m.contains("RIGHT")) "right" else ""
            val mod = when {
                m.contains("UTURN") -> "uturn"
                side.isEmpty() -> "straight"
                m.startsWith("SHARP") -> "sharp $side"
                m.startsWith("TURN") -> side
                else -> "slight $side" // KEEP_*, BEAR_*, exits
            }
            val p = s.getJSONObject("point")
            steps += Step(s.optString("message").ifBlank { "Continue" }, type, mod, p.getDouble("latitude"), p.getDouble("longitude"))
        }
        val sum = r.getJSONObject("summary")
        return Route(
            lat.toDoubleArray(), lon.toDoubleArray(), steps,
            sum.getDouble("lengthInMeters"), sum.getDouble("travelTimeInSeconds"), dest,
            sum.optDouble("trafficDelayInSeconds", 0.0), true,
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
            out += Place(name, detail, c.getDouble(1), c.getDouble(0))
        }
        return out
    }

    private fun fetchRoute(fromLat: Double, fromLon: Double, dest: Place): Route {
        if (key.isNotEmpty()) try { return fetchRouteTomTom(fromLat, fromLon, dest) } catch (e: Exception) { /* fall back to OSRM */ }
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
                steps += Step(instruction(type, mod, s.optString("name"), m.optInt("exit", 0)), type, mod, loc.getDouble(1), loc.getDouble(0))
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
    fun navigateTo(p: Place, quiet: Boolean = false) {
        val l = Gps.loc
        if (l == null) { if (!quiet) error = "Waiting for a GPS fix"; return }
        if (!quiet) { busy = true; error = null }
        lastFetch = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val old = route
                val r = withContext(Dispatchers.IO) { fetchRoute(l.latitude, l.longitude, p) }
                if (quiet && route !== old) return@launch // user ended or changed the trip meanwhile
                segIdx = 0; offCount = 0; progressM = 0.0
                said.clear()
                if (quiet) said.add("1-far") // don't repeat the heads-up for the turn we're already approaching
                route = r
                if (!quiet) {
                    clearResults()
                    Prefs.addRecent(p)
                    val delay = if (r.delayS >= 120) " Including ${Fmt.duration(r.delayS).replace("min", "minutes")} of traffic." else ""
                    Tts.say("Starting route to ${p.name}. ${Fmt.duration(r.durS).replace("min", "minutes").replace(" h ", " hours ")}.$delay")
                }
                Gps.loc?.let { onLocation(it) }
            } catch (e: Exception) {
                if (!quiet) error = "Couldn't get a route — check the internet connection"
            }
            if (!quiet) busy = false
        }
    }

    fun stop() {
        route = null; nextStep = null; error = null
    }

    fun onLocation(l: Location) {
        val r = route ?: return
        if (r.lat.size < 2) return
        var best = scan(r, l, max(0, segIdx - 3), min(r.lat.size - 2, segIdx + 150))
        if (best.third > 80) best = scan(r, l, 0, r.lat.size - 2)
        val (i, t, dist) = best
        segIdx = i
        progressM = r.cum[i] + t * (r.cum[i + 1] - r.cum[i])

        // Off route → fetch a new one from where we are.
        if (dist > 50 && (!l.hasAccuracy() || l.accuracy < 40)) {
            if (++offCount >= 4 && !busy) { offCount = 0; Tts.say("Rerouting"); navigateTo(r.dest) }
            return
        } else offCount = 0

        if (r.distM - progressM < 35) {
            Tts.say("You have arrived at ${r.dest.name}")
            stop(); return
        }

        // Re-plan every 5 minutes so the route and ETA track changing traffic.
        if (r.liveTraffic && !busy && SystemClock.elapsedRealtime() - lastFetch > 300_000) navigateTo(r.dest, quiet = true)

        val nIdx = r.steps.indexOfFirst { it.type != "depart" && r.cum[it.idx] > progressM + 5 }
        val ns = r.steps.getOrNull(nIdx)
        nextStep = ns
        if (ns != null) {
            val d = r.cum[ns.idx] - progressM
            nextDistM = d
            val v = if (l.hasSpeed()) l.speed.toDouble() else 0.0
            if (d < max(300.0, v * 22) && d > max(120.0, v * 8) && said.add("$nIdx-far"))
                Tts.say("In ${Fmt.spokenDist(d)}, ${ns.text.replaceFirstChar { it.lowercase() }}")
            else if (d < max(45.0, v * 4.5) && said.add("$nIdx-near")) {
                said.add("$nIdx-far"); Tts.say(ns.text)
            }
        }
    }

    /** Nearest point on the route between segments [a]..[b]: (segment, fraction, metres away). */
    private fun scan(r: Route, l: Location, a: Int, b: Int): Triple<Int, Double, Double> {
        val kx = 111320.0 * cos(Math.toRadians(l.latitude))
        val ky = 110540.0
        var bi = a; var bt = 0.0; var bd = Double.MAX_VALUE
        for (i in a..b) {
            val ax = (r.lon[i] - l.longitude) * kx; val ay = (r.lat[i] - l.latitude) * ky
            val bx = (r.lon[i + 1] - l.longitude) * kx; val by = (r.lat[i + 1] - l.latitude) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 < 1e-9) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (d < bd) { bd = d; bi = i; bt = t }
        }
        return Triple(bi, bt, bd)
    }
}
