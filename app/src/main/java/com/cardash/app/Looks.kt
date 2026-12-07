package com.cardash.app

import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/*
 * The home screens of the Green and Olive themes, laid out as in their mockups. A theme other than Classic brings its
 * own home screen, so the dashboard style does not apply while one is chosen. Every figure is one the vehicle, the
 * phone or the weather service reported; a figure that was not read shows a dash.
 */

/** What the readings on a themed home screen show. */
private class HomeFacts(val speed: String, val fuel: String?, val fuelShare: Float?, val range: String?, val rpm: String?, val coolant: String?, val volts: String?, val economy: String?, val outside: String?)

@Composable
private fun homeFacts(kmh: Float?): HomeFacts {
    val d = Shown.data
    return HomeFacts(
        speed = kmh?.let { Fmt.speed(it).toString() } ?: "0",
        fuel = d.fuelPct?.let { "${it.roundToInt()}%" },
        fuelShare = d.fuelPct?.let { (it / 100f).coerceIn(0f, 1f) },
        range = if (Obd.live) Cars.rangeKm()?.let { "about " + Fmt.tripDist(it).substringBefore('.').substringBefore(' ') + if (Prefs.imperial) " mi" else " km" } else null,
        rpm = d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) },
        coolant = d.coolantC?.let { Fmt.temp(it) },
        volts = d.voltage?.let { String.format(Locale.US, "%.1f", it) },
        economy = Fmt.economy(Obd.tripKm, Obd.tripFuelL),
        outside = ((if (Obd.live) Obd.data.ambientC else null) ?: Weather.tempC)?.let { "${Fmt.temp(it)}${Fmt.tempUnit} outside" },
    )
}

/** A name over a bold figure and its unit. */
@Composable
private fun Reading(label: String, value: String?, unit: String, modifier: Modifier = Modifier, size: Int = 24, labelBelow: Boolean = false) {
    Column(modifier) {
        if (!labelBelow) Text(label, fontSize = 13.sp, color = Theme.Sub, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", fontSize = size.sp, fontWeight = FontWeight.Bold, color = if (value == null) Theme.Sub else Theme.Text, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", fontSize = 13.sp, color = Theme.Sub, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
        }
        if (labelBelow) Text(label, fontSize = 13.sp, color = Theme.Sub, maxLines = 1)
    }
}

@Composable
private fun FuelLine(f: HomeFacts, thick: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text("Fuel", fontSize = 13.sp, color = Theme.Sub, modifier = Modifier.weight(1f))
        Text(f.fuel ?: "—", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Theme.Text, maxLines = 1)
        f.range?.let { Text("  ·  $it", fontSize = 13.sp, color = Theme.Sub, maxLines = 1) }
    }
    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(thick.dp).clip(RoundedCornerShape(50)).background(Theme.Line)) {
        f.fuelShare?.let { Box(Modifier.fillMaxWidth(it).fillMaxHeight().clip(RoundedCornerShape(50)).background(Theme.Text)) }
    }
}

/** The three set temperatures, as far as the vehicle reported them. */
@Composable
private fun ClimateTrio(labelBelow: Boolean) {
    val c = Climate.shown()
    fun t(v: Float?) = v?.let { Fmt.temp(it) + "°" }
    Row(Modifier.fillMaxWidth().clickable { Ui.overlay = Overlay.CLIMATE }) {
        Reading("Driver", t(c?.driverC), "", Modifier.weight(1f), 28, labelBelow)
        Reading("Passenger", t(c?.passengerC), "", Modifier.weight(1f), 28, labelBelow)
        if (Cars.current.rearClimate) Reading("Rear", t(c?.rearC), "", Modifier.weight(1f), 28, labelBelow)
    }
}

/** Album art or a plain box with a note in it. */
@Composable
private fun Art(modifier: Modifier, corner: Int) {
    val art = Media.art
    val shape = RoundedCornerShape(corner.dp)
    if (art != null) Image(art, null, modifier.clip(shape).nowPlaying(art), contentScale = ContentScale.Crop)
    else Box(modifier.clip(shape).border(1.dp, Theme.Line, shape), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(30.dp), tint = Theme.Sub) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongText(modifier: Modifier) {
    Column(modifier) {
        Text(Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Theme.Text, maxLines = 1, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
        val app = Apps.all.firstOrNull { it.pkg == Media.pkg }?.label
        Text(listOfNotNull(Media.artist?.takeIf { it.isNotBlank() }, app).joinToString("  ·  "), fontSize = 13.sp, color = Theme.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Play when nothing is playing, and next. There is no pause button while music plays. */
@Composable
private fun SongButtons() {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!Media.playing) Box(Modifier.size(46.dp).clip(CircleShape).background(Theme.Text).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(28.dp), tint = Theme.Bg)
        }
        Box(Modifier.size(46.dp).clip(CircleShape).border(1.dp, Theme.Line, CircleShape).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.SkipNext, "Next song", Modifier.size(26.dp), tint = Theme.Text)
        }
    }
}

// ---------------------------------------------------------------- Green: left dock, map, a column of blocks

private fun Modifier.block(color: Color? = null): Modifier = clip(RoundedCornerShape(20.dp)).background(color ?: Theme.Surf).padding(horizontal = 16.dp, vertical = 13.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GreenLayout(map: @Composable (Modifier) -> Unit) {
    val ctx = LocalContext.current
    val (kmh, _) = shownSpeed()
    val f = homeFacts(kmh)
    Row(Modifier.fillMaxSize().background(Theme.Bg)) {
        map(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.width(330.dp).fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // speed, on the one green block of the screen
            Row(Modifier.fillMaxWidth().block(Theme.Green), verticalAlignment = Alignment.Bottom) {
                Text(f.speed, fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.Bold, color = Theme.Text, maxLines = 1)
                Column(Modifier.padding(start = 10.dp, bottom = 12.dp)) {
                    Text(Fmt.speedUnit, fontSize = 17.sp, color = Theme.Text.copy(alpha = 0.75f))
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.padding(bottom = 10.dp), horizontalAlignment = Alignment.End) {
                    ClusterLimit(kmh, Modifier.padding(bottom = 6.dp))
                    Text(clockText(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Theme.Text, maxLines = 1)
                    f.outside?.let { Text(it, fontSize = 13.sp, color = Theme.Text.copy(alpha = 0.75f), maxLines = 1) }
                }
            }
            Column(Modifier.fillMaxWidth().block().clickable { Ui.overlay = Overlay.VEHICLE }) {
                FuelLine(f, 7)
                Row(Modifier.padding(top = 10.dp).fillMaxWidth()) {
                    Reading("Coolant", f.coolant, Fmt.tempUnit, Modifier.weight(1f))
                    Reading("Battery", f.volts, "V", Modifier.weight(1f))
                    Reading("Engine", f.rpm, "rpm", Modifier.weight(1.15f))
                }
            }
            Row(
                Modifier.fillMaxWidth().block().trackSwipe().combinedClickable(onClick = { Ui.overlay = Overlay.AUDIO }, onLongClick = { Apps.openPlayer(ctx) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Art(Modifier.size(76.dp), 14)
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    SongText(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    SongButtons()
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth().block()) { ClimateTrio(labelBelow = false) }
        }
    }
}

/** Green's dock, down the left side: Otto, the screens, then volume. */
@Composable
fun SideDock(overlay: Overlay, onOverlay: (Overlay) -> Unit) {
    val ctx = LocalContext.current
    fun toggle(o: Overlay) = onOverlay(if (overlay == o) Overlay.NONE else o)
    Column(Modifier.width(88.dp).fillMaxHeight().background(Theme.Surf).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        OttoButton()
        Spacer(Modifier.height(4.dp))
        SideItem(Icons.Filled.Map, "Map", overlay == Overlay.NONE) { onOverlay(Overlay.NONE) }
        SideItem(Icons.Filled.Apps, "Apps", overlay == Overlay.APPS) { toggle(Overlay.APPS) }
        SideItem(Icons.Filled.DirectionsCar, "Vehicle", overlay == Overlay.VEHICLE) { toggle(Overlay.VEHICLE) }
        SideItem(Icons.Filled.AcUnit, "Climate", overlay == Overlay.CLIMATE) { toggle(Overlay.CLIMATE) }
        SideItem(Icons.Filled.LibraryMusic, "Audio", overlay == Overlay.AUDIO) { toggle(Overlay.AUDIO) }
        SideItem(Icons.Filled.Settings, "Settings", overlay == Overlay.SETTINGS) { toggle(Overlay.SETTINGS) }
        Spacer(Modifier.weight(1f))
        RoundIcon(Icons.Filled.VolumeUp, "Volume up", 48, Theme.Text) { Media.volume(ctx, true) }
        RoundIcon(Icons.Filled.VolumeDown, "Volume down", 48, Theme.Text) { Media.volume(ctx, false) }
    }
}

@Composable
private fun SideItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(74.dp).height(60.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) Theme.Green else Color.Transparent).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = if (selected) Theme.Text else Theme.Sub)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) Theme.Text else Theme.Sub, maxLines = 1)
    }
}

// ---------------------------------------------------------------- Olive: a strip, three columns parted by thin rules

@Composable
private fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.Line))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OliveLayout(map: @Composable (Modifier) -> Unit) {
    val ctx = LocalContext.current
    val (kmh, _) = shownSpeed()
    val f = homeFacts(kmh)
    Column(Modifier.fillMaxSize().background(Theme.Bg)) {
        Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(clockText(), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Theme.Text)
            f.outside?.let { Text(it, fontSize = 14.sp, color = Theme.Sub, modifier = Modifier.padding(start = 20.dp)) }
            Spacer(Modifier.weight(1f))
            Text(Obd.statusText, fontSize = 14.sp, color = Theme.Sub, maxLines = 1)
        }
        Rule()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // ---- driving, on the driver's side
            Column(Modifier.width(280.dp).fillMaxHeight().padding(horizontal = 22.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(f.speed, fontSize = 104.sp, lineHeight = 104.sp, fontWeight = FontWeight.Medium, fontFamily = Type.numerals, color = Theme.Text, maxLines = 1)
                    Column(Modifier.padding(start = 10.dp, bottom = 14.dp)) {
                        Text(Fmt.speedUnit, fontSize = 17.sp, color = Theme.Sub)
                    }
                    Spacer(Modifier.weight(1f))
                    ClusterLimit(kmh, Modifier.padding(bottom = 16.dp))
                }
                Spacer(Modifier.height(10.dp)); Rule(); Spacer(Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth().clickable { Ui.overlay = Overlay.VEHICLE }) {
                    FuelLine(f, 5)
                    Row(Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        Reading("Engine speed", f.rpm, "rpm", Modifier.weight(1f), 27)
                        Reading("Coolant", f.coolant, Fmt.tempUnit, Modifier.weight(1f), 27)
                    }
                    Row(Modifier.padding(top = 10.dp).fillMaxWidth()) {
                        Reading("Battery", f.volts, "V", Modifier.weight(1f), 27)
                        Reading("Economy", f.economy, Fmt.economyUnit, Modifier.weight(1f), 27)
                    }
                }
                Spacer(Modifier.weight(1f))
                Rule()
                Row(Modifier.padding(top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text("This trip", fontSize = 13.sp, color = Theme.Sub, modifier = Modifier.weight(1f))
                    Text(listOfNotNull(Fmt.tripDist(Obd.tripKm), f.economy?.let { "$it ${Fmt.economyUnit}" }).joinToString("  ·  "), fontSize = 15.sp, color = Theme.Text, maxLines = 1)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Theme.Line))
            map(Modifier.weight(1f).fillMaxHeight())
            Box(Modifier.width(1.dp).fillMaxHeight().background(Theme.Line))
            // ---- music, then climate
            Column(Modifier.width(280.dp).fillMaxHeight().padding(horizontal = 22.dp, vertical = 14.dp)) {
                Column(Modifier.fillMaxWidth().trackSwipe().combinedClickable(onClick = { Ui.overlay = Overlay.AUDIO }, onLongClick = { Apps.openPlayer(ctx) })) {
                    Art(Modifier.fillMaxWidth().height(150.dp), 12)
                    SongText(Modifier.padding(top = 12.dp).fillMaxWidth())
                }
                Spacer(Modifier.height(10.dp))
                SongButtons()
                Spacer(Modifier.weight(1f))
                Rule()
                Text("Climate", fontSize = 13.sp, color = Theme.Sub, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                ClimateTrio(labelBelow = true)
            }
        }
        Rule()
    }
}
