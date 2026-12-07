package com.cardash.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Transmission watch. Nothing here is read from the transmission computer: the gear, converter
 * slip and shift quality are worked out from engine speed against road speed, using the gear
 * ratios, axle ratio and tire size of the truck. It catches a converter that will not lock,
 * rpm flaring between gears, and slip at steady load.
 */
object Trans {
    /** [axles]: the standard axle ratio first, then the optional one. [tireMm]: tire diameter. */
    class Box(val name: String, val ratios: List<Float>, val axles: List<Float>, val tireMm: Float) {
        /** Engine rpm per km/h in gear [i] with the converter locked. */
        fun perKmh(i: Int, axle: Float = axles[0]) = ratios[i] * axle * (1_000_000f / (Math.PI.toFloat() * tireMm)) / 60f
        val top get() = ratios.lastIndex
    }

    class Now(val gear: Int, val locked: Boolean, val slipRpm: Int, val lockedRpm: Int, val state: String)
    class Shift(val at: Long, val from: Int, val to: Int, val rpm: Int, val throttle: Int, val flareRpm: Int)
    private class Sample(val t: Long, val rpm: Float, val v: Float, val thr: Float, val gear: Int)

    fun box(car: Car): Box? = when (car.id) {
        // this truck has the 3.357 axle: the transmission's own road speed and output shaft speed agree on it
        "armada" -> Box("5-speed automatic", listOf(3.827f, 2.368f, 1.520f, 1.000f, 0.834f), listOf(3.357f, 2.937f), 828f)
        "qx56", "qx80" -> Box("7-speed automatic", listOf(4.887f, 3.170f, 2.027f, 1.412f, 1.000f, 0.864f, 0.775f), listOf(2.937f, 3.357f), 838f)
        else -> null
    }

    var open by mutableStateOf(false)
    /** Direct-read test of the transmission computer: running, and what the last run found. */
    var probing by mutableStateOf(false)
    var probeText by mutableStateOf<String?>(null)

    fun probe() { if (Obd.live && Obd.status != ObdStatus.DEMO && !probing) { probing = true; probeText = null; Obd.requestTransProbe() } }
    fun probeDone(text: String) { probeText = text; probing = false }
    var now by mutableStateOf<Now?>(null)
    /** The transmission computer's own page while the Drivetrain section is open (docs/CHECKS.md 4a); null between answers. */
    var shifting by mutableStateOf<ShiftRules.View?>(null)
    var shiftNote by mutableStateOf<String?>(null)

    /** Values the transmission computer reports itself, by its own value number. */
    val FAST = listOf(0x07, 0x04, 0x03, 0x08, 0x1C, 0x10)
    val SLOW = listOf(0x0B, 0x11, 0x0F, 0x01, 0x0A, 0x24, 0x0D)

    /**
     * One round of readings from the transmission computer. The scales were matched against what the
     * scan tool showed for the same bytes; the fluid temperature has only been matched at one point.
     */
    class Tcm(val at: Long, val raw: Map<Int, Int>) {
        val engineRpm get() = raw[0x07]?.let { it * 32 }
        val inputRpm get() = raw[0x04]?.let { it * 32 }
        val outputRpm get() = raw[0x03]?.let { it * 32 }
        /** Engine speed minus input shaft speed. A signed byte in 2 rpm steps, so it tops out at 254 either way. */
        val slipRpm get() = raw[0x08]?.let { it.toByte() * 2 }
        val slipText get() = slipRpm?.let { if (it >= 254) "over 250 rpm" else if (it <= -254) "under −250 rpm" else "$it rpm" }
        /** Road speed worked out from the output shaft, which is read every round. */
        fun roadKmh(box: Box?): Float? {
            val o = outputRpm ?: return speedKmh
            if (box == null) return speedKmh
            return o / box.axles[0] * (Math.PI.toFloat() * box.tireMm / 1_000_000f) * 60f
        }
        val ratio get() = raw[0x1C]?.let { it / 64f }
        val lockAmps get() = raw[0x10]?.let { it * 0.005f }
        val lineAmps get() = raw[0x11]?.let { it * 0.005f }
        val fluidC get() = raw[0x0B]?.let { it - 40f }
        val volts get() = raw[0x0F]?.let { it * 0.08f }
        val speedKmh get() = raw[0x01]?.toFloat()
        /** Gear whose ratio is within 5% of the one the computer reports; -1 between gears or stopped. */
        fun gear(box: Box?): Int {
            val r = ratio ?: return -1
            if (box == null || r < 0.5f) return -1
            return box.ratios.indices.firstOrNull { kotlin.math.abs(r / box.ratios[it] - 1f) < 0.05f } ?: -1
        }
        /** Lock-up clutch: fully on from about 0.35 A, part-way between 0.1 and that (seen briefly after shifts). */
        val lockOn get() = (lockAmps ?: 0f) >= 0.35f
        val lockPart get() = !lockOn && (lockAmps ?: 0f) >= 0.1f
    }

    /** Direct readings: wanted by the user, what came back last, and why it stopped if it did. */
    var direct by mutableStateOf(false)
    var tcm by mutableStateOf<Tcm?>(null)
    var directError by mutableStateOf<String?>(null)
    fun directStopped() { tcm = null; if (directError != null) direct = false }
    var shifts by mutableStateOf(listOf<Shift>())
    /** Measured top-gear cruise rpm relative to the standard axle and tire; null until a steady highway cruise has been seen. */
    var scale by mutableStateOf<Float?>(null)
    var cruise by mutableIntStateOf(0)
    var cruiseLocked by mutableIntStateOf(0)
    var upshifts by mutableIntStateOf(0)
    var flares by mutableIntStateOf(0)
    var steadySlip by mutableIntStateOf(0)
    private var cruiseSlipSum = 0f
    private var lockFlips = 0
    private var wasLocked = false
    private var slipRun = 0

    private val ring = ArrayDeque<Sample>()
    private var gear = -1
    private var cand = -1
    private var candN = 0
    private var carId: String? = null
    private var file: File? = null

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "trans.json")
        loadScale()
    }

    private fun loadScale() {
        carId = Prefs.car
        scale = runCatching { JSONObject(file!!.readText()).optDouble(Prefs.car).takeIf { !it.isNaN() }?.toFloat() }.getOrNull()
    }

    private fun saveScale() {
        if (Obd.status == ObdStatus.DEMO) return
        val f = file ?: return
        runCatching {
            val o = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
            scale?.let { o.put(Prefs.car, it.toDouble()) } ?: o.remove(Prefs.car)
            f.writeText(o.toString())
        }
    }

    /** Demo mode has ended: nothing the made-up truck did is kept, and the real truck's measured gearing is read back. */
    fun demoEnded() { clear(); now = null; tcm = null; if (file != null) loadScale() }

    /** Forgets everything, including the measured top-gear speed for this truck. */
    fun reset() { clear(); scale = null; saveScale() }

    private fun clear() {
        shifts = emptyList(); cruise = 0; cruiseLocked = 0; upshifts = 0; flares = 0; steadySlip = 0
        cruiseSlipSum = 0f; lockFlips = 0; slipRun = 0; ring.clear(); gear = -1; cand = -1
    }

    /** Called about twice a second with fresh data. */
    fun watch(d: VehicleData) {
        val box = box(Cars.current) ?: run { now = null; return }
        if (carId != Prefs.car) { clear(); if (file != null) loadScale() else { carId = Prefs.car; scale = null } }
        val rpm = d.rpm; val v = d.speedKmh
        if (rpm == null || v == null) { now = null; return }
        if (v < 8f || rpm < 450f) {
            now = Now(-1, false, 0, 0, if (v < 1f) "Stopped" else "Too slow to tell")
            ring.clear(); gear = -1; cand = -1; slipRun = 0
            return
        }
        val k = scale ?: 1f
        val r = rpm / v
        val e = FloatArray(box.ratios.size) { box.perKmh(it) * k }
        // an engine under power cannot turn slower than the locked speed of the gear it is in, so the gear is
        // the lowest one whose locked speed is at or below what the engine is doing; the rest is converter slip
        val g = e.indices.firstOrNull { e[it] <= r * 1.04f } ?: box.top
        val t = Clock.up()
        val thr = d.throttlePct ?: 0f

        if (gear < 0) gear = g
        else if (g != gear) {
            if (g == cand) candN++ else { cand = g; candN = 1 }
            if (candN >= 2) { shifted(gear, g, e, t); gear = g; cand = -1 }
        } else cand = -1

        ring.addLast(Sample(t, rpm, v, thr, gear))
        while (ring.size > 12) ring.removeFirst()

        val x = r / e[gear]
        val locked = x in 0.96f..1.04f
        val slip = rpm - v * e[gear]
        now = Now(gear, locked, slip.toInt(), (v * e[gear]).toInt(), when { x < 0.96f -> "coasting"; locked -> "converter locked"; else -> "converter open" })

        // ---- steady driving: a few seconds at the same speed and throttle
        val steady = ring.size >= 10 && ring.last().t - ring.first().t >= 4000 &&
            ring.maxOf { it.v } - ring.minOf { it.v } < 2.5f && ring.maxOf { it.thr } - ring.minOf { it.thr } < 10f
        if (steady && v >= 75f && thr in 4f..32f && gear >= box.top - 1 && (d.coolantC ?: 80f) >= 70f) {
            cruise++
            val lk = x <= 1.03f
            if (lk) cruiseLocked++ else cruiseSlipSum += slip
            if (cruise > 1 && lk != wasLocked) lockFlips++
            wasLocked = lk
            // the lowest steady rpm-per-speed ever seen at highway speed is top gear with the converter locked
            if (v >= 85f) {
                val rs = ring.map { it.rpm / it.v }
                val mean = rs.average().toFloat()
                val c = mean / box.perKmh(box.top)
                if ((rs.max() - rs.min()) / mean < 0.02f && c in 0.85f..1.17f) {
                    val s = scale
                    val next = when { s == null || c < s * 0.985f -> c; abs(c - s) < s * 0.015f -> s * 0.9f + c * 0.1f; else -> s }
                    if (next != s) { scale = next; saveScale() }
                }
            }
        }
        if (steady && v > 50f && gear >= 2 && x > 1.12f) {
            if (++slipRun == 6) {
                steadySlip++
                Health.note("slip", "Transmission slip at steady load, ${ordinal(gear)} gear", "Engine ran ${((x - 1f) * 100).toInt()}% above the locked speed for 3 s · ${spd(v)} · throttle ${thr.toInt()}% · ${rpm.toInt()} rpm")
            }
        } else slipRun = 0
    }

    private fun shifted(from: Int, to: Int, e: FloatArray, t: Long) {
        val before = ring.filter { it.gear == from && t - it.t < 3500 }
        var flare = 0
        if (to > from) {
            upshifts++
            // a clean upshift only ever lowers engine speed for the road speed. A jump upward just before it,
            // with the throttle held steady, is the outgoing clutch letting go before the next one has hold
            val xs = before.map { it.rpm / (it.v * e[from]) }
            if (xs.size >= 2 && before.maxOf { it.thr } - before.minOf { it.thr } < 10f) {
                val peak = xs.indices.maxBy { xs[it] }
                val base = xs.take(peak + 1).min()
                if (xs[peak] - base > 0.08f) { flare = ((xs[peak] - base) * e[from] * before[peak].v).toInt(); flares++ }
            }
        }
        val last = before.lastOrNull()
        shifts = (listOf(Shift(Clock.wall(), from, to, last?.rpm?.toInt() ?: 0, last?.thr?.toInt() ?: 0, flare)) + shifts).take(6)
        if (flare > 0 && last != null) Health.note("flare", "Upshift flare, ${ordinal(from)} to ${ordinal(to)}", "Engine speed jumped about $flare rpm before the shift took hold · ${spd(last.v)} · throttle ${last.thr.toInt()}% · ${last.rpm.toInt()} rpm")
    }

    /** The checks, each with what was measured. Levels as in the fault finder: 0 good, 1 marginal, 2 bad, -1 no verdict. */
    fun findings(): List<Finding> {
        val box = box(Cars.current) ?: return emptyList()
        val out = ArrayList<Finding>()
        val s = scale
        val ref = if (Prefs.imperial) 96.56f else 100f
        val at = if (Prefs.imperial) "60 mph" else "100 km/h"
        if (s == null) out += Finding("Top gear at $at", "not measured yet", "highway cruise", -1)
        else {
            val axle = box.axles.firstOrNull { abs(s - it / box.axles[0]) < 0.03f }
            out += Finding("Top gear at $at", "${(box.perKmh(box.top) * s * ref).toInt()} rpm", if (axle != null) "fits $axle axle" else "fits neither axle", if (axle != null) 0 else 1)
        }
        val frac = if (cruise > 0) cruiseLocked * 100 / cruise else 0
        out += when {
            cruise < 40 -> Finding("Lock-up at cruise", "not enough steady cruise", "", -1)
            frac >= 70 && lockFlips > cruise / 15 -> Finding("Lock-up at cruise", "hunting in and out", "$frac% locked", 1)
            frac >= 70 -> Finding("Lock-up at cruise", "locks", "$frac% of cruise", 0)
            frac < 30 -> Finding("Lock-up at cruise", "not locking", "slip ${(cruiseSlipSum / max(1, cruise - cruiseLocked)).toInt()} rpm", 2)
            else -> Finding("Lock-up at cruise", "in and out", "$frac% locked", 1)
        }
        out += when {
            upshifts == 0 -> Finding("Flare on upshifts", "no upshifts seen yet", "", -1)
            flares == 0 -> Finding("Flare on upshifts", "none", "in $upshifts upshift${if (upshifts > 1) "s" else ""}", 0)
            else -> Finding("Flare on upshifts", "$flares flared", "of $upshifts upshift${if (upshifts > 1) "s" else ""}", if (flares >= 2) 2 else 1)
        }
        out += if (steadySlip == 0) Finding("Slip at steady load", if (upshifts == 0 && cruise == 0) "nothing seen yet" else "none", "", if (upshifts == 0 && cruise == 0) -1 else 0)
        else Finding("Slip at steady load", "$steadySlip time${if (steadySlip > 1) "s" else ""}", "over 12%, 3 s", if (steadySlip >= 3) 2 else 1)
        return out
    }

    fun conclusion(f: List<Finding>): String {
        val worst = f.maxOfOrNull { it.level } ?: -1
        val lock = f.firstOrNull { it.label == "Lock-up at cruise" }
        val flare = f.firstOrNull { it.label.startsWith("Flare") }
        return when {
            lock?.level == 2 -> "At steady highway speed the engine is turning faster than a locked converter allows. Check for a converter clutch code, fluid level and condition, then the lock-up solenoid. Confirm with the transmission computer's slip reading."
            flare?.level == 2 -> "Engine speed jumped up between gears more than once with the throttle held steady. That is a clutch releasing before the next one holds: check fluid level and condition first, then line pressure."
            steadySlip >= 3 -> "Engine speed ran well above the locked speed at steady load several times. On a grade or towing that can be normal; on a flat road it points at converter or clutch slip. Check fluid level and condition."
            worst == 1 -> "Something is marginal but not conclusive yet. Keep driving with this running: the counts firm up with more steady cruise and more shifts."
            worst == 0 -> "Nothing abnormal seen so far in gear ratio, lock-up or shifts."
            else -> "Drive normally. It needs a few upshifts and about thirty seconds of steady highway cruise before it can say anything."
        }
    }

    // ---- demo mode: an engine speed that follows gears, with a flare on the 2nd-to-3rd shift
    private var demoGear = 0
    private var demoFlare = 0

    fun demoRpm(v: Float, accel: Float): Float {
        val b = box(Cars.current) ?: return 780f + v * 24
        if (v < 6f) { demoGear = 0; return 760f }
        val g = b.ratios.indices.firstOrNull { v * b.perKmh(it) <= 2500f } ?: b.top
        if (g == 2 && demoGear == 1) demoFlare = 3
        demoGear = g
        if (demoFlare > 0 && g > 0) { demoFlare--; return v * b.perKmh(g - 1) * 1.15f }
        val slip = if (g >= b.top - 1 && accel <= 0.5f) 0f else 0.05f + max(0f, accel) * 0.02f
        return max(760f, v * b.perKmh(g) * (1 + slip))
    }
}

/** The shifting panel (docs/CHECKS.md 4a): what the transmission computer's page gives, as read. Nothing is judged. */
object ShiftRules {
    /** One solenoid: the current the computer commands and the current it reports as measured, amps. */
    class Solenoid(val name: String, val commanded: Float?, val measured: Float?)
    class View(val solenoids: List<Solenoid>, val lineKpa: Float?, val fluidV: Float?)

    /** The right-hand end of every bar, amps. */
    const val FULL_A = 1f

    private fun isAmp(s: PackSignal) = s.confirmed && !s.isBit && s.unit == "A"
    private fun title(s: PackSignal) = s.label.removeSuffix(", measured").removeSuffix(" solenoid")
    private fun key(s: PackSignal) = title(s).removeSuffix(" clutch").lowercase()

    /** The transmission page with confirmed solenoid currents, if the pack has one. */
    fun job(pack: Pack?): Pair<PackModule, PackPage>? {
        for (m in pack?.modules.orEmpty()) if (m.name.contains("transmission", true)) for (p in m.pages) if (p.signals.any(::isAmp)) return m to p
        return null
    }

    /** The panel's values from a whole answer; with no answer, or a short one, the solenoids are named and every value is empty. */
    fun view(page: PackPage, b: IntArray?): View {
        val whole = b?.takeIf { it.size >= page.minBytes }
        fun v(s: PackSignal) = whole?.let { s.number(it) }
        val names = LinkedHashMap<String, String>()
        val cmd = HashMap<String, Float?>()
        val meas = HashMap<String, Float?>()
        for (s in page.signals) if (isAmp(s)) {
            val k = key(s)
            if (s.label.endsWith(", measured")) meas[k] = v(s) else cmd[k] = v(s)
            // where the two labels differ the shorter one names the row
            names[k] = names[k]?.takeIf { it.length <= title(s).length } ?: title(s)
        }
        fun one(label: String, unit: String) = page.signals.firstOrNull { it.confirmed && !it.isBit && it.unit == unit && it.label == label }?.let(::v)
        return View(names.map { (k, n) -> Solenoid(n, cmd[k], meas[k]) }, one("Line pressure target", "kPa"), one("Fluid temperature sensor", "V"))
    }

    /** How far along its bar a current sits. */
    fun share(a: Float?) = ((a ?: 0f) / FULL_A).coerceIn(0f, 1f)
}

private fun spd(v: Float) = if (Prefs.imperial) "${(v * 0.621371f).toInt()} mph" else "${v.toInt()} km/h"
private fun ordinal(i: Int) = when (i + 1) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${i + 1}th" }
private fun tone(l: Int) = when (l) { 0 -> Good; 1 -> Warn; 2 -> Bad; else -> tc(0xFFD5DAE1) }

@Composable
private fun Line(label: String, value: String, color: Color = Color.White, spec: String? = null) {
    // the note sits beside the name, so every value ends at the same right edge
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 15.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (!spec.isNullOrEmpty()) Text("   $spec", fontSize = 12.sp, color = Dim, maxLines = 1)
        }
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = color, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
    }
}

/** The Now panel's lower part on a vehicle whose transmission computer reports its solenoids (docs/CHECKS.md 4a). */
@Composable
private fun ColumnScope.ShiftNow(page: PackPage, n: Trans.Now?) {
    // values only while the link is up: a dropped connection must not leave the last answer on screen
    val v = Trans.shifting?.takeIf { Obd.live } ?: ShiftRules.view(page, null)
    Line("Converter slip", if (n != null && n.gear >= 0) "${n.slipRpm} rpm" else "—", if (n?.locked == true) Good else Color.White)
    Text("Solenoid amps  ·  tick = commanded", fontSize = 11.sp, color = Dim, modifier = Modifier.padding(top = 5.dp, bottom = 2.dp), maxLines = 1)
    v.solenoids.forEach { s ->
        Row(Modifier.fillMaxWidth().height(19.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, fontSize = 13.sp, lineHeight = 15.sp, color = Dim, modifier = Modifier.width(132.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(2.dp)).background(tc(0x1AFFFFFF))) {
                Box(Modifier.fillMaxWidth(ShiftRules.share(s.measured)).fillMaxHeight().background(Look.Soft))
                if (s.commanded != null) Box(Modifier.fillMaxWidth(ShiftRules.share(s.commanded)).fillMaxHeight()) {
                    Box(Modifier.align(Alignment.CenterEnd).width(2.dp).fillMaxHeight().background(Color.White))
                }
            }
            Text(s.measured?.let { "%.2f A".format(it) } ?: "  —   ", fontSize = 13.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
        }
    }
    Spacer(Modifier.height(3.dp))
    Line("Line pressure target", v.lineKpa?.let { if (Prefs.imperial) "${(it * 0.145038f).toInt()} psi" else "${it.toInt()} kPa" } ?: "—")
    // degrees are not confirmed (docs/CHECKS.md 4a), so the sensor voltage is all that is shown
    Line("Fluid sensor (no °C yet)", v.fluidV?.let { "%.2f V".format(it) } ?: "—")
    Spacer(Modifier.weight(1f))
    Trans.shiftNote?.let { Text(it, fontSize = 13.sp, color = Warn, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 6.dp)) }
}

/** The Now panel while the page reads the transmission computer itself. */
@Composable
private fun ColumnScope.DirectNow(box: Trans.Box?) {
    val t = Trans.tcm
    val g = t?.gear(box) ?: -1
    val moving = (t?.outputRpm ?: 0) > 0
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (t == null) "—" else if (g < 0) "–" else ordinal(g), fontSize = 64.sp, fontWeight = FontWeight.Bold, lineHeight = 66.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            when { t == null -> "Waking the transmission computer"; !moving -> "Stopped"; t.lockOn -> "Lock-up applied"; t.lockPart -> "Lock-up part on"; else -> "Converter open" },
            fontSize = 18.sp, color = if (t?.lockOn == true) Good else tc(0xFFD5DAE1), modifier = Modifier.padding(bottom = 14.dp), maxLines = 1,
        )
    }
    if (box != null) Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        box.ratios.indices.forEach { i ->
            val on = g == i
            Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(8.dp)).background(if (on) (if (t?.lockOn == true) Good else Look.Soft) else tc(0x12FFFFFF)), contentAlignment = Alignment.Center) {
                Text("${i + 1}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (on) Color.Black else Dim)
            }
        }
    }
    val c = t?.fluidC
    Line("Fluid temperature", c?.let { "${Fmt.temp(it)}${Fmt.tempUnit}" } ?: "—", when { c == null -> Color.White; c >= 120f -> Bad; c >= 105f -> Warn; else -> Good })
    Line("Engine speed", t?.engineRpm?.let { "$it rpm" } ?: "—")
    Line("Road speed", t?.roadKmh(box)?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "—")
    Line("Converter slip", t?.slipText ?: "—", if (t?.lockOn == true) Good else Color.White)
    Line("Gear ratio", t?.ratio?.let { if (it < 0.5f) "—" else "%.2f".format(it) } ?: "—")
    Line("Lock-up solenoid", t?.lockAmps?.let { "%.2f A".format(it) } ?: "—")
    Line("Line-pressure solenoid", t?.lineAmps?.let { "%.2f A".format(it) } ?: "—")
    Spacer(Modifier.weight(1f))
    Trans.directError?.let { Text(it, fontSize = 13.sp, color = Warn, lineHeight = 17.sp) }
    Text("Stays on, and keeps recording, until you switch it off.", fontSize = 12.sp, color = Dim, lineHeight = 16.sp, maxLines = 1)
}

@Composable
fun TransPage(onClose: (() -> Unit)? = null) {
    val box = Trans.box(Cars.current)
    val n = Trans.now
    val d = Obd.data
    Surface(Modifier.fillMaxSize(), color = tc(0xFF0B0D10), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onClose != null) RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Drivetrain", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${box?.name?.replaceFirstChar { it.uppercase() } ?: "No gear data"}  ·  gear ${if (Trans.direct) "read from the transmission computer" else "calculated from engine speed and road speed"}",
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (Cars.current.id == "armada") {
                    OutlinedButton({ Trans.directError = null; Trans.direct = !Trans.direct }, enabled = Trans.direct || (Obd.live && Obd.status != ObdStatus.DEMO), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) { Text(if (Trans.direct) "Direct readings: on" else "Direct readings: off", fontSize = 16.sp, color = if (Trans.direct) Good else Color.Unspecified) }
                    Spacer(Modifier.width(10.dp))
                }
                if (onClose == null && Readings.count(Readings.jobs(Packs.forCar(Cars.current), VehicleTab.DRIVETRAIN)).first > 0) {
                    OutlinedButton({ Readings.only = VehicleTab.DRIVETRAIN; Readings.open = true }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) { Text("Readings", fontSize = 16.sp) }
                    Spacer(Modifier.width(10.dp))
                }
                OutlinedButton({ Trans.reset() }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) { Text("Reset", fontSize = 16.sp) }
            }
            Spacer(Modifier.height(10.dp))
            if (Theme.alt && !Trans.direct) ThemedTrans(box, n) else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(0.36f).fillMaxHeight().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("Now", fontSize = 12.sp, color = Dim)
                    val shiftPage = ShiftRules.job(Packs.forCar(Cars.current))?.second
                    if (Trans.direct) DirectNow(box) else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(if (n == null) "—" else if (n.gear < 0) "–" else ordinal(n.gear), fontSize = if (shiftPage != null) 44.sp else 64.sp, fontWeight = FontWeight.Bold, lineHeight = if (shiftPage != null) 46.sp else 66.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            when { !Obd.live -> "Not connected"; n == null -> "Waiting for speed"; else -> n.state },
                            fontSize = 18.sp, color = if (n?.locked == true) Good else tc(0xFFD5DAE1), modifier = Modifier.padding(bottom = if (shiftPage != null) 8.dp else 14.dp), maxLines = 1,
                        )
                    }
                    if (box != null) Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = if (shiftPage != null) 4.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        box.ratios.indices.forEach { i ->
                            val on = n?.gear == i
                            Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(8.dp)).background(if (on) (if (n?.locked == true) Good else Look.Soft) else tc(0x12FFFFFF)), contentAlignment = Alignment.Center) {
                                Text("${i + 1}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (on) Color.Black else Dim)
                            }
                        }
                    }
                    if (shiftPage != null) ShiftNow(shiftPage, n) else {
                        Line("Engine speed", d.rpm?.let { "${it.toInt()} rpm" } ?: "—")
                        Line("Road speed", d.speedKmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "—")
                        Line("Throttle", d.throttlePct?.let { "${it.toInt()}%" } ?: "—")
                        Line("Locked speed, this gear", if (n != null && n.gear >= 0) "${n.lockedRpm} rpm" else "—")
                        Line("Converter slip", if (n != null && n.gear >= 0) "${n.slipRpm} rpm" else "—", if (n?.locked == true) Good else Color.White)
                        Spacer(Modifier.weight(1f))
                    }
                    Trans.directError?.let { Text(it, fontSize = 13.sp, color = Warn, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                    if (shiftPage == null) Text(
                        "Gear ratios, axle and tire size are the factory figures for this truck. Different tires move every number here.",
                        fontSize = 12.sp, color = Dim, lineHeight = 16.sp,
                    )
                    }
                }
                Column(Modifier.weight(0.64f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(if (Trans.direct) "Checks  ·  paused while direct readings are on" else "Checks  ·  since the app started", fontSize = 12.sp, color = Dim)
                        val f = Trans.findings()
                        f.forEach { Line(it.label, it.value, tone(it.level), it.spec) }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            Trans.conclusion(f), fontSize = 13.5.sp, lineHeight = 18.sp, color = Look.Soft,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Look.Chosen).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text("Recent shifts", fontSize = 12.sp, color = Dim)
                        if (Trans.shifts.isEmpty()) Text("None yet.", fontSize = 14.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                        Trans.shifts.take(5).forEach { s ->
                            Line(
                                "${ordinal(s.from)} → ${ordinal(s.to)}   ${android.text.format.DateFormat.format("h:mm:ss", s.at)}",
                                "${s.rpm} rpm  ${s.throttle}%",
                                if (s.flareRpm > 0) Bad else Color.White,
                                if (s.flareRpm > 0) "flare +${s.flareRpm} rpm" else if (s.to > s.from) "clean" else "downshift",
                            )
                        }
                        // with few shifts listed there is room for the rear-drive driveline
                        if (Trans.shifts.size <= 2 && EngineRules.art(Cars.current) != null) PartArt(R.drawable.part_driveline_lines, R.drawable.part_driveline_fill, 1500f / 822f, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp))
                    }
                }
            }
        }
    }
}

/**
 * The Drivetrain page's body as the Green and Olive mockups lay it out: the gear large on its own block with the rest of
 * the Now readings under it; six readings, the checks and the last shifts beside it. The same figures and the same
 * checks as the Classic page (docs/CHECKS.md 4), arranged differently. Direct readings keep the Classic arrangement.
 */
@Composable
private fun ColumnScope.ThemedTrans(box: Trans.Box?, n: Trans.Now?) {
    val d = Obd.data
    val live = Obd.live
    val shiftPage = ShiftRules.job(Packs.forCar(Cars.current))?.second
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(0.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shape = Look.Shape
            Row(
                Modifier.fillMaxWidth().clip(shape).then(if (Theme.blocks) Modifier.background(Theme.Green) else Modifier.background(Look.Panel).vborder(shape)).padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // no gear to show: a light dash, not an 80-point bar
                val known = n != null && n.gear >= 0
                Text(if (known) "${n!!.gear + 1}" else "—", fontSize = if (known) 80.sp else 44.sp, lineHeight = 82.sp, fontWeight = if (known) FontWeight.Bold else FontWeight.Normal, color = if (known) Color.White else Theme.Text.copy(alpha = 0.5f), maxLines = 1)
                Column(Modifier.padding(start = 18.dp)) {
                    Text("Gear", fontSize = 13.sp, color = Theme.Text.copy(alpha = 0.7f))
                    if (n != null && n.gear >= 0 && box != null) Text("${ordinal(n.gear)} of ${box.ratios.size}", fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(when { !live -> "Not connected"; n == null -> "Waiting for speed"; else -> n.state }, fontSize = 15.sp, color = if (n?.locked == true) Good else Theme.Text.copy(alpha = 0.85f), maxLines = 1)
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (shiftPage != null) ShiftNow(shiftPage, n) else {
                    Line("Locked speed, this gear", if (n != null && n.gear >= 0) "${n.lockedRpm} rpm" else "—")
                    Spacer(Modifier.height(6.dp))
                    if (EngineRules.art(Cars.current) != null) PartArt(R.drawable.part_driveline_lines, R.drawable.part_driveline_fill, 1500f / 822f, Modifier.weight(1f).fillMaxWidth()) else Spacer(Modifier.weight(1f))
                    Text("Gear ratios, axle and tire size are the factory figures for this truck. Different tires move every number here.", fontSize = 12.sp, color = Dim, lineHeight = 16.sp)
                }
                Trans.directError?.let { Text(it, fontSize = 13.sp, color = Warn, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        Column(Modifier.weight(0.6f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            Row(Modifier.fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VBig("Engine speed", d.rpm.takeIf { live }?.let { String.format(java.util.Locale.US, "%,d", it.toInt()) }, "rpm", cell, size = 26)
                VBig("Road speed", d.speedKmh.takeIf { live }?.let { "${Fmt.speed(it)}" }, Fmt.speedUnit, cell, size = 26)
                VBig("Throttle", d.throttlePct.takeIf { live }?.let { "${it.toInt()}" }, "%", cell, size = 26)
            }
            Row(Modifier.fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VBig("Converter slip", if (live && n != null && n.gear >= 0) "${n.slipRpm}" else null, "rpm", cell, tone = if (n?.locked == true) Good else Color.White, size = 26)
                VBig("Locked speed", if (live && n != null && n.gear >= 0) "${n.lockedRpm}" else null, "rpm", cell, size = 26)
                VBig("Fluid temperature", null, Fmt.tempUnit, cell, size = 26)
            }
            Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 8.dp)) {
                val f = Trans.findings()
                // the conclusion leads, so the lines under it and the last shifts both fit
                Text("Since the app started  ·  " + Trans.conclusion(f), fontSize = 12.sp, lineHeight = 16.sp, color = Look.Soft, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                f.forEach { Line(it.label, it.value, tone(it.level), it.spec) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text("Last shifts", fontSize = 12.sp, color = Dim)
                if (Trans.shifts.isEmpty()) Text("None yet.", fontSize = 14.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                Trans.shifts.take(2).forEach { s ->
                    Line(
                        "${ordinal(s.from)} to ${ordinal(s.to)}   ${android.text.format.DateFormat.format("h:mm:ss", s.at)}",
                        "${s.rpm} rpm  ${s.throttle}%",
                        if (s.flareRpm > 0) Bad else Color.White,
                        if (s.flareRpm > 0) "flare +${s.flareRpm} rpm" else if (s.to > s.from) "clean" else "downshift",
                    )
                }
            }
        }
    }
}
