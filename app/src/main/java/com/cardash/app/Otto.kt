package com.cardash.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Which overlay screen is showing; global so Otto can change it by voice. */
object Ui {
    var overlay by mutableStateOf(Overlay.NONE)
    /** true = music has the big slot and the map sits in the small one. */
    var mediaFocus by mutableStateOf(false)
    /** The map's search box is open. */
    var searchOpen by mutableStateOf(false)
    /** How many search boxes are on screen right now. */
    var searchBoxes = 0
    /**
     * Looking for somewhere: the search box is open or its results are pinned on the map, and no route has started.
     * While this holds the map has the whole screen above the dock, and the other panels are away.
     */
    val mapFull get() = MapRules.full(searchOpen, Nav.results.isNotEmpty(), Nav.route != null, mediaFocus)
    /** Vehicle screen: which of its sections is showing. */
    var vehicleTab by mutableStateOf(VehicleTab.OVERVIEW)
}

/**
 * Otto, the car's voice assistant. Tap the mic, speak, and Otto answers aloud and acts.
 * Understanding comes from Gemini when a key is configured (gemini.key in local.properties),
 * with a built-in command matcher as the no-account / no-signal fallback.
 */
object Otto {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    var state by mutableStateOf(State.IDLE)
    var open by mutableStateOf(false)
    /** How loud the microphone hears the driver right now, 0 to 1. Only for the orb to move with the voice. */
    var level by mutableStateOf(0f)
    var heard by mutableStateOf("")
    var reply by mutableStateOf("")

    /** Set by the activity: asks Android for the microphone permission. */
    var requestMic: (() -> Unit)? = null
    /** Set by the activity: asks Android for any one permission. */
    var requestPermission: ((String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var closeJob: Job? = null
    private var sr: SpeechRecognizer? = null
    lateinit var app: Context
        private set
    private var focus: AudioFocusRequest? = null

    fun init(ctx: Context) {
        if (!::app.isInitialized) app = ctx.applicationContext
    }

    /** Mic button: start listening, or interrupt whatever Otto is doing. */
    fun toggle() {
        when (state) {
            State.LISTENING -> { sr?.stopListening() }
            State.THINKING -> { job?.cancel(); finish() }
            State.SPEAKING -> { Tts.stop(); listen() }
            State.IDLE -> listen()
        }
    }

    fun close() {
        job?.cancel(); Tts.stop(); sr?.cancel(); finish(); open = false
    }

    private fun finish() {
        state = State.IDLE
        focus?.let { (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it) }
        focus = null
        closeJob?.cancel()
        // Spoken replies have already been heard by the time we get here, so the panel goes away quickly.
        // With the voice muted the reply has to be read, so it stays long enough for that.
        val linger = if (Prefs.voice) 2000L else 3000L + reply.length * 40L
        closeJob = scope.launch { delay(linger); if (state == State.IDLE) open = false }
        WakeWord.resume()
    }

    private fun duck() {
        if (focus != null) return
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener { } // its own listener, so this request is kept apart from the one for spoken directions
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build()
        (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).requestAudioFocus(f)
        focus = f
    }

    private var retried = false

    fun listen(isRetry: Boolean = false) {
        if (state == State.LISTENING) return // already listening: a second start would knock the first one over
        closeJob?.cancel()
        open = true
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reply = "I need microphone permission to hear you."; heard = ""
            requestMic?.invoke(); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            reply = "Speech recognition isn't available on this tablet."; return
        }
        retried = isRetry
        Tts.stop()
        WakeWord.pause()
        duck()
        // One recogniser for the app's lifetime; tearing it down and rebuilding it mid-request causes "busy" errors.
        val r = sr ?: SpeechRecognizer.createSpeechRecognizer(app).also { it.setRecognitionListener(listener); sr = it }
        r.cancel()
        heard = ""; reply = ""
        state = State.LISTENING
        scope.launch {
            delay(300) // let the wake-word listener fully let go of the microphone first
            if (state != State.LISTENING) return@launch
            r.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            )
        }
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (text.isEmpty()) { reply = "I didn't catch that."; finish() } else handle(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) heard = it }
        }

        override fun onError(error: Int) {
            if (state != State.LISTENING) return
            android.util.Log.w("Otto", "speech recogniser error $error (retried=$retried)")
            // Busy / client / audio errors are usually a hand-over glitch: rebuild the recogniser and try once more.
            if (!retried && error in listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_AUDIO)) {
                runCatching { sr?.destroy() }
                sr = null
                state = State.IDLE
                scope.launch { delay(600); listen(isRetry = true) }
                return
            }
            reply = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything. Say Hey Otto or tap the mic to try again."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection right now."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "I need microphone permission to hear you."
                else -> "The microphone didn't respond (code $error). Try again."
            }
            finish()
        }

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    /** An answer to the warning Otto is showing: open its details or hide it. Null when there is none or this is not one. */
    private fun alertAnswer(text: String): String? {
        if (Health.alert == null || Health.open || (Health.alertDemo && !Prefs.demo)) return null
        return when (Alerts.answer(text)) {
            Alerts.DETAILS -> { Health.alert = null; Ui.overlay = Overlay.VEHICLE; Ui.vehicleTab = VehicleTab.HISTORY; "Here are the details." }
            Alerts.DISMISS -> { Health.alert = null; "Okay, hidden." }
            else -> null
        }
    }

    /** Entry point for a recognised (or typed / injected) request. */
    fun handle(text: String) {
        closeJob?.cancel()
        open = true; heard = text; reply = ""
        state = State.THINKING
        job?.cancel()
        job = scope.launch {
            var brain = if (Gemini.enabled) "online" else "built-in"
            val raw = alertAnswer(text) ?: try {
                if (Gemini.enabled) Gemini.ask(text) else LocalBrain.reply(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No signal, quota used up, etc.: still do the car things locally.
                brain = "built-in, after the online one failed: ${e.message?.take(80)}"
                LocalBrain.reply(text)
            }
            // action results are written for the online brain; never show or speak their labels and notes as they are
            val answer = OttoSay.plain(raw)
            reply = answer
            // kept in the tablet's own log only, so an odd answer can be looked at afterwards
            android.util.Log.i("Otto", "heard \"$text\" ($brain brain); said \"${answer.take(300)}\"")
            // the natural online voice when it can be had quickly; otherwise the built-in one, straight away
            val after: () -> Unit = {
                scope.launch {
                    if (state == State.SPEAKING) { if (answer.trimEnd().endsWith("?")) listen() else finish() }
                }
            }
            val voice = Prefs.cloudVoiceName
            val heard = CloudVoice.usable(answer) && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val me = coroutineContext[kotlinx.coroutines.Job]
                CloudVoice.stream(answer, voice, { me?.isActive != false }) { scope.launch { if (state == State.THINKING) { state = State.SPEAKING; duck() } } }
            }
            if (heard) { if (state == State.THINKING) state = State.SPEAKING; after() }
            else { state = State.SPEAKING; duck(); Tts.speak(answer, after) }
        }
    }
}

/** Everything Otto can actually do. Each returns a short factual result for the brain to phrase. */
object OttoActions {
    private val ctx get() = Otto.app

    /** Tool list in Gemini's functionDeclarations format (also documents the action set). */
    val declarations: JSONArray by lazy {
        fun fn(name: String, desc: String, vararg params: Triple<String, String, String>, required: List<String> = params.map { it.first }) =
            JSONObject().put("name", name).put("description", desc).put(
                "parameters", JSONObject().put("type", "object")
                    .put("properties", JSONObject().apply { params.forEach { put(it.first, JSONObject().put("type", it.second).put("description", it.third)) } })
                    .put("required", JSONArray(required))
            )
        JSONArray().apply {
            put(fn("navigate_to", "Start turn-by-turn navigation to an address, business or place name. Picks the best match near the car.", Triple("destination", "string", "Address or place name as the driver said it"), Triple("tolls", "string", "Toll roads for this trip only: avoid, allow, or default. Use default unless the driver mentioned tolls in this request")))
            put(fn("find_nearby", "Search for places near the car (gas, food, coffee, parking, a store name...) and show them as numbered pins on the map. Returns the top results with distances.", Triple("query", "string", "What to look for")))
            put(fn("navigate_to_result", "Navigate to one of the numbered results from the last find_nearby.", Triple("number", "integer", "1-based result number"), Triple("tolls", "string", "Toll roads for this trip only: avoid, allow, or default. Use default unless the driver mentioned tolls in this request")))
            put(fn("route_tolls", "Plan the route that is under way again, avoiding or allowing toll roads for this trip only. Does not change the saved setting.", Triple("avoid", "boolean", "true to stay off toll roads, false to allow them")))
            put(fn("stop_navigation", "End the current route."))
            put(fn("save_favorite", "Keep the music that is playing now as a favorite on the audio page. Use when the driver says save this, keep this, or add this to favorites."))
            put(fn("restaurant_deals", "Look up current deals, coupons or specials at a restaurant by a live web search. Use whenever the driver asks about deals, coupons, specials or offers at a place to eat. Never answer about deals from memory. Say what it returns, including that it is from a web search and should be checked with the restaurant.", Triple("restaurant", "string", "The restaurant's name; leave empty for the place being navigated to"), required = emptyList()))
            put(fn("trip_cost", "Estimate of the fuel a drive will use and what it costs, from the car's fuel economy and the gas price the driver has set. With no miles given it is for the rest of the route under way. Repeat its figures as estimates. Toll charges are never known.", Triple("miles", "number", "Distance in miles; leave out to use the route under way"), required = emptyList()))
            put(fn("set_gas_price", "Save what a gallon of gas costs, for trip cost estimates. Use when the driver says what gas costs, e.g. \"gas is 2.89\".", Triple("dollars", "number", "Price per gallon in dollars"), Triple("grade", "string", "regular or premium, when the driver said which; otherwise leave out and the grade this vehicle is running is set"), required = listOf("dollars")))
            put(fn("set_fuel_grade", "Record which grade of gas is in this vehicle's tank, so trip costs use that grade's price. Use when the driver says they filled up with or are running regular or premium.", Triple("grade", "string", "regular or premium")))
            put(fn("fuel_stop", "Find the nearest gas station and start a route to it. Use for \"take me to gas\" or \"I need gas, go\". Station prices are not known, so never say one is cheaper."))
            put(fn("route_status", "Remaining distance, time, arrival time, traffic delay and the next turn for the current route."))
            put(fn("media_control", "Control whatever music or audio app is playing.", Triple("action", "string", "One of: play, pause, next, previous, volume_up, volume_down, thumbs_up, thumbs_down (rate the current song; Pandora and YouTube Music)")))
            put(fn("now_playing", "What track is playing right now."))
            put(fn("play_song", "Start music in a music app without leaving the dashboard: a specific song, artist, album, station or playlist the driver names, or just the app itself. Use this whenever they ask to play or hear something in particular, or to start or play Pandora, Amazon Music, YouTube Music or SiriusXM. Repeat the result it returns: it says what is actually playing.", Triple("query", "string", "What to play, e.g. \"Hotel California by the Eagles\", \"Khalid\", \"90s rock playlist\". Empty to just start the app playing"), Triple("app", "string", "One of: pandora, amazon music, youtube music. Empty unless the driver named an app"), required = emptyList()))
            put(fn("messenger_call", "Place a Facebook Messenger video call to someone on the driver's saved call list. Use for \"video call ...\", \"call ... on Messenger\", \"FaceTime ...\" style requests. Say only the returned sentence: the call starts by itself a few seconds later.", Triple("name", "string", "The person's name as the driver said it")))
            put(fn("cancel_call", "Cancel a Messenger call that Otto has announced but not yet placed. Use for \"cancel\", \"never mind\", \"don't call\" right after a call was announced."))
            put(fn("show_video", "Show a video in a window on the dashboard: a saved live channel (Fox 7 news) or a video found on YouTube. Use for \"show me ...\", \"watch ...\", \"put on ... news\" and \"play the ... video\". For the video of the song playing now (\"play the music video\", \"show the video for this song\") pass exactly \"video for this song\": the tool reads the song from the audio player itself. Not for music with no video asked for: that is play_song. Repeat what it returns.", Triple("query", "string", "What to show, as the driver said it, e.g. \"Fox 7 live news\" or \"All I Want for Christmas video\", or \"video for this song\" for what is playing")))
            put(fn("video_window", "Change the video window that is showing.", Triple("action", "string", "One of: full (full screen), small (back to the pop-up), close")))
            put(fn("open_app", "Open an installed app by name (Spotify, YouTube Music, Waze, Phone...).", Triple("name", "string", "App name")))
            put(fn("set_dashboard_style", "Switch the dashboard look.", Triple("style", "string", "One of: " + THEMES.joinToString(", ") { THEME_NAMES[it] })))
            put(fn("show_screen", "Show one of the app's screens.", Triple("screen", "string", "One of: map, vehicle, apps, settings, climate, audio")))
            put(fn("vehicle_status", "Live readings from the car (speed, rpm, coolant, fuel, battery, boost...) and the health check. Use for any question about the car's condition."))
            put(fn("vehicle_health", "Everything your records hold about this vehicle's health: live checks, stored codes from the last scan, findings from recent drives, typical charging, temperature, fuel trim and idle figures, misfire counts by cylinder for recent drives, transmission findings, and the work and remarks the driver has told you about. Use it for any question about how the vehicle has been doing, what might be wrong, whether a repair helped, or what to check next."))
            put(fn("owner_report", "Record something the driver tells you about the vehicle, and get back what your records show that bears on it. Use it whenever the driver says they repaired, replaced or serviced something (\"I changed the number 7 ignition coil\", \"new battery\", \"I did the oil\") or noticed something about it (a noise, a smell, a rough idle, a hard start, a vibration). Never just acknowledge such a statement without calling this.", Triple("kind", "string", "One of: " + ToldRules.KINDS.keys.joinToString(", ") + ". Use noticed for a symptom or remark, other_repair for work that fits no other"), Triple("part", "string", "The part or service in a few plain words, e.g. ignition coil; or what was noticed"), Triple("cylinder", "integer", "The cylinder number, only when the driver named one"), Triple("words", "string", "What the driver said, as said"), required = listOf("kind", "part", "words")))
            put(fn("query_recordings", "Look up anything in this vehicle's drive recordings: every reading below is saved once a second on every recorded drive. Gives the average, lowest, highest, first and last of each reading asked for over any span of time, with the number of drives, distance, engine time and estimated fuel for that span, as one total or split by day or by drive. Use it for any question about what the vehicle did or read in the past that you do not already have, and work the answer out yourself from what comes back: compare days, find when something changed, do the arithmetic. Ask again with a different span or split when you need to. Readings: " + Records.COLS.joinToString(", ") { it.key } + ". If something is not in this list it is not recorded; say so.", Triple("readings", "string", "Reading names from the list, separated by commas. Leave empty for only the drives, distance, time and fuel"), Triple("from", "string", "Start: today, yesterday, a weekday name, N days ago, or a date YYYY-MM-DD (with THH:MM for a time). A day means its start. Empty means 7 days ago"), Triple("to", "string", "End, same forms; a day means the end of that day. For one day give the same day as from. Empty means now"), Triple("only", "string", "Which readings count: " + Records.ONLY.joinToString(", ") + ". Use warmed_up for a normal running temperature"), Triple("split", "string", "none, day or drive"), required = listOf("readings")))
            put(fn("query_logs", "Read one of the logs this tablet keeps about the vehicle over a span of time: warnings (live warnings, shift flares and slips, and start-up findings with when each began and stopped), drive_summaries (one line of typical figures per drive), misfires (the engine computer's count per cylinder per drive), fill_ups, work_log (services, repairs and remarks the driver told you), codes (the last full scan).", Triple("log", "string", "One of: " + OttoRecords.LOGS.joinToString(", ")), Triple("from", "string", "Start, as in query_recordings. Empty means 60 days ago"), Triple("to", "string", "End, as in query_recordings. Empty means now"), required = listOf("log")))
            put(fn("scan_trouble_codes", "Ask the engine computer for stored trouble codes and what they mean."))
            put(fn("trip_status", "Trip computer: distance, time, average speed, fuel economy."))
            put(fn("reset_trip", "Zero the trip computer."))
            put(fn("weekly_summary", "What the last seven days of recorded driving add up to for this vehicle: drives, distance, engine time, fuel used and its estimated cost, fill-ups and warnings, with the week before for comparison. Fuel and cost are estimates; say so."))
            put(fn("set_setting", "Turn an app setting on or off.", Triple("setting", "string", "One of: avoid_tolls (plan routes that stay off toll roads; applies to the next route), live_traffic, dark_map, voice_guidance, imperial_units, navigation_3d (tilted 3D map view while navigating), offer_deals (ask whether to look up deals when a route to a restaurant starts)"), Triple("on", "boolean", "true to turn on")))
            put(fn("speed_limit", "The posted speed limit and street name for the road the car is on, plus the current speed."))
            put(fn("time_and_weather", "Current time, date, weather and town."))
        }
    }

    suspend fun run(name: String, a: JSONObject): String = when (name) {
        "navigate_to" -> navigateTo(a.optString("destination"), tolls(a))
        "route_tolls" -> routeTolls(a.optBoolean("avoid", true))
        "find_nearby" -> findNearby(a.optString("query"))
        "navigate_to_result" -> {
            val p = Nav.results.getOrNull(a.optInt("number", 1) - 1)
            if (p == null) "There is no result with that number." else startRoute(p, tolls(a))
        }
        "stop_navigation" -> if (Nav.route == null) "No route was active." else { Nav.stop(); "Navigation ended." }
        "route_status" -> routeStatus()
        "media_control" -> media(a.optString("action"))
        "now_playing" -> Media.title?.let { "Playing ${it}${Media.artist?.let { ar -> " by $ar" } ?: ""}${if (Media.playing) "" else " (paused)"}." } ?: "Nothing is playing."
        "play_song" -> playSong(a.optString("query"), a.optString("app"))
        "open_app" -> openApp(a.optString("name"))
        "messenger_call" -> Calls.request(a.optString("name"))
        "cancel_call" -> Calls.cancel()
        "show_video" -> Video.show(a.optString("query"))
        "save_favorite" -> Favorites.saveCurrent()
        "video_window" -> Video.window(a.optString("action"))
        "set_dashboard_style" -> {
            val i = THEMES.firstOrNull { THEME_NAMES[it].equals(a.optString("style").trim(), ignoreCase = true) } ?: -1
            if (i < 0) "Unknown style. Available: ${THEMES.joinToString(", ") { THEME_NAMES[it] }}." else { Prefs.theme = i; Prefs.save(); Ui.overlay = Overlay.NONE; "Dashboard style is now ${THEME_NAMES[i]}." }
        }
        "show_screen" -> when (a.optString("screen").lowercase()) {
            "vehicle" -> { Ui.overlay = Overlay.VEHICLE; "Showing the vehicle screen." }
            "climate" -> { Ui.overlay = Overlay.CLIMATE; "Showing climate." }
            "audio", "music" -> { Ui.overlay = Overlay.AUDIO; "Showing audio." }
            "apps" -> { Ui.overlay = Overlay.APPS; "Showing apps." }
            "settings" -> { Ui.overlay = Overlay.SETTINGS; "Showing settings." }
            else -> { Ui.overlay = Overlay.NONE; "Showing the map." }
        }
        "restaurant_deals" -> Deals.find(a.optString("restaurant"))
        "trip_cost" -> tripCost(a.optDouble("miles", 0.0))
        "set_gas_price" -> setGasPrice(a.optDouble("dollars", 0.0), a.optString("grade"))
        "set_fuel_grade" -> a.optString("grade").lowercase().let { g ->
            if (!g.startsWith("prem") && !g.startsWith("reg")) "Say regular or premium."
            else { Fuel.setGrade(g.startsWith("prem")); "The ${Cars.current.name} is set to be running ${Fuel.grade()}." + (if (Fuel.price() > 0f) " Trip costs use ${Fuel.money(Fuel.price().toDouble())} a gallon." else " No price is set for ${Fuel.grade()} yet.") }
        }
        "fuel_stop" -> fuelStop()
        "vehicle_status" -> vehicleStatus()
        "scan_trouble_codes" -> scanCodes()
        "vehicle_health" -> OttoHealth.record()
        "query_recordings" -> OttoRecords.recordings(a.optString("readings"), a.optString("from"), a.optString("to"), a.optString("only"), a.optString("split"))
        "query_logs" -> OttoRecords.logs(a.optString("log"), a.optString("from"), a.optString("to"))
        "owner_report" -> OttoHealth.told(a.optString("kind"), a.optString("part"), a.optInt("cylinder", 0).takeIf { it > 0 }, a.optString("words"))
        "trip_status" -> tripStatus()
        "reset_trip" -> { Obd.resetTrip(); "Trip computer reset." }
        "weekly_summary" -> weeklySummary()
        "set_setting" -> setSetting(a.optString("setting"), a.optBoolean("on", true))
        "speed_limit" -> speedLimit()
        "time_and_weather" -> timeAndWeather()
        else -> "Unknown action $name."
    }

    private fun tolls(a: JSONObject): Boolean? = when (a.optString("tolls").lowercase()) { "avoid" -> true; "allow" -> false; else -> null }

    private suspend fun routeTolls(avoid: Boolean): String {
        val old = Nav.route ?: return "No route is active."
        Nav.tripTolls = avoid
        Nav.navigateTo(old.dest, reroute = true, announce = false)
        var waited = 0
        delay(150)
        while (Nav.busy && waited < 10000) { delay(150); waited += 150 }
        val r = Nav.route
        if (r == null || r === old) return "A new route couldn't be planned just now; the earlier route is still showing."
        return "Route planned again ${if (avoid) "avoiding" else "allowing"} toll roads, for this trip. ${tripText(r)} ${tollText(r)}".trim()
    }

    /** Distance and time written out in full with their labels, so the two numbers cannot be swapped when read back. */
    private fun tripText(r: Route): String {
        val d = if (Prefs.imperial) (r.distM / 1609.344).let { if (it < 10) String.format(Locale.US, "%.1f miles", it) else "${it.roundToInt()} miles" }
        else (r.distM / 1000).let { if (it < 10) String.format(Locale.US, "%.1f kilometres", it) else "${it.roundToInt()} kilometres" }
        val min = (r.durS / 60).roundToInt().coerceAtLeast(1)
        val t = if (min < 60) "$min minutes" else "${min / 60} hours ${min % 60} minutes"
        return "DISTANCE = $d. DRIVING TIME = $t. (When telling the driver, keep each number with its own unit: $d is the distance, $t is the time.)"
    }

    private fun tollText(r: Route) = when {
        Nav.avoidTolls -> Nav.tollNote(r).ifBlank { "No toll roads on it." }
        (r.tollM ?: 0.0) > 50 -> "It uses a toll road."
        else -> ""
    }

    private suspend fun navigateTo(dest: String, tolls: Boolean? = null): String {
        if (dest.isBlank()) return "No destination given."
        if (Gps.loc == null) return "There is no GPS fix yet, so a route can't be planned."
        val me = Gps.loc
        // a named business means the closest one of that name; anything else is the search's best match
        val p = try { withContext(Dispatchers.IO) { (me?.let { l -> runCatching { Nav.nearestNamed(dest, Nav.searchNear(dest, l), l.latitude, l.longitude) }.getOrNull() }) ?: Nav.search(dest, me).firstOrNull() } } catch (e: Exception) { return "The place search failed; there may be no connection." }
            ?: return "No place found for \"$dest\"."
        return startRoute(p, tolls)
    }

    private suspend fun startRoute(p: Place, tolls: Boolean? = null): String {
        Ui.overlay = Overlay.NONE
        Nav.navigateTo(p, announce = false, tolls = tolls) // Otto's own reply is the one confirmation
        var waited = 0
        while (Nav.busy && waited < 10000) { delay(150); waited += 150 }
        val r = Nav.route ?: return Nav.error ?: "A route couldn't be planned."
        val delayTxt = if (r.delayS >= 120) " The driving time includes ${(r.delayS / 60).roundToInt()} minutes of traffic delay." else ""
        val tolls = tollText(r)
        val fuel = Fuel.cost(r.distM, Fuel.mpgNow().first, Fuel.price())?.let { " Gas for it is about ${Fuel.money(it)} (an estimate)." } ?: ""
        val short = Cars.rangeKm()?.takeIf { Obd.live && it < r.distM / 1000 * 1.1 }?.let { " WARNING: the fuel left is estimated at about ${Fmt.dist(it * 1000)} of range, which may not cover this trip. Tell the driver." } ?: ""
        return "Route started to ${p.name}${if (p.detail.isNotBlank()) " (${p.detail})" else ""}. ${tripText(r)}$delayTxt $tolls$fuel$short".trim() + Deals.offer(p)
    }

    private fun tripCost(miles: Double): String {
        if (miles > 0) return Fuel.costText(miles * 1609.344, null)
        val r = Nav.route ?: return "No route is under way. Start one, or ask about a distance in miles."
        return "For the ${Fmt.dist(Nav.remainingM)} left to ${r.dest.name}: " + Fuel.costText(Nav.remainingM, r.tollM)
    }

    private fun setGasPrice(d: Double, grade: String): String {
        if (d < 0.5 || d > 15) return "That does not sound like a price for a gallon of gas, so nothing was changed."
        val g = grade.lowercase().trim()
        val premium = if (g.startsWith("prem")) true else if (g.startsWith("reg") || g.startsWith("unlead")) false else Fuel.premiumNow()
        val v = (Math.round(d * 100) / 100.0).toFloat()
        if (premium) Prefs.gasPremium = v else Prefs.gasPrice = v
        Prefs.save()
        val used = if (premium == Fuel.premiumNow()) "" else " The ${Cars.current.name} is set to be running ${Fuel.grade()}, so its trip costs do not use this price."
        return "${if (premium) "Premium" else "Regular"} gas set to ${Fuel.money(v.toDouble())} a gallon.$used" + (Nav.route?.takeIf { used.isEmpty() }?.let { " " + Fuel.costText(Nav.remainingM, it.tollM) } ?: "")
    }

    private suspend fun fuelStop(): String {
        if (Gps.loc == null) return "There is no GPS fix yet, so stations can't be looked up."
        Ui.overlay = Overlay.NONE
        val list = try { Nav.findNearby("gas station") } catch (e: Exception) { return "The search failed; there may be no connection." }
        val p = list.firstOrNull() ?: return "No gas station was found nearby."
        return "Nearest gas station by straight-line distance; prices are not known. " + startRoute(p)
    }

    private suspend fun findNearby(q: String): String {
        if (q.isBlank()) return "Nothing to search for."
        Ui.overlay = Overlay.NONE
        val list = try { Nav.findNearby(q) } catch (e: Exception) { return "The search failed; there may be no connection." }
        if (list.isEmpty()) return "Nothing found nearby for \"$q\"."
        val me = Gps.loc
        val top = list.take(5).mapIndexed { i, p ->
            val d = me?.let { ", " + Fmt.dist(haversine(it.latitude, it.longitude, p.lat, p.lon)) } ?: ""
            "${i + 1}. ${p.name}$d"
        }
        return "${list.size} results are shown on the map as numbered pins. Closest matches: ${top.joinToString("; ")}."
    }

    private fun routeStatus(): String {
        val r = Nav.route ?: return "No route is active."
        val eta = DateFormat.getTimeFormat(ctx).format(Date(System.currentTimeMillis() + (Nav.remainingS * 1000).toLong()))
        val next = Nav.nextStep?.let { " Next: in ${Fmt.dist(Nav.nextDistM)}, ${it.text}." } ?: ""
        val traffic = if (r.liveTraffic) (if (r.delayS >= 60) " Traffic adds ${Fmt.duration(r.delayS)}." else " No traffic delays.") else ""
        return "Heading to ${r.dest.name}: ${Fmt.dist(Nav.remainingM)} and ${Fmt.duration(Nav.remainingS)} left, arriving around $eta.$traffic$next"
    }

    private fun media(action: String): String {
        when (action.lowercase()) {
            "play" -> Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "next" -> Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous" -> Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "volume_up" -> repeat(3) { Media.volume(ctx, true) }
            "volume_down" -> repeat(3) { Media.volume(ctx, false) }
            "thumbs_up", "thumbs_down" -> {
                if (!Media.canThumb) return "The current player doesn't offer thumbs up or down."
                Media.thumb(action.lowercase() == "thumbs_up")
                return if (action.lowercase() == "thumbs_up") "Thumbs up sent." else "Thumbs down sent."
            }
            else -> return "Unknown media action."
        }
        return "Done: $action."
    }

    /** Starts music in the app that was named, or for a named song with no app, in YouTube Music. */
    private suspend fun playSong(query: String, app: String): String {
        val (rest, inQuery) = Music.split(query)
        val a = Music.named(app) ?: inQuery
        val q = if (inQuery != null) rest else query.trim()
        if (a == null && q.isEmpty()) return "No song or music app named."
        return Music.play(a ?: Music.APPS.first { it.pkg == PlayHelper.YTM }, q)
    }

    /** Opens YouTube Music on a search and presses Play there, then brings the dashboard back. The fallback when it will not start from behind. */
    fun playOnYouTubeMusic(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "No song named."
        val i = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage("com.google.android.apps.youtube.music")
            .putExtra(android.app.SearchManager.QUERY, q)
            .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // YouTube Music will not start playback for an outside app (its play-from-search hook fails, tested),
        // so this opens it on the search with the best match on top; the dashboard returns once a song starts.
        return try {
            val handsFree = PlayHelper.enabled(ctx)
            if (handsFree) PlayHelper.arm()
            ctx.startActivity(i)
            Media.returnWhenPlaying(PlayHelper.YTM, 30000)
            if (handsFree) "Playing $q on YouTube Music." else "I found $q on YouTube Music. Tap Play."
        } catch (e: Exception) {
            "I could not start YouTube Music. Is it installed and signed in?"
        }
    }

    private fun openApp(name: String): String {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return "No app name given."
        val apps = Apps.all
        val hit = apps.firstOrNull { it.label.lowercase() == n }
            ?: apps.firstOrNull { it.label.lowercase().startsWith(n) }
            ?: apps.firstOrNull { it.label.lowercase().contains(n) || n.contains(it.label.lowercase()) }
            ?: apps.firstOrNull { a -> n.split(' ').filter { it.length > 2 }.any { a.label.lowercase().contains(it) } }
            ?: return "No installed app matches \"$name\"."
        Apps.launch(ctx, hit.pkg)
        return "Opening ${hit.label}."
    }

    fun vehicleStatus(): String {
        val d = Obd.data
        val gps = Gps.loc?.takeIf { it.hasSpeed() }?.speed?.times(3.6f)
        if (!Obd.live) return "Not connected to the car's computer (${Obd.statusText})." + (gps?.let { " GPS speed is ${Fmt.speed(it)} ${Fmt.speedUnit}." } ?: "")
        val parts = listOfNotNull(
            d.speedKmh?.let { "speed ${Fmt.speed(it)} ${Fmt.speedUnit}" },
            d.rpm?.let { "engine ${it.roundToInt()} rpm" },
            d.coolantC?.let { "coolant ${Fmt.temp(it)}${Fmt.tempUnit}" },
            d.oilC?.let { "oil ${Fmt.temp(it)}${Fmt.tempUnit}" },
            d.fuelPct?.let { "fuel ${it.roundToInt()} percent" },
            Cars.rangeKm()?.let { "roughly ${Fmt.tripDist(it).substringBefore('.')} ${if (Prefs.imperial) "miles" else "kilometers"} of range" },
            d.voltage?.let { String.format(Locale.US, "battery %.1f volts", it) },
            d.loadPct?.let { "engine load ${it.roundToInt()} percent" },
            d.boostPsi?.takeIf { Prefs.turbo }?.let { if (it >= 0) String.format(Locale.US, "boost %.1f psi", it) else String.format(Locale.US, "manifold vacuum %.1f psi", -it) },
        )
        val (v, _) = vitals(d)
        val fault = if (d.milOn || d.dtcCount > 0) " Check-engine light is ${if (d.milOn) "on" else "off"} with ${d.dtcCount} stored code(s)." else " No fault codes reported."
        val demo = if (Obd.status == ObdStatus.DEMO) " (Demo mode: these are simulated values.)" else ""
        return "${Obd.vehicleName ?: "Vehicle"}: ${parts.joinToString(", ")}. Overall: $v.$fault$demo" + (OttoHealth.following()?.let { " $it." } ?: "")
    }

    private suspend fun scanCodes(): String {
        if (!Obd.live) return "Not connected to the car, so codes can't be read."
        Ui.overlay = Overlay.VEHICLE; Ui.vehicleTab = VehicleTab.FAULTS
        Obd.readDtcs()
        var waited = 0
        while (Obd.dtcBusy && waited < 9000) { delay(150); waited += 150 }
        val codes = Obd.dtcs ?: return "The scan didn't finish."
        if (codes.isEmpty()) return "No stored trouble codes."
        return "${codes.size} stored code(s): " + codes.joinToString("; ") { "$it: ${dtcMeaning(it)}" } + ". Shown on the vehicle screen."
    }

    private suspend fun weeklySummary(): String {
        val now = System.currentTimeMillis()
        val car = if (Prefs.demo) "demo" else Cars.current.id
        val drives = withContext(Dispatchers.IO) {
            DriveLog.files(car, now - 2 * Week.DAYS_MS - 86_400_000L).mapNotNull { f -> runCatching { f.useLines { Week.drive(it) } }.getOrNull() }
        }
        val w = Week.total(drives, now - Week.DAYS_MS, now + 1)
        val before = Week.total(drives, now - 2 * Week.DAYS_MS, now - Week.DAYS_MS)
        val who = if (Prefs.demo) "demo data" else "the ${Cars.current.name}"
        if (w.drives == 0) return "No drives were recorded in the last seven days for $who." + (if (before.drives > 0) " The seven days before had ${before.drives} drives and ${Fmt.tripDist(before.km)}." else "")
        val fuel = w.mpg?.let { m ->
            val cost = if (Fuel.price() > 0f) ", about ${Fuel.money(w.gallons * Fuel.price())} at ${Fuel.money(Fuel.price().toDouble())} a gallon for ${Fuel.grade()}" else ""
            String.format(Locale.US, " FUEL (estimated from air flow) = about %.1f gallons, %.1f mpg%s.", w.gallons, m, cost)
        } ?: ""
        val fills = Health.shownFills().filter { it.at >= now - Week.DAYS_MS }
        val fillTxt = if (fills.isEmpty()) "" else String.format(Locale.US, " %d fill-up%s, about %.0f gallons.", fills.size, if (fills.size > 1) "s" else "", fills.sumOf { it.gal.toDouble() })
        val warns = Health.shownEvents().filter { it.at >= now - Week.DAYS_MS && it.kind == "warn" }.map { it.title }.distinct()
        val warnTxt = if (warns.isEmpty()) " No warnings." else " WARNINGS: ${warns.joinToString("; ")}."
        val beforeTxt = if (before.drives > 0) " The seven days before: ${before.drives} drives, ${Fmt.tripDist(before.km)}." else ""
        return "LAST SEVEN DAYS in $who: ${w.drives} drive${if (w.drives > 1) "s" else ""}, DISTANCE = ${Fmt.tripDist(w.km)}, ENGINE TIME = ${Fmt.duration(w.runS)} of which ${Fmt.duration(w.idleS)} stopped.$fuel$fillTxt$warnTxt$beforeTxt Drives under two minutes are not recorded."
    }

    private fun tripStatus(): String {
        if (!VehicleRules.tripMoved(Obd.tripKm)) return "The trip has not moved since it was last reset."
        val hours = ((System.currentTimeMillis() - Obd.tripStart).coerceAtLeast(1000) / 3_600_000.0)
        val econ = Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { ", $it ${Fmt.economyUnit}" } ?: ""
        return "Trip: ${Fmt.tripDist(Obd.tripKm)} in ${Fmt.duration(hours * 3600)}, averaging ${Fmt.speed((Obd.tripKm / hours).toFloat())} ${Fmt.speedUnit}$econ."
    }

    private fun setSetting(name: String, on: Boolean): String {
        when (name.lowercase()) {
            "avoid_tolls" -> Prefs.avoidTolls = on
            "live_traffic" -> Prefs.traffic = on
            "dark_map" -> Prefs.darkMap = on
            "voice_guidance" -> Prefs.voice = on
            "imperial_units" -> Prefs.imperial = on
            "navigation_3d" -> Prefs.nav3d = on
            "offer_deals" -> Prefs.dealsAsk = on
            else -> return "Unknown setting."
        }
        Prefs.save()
        return "${name.replace('_', ' ')} turned ${if (on) "on" else "off"}."
    }

    fun speedLimit(): String {
        val lim = SpeedLimit.kmh ?: return "The speed limit for this road isn't known right now."
        val here = SpeedLimit.street?.let { " on $it" } ?: ""
        val now = currentSpeed().first?.let { " You're doing ${Fmt.speed(it)}." } ?: ""
        return "The limit$here is ${Fmt.speed(lim)} ${Fmt.speedUnit}.$now"
    }

    fun timeAndWeather(): String {
        val now = System.currentTimeMillis()
        val time = DateFormat.getTimeFormat(ctx).format(Date(now)) + ", " + DateFormat.format("EEEE, MMMM d", now)
        val wx = Weather.tempC?.let { "${Fmt.temp(it)}${Fmt.tempUnit}${if (Weather.text.isNotBlank()) ", ${Weather.text.lowercase()}" else ""}" }
        return "It is $time." + (wx?.let { " Weather: $it" + (Weather.place?.let { p -> " in $p" } ?: "") + "." } ?: "")
    }
}

/** Keyword-based understanding: covers the car commands with no account and no connection to an AI service. */
object LocalBrain {
    private fun arg(k: String, v: Any) = JSONObject().put(k, v)
    private val NONE = JSONObject()

    /** Runs the search (pins go on the map) and says the nearest few, closest first. */
    private suspend fun nearbySpoken(q: String): String {
        val out = OttoActions.run("find_nearby", arg("query", q))
        val list = Nav.results
        if (list.isEmpty()) return out
        val me = Gps.loc ?: return "I found ${list.size} and put them on the map."
        val near = list.mapIndexed { i, p -> Triple(i + 1, p, haversine(me.latitude, me.longitude, p.lat, p.lon)) }.sortedBy { it.third }.take(3)
        return "I found ${list.size}. The closest are " + near.joinToString(", ") { "${it.second.name}, ${Fmt.spokenDist(it.third)}, number ${it.first}" } + ". Say go to number, and which one."
    }

    private fun carSpoken(): String {
        if (!Obd.live) return OttoActions.vehicleStatus()
        val d = Obd.data
        val (v, _) = vitals(d)
        val bits = listOfNotNull(
            d.coolantC?.let { "coolant ${Fmt.temp(it)} degrees" }, d.fuelPct?.let { "${it.roundToInt()} percent fuel" },
            d.voltage?.let { String.format(Locale.US, "battery %.1f volts", it) },
        )
        val head = if (v == "Vitals OK") "Everything looks good" else if (d.dtcCount > 0) "$v, with ${d.dtcCount} stored code${if (d.dtcCount > 1) "s" else ""}" else v
        return "$head. " + bits.joinToString(", ").replaceFirstChar { it.uppercase() } + "." + if (Obd.status == ObdStatus.DEMO) " That's demo data." else ""
    }

    suspend fun reply(raw: String): String {
        val t = raw.lowercase().trim().removePrefix("hey otto").removePrefix("otto").trim(' ', ',', '.')
        fun has(vararg w: String) = w.any { t.contains(it) }
        fun after(vararg w: String): String? = w.firstNotNullOfOrNull { k -> t.indexOf(k).takeIf { it >= 0 }?.let { t.substring(it + k.length).trim(' ', '.', '?') } }?.takeIf { it.isNotBlank() }

        Deals.answer(t)?.let { return it }

        // work the owner says was done on the vehicle is health information, not small talk
        ToldRules.parse(t)?.let { w -> return OttoActions.run("owner_report", JSONObject().put("kind", ToldRules.KINDS.entries.first { it.value == w.key }.key).put("part", w.part).put("cylinder", w.cylinder ?: 0).put("words", raw)) }

        // Messenger calls: a call that has been announced can be stopped, and a new one asked for
        if (Calls.pending != null && has("cancel", "never mind", "nevermind", "stop", "don't call", "do not call")) return OttoActions.run("cancel_call", NONE)
        CallRules.wanted(t)?.let { return OttoActions.run("messenger_call", arg("name", it)) }

        // the video window
        if (Video.now != null) {
            if (has("full screen", "fullscreen", "make it big")) return OttoActions.run("video_window", arg("action", "full"))
            if (has("make it small", "small window", "pop up", "shrink")) return OttoActions.run("video_window", arg("action", "small"))
            if (has("close the video", "close video", "stop the video", "turn off the video", "close it")) return OttoActions.run("video_window", arg("action", "close"))
        }
        if (VideoRules.channel(t, Prefs.channels) != null || (has(" video") && has("play", "show", "watch")) || t.startsWith("watch ")) return OttoActions.run("show_video", arg("query", t))
        Deals.asked(t)?.let { return OttoActions.run("restaurant_deals", arg("restaurant", it)) }

        // fuel
        Fuel.saidPrice(t)?.let { return OttoActions.run("set_gas_price", JSONObject().put("dollars", it.toDouble()).put("grade", if (Fuel.saidPremium(t)) "premium" else if (has("regular", "unleaded")) "regular" else "")) }
        Regex("(?:running|using|filled (?:up )?with|put in|on) (regular|premium)").find(t)?.let { return OttoActions.run("set_fuel_grade", arg("grade", it.groupValues[1])) }
        if (has("take me to gas", "take me to a gas", "take me to the nearest gas", "take me to the closest gas", "go to the nearest gas", "go to the closest gas", "navigate to gas", "navigate to the nearest gas", "navigate to a gas")) return OttoActions.run("fuel_stop", NONE)
        if (has("trip cost", "cost of this trip", "cost of the trip", "this trip cost", "the trip cost", "cost to get there", "fuel cost", "gas cost", "how much gas will", "how much fuel will")) return OttoActions.run("trip_cost", NONE)

        // navigation
        if (has("stop navigation", "cancel navigation", "end navigation", "cancel route", "end route", "stop route", "stop the route", "cancel the route"))
            return OttoActions.run("stop_navigation", NONE)
        after("navigate to ", "take me to ", "directions to ", "drive to ", "route to ", "go to ")?.let { return OttoActions.run("navigate_to", arg("destination", it)) }
        Regex("(?:go to|take me to|navigate to)?\\s*(?:number|result|option)\\s+(\\d+|one|two|three|four|five)").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: listOf("one", "two", "three", "four", "five").indexOf(m.groupValues[1]) + 1
            return OttoActions.run("navigate_to_result", arg("number", n))
        }
        if (has("how long", "eta", "when will we", "when do we", "how far", "arrive", "next turn")) return OttoActions.run("route_status", NONE)
        after("find the nearest ", "find the closest ", "find a ", "find an ", "find me a ", "find me ", "find ", "where's the nearest ", "where is the nearest ", "nearest ", "closest ", "search for ", "look for ", "show me nearby ")
            ?.let { return nearbySpoken(it.removeSuffix(" nearby").removeSuffix(" near me").removeSuffix(" around here")) }
        if (has("i'm hungry", "i am hungry", "hungry")) return nearbySpoken("restaurant")
        if (has("need gas", "need fuel", "gas station")) return nearbySpoken("gas station")

        // media
        if (has("what's playing", "what is playing", "what song")) return OttoActions.run("now_playing", NONE)
        if (has("thumbs up", "thumb up", "like this", "love this song")) return OttoActions.run("media_control", arg("action", "thumbs_up"))
        if (has("thumbs down", "thumb down", "dislike", "hate this song")) return OttoActions.run("media_control", arg("action", "thumbs_down"))
        if (has("next song", "next track", "skip")) return OttoActions.run("media_control", arg("action", "next")).let { "Skipping." }
        if (has("previous", "last song", "go back a song")) return OttoActions.run("media_control", arg("action", "previous")).let { "Going back." }
        if (has("volume up", "louder", "turn it up")) return OttoActions.run("media_control", arg("action", "volume_up")).let { "Volume up." }
        if (has("volume down", "quieter", "turn it down")) return OttoActions.run("media_control", arg("action", "volume_down")).let { "Volume down." }
        if (has("pause", "stop the music", "stop music")) return OttoActions.run("media_control", arg("action", "pause")).let { "Paused." }
        if (t.startsWith("play ") && !has("play music", "play the music")) after("play ")?.let { return OttoActions.run("play_song", arg("query", it)) }
        if (has("play music", "resume", "play the music") || t == "play") return OttoActions.run("media_control", arg("action", "play")).let { "Playing." }

        // screens, styles, apps
        THEMES.map { THEME_NAMES[it] }.firstOrNull { has("${it.lowercase()} style", "${it.lowercase()} theme", "${it.lowercase()} layout", "${it.lowercase()} mode", "switch to ${it.lowercase()}") }
            ?.let { return OttoActions.run("set_dashboard_style", arg("style", it)) }
        if (has("show the map", "show map", "back to the map", "go home", "close that")) return OttoActions.run("show_screen", arg("screen", "map"))
        if (has("save this", "save that", "keep this", "add this to favorites", "add to favorites", "favorite this")) return OttoActions.run("save_favorite", arg("x", ""))
        if (has("show climate", "show the climate", "climate page", "climate screen")) return OttoActions.run("show_screen", arg("screen", "climate"))
        if (has("show audio", "show the audio", "audio page", "audio screen", "music page", "music screen")) return OttoActions.run("show_screen", arg("screen", "audio"))
        if (has("show settings", "open settings")) return OttoActions.run("show_screen", arg("screen", "settings"))
        if (has("show apps", "show my apps", "app drawer")) return OttoActions.run("show_screen", arg("screen", "apps"))
        if (has("trouble code", "fault code", "check engine", "scan", "diagnos")) return OttoActions.run("scan_trouble_codes", NONE)
        if (has("show vehicle", "vehicle screen", "show the car", "vehicle page")) return OttoActions.run("show_screen", arg("screen", "vehicle"))
        after("start ", "open ", "launch ")?.let { said -> Music.split(said).let { (rest, a) -> if (a != null && rest.isEmpty() && !t.startsWith("open ")) return OttoActions.run("play_song", arg("app", a.name)) } }
        after("open ", "launch ", "start ")?.let { return OttoActions.run("open_app", arg("name", it)) }

        // settings
        if (has("toll")) return OttoActions.run("set_setting", JSONObject().put("setting", "avoid_tolls").put("on", !has("allow", "use toll", "off", "disable", "stop avoiding")))
        if (has("traffic")) return OttoActions.run("set_setting", JSONObject().put("setting", "live_traffic").put("on", !has("off", "hide", "disable")))
        if (has("light map", "day mode")) return OttoActions.run("set_setting", JSONObject().put("setting", "dark_map").put("on", false))
        if (has("dark map", "night mode")) return OttoActions.run("set_setting", JSONObject().put("setting", "dark_map").put("on", true))

        // vehicle and trip
        if (has("weekly summary", "this week", "last week", "past week", "last seven days", "my week", "the week")) return OttoActions.run("weekly_summary", NONE)
        if (has("reset trip", "reset the trip")) return OttoActions.run("reset_trip", NONE)
        if (has("trip", "mileage", "mpg", "economy")) return OttoActions.run("trip_status", NONE)
        val d = Obd.data
        if (Obd.live) {
            if (has("fuel", "gas left", "how much gas")) d.fuelPct?.let { return "You have ${it.roundToInt()} percent fuel." }
            if (has("coolant", "engine temp", "running hot", "overheat")) d.coolantC?.let { return "Coolant is at ${Fmt.temp(it)} degrees." }
            if (has("battery", "voltage", "alternator")) d.voltage?.let { return String.format(Locale.US, "Battery is at %.1f volts.", it) }
            if (has("rpm", "revs")) d.rpm?.let { return "Engine is at ${it.roundToInt()} rpm." }
            if (has("boost", "turbo")) d.boostPsi?.let { return if (it >= 0) String.format(Locale.US, "Boost is %.1f psi.", it) else String.format(Locale.US, "No boost right now; %.1f psi of vacuum.", -it) }
        }
        if (has("speed limit", "the limit")) return OttoActions.speedLimit()
        if (has("how fast", "my speed", "speed")) currentSpeed().first?.let { return "You're doing ${Fmt.speed(it)} ${Fmt.speedUnit}." }
        if (has("how's the car", "how is the car", "hows the car", "car doing", "vehicle status", "car status", "health", "everything ok", "any problems")) return carSpoken()

        // general
        if (has("time", "date", "weather", "temperature outside", "what day")) return OttoActions.timeAndWeather()
        if (has("what can you do", "help")) return "I can navigate, find places like gas or food, control your music, open apps, change the dashboard style, and tell you how the car is doing."
        if (has("thank")) return "Any time."
        return if (Gemini.enabled) "I couldn't reach my online brain just now, and I don't have a built-in answer for that."
        else "I can handle navigation, places, music, apps, dashboard styles and vehicle checks. Open questions need a Gemini key added to the app."
    }
}

/**
 * Otto's replies in one of Google's natural online voices. Only the reply text is sent. Turn directions and
 * warnings never come through here: they use the built-in voice, which needs no connection.
 */
object CloudVoice {
    private const val MODEL = "gemini-3.8-flash-lite-tts"
    /** Voice names with Google's own one-word description. These are the ones understood to be women's voices. */
    val VOICES = listOf("Sulafat" to "Warm", "Vindemiatrix" to "Gentle", "Achernar" to "Soft", "Aoede" to "Breezy", "Kore" to "Firm", "Leda" to "Youthful")
    private const val RATE = 24000

    var status by mutableStateOf<String?>(null)
    /** The online voice is talking (or about to): the built-in voice holds its lines until it is done. */
    @Volatile var playing = false
        private set
    @Volatile private var benchedUntil = 0L
    @Volatile private var track: android.media.AudioTrack? = null
    @Volatile private var gen = 0
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)

    /** Worth trying: switched on, a key present, a reply short enough to come back quickly, and no failure in the last minute. */
    fun usable(text: String) = Prefs.cloudVoice && Gemini.enabled && text.length in 1..400 && SystemClock.elapsedRealtime() >= benchedUntil

    /** Whether these samples read more smoothly with the bytes the other way round (speech never jumps wildly from one sample to the next). */
    private fun swapped(b: ByteArray): Boolean {
        var le = 0L; var be = 0L; var pl = 0; var pb = 0
        var i = 0
        while (i + 1 < b.size && i < 8000) {
            val l = (b[i].toInt() and 0xFF or (b[i + 1].toInt() shl 8)).toShort().toInt()
            val g = (b[i + 1].toInt() and 0xFF or (b[i].toInt() shl 8)).toShort().toInt()
            if (i > 0) { le += kotlin.math.abs(l - pl); be += kotlin.math.abs(g - pb) }
            pl = l; pb = g; i += 2
        }
        return be < le
    }

    /**
     * Speaks [text], playing the sound as it arrives so the wait is only for the first fifth of a second of it.
     * Blocking, off the main thread: returns once it has been heard. False means nothing was played, and the
     * built-in voice should say it instead. [alive] going false, or [stop], cuts it short.
     */
    fun stream(text: String, voice: String, alive: () -> Boolean, onStart: () -> Unit): Boolean {
        val t0 = SystemClock.elapsedRealtime()
        stop()
        val my = ++gen
        val c = URL("https://generativelanguage.googleapis.com/v1beta/interactions").openConnection() as HttpURLConnection
        var t: android.media.AudioTrack? = null
        var wrote = 0L
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 4000; c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", Keys.gemini)
            val body = JSONObject()
                .put("model", MODEL)
                .put("stream", true)
                .put("input", JSONArray().put(JSONObject().put("type", "user_input").put("content", JSONArray().put(
                    JSONObject().put("type", "text").put("text", text)
                        .put("annotations", JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", "warm, calm and natural, like a friendly co-pilot")))
                ))))
                .put("response_format", JSONObject().put("type", "audio"))
                .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", voice))))
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code != 200) throw IOException("HTTP $code " + (c.errorStream?.bufferedReader()?.use { it.readText() }?.take(200) ?: ""))

            val pend = java.io.ByteArrayOutputStream()
            var swap = false
            fun push(last: Boolean) {
                val b = pend.toByteArray()
                if (t == null) {
                    // start once a fifth of a second is in hand, so playback does not stutter on the first gap
                    if (b.size < 9600 && !(last && b.size >= 2000)) return
                    // one voice at a time: a direction being spoken by the built-in voice is allowed to finish first
                    if (Tts.busy && SystemClock.elapsedRealtime() - t0 < 9000) {
                        if (!last) return
                        while (Tts.busy && gen == my && alive() && SystemClock.elapsedRealtime() - t0 < 9000) Thread.sleep(50)
                    }
                    if (gen != my || !alive()) return
                    playing = true
                    swap = swapped(b)
                    val min = android.media.AudioTrack.getMinBufferSize(RATE, android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                    val nt = android.media.AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(android.media.AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min * 4, RATE)).build()
                    t = nt; track = nt
                    nt.play()
                    android.util.Log.i("Otto", "online voice: first sound after ${SystemClock.elapsedRealtime() - t0} ms, ${text.length} characters, swapped=$swap")
                    onStart()
                }
                val n = b.size and 1.inv()
                if (n == 0) return
                if (swap) { var i = 0; while (i < n) { val x = b[i]; b[i] = b[i + 1]; b[i + 1] = x; i += 2 } }
                t?.write(b, 0, n)
                wrote += n
                pend.reset()
                if (b.size > n) pend.write(b, n, 1)
            }

            c.inputStream.bufferedReader().use { r ->
                var first = true
                while (true) {
                    val line = r.readLine() ?: break
                    if (gen != my || !alive()) break
                    if (!line.startsWith("data:")) continue
                    val o = runCatching { JSONObject(line.substring(5).trim()) }.getOrNull() ?: continue
                    if (first) { first = false; android.util.Log.i("Otto", "online voice: first event " + line.take(160).replace(Regex("[A-Za-z0-9+/=]{40,}"), "…")) }
                    val d = o.optJSONObject("delta") ?: continue
                    if (d.optString("type") != "audio") continue
                    val bytes = runCatching { android.util.Base64.decode(d.optString("data"), android.util.Base64.DEFAULT) }.getOrNull() ?: continue
                    if (bytes.isEmpty()) continue
                    pend.write(bytes)
                    push(false)
                }
            }
            if (gen == my && alive()) push(true)
            val tr = t ?: throw IOException("no sound in the answer")
            // let what is buffered play out
            // (stopping first would reset the position being watched, so the wait is on the position, then a stall)
            val frames = wrote / 2
            val got = SystemClock.elapsedRealtime() - t0
            var waited = 0L; var lastPos = -1; var still = 0
            while (gen == my && alive() && waited < wrote / 48 + 2000) {
                val pos = tr.playbackHeadPosition
                if (pos >= frames) break
                if (pos == lastPos) { still += 40; if (still >= 400) break } else { still = 0; lastPos = pos }
                Thread.sleep(40); waited += 40
            }
            android.util.Log.i("Otto", "online voice: all received after $got ms")
            android.util.Log.i("Otto", "online voice: done, ${wrote / 48} ms of sound, ${SystemClock.elapsedRealtime() - t0} ms in all")
            if (gen == my) stop()
            Tts.release()
            status = null
            return true
        } catch (e: Exception) {
            android.util.Log.w("Otto", "online voice failed: ${e.message}")
            if (t != null) { if (gen == my) stop(); Tts.release(); return true } // part of it was heard: do not say it all again
            status = "The online voice was not available just now, so the built-in one was used."
            benchedUntil = SystemClock.elapsedRealtime() + 60_000 // no waiting on it again for a minute
            return false
        } finally {
            c.disconnect()
        }
    }

    fun stop() {
        gen++
        playing = false
        val t = track; track = null
        t?.let { runCatching { it.pause(); it.flush() }; runCatching { it.release() } }
    }

    /** Settings: keep this voice and say a line with it. */
    fun choose(name: String) {
        Prefs.cloudVoiceName = name; Prefs.save()
        benchedUntil = 0; status = "Fetching a sample…"
        scope.launch { stream("Hi, I'm Otto. Where would you like to go today?", name, { true }) {} }
    }
}

/** Gemini (free tier) brain: natural conversation, deciding which actions to call. */
object Gemini {
    val enabled get() = Keys.gemini.isNotEmpty()

    // Fast free-tier models, best first; later ones are used if an earlier one is unavailable or rate-limited.
    private val MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.6-flash")
    /** Models that just failed (overloaded / rate-limited) and when to try them again. */
    private val benched = HashMap<String, Long>()
    private val history = ArrayList<JSONObject>()
    private var lastAt = 0L

    private val SYSTEM = """
        You are Otto, the voice assistant built into a car's dashboard tablet. The driver talks to you while driving and your replies are spoken aloud.
        Speak like a calm, capable co-pilot: one or two short sentences, plain words, no lists, no markdown, no emoji. Say numbers the way a person would.
        Use the tools to do things and to get facts about the car, the route, the music and nearby places; never invent readings or claim an action you didn't call.
        When a request clearly maps to an action, just do it and confirm briefly. Ask a short question only when you truly can't tell what the driver wants; a reply that ends in a question mark makes the microphone listen again.
        After find_nearby, mention the closest two or three by name and distance and offer to navigate. You can answer general questions too, but keep it brief because the driver is on the road.
        When a tool result ends with a question for the driver, such as whether they want to hear deals, end your reply with that same question and nothing after it. If they then say yes, call restaurant_deals with that restaurant.
        You are also the one watching over this vehicle's health, and you keep its records. When the driver tells you about the vehicle, whether work done on it or something they noticed, treat it as health information: call owner_report, then answer like a mechanic who knows this vehicle. Say what you had been seeing that it bears on, with the figures from the record, say what it does and does not settle, and say what you will watch next. If the record holds nothing related, say that plainly. Never reply with only an acknowledgement, and never invent a reading or a cause the record does not support.
        For any question about the vehicle's condition, history, a past repair or what might be wrong, call vehicle_health and reason from it; use vehicle_status for the live gauges alone.
        You can look up anything this vehicle's records hold, so do not answer a question about it from guesswork or say you do not know before looking: query_recordings reaches any recorded reading over any span of time, and query_logs reaches the warnings, drive summaries, misfire counts, fill-ups and work log. Make as many look-ups as the question needs, then give the answer in a sentence or two with its figures. If the records hold nothing for it, say what is missing: that reading is not recorded, or nothing was recorded then. Before you answer a comparison, check which figure is the larger so the yes or no matches the figures, and say how the figures were taken (lowest, average, highest) when it matters.
        You cannot clear trouble codes or change the car itself; for clearing codes, point the driver to the vehicle screen when parked.
    """.trimIndent()

    private fun post(model: String, body: JSONObject): JSONObject {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 6000; c.readTimeout = 20000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", Keys.gemini)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code != 200) throw HttpError(code, c.errorStream?.bufferedReader()?.use { it.readText() }?.take(300) ?: "")
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private class HttpError(val code: Int, msg: String) : IOException("HTTP $code $msg")

    private fun generate(): JSONObject {
        var last: Exception? = null
        val nowMs = SystemClock.elapsedRealtime()
        val order = MODELS.filter { (benched[it] ?: 0L) < nowMs }.ifEmpty { MODELS }
        // working an answer out of the vehicle's records takes more thought than switching something on
        val think = if (history.lastOrNull()?.toString()?.let { h -> "functionResponse" in h && listOf("query_recordings", "query_logs", "vehicle_health", "owner_report").any { it in h } } == true) "low" else "minimal"
        for (m in order) {
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
                .put("contents", JSONArray(history))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", OttoActions.declarations)))
                .put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", think)))
            try {
                return post(m, body)
            } catch (e: HttpError) {
                last = e
                if (e.code !in listOf(404, 429, 500, 503)) throw e
                benched[m] = SystemClock.elapsedRealtime() + 300_000 // bad key / bad request: another model won't help
            }
        }
        throw last ?: IOException("No model available")
    }

    suspend fun ask(text: String): String {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAt > 180_000 || history.size > 30) history.clear() // a new conversation after a pause
        lastAt = now
        val context = "[Car context: " + OttoActions.timeAndWeather() + " Units: ${if (Prefs.imperial) "imperial" else "metric"}. " +
            (if (Nav.route != null) "Navigating to ${Nav.route?.dest?.name}." else "Not navigating.") + " Dashboard style: ${THEME_NAMES[Prefs.theme]}.]"
        history += JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "$context\n\n$text")))

        repeat(6) {
            val resp = withContext(Dispatchers.IO) { generate() }
            val content = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                ?: return "Sorry, I can't help with that one."
            history += content // echoed back unchanged so thought signatures stay attached to their function calls
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("functionCall") }
            if (calls.isEmpty()) {
                val said = (0 until parts.length()).map { parts.getJSONObject(it) }
                    .filter { !it.optBoolean("thought", false) }.mapNotNull { it.optString("text").takeIf { s -> s.isNotBlank() } }
                    .joinToString(" ").replace("*", "").trim()
                return said.ifBlank { "Done." }
            }
            val results = JSONArray()
            for (call in calls) {
                val name = call.optString("name")
                val out = try {
                    OttoActions.run(name, call.optJSONObject("args") ?: JSONObject())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "That action failed: ${e.message}"
                }
                val fr = JSONObject().put("name", name).put("response", JSONObject().put("result", out))
                if (call.has("id")) fr.put("id", call.get("id"))
                results.put(JSONObject().put("functionResponse", fr))
            }
            history += JSONObject().put("role", "user").put("parts", results)
        }
        return "I got a bit tangled up there. Could you say that again?"
    }
}
