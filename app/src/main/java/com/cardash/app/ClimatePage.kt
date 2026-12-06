package com.cardash.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One line of the climate page: what it is, what was read, and where the reading came from. Null value = not read. */
class ClimateFact(val label: String, val value: String?, val source: String)

/** What the climate page shows, worked out apart from the drawing so it can be tested. Nothing here is guessed. */
object ClimateRules {
    /**
     * [fanOn] and [acOn] are the body computer's on/off flags (null when that computer is not read on this vehicle),
     * [fanSpeed] the climate module's own figure, [ambientC] the engine computer's outside-air sensor and
     * [weatherC] the forecast service's temperature for the area.
     */
    fun facts(fanOn: Boolean?, acOn: Boolean?, fanSpeed: Int?, ambientC: Float?, weatherC: Float?, sensors: Map<String, Float>? = null, temp: (Float) -> String): List<ClimateFact> = listOfNotNull(
        ClimateFact("A/C", acOn?.let { if (it) "On" else "Off" }, if (acOn != null) "Compressor request, body computer" else "Not read on this vehicle yet"),
        ClimateFact("Fan", fanSpeed?.let { "Speed $it" } ?: fanOn?.let { if (it) "On" else "Off" }, when { fanSpeed != null -> "Climate module"; fanOn != null -> "On or off only, body computer"; else -> "Not read on this vehicle yet" }),
        ClimateFact("Air to", null, "Not read yet"),
        ClimateFact("Recirculate", null, "Not read yet"),
        (sensors?.get("temp.outside") ?: ambientC ?: weatherC).let { c -> ClimateFact("Outside", c?.let(temp), when { sensors?.get("temp.outside") != null -> "Climate module"; ambientC != null -> "The vehicle's own sensor"; weatherC != null -> "Weather service, not the vehicle"; else -> "Not known" }) },
        // the cabin and sunlight lines are only there on a vehicle whose climate module is read for them
        sensors?.get("temp.cabin")?.let { ClimateFact("Cabin", temp(it), "Climate module") },
        sensors?.get("sun.driver")?.let { d -> ClimateFact("Sun", sensors["sun.passenger"]?.let { p -> "${d.toInt()} / ${p.toInt()} W/m²" } ?: "${d.toInt()} W/m²", if (sensors["sun.passenger"] != null) "Driver / passenger side, climate module" else "Climate module") },
    )

    /** The colour a set temperature is shown in, cold blue through to hot red, as 0xAARRGGBB. */
    fun tint(c: Float): Long = when {
        c < 19.5f -> 0xFF63B3FF
        c < 21.5f -> 0xFF9CC9FF
        c < 23.5f -> 0xFFFFD9A8
        c < 25.5f -> 0xFFFFAB6B
        else -> 0xFFFF6B5A
    }

    /** How many of the seven fan bars are lit: the module's speed when it is read, none when only on/off is known. */
    fun fanBars(fanSpeed: Int?): Int = (fanSpeed ?: 0).coerceIn(0, 7)

    /**
     * The line under the dash drawing: where the air is going. Outlets are named only when the vehicle reported the
     * setting; a fan known to be running with no setting read says exactly that.
     */
    fun airText(mode: AirMode?, moving: Boolean, fanKnown: Boolean): String = when {
        mode != null && moving -> "Air to ${mode.label}"
        mode != null && fanKnown -> "Fan off  ·  set to ${mode.label}"
        mode != null -> "Set to ${mode.label}"
        moving -> "Fan is on  ·  which vents is not read on this vehicle yet"
        else -> "Which vents are blowing is not read on this vehicle yet"
    }

    /** The air direction demo mode shows at a given step: each one in turn. */
    fun demoMode(step: Int): AirMode = AirMode.entries[((step % AirMode.entries.size) + AirMode.entries.size) % AirMode.entries.size]

    /** Air is drawn moving only when the fan is known to be running. */
    fun airMoving(fanOn: Boolean?, fanSpeed: Int?): Boolean = if (fanSpeed != null) fanSpeed > 0 else fanOn == true
}

private val Ghost = Color(0xFF4A515C)
private val Neutral = Color(0xFFB9D6FF)

/**
 * Climate, on a page of its own, built around the cabin seen from above. Display only: every figure and every lit
 * control is one the vehicle reported. A control whose state was not read is ghosted, and no air is drawn unless the
 * fan is known to be running. The plus, minus and switch shapes are where the controls planned later will work;
 * nothing here sends anything to the vehicle.
 */
@Composable
fun ClimateOverlay(onClose: () -> Unit) {
    val car = Cars.current
    val c = Climate.shown()
    val demo = Obd.status == ObdStatus.DEMO
    val body = Body.data
    val facts = ClimateRules.facts(c?.fanOn ?: body?.fan, c?.ac ?: body?.ac, c?.fan, if (Obd.live) Obd.data.ambientC else null, Weather.tempC, if (demo) null else Climate.sensors) { "${Fmt.temp(it)}${Fmt.tempUnit}" }
    val moving = ClimateRules.airMoving(c?.fanOn ?: body?.fan, c?.fan)
    androidx.compose.runtime.DisposableEffect(Unit) { Climate.watching = true; onDispose { Climate.watching = false } }
    // demo mode steps through every air direction so each can be seen; otherwise only what the vehicle reported
    val step by produceState(0, demo) { while (demo) { delay(4000); value++ } }
    val mode = if (demo) ClimateRules.demoMode(step) else c?.mode
    // outside, then the cabin and sunlight the climate module measures on a vehicle where it is read for them
    val outside = (listOfNotNull(facts[4].value?.let { "Outside $it" + if (facts[4].source.startsWith("Weather")) "  ·  weather service" else "" }) +
        facts.drop(5).mapNotNull { f -> f.value?.let { "${f.label} $it" } }).joinToString("  ·  ").ifEmpty { null }
    val rear = if (car.rearClimate) "Rear" + (Climate.rearNote(car.id)?.let { " · $it" } ?: "") + (c?.rearC?.let { "  ${Fmt.temp(it)}${Fmt.tempUnit}" } ?: "") else null
    Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0C10), contentColor = Color.White) {
        val art = DASHES[car.id]
        if (art != null) Column(Modifier.padding(horizontal = 28.dp, vertical = 16.dp)) {
            // the vehicle's own dash, seen from the seats, whole, so the windshield, the face vents and the footwells all show
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZoneSide("Driver", c?.driverC, Modifier.width(150.dp), "Auto", c?.auto)
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.aspectRatio(art.aspect)) {
                            Image(painterResource(art.image), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(Color(0xFFD3DCE9)), alpha = 0.92f)
                            DashAir(art, moving, mode, c?.driverC, c?.passengerC, c?.fan)
                        }
                    }
                    Text(
                        if (c?.off == true && !demo) "Climate is off" else ClimateRules.airText(mode, moving, c?.fan != null || c?.fanOn != null || body?.fan != null),
                        fontSize = 15.sp, color = if (mode != null && moving) Color.White else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                ZoneSide("Passenger", c?.passengerC, Modifier.width(150.dp), "Dual", c?.dual)
            }
            // the rear panel drawn here is the Armada's own; another vehicle's rear zone is one line
            if (car.id == "armada") RearRow(c?.rearC, if (demo) null else Climate.rearDial)
            else rear?.let { Text(it, fontSize = 13.sp, color = Dim, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp)) }
            Controls(car, c, body, facts, moving, demo, outside, mode)
        } else Column(Modifier.padding(horizontal = 28.dp, vertical = 16.dp)) {
            // no header: the dock closes the page, and the outside temperature sits at the end of the fan row
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZoneSide("Driver", c?.driverC, Modifier.width(230.dp))
                Box(Modifier.weight(1f).fillMaxHeight().padding(top = 2.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxSize().padding(bottom = 22.dp)) {
                    TruckFromAbove(car, null, Modifier.fillMaxSize())
                    AirStreams(moving, c?.driverC, c?.passengerC, if (car.rearClimate) c?.rearC else null, car.rearClimate, c?.fan)
                    }
                    rear?.let { Text(it, fontSize = 13.sp, color = Dim, modifier = Modifier.align(Alignment.BottomCenter)) }
                }
                ZoneSide("Passenger", c?.passengerC, Modifier.width(230.dp))
            }
            Controls(car, c, body, facts, moving, demo, outside, mode)
        }
    }
}

/**
 * The Armada's rear zone, laid out as its own panel is: a fan dial that starts at 0, three air-direction buttons
 * (upper vents, upper vents and floor, floor), and a temperature dial that pushes for "rear control". Only the
 * temperature can be shown, and only once it is read; the rest are ghosted shapes of what the panel has.
 */
@Composable
private fun RearRow(rearC: Float?, dial: Float?) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Rear", fontSize = 15.sp, color = Dim, modifier = Modifier.width(44.dp))
        val items = listOf("Fan  —" to false, (rearC?.let { "Temp  ${Fmt.temp(it)}${Fmt.tempUnit}" } ?: "Temp  —") to (rearC != null), "Upper vents" to false, "Upper and floor" to false, "Floor" to false, "Rear control" to false)
        for ((n, item) in items.withIndex()) if (n == 1 && dial != null && rearC == null) Row(
            Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(Card).border(1.dp, Color(0xFF232A34), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // the dial has no numbers, so its place between cold and hot is shown, not a temperature
            Text("Temp", fontSize = 14.sp, color = Color.White)
            BoxWithConstraints(Modifier.weight(1f).padding(start = 10.dp).height(10.dp)) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)).background(Brush.horizontalGradient(listOf(Color(0xFF63B3FF), Color(0xFF3A4150), Color(0xFFFF6B5A)))))
                Box(Modifier.offset(x = (maxWidth - 6.dp) * dial.coerceIn(0f, 1f), y = (-4).dp).width(6.dp).height(18.dp).clip(RoundedCornerShape(3.dp)).background(Color.White))
            }
        } else { val (label, known) = item; Box(
            Modifier.weight(1f).height(40.dp).alpha(if (known) 1f else 0.38f).clip(RoundedCornerShape(12.dp)).background(Card).border(1.dp, Color(0xFF232A34), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Text(label, fontSize = 14.sp, color = if (known) Color.White else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    }
}

/**
 * A setting changed on the vehicle's own controls while another page is showing: what changed, large, over the rest of
 * the settings, at the top of the screen for four seconds after the last change. Tapping it opens the Climate page.
 */
@Composable
fun ClimatePopup(modifier: Modifier) {
    val p = Climate.pop ?: return
    androidx.compose.runtime.LaunchedEffect(p.seq) { delay(4000); if (Climate.pop?.seq == p.seq) Climate.pop = null }
    if (Ui.overlay == Overlay.CLIMATE) return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape)
            .clickable { Climate.pop = null; Ui.overlay = Overlay.CLIMATE }.padding(horizontal = 26.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Air, null, Modifier.size(40.dp), tint = Accent)
        Spacer(Modifier.width(18.dp))
        Column {
            Text(p.what.take(2).joinToString("  ·  "), fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
            if (p.rest.isNotEmpty()) Text(p.rest, fontSize = 16.sp, color = Dim, maxLines = 1)
        }
    }
}

/** Width over height of the dash drawing. */
/** A face vent's box in a dash drawing, as fractions of it; its air leans toward the seat it serves. */
private class DashVent(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val lean: Float, val driver: Boolean)

/**
 * A vehicle's own dash drawing and where its air comes out, all as fractions of the drawing: the face vents, the
 * height of the dash top the defrost air rises from, and where the air drops into each footwell.
 */
private class DashArt(val image: Int, val aspect: Float, val vents: List<DashVent>, val defrostY: Float, val driverFeetX: Float, val driverFeetY: Float, val passengerFeetX: Float, val passengerFeetY: Float)

private val DASHES = mapOf(
    "armada" to DashArt(R.drawable.armada_dash, 937f / 552f, listOf(
        DashVent(0.023f, 0.353f, 0.077f, 0.543f, 1f, true), DashVent(0.414f, 0.332f, 0.454f, 0.444f, -1f, true),
        DashVent(0.613f, 0.326f, 0.652f, 0.435f, 1f, false), DashVent(0.924f, 0.322f, 0.969f, 0.480f, -1f, false),
    ), 0.165f, 0.19f, 0.70f, 0.68f, 0.66f),
    "qx56" to DashArt(R.drawable.qx56_dash, 1376f / 768f, listOf(
        DashVent(0.107f, 0.370f, 0.139f, 0.500f, 1f, true), DashVent(0.420f, 0.300f, 0.450f, 0.392f, -1f, true),
        DashVent(0.559f, 0.300f, 0.589f, 0.392f, 1f, false), DashVent(0.836f, 0.349f, 0.905f, 0.501f, -1f, false),
    ), 0.245f, 0.23f, 0.72f, 0.64f, 0.71f),
)

/** The fan bar, the row of switches and the small print: the same on every vehicle. [aside] is a short note at the end of the fan row. */
@Composable
private fun Controls(car: Car, c: ClimateState?, body: BodyData?, facts: List<ClimateFact>, moving: Boolean, demo: Boolean, aside: String?, mode: AirMode?) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Air, null, Modifier.size(24.dp), tint = if (moving) Color.White else Ghost)
        Icon(Icons.Filled.Remove, null, Modifier.padding(start = 10.dp).size(20.dp).alpha(0.3f), tint = Color(0xFFD5DAE1))
        Row(Modifier.weight(1f).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val lit = ClimateRules.fanBars(c?.fan)
            repeat(7) { i -> Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(if (i < lit) Accent else Color(0xFF1B2129))) }
        }
        Icon(Icons.Filled.Add, null, Modifier.padding(end = 10.dp).size(20.dp).alpha(0.3f), tint = Color(0xFFD5DAE1))
        Text(facts[1].value?.let { if (it.startsWith("Speed")) "Fan ${c?.fan}" else "Fan ${it.lowercase()}" } ?: "Fan —", fontSize = 15.sp, color = if (facts[1].value == null) Ghost else Color.White, modifier = Modifier.width(76.dp))
        aside?.let { Text(it, fontSize = 15.sp, color = Dim, maxLines = 1) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (car.id == "armada") {
            // the buttons of the Armada's own panel; Auto and Dual are pushes of its two dials and sit under the temperatures
            Switch("A/C", c?.ac ?: body?.ac)
            Switch("Front defrost", mode?.defrost)
            Switch("Rear defrost", if (demo) null else Climate.rearDefrost)
            Switch("Recirculate", c?.recirc)
            Switch("Mode", null)
            Switch("Off", c?.off)
        } else {
            Switch("Auto", null)
            Switch("A/C", body?.ac)
            Switch("Recirculate", null)
            Switch("Front defrost", mode?.defrost)
            Switch("Rear defrost", null)
            if (car.rearClimate) Switch("Rear air", null)
        }
    }
    Text(
        listOfNotNull(
            if (demo) "Demo: made-up settings, each air direction in turn." else null,
            "Ghosted: not reported yet.",
            "Display only: Otto does not change the climate.",
            Climate.status,
        ).joinToString("  "),
        fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
    )
}

/**
 * Air on the dash drawing, from the outlets that are blowing and no others: up the windshield for defrost, out of the
 * four face vents, and down into the footwells. The driver's side is in the colour of the driver's set temperature and
 * the passenger's in theirs (a neutral tone when not read); defrost air is drawn neutral. Nothing is drawn unless the
 * fan is known to be running and the vehicle reported where the air is sent. Faster with a higher fan speed.
 * Places are fractions of the drawing.
 */
@Composable
private fun DashAir(art: DashArt, moving: Boolean, mode: AirMode?, driverC: Float?, passengerC: Float?, fan: Int?) {
    if (!moving || mode == null) return
    val t = rememberInfiniteTransition(label = "air")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200 - (fan ?: 3).coerceIn(1, 7) * 220, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val left by animateColorAsState(driverC?.let { Color(ClimateRules.tint(it)) } ?: Neutral, tween(600), label = "l")
    val right by animateColorAsState(passengerC?.let { Color(ClimateRules.tint(it)) } ?: Neutral, tween(600), label = "r")
    val face by androidx.compose.animation.core.animateFloatAsState(if (mode.face) 1f else 0f, tween(500), label = "face")
    val feet by androidx.compose.animation.core.animateFloatAsState(if (mode.feet) 1f else 0f, tween(500), label = "feet")
    val defrost by androidx.compose.animation.core.animateFloatAsState(if (mode.defrost) 1f else 0f, tween(500), label = "defrost")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val dash = h * 0.024f
        val effect = PathEffect.dashPathEffect(floatArrayOf(dash, dash * 1.4f), -phase * dash * 2.4f)
        fun line(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, color: Color, a: Float) {
            if (a <= 0.01f) return
            val p = Path().apply { moveTo(x0 * w, y0 * h); quadraticBezierTo(cx * w, cy * h, x1 * w, y1 * h) }
            drawPath(p, color.copy(alpha = 0.92f * a), style = Stroke(h * 0.011f, cap = StrokeCap.Round, pathEffect = effect))
        }
        // a face vent: its box in the drawing glows, and its air leans toward the seat it serves
        fun vent(x0: Float, y0: Float, x1: Float, y1: Float, lean: Float, color: Color) {
            if (face <= 0.01f) return
            drawRoundRect(color.copy(alpha = 0.34f * face), Offset(x0 * w, y0 * h), androidx.compose.ui.geometry.Size((x1 - x0) * w, (y1 - y0) * h), androidx.compose.ui.geometry.CornerRadius(h * 0.012f))
            val cx = (x0 + x1) / 2; val by = y1 + 0.012f
            for (i in 0..2) {
                val sx = x0 + (x1 - x0) * (0.2f + 0.3f * i); val ex = cx + lean * (0.03f + 0.035f * i)
                line(sx, by, sx, by + 0.08f, ex, by + 0.15f, color, face)
            }
        }
        for (v in art.vents) vent(v.x0, v.y0, v.x1, v.y1, v.lean, if (v.driver) left else right)
        // defrost: up the windshield from the top of the dash, fanning outward
        for (i in 0..6) {
            val x = 0.17f + 0.11f * i; val out = (x - 0.5f) * 0.18f
            val y = art.defrostY; line(x, y, x, y * 0.6f, x + out, y * 0.15f, Neutral, defrost)
        }
        // feet: down into each footwell from under the dash
        for (i in 0..2) {
            val dx = art.driverFeetX + 0.065f * i; val dy = art.driverFeetY; line(dx, dy, dx, dy + 0.10f, dx - 0.02f + 0.02f * i, dy + 0.23f, left, feet)
            val px = art.passengerFeetX + 0.065f * i; val py = art.passengerFeetY; line(px, py, px, py + 0.10f, px - 0.02f + 0.02f * i, py + 0.23f, right, feet)
        }
    }
}

/** A zone's set temperature, large and in the colour of its warmth, over the shapes of its plus and minus. */
@Composable
private fun ZoneSide(name: String, setC: Float?, modifier: Modifier, push: String? = null, pushOn: Boolean? = null) {
    val tint by animateColorAsState(setC?.let { Color(ClimateRules.tint(it)) } ?: Ghost, tween(600), label = "tint")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, fontSize = 16.sp, color = Dim)
        Row(verticalAlignment = Alignment.Top) {
            Text(setC?.let { Fmt.temp(it) } ?: "—", fontSize = 92.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
            if (setC != null) Text("°", fontSize = 44.sp, color = tint, modifier = Modifier.padding(top = 14.dp))
        }
        // the shapes of the controls planned later; they do nothing yet, and are drawn faint to say so
        Row(Modifier.alpha(0.3f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            for (icon in listOf(Icons.Filled.Remove, Icons.Filled.Add)) Box(Modifier.size(64.dp).clip(CircleShape).border(1.dp, Color(0xFF3A4150), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(30.dp), tint = Color(0xFFD5DAE1))
            }
        }
        // what pushing this zone's dial does on the vehicle's own panel: lit when reported on, ghosted when not read
        if (push != null) Box(
            Modifier.padding(top = 14.dp).width(146.dp).height(44.dp).alpha(if (pushOn == null) 0.38f else 1f).clip(RoundedCornerShape(14.dp)).background(if (pushOn == true) Color(0xFF12305E) else Card)
                .border(1.dp, if (pushOn == true) Accent else Color(0xFF232A34), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) { Text(push, fontSize = 15.sp, color = if (pushOn == true) Color.White else Dim, maxLines = 1) }
    }
}

/** One switch of the row: lit when the vehicle reports it on, plain when it reports it off, ghosted when not read. */
@Composable
private fun RowScope.Switch(label: String, on: Boolean?) {
    val bg by animateColorAsState(if (on == true) Color(0xFF12305E) else Card, tween(300), label = "switch")
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.weight(1f).height(58.dp).alpha(if (on == null) 0.38f else 1f).clip(shape).background(bg).border(1.dp, if (on == true) Accent else Color(0xFF232A34), shape),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 15.sp, color = if (on == true) Color.White else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/**
 * Air drawn moving from the dash to the front seats, and to the rear when that zone has a temperature, in the colour
 * of each zone's set temperature (a neutral tone when that was not read). Faster with a higher fan speed.
 */
@Composable
private fun AirStreams(moving: Boolean, driverC: Float?, passengerC: Float?, rearC: Float?, rearZone: Boolean, fan: Int?) {
    if (!moving) return
    val t = rememberInfiniteTransition(label = "air")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200 - (fan ?: 3).coerceIn(1, 7) * 220, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val left by animateColorAsState(driverC?.let { Color(ClimateRules.tint(it)) } ?: Neutral, tween(600), label = "l")
    val right by animateColorAsState(passengerC?.let { Color(ClimateRules.tint(it)) } ?: Neutral, tween(600), label = "r")
    val rear by animateColorAsState(rearC?.let { Color(ClimateRules.tint(it)) } ?: Neutral, tween(600), label = "b")
    Canvas(Modifier.fillMaxSize()) {
        // the truck is drawn pointing up, as tall as the space and about half as wide
        val h = size.height; val w = h / 2.07f; val cx = size.width / 2; val top = 0f
        val dash = h * 0.035f
        val effect = PathEffect.dashPathEffect(floatArrayOf(dash, dash * 1.5f), -phase * dash * 2.5f)
        fun stream(x0: Float, y0: Float, x1: Float, y1: Float, color: Color) {
            val p = Path().apply { moveTo(cx + x0 * w, top + y0 * h); quadraticBezierTo(cx + x0 * w, top + (y0 + y1) / 2 * h, cx + x1 * w, top + y1 * h) }
            drawPath(p, color.copy(alpha = 0.9f), style = Stroke(h * 0.012f, cap = StrokeCap.Round, pathEffect = effect))
        }
        stream(-0.30f, 0.33f, -0.24f, 0.45f, left); stream(-0.13f, 0.33f, -0.18f, 0.45f, left)
        stream(0.30f, 0.33f, 0.24f, 0.45f, right); stream(0.13f, 0.33f, 0.18f, 0.45f, right)
        if (rearZone && rearC != null) { stream(-0.10f, 0.52f, -0.20f, 0.64f, rear); stream(0f, 0.52f, 0f, 0.64f, rear); stream(0.10f, 0.52f, 0.20f, 0.64f, rear) }
    }
}
