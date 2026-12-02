@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.basicMarquee
import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Palette from the "Style I — Aero Cyberpunk" handoff.
val CyCarbon = Color(0xFF0B0D13)
val CyCarbon2 = Color(0xFF11151F)
val CyCyan = Color(0xFF00F0FF)
val CyOrange = Color(0xFFFF5E00)
val CyMagenta = Color(0xFFFF007F)
val CyGreen = Color(0xFF00FF88)
/** Rajdhani for labels (kept under the old name), Orbitron for numbers and gauges. */
private val Mono = FontFamily(Font(R.font.rajdhani_medium, FontWeight.Normal), Font(R.font.rajdhani_bold, FontWeight.Bold))
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Orbitron = FontFamily(
    Font(R.font.orbitron, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.orbitron, FontWeight.Black, variationSettings = FontVariation.Settings(FontVariation.weight(900))),
)

private val CyberBars = BarStyle(
    colors = listOf(CyCyan, CyCyan, CyOrange), track = Color(0xFF131A24), red = Color(0xFFFF2A2A), label = Color(0xFF9FC6CF), accent = CyCyan,
    segments = 44, glow = true, barDp = 22, weight = FontWeight.Black, numFamily = Orbitron, family = Mono, tileBg = Color(0xFF0D131C), corner = 4,
)

private fun glow(color: Color, radius: Float = 22f) = Shadow(color.copy(alpha = 0.85f), Offset.Zero, radius)

/** Soft neon halo around a rounded rectangle, drawn just outside the element. */
private fun Modifier.neonGlow(color: Color, corner: Float = 22f) = drawBehind {
    val r = corner.dp.toPx()
    for ((w, a) in listOf(14f to 0.06f, 9f to 0.10f, 5f to 0.18f))
        drawRoundRect(color.copy(alpha = a), cornerRadius = CornerRadius(r, r), style = Stroke(w.dp.toPx()))
}

/** "Aero": 50/50 split — pitched neon map on the left, segmented tach, badges and media on the right. */
@Composable
fun AeroLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, _) = currentSpeed()
    Row(
        Modifier.fillMaxSize().background(CyCarbon)
            .drawBehind {
                // subtle carbon weave
                val step = 7.dp.toPx()
                var x = -size.height
                while (x < size.width) {
                    drawLine(Color.White.copy(alpha = 0.022f), Offset(x, 0f), Offset(x + size.height, size.height), 1f)
                    drawLine(Color.Black.copy(alpha = 0.25f), Offset(x + step / 2, size.height), Offset(x + step / 2 + size.height, 0f), 1f)
                    x += step
                }
            }
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ---- Left half: navigation
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val shape = CutCornerShape(topStart = 22.dp, bottomEnd = 22.dp)
            map(Modifier.fillMaxSize().clip(shape).border(1.5.dp, Brush.verticalGradient(listOf(CyCyan, CyCyan.copy(alpha = 0.25f))), shape))
            DisposableEffect(Unit) {
                MapHost.decor = {
            HudBrackets(Modifier.matchParentSize())
            if (Nav.route == null && Nav.results.isEmpty()) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(14.dp)
                        .clip(CutCornerShape(topEnd = 14.dp)).background(Color(0xE60A1118))
                        .border(1.dp, CyCyan.copy(alpha = 0.6f), CutCornerShape(topEnd = 14.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.NearMe, null, Modifier.size(20.dp), tint = CyCyan)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            (SpeedLimit.street ?: Weather.place ?: "LOCATING").uppercase(), fontSize = 15.sp, fontFamily = Orbitron, fontWeight = FontWeight.Bold,
                            color = CyCyan, style = TextStyle(shadow = glow(CyCyan, 14f)), maxLines = 1,
                        )
                        Text(
                            "Dest: —  •  " + clockText() + (Weather.tempC?.let { "  •  ${Fmt.temp(it)}${Fmt.tempUnit}" } ?: ""),
                            fontSize = 15.sp, fontFamily = Mono, color = Color(0xFF8FB7C2), maxLines = 1,
                        )
                    }
                }
            }
                }
                onDispose { MapHost.decor = null }
            }
        }
        // ---- Right half: telemetry + media
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(0.6f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CyberRpmGauge(d.rpm, kmh, Modifier.weight(0.6f).fillMaxHeight())
                Column(Modifier.weight(0.4f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        val temp = d.coolantC
                        val hot = (temp ?: 0f) > 108f
                        CyberDial(
                            "Coolant", temp?.let { Fmt.temp(it) }, Fmt.tempUnit,
                            temp?.let { (it - 40f) / 100f }, if (hot) CyOrange else CyCyan, Modifier.weight(1f).fillMaxHeight().padding(3.dp),
                        )
                        LinkBadge(Modifier.weight(1f).fillMaxHeight().padding(3.dp))
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val boost = d.boostPsi
                        if (!Prefs.turbo) CyberDial("Load", d.loadPct?.let { "${it.roundToInt()}" }, "%", d.loadPct?.div(100f), CyOrange, Modifier.weight(1f).fillMaxHeight().padding(3.dp))
                        else CyberDial(
                            if ((boost ?: 0f) < 0f) "Vacuum" else "Turbo", boost?.let { String.format(Locale.US, "%.1f", abs(it)) }, "psi",
                            boost?.let { it / 20f }, CyOrange, Modifier.weight(1f).fillMaxHeight().padding(3.dp),
                        )
                        Column(Modifier.weight(1f).padding(start = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            ReadoutLine(if (Prefs.imperial) "MPG" else "L/100", Fmt.economy(Obd.tripKm, Obd.tripFuelL))
                            ReadoutLine("FUEL", d.fuelPct?.let { "${it.roundToInt()}%" })
                            ReadoutLine("BAT", d.voltage?.let { String.format(Locale.US, "%.1fV", it) })
                            val (vt, vc) = vitals(d)
                            Text(
                                (when (vt) { "Vitals OK" -> "DTC: OK"; "Check engine" -> "DTC: FAULT"; "No vehicle data" -> "NO DATA"; else -> vt }).uppercase(), fontSize = 15.sp, fontFamily = Mono, fontWeight = FontWeight.Bold,
                                color = if (vc == Good) CyGreen else if (vc == Dim) Color(0xFF5E6B78) else CyOrange, maxLines = 1,
                            )
                        }
                    }
                }
            }
            CyberMedia(Modifier.weight(0.4f).fillMaxWidth())
        }
    }
}

/** Corner brackets and edge ticks over the map, purely decorative (does not take touches). */
@Composable
private fun HudBrackets(modifier: Modifier) {
    Canvas(modifier) {
        val m = 10.dp.toPx()
        val len = 30.dp.toPx()
        val sw = 2.5.dp.toPx()
        val c = CyCyan
        val w = size.width
        val h = size.height
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(c.copy(alpha = 0.25f), Offset(x, y), Offset(x + dx * len, y), sw * 2.6f)
            drawLine(c.copy(alpha = 0.25f), Offset(x, y), Offset(x, y + dy * len), sw * 2.6f)
            drawLine(c, Offset(x, y), Offset(x + dx * len, y), sw, cap = StrokeCap.Square)
            drawLine(c, Offset(x, y), Offset(x, y + dy * len), sw, cap = StrokeCap.Square)
        }
        corner(w - m, m, -1f, 1f); corner(m, h - m, 1f, -1f)
        corner(m + 16.dp.toPx(), m, 1f, 1f); corner(w - m - 16.dp.toPx(), h - m, -1f, -1f)
        for (i in 1..5) {
            val y = h * i / 6f
            drawLine(c.copy(alpha = 0.45f), Offset(w - m, y), Offset(w - m - (if (i == 3) 14 else 7).dp.toPx(), y), 1.5.dp.toPx())
        }
    }
}

/** Big digital speed over a segmented cyan-to-orange RPM bar. */
@Composable
fun CyberRpmGauge(rpm: Float?, kmh: Float?, modifier: Modifier) =
    SpeedBlock(kmh, rpm, "", CyberBars, modifier)

@Composable
private fun CyberDial(label: String, value: String?, unit: String, frac: Float?, color: Color, modifier: Modifier) =
    BarTile(label, value, unit, frac, color, CyberBars, modifier)
/** Round badge for the adapter link: Bluetooth icon, state and a link-strength style bar. */
@Composable
private fun LinkBadge(modifier: Modifier) {
    val (color, text) = when (Obd.status) {
        ObdStatus.CONNECTED -> CyGreen to "CONNECTED"
        ObdStatus.DEMO -> CyCyan to "DEMO"
        ObdStatus.CONNECTING -> CyOrange to "LINKING"
        ObdStatus.ERROR -> CyOrange to "NO LINK"
        ObdStatus.OFF -> Color(0xFF5E6B78) to "NO ADAPTER"
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dim = min(maxWidth, maxHeight)
        Column(
            Modifier.size(dim).neonGlow(color, 6f).clip(RoundedCornerShape(6.dp))
                .background(Brush.radialGradient(listOf(Color(0xFF141B28), Color(0xFF080A10))))
                .border(2.dp, color, RoundedCornerShape(6.dp)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Filled.Bluetooth, null, Modifier.size(dim * 0.2f), tint = CyCyan)
            Text(
                (Prefs.obdName ?: "OBD LINK").take(10), fontSize = (dim.value * 0.12f).coerceAtLeast(10f).sp, fontWeight = FontWeight.Bold, fontFamily = Mono,
                color = Color.White, maxLines = 1,
            )
            Text(text, fontSize = (dim.value * 0.095f).coerceAtLeast(9f).sp, fontFamily = Mono, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
            Spacer(Modifier.height(dim * 0.025f))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val bars = when (Obd.status) { ObdStatus.CONNECTED, ObdStatus.DEMO -> 4; ObdStatus.CONNECTING -> 2; else -> 0 }
                repeat(4) { i ->
                    Box(Modifier.size(dim * 0.07f, dim * 0.045f).clip(RoundedCornerShape(2.dp)).background(if (i < bars) color else Color(0xFF1C2530)))
                }
            }
        }
    }
}

@Composable
private fun ReadoutLine(label: String, value: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label:", fontSize = 15.sp, fontFamily = Mono, color = Color(0xFF8FB7C2), modifier = Modifier.width(40.dp))
        Text(value ?: "--", fontSize = 12.sp, softWrap = false, fontFamily = Orbitron, fontWeight = FontWeight.Bold, color = if (value == null) Color(0xFF5E6B78) else CyCyan, maxLines = 1)
    }
}

/** Animated bars: lively while playing, a flat low line when paused. */
@Composable
fun Waveform(playing: Boolean, modifier: Modifier, from: Color = CyCyan, to: Color = CyMagenta, peak: Color = Color(0xFFFFE14D)) {
    val t by rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "phase",
    )
    Canvas(modifier) {
        val n = 34
        val slot = size.width / n
        val bw = slot * 0.55f
        for (i in 0 until n) {
            val h = if (playing) {
                val a = abs(sin(t * (1 + i % 4) + i * 0.9f))
                val b = 0.55f + 0.45f * sin(t * 2 + i * 0.37f)
                (0.14f + 0.86f * a * b).coerceIn(0.1f, 1f)
            } else 0.1f
            val col = lerp(from, to, i / (n - 1f)).let { if (h > 0.8f) lerp(it, peak, 0.6f) else it }
            val bh = h * size.height
            drawRoundRect(col, Offset(i * slot + (slot - bw) / 2, (size.height - bh) / 2), Size(bw, bh), CornerRadius(bw / 2, bw / 2))
        }
    }
}

@Composable
private fun CyberMedia(modifier: Modifier) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    if (Ui.mediaFocus) { MiniMap(modifier.padding(6.dp).neonGlow(CyCyan, 20f).clip(shape).border(2.dp, CyCyan, shape)); return }
    Row(
        modifier.padding(6.dp).neonGlow(CyMagenta, 20f).clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xF2160A1C), Color(0xF20A0D16))))
            .border(2.dp, Brush.linearGradient(listOf(CyMagenta, Color(0xFF9B3DFF))), shape)
            .trackSwipe().combinedClickable(onClick = { Ui.mediaFocus = true }, onLongClick = { Apps.openPlayer(ctx) })
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = Media.art
        val artMod = Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).border(1.dp, CyMagenta.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
        if (art != null) Image(art, null, artMod, contentScale = ContentScale.Crop)
        else Box(artMod.background(Brush.linearGradient(listOf(Color(0xFF3A1038), Color(0xFF120A1E)))), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MusicNote, null, Modifier.size(38.dp), tint = CyMagenta)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                        fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Mono, color = Color.White, maxLines = 1, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                    Text(
                        Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings",
                        fontSize = 16.sp, fontFamily = Mono, color = Color(0xFFD9A8C6), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Apps.all.firstOrNull { it.pkg == Media.pkg }?.let { Image(it.icon, null, Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))) }
            }
            Waveform(Media.playing, Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                ThumbButton(false, 44, CyMagenta)
                if (!Media.canThumb) RoundIcon(Icons.Filled.FastRewind, "Previous", 46, CyMagenta) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 46, CyMagenta) { Media.replay() }
                if (!Media.playing) RoundIcon(Icons.Filled.PlayArrow, "Play", 52, CyMagenta) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                RoundIcon(Icons.Filled.FastForward, "Next", 46, CyMagenta) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
                ThumbButton(true, 44, CyMagenta)
            }
        }
    }
}
