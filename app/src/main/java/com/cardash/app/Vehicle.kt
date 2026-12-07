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
    d.voltage?.let { v ->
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
    Column(modifier) {
    Text("LIVE DATA  ·  last minute", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
    val tiles = listOf(
        Triple("Engine speed", d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) } to "rpm", "rpm" to Accent),
        Triple("Speed", d.speedKmh?.let { Fmt.speed(it).toString() } to Fmt.speedUnit, "speed" to Color(0xFF36D6C3)),
        Triple("Throttle", d.throttlePct?.let { "${it.roundToInt()}" } to "%", "throttle" to Color(0xFFFFB02E)),
        Triple("Engine load", d.loadPct?.let { "${it.roundToInt()}" } to "%", "load" to Color(0xFFB68CFF)),
        Triple("Coolant", d.coolantC?.let { Fmt.temp(it) } to Fmt.tempUnit, "coolant" to Color(0xFFFF6B5E)),
        Triple(if ((d.boostPsi ?: 0f) < 0f) "Vacuum" else "Boost", d.boostPsi?.let { String.format(Locale.US, "%.1f", kotlin.math.abs(it)) } to "psi", "boost" to Color(0xFFFF8A3D)),
        Triple("Air flow", d.mafGs?.let { String.format(Locale.US, "%.1f", it) } to "g/s", "maf" to Color(0xFF5DE4F0)),
        Triple("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) } to "V", "volt" to Good),
        Triple("Intake air", d.intakeC?.let { Fmt.temp(it) } to Fmt.tempUnit, "intake" to Color(0xFF8FB8FF)),
        Triple("Oil", d.oilC?.let { Fmt.temp(it) } to Fmt.tempUnit, "oil" to Color(0xFFE7C57C)),
    ).filter { Prefs.turbo || it.third.first != "boost" }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(3).take(3).forEach { line ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (label, vu, sc) -> LiveTile(label, vu.first, vu.second, Obd.hist[sc.first], sc.second, Modifier.weight(1f).fillMaxHeight()) }
                repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    }
}

/** The trip computer: distance, time, average, economy and fuel since the last reset. */
@Composable
fun TripPanel(modifier: Modifier) {
    Column(modifier.panel(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        val now = ticker(5000)
        val hours = ((now - Obd.tripStart).coerceAtLeast(1000) / 3_600_000.0)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("TRIP", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim, modifier = Modifier.weight(1f))
            Text("Reset", fontSize = 13.sp, color = Accent, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Obd.resetTrip() }.padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TripStat(Fmt.tripDist(Obd.tripKm), "distance")
            // until the trip has moved, time and average are only the clock running
            val moved = VehicleRules.tripMoved(Obd.tripKm)
            TripStat(if (moved) Fmt.duration(hours * 3600) else "—", "time")
            TripStat(if (moved) "${Fmt.speed((Obd.tripKm / hours).toFloat())} ${Fmt.speedUnit}" else "—", "average")
            TripStat(Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { "$it ${Fmt.economyUnit}" } ?: "—", "economy")
            TripStat(
                if (Obd.tripFuelL > 0.0005) (if (Prefs.imperial) String.format(Locale.US, "%.2f gal", Obd.tripFuelL / 3.78541) else String.format(Locale.US, "%.2f L", Obd.tripFuelL)) else "—",
                "fuel used",
            )
            TripStat(Cars.rangeKm()?.let { Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') } ?: "—", "est. range")
        }
    }
}

@Composable
private fun TripStat(value: String, label: String) {
    Column {
        Text(value, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, fontSize = 11.sp, color = Dim, maxLines = 1)
    }
}

/** A reading with its last minute drawn underneath, plus the low and high over that minute. */
@Composable
private fun LiveTile(label: String, value: String?, unit: String, series: Series?, color: Color, modifier: Modifier) {
    Column(modifier.panel(RoundedCornerShape(16.dp)).padding(start = 10.dp, end = 10.dp, top = 8.dp)) {
        Text(label, fontSize = 12.sp, color = Dim, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = if (value == null) Dim else Color.White, maxLines = 1)
            Text(" $unit", fontSize = 11.sp, color = color, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
        val tick = Obd.histTick
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(bottom = 6.dp)) {
            val pts = series?.ordered() ?: return@Canvas
            if (tick < 0 || pts.size < 2) return@Canvas
            val lo = pts.min()
            val hi = pts.max()
            val span = (hi - lo).takeIf { it > 1e-3f } ?: 1f
            val dx = size.width / (series.size - 1)
            val x0 = size.width - dx * (pts.size - 1)
            val line = Path()
            pts.forEachIndexed { i, v ->
                val x = x0 + i * dx
                val y = size.height - (v - lo) / span * size.height * 0.9f - size.height * 0.05f
                if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(x0, size.height); close() }
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
            drawPath(line, color, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val last = pts.last()
            drawCircle(color, 3.dp.toPx(), Offset(size.width, size.height - (last - lo) / span * size.height * 0.9f - size.height * 0.05f))
        }
    }
}
