@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import android.os.SystemClock
import android.view.KeyEvent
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private val Ice = Color(0xFF7FD4FF)
private val Ember = Color(0xFFFF8A3D)
private val GDim = Color(0xFF9FB0C6)
private val GlassBar = BarStyle(colors = listOf(Color(0xFF3D8BFF), Ice), track = Color(0x33FFFFFF), barDp = 4)

/**
 * Smoked-glass panel floating over the map. The empty pointer handler stops touches on the panel from
 * falling through and dragging the map underneath.
 */
private fun Modifier.glass(shape: Shape = RoundedCornerShape(18.dp), warm: Boolean = false): Modifier = clip(shape)
    .background(Brush.verticalGradient(listOf(Color(0xDB18232F), Color(0xDB0B121B))))
    .border(
        1.dp,
        Brush.horizontalGradient(
            if (warm) listOf(Ice.copy(alpha = 0.5f), Color.White.copy(alpha = 0.12f), Ember.copy(alpha = 0.65f))
            else listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.07f))
        ),
        shape,
    )
    .pointerInput(Unit) {}

@Composable
private fun RowScope.Cell(label: String, value: String?, unit: String, weight: Float = 1f, big: Boolean = false, color: Color = Color.White, bar: (@Composable () -> Unit)? = null) {
    Column(Modifier.weight(weight)) {
        Text(label.uppercase(Locale.US), fontSize = 14.sp, lineHeight = 16.sp, letterSpacing = 1.2.sp, color = GDim, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value ?: "—", fontSize = if (big) 40.sp else 28.sp, lineHeight = if (big) 42.sp else 31.sp,
                fontWeight = if (big) FontWeight.Bold else FontWeight.SemiBold, color = if (value == null) GDim else color, maxLines = 1,
            )
            Text(" $unit", fontSize = 15.sp, color = GDim, maxLines = 1, modifier = Modifier.padding(bottom = if (big) 7.dp else 4.dp))
        }
        bar?.invoke()
    }
}

@Composable
private fun Divider() = Box(Modifier.padding(horizontal = 12.dp).width(1.dp).height(44.dp).background(Color(0x24FFFFFF)))

@Composable
private fun InfoRow(icon: ImageVector, label: String, value: String, color: Color = Color.White) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(19.dp), tint = GDim)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 16.sp, color = GDim, maxLines = 1, modifier = Modifier.weight(1f))
        Text(value, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
    }
}

@Composable
private fun GlassMedia(modifier: Modifier) {
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    Column(
        modifier.glass().trackSwipe().combinedClickable(onClick = { Apps.openPlayer(ctx) }, onLongClick = { Apps.openPlayer(ctx) }).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Cover beside the title rather than above it: the card stays short and the speed above it stays large.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val artMod = Modifier.size(58.dp).clip(RoundedCornerShape(10.dp))
            if (art != null) Image(art, null, artMod.nowPlaying(art), contentScale = ContentScale.Crop)
            else Box(artMod.background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(28.dp), tint = GDim) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    Media.title ?: "Media", fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                )
                Text(Media.artist ?: "", fontSize = 16.sp, color = GDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (Media.durationMs > 0) {
            val pos = Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L
            val frac = if (now > 0) (pos.toFloat() / Media.durationMs).coerceIn(0f, 1f) else 0f
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(glide(frac)).fillMaxHeight().background(Ice))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            ThumbButton(false, 44)
            if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 50) { Media.replay() }
            if (!Media.playing) Box(
                Modifier.size(52.dp).clip(CircleShape).background(Color.White).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp), tint = Color(0xFF10151C)) }
            RoundIcon(Icons.Filled.SkipNext, "Next", 50) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
            ThumbButton(true, 44)
        }
    }
}

@Composable
private fun GlassSpeed(kmh: Float?, source: String, modifier: Modifier) {
    Row(modifier.glass(warm = true).padding(start = 14.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                kmh?.let { Fmt.speed(it).toString() } ?: "—", fontSize = 76.sp, lineHeight = 80.sp, fontWeight = FontWeight.SemiBold,
                color = if (kmh == null) GDim else Color.White, maxLines = 1, softWrap = false,
            )
            Text(Fmt.speedUnit + if (source.isNotEmpty()) "  ·  $source" else "", fontSize = 16.sp, color = Ice, maxLines = 1)
        }
        ClusterLimit(kmh)
    }
}

@Composable
private fun GlassVehicle(d: VehicleData, roomy: Boolean, modifier: Modifier) {
    Column(modifier.glass().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.DirectionsCar, null, Modifier.size(20.dp), tint = Color.White)
            Spacer(Modifier.weight(1f))
            ObdChip(Color(0x1FFFFFFF))
        }
        val (vt, vc) = vitals(d)
        InfoRow(if (vc == Good) Icons.Filled.CheckCircle else Icons.Filled.Warning, "Status", vt, if (vc == Dim) GDim else vc)
        InfoRow(Icons.Filled.BatteryChargingFull, "Battery", d.voltage?.let { String.format(Locale.US, "%.1f V", it) } ?: "—", if ((d.voltage ?: 14f) < 11.9f) Warn else Color.White)
        InfoRow(Icons.Filled.Route, "Trip", Fmt.tripDist(Obd.tripKm))
        // With the music card folded away there is room for the rest of the trip.
        if (roomy) {
            val tick = ticker(5000)
            val tripS = androidx.compose.runtime.remember(tick) { ((System.currentTimeMillis() - Obd.tripStart).coerceAtLeast(0) / 1000).toDouble() }
            InfoRow(Icons.Filled.Schedule, "Trip time", if (VehicleRules.tripMoved(Obd.tripKm)) Fmt.duration(tripS) else "—")
            InfoRow(Icons.Filled.Eco, "Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { "$it ${Fmt.economyUnit}" } ?: "—")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Weather.icon, null, Modifier.size(19.dp), tint = GDim)
            Spacer(Modifier.width(10.dp))
            Text(Weather.place ?: "Outside", fontSize = 16.sp, color = GDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(Weather.tempC?.let { Fmt.temp(it) + Fmt.tempUnit } ?: "—", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
        }
    }
}

/**
 * "Glass": the map fills the whole screen, tilted, with smoked-glass panels floating on it. Music and vehicle
 * cards sit on the driver's side; one telemetry strip across the top carries speed, revs, coolant, fuel and economy.
 */
@Composable
fun GlassLayout(map: @Composable (Modifier) -> Unit) {
    // Tell the map to keep its own controls (search, zoom, turn banner) and the car marker clear of the panels.
    DisposableEffect(Unit) {
        MapPad.start = GlassSide + 10.dp; MapPad.top = GlassStrip + 10.dp
        MapHost.decor = { GlassPanels() }; MapHost.decorMoves = true
        onDispose { MapPad.start = 0.dp; MapPad.top = 0.dp; MapHost.decor = null; MapHost.decorMoves = false }
    }
    map(Modifier.fillMaxSize().background(Color(0xFF0B0F17)))
}

private val GlassSide = 250.dp
private val GlassStrip = 84.dp

/** The floating panels. The live map is drawn above every layout, so these are handed to it to draw on top of itself. */
@Composable
private fun BoxScope.GlassPanels() {
    val d = Shown.data
    val (kmh, source) = shownSpeed()
    val side = GlassSide
    val strip = GlassStrip
    // while somewhere is being looked for the map has the whole screen: the side panels slide off to the left and the
    // strip off the top, and both slide back, the strip a beat after the side, once a route starts or the search closes
    val show = !Ui.mapFull
    androidx.compose.animation.AnimatedVisibility(
        show,
        enter = androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(480)) { -it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(480)),
        exit = androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(300)) { -it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(300)),
    ) { Box(Modifier.fillMaxHeight()) {
        Box(Modifier.fillMaxHeight().width(side + 90.dp).background(Brush.horizontalGradient(listOf(Color(0xB30B0F17), Color.Transparent))))
        Column(Modifier.fillMaxHeight().width(side + 10.dp).padding(start = 10.dp, top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Speed first, on the driver's side, with the posted limit beside it.
            GlassSpeed(kmh, source, Modifier.fillMaxWidth())
            if (mediaIdle) IdleMediaBar(Modifier.fillMaxWidth().height(60.dp).glass(), Ice) else GlassMedia(Modifier.fillMaxWidth())
            GlassVehicle(d, mediaIdle, Modifier.weight(1f).fillMaxWidth())
        }
    } }
    androidx.compose.animation.AnimatedVisibility(
        show, Modifier.align(Alignment.TopStart),
        enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(480, delayMillis = 140)) { -it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(480, delayMillis = 140)),
        exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(300)) { -it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(300)),
    ) {
        Row(
            Modifier.padding(start = side + 20.dp, top = 10.dp, end = 10.dp).fillMaxWidth().height(strip)
                .glass(warm = true).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val car = Cars.current
            Cell("Rpm", d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "", 1.1f) {
                LevelBar(d.rpm?.let { it / car.rpmMax }, GlassBar, Modifier.fillMaxWidth().padding(top = 3.dp), redFrom = car.redline.toFloat() / car.rpmMax)
            }
            Divider()
            Cell("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, color = if ((d.coolantC ?: 0f) > 108f) Bad else Color.White)
            Divider()
            val low = (d.fuelPct ?: 100f) < 12f
            Cell("Fuel", d.fuelPct?.let { "${it.roundToInt()}" }, "%", color = if (low) Bad else Color.White) {
                LevelBar(d.fuelPct?.let { it / 100f }, GlassBar, Modifier.fillMaxWidth().padding(top = 3.dp), color = if (low) Bad else Ember)
            }
            Divider()
            Cell("Economy", Fmt.economy(Obd.tripKm, Obd.tripFuelL), Fmt.economyUnit)
            Divider()
            Text(clockText(), fontSize = 24.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
        }
    }
}
