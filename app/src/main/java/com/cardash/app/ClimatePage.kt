package com.cardash.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
    fun facts(fanOn: Boolean?, acOn: Boolean?, fanSpeed: Int?, ambientC: Float?, weatherC: Float?, temp: (Float) -> String): List<ClimateFact> = listOf(
        ClimateFact("A/C", acOn?.let { if (it) "On" else "Off" }, if (acOn != null) "Compressor request, body computer" else "Not read on this vehicle yet"),
        ClimateFact("Fan", fanSpeed?.let { "Speed $it" } ?: fanOn?.let { if (it) "On" else "Off" }, when { fanSpeed != null -> "Climate module"; fanOn != null -> "On or off only, body computer"; else -> "Not read on this vehicle yet" }),
        ClimateFact("Air to", null, "Not read yet"),
        ClimateFact("Recirculate", null, "Not read yet"),
        ClimateFact("Outside", (ambientC ?: weatherC)?.let(temp), when { ambientC != null -> "The vehicle's own sensor"; weatherC != null -> "Weather service, not the vehicle"; else -> "Not known" }),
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
    val facts = ClimateRules.facts(body?.fanOn, body?.acOn, c?.fan, if (Obd.live) Obd.data.ambientC else null, Weather.tempC) { "${Fmt.temp(it)}${Fmt.tempUnit}" }
    val moving = ClimateRules.airMoving(body?.fanOn, c?.fan)
    Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0C10), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 28.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.Close, "Close", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text("Climate", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                facts[4].value?.let { Text("Outside $it" + if (facts[4].source.startsWith("Weather")) "  ·  weather service" else "", fontSize = 15.sp, color = Dim) }
            }
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZoneSide("Driver", c?.driverC, Modifier.width(230.dp))
                Box(Modifier.weight(1f).fillMaxHeight().padding(top = 2.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxSize().padding(bottom = 22.dp)) {
                    TruckFromAbove(car, null, Modifier.fillMaxSize())
                    AirStreams(moving, c?.driverC, c?.passengerC, if (car.rearClimate) c?.rearC else null, car.rearClimate, c?.fan)
                    }
                    if (car.rearClimate) Text(
                        "Rear" + (Climate.rearNote(car.id)?.let { " · $it" } ?: "") + (c?.rearC?.let { "  ${Fmt.temp(it)}${Fmt.tempUnit}" } ?: ""),
                        fontSize = 13.sp, color = Dim, modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                ZoneSide("Passenger", c?.passengerC, Modifier.width(230.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Air, null, Modifier.size(24.dp), tint = if (moving) Color.White else Ghost)
                Row(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val lit = ClimateRules.fanBars(c?.fan)
                    repeat(7) { i -> Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(if (i < lit) Accent else Color(0xFF1B2129))) }
                }
                Text(facts[1].value?.let { if (it.startsWith("Speed")) "Fan ${c?.fan}" else "Fan ${it.lowercase()}" } ?: "Fan —", fontSize = 15.sp, color = if (facts[1].value == null) Ghost else Color.White, modifier = Modifier.width(76.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch("Auto", null)
                Switch("A/C", body?.acOn)
                Switch("Recirculate", null)
                Switch("Front defrost", null)
                Switch("Rear defrost", null)
                if (car.rearClimate) Switch("Rear air", null)
            }
            Text(
                listOfNotNull(
                    if (demo) "Demo mode: made-up settings." else null,
                    "Ghosted controls: not reported by this vehicle yet.",
                    "Display only: Otto does not change the climate.",
                    Climate.status,
                ).joinToString("  "),
                fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** A zone's set temperature, large and in the colour of its warmth, over the shapes of its plus and minus. */
@Composable
private fun ZoneSide(name: String, setC: Float?, modifier: Modifier) {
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
