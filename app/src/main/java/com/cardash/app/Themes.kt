@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.basicMarquee
import android.graphics.Paint
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

val THEME_NAMES = listOf("Default", "Modern", "Fancy", "Split", "Cinema", "Luxe", "Aero", "Tesla", "Trio", "Glass", "Holo")

val NeonCyan = Color(0xFF22E4FF)
val NeonPurple = Color(0xFF8A5CFF)
val NeonPink = Color(0xFFFF3DCB)

/** Speed to display and where it came from: OBD when connected, otherwise GPS. */
fun currentSpeed(): Pair<Float?, String> {
    val obd = if (Obd.live) Obd.data.speedKmh else null
    if (obd != null) return obd to "OBD"
    val gps = Gps.loc?.takeIf { it.hasSpeed() }?.speed?.times(3.6f)
    return gps to if (gps != null) "GPS" else ""
}

/** "Modern": navigation-priority split — big map, media card and vehicle card stacked on the right. */
@Composable
fun ModernLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, src) = currentSpeed()
    Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        map(Modifier.weight(0.6f).fillMaxHeight().clip(RoundedCornerShape(22.dp)))
        Column(Modifier.weight(0.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaCard(Modifier.weight(0.38f).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A2230), Color(0xFF15181E)))))
            Column(Modifier.weight(0.62f).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF101318)).padding(12.dp)) {
                StatusRow()
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SpeedGauge(kmh, d.rpm, src, Modifier.weight(0.52f).fillMaxHeight())
                    Column(Modifier.weight(0.48f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatLine(Icons.Filled.LocalGasStation, "Fuel", d.fuelPct?.let { "${it.roundToInt()}%" }, if ((d.fuelPct ?: 100f) < 12f) Bad else Accent)
                        StatLine(Icons.Filled.Thermostat, "Coolant", d.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit }, if ((d.coolantC ?: 0f) > 108f) Bad else Accent)
                        StatLine(Icons.Filled.BatteryChargingFull, "Battery", d.voltage?.let { String.format(Locale.US, "%.1f V", it) }, if ((d.voltage ?: 14f) < 11.9f) Warn else Accent)
                        StatLine(Icons.Filled.Route, "Trip", Fmt.tripDist(Obd.tripKm), Accent)
                        StatLine(Icons.Filled.Eco, Fmt.economyUnit, Fmt.economy(Obd.tripKm, Obd.tripFuelL), Good)
                    }
                }
                Warnings(d)
            }
        }
    }
}

@Composable
private fun StatLine(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String?, color: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = color)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 14.sp, color = Dim, maxLines = 1, modifier = Modifier.weight(1f))
        Text(value ?: "—", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = if (value == null) Dim else Color.White, maxLines = 1)
    }
}

/** "Fancy": neon cockpit — map, glowing centre tach/speedo, ring gauges and media. */
@Composable
fun FancyLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, src) = currentSpeed()
    val panel = RoundedCornerShape(24.dp)
    Row(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF1A1F45), Color(0xFF080A16), Color(0xFF04050A))))
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        map(Modifier.weight(0.33f).fillMaxHeight().clip(panel).border(2.dp, Brush.verticalGradient(listOf(NeonCyan, NeonPurple)), panel))
        Column(Modifier.weight(0.28f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f)) {
                RingGauge("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, d.coolantC?.let { (it - 40) / 80f }, if ((d.coolantC ?: 0f) > 108f) Bad else NeonCyan, Modifier.weight(1f).fillMaxHeight())
                RingGauge("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", d.voltage?.let { (it - 11f) / 4f }, if ((d.voltage ?: 14f) < 11.9f) Warn else NeonPurple, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.weight(1f)) {
                RingGauge("Fuel", d.fuelPct?.roundToInt()?.toString(), "%", d.fuelPct?.div(100f), if ((d.fuelPct ?: 100f) < 12f) Bad else Good, Modifier.weight(1f).fillMaxHeight())
                RingGauge("Load", d.loadPct?.roundToInt()?.toString(), "%", d.loadPct?.div(100f), NeonPink, Modifier.weight(1f).fillMaxHeight())
            }
            MediaCard(
                Modifier.weight(1.25f).fillMaxWidth().clip(panel).background(Color(0xCC0C0F1F))
                    .border(2.dp, Brush.linearGradient(listOf(NeonPink, NeonPurple)), panel),
                accent = NeonPink,
            )
        }
        Column(Modifier.weight(0.39f).fillMaxHeight()) {
            StatusRow()
            NeonGauge(kmh, d.rpm, src, Modifier.weight(1f).fillMaxWidth())
            Warnings(d)
            val trip = buildList {
                add(Fmt.tripDist(Obd.tripKm))
                add((Fmt.economy(Obd.tripKm, Obd.tripFuelL) ?: "—") + " ${Fmt.economyUnit}")
                d.throttlePct?.let { add("Throttle ${it.roundToInt()}%") }
            }
            Text(
                trip.joinToString("   ·   "), fontSize = 15.sp, color = Color(0xFF9FB0E8),
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp), maxLines = 1,
            )
        }
    }
}

@Composable
fun NeonGauge(kmh: Float?, rpm: Float?, source: String, modifier: Modifier) =
    SpeedBlock(kmh, rpm, source, Bars.neon, modifier)

@Composable
fun RingGauge(label: String, value: String?, unit: String, frac: Float?, color: Color, modifier: Modifier) =
    BarTile(label, value, unit, frac, color, Bars.neon, modifier)
/** Large now-playing card with album art and transport controls. */
@Composable
fun MediaCard(modifier: Modifier, accent: Color = Color.White) {
    val ctx = LocalContext.current
    if (Ui.mediaFocus) { MiniMap(modifier); return }
    Column(modifier.trackSwipe().combinedClickable(onClick = { Ui.mediaFocus = true }, onLongClick = { Apps.openPlayer(ctx) }).padding(14.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val art = Media.art
            val artMod = Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(14.dp))
            if (art != null) Image(art, null, artMod, contentScale = ContentScale.Crop)
            else Box(artMod.background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MusicNote, null, Modifier.size(36.dp), tint = Color(0xAAFFFFFF))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                )
                Text(
                    Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings",
                    fontSize = 16.sp, color = Color(0xFFB6BEC9), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (accent == NeonPink) Waveform(Media.playing, Modifier.fillMaxWidth().height(26.dp).padding(top = 6.dp), NeonCyan, NeonPink, Color.White)
        else Waveform(Media.playing, Modifier.fillMaxWidth().height(26.dp).padding(top = 6.dp), Color(0xFF3D8BFF), Color(0xFF7FD4FF), Color.White)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ThumbButton(false, 48, accent)
            if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 60, accent) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 60, accent) { Media.replay() }
            if (!Media.playing) RoundIcon(Icons.Filled.PlayCircle, "Play", 72, accent) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            RoundIcon(Icons.Filled.SkipNext, "Next", 60, accent) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
            ThumbButton(true, 48, accent)
        }
    }
}
