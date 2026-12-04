package com.cardash.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/*
 * Moments: the dashboard reacting when something on the truck changes. The body computer's readings are
 * compared from one moment to the next; a change (a door, a lamp, the A/C) shows a card for a few seconds
 * with a picture of the truck from above in its current state. A door open while moving is a warning.
 */

/** Something that just happened on the truck. */
class Moment(val title: String, val sub: String, val color: Color)

/** Tire pressures, front-left, front-right, rear-left, rear-right, in psi. Not read from the truck yet: see the read test. */
object Tires {
    var psi by mutableStateOf<FloatArray?>(null)
    /** Progress of the body computer read test that looks for where the pressures are reported. */
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun probe() { if (Obd.live && Obd.status != ObdStatus.DEMO && !busy) { busy = true; status = "Reading the body computer…"; Obd.requestBodySweep() } }
    fun done(text: String) { status = text; busy = false }
}

object Moments {
    /** A moment from somewhere other than the body computer (a fill-up, say), shown the same way. */
    var note by mutableStateOf<Moment?>(null)

    private val HIGH = Color(0xFF7FB2FF)

    /** The most important difference between two readings of the body computer, or null when nothing worth showing changed. */
    fun diff(old: BodyData, new: BodyData): Moment? {
        val opened = new.open - old.open.toSet()
        val closed = old.open - new.open.toSet()
        if (opened.isNotEmpty()) return Moment("${opened.first()} open", if (new.open.size > 1) "${new.open.size} things open" else "", Warn)
        if (closed.isNotEmpty()) return Moment("${closed.first()} closed", if (new.open.isEmpty()) "Everything is closed" else new.open.joinToString(", ") + " still open", Good)
        val lit = new.lit - old.lit.toSet()
        val dark = old.lit - new.lit.toSet()
        if (lit.isNotEmpty()) return Moment("${lit.first()} on", "", if (lit.first() == "High beams") HIGH else Color.White)
        if (dark.isNotEmpty()) return Moment("${dark.first()} off", if (new.lit.isEmpty()) "All lamps off" else new.lit.joinToString(", ") + " on", Dim)
        // No card for the A/C: the body computer's A/C signal follows the compressor being asked for, which the climate
        // control switches on and off by itself every minute or so. It is not the driver pressing the button.
        if (new.fanOn != old.fanOn) return Moment(if (new.fanOn) "Fan on" else "Fan off", "", Color.White)
        return null
    }
}

/** Watches the body computer and shows the moment card; sits over the whole dashboard. */
@Composable
fun MomentLayer(modifier: Modifier) {
    var shown by remember { mutableStateOf<Moment?>(null) }
    LaunchedEffect(Unit) {
        var last: BodyData? = null
        snapshotFlow { Body.data to Obd.live }.collect { (b, live) ->
            if (!live) last = null // a new connection starts fresh: no card for what changed while the tablet was away
            else if (b != null) { last?.let { old -> Moments.diff(old, b)?.let { shown = it } }; last = b }
        }
    }
    LaunchedEffect(Moments.note) { Moments.note?.let { shown = it } }
    LaunchedEffect(shown) { if (shown != null) { delay(4500); shown = null } }
    // a door open on the move: three seconds above walking pace
    LaunchedEffect(Unit) {
        var secs = 0
        var warned: String? = null
        while (true) {
            delay(1000)
            val open = Body.data?.open?.firstOrNull()
            val moving = (currentSpeed().first ?: 0f) > 8f
            if (open != null && moving && Obd.live) {
                if (++secs >= 3 && warned == null) {
                    warned = "$open is open"
                    Health.raise(HealthNote(2, warned!!, "Stop when it is safe and close it."), "Warning. The ${open.lowercase()} is open.")
                }
            } else { secs = 0; if (open == null) warned?.let { Health.clear(it); warned = null } }
        }
    }
    val m = shown ?: return
    Surface(
        modifier.width(470.dp).height(250.dp), shape = RoundedCornerShape(22.dp), color = Color(0xF50E1116), contentColor = Color.White,
        border = BorderStroke(2.dp, m.color.copy(alpha = 0.8f)), shadowElevation = 18.dp,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            TruckTop(Body.data, Modifier.width(170.dp).fillMaxHeight())
            Spacer(Modifier.width(16.dp))
            Column {
                Text(m.title, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp, color = m.color)
                if (m.sub.isNotEmpty()) Text(m.sub, fontSize = 18.sp, lineHeight = 23.sp, color = Color(0xFFCDD3DB), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** The truck from above, nose up, showing what is open and lit right now. */
@Composable
fun TruckTop(b: BodyData?, modifier: Modifier) {
    val car = Cars.current
    val psi = Tires.psi
    Canvas(modifier) {
        val len = size.height * 0.64f
        val wid = minOf(len * 0.42f, size.width * 0.52f)
        val cx = size.width / 2
        val top = size.height * 0.27f
        val xl = cx - wid / 2; val xr = cx + wid / 2
        fun y(f: Float) = top + len * f
        val open = b?.open ?: emptyList()
        val lit = b?.lit ?: emptyList()

        // ---- lamps first, so the beams sit under the truck
        fun beam(reach: Float, spread: Float, c: Color) {
            for (x in listOf(xl + wid * 0.2f, xr - wid * 0.2f)) {
                val p = Path().apply { moveTo(x - wid * 0.1f, top + len * 0.02f); lineTo(x + wid * 0.1f, top + len * 0.02f); lineTo(x + wid * spread, top - len * reach); lineTo(x - wid * spread, top - len * reach); close() }
                drawPath(p, Brush.verticalGradient(listOf(Color.Transparent, c), startY = top - len * reach, endY = top))
            }
        }
        if ("High beams" in lit) beam(0.40f, 0.34f, Color(0xB37FB2FF))
        if ("Headlights" in lit) beam(0.24f, 0.30f, Color(0x99FFF1C2))
        if ("Fog lights" in lit) beam(0.10f, 0.42f, Color(0x80FFE9A8))

        // ---- tires
        val tw = wid * 0.16f; val th = len * 0.16f
        val spots = listOf(xl - tw * 0.55f to y(0.12f), xr - tw * 0.45f to y(0.12f), xl - tw * 0.55f to y(0.70f), xr - tw * 0.45f to y(0.70f))
        spots.forEachIndexed { i, (x, yy) ->
            val p = psi?.getOrNull(i)
            val c = when { p == null -> Color(0xFF2B313A); p < 28f -> Bad; p < 31f -> Warn; else -> Good }
            drawRoundRect(c, Offset(x, yy), Size(tw, th), CornerRadius(tw * 0.3f))
        }

        // ---- body
        val paint = Color(car.body.red * 0.75f + 0.06f, car.body.green * 0.75f + 0.06f, car.body.blue * 0.75f + 0.08f)
        drawRoundRect(paint, Offset(xl, top), Size(wid, len), CornerRadius(wid * 0.2f))
        drawRoundRect(Color(0xFF8A94A6), Offset(xl, top), Size(wid, len), CornerRadius(wid * 0.2f), style = Stroke(1.5.dp.toPx()))
        val glass = Color(0xFF10161E)
        // windshield, roof glass line, rear window
        drawPath(Path().apply { moveTo(xl + wid * 0.10f, y(0.30f)); lineTo(xr - wid * 0.10f, y(0.30f)); lineTo(xr - wid * 0.16f, y(0.39f)); lineTo(xl + wid * 0.16f, y(0.39f)); close() }, glass)
        drawPath(Path().apply { moveTo(xl + wid * 0.16f, y(0.86f)); lineTo(xr - wid * 0.16f, y(0.86f)); lineTo(xr - wid * 0.11f, y(0.92f)); lineTo(xl + wid * 0.11f, y(0.92f)); close() }, glass)
        for (x in listOf(xl + wid * 0.07f, xr - wid * 0.07f)) drawLine(glass, Offset(x, y(0.40f)), Offset(x, y(0.84f)), wid * 0.05f, cap = StrokeCap.Round)
        // hood and tailgate when open
        if ("Hood" in open) drawRoundRect(Warn, Offset(xl + wid * 0.08f, y(0.03f)), Size(wid * 0.84f, len * 0.24f), CornerRadius(wid * 0.12f), style = Stroke(3.dp.toPx()))
        if ("Tailgate" in open) drawLine(Warn, Offset(xl + wid * 0.08f, y(1.04f)), Offset(xr - wid * 0.08f, y(1.04f)), wid * 0.09f, cap = StrokeCap.Round)

        // ---- doors: a seam when shut, swung out on its front hinge when open
        fun door(name: String, left: Boolean, from: Float, to: Float) {
            val x = if (left) xl else xr
            val hinge = Offset(x, y(from))
            val l = len * (to - from)
            if (name in open) {
                val a = Math.toRadians(58.0)
                val end = Offset(x + (if (left) -1 else 1) * l * sin(a).toFloat(), y(from) + l * cos(a).toFloat())
                drawPath(Path().apply { moveTo(hinge.x, hinge.y); lineTo(end.x, end.y); lineTo(x, y(to)); close() }, Warn.copy(alpha = 0.22f))
                drawLine(Warn, hinge, end, wid * 0.08f, cap = StrokeCap.Round)
            } else drawLine(Color(0x668A94A6), Offset(x, y(from) + l * 0.06f), Offset(x, y(to) - l * 0.06f), 2.dp.toPx())
        }
        door("Driver door", true, 0.36f, 0.58f); door("Passenger door", false, 0.36f, 0.58f)
        door("Rear left door", true, 0.59f, 0.79f); door("Rear right door", false, 0.59f, 0.79f)

        // ---- corner lamps: turn signals, parking lights, tail lamps
        val r = wid * 0.07f
        if (b?.leftTurn == true) { drawCircle(Color(0xFFFFB02E), r * 1.5f, Offset(xl + r, y(0.03f))); drawCircle(Color(0xFFFFB02E), r * 1.5f, Offset(xl + r, y(0.97f))) }
        if (b?.rightTurn == true) { drawCircle(Color(0xFFFFB02E), r * 1.5f, Offset(xr - r, y(0.03f))); drawCircle(Color(0xFFFFB02E), r * 1.5f, Offset(xr - r, y(0.97f))) }
        val tail = if (lit.isNotEmpty()) Color(0xFFFF4B3E) else Color(0xFF7A2A26)
        drawLine(tail, Offset(xl + wid * 0.10f, y(0.985f)), Offset(xl + wid * 0.30f, y(0.985f)), wid * 0.05f, cap = StrokeCap.Round)
        drawLine(tail, Offset(xr - wid * 0.30f, y(0.985f)), Offset(xr - wid * 0.10f, y(0.985f)), wid * 0.05f, cap = StrokeCap.Round)
        val head = if (lit.isNotEmpty()) Color(0xFFFFF1C2) else Color(0xFF8A8672)
        drawLine(head, Offset(xl + wid * 0.10f, y(0.015f)), Offset(xl + wid * 0.30f, y(0.015f)), wid * 0.05f, cap = StrokeCap.Round)
        drawLine(head, Offset(xr - wid * 0.30f, y(0.015f)), Offset(xr - wid * 0.10f, y(0.015f)), wid * 0.05f, cap = StrokeCap.Round)
    }
}
