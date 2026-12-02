@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.basicMarquee
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Raised glass card: top-lit gradient with a hairline highlight on the upper edge. */
fun Modifier.panel(
    shape: Shape = RoundedCornerShape(24.dp),
    top: Color = Color(0xFF1E232D),
    bottom: Color = Color(0xFF101318),
    edge: Color = Color.White,
): Modifier = clip(shape)
    .background(Brush.verticalGradient(listOf(top, bottom)))
    .border(1.dp, Brush.verticalGradient(listOf(edge.copy(alpha = 0.22f), edge.copy(alpha = 0.04f))), shape)

@Composable
fun ticker(ms: Long): Long {
    val t by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(ms) }
    }
    return t
}

@Composable
fun clockText(): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(ticker(1000)))

@Composable
fun ObdChip(bg: Color = Color(0x33FFFFFF)) {
    val color = when (Obd.status) {
        ObdStatus.CONNECTED -> Good
        ObdStatus.DEMO -> Accent
        ObdStatus.CONNECTING -> Warn
        ObdStatus.ERROR -> Bad
        ObdStatus.OFF -> Dim
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(Obd.statusText, fontSize = 12.sp, color = Color(0xFFD5DAE1), maxLines = 1)
    }
}

/** Clock, weather and place on the left; OBD link and tablet battery on the right. */
@Composable
fun StatusStrip(modifier: Modifier = Modifier, tint: Color = Color(0xFFFFD36B), showClock: Boolean = true, family: FontFamily? = null, brief: Boolean = false) {
    val ctx = LocalContext.current
    val battery by produceState(-1) {
        while (true) {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            value = i?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: -1
            delay(60_000)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (showClock) {
            Text(clockText(), fontSize = 24.sp, fontWeight = FontWeight.Medium, color = Color.White, fontFamily = family, maxLines = 1)
            Spacer(Modifier.width(14.dp))
        }
        val t = Weather.tempC
        if (t != null) {
            Icon(Weather.icon, null, Modifier.size(22.dp), tint = tint)
            Spacer(Modifier.width(6.dp))
            Text(Fmt.temp(t) + Fmt.tempUnit, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            listOfNotNull(Weather.text.takeIf { it.isNotBlank() && t != null && !brief }, Weather.place).joinToString(" · "),
            fontSize = 14.sp, color = Color(0xFFAEB7C6), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f), fontFamily = family,
        )
        ObdChip()
        if (battery >= 0) {
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Filled.BatteryFull, null, Modifier.size(18.dp), tint = if (battery < 20) Bad else Color(0xFF7FE08A))
            Text("$battery%", fontSize = 13.sp, color = Color(0xFFD5DAE1), maxLines = 1)
        }
    }
}

/** Overall health in a few words, with a colour. */
fun vitals(d: VehicleData): Pair<String, Color> = when {
    !Obd.live -> "No vehicle data" to Dim
    d.milOn || d.dtcCount > 0 -> "Check engine" to Warn
    (d.coolantC ?: 0f) > 108f -> "Engine hot" to Bad
    (d.voltage ?: 14f) < 11.9f -> "Low battery" to Warn
    (d.fuelPct ?: 100f) < 12f -> "Low fuel" to Warn
    else -> "Vitals OK" to Good
}

fun vitalsDetail(d: VehicleData): String = listOfNotNull(
    d.voltage?.let { String.format(Locale.US, "%.1fV", it) },
    d.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit },
).joinToString(", ")

@Composable
fun VitalsRow(d: VehicleData, modifier: Modifier = Modifier, family: FontFamily? = null) {
    val (text, color) = vitals(d)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(if (color == Good) Icons.Filled.CheckCircle else if (color == Dim) Icons.Filled.BluetoothDisabled else Icons.Filled.Warning, null, Modifier.size(22.dp), tint = color)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, fontFamily = family)
            val det = vitalsDetail(d)
            if (det.isNotEmpty()) Text(det, fontSize = 13.sp, color = Color(0xFFAEB7C6), maxLines = 1)
        }
    }
}

@Composable
fun FuelBar(d: VehicleData, colors: List<Color>, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(17.dp), tint = colors.last())
            Spacer(Modifier.width(6.dp))
            Text("Fuel", fontSize = 13.sp, color = Color(0xFFAEB7C6), modifier = Modifier.weight(1f))
            Text(d.fuelPct?.let { "${it.roundToInt()}%" } ?: "—", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x26FFFFFF))) {
            Box(
                Modifier.fillMaxWidth(((d.fuelPct ?: 0f) / 100f).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                    .background(Brush.horizontalGradient(if ((d.fuelPct ?: 100f) < 12f) listOf(Bad, Bad) else colors))
            )
        }
    }
}

@Composable
fun StatBox(icon: ImageVector, label: String, value: String?, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x14FFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(14.dp), tint = color)
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 11.sp, color = Color(0xFFAEB7C6), maxLines = 1)
        }
        Text(value ?: "—", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (value == null) Dim else Color.White, maxLines = 1)
    }
}

/** Now-playing card: blurred album art behind, art thumbnail, progress and transport controls. Tap to open the player app. */
@Composable
fun MediaPanel(modifier: Modifier, accent: Color = Color.White, onAccent: Color = Color(0xFF14171C), family: FontFamily? = null) {
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    if (Ui.mediaFocus) { MiniMap(modifier); return }
    Box(modifier.trackSwipe().combinedClickable(onClick = { Ui.mediaFocus = true }, onLongClick = { Apps.openPlayer(ctx) })) {
        if (art != null) Image(art, null, Modifier.matchParentSize().blur(40.dp), contentScale = ContentScale.Crop, alpha = 0.75f)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x59000000), Color(0xD9000000)))))
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val artMod = Modifier.heightIn(max = 104.dp).fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                if (art != null) Image(art, null, artMod, contentScale = ContentScale.Crop)
                else Box(artMod.background(Brush.linearGradient(listOf(Color(0x40FFFFFF), Color(0x14FFFFFF)))), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MusicNote, null, Modifier.size(34.dp), tint = Color(0xB3FFFFFF))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                        lineHeight = 24.sp, fontFamily = family, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                    Text(
                        Media.artist ?: if (Media.hasAccess) "" else "Allow track info in Settings",
                        fontSize = 15.sp, color = Color(0xFFC3CAD6), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Apps.all.firstOrNull { it.pkg == Media.pkg }?.let {
                    Image(it.icon, null, Modifier.align(Alignment.Top).size(26.dp).clip(RoundedCornerShape(7.dp)))
                }
            }
            Waveform(Media.playing, Modifier.fillMaxWidth().height(26.dp).padding(top = 6.dp), accent.copy(alpha = 0.55f), accent, Color.White)
            if (Media.durationMs > 0) {
                val pos = Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L
                val frac = if (now > 0) (pos.toFloat() / Media.durationMs).coerceIn(0f, 1f) else 0f
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(accent))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                ThumbButton(false, 46)
                if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", 52) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 52) { Media.replay() }
                if (!Media.playing) Box(
                    Modifier.size(56.dp).clip(CircleShape).background(accent).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (Media.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", Modifier.size(34.dp), tint = onAccent) }
                RoundIcon(Icons.Filled.SkipNext, "Next", 52) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
                ThumbButton(true, 46)
            }
        }
    }
}

private fun speedFrac(kmh: Float?): Float = (kmh ?: 0f) / if (Prefs.imperial) 193.12f else 240f // 120 mph or 240 km/h
private fun speedLabel(major: Int): String = (major * if (Prefs.imperial) 10 else 20).toString()
private fun rpmText(rpm: Float?): String = rpm?.let { String.format(Locale.US, "%,d rpm", it.roundToInt()) } ?: ""
private fun tripEconomy(): String = Fmt.economy(Obd.tripKm, Obd.tripFuelL)?.let { "$it ${Fmt.economyUnit}" } ?: "— ${Fmt.economyUnit}"

/** "Split": navigation-priority — big map, album-art media card and a spectrum-arc vehicle card (boards A/E). */
@Composable
fun SplitLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, src) = currentSpeed()
    Row(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0D1016), Color(0xFF050608)))).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        map(Modifier.weight(0.58f).fillMaxHeight().clip(RoundedCornerShape(24.dp)))
        Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusStrip(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 6.dp), brief = true)
            MediaPanel(Modifier.weight(0.42f).fillMaxWidth().panel(top = Color(0xFF2A2433), bottom = Color(0xFF14161C)))
            Column(Modifier.weight(0.58f).fillMaxWidth().panel().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("OBD2", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFAEB7C6), modifier = Modifier.weight(1f))
                    val (vt, vc) = vitals(d)
                    Text(vt, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = vc)
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    SpeedBlock(kmh, d.rpm, src, Bars.spectrum, Modifier.weight(0.56f).fillMaxHeight())
                    Column(Modifier.weight(0.44f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        FuelBar(d, listOf(Color(0xFF2FD3C6), Color(0xFF7BE08A)))
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            StatBox(Icons.Filled.Thermostat, "Temp", d.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit }, Color(0xFFFF6B5E), Modifier.weight(1f))
                            StatBox(Icons.Filled.BatteryChargingFull, "Volts", d.voltage?.let { String.format(Locale.US, "%.1fV", it) }, Color(0xFFFFB02E), Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            StatBox(Icons.Filled.Route, "Trip", Fmt.tripDist(Obd.tripKm), Accent, Modifier.weight(1f))
                            StatBox(Icons.Filled.Eco, Fmt.economyUnit, Fmt.economy(Obd.tripKm, Obd.tripFuelL), Good, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** "Cinema": big bezelled speedometer in the centre, navigation left, music and vitals right (board D). */
@Composable
fun CinemaLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, src) = currentSpeed()
    val edge = Color(0xFF7FB6FF)
    Column(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF1B2A4A), Color(0xFF0B1020), Color(0xFF05070D))))
            .padding(8.dp),
    ) {
        StatusStrip(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 8.dp), showClock = false)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(0.31f).fillMaxHeight().panel(top = Color(0xFF18223A), bottom = Color(0xFF0C111E), edge = edge).padding(8.dp)) {
                Text("NAVIGATION", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFAFC4EA), modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                map(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)))
            }
            Column(Modifier.weight(0.31f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MediaPanel(Modifier.weight(1.25f).fillMaxWidth().panel(top = Color(0xFF18223A), bottom = Color(0xFF0C111E), edge = edge), accent = Color(0xFF5DE4F0), onAccent = Color(0xFF06121A))
                Column(
                    Modifier.weight(1f).fillMaxWidth().panel(top = Color(0xFF18223A), bottom = Color(0xFF0C111E), edge = edge).padding(12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    VitalsRow(d)
                    FuelBar(d, listOf(Color(0xFF2F6BFF), Color(0xFF5DE4F0)))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        StatBox(Icons.Filled.Speed, "Load", d.loadPct?.let { "${it.roundToInt()}%" }, Color(0xFF5DE4F0), Modifier.weight(1f))
                        StatBox(Icons.Filled.Air, if (d.ambientC != null) "Outside" else "Intake", (d.ambientC ?: d.intakeC)?.let { Fmt.temp(it) + Fmt.tempUnit }, Color(0xFF5DE4F0), Modifier.weight(1f))
                    }
                }
            }
            Column(Modifier.weight(0.38f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                SpeedBlock(kmh, d.rpm, src, Bars.cinematic, Modifier.weight(1f).fillMaxWidth().panel(RoundedCornerShape(22.dp), Color(0xFF18223A), Color(0xFF0C111E), edge)) {
                    Text(clockText(), fontSize = 16.sp, color = Color(0xFFD5DAE1), modifier = Modifier.padding(top = 4.dp))
                }
                Row(
                    Modifier.padding(top = 6.dp).fillMaxWidth().panel(RoundedCornerShape(18.dp), Color(0xFF18223A), Color(0xFF0C111E), edge).padding(horizontal = 14.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("STATS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFAFC4EA))
                    Text(tripEconomy(), fontSize = 15.sp, color = Color.White)
                    Text("Trip ${Fmt.tripDist(Obd.tripKm)}", fontSize = 15.sp, color = Color.White)
                    d.throttlePct?.let { Text("Throttle ${it.roundToInt()}%", fontSize = 15.sp, color = Color.White) }
                }
            }
        }
    }
}

/** "Luxe": midnight blue and brushed gold, serif type, tach ring around the speed (board K). */
@Composable
fun LuxeLayout(map: @Composable (Modifier) -> Unit) {
    val d = Obd.data
    val (kmh, _) = currentSpeed()
    val serif = FontFamily.Serif
    val navyTop = Color(0xFF1A2240)
    val navyBottom = Color(0xFF0D1224)
    val ringBezel = listOf(GoldLight, Color(0xFF6E5527), Gold, Color(0xFF4A3818), GoldLight)
    val ringFace = listOf(Color(0xFF1C2440), Color(0xFF0C1020))
    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF161D36), Color(0xFF090C18)))).padding(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 8.dp)) {
            StatusStrip(Modifier.fillMaxSize(), tint = Gold, showClock = false, family = serif)
            Text(clockText(), fontSize = 26.sp, color = GoldLight, fontFamily = serif, modifier = Modifier.align(Alignment.Center))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Gold, Color.Transparent))))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            map(Modifier.weight(0.31f).fillMaxHeight().clip(RoundedCornerShape(20.dp)).border(1.5.dp, Brush.verticalGradient(listOf(GoldLight, Color(0xFF6E5527))), RoundedCornerShape(20.dp)))
            Column(Modifier.weight(0.31f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(0.9f)) {
                    MiniDial("Temp", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, d.coolantC?.let { (it - 40) / 80f }, Dials.luxeMini(if ((d.coolantC ?: 0f) > 108f) Bad else Gold), Modifier.weight(1f).fillMaxHeight().padding(3.dp), Color(0xFFCDBE96), majors = 10)
                    MiniDial("Battery", d.voltage?.let { String.format(Locale.US, "%.1f", it) }, "V", d.voltage?.let { (it - 11f) / 4f }, Dials.luxeMini(Gold), Modifier.weight(1f).fillMaxHeight().padding(3.dp), Color(0xFFCDBE96), majors = 10)
                }
                Column(Modifier.fillMaxWidth().panel(RoundedCornerShape(16.dp), navyTop, navyBottom, Gold).padding(horizontal = 12.dp, vertical = 9.dp)) {
                    FuelBar(d, listOf(Color(0xFF9C7A3C), GoldLight))
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        val (vt, vc) = vitals(d)
                        Text(vt, fontSize = 14.sp, color = if (vc == Good) GoldLight else vc, fontFamily = serif)
                        Text("${Fmt.tripDist(Obd.tripKm)} · ${tripEconomy()}", fontSize = 14.sp, color = Color(0xFFCDBE96), fontFamily = serif)
                    }
                }
                MediaPanel(Modifier.weight(1.2f).fillMaxWidth().panel(RoundedCornerShape(20.dp), navyTop, navyBottom, Gold), accent = Gold, onAccent = Color(0xFF14110A), family = serif)
            }
            SpeedBlock(kmh, d.rpm, "", Bars.luxe, Modifier.weight(0.38f).fillMaxHeight().panel(RoundedCornerShape(20.dp), navyTop, navyBottom, Gold))
        }
    }
}

/** Thumbs up / down for the current track. Draws nothing unless the player offers it. */
@Composable
fun ThumbButton(up: Boolean, size: Int = 48, tint: Color = Color.White) {
    if (!Media.canThumb) return
    val on = Media.thumbed == (if (up) 1 else -1)
    RoundIcon(
        if (up) Icons.Filled.ThumbUp else Icons.Filled.ThumbDown, if (up) "Thumbs up" else "Thumbs down",
        size, if (on) (if (up) Good else Bad) else tint,
    ) { Media.thumb(up) }
}
