package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.SwapCalls
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
}

/**
 * Climate, on a page of its own. Display only: every figure is one the vehicle reported, and a thing that was not
 * read shows a dash. The zone tiles leave their lower half empty for the controls planned later; nothing here sends
 * anything to the vehicle.
 */
@Composable
fun ClimateOverlay(onClose: () -> Unit) {
    val car = Cars.current
    val c = Climate.shown()
    val demo = Obd.status == ObdStatus.DEMO
    val body = Body.data
    val facts = ClimateRules.facts(body?.fanOn, body?.acOn, c?.fan, if (Obd.live) Obd.data.ambientC else null, Weather.tempC) { "${Fmt.temp(it)}${Fmt.tempUnit}" }
    val icons = listOf(Icons.Filled.AcUnit, Icons.Filled.Air, Icons.Filled.SwapCalls, Icons.Filled.Autorenew, Icons.Filled.Thermostat)
    OverlayPanel("Climate", onClose) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1.5f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigZone("Driver", c?.driverC, null)
                BigZone("Passenger", c?.passengerC, null)
                if (car.rearClimate) BigZone("Rear", c?.rearC, Climate.rearNote(car.id))
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                facts.forEachIndexed { i, f -> FactTile(icons[i], f) }
            }
            Text(
                listOfNotNull(
                    when { demo -> "Demo mode: made-up settings."; c == null -> "Set temperatures are not read from this vehicle yet."; else -> "Set temperatures are as the vehicle reports them." },
                    "Display only: Otto does not change the climate.",
                    Climate.status,
                ).joinToString("  "),
                fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RowScope.BigZone(name: String, setC: Float?, note: String?) {
    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Card).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(name + (note?.let { "  ·  $it" } ?: ""), fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(setC?.let { Fmt.temp(it) } ?: "—", fontSize = 64.sp, fontWeight = FontWeight.SemiBold, color = if (setC == null) Color(0xFF4A515C) else Color.White, maxLines = 1)
            if (setC != null) Text(Fmt.tempUnit, fontSize = 22.sp, color = Dim, modifier = Modifier.padding(start = 4.dp, bottom = 14.dp))
        }
        Text(if (setC == null) "Set temperature not read" else "Set temperature", fontSize = 13.sp, color = Dim)
        // room kept for the controls planned later
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun RowScope.FactTile(icon: ImageVector, f: ClimateFact) {
    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Card).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (f.value == null) Color(0xFF4A515C) else Color(0xFFD5DAE1))
            Text("  " + f.label, fontSize = 15.sp, color = Dim, maxLines = 1)
        }
        Text(f.value ?: "—", fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = if (f.value == null) Color(0xFF4A515C) else Color.White, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.weight(1f))
        Text(f.source, fontSize = 12.sp, lineHeight = 15.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
