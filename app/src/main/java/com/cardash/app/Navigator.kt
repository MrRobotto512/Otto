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
import androidx.compose.ui.graphics.drawscope.clipPath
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
 * A road-sign turn bar across the top, speed, road and arrival along the bottom, a rail of large buttons on
 * the right, and an Up Ahead drawer of stops along the route. Chosen in Settings > Map; the Classic
 * layout in MapPanel.kt is untouched by it. Everything that changes many times a second is read in the
 * small pieces below, so a new GPS fix or speed reading redraws one readout, not the whole screen.
 */

private val Raj = FontFamily(Font(R.font.rajdhani_medium, FontWeight.Normal), Font(R.font.rajdhani_bold, FontWeight.Bold))

private val Amber = Color(0xFFFFB02E)
private val Red = Color(0xFFFF4B3E)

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

/** Colours of the Navigator panels. Day is white panels with black figures, night is the same layout in dark. */
private class Pal(val panel: Color, val panel2: Color, val text: Color, val soft: Color, val line: Color, val key: Color, val bar: Color, val barDeep: Color)

private val DayPal = Pal(Color(0xFFFAFBFC), Color(0xFFE6EAEF), Color(0xFF12161C), Color(0xFF5B6573), Color(0x2E000000), Color(0xFF22262D), Color(0xFF4E9A2A), Color(0xFF3A7A1C))
private val NightPal = Pal(Color(0xFF1A1F27), Color(0xFF10141A), Color.White, Color(0xFFB6BEC9), Color(0x33FFFFFF), Color(0xFF07090C), Color(0xFF2E6F1C), Color(0xFF225614))

/** Night colours now: the Map colours setting, or the sun when that is on automatic. */
internal val navNight get() = when (Prefs.mapMode) { 1 -> false; 2 -> true; else -> DayNight.night }
/** In the Green and Olive themes the panels take the theme's own colours, day and night alike. */
private val pal get() = if (Theme.alt) Pal(Theme.Surf, Theme.Bg, Theme.Text, tc(0xFFB6BEC9), Theme.Line, Theme.Bg, Theme.Green, androidx.compose.ui.graphics.lerp(Theme.Green, Color.Black, 0.22f)) else if (navNight) NightPal else DayPal
private val onBar get() = Chrome.onStrong

private val Corner = RoundedCornerShape(10.dp)

/** A flat panel over the map. */
@Composable
private fun Hud(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier, shape = Corner, color = pal.panel, contentColor = pal.text, border = BorderStroke(1.dp, pal.line), shadowElevation = 6.dp, content = content)
}

/** One of the big square buttons on the right-hand rail. */
@Composable
private fun RailButton(icon: ImageVector?, label: String, on: Boolean = false, tint: Color? = null, onClick: () -> Unit) {
    Surface(
        Modifier.size(62.dp).clip(Corner).clickable(onClick = onClick), shape = Corner,
        color = if (on) pal.bar else pal.panel, contentColor = if (on) onBar else pal.text,
        border = BorderStroke(1.dp, pal.line), shadowElevation = 6.dp,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (icon != null) Icon(icon, label, Modifier.size(30.dp), tint = tint ?: androidx.compose.material3.LocalContentColor.current)
            Text(label, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = if (icon == null) 24.sp else 12.sp, lineHeight = 13.sp, maxLines = 1)
        }
    }
}

@Composable
fun BoxScope.NavigatorHud(ctl: MapCtl) {
    val route = Nav.route
    val results = Nav.results
    var aheadOpen by remember { mutableStateOf(false) }
    if (route == null) aheadOpen = false

    Column(Modifier.fillMaxSize().padding(10.dp)) {
        // ---- top: the next manoeuvre across the full width while routing, otherwise the search pill
        if (route != null) TurnBar()
        else if (!Ui.mediaFocus && results.isEmpty()) SearchBox()

        // ---- middle: lanes and the following turn on the left, tools on the right
        Row(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp)) {
            Column(Modifier.fillMaxHeight().widthIn(max = 400.dp)) {
                val junction = route != null && !aheadOpen && Nav.lanes.size in 2..8
                if (route != null) { if (!junction) LaneStrip(); ThenPill() }
                else if (!Ui.mediaFocus && results.isNotEmpty()) ResultsPanel(330.dp)
                Nav.error?.let {
                    Hud(Modifier.padding(top = 8.dp).clickable { Nav.error = null }) { Text(it, Modifier.padding(14.dp), color = Red, fontSize = 18.sp, fontFamily = Raj, fontWeight = FontWeight.Bold) }
                }
                if (Nav.busy || Nav.searching) Hud(Modifier.padding(top = 8.dp)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = pal.bar)
                        Spacer(Modifier.width(12.dp)); Text(if (Nav.busy) "Finding route…" else "Searching nearby…", fontSize = 18.sp, fontFamily = Raj, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (!Ui.mediaFocus) LimitPlate()
            }
            Spacer(Modifier.weight(1f))
            if (!Ui.mediaFocus) {
                // zoom buttons sit beside the rail for a few seconds after the map is touched
                var zoomShown by remember { mutableStateOf(false) }
                LaunchedEffect(ctl.touchedAt) { if (ctl.touchedAt != 0L) { zoomShown = true; delay(8000); zoomShown = false } }
                if (aheadOpen && route != null) UpAhead { aheadOpen = false }
                else if (route != null && Nav.lanes.size in 2..8) JunctionView()
                else {
                    if (zoomShown) Column(Modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RailButton(Icons.Filled.Add, "Zoom in") { ctl.zoomBy(1.0) }
                        RailButton(Icons.Filled.Remove, "Zoom out") { ctl.zoomBy(-1.0) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RailButton(if (Prefs.voice) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff, if (Prefs.voice) "Voice" else "Muted", tint = if (Prefs.voice) null else Amber) {
                            Prefs.voice = !Prefs.voice; Prefs.save(); if (!Prefs.voice) Tts.stop()
                        }
                        RailButton(null, if (Prefs.nav3d) "3D" else "2D", on = Prefs.nav3d) { Prefs.nav3d = !Prefs.nav3d; Prefs.save(); ctl.recenter() }
                        if (route != null) RailButton(Icons.Filled.ZoomOutMap, "Overview") { ctl.overview() }
                    }
                }
            }
        }

        // ---- bottom: speed, road and arrival
        if (!Ui.mediaFocus) BottomBar(ctl, aheadOpen) { aheadOpen = !aheadOpen }
    }
}

// ---------------------------------------------------------------- next turn

/** Letters and digits only, so "FM-973" and "FM 973" count as the same road. */
private fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

private fun headline(s: Step?, exitBox: Boolean = false): String {
    if (s == null) return "Continue to ${Nav.route?.dest?.name ?: "destination"}"
    val road = when {
        s.roads.isNotBlank() && s.street.isNotBlank() && !plain(s.street).contains(plain(s.roads)) -> "${s.roads} · ${s.street}"
        else -> s.street.ifBlank { s.roads }
    }
    return when {
        s.type == "arrive" -> Nav.route?.dest?.name ?: "Destination"
        s.exit.isNotBlank() && exitBox -> s.sign.ifBlank { road }.ifBlank { s.text }
        s.exit.isNotBlank() -> "Exit ${s.exit}" + s.sign.ifBlank { road }.let { if (it.isBlank()) "" else " · $it" }
        road.isNotBlank() -> road
        else -> s.text
    }
}

/** The route numbers a manoeuvre leads onto ("I-35", "US-290", "FM-973"), as the routing service wrote them. */
private fun roadRefs(s: Step?): List<String> =
    s?.roads?.split('/', ';')?.map { it.trim() }?.filter { it.isNotEmpty() && it.length <= 9 }?.distinct() ?: emptyList()

/** The words beside the shields in the turn bar: the street or signpost, without repeating a road the shields already show. */
private fun barLabel(s: Step?, shields: Boolean): String {
    if (s == null || !shields) return headline(s, exitBox = true)
    if (s.type == "arrive") return Nav.route?.dest?.name ?: "Destination"
    val words = if (s.exit.isNotBlank()) s.sign.ifBlank { s.street } else s.street
    return if (words.isBlank() || roadRefs(s).any { plain(it) == plain(words) }) "" else words
}

private val INTERSTATE = Regex("^I[- ]?([0-9]{1,3})$")
private val US_ROUTE = Regex("^US[- ]?([0-9]{1,3}[A-Z]?)$")

/**
 * A route marker. Interstates and US routes get their own shield shapes, recognised only from an exact "I-35" or
 * "US-290" pattern; every other road keeps its full name on a plain white plate, so nothing is shown as a kind of
 * road it might not be.
 */
@Composable
private fun Shield(ref: String) {
    val inter = INTERSTATE.find(ref.uppercase())?.groupValues?.get(1)
    val us = if (inter == null) US_ROUTE.find(ref.uppercase())?.groupValues?.get(1) else null
    val num = inter ?: us
    if (num == null) {
        Box(
            Modifier.height(46.dp).clip(RoundedCornerShape(6.dp)).background(Color.White).border(2.5.dp, Color(0xFF111111), RoundedCornerShape(6.dp)).padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) { Text(ref, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 27.sp, color = Color(0xFF111111), maxLines = 1) }
        return
    }
    Box(Modifier.size(width = if (num.length >= 3) 62.dp else 54.dp, height = 54.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            fun outline(inset: Float) = androidx.compose.ui.graphics.Path().apply {
                fun x(v: Float) = w / 2 + (v - 0.5f) * (w - 2 * inset)
                fun y(v: Float) = h / 2 + (v - 0.5f) * (h - 2 * inset)
                if (inter != null) {
                    moveTo(x(0.05f), y(0.10f)); quadraticBezierTo(x(0.28f), y(0.17f), x(0.5f), y(0.03f)); quadraticBezierTo(x(0.72f), y(0.17f), x(0.95f), y(0.10f))
                    cubicTo(x(1.04f), y(0.48f), x(0.94f), y(0.82f), x(0.5f), y(0.99f)); cubicTo(x(0.06f), y(0.82f), x(-0.04f), y(0.48f), x(0.05f), y(0.10f))
                } else {
                    moveTo(x(0.12f), y(0.03f)); quadraticBezierTo(x(0.30f), y(0.11f), x(0.5f), y(0.03f)); quadraticBezierTo(x(0.70f), y(0.11f), x(0.88f), y(0.03f))
                    quadraticBezierTo(x(0.86f), y(0.22f), x(0.98f), y(0.34f)); cubicTo(x(1.02f), y(0.64f), x(0.80f), y(0.86f), x(0.5f), y(0.99f))
                    cubicTo(x(0.20f), y(0.86f), x(-0.02f), y(0.64f), x(0.02f), y(0.34f)); quadraticBezierTo(x(0.14f), y(0.22f), x(0.12f), y(0.03f))
                }
                close()
            }
            if (inter != null) {
                drawPath(outline(0f), Color.White)
                val inner = outline(2.5.dp.toPx())
                drawPath(inner, Color(0xFF1F4FA0))
                clipPath(inner) { drawRect(Color(0xFFC8202F), size = androidx.compose.ui.geometry.Size(w, h * 0.30f)) }
            } else {
                drawPath(outline(0f), Color(0xFF111111))
                drawPath(outline(2.5.dp.toPx()), Color.White)
            }
        }
        Text(
            num, Modifier.padding(top = if (inter != null) 12.dp else 4.dp), fontFamily = Raj, fontWeight = FontWeight.Bold,
            fontSize = if (num.length >= 3) 24.sp else 28.sp, lineHeight = 28.sp, color = if (inter != null) Color.White else Color(0xFF111111), maxLines = 1,
        )
    }
}

/** A figure with its unit set smaller beside it: "0.2" then "mi". */
@Composable
private fun Figure(text: String, size: Int, color: Color = Color.Unspecified) {
    val cut = text.indexOf(' ')
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (cut > 0) text.substring(0, cut) else text, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = size.sp, maxLines = 1, color = color)
        if (cut > 0) Text(text.substring(cut + 1), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = (size * 0.5f).sp, lineHeight = size.sp, maxLines = 1, color = color, modifier = Modifier.padding(start = 3.dp, bottom = (size * 0.1f).dp))
    }
}

/** After a restart in the middle of a trip: asks before starting the route again, never by itself. */
@Composable
fun ResumeOffer(modifier: Modifier) {
    val p = Prefs.pendingTrip ?: return
    if (Nav.route != null || Nav.busy) return
    // already there, near enough
    Gps.loc?.let { if (haversine(it.latitude, it.longitude, p.lat, p.lon) < 300) return }
    // left unanswered it steps aside; the trip is still remembered for the next start
    androidx.compose.runtime.LaunchedEffect(p) { kotlinx.coroutines.delay(60_000); if (Prefs.pendingTrip === p) Prefs.pendingTrip = null }
    Surface(
        modifier.widthIn(max = 640.dp), shape = RoundedCornerShape(22.dp), color = tc(0xF5101319), contentColor = Color.White,
        border = androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF3F8F2F)), shadowElevation = 16.dp,
    ) {
        Column(Modifier.padding(22.dp)) {
            Text("RESUME YOUR ROUTE?", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF9BD08A))
            Text(p.name, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 40.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.detail.isNotBlank()) Text(p.detail, fontSize = 17.sp, lineHeight = 22.sp, color = tc(0xFFCDD3DB), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.Button(
                    { if (Gps.loc != null) Prefs.pendingTrip = null; Nav.navigateTo(p) }, Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 18.dp),
                ) { Text("Resume", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                androidx.compose.material3.OutlinedButton(
                    { Prefs.setTrip(null) }, Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 18.dp),
                ) { Text("No thanks", fontSize = 22.sp) }
            }
        }
    }
}

/** Shown in place of the turn bar when the directions cannot be trusted: no position, or off the route. */
@Composable
private fun NoticeBar(title: String, sub: String) {
    Surface(Modifier.fillMaxWidth(), shape = Corner, color = Color(0xFFB25E00), contentColor = Color.White, shadowElevation = 8.dp) {
        Column(Modifier.height(80.dp).padding(horizontal = 18.dp), verticalArrangement = Arrangement.Center) {
            Text(title, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 36.sp, maxLines = 1)
            Text(sub, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The road-sign bar across the top: distance and arrow in the darker box, then the road to take. */
@Composable
private fun TurnBar() {
    if (Gps.lost) { NoticeBar("No GPS signal", "Directions are paused until the position comes back"); return }
    if (Nav.offRoute) { NoticeBar("Off route", if (Nav.rerouteFailed) "No connection for a new route. Trying again…" else "Finding a new way…"); return }
    val step = Nav.nextStep
    val d = Nav.nextDistM
    Surface(Modifier.fillMaxWidth(), shape = Corner, color = pal.bar, contentColor = onBar, shadowElevation = 8.dp) {
        Column {
            Row(Modifier.height(74.dp).stepIn(step), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.fillMaxHeight().background(pal.barDeep).padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (step != null) { Figure(Fmt.dist(d), 44); Spacer(Modifier.width(8.dp)) }
                    Icon(maneuverIcon(step), null, Modifier.size(64.dp))
                }
                if (step != null && step.exit.isNotBlank()) {
                    Column(Modifier.padding(start = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Exit", fontFamily = Raj, fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 18.sp)
                        Text(step.exit, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 32.sp, maxLines = 1)
                    }
                    Box(Modifier.padding(start = 12.dp).width(1.5.dp).height(52.dp).background(Color(0xB3FFFFFF)))
                }
                val refs = roadRefs(step)
                if (refs.isNotEmpty()) Row(Modifier.padding(start = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { refs.take(2).forEach { Shield(it) } }
                Text(
                    barLabel(step, refs.isNotEmpty()), Modifier.weight(1f).padding(horizontal = 14.dp), fontFamily = Raj, fontWeight = FontWeight.Bold,
                    fontSize = 38.sp, lineHeight = 40.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            // how much of the run-up is left: empties as the turn arrives, amber for the last stretch
            val span = minOf(Nav.nextSpanM, 1600.0)
            val f = if (step != null && span > 1) (d / span).coerceIn(0.0, 1.0).toFloat() else 0f
            Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0x40000000))) {
                Box(Modifier.fillMaxWidth(glide(f)).fillMaxHeight().background(if (d < 150) Amber else Color.White))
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

/** Lane arrows for the junction ahead: the lanes the route uses are green tiles, the others are greyed. */
@Composable
private fun LaneStrip() {
    val lanes = Nav.lanes
    if (lanes.isEmpty() || lanes.size > 8) return
    Hud(Modifier.padding(bottom = 8.dp)) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            lanes.forEach { l ->
                Box(
                    Modifier.size(width = 42.dp, height = 50.dp).clip(RoundedCornerShape(6.dp)).background(if (l.go) pal.bar else pal.panel2),
                    contentAlignment = Alignment.Center,
                ) {
                    l.arrows(Nav.nextStep?.modifier).distinct().take(3).forEach { Icon(laneIcon(it), null, Modifier.size(36.dp), tint = if (l.go) onBar else pal.soft.copy(alpha = 0.55f)) }
                }
            }
        }
    }
}

/**
 * A drawn picture of the junction ahead: the road in perspective with one arrow per lane, magenta in the
 * lanes the route uses, and the sign for the road to take above it. Built from the route's lane data.
 */
@Composable
private fun JunctionView() {
    val lanes = Nav.lanes
    val step = Nav.nextStep
    val night = navNight
    Surface(Modifier.width(300.dp).fillMaxHeight(), shape = Corner, border = BorderStroke(1.dp, pal.line), shadowElevation = 8.dp, color = Color.Black) {
        Box {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height; val hz = h * 0.40f; val cx = w / 2
                fun pt(f: Float, t: Float): androidx.compose.ui.geometry.Offset {
                    val far = cx - w * 0.11f + w * 0.22f * f
                    val near = w * 0.02f + w * 0.96f * f
                    return androidx.compose.ui.geometry.Offset(far + (near - far) * t, hz + (h - hz) * t)
                }
                // the Green and Olive themes have no blue sky: the scene is drawn in the theme's own dark tones
                val sky = if (Theme.alt) listOf(Theme.Bg, Theme.Surf) else if (night) listOf(Color(0xFF060B18), Color(0xFF1B2A4A)) else listOf(Color(0xFF4FA3E8), Color(0xFFCFE8FA))
                val ground = if (Theme.alt) androidx.compose.ui.graphics.lerp(Theme.Surf, Theme.Green, 0.18f) else if (night) Color(0xFF12241A) else Color(0xFF6FA35A)
                val tarmac = if (Theme.alt) Color(0xFF2B2C2E) else if (night) Color(0xFF2A2D33) else Color(0xFF55595F)
                val paint = if (Theme.alt) Theme.Text else Color.White
                drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(sky, endY = hz), size = androidx.compose.ui.geometry.Size(w, hz))
                drawRect(ground, topLeft = androidx.compose.ui.geometry.Offset(0f, hz), size = androidx.compose.ui.geometry.Size(w, h - hz))
                // the land fades towards the horizon, which gives the picture its depth
                drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(sky.last().copy(alpha = 0.55f), Color.Transparent), startY = hz, endY = hz + (h - hz) * 0.35f), topLeft = androidx.compose.ui.geometry.Offset(0f, hz), size = androidx.compose.ui.geometry.Size(w, (h - hz) * 0.35f))
                val road = androidx.compose.ui.graphics.Path().apply {
                    val a = pt(0f, 0f); val b = pt(1f, 0f); val c = pt(1f, 1f); val d = pt(0f, 1f)
                    moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
                }
                drawPath(road, tarmac)
                // The road the manoeuvre takes, drawn leaving the carriageway: a side street for a turn, a slip road for a slight one.
                // Only its direction comes from the route; how far away it is drawn is fixed, so the picture is a sketch, not a survey.
                val way = step?.modifier ?: ""
                val side = when { "left" in way -> -1; "right" in way -> 1; else -> 0 }
                val slight = way.startsWith("slight")
                fun mx(x: Float) = if (side < 0) w - x else x // the left-hand case is the right-hand one mirrored
                fun edge(t: Float) = pt(if (side < 0) 0f else 1f, t)
                val t0 = 0.30f; val t1 = 0.47f
                if (side != 0 && way != "uturn") {
                    val branch = androidx.compose.ui.graphics.Path()
                    if (slight) {
                        val a = edge(0.80f); val b = edge(0.42f)
                        val f1 = androidx.compose.ui.geometry.Offset(mx(w * 0.84f), hz); val f2 = androidx.compose.ui.geometry.Offset(mx(w * 0.99f), hz)
                        branch.apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(f1.x, f1.y); lineTo(f2.x, f2.y); close() }
                        drawPath(branch, tarmac)
                        drawLine(paint, a, f2, strokeWidth = 2.5.dp.toPx()); drawLine(paint, b, f1, strokeWidth = 1.5.dp.toPx())
                    } else {
                        val a = edge(t0); val b = edge(t1); val out = mx(w)
                        branch.apply { moveTo(a.x, a.y); lineTo(out, a.y); lineTo(out, b.y); lineTo(b.x, b.y); close() }
                        drawPath(branch, tarmac)
                        drawLine(paint, a, androidx.compose.ui.geometry.Offset(out, a.y), strokeWidth = 1.5.dp.toPx())
                        drawLine(paint, b, androidx.compose.ui.geometry.Offset(out, b.y), strokeWidth = 2.5.dp.toPx())
                    }
                }
                val n = lanes.size
                // lane lines: solid at the edges, dashes between lanes, each dash longer as it comes closer
                for (i in 0..n) {
                    val f = i / n.toFloat()
                    if (i == 0 || i == n) {
                        // the edge line is broken where the side road or slip road leaves
                        val open = side != 0 && way != "uturn" && i == (if (side < 0) 0 else n)
                        if (!open) drawLine(paint, pt(f, 0f), pt(f, 1f), strokeWidth = 3.dp.toPx())
                        else { val g0 = if (slight) 0.42f else t0; val g1 = if (slight) 0.80f else t1; drawLine(paint, pt(f, 0f), pt(f, g0), strokeWidth = 2.dp.toPx()); drawLine(paint, pt(f, g1), pt(f, 1f), strokeWidth = 3.dp.toPx()) }
                    }
                    else for (k in 0 until 7) {
                        val t0 = (k / 7f) * (k / 7f); val t1 = ((k + 0.55f) / 7f) * ((k + 0.55f) / 7f)
                        drawLine(paint.copy(alpha = 0.85f), pt(f, t0), pt(f, t1), strokeWidth = (1.dp.toPx() + 3.dp.toPx() * t1))
                    }
                }
                // arrows in each lane: the way the route goes for the lanes to use, the painted markings for the rest
                val mod = step?.modifier
                lanes.forEachIndexed { i, l ->
                    val f = (i + 0.5f) / n
                    val color = if (l.go) Color(0xFFF04FD8) else Color(0x80FFFFFF)
                    // on a two-lane road a lane is half the picture wide: the arrow is kept slim so a turn arrow fits inside the frame
                    val sw = minOf((w * 0.9f / n) * (if (l.go) 0.26f else 0.16f), w * (if (l.go) 0.075f else 0.05f))
                    val a = pt(f, 0.97f); val b = pt(f, 0.64f)
                    l.arrows(mod).distinct().forEach { dir ->
                        val bend = when (dir) { "left", "sharp left", "uturn" -> -1.0f; "slight left" -> -0.55f; "right", "sharp right" -> 1.0f; "slight right" -> 0.55f; else -> 0f } / n
                        val reach = sw * 1.5f + 6.dp.toPx() // the arrowhead and a little air
                        // a turn from an outside lane would point off the picture: the tip is held inside the frame
                        val c = pt(f + bend, 0.42f).let { p -> p.copy(x = p.x.coerceIn(reach, w - reach)) }
                        val shaft = androidx.compose.ui.graphics.Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y) }
                        drawPath(shaft, color, style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Butt, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        val dx = c.x - b.x; val dy = c.y - b.y; val len = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                        val ux = dx / len; val uy = dy / len; val hw = sw * 1.25f; val hl = sw * 1.5f
                        val head = androidx.compose.ui.graphics.Path().apply {
                            moveTo(c.x + ux * hl, c.y + uy * hl); lineTo(c.x - uy * hw, c.y + ux * hw); lineTo(c.x + uy * hw, c.y - ux * hw); close()
                        }
                        drawPath(head, color)
                    }
                }
            }
            // the sign over the road
            Surface(
                Modifier.align(Alignment.TopCenter).padding(10.dp), shape = RoundedCornerShape(6.dp), color = Color(0xFF1E7A3C), contentColor = Color.White,
                border = BorderStroke(2.dp, Color.White),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (step != null && step.exit.isNotBlank()) Text("EXIT ${step.exit}", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 17.sp)
                    Text(headline(step, exitBox = true), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}

/** The manoeuvre straight after the next one, when the two come close together. */
@Composable
private fun ThenPill() {
    val s = Nav.thenStep ?: return
    Hud {
        Row(Modifier.height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("THEN", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = pal.soft)
            Spacer(Modifier.width(8.dp))
            Icon(maneuverIcon(s), null, Modifier.size(38.dp))
            Spacer(Modifier.width(6.dp))
            Text(headline(s), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        }
    }
}

// ---------------------------------------------------------------- up ahead

private val AheadBlue: Color get() = if (Theme.alt) Theme.Surf else Color(0xFF1D4F91)
private val AHEAD_KINDS = listOf(Icons.Filled.LocalGasStation to "Fuel", Icons.Filled.Restaurant to "Food", Icons.Filled.LocalCafe to "Coffee")

/** The next fuel, food and coffee stop along the route, each with how far along the route it is. No map pins. */
@Composable
private fun UpAhead(onClose: () -> Unit) {
    // look again as the trip moves on (the lookup itself skips the work while its last answer is still good)
    LaunchedEffect(Nav.route) { while (true) { Nav.refreshAhead(); delay(20_000) } }
    var picked by remember { mutableIntStateOf(-1) }
    val here = Nav.progressM
    Surface(Modifier.width(290.dp), shape = Corner, color = AheadBlue, contentColor = Color.White, shadowElevation = 8.dp) {
        Column {
            Row(Modifier.padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("UP AHEAD", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color(0xCCFFFFFF), modifier = Modifier.weight(1f))
                if (Nav.aheadBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Box(Modifier.size(46.dp).clip(Corner).clickable(onClick = onClose), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close", Modifier.size(28.dp)) }
            }
            AHEAD_KINDS.forEachIndexed { k, (icon, label) ->
                val stop = Nav.ahead.filter { it.kind == k && it.atM > here + 60 }.minByOrNull { it.atM }
                Row(
                    Modifier.fillMaxWidth().height(58.dp).background(if (picked == k) (if (Theme.alt) Theme.Line else Color(0xFF153C70)) else Color.Transparent)
                        .clickable(enabled = stop != null) { picked = if (picked == k) -1 else k }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, label, Modifier.size(32.dp), tint = Color.White)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stop?.place?.name ?: if (Nav.aheadBusy) "Looking…" else "None close to the route", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (stop == null) Color(0xCCFFFFFF) else Color.White)
                        Text(if (stop != null) "$label · ${Fmt.dist(stop.atM - here)}" else label, fontFamily = Raj, fontSize = 17.sp, lineHeight = 18.sp, color = Color(0xCCFFFFFF), maxLines = 1)
                    }
                    if (picked == k && stop != null) Box(
                        Modifier.height(46.dp).clip(Corner).background(Color.White).clickable { picked = -1; onClose(); Nav.navigateTo(stop.place) }.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Go", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = AheadBlue) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- bottom bar

private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

/** A dark square key at either end of the bottom bar. */
@Composable
private fun Key(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.fillMaxHeight().width(72.dp).background(if (on) pal.bar else pal.key).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(38.dp), tint = Color.White)
    }
}

@Composable
private fun Rule() { Box(Modifier.fillMaxHeight().width(1.dp).background(pal.line)) }

/** Speed on the left, the road being driven in the middle, arrival on the right; the keys at the ends open Up Ahead and end the route. */
@Composable
private fun BottomBar(ctl: MapCtl, aheadOpen: Boolean, onAhead: () -> Unit) {
    val routing = Nav.route != null
    Surface(Modifier.fillMaxWidth(), shape = Corner, color = pal.panel, contentColor = pal.text, border = BorderStroke(1.dp, pal.line), shadowElevation = 8.dp) {
        Row(Modifier.height(72.dp), verticalAlignment = Alignment.CenterVertically) {
            if (routing) Key(Icons.Filled.LocalGasStation, "Up ahead", aheadOpen, onAhead)
            SpeedBlock()
            Rule()
            // the middle: the current road, or the way back to the car when the map has been moved
            if (!ctl.following && Nav.results.isEmpty()) {
                Row(Modifier.weight(1f).fillMaxHeight().background(pal.bar).clickable { ctl.recenter() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Filled.MyLocation, null, Modifier.size(30.dp), tint = onBar)
                    Spacer(Modifier.width(10.dp))
                    Text("Recenter", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 28.sp, color = onBar)
                }
            } else Box(Modifier.weight(1f).fillMaxHeight().background(pal.panel2).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(SpeedLimit.street ?: Weather.place ?: "—", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Rule()
            if (routing) {
                val ctx = LocalContext.current
                Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Figure(DateFormat.getTimeFormat(ctx).format(Date(System.currentTimeMillis() + (Nav.remainingS * 1000).toLong())), 36)
                    Text("Arrival · ${Fmt.dist(Nav.remainingM)} · ${Fmt.duration(Nav.remainingS)}" + (Fuel.routeCost()?.let { " · ≈${Fuel.money(it)} gas" } ?: ""), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 17.sp, color = pal.soft, maxLines = 1)
                }
                Key(Icons.Filled.Close, "End route") { Nav.stop() }
            } else Heading()
        }
    }
}

/** Current speed. Over the posted limit the figure turns amber, then red. */
@Composable
private fun SpeedBlock() {
    val kmh = currentSpeed().first
    val limit = SpeedLimit.kmh
    val over = if (kmh != null && limit != null) kmh - limit else 0f
    val color = when { over > 8f -> Red; over > 3f -> Amber; else -> pal.text }
    Column(Modifier.widthIn(min = 120.dp).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Figure(kmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "– ${Fmt.speedUnit}", 40, color)
        Text("Speed", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 17.sp, color = pal.soft)
    }
}

/** The posted limit as a sign on the map, bottom left, with a red border when over it. Left out when the dashboard already shows the limit. */
@Composable
private fun LimitPlate() {
    val limit = SpeedLimit.kmh ?: return
    if (MapPad.limitInCluster) return
    val kmh = currentSpeed().first
    val over = kmh != null && kmh - limit > 3f
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).border(if (over) 5.dp else 2.dp, if (over) Red else Color(0xFF111111), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("LIMIT", fontSize = 13.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111111))
        Text(limitText(limit), fontSize = 36.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, color = Color(0xFF111111))
    }
}

/** Direction of travel and height above sea level, from the GPS. */
@Composable
private fun Heading() {
    val l = Gps.loc
    // hold the last heading while stopped, like the marker on the map
    // (forgotten when a demo drive starts or ends: a made-up heading is not kept, nor a real one shown as the demo's)
    var brg by remember(Gps.simulated) { mutableStateOf<Float?>(null) }
    if (l != null && l.hasBearing() && l.hasSpeed() && l.speed > 0.9f) brg = l.bearing
    val dir = brg?.let { COMPASS[(((it % 360) + 360 + 22.5f) / 45f).toInt() % 8] } ?: "–"
    val alt = l?.takeIf { it.hasAltitude() }?.altitude
    Column(Modifier.widthIn(min = 110.dp).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(dir, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 38.sp, maxLines = 1)
        Text(
            alt?.let { if (Prefs.imperial) "Elev ${(it * 3.28084).toInt()} ft" else "Elev ${it.toInt()} m" } ?: "Heading",
            fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 17.sp, color = pal.soft, maxLines = 1,
        )
    }
}
