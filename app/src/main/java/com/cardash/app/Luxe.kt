@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

// Warm black, ivory and a little champagne: gold is kept for the speed, the bar markers and the active control.
private val LuxInk = Color(0xFF0A0908)
private val LuxTop = Color(0xFF1C1916)
private val Ivory = Color(0xFFF2EBDC)
private val Muted = Color(0xFF8E8778)
private val Champagne = Color(0xFFE2C68C)
private val ChampagneDeep = Color(0xFF8C6F3A)
private val Copper = Color(0xFFC9785A)

/** Fine leather-like grain, tiled over the whole surface. */
private val grainBrush by lazy {
    val n = 96
    val r = java.util.Random(7)
    val px = IntArray(n * n) { (r.nextInt(20) shl 24) or (if (r.nextBoolean()) 0xFFFFFF else 0) }
    ShaderBrush(ImageShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** One continuous dash surface: top-lit warm black, grain, a soft glow on the driver's side and darker edges. */
private fun Modifier.luxeSurface(): Modifier = drawBehind {
    drawRect(Brush.verticalGradient(listOf(LuxTop, LuxInk)))
    drawRect(Brush.radialGradient(listOf(Color(0x1FE2C68C), Color.Transparent), Offset(size.width * 0.18f, size.height * 0.3f), size.width * 0.45f))
    drawRect(grainBrush)
    drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0x8C000000)), center, size.maxDimension * 0.72f))
}

/** A row of stitches, like the seam along a dash pad. */
@Composable
private fun Stitch() = Canvas(Modifier.fillMaxWidth().height(4.dp)) {
    val y = size.height / 2
    drawLine(
        Champagne.copy(alpha = 0.34f), Offset(4.dp.toPx(), y), Offset(size.width - 4.dp.toPx(), y), 1.6.dp.toPx(), StrokeCap.Round,
        PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 6.dp.toPx())),
    )
}

/** Gold hairline that fades at both ends. [sweep] below 1 draws the start-up glint travelling along it. */
@Composable
private fun Hairline(sweep: Float, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(1.dp)) {
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Champagne.copy(alpha = 0.5f), Color.Transparent)))
    if (sweep < 1f) {
        val x = size.width * sweep
        val w = size.width * 0.16f
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.9f), Color.Transparent), x - w, x + w),
            Offset(x - w, 0f), Size(w * 2, size.height),
        )
    }
}

@Composable
private fun VHairline() = Box(
    Modifier.fillMaxHeight().width(1.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Champagne.copy(alpha = 0.42f), Color.Transparent)))
)

/** Small, widely spaced capitals, like lettering engraved on an instrument. */
@Composable
private fun Engraved(text: String, color: Color = Muted, size: Int = 11) =
    Text(text.uppercase(Locale.US), fontSize = size.sp, letterSpacing = 2.6.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)

/** A slim scale with fine tick marks, a thin gold fill and a small bright marker at the reading. */
@Composable
private fun JewelBar(
    frac: Float?, modifier: Modifier, majors: Int, minorsPer: Int = 2, redFrom: Float = 2f, color: Color = Champagne, labels: Boolean = false,
) {
    val f by animateFloatAsState((frac ?: 0f).coerceIn(0f, 1f), tween(600), label = "jewel")
    Canvas(modifier.height(if (labels) 36.dp else 18.dp)) {
        val w = size.width
        val px = 1.dp.toPx()
        val y = 12.dp.toPx()
        val n = (majors * minorsPer).coerceAtLeast(1)
        for (i in 0..n) {
            val t = i / n.toFloat()
            val x = px / 2 + (w - px) * t
            val major = i % minorsPer == 0
            drawLine(
                (if (t >= redFrom) Copper else Muted).copy(alpha = if (major) 0.9f else 0.45f),
                Offset(x, y - (if (major) 9 else 6).dp.toPx()), Offset(x, y - 3.dp.toPx()), px,
            )
        }
        drawLine(Color(0x2EFFFFFF), Offset(0f, y), Offset(w, y), 2.dp.toPx(), StrokeCap.Round)
        if (redFrom < 1f) drawLine(Copper.copy(alpha = 0.7f), Offset(w * redFrom, y), Offset(w, y), 2.dp.toPx(), StrokeCap.Round)
        val c = if (f >= redFrom) Copper else color
        if (frac != null) {
            val mx = (w * f).coerceIn(4.dp.toPx(), w - 4.dp.toPx())
            if (f > 0.01f) drawLine(Brush.horizontalGradient(listOf(c.copy(alpha = 0.25f), c), 0f, mx), Offset(0f, y), Offset(mx, y), 2.dp.toPx(), StrokeCap.Round)
            drawCircle(c.copy(alpha = 0.22f), 8.dp.toPx(), Offset(mx, y))
            val h = 4.5.dp.toPx()
            drawPath(Path().apply { moveTo(mx, y - h); lineTo(mx + h, y); lineTo(mx, y + h); lineTo(mx - h, y); close() }, if (c == Champagne) GoldLight else c)
        }
        if (labels) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.dp.toPx(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT }
            for (i in 0..majors) {
                val t = i / majors.toFloat()
                paint.color = (if (t >= redFrom) Copper else Muted).toArgb()
                drawContext.canvas.nativeCanvas.drawText("$i", (w * t).coerceIn(paint.textSize * 0.35f, w - paint.textSize * 0.35f), 33.dp.toPx(), paint)
            }
        }
    }
}

@Composable
private fun Readout(label: String, value: String?, unit: String, frac: Float?, modifier: Modifier, color: Color = Ivory, bar: Boolean = true, note: String? = null) {
    Column(modifier) {
        Engraved(label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Light, color = if (value == null) Muted else color, maxLines = 1)
            Text(" $unit", fontSize = 12.sp, color = Muted, maxLines = 1, modifier = Modifier.padding(bottom = 5.dp))
        }
        if (bar) JewelBar(frac, Modifier.fillMaxWidth(), majors = 4, color = if (color == Ivory) Champagne else color)
        else Text(note ?: "", fontSize = 12.sp, color = Muted, maxLines = 1, modifier = Modifier.height(18.dp))
    }
}

/** Speed, revs and the four readings, on the driver's side. */
@Composable
private fun LuxeCluster(kmh: Float?, d: VehicleData, sweep: Float, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val num = min(maxWidth.value * 0.44f, maxHeight.value * 0.29f).coerceIn(56f, 150f)
        val shown by animateFloatAsState(kmh?.let { Fmt.speed(it).toFloat() } ?: 0f, tween(350), label = "speed")
        val car = Cars.current
        Column(Modifier.fillMaxSize().padding(start = 6.dp, end = 20.dp), verticalArrangement = Arrangement.SpaceEvenly) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    if (kmh == null) "–" else shown.roundToInt().toString(), maxLines = 1,
                    style = TextStyle(
                        brush = Brush.verticalGradient(listOf(Ivory, GoldLight, Champagne)), fontSize = num.sp, lineHeight = (num * 1.02f).sp,
                        fontWeight = FontWeight.Thin, textAlign = TextAlign.Center,
                    ),
                )
                Engraved(Fmt.speedUnit, Champagne, 13)
            }
            Column {
                JewelBar(d.rpm?.let { it / car.rpmMax }, Modifier.fillMaxWidth(), majors = car.rpmMax / 1000, redFrom = car.redline.toFloat() / car.rpmMax, labels = true)
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Engraved("Rpm × 1000")
                    Text(d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) } ?: "—", fontSize = 15.sp, fontWeight = FontWeight.Light, color = Ivory, maxLines = 1)
                }
            }
            Hairline(sweep)
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                val hot = (d.coolantC ?: 0f) > 108f
                Readout("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, d.coolantC?.let { (it - 40) / 80f }, Modifier.weight(1f), if (hot) Bad else Ivory)
                val low = (d.fuelPct ?: 100f) < 12f
                Readout("Fuel", d.fuelPct?.let { "${it.roundToInt()}" }, "%", d.fuelPct?.let { it / 100f }, Modifier.weight(1f), if (low) Bad else Ivory)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                Readout("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL), Fmt.economyUnit, null, Modifier.weight(1f), bar = false, note = "Trip ${Fmt.tripDist(Obd.tripKm)}")
                val weak = (d.voltage ?: 14f) < 11.9f
                Readout("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", d.voltage?.let { (it - 11f) / 4f }, Modifier.weight(1f), if (weak) Warn else Ivory)
            }
            val (vt, vc) = vitals(d)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (vc == Good) Champagne else vc))
                Spacer(Modifier.width(9.dp))
                Engraved(vt, if (vc == Good || vc == Dim) Muted else vc)
            }
        }
    }
}

/** Album art in a thin metal frame with a faint reflection, the track set underneath like a caption. */
@Composable
private fun LuxeMedia(modifier: Modifier) {
    if (Ui.mediaFocus) { MiniMap(modifier.padding(horizontal = 12.dp)); return }
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    BoxWithConstraints(modifier.trackSwipe().combinedClickable(onClick = { Ui.mediaFocus = true }, onLongClick = { Apps.openPlayer(ctx) })) {
        val side = min(maxWidth.value - 44f, maxHeight.value * 0.46f).coerceAtLeast(72f).dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            Engraved(if (Media.playing) "Now playing" else "Paused")
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val frame = Modifier.size(side)
                    .border(1.dp, Brush.linearGradient(listOf(GoldLight, ChampagneDeep, Champagne, ChampagneDeep)), RoundedCornerShape(5.dp))
                    .padding(5.dp).clip(RoundedCornerShape(2.dp))
                if (art != null) {
                    Image(art, null, frame, contentScale = ContentScale.Crop)
                    Image(
                        art, null, Modifier.padding(top = 3.dp).width(side - 10.dp).height(16.dp).graphicsLayer { scaleY = -1f; alpha = 0.2f }.blur(3.dp),
                        contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter,
                    )
                } else {
                    Box(frame.background(Color(0x12FFFFFF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(40.dp), tint = Muted) }
                    Spacer(Modifier.height(19.dp))
                }
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                    fontSize = 20.sp, lineHeight = 25.sp, fontFamily = FontFamily.Serif, color = Ivory, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    (Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings").uppercase(Locale.US),
                    fontSize = 11.sp, letterSpacing = 2.2.sp, color = Champagne, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (Media.durationMs > 0) {
                val pos = Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L
                val frac = if (now > 0) (pos.toFloat() / Media.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0x2EFFFFFF))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Brush.horizontalGradient(listOf(ChampagneDeep, GoldLight))))
                }
            } else Hairline(1f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                ThumbButton(false, 46, Ivory)
                if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 50, Ivory) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 50, Ivory) { Media.replay() }
                if (!Media.playing) Box(
                    Modifier.size(54.dp).clip(CircleShape).border(1.3.dp, Champagne, CircleShape).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp), tint = Champagne) }
                RoundIcon(Icons.Filled.SkipNext, "Next", 50, Ivory) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
                ThumbButton(true, 46, Ivory)
            }
        }
    }
}

/**
 * "Luxe": one warm-black surface with leather grain and stitched seams instead of boxed cards. Sections are
 * divided by gold hairlines; the speed is a large thin numeral and every level is a slim engraved scale.
 */
@Composable
fun LuxeLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, _) = currentSpeed()
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(Unit) { sweep.animateTo(1f, tween(1800, delayMillis = 300)) }
    Column(Modifier.fillMaxSize().luxeSurface().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Box(Modifier.fillMaxWidth().height(36.dp)) {
            StatusStrip(Modifier.fillMaxSize(), tint = Champagne, showClock = false)
            Text(clockText(), fontSize = 22.sp, fontWeight = FontWeight.Light, letterSpacing = 2.sp, color = Ivory, modifier = Modifier.align(Alignment.Center))
        }
        Stitch()
        Row(Modifier.weight(1f).padding(vertical = 8.dp)) {
            LuxeCluster(kmh, d, sweep.value, Modifier.weight(0.36f).fillMaxHeight())
            VHairline()
            LuxeMedia(Modifier.weight(0.29f).fillMaxHeight())
            VHairline()
            Spacer(Modifier.width(14.dp))
            val shape = RoundedCornerShape(14.dp)
            map(Modifier.weight(0.35f).fillMaxHeight().clip(shape).border(1.dp, Brush.verticalGradient(listOf(Champagne.copy(alpha = 0.7f), ChampagneDeep.copy(alpha = 0.35f))), shape))
        }
        Stitch()
    }
}
