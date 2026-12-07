package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** One line of the health check: what was looked at, what it says, and how worried to be. */
class Check(val icon: ImageVector, val name: String, val state: String, val detail: String, val color: Color) {
    val ok get() = color == Good || color == Accent
}

fun checks(d: VehicleData): List<Check> {
    val running = (d.rpm ?: 0f) > 400f
    val out = ArrayList<Check>()
    out += when {
        d.milOn || d.dtcCount > 0 -> Check(Icons.Filled.Memory, "Engine computer", "${d.dtcCount.coerceAtLeast(1)} fault code${if (d.dtcCount > 1) "s" else ""} stored", "Check-engine light is ${if (d.milOn) "on" else "off"}", Warn)
        else -> Check(Icons.Filled.Memory, "Engine computer", "No faults reported", "Check-engine light is off", Good)
    }
    d.coolantC?.let { c ->
        val t = Fmt.temp(c) + Fmt.tempUnit
        out += when {
            c > 108f -> Check(Icons.Filled.Thermostat, "Cooling", "Running hot", "$t — ease off and watch the gauge", Bad)
            c < 60f -> Check(Icons.Filled.Thermostat, "Cooling", "Warming up", "$t — go easy until it reaches temperature", Accent)
            else -> Check(Icons.Filled.Thermostat, "Cooling", "Normal", "$t — at operating temperature", Good)
        }
    }
    d.battV?.let { v ->
        val t = String.format(Locale.US, "%.1f V", v)
        out += when {
            running && v < 13.0f -> Check(Icons.Filled.BatteryChargingFull, "Charging", "Not charging", "$t with the engine running — alternator?", Warn)
            running && v > 15.0f -> Check(Icons.Filled.BatteryChargingFull, "Charging", "Overcharging", "$t — voltage regulator?", Warn)
            running -> Check(Icons.Filled.BatteryChargingFull, "Charging", "Charging normally", "$t with the engine running", Good)
            v < 12.0f -> Check(Icons.Filled.BatteryChargingFull, "Battery", "Battery is low", "$t with the engine off", Warn)
            else -> Check(Icons.Filled.BatteryChargingFull, "Battery", "Healthy", "$t with the engine off", Good)
        }
    }
    d.fuelPct?.let { f ->
        out += if (f < 12f) Check(Icons.Filled.LocalGasStation, "Fuel", "Low fuel", "${f.roundToInt()}% left", Warn)
        else Check(Icons.Filled.LocalGasStation, "Fuel", "${f.roundToInt()}% in the tank", "", Good)
    }
    d.oilC?.let { o ->
        val t = Fmt.temp(o) + Fmt.tempUnit
        out += if (o > 130f) Check(Icons.Filled.OilBarrel, "Oil", "Oil is very hot", t, Bad) else Check(Icons.Filled.OilBarrel, "Oil", "Temperature normal", t, Good)
    }
    d.boostPsi?.takeIf { Prefs.turbo }?.let { b ->
        out += Check(Icons.Filled.Air, "Intake", if (b > 0.5f) String.format(Locale.US, "%.1f psi of boost", b) else String.format(Locale.US, "%.1f psi vacuum", -b), "Manifold pressure", Good)
    }
    return out
}

/** Plain-English meaning of common generic trouble codes. */
fun dtcMeaning(code: String): String {
    DTC_TEXT[code]?.let { return it }
    if (code.startsWith("P030") && code.length == 5) return "Cylinder ${code.last()} is misfiring"
    return when {
        code.startsWith("P00") || code.startsWith("P01") || code.startsWith("P02") -> "Fuel or air metering fault"
        code.startsWith("P03") -> "Ignition system or misfire fault"
        code.startsWith("P04") -> "Emissions control fault"
        code.startsWith("P05") -> "Speed or idle control fault"
        code.startsWith("P06") -> "Engine computer or its outputs"
        code.startsWith("P07") || code.startsWith("P08") || code.startsWith("P09") -> "Transmission fault"
        code.startsWith("P1") || code.startsWith("P3") -> "Manufacturer-specific powertrain code"
        code.startsWith("P") -> "Powertrain fault"
        code.startsWith("C") -> "Chassis fault (brakes, steering, suspension)"
        code.startsWith("B") -> "Body fault (airbags, climate, lighting)"
        else -> "Network / communication fault"
    }
}

private val DTC_TEXT = mapOf(
    "P0010" to "Intake camshaft position actuator circuit (bank 1)",
    "P0011" to "Intake cam timing over-advanced (bank 1)",
    "P0014" to "Exhaust cam timing over-advanced (bank 1)",
    "P0016" to "Crankshaft and camshaft positions don't agree",
    "P0030" to "Oxygen sensor heater circuit (bank 1, sensor 1)",
    "P0100" to "Mass air flow sensor circuit",
    "P0101" to "Mass air flow sensor reading out of range",
    "P0102" to "Mass air flow sensor signal too low",
    "P0103" to "Mass air flow sensor signal too high",
    "P0106" to "Manifold pressure sensor reading out of range",
    "P0110" to "Intake air temperature sensor circuit",
    "P0113" to "Intake air temperature sensor signal too high",
    "P0115" to "Coolant temperature sensor circuit",
    "P0117" to "Coolant temperature sensor signal too low",
    "P0118" to "Coolant temperature sensor signal too high",
    "P0120" to "Throttle position sensor circuit",
    "P0121" to "Throttle position sensor reading out of range",
    "P0125" to "Engine too slow to warm up for closed-loop fuelling",
    "P0128" to "Thermostat stuck open — engine running too cool",
    "P0130" to "Oxygen sensor circuit (bank 1, sensor 1)",
    "P0131" to "Oxygen sensor voltage low (bank 1, sensor 1)",
    "P0133" to "Oxygen sensor slow to respond (bank 1, sensor 1)",
    "P0135" to "Oxygen sensor heater fault (bank 1, sensor 1)",
    "P0136" to "Oxygen sensor circuit (bank 1, sensor 2)",
    "P0141" to "Oxygen sensor heater fault (bank 1, sensor 2)",
    "P0171" to "Running too lean (bank 1) — vacuum leak or low fuel delivery",
    "P0172" to "Running too rich (bank 1)",
    "P0174" to "Running too lean (bank 2)",
    "P0175" to "Running too rich (bank 2)",
    "P0200" to "Fuel injector circuit",
    "P0217" to "Engine overheating",
    "P0219" to "Engine over-revved",
    "P0234" to "Turbo/supercharger overboost",
    "P0299" to "Turbo/supercharger underboost",
    "P0300" to "Random or multiple cylinder misfires",
    "P0325" to "Knock sensor circuit (bank 1)",
    "P0335" to "Crankshaft position sensor circuit",
    "P0340" to "Camshaft position sensor circuit",
    "P0351" to "Ignition coil A circuit",
    "P0400" to "Exhaust gas recirculation (EGR) flow",
    "P0401" to "EGR flow insufficient",
    "P0402" to "EGR flow excessive",
    "P0420" to "Catalytic converter efficiency below threshold (bank 1)",
    "P0430" to "Catalytic converter efficiency below threshold (bank 2)",
    "P0440" to "Evaporative emissions (EVAP) system fault",
    "P0441" to "EVAP purge flow incorrect",
    "P0442" to "EVAP small leak — often a loose fuel cap",
    "P0446" to "EVAP vent control circuit",
    "P0449" to "EVAP vent valve circuit",
    "P0455" to "EVAP large leak — check the fuel cap",
    "P0456" to "EVAP very small leak",
    "P0457" to "EVAP leak — fuel cap loose or off",
    "P0460" to "Fuel level sensor circuit",
    "P0500" to "Vehicle speed sensor",
    "P0505" to "Idle control system",
    "P0506" to "Idle speed lower than expected",
    "P0507" to "Idle speed higher than expected",
    "P0520" to "Oil pressure sensor circuit",
    "P0562" to "System voltage low",
    "P0563" to "System voltage high",
    "P0600" to "Communication link fault between control modules",
    "P0601" to "Engine computer memory fault",
    "P0606" to "Engine computer processor fault",
    "P0700" to "Transmission control system fault — more codes in the gearbox computer",
    "P0715" to "Transmission input speed sensor",
    "P0720" to "Transmission output speed sensor",
    "P0730" to "Incorrect gear ratio",
    "P0740" to "Torque converter clutch circuit",
    "P0741" to "Torque converter clutch not locking",
    "U0100" to "Lost communication with the engine computer",
    "U0101" to "Lost communication with the transmission computer",
    "U0121" to "Lost communication with the ABS module",
)

/** The engine's readings with the last minute drawn under each. */
@Composable
fun LiveGrid(modifier: Modifier) {
    val d = Obd.data
    val live = Obd.live
    fun f1(x: Float?) = x?.let { String.format(Locale.US, "%.1f", it) }
    fun trim(x: Float?) = x?.let { String.format(Locale.US, "%+.0f", it) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VehicleRules.engineTiles(Prefs.turbo).chunked(3).forEach { line ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { key ->
                    val (label, value, unit) = when (key) {
                        "rpm" -> Triple("Engine speed", d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "rpm")
                        "load" -> Triple("Load", d.loadPct?.let { "${it.roundToInt()}" }, "%")
                        "throttle" -> Triple("Throttle", d.throttlePct?.let { "${it.roundToInt()}" }, "%")
                        "trim1" -> Triple("Long trim, bank 1", trim(d.ltft1), "%")
                        "trim2" -> Triple("Long trim, bank 2", trim(d.ltft2), "%")
                        "maf" -> Triple("Air flow", f1(d.mafGs), "g/s")
                        "coolant" -> Triple("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit)
                        "boost" -> Triple(if ((d.boostPsi ?: 0f) < 0f) "Vacuum" else "Boost", d.boostPsi?.let { f1(kotlin.math.abs(it)) }, "psi")
                        "intake" -> Triple("Intake air", d.intakeC?.let { Fmt.temp(it) }, Fmt.tempUnit)
                        else -> Triple("Battery", f1(d.battV), "V")
                    }
                    val tone = when (key) { "coolant" -> checkTone(d, "Cooling"); "volt" -> checkTone(d, "Charging", "Battery"); else -> Color.White }
                    VTile(label, value.takeIf { live }, unit, Modifier.weight(1f).fillMaxHeight(), tone = tone, series = Obd.hist[key], limit = VehicleRules.tileLimit(key))
                }
            }
        }
    }
}

/** Key off: figures the last recorded drive kept, in grey so they do not read as live. */
@Composable
fun KeptGrid(items: List<VehicleRules.Kept>, cols: Int, start: Long, modifier: Modifier, note: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(horizontal = 4.dp)) {
            Text("From the last drive, ${VehicleRules.driveDate(start)}", fontSize = 12.sp, color = Dim, maxLines = 1, modifier = Modifier.weight(1f))
            Text("not live", fontSize = 12.sp, color = Dim, maxLines = 1)
        }
        items.chunked(cols).forEach { line ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { VTile(it.label, it.value, it.unit, Modifier.weight(1f).fillMaxHeight(), tone = Look.Soft, labelLines = if (cols >= 4) 2 else 1) }
            }
        }
        if (note != null) Row(Modifier.fillMaxWidth().height(44.dp).vpanel().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The trip computer: distance, time, average, economy and fuel since the last reset. */
@Composable
fun TripPanel(modifier: Modifier, compact: Boolean = false) {
    Column(modifier.vpanel().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        val now = ticker(5000)
        val hours = ((now - Obd.tripStart).coerceAtLeast(1000) / 3_600_000.0)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Trip", fontSize = 12.sp, color = Dim, modifier = Modifier.weight(1f))
            Text("Reset", fontSize = 12.sp, color = Look.Soft, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Obd.resetTrip() }.padding(horizontal = 8.dp, vertical = 2.dp))
        }
        // until the trip has moved, time and average are only the clock running
        val moved = VehicleRules.tripMoved(Obd.tripKm)
        val stats = listOf(
            Fmt.tripDist(Obd.tripKm) to "distance",
            (if (moved) Fmt.duration(hours * 3600) else "—") to "time",
            (if (moved) "${Fmt.speed((Obd.tripKm / hours).toFloat())} ${Fmt.speedUnit}" else "—") to "average",
            (Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { "$it ${Fmt.economyUnit}" } ?: "—") to "economy",
            (if (Obd.tripFuelL > 0.0005) (if (Prefs.imperial) String.format(Locale.US, "%.2f gal", Obd.tripFuelL / 3.78541) else String.format(Locale.US, "%.2f L", Obd.tripFuelL)) else "—") to "fuel used",
            (Cars.rangeKm()?.let { Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') } ?: "—") to "est. range",
        )
        // in a narrow panel the six figures go in two rows of three, so none runs into the next
        if (compact) for (row in stats.chunked(3)) Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            for ((v, l) in row) Box(Modifier.weight(1f)) { TripStat(v, l, tight = true) }
        } else Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for ((v, l) in stats) TripStat(v, l)
        }
    }
}

@Composable
private fun TripStat(value: String, label: String, tight: Boolean = false) {
    Column {
        Text(value, fontSize = 17.sp, lineHeight = if (tight) 20.sp else TextUnit.Unspecified, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, fontSize = 12.sp, lineHeight = if (tight) 14.sp else TextUnit.Unspecified, color = Dim, maxLines = 1)
    }
}

