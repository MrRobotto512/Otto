@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.text.ExperimentalTextApi::class)

package com.cardash.app

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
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

// One colour per meaning: cyan is data, amber is caution, red is critical. Nothing else is coloured.
private val HoloBg = Color(0xFF03080F)
private val Cyan = Color(0xFF63E6FF)
private val CyanDeep = Color(0xFF1787AD)
private val HDim = Color(0xFF6E97A8)
private val Amber = Color(0xFFFFB347)
private val Crit = Color(0xFFFF5A4D)

/** Orbitron at a light weight for numbers, Rajdhani for labels. */
private val Num = FontFamily(
    Font(R.font.orbitron, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.orbitron, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)
private val Lbl = FontFamily(Font(R.font.rajdhani_medium, FontWeight.Normal), Font(R.font.rajdhani_bold, FontWeight.Bold))

@Composable
private fun Label(text: String, color: Color = HDim, size: Int = 14) =
    Text(text.uppercase(Locale.US), fontSize = size.sp, letterSpacing = 2.sp, fontFamily = Lbl, color = color, maxLines = 1)

/** Thin, softly rounded outline with a faint fill: the frame the panels in this style share. */
private fun Modifier.holoFrame(fill: Boolean = true): Modifier = drawBehind {
    val r = CornerRadius(10.dp.toPx(), 10.dp.toPx())
    if (fill) drawRoundRect(Brush.verticalGradient(listOf(Color(0x24103C4E), Color(0x0A0A1C28))), cornerRadius = r)
    drawRoundRect(Brush.verticalGradient(listOf(Cyan.copy(alpha = 0.38f), Cyan.copy(alpha = 0.10f))), cornerRadius = r, style = Stroke(1.dp.toPx()))
}
/** Over the map: its edges fade into the background so it is not a boxed panel. */
@Composable
private fun BoxScope.HoloMapDecor() = Canvas(Modifier.matchParentSize()) {
    val e = 36.dp.toPx()
    val w = size.width
    val h = size.height
    val clear = Color.Transparent
    drawRect(Brush.horizontalGradient(listOf(HoloBg, clear), 0f, e), size = Size(e, h))
    drawRect(Brush.horizontalGradient(listOf(clear, HoloBg), w - e, w), Offset(w - e, 0f), Size(e, h))
    drawRect(Brush.verticalGradient(listOf(HoloBg, clear), 0f, e), size = Size(w, e))
    drawRect(Brush.verticalGradient(listOf(clear, HoloBg), h - e, h), Offset(0f, h - e), Size(w, e))
}

/**
 * The main readout: a large glowing speed, and revs as a wide strip of small segments over a ticked scale.
 * Straight lines only: no dials.
 */
@Composable
private fun HoloSpeed(kmh: Float?, rpm: Float?, modifier: Modifier) {
    val car = Cars.current
    val rf by animateFloatAsState(((rpm ?: 0f) / car.rpmMax).coerceIn(0f, 1f), tween(300), label = "holo-rpm")
    val red = car.redline.toFloat() / car.rpmMax
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val num = min(maxWidth.value * 0.31f, maxHeight.value * 0.42f).coerceIn(56f, 120f) // three digits must fit the column
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                kmh?.let { Fmt.speed(it).toString() } ?: "--", fontSize = num.sp, lineHeight = (num * 1.06f).sp,
                fontFamily = Num, fontWeight = FontWeight.Normal, color = Color.White, maxLines = 1,
                style = TextStyle(shadow = Shadow(Cyan.copy(alpha = 0.6f), Offset.Zero, 42f)),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(Fmt.speedUnit, Cyan, 17)
                // The posted limit, right under the speed it is compared with; red when over it.
                SpeedLimit.kmh?.let { limit ->
                    val c = if (speeding(kmh, limit)) Crit else Color.White
                    Spacer(Modifier.width(16.dp))
                    Row(
                        Modifier.border(1.dp, c.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Label("limit", if (c == Crit) Crit else HDim, 14)
                        Spacer(Modifier.width(8.dp))
                        Text(limitText(limit), fontSize = 22.sp, lineHeight = 26.sp, fontFamily = Num, fontWeight = FontWeight.Medium, color = c, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height((num * 0.14f).dp))
            Canvas(Modifier.fillMaxWidth().height(48.dp)) {
                val w = size.width
                val px = 1.dp.toPx()
                val barH = 14.dp.toPx()
                // soft light under the lit part, then the segments themselves
                if (rf > 0.01f) drawContext.canvas.nativeCanvas.drawRect(
                    0f, 1.dp.toPx(), w * rf, barH - 1.dp.toPx(),
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (if (rf >= red) Crit else Cyan).copy(alpha = 0.5f).toArgb(); maskFilter = BlurMaskFilter(12.dp.toPx(), BlurMaskFilter.Blur.NORMAL) },
                )
                val n = 64
                val slot = w / n
                for (i in 0 until n) {
                    val t = (i + 0.5f) / n
                    val lit = t <= rf
                    val col = if (t >= red) Crit else Cyan
                    drawRect(col.copy(alpha = if (lit) 1f else if (t >= red) 0.3f else 0.14f), Offset(i * slot, 0f), Size(slot * 0.6f, barH))
                }
                val y = barH + 6.dp.toPx()
                drawLine(Cyan.copy(alpha = 0.3f), Offset(0f, y), Offset(w, y), px)
                val top = car.rpmMax / 1000
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14.dp.toPx(); textAlign = Paint.Align.CENTER }
                for (i in 0..top) {
                    val x = w * i / top.toFloat()
                    val c = if (i * 1000 >= car.redline) Crit else HDim
                    drawLine(c, Offset(x.coerceIn(px / 2, w - px / 2), y), Offset(x.coerceIn(px / 2, w - px / 2), y + 5.dp.toPx()), px)
                    paint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("$i", x.coerceIn(paint.textSize * 0.35f, w - paint.textSize * 0.35f), y + 21.dp.toPx(), paint)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Label("rpm × 1000")
                Text(rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) } ?: "--", fontSize = 18.sp, fontFamily = Num, color = if (rf >= red) Crit else Cyan, maxLines = 1)
            }
        }
    }
}
/** A level as a row of small blocks: lit ones full height, unlit ones a faint low line. */
@Composable
private fun SegBar(frac: Float?, modifier: Modifier, color: Color = Cyan) {
    val f by animateFloatAsState((frac ?: 0f).coerceIn(0f, 1f), tween(500), label = "holo-bar")
    Canvas(modifier.height(9.dp)) {
        val n = 36
        val slot = size.width / n
        for (i in 0 until n) {
            val lit = (i + 0.5f) / n <= f
            val bh = if (lit) size.height else size.height * 0.4f
            drawRect(color.copy(alpha = if (lit) 1f else 0.16f), Offset(i * slot, size.height - bh), Size(slot * 0.58f, bh))
        }
    }
}

@Composable
private fun Telemetry(label: String, frac: Float?, value: String, color: Color = Cyan) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(label, modifier = Modifier.width(86.dp))
        SegBar(frac, Modifier.weight(1f), color)
        Text(
            value, fontSize = 17.sp, fontFamily = Num, color = if (color == Cyan) Color.White else color, maxLines = 1,
            textAlign = TextAlign.End, modifier = Modifier.width(82.dp),
        )
    }
}

@Composable
private fun Label(text: String, modifier: Modifier) =
    Text(text.uppercase(Locale.US), fontSize = 14.sp, letterSpacing = 2.sp, fontFamily = Lbl, color = HDim, maxLines = 1, modifier = modifier)

@Composable
private fun HoloStat(label: String, value: String, unit: String, color: Color = Color.White) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 20.sp, lineHeight = 24.sp, fontFamily = Num, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", fontSize = 15.sp, fontFamily = Lbl, color = HDim, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
        }
        Label(label, size = 14)
    }
}

@Composable
private fun HoloMedia(modifier: Modifier) {
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    Column(
        modifier.holoFrame().trackSwipe().combinedClickable(onClick = { Apps.openPlayer(ctx) }, onLongClick = { Apps.openPlayer(ctx) })
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(if (Media.playing) "Audio · live" else "Audio · standby", if (Media.playing) Cyan else HDim)
            Spacer(Modifier.weight(1f))
            Apps.all.firstOrNull { it.pkg == Media.pkg }?.let { Image(it.icon, null, Modifier.size(20.dp)) }
        }
        Box(Modifier.weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            // The cover is muted and washed with cyan so a bright photo does not fight the instruments.
            val artMod = Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
            if (art != null) {
                Image(art, null, artMod.nowPlaying(art), contentScale = ContentScale.Crop, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.45f) }))
                Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(listOf(Color(0x1463E6FF), Color(0x5903080F)))))
            } else Box(artMod.background(Color(0x1463E6FF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(34.dp), tint = HDim) }
        }
        Waveform(Media.playing, Modifier.fillMaxWidth().height(34.dp), CyanDeep, Cyan, Color.White)
        Spacer(Modifier.height(8.dp))
        Text(
            Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
            fontSize = 21.sp, lineHeight = 24.sp, fontFamily = Lbl, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
        )
        Text(
            (Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings").uppercase(Locale.US),
            fontSize = 16.sp, letterSpacing = 1.4.sp, fontFamily = Lbl, color = HDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (Media.durationMs > 0) {
            val pos = Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L
            val frac = if (now > 0) (pos.toFloat() / Media.durationMs).coerceIn(0f, 1f) else 0f
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(2.dp).background(Cyan.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(glide(frac)).fillMaxHeight().background(Cyan))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ThumbButton(false, 44)
            if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 50) { Media.replay() }
            if (!Media.playing) Box(
                Modifier.size(50.dp).clip(CircleShape).border(1.5.dp, Cyan, CircleShape).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }, contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(30.dp), tint = Cyan) }
            RoundIcon(Icons.Filled.SkipNext, "Next", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
            ThumbButton(true, 44)
        }
    }
}

/**
 * "Holo": a holographic cockpit. A light-grid floor runs to the horizon and moves with the vehicle, the map is
 * cyan linework with see-through buildings, and the speed is a large glowing numeral over a strip of rev segments.
 */
@Composable
fun HoloLayout(map: @Composable (Modifier) -> Unit) {
    val d = Shown.data
    val (kmh, _) = shownSpeed()
    DisposableEffect(Unit) {
        MapPad.start = 14.dp; MapPad.top = 12.dp; MapPad.limitHolders++
        MapHost.decor = { HoloMapDecor() }
        onDispose { MapPad.start = 0.dp; MapPad.top = 0.dp; MapPad.limitHolders--; MapHost.decor = null }
    }
    // The floor grid advances at a rate set by speed; the phase is read only while drawing.
    val phase = remember { mutableFloatStateOf(0f) }
    val speed by rememberUpdatedState(kmh ?: 0f)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { t ->
            if (last != 0L && speed > 1f) phase.floatValue = (phase.floatValue + (t - last) / 1e9f * (speed / 70f)) % 1f
            last = t
        }
    }
    Column(
        Modifier.fillMaxSize().background(HoloBg).drawBehind {
            val w = size.width
            val h = size.height
            val hz = h * 0.47f
            val vp = Offset(w * 0.19f, hz) // behind the speed, which is on the driver's side
            drawRect(Brush.radialGradient(listOf(Color(0x3322A6CF), Color.Transparent), vp, w * 0.4f))
            val fade = Brush.verticalGradient(listOf(Color.Transparent, Cyan.copy(alpha = 0.20f)), hz, h)
            for (i in -16..16) drawLine(fade, vp, Offset(vp.x + i * w * 0.13f, h), 1.dp.toPx())
            for (k in 0 until 12) {
                val t = (k + phase.floatValue) / 12f
                val y = hz + (h - hz) * t * t
                drawLine(Cyan.copy(alpha = 0.22f * t), Offset(0f, y), Offset(w, y), 1.dp.toPx())
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Cyan.copy(alpha = 0.10f), Color.Transparent), hz - 18.dp.toPx(), hz + 18.dp.toPx()), Offset(0f, hz - 18.dp.toPx()), Size(w, 36.dp.toPx()))
        }.padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(clockText(), fontSize = 17.sp, fontFamily = Num, color = Color.White, maxLines = 1)
            Spacer(Modifier.width(16.dp))
            Weather.tempC?.let { Text(Fmt.temp(it) + Fmt.tempUnit, fontSize = 16.sp, fontFamily = Lbl, fontWeight = FontWeight.Bold, color = Cyan, maxLines = 1) }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) { Label(Weather.place ?: "", size = 15) }
            val live = Obd.status == ObdStatus.CONNECTED || Obd.status == ObdStatus.DEMO
            Label(Obd.statusText, if (live) Cyan else if (Obd.status == ObdStatus.ERROR) Crit else Amber, 15)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.5f), Cyan.copy(alpha = 0.08f), Cyan.copy(alpha = 0.5f)))))
        Row(Modifier.weight(1f).padding(top = 8.dp, bottom = 4.dp)) {
            Column(
                Modifier.weight(0.35f).fillMaxHeight().padding(start = 6.dp, end = 18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                HoloSpeed(kmh, d.rpm, Modifier.weight(1f).fillMaxWidth())
                val hot = (d.coolantC ?: 0f) > 108f
                Telemetry("Coolant", d.coolantC?.let { (it - 40) / 80f }, d.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit } ?: "--", if (hot) Crit else Cyan)
                val fuel = d.fuelPct ?: 100f
                Telemetry("Fuel", d.fuelPct?.let { it / 100f }, d.fuelPct?.let { "${it.roundToInt()}%" } ?: "--", if (fuel < 12f) Crit else if (fuel < 20f) Amber else Cyan)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Cyan.copy(alpha = 0.16f)))
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    HoloStat("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL) ?: "--", Fmt.economyUnit)
                    HoloStat("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "V", if ((d.voltage ?: 14f) < 11.9f) Amber else Color.White)
                    val (vt, vc) = vitals(d)
                    if (vc == Good || vc == Dim) HoloStat("Status", if (vc == Good) "OK" else "--", "", if (vc == Good) Cyan else HDim)
                    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(vt.uppercase(Locale.US), fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 1.sp, fontFamily = Lbl, fontWeight = FontWeight.Bold, color = if (vc == Bad) Crit else Amber, maxLines = 1)
                        Label("alert", if (vc == Bad) Crit else Amber, 14)
                    }
                }
            }
            // With nothing loaded the music column folds into one row under a wider map.
            if (mediaIdle) Column(Modifier.weight(0.65f).fillMaxHeight()) {
                map(Modifier.weight(1f).fillMaxWidth())
                IdleMediaBar(Modifier.padding(top = 8.dp, bottom = 6.dp).fillMaxWidth().height(56.dp).holoFrame(), Cyan, Lbl)
            } else {
                map(Modifier.weight(0.38f).fillMaxHeight())
                HoloMedia(Modifier.weight(0.27f).fillMaxHeight().padding(start = 12.dp, top = 6.dp, bottom = 8.dp))
            }
        }
    }
}
