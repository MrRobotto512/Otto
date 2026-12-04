@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.basicMarquee
import android.view.KeyEvent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** Flat, quiet colours in the spirit of a Tesla centre screen; light when the map is light. */
class TeslaColors(val bg: Color, val card: Color, val text: Color, val dim: Color, val line: Color, val car: List<Color>, val glass: Color)

val TeslaDark = TeslaColors(
    Color(0xFF16171A), Color(0xFF222326), Color(0xFFF2F2F2), Color(0xFF8C8F94), Color(0xFF2E3034),
    listOf(Color(0xFFE9EAEC), Color(0xFFB9BCC2)), Color(0xFF1B1D21),
)
private val TeslaLight = TeslaColors(
    Color(0xFFF3F3F3), Color(0xFFFFFFFF), Color(0xFF16171A), Color(0xFF6C6F74), Color(0xFFDADBDD),
    listOf(Color(0xFFFFFFFF), Color(0xFFD5D7DB)), Color(0xFF2A2D33),
)

/**
 * "Tesla": a calm status column on the left (speed, the car on its lane, a few vitals, media)
 * and an edge-to-edge map filling the rest. Follows the Dark map setting for light/dark.
 */
@Composable
fun TeslaLayout(map: @Composable (Modifier) -> Unit) {
    val c = if (Prefs.darkMap) TeslaDark else TeslaLight
    val d = Obd.data
    val (kmh, src) = currentSpeed()
    Row(Modifier.fillMaxSize().background(c.bg)) {
        // Status column on the driver's side, map filling the rest.
        Column(Modifier.weight(0.34f).fillMaxHeight().padding(horizontal = 14.dp, vertical = 12.dp)) {
            // top line: fuel like Tesla's range readout, clock, link state
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.LocalGasStation, null, Modifier.size(18.dp), tint = if ((d.fuelPct ?: 100f) < 12f) Bad else c.dim)
                Spacer(Modifier.width(5.dp))
                Text(d.fuelPct?.let { "${it.roundToInt()}%" } ?: "—", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text)
                Spacer(Modifier.weight(1f))
                Text(clockText(), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.text)
                Weather.tempC?.let {
                    Spacer(Modifier.width(10.dp))
                    Text(Fmt.temp(it) + Fmt.tempUnit, fontSize = 16.sp, color = c.dim)
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        kmh?.let { Fmt.speed(it).toString() } ?: "0",
                        fontSize = 104.sp, lineHeight = 106.sp, fontWeight = FontWeight.Medium, color = c.text, letterSpacing = (-2).sp, maxLines = 1,
                    )
                    Text(Fmt.speedUnit.uppercase(), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = c.dim, letterSpacing = 2.sp)
                }
                ClusterLimit(kmh, Modifier.align(Alignment.TopEnd).padding(top = 8.dp))
            }
            CarOnRoad(kmh ?: 0f, c, Modifier.weight(1f).fillMaxWidth())
            val (vt, vc) = vitals(d)
            if (vc != Good && vc != Dim) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, Modifier.size(18.dp), tint = vc)
                    Spacer(Modifier.width(6.dp))
                    Text(vt, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = vc)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TeslaStat("Engine", d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "rpm", c)
                TeslaStat("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, c)
                TeslaStat("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", c)
                TeslaStat("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL), Fmt.economyUnit, c)
            }
            Spacer(Modifier.height(10.dp))
            if (mediaIdle) IdleMediaBar(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp)).background(c.card), c.text) else TeslaMedia(c)
            if (src == "GPS") Text("Speed from GPS", fontSize = 14.sp, color = c.dim, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
        map(Modifier.weight(0.66f).fillMaxHeight())
    }
}

@Composable
private fun TeslaStat(label: String, value: String?, unit: String, c: TeslaColors) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = if (value == null) c.dim else c.text, maxLines = 1)
            Text(" $unit", fontSize = 14.sp, color = c.dim, modifier = Modifier.padding(bottom = 2.dp), maxLines = 1)
        }
        Text(label, fontSize = 14.sp, color = c.dim, maxLines = 1)
    }
}

/** The selected vehicle from above in its own colour, on its lane; the lane dashes scroll while moving. */
@Composable
fun CarOnRoad(kmh: Float, c: TeslaColors, modifier: Modifier) {
    val phase by rememberInfiniteTransition(label = "lane").animateFloat(
        0f, 1f, infiniteRepeatable(tween(700, easing = LinearEasing)), label = "dash",
    )
    val car = Cars.current
    androidx.compose.foundation.layout.Box(modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
    Canvas(Modifier.matchParentSize()) {
        val w = size.width
        val h = size.height
        val carH = (h * 0.80f).coerceAtMost(w * 1.2f)
        val carW = carH * 0.47f
        val cx = w / 2
        val top = (h - carH) / 2
        val lane = carW * 1.0f

        val dash = h * 0.11f
        val moving = if (kmh > 1f) phase * dash * 2 else 0f
        for (side in listOf(-1f, 1f)) {
            val x = cx + side * lane
            drawLine(c.dim.copy(alpha = 0.55f), Offset(x, 0f), Offset(x, h), 3f, cap = StrokeCap.Round)
            val x2 = cx + side * lane * 2.9f
            drawLine(
                c.dim.copy(alpha = 0.3f), Offset(x2, -dash * 2), Offset(x2, h), 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash), -moving),
            )
        }
        drawRoundRect(
            Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent), Offset(cx, top + carH / 2), carH * 0.62f),
            Offset(cx - carW * 0.75f, top - carH * 0.05f), Size(carW * 1.5f, carH * 1.1f),
        )
    }
    // the same drawing of the selected vehicle that the Vehicle page uses, in its paint colour
    TruckFromAbove(car, Body.data, Modifier.fillMaxWidth().fillMaxHeight(0.80f), line = c.text.copy(alpha = 0.85f), paint = car.body.copy(alpha = 0.92f))
    }
}
@Composable
private fun TeslaMedia(c: TeslaColors) {
    val ctx = LocalContext.current
    // Title on its own line, controls under it: side by side the title was squeezed to a few letters.
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card)
            .trackSwipe().combinedClickable(onClick = { Apps.openPlayer(ctx) }, onLongClick = { Apps.openPlayer(ctx) }).padding(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        val art = Media.art
        val artMod = Modifier.size(46.dp).clip(RoundedCornerShape(8.dp))
        if (art != null) Image(art, null, artMod, contentScale = ContentScale.Crop)
        else Box(artMod.background(c.line), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, tint = c.dim) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 1, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
            Text(Media.artist ?: "", fontSize = 15.sp, color = c.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (Media.canThumb) ThumbButton(false, 44, c.text) else TeslaIcon(Icons.Filled.SkipPrevious, c) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        if (Media.canReplay) TeslaIcon(Icons.Filled.Replay, c) { Media.replay() }
        if (!Media.playing) TeslaIcon(Icons.Filled.PlayArrow, c) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        TeslaIcon(Icons.Filled.SkipNext, c) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
        ThumbButton(true, 44, c.text)
      }
    }
}

@Composable
private fun TeslaIcon(icon: ImageVector, c: TeslaColors, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(28.dp), tint = c.text)
    }
}
