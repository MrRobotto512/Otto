@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val HoloBg = Color(0xFF040A12)
private val Cyan = Color(0xFF5FE3FF)
private val CyanDeep = Color(0xFF1B8FB8)
private val HDim = Color(0xFF7FA6B8)
private val HoloBar = BarStyle(colors = listOf(CyanDeep, Cyan), track = Color(0x245FE3FF), glow = true, barDp = 6)
private val Glow = TextStyle(shadow = Shadow(Cyan.copy(alpha = 0.75f), Offset.Zero, 26f))

/** Fades the map's edges into the background so it reads as a projection rather than a boxed panel. */
@Composable
private fun BoxScope.HoloFade() = Canvas(Modifier.matchParentSize()) {
    val e = 44.dp.toPx()
    val w = size.width
    val h = size.height
    val clear = Color.Transparent
    drawRect(Brush.horizontalGradient(listOf(HoloBg, clear), 0f, e), size = Size(e, h))
    drawRect(Brush.horizontalGradient(listOf(clear, HoloBg), w - e, w), Offset(w - e, 0f), Size(e, h))
    drawRect(Brush.verticalGradient(listOf(HoloBg, clear), 0f, e), size = Size(w, e))
    drawRect(Brush.verticalGradient(listOf(clear, HoloBg), h - e, h), Offset(0f, h - e), Size(w, e))
}

/** The speed inside two glowing arcs: the outer one follows speed, the inner one revs. */
@Composable
private fun HoloRing(kmh: Float?, rpm: Float?, modifier: Modifier) {
    val car = Cars.current
    val sf by animateFloatAsState(((kmh ?: 0f) / if (Prefs.imperial) 193.12f else 240f).coerceIn(0f, 1f), tween(350), label = "holo-speed")
    val rf by animateFloatAsState(((rpm ?: 0f) / car.rpmMax).coerceIn(0f, 1f), tween(300), label = "holo-rpm")
    val red = car.redline.toFloat() / car.rpmMax
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dia = min(maxWidth.value, maxHeight.value)
        Canvas(Modifier.size(dia.dp)) {
            val c = center
            val r = size.minDimension / 2 - 20.dp.toPx()
            fun arc(color: Color, radius: Float, from: Float, sweep: Float, width: Float) = drawArc(
                color, 135f + 270f * from, 270f * sweep, false, Offset(c.x - radius, c.y - radius), Size(radius * 2, radius * 2),
                style = Stroke(width, cap = StrokeCap.Round),
            )
            drawCircle(Brush.radialGradient(listOf(Cyan.copy(alpha = 0.10f), Color.Transparent), c, r), r, c)
            for (i in 0..36) {
                val a = Math.toRadians(135.0 + 270.0 * i / 36)
                val major = i % 3 == 0
                val r0 = r + 9.dp.toPx()
                val r1 = r0 + (if (major) 7 else 4).dp.toPx()
                drawLine(
                    Cyan.copy(alpha = if (major) 0.55f else 0.25f),
                    Offset(c.x + r0 * cos(a).toFloat(), c.y + r0 * sin(a).toFloat()), Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()), 1.4.dp.toPx(),
                )
            }
            arc(Cyan.copy(alpha = 0.13f), r, 0f, 1f, 9.dp.toPx())
            if (sf > 0.004f) {
                arc(Cyan.copy(alpha = 0.20f), r, 0f, sf, 24.dp.toPx())
                arc(Cyan, r, 0f, sf, 9.dp.toPx())
            }
            val ri = r - 20.dp.toPx()
            arc(Cyan.copy(alpha = 0.10f), ri, 0f, 1f, 4.dp.toPx())
            arc(Bad.copy(alpha = 0.45f), ri, red, 1f - red, 4.dp.toPx())
            if (rf > 0.004f) arc(if (rf >= red) Bad else CyanDeep, ri, 0f, rf, 4.dp.toPx())
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                kmh?.let { Fmt.speed(it).toString() } ?: "–", fontSize = (dia * 0.27f).sp, lineHeight = (dia * 0.28f).sp,
                fontWeight = FontWeight.Light, color = Color.White, maxLines = 1, style = Glow,
            )
            Text(Fmt.speedUnit, fontSize = 15.sp, color = HDim, maxLines = 1)
            Spacer(Modifier.height((dia * 0.03f).dp))
            Text(rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) } ?: "—", fontSize = 22.sp, fontWeight = FontWeight.Light, color = Cyan, maxLines = 1)
            Text("RPM", fontSize = 11.sp, letterSpacing = 1.5.sp, color = HDim, maxLines = 1)
        }
    }
}

@Composable
private fun BarRow(icon: ImageVector, frac: Float?, value: String, color: Color? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(19.dp), tint = color ?: Cyan)
        Spacer(Modifier.width(10.dp))
        LevelBar(frac, HoloBar, Modifier.weight(1f), color = color)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = color ?: Color.White, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
    }
}

@Composable
private fun HoloStat(label: String, value: String?, unit: String, color: Color = Color.White) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Light, color = if (value == null) HDim else color, maxLines = 1)
            Text(" $unit", fontSize = 12.sp, color = HDim, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
        }
        Text(label.uppercase(Locale.US), fontSize = 10.sp, letterSpacing = 1.4.sp, color = HDim, maxLines = 1)
    }
}

@Composable
private fun HoloMedia(modifier: Modifier) {
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0x33205A70), Color(0x1A0C2230))))
            .border(1.dp, Brush.verticalGradient(listOf(Cyan.copy(alpha = 0.55f), Cyan.copy(alpha = 0.12f))), shape)
            .trackSwipe().combinedClickable(onClick = { Apps.openPlayer(ctx) }, onLongClick = { Apps.openPlayer(ctx) }).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Apps.all.firstOrNull { it.pkg == Media.pkg }?.let {
                Image(it.icon, null, Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
                Spacer(Modifier.width(8.dp))
            }
            Text(if (Media.playing) "Now playing" else "Music", fontSize = 14.sp, color = HDim, maxLines = 1)
        }
        Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            val artMod = Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
            if (art != null) Image(art, null, artMod, contentScale = ContentScale.Crop)
            else Box(artMod.background(Color(0x1F5FE3FF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(36.dp), tint = HDim) }
        }
        Waveform(Media.playing, Modifier.fillMaxWidth().height(26.dp), CyanDeep, Cyan, Color.White)
        Spacer(Modifier.height(6.dp))
        Text(
            Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
            fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
        )
        Text(
            Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings",
            fontSize = 13.sp, color = HDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (Media.durationMs > 0) {
            val pos = Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L
            val frac = if (now > 0) (pos.toFloat() / Media.durationMs).coerceIn(0f, 1f) else 0f
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x335FE3FF))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Cyan))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ThumbButton(false, 44)
            if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 50) { Media.replay() }
            if (!Media.playing) Box(
                Modifier.size(52.dp).clip(CircleShape).border(1.5.dp, Cyan, CircleShape).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp), tint = Cyan) }
            RoundIcon(Icons.Filled.SkipNext, "Next", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
            ThumbButton(true, 44)
        }
    }
}

/**
 * "Holo": a holographic cockpit. The map is recoloured as glowing cyan linework with faded edges, the speed
 * sits inside two light arcs (speed outside, revs inside) and the music card is a pane of lit glass.
 */
@Composable
fun HoloLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, _) = currentSpeed()
    DisposableEffect(Unit) {
        MapPad.start = 18.dp; MapPad.top = 14.dp
        MapHost.decor = { HoloFade() }
        onDispose { MapPad.start = 0.dp; MapPad.top = 0.dp; MapHost.decor = null }
    }
    Column(
        Modifier.fillMaxSize().background(HoloBg).drawBehind {
            drawRect(Brush.radialGradient(listOf(Color(0x3320A0C8), Color.Transparent), Offset(size.width * 0.54f, size.height * 0.42f), size.width * 0.42f))
        }.padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        StatusStrip(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 6.dp), tint = Cyan)
        Row(Modifier.weight(1f)) {
            map(Modifier.weight(0.36f).fillMaxHeight())
            Column(
                Modifier.weight(0.36f).fillMaxHeight().padding(horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HoloRing(kmh, d.rpm, Modifier.weight(1f).fillMaxWidth())
                val hot = (d.coolantC ?: 0f) > 108f
                BarRow(Icons.Filled.Thermostat, d.coolantC?.let { (it - 40) / 80f }, d.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit } ?: "—", if (hot) Bad else null)
                val low = (d.fuelPct ?: 100f) < 12f
                BarRow(Icons.Filled.LocalGasStation, d.fuelPct?.let { it / 100f }, d.fuelPct?.let { "${it.roundToInt()}%" } ?: "—", if (low) Bad else null)
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    HoloStat("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL), Fmt.economyUnit)
                    HoloStat("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", if ((d.voltage ?: 14f) < 11.9f) Warn else Color.White)
                    val (vt, vc) = vitals(d)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(if (vc == Good) Icons.Filled.CheckCircle else Icons.Filled.Warning, null, Modifier.padding(top = 3.dp).size(24.dp), tint = if (vc == Good) Cyan else vc)
                        Text(vt.uppercase(Locale.US), fontSize = 10.sp, letterSpacing = 1.sp, color = if (vc == Good || vc == Dim) HDim else vc, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
            HoloMedia(Modifier.weight(0.28f).fillMaxHeight().padding(top = 14.dp, bottom = 14.dp))
        }
    }
}
