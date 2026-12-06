package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** Vehicle screen: an at-a-glance overview first, with the detailed diagnostics one tap away. */
@Composable
fun VehicleOverlay(onClose: () -> Unit) {
    if (Readings.open) ReadingsPage(onClose = { Readings.open = false })
    else if (Ui.vehicleDiag && Diag.open) FaultFinder(onClose = { Diag.open = false })
    else if (Ui.vehicleDiag && Health.open) HealthPage(onClose = { Health.open = false })
    else if (Ui.vehicleDiag && Trans.open) TransPage(onClose = { Trans.open = false })
    else if (Ui.vehicleDiag) DiagnosticsOverlay(onClose = { Ui.vehicleDiag = false })
    else CarOverview(onClose)
}

@Composable
private fun CarOverview(onClose: () -> Unit) {
    val d = Obd.data
    val car = Cars.current
    val live = Obd.live
    val (kmh, _) = currentSpeed()
    val state = when {
        (kmh ?: 0f) > 2f -> "Driving"
        live && (d.rpm ?: 0f) > 400f -> "Engine running"
        else -> "Parked"
    }
    val range = Cars.rangeKm()
    val fault = d.milOn || d.dtcCount > 0
    val body = Body.data

    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0D10), contentColor = Color.White) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            // ---- the car
            Column(Modifier.weight(0.46f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon(Icons.Filled.Close, "Close", 48, onClick = onClose)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(car.name.substringAfter(' '), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(16.dp), tint = Dim)
                            Text(
                                "  " + (range?.let { Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') } ?: "— mi"),
                                fontSize = 16.sp, color = Color(0xFFD5DAE1),
                            )
                            Text("   ·   $state", fontSize = 16.sp, color = Dim)
                        }
                    }
                }
                TruckDrawing(car, body, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Glance(Icons.Filled.Lock, "Locks", null)
                    Glance(Icons.Filled.PowerSettingsNew, "Ignition", if (live) Good else null)
                    Glance(Icons.Filled.Warning, if (fault) "Fault" else "No faults", if (fault) Warn else if (live) Good else null)
                    Glance(Icons.Filled.SensorDoor, if (body?.open?.isNotEmpty() == true) "Door open" else "Doors", body?.let { if (it.open.isNotEmpty()) Warn else Good })
                }
            }
            // ---- status rows
            Column(Modifier.weight(0.54f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // every line here is a reading from the vehicle right now, or says that there is none
                if (body != null) StatusRow(
                    Icons.Filled.Lightbulb, "Lights & doors",
                    listOfNotNull(
                        when { body.open.isNotEmpty() -> body.open.joinToString(", ") + " open"; !body.frontDoorsKnown -> null; body.learned.keys.any { it in Can.OPENABLE } -> "Doors closed"; else -> "Front doors closed" },
                        if (body.lit.isNotEmpty()) body.lit.joinToString(", ") + " on" else null,
                        when { body.leftTurn && body.rightTurn -> "Hazards on"; body.leftTurn -> "Left signal"; body.rightTurn -> "Right signal"; body.signalsKnown -> "Signals off"; else -> null },
                    ).joinToString(" · ").ifEmpty { "Nothing open or lit that this vehicle's pack reads" },
                ) else StatusRow(
                    Icons.Filled.Lightbulb, "Lights & doors",
                    if (Body.readable(car)) "Not read yet · needs the adapter connected" else "Not mapped for this vehicle yet", muted = true,
                )
                ClimateCard(
                    car,
                    listOfNotNull(
                        body?.ac?.let { if (it) "A/C compressor on" else "A/C compressor off" }, body?.fan?.let { if (it) "Fan on" else "Fan off" },
                        Weather.tempC?.let { "Outside ${Fmt.temp(it)}${Fmt.tempUnit}" },
                        if (body == null) "A/C and fan need the adapter" else null,
                    ).joinToString(" · "),
                    muted = body == null,
                )
                val econ = Fmt.economy(Obd.tripKm, Obd.tripFuelL)
                StatusRow(
                    Icons.Filled.LocalGasStation, "Fuel",
                    if (d.fuelPct != null) listOfNotNull(
                        "${d.fuelPct.roundToInt()}%", range?.let { Fmt.tripDist(it).substringBefore('.') + " mi" }, econ?.let { "$it ${Fmt.economyUnit} avg" },
                    ).joinToString(" · ") else "Connect the adapter to read the tank · ${car.tankGal.toInt()} gal tank",
                    muted = d.fuelPct == null,
                )
                val engine = listOfNotNull(
                    if (live) (if ((d.rpm ?: 0f) > 400f) "Running" else "Key on, engine off") else null,
                    d.coolantC?.let { "Coolant ${Fmt.temp(it)}${Fmt.tempUnit}" },
                    d.voltage?.let { "Battery ${String.format(Locale.US, "%.1f", it)} V" + (d.ecuVolts?.let { e -> String.format(Locale.US, " (computer %.1f)", e) } ?: "") },
                    if (fault) "${d.dtcCount.coerceAtLeast(1)} fault code(s)" else null,
                )
                StatusRow(
                    Icons.Filled.Speed, "Engine & battery",
                    if (engine.isEmpty()) "Not read yet · needs the adapter connected" else engine.joinToString(" · "),
                    muted = engine.isEmpty(),
                )
                val more = Readings.count(Readings.jobs(Packs.forCar(car)))
                if (more.first > 1) StatusRow(Icons.Filled.Sensors, "More readings", "${more.first} values from ${more.second} modules · sensors, solenoids, temperatures", onClick = { Readings.open = true })
                StatusRow(Icons.Filled.Build, "Diagnostics", "Health check · fault finder · transmission · trip", onClick = { Ui.vehicleDiag = true })
            }
        }
    }
}

/**
 * Climate, as the three zones both trucks have: driver, passenger, rear. A zone shows its set temperature only when
 * that has been read from the truck; until then it shows a dash and the card says why.
 */
@Composable
private fun ColumnScope.ClimateCard(car: Car, line: String, muted: Boolean) {
    val c = Climate.shown()
    val demo = Obd.status == ObdStatus.DEMO
    Column(Modifier.weight(1.9f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF14181E)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AcUnit, null, Modifier.size(28.dp), tint = if (muted) Color(0xFF4A515C) else Color(0xFFD5DAE1))
            Spacer(Modifier.width(16.dp))
            Text("Climate", fontSize = 19.sp, fontWeight = FontWeight.Medium, color = if (muted) Dim else Color.White)
            Spacer(Modifier.width(12.dp))
            Text(listOfNotNull(c?.fan?.let { "Fan $it" }, line).joinToString(" · "), fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Row(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Zone("Driver", c?.driverC, null)
            Zone("Passenger", c?.passengerC, null)
            if (car.rearClimate) Zone("Rear", c?.rearC, Climate.rearNote(car.id))
        }
        Text(
            when { demo -> "Demo mode: made-up settings"; c == null -> "Set temperatures are not read from this vehicle yet"; else -> "Set temperatures, as the vehicle reports them" },
            fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun RowScope.Zone(name: String, setC: Float?, note: String?) {
    Column(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B2129)).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(name + (note?.let { "  ·  $it" } ?: ""), fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(setC?.let { "${Fmt.temp(it)}${Fmt.tempUnit}" } ?: "—", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = if (setC == null) Color(0xFF4A515C) else Color.White, maxLines = 1)
    }
}

@Composable
private fun Glance(icon: ImageVector, label: String, color: Color?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, Modifier.size(30.dp), tint = color ?: Color(0xFF4A515C))
        Text(label, fontSize = 12.sp, color = if (color == null) Color(0xFF4A515C) else Dim)
    }
}

@Composable
private fun ColumnScope.StatusRow(icon: ImageVector, title: String, sub: String, muted: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF14181E))
            .clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = if (muted) Color(0xFF4A515C) else Color(0xFFD5DAE1))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = if (muted) Dim else Color.White)
            }
            Text(sub, fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
    }
}

/** Rendered views of the truck. Tap, or swipe sideways, to walk around it. */
@Composable
private fun CarViews(car: Car, modifier: Modifier) {
    var index by androidx.compose.runtime.saveable.rememberSaveable(car.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    val n = car.views.size
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        var drag = 0f
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(car.views[index % n]), car.name,
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                .clickable(interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { index = (index + 1) % n }
                .pointerInput(n) {
                    detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                        if (drag < -60f) index = (index + 1) % n else if (drag > 60f) index = (index - 1 + n) % n
                    }) { _, dx -> drag += dx }
                },
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(n) { i -> Box(Modifier.size(if (i == index % n) 9.dp else 7.dp).clip(CircleShape).background(if (i == index % n) Color.White else Color(0xFF3A4150))) }
        }
    }
}
