package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/**
 * "Trio": three equal panels — the vehicle on the left (speed, the car, trip info),
 * the map in the middle and a tall now-playing panel on the right, under a slim status bar.
 */
@Composable
fun TrioLayout() {
    val rawMap = LocalRawMap.current
    val d = Shown.data
    val (kmh, _) = shownSpeed()
    val dim = Color(0xFF8C9199)
    // Map and music are the same size here, so there is nothing to swap.
    LaunchedEffect(Unit) { Ui.mediaFocus = false }

    Column(Modifier.fillMaxSize().background(Color(0xFF050607))) {
        // ---- status bar
        Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) } ?: "—", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Text(" rpm", fontSize = 15.sp, color = dim)
            Spacer(Modifier.width(22.dp))
            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(17.dp), tint = if ((d.fuelPct ?: 100f) < 12f) Bad else Color.White)
            Spacer(Modifier.width(5.dp))
            Box(Modifier.width(34.dp).height(11.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF2A2D32))) {
                Box(Modifier.fillMaxWidth(((d.fuelPct ?: 0f) / 100f).coerceIn(0f, 1f)).fillMaxHeight().background(if ((d.fuelPct ?: 100f) < 12f) Bad else Color.White))
            }
            Text(d.fuelPct?.let { "  ${it.roundToInt()}%" } ?: "  —", fontSize = 16.sp, color = Color.White)
            Spacer(Modifier.width(22.dp))
            val (vt, vc) = vitals(d)
            if (vc != Good && vc != Dim) {
                Icon(Icons.Filled.Warning, null, Modifier.size(16.dp), tint = vc)
                Text(" $vt", fontSize = 16.sp, color = vc, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Weather.tempC?.let {
                Icon(Weather.icon, null, Modifier.size(18.dp), tint = Color.White)
                Text(" ${Fmt.temp(it)}${Fmt.tempUnit}", fontSize = 16.sp, color = Color.White)
                Spacer(Modifier.width(14.dp))
            }
            ObdChip(Color(0x22FFFFFF))
            Spacer(Modifier.width(14.dp))
            Text(clockText(), fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White)
        }

        Row(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // ---- vehicle, on the driver's side
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(kmh?.let { Fmt.speed(it).toString() } ?: "0", fontSize = 96.sp, lineHeight = 98.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
                        Text(Fmt.speedUnit, fontSize = 17.sp, color = dim)
                    }
                    ClusterLimit(kmh)
                }
                CarOnRoad(kmh ?: 0f, TeslaDark, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.coolantC?.let { "Coolant ${Fmt.temp(it)}${Fmt.tempUnit}" } ?: "", fontSize = 16.sp, color = dim, modifier = Modifier.weight(1f))
                    Text(d.voltage?.let { String.format(Locale.US, "%.1f V", it) } ?: "", fontSize = 16.sp, color = dim)
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF15171A)).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1.1f)) {
                        Text("Trip", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        Row(
                            Modifier.padding(top = 5.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF26292E)).clickable { Obd.resetTrip() }.padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.RestartAlt, null, Modifier.size(14.dp), tint = Color.White)
                            Text(" Reset", fontSize = 14.sp, color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    val hours = (System.currentTimeMillis() - Obd.tripStart).coerceAtLeast(0) / 3_600_000.0
                    val dist = Fmt.tripDist(Obd.tripKm)
                    TrioStat("Distance", dist.substringBefore(' '), dist.substringAfter(' '), Modifier.weight(1f))
                    TrioStat("Time", if (VehicleRules.tripMoved(Obd.tripKm)) "%d:%02d".format(hours.toInt(), ((hours * 60) % 60).toInt()) else "—", "h:m", Modifier.weight(1f))
                    TrioStat("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL) ?: "—", Fmt.economyUnit, Modifier.weight(1f))
                }
            }
            // ---- map and music; with nothing loaded the music panel folds into one row under a wider map
            if (mediaIdle) Column(Modifier.weight(2f).fillMaxHeight()) {
                rawMap(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp)))
                IdleMediaBar(Modifier.padding(top = 8.dp).fillMaxWidth().height(60.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF15171A)))
            } else {
                rawMap(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)))
                NowPlayingBig(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)), inset = false, mapButton = false)
            }
        }
    }
}

@Composable
private fun TrioStat(label: String, value: String, unit: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 14.sp, color = Color(0xFF8C9199), maxLines = 1)
        Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        Text(unit, fontSize = 14.sp, color = Color(0xFF8C9199), maxLines = 1)
    }
}
