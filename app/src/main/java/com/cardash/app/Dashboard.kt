package com.cardash.app

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

val Accent = Color(0xFF3D8BFF)
val Dim = Color(0xFF8B94A1)
val Card = Color(0xFF14181E)
val Good = Color(0xFF6FE08A)
val Warn = Color(0xFFFFB02E)
val Bad = Color(0xFFFF5A4D)

/** Left-hand instrument cluster: speed, RPM ring, vehicle tiles, warnings and trip. */
@Composable
fun ClusterPanel(modifier: Modifier = Modifier) {
    val d = Obd.data
    val gps = Gps.loc
    val obdSpeed = if (Obd.live) d.speedKmh else null
    val gpsSpeed = gps?.takeIf { it.hasSpeed() }?.speed?.times(3.6f)
    val kmh = obdSpeed ?: gpsSpeed

    Column(modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
        StatusRow()
        SpeedGauge(kmh, d.rpm, if (obdSpeed != null) "OBD" else if (gpsSpeed != null) "GPS" else "", Modifier.weight(1f).fillMaxWidth())
        Warnings(d)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(
                "Fuel", d.fuelPct?.roundToInt()?.toString(), "%", d.fuelPct?.div(100f), Icons.Filled.LocalGasStation,
                if ((d.fuelPct ?: 100f) < 12f) Bad else Accent, Modifier.weight(1f),
            )
            Tile(
                "Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, d.coolantC?.let { ((it - 40) / 80f).coerceIn(0f, 1f) },
                Icons.Filled.Thermostat, if ((d.coolantC ?: 0f) > 108f) Bad else Accent, Modifier.weight(1f),
            )
            Tile(
                "Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", d.voltage?.let { ((it - 11f) / 4f).coerceIn(0f, 1f) },
                Icons.Filled.BatteryChargingFull, if ((d.voltage ?: 14f) < 11.9f) Warn else Accent, Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("Load", d.loadPct?.roundToInt()?.toString(), "%", d.loadPct?.div(100f), Icons.Filled.Speed, Accent, Modifier.weight(1f))
            val econ = if (d.mafGs != null && d.speedKmh != null && d.speedKmh > 3f)
                Fmt.economy(d.speedKmh.toDouble(), d.mafGs * 3600.0 / 14.7 / 745.0) else null
            Tile("Econ", econ, Fmt.economyUnit, null, Icons.Filled.Eco, Good, Modifier.weight(1f))
            val air = d.ambientC ?: d.intakeC
            Tile(if (d.ambientC != null) "Outside" else "Intake", air?.let { Fmt.temp(it) }, Fmt.tempUnit, null, Icons.Filled.Air, Accent, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        TripCard()
    }
}

@Composable
fun StatusRow() {
    val ctx = LocalContext.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(1000) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(DateFormat.getTimeFormat(ctx).format(Date(now)), fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White)
        Spacer(Modifier.width(10.dp))
        Text(DateFormat.format("EEE MMM d", now).toString(), fontSize = 14.sp, color = Dim, maxLines = 1)
        Spacer(Modifier.weight(1f))
        val color = when (Obd.status) {
            ObdStatus.CONNECTED -> Good
            ObdStatus.DEMO -> Accent
            ObdStatus.CONNECTING -> Warn
            ObdStatus.ERROR -> Bad
            ObdStatus.OFF -> Dim
        }
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Card).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(Obd.statusText, fontSize = 13.sp, color = Color(0xFFD5DAE1), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SpeedGauge(kmh: Float?, rpm: Float?, source: String, modifier: Modifier) =
    SpeedBlock(kmh, rpm, source, Bars.clean, modifier)
@Composable
fun Warnings(d: VehicleData) {
    val list = buildList {
        if (d.milOn || d.dtcCount > 0) add("Check engine" + if (d.dtcCount > 0) " · ${d.dtcCount} code${if (d.dtcCount > 1) "s" else ""}" else "")
        if ((d.coolantC ?: 0f) > 108f) add("Engine running hot")
        if ((d.voltage ?: 14f) < 11.9f) add("Low battery voltage")
        if ((d.fuelPct ?: 100f) < 12f) add("Low fuel")
    }
    if (list.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF3A2A12)).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, null, tint = Warn, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(list.joinToString("   ·   "), fontSize = 15.sp, color = Color(0xFFFFE2B0), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Tile(label: String, value: String?, unit: String, frac: Float?, icon: ImageVector, color: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Card).padding(horizontal = 9.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 13.sp, color = Dim, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 24.sp, fontWeight = FontWeight.Medium, color = if (value == null) Dim else Color.White, maxLines = 1)
            Spacer(Modifier.width(3.dp))
            Text(unit, fontSize = 13.sp, color = Dim, modifier = Modifier.padding(bottom = 5.dp), maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (frac != null) Color(0xFF242B35) else Color.Transparent)) {
            if (frac != null) Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
    }
}

@Composable
fun TripCard() {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(5000) }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Trip", fontSize = 13.sp, color = Dim)
        Spacer(Modifier.width(8.dp))
        val parts = buildList {
            add(Fmt.tripDist(Obd.tripKm))
            add(Fmt.duration(((now - Obd.tripStart).coerceAtLeast(0) / 1000).toDouble()))
            Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { add("$it ${Fmt.economyUnit}") }
        }
        Text(parts.joinToString(" · "), fontSize = 15.sp, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton({ Obd.resetTrip() }) { Icon(Icons.Filled.RestartAlt, "Reset trip", tint = Dim) }
    }
}
