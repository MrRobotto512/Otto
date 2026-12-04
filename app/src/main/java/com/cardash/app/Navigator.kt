package com.cardash.app

import android.location.Location
import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/*
 * The "Navigator" map layout: the map screen arranged the way dedicated car GPS units arrange theirs.
 * Turn banner across the top left, speed and trip figures along the bottom, a rail of large buttons on
 * the right, and an Up Ahead drawer of stops along the route. Chosen in Settings > Map; the Classic
 * layout in MapPanel.kt is untouched by it. Everything that changes many times a second is read in the
 * small pieces below, so a new GPS fix or speed reading redraws one readout, not the whole screen.
 */

private val Raj = FontFamily(Font(R.font.rajdhani_medium, FontWeight.Normal), Font(R.font.rajdhani_bold, FontWeight.Bold))
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Orb = FontFamily(Font(R.font.orbitron, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))))

private val Amber = Color(0xFFFFB02E)
private val Red = Color(0xFFFF4B3E)
private val Soft = Color(0xFFB6BEC9)

/** Day or night for the Navigator map when its colours are set to automatic. */
object DayNight {
    var night by mutableStateOf(true)
        private set

    /** Sun above or below the horizon here and now (NOAA's short solar equations), with a little twilight counted as day. */
    fun update(l: Location?) {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        if (l == null) { val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY); night = h < 7 || h >= 19; return }
        val n = cal.get(java.util.Calendar.DAY_OF_YEAR)
        val g = 2 * Math.PI / 365.0 * (n - 1)
        val eq = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val lat = Math.toRadians(l.latitude)
        val x = cos(Math.toRadians(93.0)) / (cos(lat) * cos(decl)) - tan(lat) * tan(decl)
        if (x >= 1) { night = true; return }   // the sun does not rise today
        if (x <= -1) { night = false; return } // nor set
        val ha = Math.toDegrees(acos(x))
        val noon = 720 - 4 * l.longitude - eq
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val off = ((nowMin - noon) % 1440 + 1440 + 720) % 1440 - 720
        night = abs(off) > 4 * ha
    }
}

/** A HUD card: the active style's glass and accent for the frame, plain white on dark for what is inside. */
@Composable
private fun Hud(modifier: Modifier = Modifier, strong: Boolean = false, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(if (Prefs.theme == 6) 8.dp else 18.dp)
    Surface(
        modifier, shape = shape, color = if (strong) Chrome.strong else Chrome.glass, contentColor = Color.White,
        border = BorderStroke(1.5.dp, Chrome.accent.copy(alpha = if (strong) 0.9f else 0.45f)), shadowElevation = 8.dp, content = content,
    )
}

/** One of the big square buttons on the right-hand rail. */
@Composable
private fun RailButton(icon: ImageVector?, label: String, on: Boolean = false, tint: Color = Color.White, onClick: () -> Unit) {
    val shape = RoundedCornerShape(if (Prefs.theme == 6) 8.dp else 16.dp)
    Surface(
        Modifier.size(64.dp).clip(shape).clickable(onClick = onClick), shape = shape,
        color = if (on) Chrome.strong else Chrome.glass, contentColor = Color.White,
        border = BorderStroke(1.5.dp, Chrome.accent.copy(alpha = if (on) 0.9f else 0.4f)), shadowElevation = 6.dp,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (icon != null) Icon(icon, label, Modifier.size(30.dp), tint = tint)
            Text(label, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = if (icon == null) 22.sp else 12.sp, lineHeight = 13.sp, maxLines = 1)
        }
    }
}

@Composable
fun BoxScope.NavigatorHud(ctl: MapCtl) {
    val route = Nav.route
    val results = Nav.results
    var aheadOpen by remember { mutableStateOf(false) }
    if (route == null) aheadOpen = false

    // ---- top left: the next manoeuvre while routing, otherwise the search pill or the results list
    Column(Modifier.align(Alignment.TopStart).padding(12.dp).widthIn(max = if (route == null && results.isNotEmpty()) 310.dp else 400.dp)) {
        when {
            route != null -> { TurnCard(); LaneStrip(); ThenPill() }
            Ui.mediaFocus -> {}
            results.isNotEmpty() -> ResultsPanel(330.dp)
            else -> SearchBox()
        }
        Nav.error?.let {
            Spacer(Modifier.height(8.dp))
            Hud(Modifier.clickable { Nav.error = null }) { Text(it, Modifier.padding(14.dp), color = Color(0xFFFFB4A8), fontSize = 18.sp, fontFamily = Raj, fontWeight = FontWeight.Bold) }
        }
        if (Nav.busy || Nav.searching) {
            Spacer(Modifier.height(8.dp))
            Hud {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp)); Text(if (Nav.busy) "Finding route…" else "Searching nearby…", fontSize = 18.sp, fontFamily = Raj, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (Ui.mediaFocus) return

    // ---- right: tool rail, with the zoom buttons beside it for a few seconds after the map is touched
    var zoomShown by remember { mutableStateOf(false) }
    LaunchedEffect(ctl.touchedAt) { if (ctl.touchedAt != 0L) { zoomShown = true; delay(8000); zoomShown = false } }
    Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (aheadOpen && route != null) UpAhead { aheadOpen = false }
        else if (zoomShown) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RailButton(Icons.Filled.Add, "Zoom in") { ctl.zoomBy(1.0) }
            RailButton(Icons.Filled.Remove, "Zoom out") { ctl.zoomBy(-1.0) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RailButton(if (Prefs.voice) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff, if (Prefs.voice) "Voice" else "Muted", tint = if (Prefs.voice) Color.White else Amber) {
                Prefs.voice = !Prefs.voice; Prefs.save(); if (!Prefs.voice) Tts.stop()
            }
            RailButton(null, if (Prefs.nav3d) "3D" else "2D", on = Prefs.nav3d) { Prefs.nav3d = !Prefs.nav3d; Prefs.save(); ctl.recenter() }
            if (route != null) {
                RailButton(Icons.Filled.ZoomOutMap, "Overview") { ctl.overview() }
                RailButton(Icons.Filled.LocalGasStation, "Up ahead", on = aheadOpen) { aheadOpen = !aheadOpen }
            }
        }
    }

    // ---- bottom: recentre pill when the map has been moved, then the speed and trip bar
    Column(Modifier.align(Alignment.BottomCenter).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!ctl.following && results.isEmpty()) {
            Surface(
                Modifier.clip(RoundedCornerShape(50)).clickable { ctl.recenter() }, shape = RoundedCornerShape(50),
                color = Color.White, contentColor = Color(0xFF0B1A33), shadowElevation = 10.dp,
            ) {
                Row(Modifier.height(60.dp).padding(horizontal = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MyLocation, null, Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Recenter", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        TripBar()
    }
}

// ---------------------------------------------------------------- next turn

private fun headline(s: Step?): String {
    if (s == null) return "Continue to ${Nav.route?.dest?.name ?: "destination"}"
    val road = when {
        s.roads.isNotBlank() && s.street.isNotBlank() && !s.street.contains(s.roads) -> "${s.roads} · ${s.street}"
        else -> s.street.ifBlank { s.roads }
    }
    return when {
        s.type == "arrive" -> Nav.route?.dest?.name ?: "Destination"
        s.exit.isNotBlank() -> "Exit ${s.exit}" + s.sign.ifBlank { road }.let { if (it.isBlank()) "" else " · $it" }
        road.isNotBlank() -> road
        else -> s.text
    }
}

@Composable
private fun TurnCard() {
    val step = Nav.nextStep
    val d = Nav.nextDistM
    Hud(Modifier.fillMaxWidth(), strong = true) {
        Column {
            Row(Modifier.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(maneuverIcon(step), null, Modifier.size(84.dp))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(if (step != null) Fmt.dist(d) else "", fontFamily = Orb, fontWeight = FontWeight.Bold, fontSize = 38.sp, lineHeight = 42.sp, maxLines = 1)
                    Text(headline(step), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 27.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // how much of the run-up is left: empties as the turn arrives, amber for the last stretch
            val span = minOf(Nav.nextSpanM, 1600.0)
            val f = if (step != null && span > 1) (d / span).coerceIn(0.0, 1.0).toFloat() else 0f
            Box(Modifier.fillMaxWidth().height(9.dp).background(Color(0x40000000))) {
                Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(if (d < 150) Amber else Color.White))
            }
        }
    }
}

private fun laneIcon(dir: String): ImageVector = when (dir) {
    "left" -> Icons.Filled.TurnLeft; "right" -> Icons.Filled.TurnRight
    "slight left" -> Icons.Filled.TurnSlightLeft; "slight right" -> Icons.Filled.TurnSlightRight
    "sharp left" -> Icons.Filled.TurnSharpLeft; "sharp right" -> Icons.Filled.TurnSharpRight
    "uturn" -> Icons.Filled.UTurnLeft
    else -> Icons.Filled.Straight
}

/** Lane arrows for the junction ahead: the lanes the route uses are white tiles, the others are dimmed. */
@Composable
private fun LaneStrip() {
    val lanes = Nav.lanes
    if (lanes.isEmpty() || lanes.size > 8) return
    Spacer(Modifier.height(8.dp))
    Hud {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            lanes.forEach { l ->
                Box(
                    Modifier.size(width = 42.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)).background(if (l.go) Color.White else Color(0x1FFFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    l.dirs.distinct().take(3).forEach { Icon(laneIcon(it), null, Modifier.size(36.dp), tint = if (l.go) Color(0xFF0B1A33) else Color(0x66FFFFFF)) }
                }
            }
        }
    }
}

/** The manoeuvre straight after the next one, when the two come close together. */
@Composable
private fun ThenPill() {
    val s = Nav.thenStep ?: return
    Spacer(Modifier.height(8.dp))
    Hud {
        Row(Modifier.height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("THEN", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Soft)
            Spacer(Modifier.width(8.dp))
            Icon(maneuverIcon(s), null, Modifier.size(38.dp))
            Spacer(Modifier.width(6.dp))
            Text(headline(s), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        }
    }
}

// ---------------------------------------------------------------- up ahead

private val AHEAD_KINDS = listOf(Icons.Filled.LocalGasStation to "Fuel", Icons.Filled.Restaurant to "Food", Icons.Filled.LocalCafe to "Coffee")

/** The next fuel, food and coffee stop along the route, each with how far along the route it is. No map pins. */
@Composable
private fun UpAhead(onClose: () -> Unit) {
    // look again as the trip moves on (the lookup itself skips the work while its last answer is still good)
    LaunchedEffect(Nav.route) { while (true) { Nav.refreshAhead(); delay(20_000) } }
    var picked by remember { mutableIntStateOf(-1) }
    val here = Nav.progressM
    Hud(Modifier.width(280.dp)) {
        Column {
            Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("UP AHEAD", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Soft, modifier = Modifier.weight(1f))
                if (Nav.aheadBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClose), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close", Modifier.size(28.dp)) }
            }
            AHEAD_KINDS.forEachIndexed { k, (icon, label) ->
                val stop = Nav.ahead.filter { it.kind == k && it.atM > here + 60 }.minByOrNull { it.atM }
                Row(
                    Modifier.fillMaxWidth().height(68.dp).background(if (picked == k) Chrome.selected else Color.Transparent)
                        .clickable(enabled = stop != null) { picked = if (picked == k) -1 else k }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, label, Modifier.size(34.dp), tint = Chrome.accent)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stop?.place?.name ?: if (Nav.aheadBusy) "Looking…" else "None close to the route", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (stop == null) Soft else Color.White)
                        Text(if (stop != null) "$label · ${Fmt.dist(stop.atM - here)}" else label, fontFamily = Raj, fontSize = 17.sp, color = Soft, maxLines = 1)
                    }
                    if (picked == k && stop != null) Box(
                        Modifier.height(52.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).clickable { picked = -1; onClose(); Nav.navigateTo(stop.place) }.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Go", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = Color(0xFF0B1A33)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- speed and trip bar

private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

@Composable
private fun TripBar() {
    val routing = Nav.route != null
    Hud {
        Row(Modifier.height(76.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SpeedBlock()
            Divider()
            if (routing) {
                val ctx = LocalContext.current
                Field(DateFormat.getTimeFormat(ctx).format(Date(System.currentTimeMillis() + (Nav.remainingS * 1000).toLong())), "ARRIVAL")
                Divider()
                Field(Fmt.dist(Nav.remainingM), "TO GO")
                Divider()
                Field(Fmt.duration(Nav.remainingS), "TIME", Color(0xFF6FE08A))
                Divider()
            } else {
                Column(Modifier.widthIn(min = 150.dp, max = 260.dp)) {
                    Text(SpeedLimit.street ?: Weather.place ?: "—", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("CURRENT ROAD", fontFamily = Raj, fontSize = 14.sp, color = Soft)
                }
                Divider()
            }
            Heading()
            if (routing) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.size(width = 84.dp, height = 60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFC6392F)).clickable { Nav.stop() },
                    contentAlignment = Alignment.Center,
                ) { Text("End", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 24.sp) }
            }
        }
    }
}

@Composable
private fun Divider() { Box(Modifier.padding(horizontal = 12.dp).width(1.dp).height(44.dp).background(Color(0x33FFFFFF))) }

@Composable
private fun Field(value: String, label: String, color: Color = Color.White) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontFamily = Orb, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 26.sp, maxLines = 1, color = color)
        Text(label, fontFamily = Raj, fontSize = 14.sp, color = Soft, maxLines = 1)
    }
}

/** Current speed with the posted limit beside it. Over the limit the plate gets a red border and the figure turns amber, then red. */
@Composable
private fun SpeedBlock() {
    val kmh = currentSpeed().first
    val limit = SpeedLimit.kmh
    val over = if (kmh != null && limit != null) kmh - limit else 0f
    val color = when { over > 8f -> Red; over > 3f -> Amber; else -> Color.White }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (limit != null && !MapPad.limitInCluster) {
            val edge = if (over > 3f) Red else Color(0xFF111111)
            Column(
                Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).border(if (over > 3f) 4.dp else 2.dp, edge, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("LIMIT", fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111111))
                Text(limitText(limit), fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.Black, color = Color(0xFF111111))
            }
            Spacer(Modifier.width(10.dp))
        }
        Text(kmh?.let { "${Fmt.speed(it)}" } ?: "–", fontFamily = Orb, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 48.sp, color = color, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Text(Fmt.speedUnit, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Soft, modifier = Modifier.padding(top = 16.dp))
    }
}

/** Direction of travel and height above sea level, from the GPS. */
@Composable
private fun Heading() {
    val l = Gps.loc
    // hold the last heading while stopped, like the marker on the map
    var brg by remember { mutableStateOf<Float?>(null) }
    if (l != null && l.hasBearing() && l.hasSpeed() && l.speed > 0.9f) brg = l.bearing
    val dir = brg?.let { COMPASS[(((it % 360) + 360 + 22.5f) / 45f).toInt() % 8] } ?: "–"
    val alt = l?.takeIf { it.hasAltitude() }?.altitude
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(dir, fontFamily = Orb, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 26.sp, maxLines = 1)
        Text(
            alt?.let { if (Prefs.imperial) "${(it * 3.28084).toInt()} ft" else "${it.toInt()} m" } ?: "ELEV –",
            fontFamily = Raj, fontSize = 14.sp, color = Soft, maxLines = 1,
        )
    }
}
