package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextOverflow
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

    /** Width of one step of the graph, rpm. */
    const val STEP = 250

    /**
     * The graph's points after one more reading: for each [STEP] of engine speed, the one reading with the highest
     * torque, kept with its own engine speed. Readings under 500 rpm are left out.
     */
    fun curve(old: Map<Int, Pair<Float, Float>>, nm: Float, rpm: Float): Map<Int, Pair<Float, Float>> {
        if (rpm < 500f) return old
        val step = (rpm / STEP).toInt()
        return if (nm > (old[step]?.second ?: -1f)) old + (step to (rpm to nm)) else old
    }

    /** The points in order of engine speed, split into runs of neighbouring steps: only those are joined by a line. */
    fun runs(curve: Map<Int, Pair<Float, Float>>): List<List<Pair<Float, Float>>> {
        val out = ArrayList<MutableList<Pair<Float, Float>>>()
        var last = Int.MIN_VALUE
        for (k in curve.keys.sorted()) { if (k != last + 1) out += ArrayList<Pair<Float, Float>>(); out.last() += curve.getValue(k); last = k }
        return out
    }

    /** The top of the graph's scale: the next round hundred above [most], and never under 100. */
    fun top(most: Float) = (kotlin.math.ceil(maxOf(most, 1f) / 100f) * 100f)

    /** A figure as a share of its peak, 0 to 1; null without both. */
    fun share(now: Float?, peak: Float?): Float? = if (now == null || peak == null || peak <= 0f) null else (now / peak).coerceIn(0f, 1f)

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
    private var viewers = 0
    /** Each engine-speed step's highest-torque reading (rpm, Nm) this drive, for the graph. */
    var curve by mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap())
    var rpm by mutableStateOf<Float?>(null)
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
        if (r < runtime - 5f) { times = emptyMap(); peakNm = null; peakKw = null; curve = emptyMap() }
        runtime = r
    }

    /** One torque reading with the engine speed read in the same round; either may be missing. */
    fun torque(t: Float?, rpm: Float?) {
        nm = t; this.rpm = rpm
        if (t != null && rpm != null) curve = PerfRules.curve(curve, t, rpm)
        val p = if (t != null && rpm != null) PerfRules.kw(t, rpm) else null
        kw = p
        if (t != null && rpm != null && t > (peakNm?.first ?: 0f)) peakNm = t to rpm
        if (p != null && rpm != null && p > (peakKw?.first ?: 0f)) peakKw = p to rpm
    }

    /** A view came on screen or left it. Two can overlap for a moment while one fades into the other. */
    fun viewer(on: Boolean) {
        viewers = maxOf(0, viewers + if (on) 1 else -1)
        watching = viewers > 0
        if (viewers == 0) { nm = null; kw = null; rpm = null; timing = null; note = null }
    }
}

/** Power and torque now and at their peak, four engine readings, and the timed runs. */
@Composable
fun PerfView(modifier: Modifier) {
    DisposableEffect(Unit) { Perf.viewer(true); onDispose { Perf.viewer(false) } }
    val d = Obd.data
    val imp = Prefs.imperial
    fun at(rpm: Float) = String.format(Locale.US, "%,d rpm", (rpm / 10).roundToInt() * 10)
    Column(modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.SpaceEvenly) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Big("Power", gliding(Perf.kw?.let { if (imp) PerfRules.hp(it) else it })?.roundToInt()?.toString(), if (imp) "hp" else "kW", PerfRules.share(Perf.kw, Perf.peakKw?.first),
                Perf.peakKw?.let { "peak ${(if (imp) PerfRules.hp(it.first) else it.first).roundToInt()} at ${at(it.second)}" }, Modifier.weight(1f))
            Big("Torque", gliding(Perf.nm?.let { if (imp) PerfRules.lbft(it) else it })?.roundToInt()?.toString(), if (imp) "lb-ft" else "Nm", PerfRules.share(Perf.nm, Perf.peakNm?.first),
                Perf.peakNm?.let { "peak ${(if (imp) PerfRules.lbft(it.first) else it.first).roundToInt()} at ${at(it.second)}" }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Small("Advance", Perf.timing?.let { String.format(Locale.US, "%.1f°", it) }, Modifier.weight(1f))
            Small("Load", d.loadPct?.let { "${it.roundToInt()}%" }, Modifier.weight(1f))
            Small("Intake air", d.intakeC?.let { Fmt.temp(it) + Fmt.tempUnit }, Modifier.weight(1f))
            Small("Air flow", d.mafGs?.let { String.format(Locale.US, "%.1f g/s", it) }, Modifier.weight(1f))
        }
        Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text("Timed runs", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1.1f))
                Text("Last", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1f))
                Text("Best this drive", fontSize = 13.sp, color = Dim, modifier = Modifier.weight(1f))
            }
            for ((label, _, _) in PerfRules.sprints(imp)) {
                val r = Perf.times[label]
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 15.sp, color = tc(0xFFD5DAE1), modifier = Modifier.weight(1.1f), maxLines = 1)
                    Text(PerfRules.time(r?.first), fontSize = 15.sp, color = if (r == null) Dim else Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(PerfRules.time(r?.second), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (r == null) Dim else Good, modifier = Modifier.weight(1f), maxLines = 1)
                }
            }
        }
        Text(
            when {
                !Obd.live -> VehicleRules.OFFLINE
                Perf.note != null -> Perf.note!!
                else -> if (Theme.alt) "The transmission computer's torque, not a dyno" else "Torque is the transmission computer's own figure, not a dyno · peaks since this view opened"
            },
            fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun Big(title: String, value: String?, unit: String, share: Float?, under: String?, modifier: Modifier) {
    Column(modifier.vpanel().padding(horizontal = 16.dp, vertical = 7.dp)) {
        Text(title, fontSize = 14.sp, color = Dim)
        Row {
            Text(value ?: "—", fontSize = if (value == null) 26.sp else 42.sp, fontWeight = if (value == null) FontWeight.Light else FontWeight.Bold, fontFamily = Type.numerals, color = if (value == null) Dim.copy(alpha = 0.6f) else Color.White, maxLines = 1, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(8.dp))
            Text(unit, fontSize = 18.sp, color = Dim, modifier = Modifier.alignByBaseline())
        }
        if (Prefs.overload) Box(Modifier.fillMaxWidth().padding(bottom = 3.dp).size(0.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(tc(0xFF242A34))) {
            // the figure now as a share of this drive's peak
            Box(Modifier.fillMaxWidth(gliding(share ?: 0f) ?: 0f).size(0.dp, 4.dp).background(Look.Soft))
        }
        Text(under ?: "no peak yet", fontSize = 13.sp, color = Dim, maxLines = 1)
    }
}

@Composable
private fun Small(title: String, value: String?, modifier: Modifier) {
    Column(modifier.vpanel().padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(title, fontSize = 12.sp, color = Dim, maxLines = 1)
        Text(value ?: "—", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (value == null) Dim else Color.White, maxLines = 1)
    }
}

/**
 * Torque and power against engine speed, from the highest-torque reading kept for each step of engine speed
 * (docs/CHECKS.md 5g). Both share one scale, as on a dyno sheet. Only neighbouring steps are joined.
 */
@Composable
fun DynoView(modifier: Modifier) {
    DisposableEffect(Unit) { Perf.viewer(true); onDispose { Perf.viewer(false) } }
    val imp = Prefs.imperial
    val curve = Perf.curve
    fun tq(nm: Float) = if (imp) PerfRules.lbft(nm) else nm
    fun pw(rpm: Float, nm: Float) = PerfRules.kw(nm, rpm).let { if (imp) PerfRules.hp(it) else it }
    val tqTone = Color.White; val pwTone = tc(0xFF7C8794)
    Column(modifier.padding(horizontal = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(pwTone, "Power", Perf.kw?.let { (if (imp) PerfRules.hp(it) else it).roundToInt().toString() }, if (imp) "hp" else "kW")
            Spacer(Modifier.width(22.dp))
            Key(tqTone, "Torque", Perf.nm?.let { tq(it).roundToInt().toString() }, if (imp) "lb-ft" else "Nm")
            Spacer(Modifier.weight(1f))
            Text(Perf.rpm?.let { String.format(Locale.US, "%,d rpm", it.roundToInt()) } ?: "rpm × 1000", fontSize = 15.sp, color = Dim)
        }
        val liveNm = gliding(Perf.nm); val liveRpm = gliding(Perf.rpm)
        Canvas(Modifier.weight(1f).fillMaxWidth()) {
            val left = 38.dp.toPx(); val bottom = 22.dp.toPx(); val topPad = 6.dp.toPx(); val right = 8.dp.toPx()
            val w = size.width - left - right; val h = size.height - bottom - topPad
            val maxRpm = 7000f
            val pts = curve.values
            val top = PerfRules.top(pts.maxOfOrNull { maxOf(tq(it.second), pw(it.first, it.second)) } ?: 0f).coerceAtLeast(if (imp) 400f else 300f)
            fun x(rpm: Float) = left + w * (rpm / maxRpm).coerceIn(0f, 1f)
            fun y(v: Float) = topPad + h * (1f - (v / top).coerceIn(0f, 1f))
            val grid = tc(0xFF2A303A)
            val ink = android.graphics.Paint().apply { color = Dim.toArgb(); textSize = 11.sp.toPx(); isAntiAlias = true }
            for (i in 0..4) {
                val v = top * i / 4
                drawLine(grid, Offset(left, y(v)), Offset(left + w, y(v)), 1.dp.toPx())
                ink.textAlign = android.graphics.Paint.Align.RIGHT
                drawContext.canvas.nativeCanvas.drawText(v.roundToInt().toString(), left - 6.dp.toPx(), y(v) + 4.dp.toPx(), ink)
            }
            for (k in 0..7) {
                val r = k * 1000f
                drawLine(grid, Offset(x(r), topPad), Offset(x(r), topPad + h), 1.dp.toPx())
                ink.textAlign = android.graphics.Paint.Align.CENTER
                if (k > 0) drawContext.canvas.nativeCanvas.drawText(k.toString(), x(r), topPad + h + 16.dp.toPx(), ink)
            }
            for (run in PerfRules.runs(curve)) for ((tone, f) in listOf<Pair<Color, (Pair<Float, Float>) -> Float>>(tqTone to { p -> tq(p.second) }, pwTone to { p -> pw(p.first, p.second) })) {
                for (i in run.indices) {
                    val p = Offset(x(run[i].first), y(f(run[i])))
                    if (i > 0) drawLine(tone, Offset(x(run[i - 1].first), y(f(run[i - 1]))), p, 2.5.dp.toPx())
                    drawCircle(tone, 3.dp.toPx(), p)
                }
            }
            // where the engine is right now
            val nm = liveNm; val rpm = liveRpm
            if (nm != null && rpm != null) {
                drawCircle(tqTone, 6.dp.toPx(), Offset(x(rpm), y(tq(nm))), style = Stroke(2.dp.toPx()))
                drawCircle(pwTone, 6.dp.toPx(), Offset(x(rpm), y(pw(rpm, nm))), style = Stroke(2.dp.toPx()))
            }
        }
        Text(
            when {
                !Obd.live && curve.isEmpty() -> "The curve is drawn on a hard pull through one gear"
                Perf.note != null -> Perf.note!!
                curve.isEmpty() -> "Pull hard through one gear to draw the curve"
                else -> "Best torque reading at each engine speed, this drive"
            },
            fontSize = 13.sp, color = Dim, maxLines = 1, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp),
        )
    }
}

@Composable
private fun Key(tone: Color, title: String, value: String?, unit: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(7.dp))
        Text(title, fontSize = 14.sp, color = Dim)
        Spacer(Modifier.width(7.dp))
        Text(value ?: "—", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (value == null) Dim else Color.White)
        Spacer(Modifier.width(4.dp))
        Text(unit, fontSize = 13.sp, color = Dim)
    }
}
