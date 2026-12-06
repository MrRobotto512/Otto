package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** One timed run: the middle of what the speed readings allow, and how far either side of it the truth can be. */
class SprintResult(val seconds: Float, val within: Float)

/**
 * Times one acceleration from [fromKmh] (0 = from a standstill) to [toKmh] out of speed readings taken a fraction
 * of a second apart. The start and the finish each fall somewhere between two readings, so the result is the
 * middle of the shortest and longest time the readings allow; nothing is interpolated. docs/CHECKS.md 5g.
 */
class Sprint(val fromKmh: Float, val toKmh: Float) {
    private var prevT = Double.NaN
    private var prevV = 0f
    private var lo = Double.NaN   // the earliest the run can have started
    private var hi = 0.0          // the latest
    private var peak = 0f
    val running get() = !lo.isNaN()

    /** One speed reading taken at [t] seconds. Gives a result on the reading that reaches the target. */
    fun step(t: Double, v: Float): SprintResult? {
        val pt = prevT; val pv = prevV
        prevT = t; prevV = v
        if (pt.isNaN() || t - pt > 2.0) { lo = Double.NaN; return null }
        if (!running) {
            if (if (fromKmh <= 0f) pv == 0f && v > 0f else pv < fromKmh && v >= fromKmh) { lo = pt; hi = t; peak = v }
            return null
        }
        if (v < peak - 3f || v <= 0f || v < fromKmh || t - lo > 90.0) { lo = Double.NaN; return null }
        if (v > peak) peak = v
        if (v < toKmh) return null
        val least = pt - hi; val most = t - lo
        lo = Double.NaN
        return if (least <= 0) null else SprintResult(((least + most) / 2).toFloat(), ((most - least) / 2).toFloat())
    }
}

object PerfRules {
    const val MILE = 1.609344f

    /** The module and page holding a confirmed engine-torque reading in Nm, where the vehicle's pack has one. */
    fun torqueJob(pack: Pack?): Pair<PackModule, PackPage>? {
        for (m in pack?.modules.orEmpty()) for (p in m.pages) if (p.signals.any(::isTorque)) return m to p
        return null
    }
    private fun isTorque(s: PackSignal) = s.confirmed && !s.isBit && s.unit == "Nm" && s.label == "Engine torque"

    /** Engine torque in a whole answer. A short answer, or a value no engine here makes (a wrapped negative), gives nothing. */
    fun torque(page: PackPage, b: IntArray): Float? {
        if (b.size < page.minBytes) return null
        return page.signals.firstOrNull(::isTorque)?.number(b)?.takeIf { it in 0f..800f }
    }

    fun kw(nm: Float, rpm: Float) = nm * rpm / 9549.3f
    fun hp(kw: Float) = kw * 1.34102f
    fun lbft(nm: Float) = nm * 0.737562f

    /** The three timed runs for the driver's units: label, from and to in km/h. */
    fun sprints(imperial: Boolean): List<Triple<String, Float, Float>> = if (imperial)
        listOf(Triple("0–60 mph", 0f, 60 * MILE), Triple("30–50 mph", 30 * MILE, 50 * MILE), Triple("50–70 mph", 50 * MILE, 70 * MILE))
    else listOf(Triple("0–100 km/h", 0f, 100f), Triple("50–80 km/h", 50f, 80f), Triple("80–120 km/h", 80f, 120f))

    fun time(r: SprintResult?) = if (r == null) "—" else String.format(Locale.US, "%.1f s ±%.1f", r.seconds, r.within)
}

/**
 * Performance figures (docs/CHECKS.md 5g). The timers run whenever the adapter is connected; torque is read from
 * the transmission computer only while the view is open. Written from the adapter thread, read by the screen.
 */
object Perf {
    /** True while the view is on screen: the adapter loop reads torque and timing advance each round. */
    @Volatile var watching = false
    var nm by mutableStateOf<Float?>(null)
    var kw by mutableStateOf<Float?>(null)
    /** Highest torque and power seen, each with the engine speed it was seen at. */
    var peakNm by mutableStateOf<Pair<Float, Float>?>(null)
    var peakKw by mutableStateOf<Pair<Float, Float>?>(null)
    var timing by mutableStateOf<Float?>(null)
    var note by mutableStateOf<String?>(null)
    /** Last and best time of each run this drive, by label. */
    var times by mutableStateOf<Map<String, Pair<SprintResult, SprintResult>>>(emptyMap())

    private val runs = (PerfRules.sprints(true) + PerfRules.sprints(false)).map { it.first to Sprint(it.second, it.third) }
    private var runtime = 0f

    /** One speed reading, taken at [t] seconds. */
    fun speed(t: Double, kmh: Float) {
        for ((label, s) in runs) {
            val r = s.step(t, kmh) ?: continue
            val best = times[label]?.second
            times = times + (label to (r to if (best == null || r.seconds < best.seconds) r else best))
        }
    }

    /** Seconds since the engine was started: a fall means a new drive, and the times and peaks start again. */
    fun drive(runtimeS: Float?) {
        val r = runtimeS ?: return
        if (r < runtime - 5f) { times = emptyMap(); peakNm = null; peakKw = null }
        runtime = r
    }

    /** One torque reading with the engine speed read in the same round; either may be missing. */
    fun torque(t: Float?, rpm: Float?) {
        nm = t
        val p = if (t != null && rpm != null) PerfRules.kw(t, rpm) else null
        kw = p
        if (t != null && rpm != null && t > (peakNm?.first ?: 0f)) peakNm = t to rpm
        if (p != null && rpm != null && p > (peakKw?.first ?: 0f)) peakKw = p to rpm
    }

    fun closed() { nm = null; kw = null; timing = null; note = null }
}

/** Power and torque now and at their peak, four engine readings, and the timed runs. */
@Composable
fun PerfView(modifier: Modifier) {
    DisposableEffect(Unit) { Perf.watching = true; onDispose { Perf.watching = false; Perf.closed() } }
    val d = Obd.data
    val imp = Prefs.imperial
    fun at(rpm: Float) = String.format(Locale.US, "%,d rpm", (rpm / 10).roundToInt() * 10)
    Column(modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.SpaceEvenly) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Big("Power", Perf.kw?.let { (if (imp) PerfRules.hp(it) else it).roundToInt().toString() }, if (imp) "hp" else "kW",
                Perf.peakKw?.let { "peak ${(if (imp) PerfRules.hp(it.first) else it.first).roundToInt()} at ${at(it.second)}" }, Modifier.weight(1f))
            Big("Torque", Perf.nm?.let { (if (imp) PerfRules.lbft(it) else it).roundToInt().toString() }, if (imp) "lb-ft" else "Nm",
                Perf.peakNm?.let { "peak ${(if (imp) PerfRules.lbft(it.first) else it.first).roundToInt()} at ${at(it.second)}" }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Small("Timing advance", Perf.timing?.let { String.format(Locale.US, "%.1f°", it) }, Modifier.weight(1f))
            Small("Engine load", d.loadPct?.let { "${it.roundToInt()}%" }, Modifier.weight(1f))
            Small("Intake air", d.intakeC?.let { Fmt.temp(it) + Fmt.tempUnit }, Modifier.weight(1f))
            Small("Air flow", d.mafGs?.let { String.format(Locale.US, "%.1f g/s", it) }, Modifier.weight(1f))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF12161D)).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text("Timed runs", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1.1f))
                Text("Last", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1f))
                Text("Best this drive", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1f))
            }
            for ((label, _, _) in PerfRules.sprints(imp)) {
                val r = Perf.times[label]
                Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 16.sp, color = Color(0xFFD5DAE1), modifier = Modifier.weight(1.1f), maxLines = 1)
                    Text(PerfRules.time(r?.first), fontSize = 16.sp, color = if (r == null) Dim else Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(PerfRules.time(r?.second), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (r == null) Dim else Good, modifier = Modifier.weight(1f), maxLines = 1)
                }
            }
        }
        Text(
            when {
                !Obd.live -> "Connect the adapter to read torque and time runs"
                Perf.note != null -> Perf.note!!
                else -> "Torque is the transmission computer's own figure, not a dyno · peaks since this view opened"
            },
            fontSize = 13.sp, color = Dim, maxLines = 1, modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun Big(title: String, value: String?, unit: String, under: String?, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF12161D)).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, fontSize = 14.sp, color = Dim)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 54.sp, fontWeight = FontWeight.Bold, color = if (value == null) Dim else Color.White, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Text(unit, fontSize = 18.sp, color = Dim, modifier = Modifier.padding(bottom = 10.dp))
        }
        Text(under ?: "no peak yet", fontSize = 13.sp, color = Dim, maxLines = 1)
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun Small(title: String, value: String?, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF12161D)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(title, fontSize = 12.sp, color = Dim, maxLines = 1)
        Text(value ?: "—", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = if (value == null) Dim else Color.White, maxLines = 1)
    }
}
