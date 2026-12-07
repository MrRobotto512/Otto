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
/** [flourish]: a moment worth marking (arriving, a fill-up) gets rings spreading out behind the truck. */
class Moment(val title: String, val sub: String, val color: Color, val flourish: Boolean = false, val holdMs: Long = 4500)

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

    private val HIGH: Color get() = tc(0xFF7FB2FF)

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
        if (new.fan != null && old.fan != null && new.fan != old.fan) return Moment(if (new.fanOn) "Fan on" else "Fan off", "", Color.White)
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
            else if (b != null) {
                // the Vehicle page already shows every door and lamp on the drawing and in its rows, so no card over it.
                // The door-open-on-the-move warning below is a banner, and is shown everywhere.
                val onVehiclePage = Ui.overlay == Overlay.VEHICLE && Ui.vehicleTab == VehicleTab.OVERVIEW
                last?.let { old -> Moments.diff(old, b)?.let { if (!onVehiclePage && !Diag.testing) shown = it } }; last = b
            }
        }
    }
    LaunchedEffect(Moments.note) { Moments.note?.let { shown = it } }
    LaunchedEffect(shown) { shown?.let { delay(it.holdMs); shown = null } }
    // key off after a drive: what the trip came to
    LaunchedEffect(Unit) {
        val k = KeyOff()
        var demoDrive = false // the made-up drive keeps its name on the card even when demo is switched off to end it
        while (true) {
            delay(1000)
            val running = Obd.live && (Obd.data.rpm ?: 0f) > 400f
            if (running) demoDrive = Prefs.demo
            val t = k.step(running, Obd.tripKm, Obd.tripFuelL) ?: continue
            if (t.km < 0.05) continue // the engine ran but the truck never moved: not a trip
            val cost = if (Fuel.price() > 0f) " · about ${Fuel.money(t.fuelL / 3.78541 * Fuel.price())} of gas" else if (t.fuelL > 0.05) String.format(java.util.Locale.US, " · about %.1f gal", t.fuelL / 3.78541) else ""
            Moments.note = Moment(if (demoDrive || Prefs.demo) "Demo trip complete" else "Trip complete", "${Fmt.tripDist(t.km)} · ${Fmt.duration(t.seconds.toDouble())}$cost", Good, holdMs = 12000)
        }
    }
    LaunchedEffect(Unit) { Fuel.watch() }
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
        modifier.popIn(m).width(470.dp).height(250.dp), shape = RoundedCornerShape(22.dp), color = tc(0xF50E1116), contentColor = Color.White,
        border = BorderStroke(2.dp, m.color.copy(alpha = 0.8f)), shadowElevation = 18.dp,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(170.dp).fillMaxHeight()) {
                if (m.flourish) Rings(m, m.color, Modifier.matchParentSize())
                TruckTop(Body.data, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(m.title, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp, color = m.color)
                if (m.sub.isNotEmpty()) Text(m.sub, fontSize = 18.sp, lineHeight = 23.sp, color = tc(0xFFCDD3DB), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** The truck from above, nose up, showing what is open and lit right now. */
@Composable
fun TruckTop(b: BodyData?, modifier: Modifier) {
    TruckFromAbove(Cars.current, b, modifier.padding(vertical = 14.dp), psi = Tires.psi?.toList())
}
