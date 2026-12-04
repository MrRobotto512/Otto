package com.cardash.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The health brain. Every drive is boiled down to a handful of figures (charging voltage, running temperature,
 * fuel trims, warm idle speed, warm-up time). The figures from past drives are what "normal" means for this
 * particular truck, and the newest drives are compared against them, so a slow drift shows up before it
 * becomes a breakdown. Fixed limits that apply to any healthy engine work from the first drive; the
 * comparisons against this truck's own normal start once there is enough history.
 *
 * It only reads what the engine computer already reports. It is an early warning, not a diagnosis.
 */

/** One drive, summarised. A figure is null when that drive did not give enough good samples for it. */
class TripRec(val start: Long, val car: String) {
    var runS = 0
    var chargeV: Float? = null
    var restV: Float? = null
    var warmC: Float? = null
    var ltft1: Float? = null
    var ltft2: Float? = null
    var idleRpm: Float? = null
    var warmUpS: Float? = null
    var startC: Float? = null

    fun json() = JSONObject().apply {
        put("start", start); put("car", car); put("runS", runS)
        fun p(k: String, v: Float?) { if (v != null) put(k, v.toDouble()) }
        p("chargeV", chargeV); p("restV", restV); p("warmC", warmC); p("ltft1", ltft1); p("ltft2", ltft2); p("idleRpm", idleRpm); p("warmUpS", warmUpS); p("startC", startC)
    }

    companion object {
        fun from(o: JSONObject) = TripRec(o.optLong("start"), o.optString("car")).apply {
            runS = o.optInt("runS")
            fun g(k: String) = if (o.has(k)) o.optDouble(k).toFloat() else null
            chargeV = g("chargeV"); restV = g("restV"); warmC = g("warmC"); ltft1 = g("ltft1"); ltft2 = g("ltft2"); idleRpm = g("idleRpm"); warmUpS = g("warmUpS"); startC = g("startC")
        }
    }
}

/** Something the brain wants the driver to know. level: 0 keep an eye on it, 1 have it checked this week, 2 stop and deal with it. */
class HealthNote(val level: Int, val title: String, val detail: String)

/** One of the tracked figures, for the page. */
class Metric(val name: String, val about: String, val get: (TripRec) -> Float?, val show: (Float) -> String)

object Health {
    /** Finished drives plus the one in progress, oldest first, all cars. */
    var trips by mutableStateOf(listOf<TripRec>())
        private set
    var open by mutableStateOf(false)

    private var file: File? = null
    private const val KEEP = 300
    /** Drives needed before comparisons against this truck's own normal begin. */
    const val LEARN = 5
    private const val RECENT = 3

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "health.json")
        runCatching {
            val a = JSONArray(file!!.readText())
            trips = List(a.length()) { TripRec.from(a.getJSONObject(it)) }
        }
    }

    private fun save() {
        val f = file ?: return
        runCatching { f.writeText(JSONArray().apply { trips.forEach { put(it.json()) } }.toString()) }
    }

    // ------------------------------------------------------------ gathering a drive

    private class Acc(val rec: TripRec) {
        var runMs = 0L
        val volts = ArrayList<Float>(); val cool = ArrayList<Float>(); val l1 = ArrayList<Float>(); val l2 = ArrayList<Float>(); val idle = ArrayList<Float>()
        var minThrottle = Float.MAX_VALUE
        var savedAt = 0L
    }

    private var acc: Acc? = null
    private var lastRunAt = 0L
    private var lastSampleAt = 0L
    private var restV: Float? = null
    private var restAt = 0L

    private fun median(l: List<Float>): Float? = if (l.size < 5) null else l.sorted()[l.size / 2]
    private fun thin(l: ArrayList<Float>) { if (l.size > 3000) { val k = l.filterIndexed { i, _ -> i % 2 == 0 }; l.clear(); l.addAll(k) } }

    /** Called with every fresh set of readings from the real truck (never with demo data). */
    @Synchronized
    fun feed(d: VehicleData) {
        watch(d)
        val now = SystemClock.elapsedRealtime()
        // three minutes without a running engine closes the drive
        if (acc != null && now - lastRunAt > 180_000) finish()
        val running = (d.rpm ?: 0f) > 400f
        if (!running) {
            // key on, engine off: the battery on its own
            if (acc == null) d.voltage?.let { restV = it; restAt = now }
            return
        }
        val a = acc ?: Acc(TripRec(System.currentTimeMillis(), Cars.current.id)).also {
            if (restV != null && now - restAt < 120_000) it.rec.restV = restV
            restV = null; acc = it; lastSampleAt = now
        }
        lastRunAt = now
        val dt = now - lastSampleAt
        if (dt < 2000) return
        lastSampleAt = now
        a.runMs += minOf(dt, 5000)
        val runS = a.runMs / 1000f
        // how long the engine has really been running, even if the tablet joined the drive late
        val engineS = maxOf(runS, d.runtimeS ?: 0f)
        val c = d.coolantC
        if (c != null) {
            if (a.rec.startC == null) a.rec.startC = c
            if (a.rec.warmUpS == null && (a.rec.startC ?: 99f) <= 45f && c >= 80f) a.rec.warmUpS = engineS
            if (engineS > 900f) { a.cool += c; thin(a.cool) }
        }
        if (engineS > 60f) d.voltage?.let { a.volts += it; thin(a.volts) }
        if (c != null && c >= 75f) {
            d.ltft1?.let { a.l1 += it; thin(a.l1) }
            d.ltft2?.let { a.l2 += it; thin(a.l2) }
            val th = d.throttlePct
            if (th != null) {
                a.minThrottle = minOf(a.minThrottle, th)
                // stopped, foot off the pedal, engine at a believable idle
                if (d.speedKmh == 0f && th < a.minThrottle + 1.5f && (d.rpm ?: 0f) in 450f..1300f) { a.idle += d.rpm!!; thin(a.idle) }
            }
        }
        if (now - a.savedAt > 60_000) { a.savedAt = now; snapshot(a) }
    }

    /** Writes the drive so far into the list (so nothing is lost if the tablet loses power at key-off). */
    private fun snapshot(a: Acc) {
        val r = a.rec
        r.runS = (a.runMs / 1000).toInt()
        if (r.runS < 300) return // too short to say anything about
        r.chargeV = median(a.volts); r.warmC = median(a.cool); r.ltft1 = median(a.l1); r.ltft2 = median(a.l2); r.idleRpm = median(a.idle)
        trips = (trips.filter { it.start != r.start } + r).takeLast(KEEP)
        save()
    }

    @Synchronized
    fun finish() { acc?.let { snapshot(it) }; acc = null }

    // ------------------------------------------------------------ speaking up

    /** The note on the dashboard right now, if any. */
    var alert by mutableStateOf<HealthNote?>(null)
    private var upAt = 0L
    private var briefed = false
    private val told = HashSet<String>()
    private var hotSince = 0L
    private var lowSince = 0L
    private var milWas: Boolean? = null
    private var milSeenAt = 0L

    /** The link to the truck has just come up: a new key-on. */
    fun linkUp() {
        upAt = SystemClock.elapsedRealtime(); briefed = false; told.clear(); hotSince = 0; lowSince = 0; milWas = null; milSeenAt = 0; alert = null
    }

    /** Takes back a warning whose cause has gone (a door that has been closed), so it can be given again. */
    fun clear(title: String) { told.remove(title); if (alert?.title == title) alert = null }

    fun raise(n: HealthNote, spoken: String) {
        if (!told.add(n.title)) return // once per key-on
        if ((alert?.level ?: -1) <= n.level) alert = n
        if (n.level >= 2 || Prefs.healthVoice) Tts.announce(spoken)
    }

    /** Looks at the live readings for things that cannot wait for a trend, and gives the start-up check once. */
    fun watch(d: VehicleData) {
        val now = SystemClock.elapsedRealtime()
        val running = (d.rpm ?: 0f) > 400f
        // overheating: ten seconds at or above 110°C / 230°F
        val c = d.coolantC
        if (c != null && c >= 110f) { if (hotSince == 0L) hotSince = now } else hotSince = 0
        if (hotSince != 0L && now - hotSince > 10_000) raise(
            HealthNote(2, "The engine is overheating", "Pull over when it is safe, switch the engine off and let it cool. Do not open the radiator cap while it is hot."),
            "Warning. The engine is overheating. Pull over when it is safe and switch the engine off.",
        )
        // not charging: a full minute under 12.8 V with the engine running, after the first minute
        val v = d.voltage
        if (running && v != null && v < 12.8f && (d.runtimeS ?: 0f) > 60f) { if (lowSince == 0L) lowSince = now } else lowSince = 0
        if (lowSince != 0L && now - lowSince > 60_000) raise(
            HealthNote(2, "The battery is not charging", "The truck is running off the battery and will stop when it is empty. Switch off what you do not need and head somewhere safe."),
            "Warning. The battery is not charging. The truck will only run until the battery is empty. Head somewhere safe.",
        )
        // the check-engine light coming on during the drive (its state is only trusted a while after the link comes up)
        if (milSeenAt == 0L && now - upAt > 20_000) { milSeenAt = now; milWas = d.milOn }
        else if (milSeenAt != 0L) {
            if (milWas == false && d.milOn) raise(
                HealthNote(1, "The check-engine light just came on", "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored. If the light is flashing or the engine runs rough, ease off and stop soon. Otherwise have it read: Fault finder can do that when parked."),
                "The check-engine light just came on. If it is flashing or the engine runs rough, ease off and stop soon.",
            )
            milWas = d.milOn
        }
        if (!briefed && now - upAt > 12_000 && c != null) { briefed = true; brief(d) }
    }

    /** The start-up check: the most serious thing the recent drives show, or that all is well. */
    private fun brief(d: VehicleData) {
        val list = shown()
        val notes = ArrayList(findings(list).filter { it.level >= 1 })
        if (d.milOn || d.dtcCount > 0) notes += HealthNote(1, "The check-engine light is on", "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored. Fault finder can read ${if (d.dtcCount > 1) "them" else "it"} when parked.")
        notes.sortByDescending { it.level }
        val worst = notes.firstOrNull()
        if (worst != null) {
            val more = notes.size - 1
            raise(worst, "Health check. ${worst.title}." + (if (more > 0) " And $more other thing${if (more > 1) "s" else ""} to look at." else "") +
                if (worst.level >= 2) " Please deal with this before driving far." else " Details are on the vehicle page.")
        } else if (list.isNotEmpty() && Prefs.healthVoice) Tts.announce("Health check: nothing unusual.")
    }

    // ------------------------------------------------------------ what it has learned

    val metrics = listOf(
        Metric("Charging voltage", "What the alternator holds with the engine running", { it.chargeV }) { String.format(Locale.US, "%.1f V", it) },
        Metric("Battery at rest", "Key on, engine not yet started", { it.restV }) { String.format(Locale.US, "%.1f V", it) },
        Metric("Running temperature", "Coolant once fully warm", { it.warmC }) { Fmt.temp(it) + Fmt.tempUnit },
        Metric("Fuel trim, bank 1", "How much fuel the computer adds or removes to stay on target", { it.ltft1 }) { String.format(Locale.US, "%+.0f%%", it) },
        Metric("Fuel trim, bank 2", "The other side of the engine", { it.ltft2 }) { String.format(Locale.US, "%+.0f%%", it) },
        Metric("Warm idle speed", "Stopped, foot off the pedal, engine warm", { it.idleRpm }) { "${it.roundToInt()} rpm" },
        Metric("Warm-up time", "From a cold start to 80°C / 176°F", { it.warmUpS }) { String.format(Locale.US, "%.0f min", it / 60f) },
    )

    /** The drives for the car in use; made-up ones in demo mode so the page can be tried. */
    fun shown(): List<TripRec> = if (Prefs.demo) demoTrips else trips.filter { it.car == Cars.current.id }

    private fun med(l: List<TripRec>, get: (TripRec) -> Float?): Float? = l.mapNotNull(get).let { if (it.isEmpty()) null else it.sorted()[it.size / 2] }

    /** This truck's own normal for a figure: the middle value of its earlier drives. Null until there are enough. */
    fun normal(list: List<TripRec>, get: (TripRec) -> Float?): Float? {
        val base = list.dropLast(RECENT).mapNotNull(get)
        return if (base.size < LEARN) null else base.sorted()[base.size / 2]
    }

    fun recent(list: List<TripRec>, get: (TripRec) -> Float?): Float? = med(list.takeLast(RECENT), get)

    fun findings(list: List<TripRec>): List<HealthNote> {
        val out = ArrayList<HealthNote>()
        fun v(x: Float) = String.format(Locale.US, "%.1f V", x)
        fun t(x: Float) = Fmt.temp(x) + Fmt.tempUnit

        // ---- limits that hold for any healthy engine
        recent(list) { it.chargeV }?.let { c ->
            when {
                c < 12.8f -> out += HealthNote(2, "The battery is not being charged", "Only ${v(c)} with the engine running on recent drives. The truck is running off the battery and will stop when it is empty. Have the alternator and belt checked before the next trip.")
                c < 13.3f -> out += HealthNote(1, "Charging is weak", "${v(c)} with the engine running; a healthy system holds about 13.5 to 14.7 V. Have the alternator and battery connections tested.")
                c > 15.1f -> out += HealthNote(1, "Charging voltage is too high", "${v(c)} with the engine running. Overcharging damages the battery and electronics; have the voltage regulator checked.")
            }
        }
        recent(list) { it.restV }?.let { r ->
            if (r < 11.9f) out += HealthNote(1, "The battery is low before starting", "${v(r)} with the engine off. It may not start the truck on a cold morning; have the battery tested.")
            else if (r < 12.2f) out += HealthNote(0, "The battery is a little low before starting", "${v(r)} with the engine off. Short trips can cause this; a battery test will tell.")
        }
        recent(list) { it.warmC }?.let { w ->
            if (w > 106f) out += HealthNote(2, "The engine is running hot", "About ${t(w)} once warm on recent drives. Check the coolant level with the engine cold and have the cooling system looked at before a long trip.")
            else if (w < 74f) out += HealthNote(1, "The engine never fully warms up", "It settles at about ${t(w)}. A thermostat stuck open is the usual cause; it wastes fuel and weakens the heater.")
        }
        for ((bank, get) in listOf<Pair<Int, (TripRec) -> Float?>>(1 to { it.ltft1 }, 2 to { it.ltft2 })) {
            val f = recent(list, get) ?: continue
            val way = if (f > 0) "adding" else "removing"
            val why = if (f > 0) "An air leak, a dirty air-flow sensor or weak fuel delivery are the usual causes." else "A leaking injector, high fuel pressure or a dirty air-flow sensor are the usual causes."
            if (abs(f) >= 20f) out += HealthNote(1, "Fuel mixture is far off on bank $bank", "The computer is $way ${abs(f).roundToInt()}% fuel to compensate; a check-engine light is likely soon. $why")
            else if (abs(f) >= 10f) out += HealthNote(0, "Fuel mixture is drifting on bank $bank", "The computer is $way ${abs(f).roundToInt()}% fuel to compensate. $why")
        }
        val f1 = recent(list) { it.ltft1 }; val f2 = recent(list) { it.ltft2 }
        if (f1 != null && f2 != null && abs(f1 - f2) >= 9f && abs(f1) < 10f && abs(f2) < 10f)
            out += HealthNote(0, "The two sides of the engine disagree on fuel", String.format(Locale.US, "Bank 1 is at %+.0f%% and bank 2 at %+.0f%%. A problem on one side only (an air leak or an injector) is the usual cause.", f1, f2))

        // ---- changes against this truck's own normal
        fun drift(get: (TripRec) -> Float?, by: Float, say: (now: Float, was: Float) -> HealthNote?) {
            val was = normal(list, get) ?: return
            val now = recent(list, get) ?: return
            if (abs(now - was) >= by) say(now, was)?.let { n -> if (out.none { it.title == n.title }) out += n }
        }
        drift({ it.chargeV }, 0.4f) { now, was -> if (now < was && now >= 13.3f) HealthNote(0, "Charging voltage has dropped", "${v(now)} on recent drives; this truck normally holds ${v(was)}. Worth a look at the belt and battery connections.") else null }
        drift({ it.restV }, 0.3f) { now, was -> if (now < was && now >= 12.2f) HealthNote(0, "The battery is resting lower than it used to", "${v(now)} before starting; it used to sit at ${v(was)}. An ageing battery does this before it fails.") else null }
        drift({ it.warmC }, 6f) { now, was -> if (now in 74f..106f) HealthNote(0, if (now > was) "The engine is running warmer than it used to" else "The engine is running cooler than it used to", "About ${t(now)} once warm; this truck normally settles at ${t(was)}.") else null }
        drift({ it.ltft1 }, 6f) { now, was -> if (abs(now) < 10f) HealthNote(0, "Fuel trim on bank 1 has shifted", String.format(Locale.US, "Now %+.0f%%, normally %+.0f%% for this truck.", now, was)) else null }
        drift({ it.ltft2 }, 6f) { now, was -> if (abs(now) < 10f) HealthNote(0, "Fuel trim on bank 2 has shifted", String.format(Locale.US, "Now %+.0f%%, normally %+.0f%% for this truck.", now, was)) else null }
        drift({ it.idleRpm }, 80f) { now, was -> HealthNote(0, if (now > was) "The engine is idling faster than it used to" else "The engine is idling slower than it used to", "${now.roundToInt()} rpm warm; this truck normally idles at ${was.roundToInt()} rpm.") }
        return out.sortedByDescending { it.level }
    }

    /** Made-up history for demo mode: a charging system slowly weakening and a lean bank 1. */
    private val demoTrips: List<TripRec> by lazy {
        List(14) { i ->
            TripRec(System.currentTimeMillis() - (14 - i) * 86_400_000L, "demo").apply {
                runS = 1500 + i * 40
                val late = (i - 8).coerceAtLeast(0)
                chargeV = 14.2f - late * 0.14f; restV = 12.6f - late * 0.03f; warmC = 90f + (i % 3) - 1
                ltft1 = 2f + late * 2.1f; ltft2 = 2.5f - (i % 2); idleRpm = 655f + (i % 4) * 6; warmUpS = 420f + (i % 5) * 20; startC = 18f
            }
        }
    }
}

private val LEVEL_COLOR = listOf(Accent, Warn, Bad)
private val LEVEL_NAME = listOf("KEEP AN EYE ON IT", "HAVE IT CHECKED THIS WEEK", "DEAL WITH THIS BEFORE DRIVING FAR")

@Composable
fun HealthPage(onClose: () -> Unit) {
    val list = Health.shown()
    val finds = Health.findings(list)
    Surface(Modifier.fillMaxSize(), color = Color(0xFC090B0F), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Health trends", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    val learned = (list.size - 3).coerceAtLeast(0)
                    Text(
                        (if (Prefs.demo) "Demo mode: made-up history  ·  " else "${Cars.current.name}  ·  ") + when {
                            list.isEmpty() -> "no drives recorded yet. A drive counts once the engine has run for five minutes"
                            learned < Health.LEARN -> "${list.size} drive${if (list.size == 1) "" else "s"} recorded. Fixed limits are checked now; comparing against this truck's own normal starts after ${Health.LEARN + 3} drives"
                            else -> "normal learned from ${list.size} drives, compared with the last three"
                        },
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // ---- what it has noticed
                Column(Modifier.weight(0.42f).fillMaxHeight().panel().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("WHAT IT HAS NOTICED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                    if (finds.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(34.dp), tint = if (list.isEmpty()) Dim else Good)
                        Spacer(Modifier.width(10.dp))
                        Text(if (list.isEmpty()) "Nothing to compare yet." else "Nothing unusual in the recent drives.", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    }
                    finds.forEach { f ->
                        val c = LEVEL_COLOR[f.level]
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.copy(alpha = 0.13f)).padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = c)
                                Spacer(Modifier.width(8.dp))
                                Text(LEVEL_NAME[f.level], fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c)
                            }
                            Text(f.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp, modifier = Modifier.padding(top = 4.dp))
                            Text(f.detail, fontSize = 15.sp, lineHeight = 20.sp, color = Color(0xFFCDD3DB), modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    Text("An early warning from what the engine computer reports, not a diagnosis. A warning light or a gauge in the red always comes first.", fontSize = 13.sp, lineHeight = 17.sp, color = Dim)
                }
                // ---- the figures it tracks
                Column(Modifier.weight(0.58f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Health.metrics.forEach { m ->
                        val now = Health.recent(list, m.get)
                        val was = Health.normal(list, m.get)
                        val series = list.takeLast(30).mapNotNull(m.get)
                        Row(Modifier.fillMaxWidth().panel().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(m.about, fontSize = 13.sp, lineHeight = 16.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spark(series, Modifier.width(130.dp).height(40.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.width(150.dp), horizontalAlignment = Alignment.End) {
                                Text(now?.let(m.show) ?: "—", fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(if (was != null) "normally ${m.show(was)}" else if (now != null) "still learning" else "not seen yet", fontSize = 13.sp, color = Dim, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The health note shown over the dashboard: what is wrong, what to do, and a way to the details. Urgent ones stay until dismissed. */
@Composable
fun HealthBanner(modifier: Modifier) {
    val n = Health.alert ?: return
    val c = LEVEL_COLOR[n.level]
    // a note that can wait takes itself away after a while; an urgent one stays
    androidx.compose.runtime.LaunchedEffect(n) { if (n.level < 2) { kotlinx.coroutines.delay(45_000); if (Health.alert === n) Health.alert = null } }
    Surface(
        modifier.padding(top = 10.dp).widthIn(max = 760.dp), shape = RoundedCornerShape(18.dp), color = Color(0xF5101319), contentColor = Color.White,
        border = androidx.compose.foundation.BorderStroke(2.dp, c), shadowElevation = 16.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, Modifier.size(44.dp), tint = c)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text((if (Prefs.demo) "DEMO  ·  " else "") + LEVEL_NAME[n.level], fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c)
                Text(n.title, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(n.detail, fontSize = 16.sp, lineHeight = 21.sp, color = Color(0xFFCDD3DB), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            androidx.compose.material3.OutlinedButton(
                { Health.alert = null; Ui.overlay = Overlay.VEHICLE; Ui.vehicleDiag = true; Health.open = true },
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            ) { Text("Details", fontSize = 18.sp) }
            Spacer(Modifier.width(4.dp))
            RoundIcon(Icons.Filled.Close, "Dismiss", 60) { Health.alert = null }
        }
    }
}

/** A small line of one figure across the recorded drives, newest on the right. */
@Composable
private fun Spark(v: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        if (v.size < 2) return@Canvas
        val lo = v.min(); val hi = v.max()
        val span = (hi - lo).coerceAtLeast(abs(hi) * 0.04f).coerceAtLeast(0.001f)
        val mid = (hi + lo) / 2
        fun pt(i: Int) = Offset(size.width * i / (v.size - 1), size.height / 2 - (v[i] - mid) / span * size.height * 0.8f)
        for (i in 1 until v.size) drawLine(Accent, pt(i - 1), pt(i), strokeWidth = 2.5.dp.toPx())
        drawCircle(Color.White, 3.5.dp.toPx(), pt(v.size - 1))
    }
}
