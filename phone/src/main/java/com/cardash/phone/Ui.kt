package com.cardash.phone

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.ParkRules

// Otto's own palette and typefaces, so the phone app reads as part of the dashboard.
internal val Bg = Color(0xFF07090D)
internal val PanelTop = Color(0xFF161B23)
internal val PanelBot = Color(0xFF0E1218)
internal val Line = Color(0xFF252D39)
internal val Accent = Color(0xFF3D8BFF)
internal val Cyan = Color(0xFF5CD6FF)
internal val Good = Color(0xFF58E08C)
internal val Warn = Color(0xFFFFB02E)
internal val Ink = Color(0xFFEEF2F7)
internal val Dim = Color(0xFF8A94A3)
internal val Faint = Color(0xFF5A6473)
internal val Orbitron = FontFamily(Font(R.font.orbitron))
internal val Raj = FontFamily(Font(R.font.rajdhani_medium, FontWeight.Medium), Font(R.font.rajdhani_bold, FontWeight.Bold))

enum class Tab(val label: String, val icon: ImageVector) { TODAY("Today", Icons.Filled.Speed), SEND("Send", Icons.Filled.NearMe), PARKED("Parked", Icons.Filled.LocalParking), SERVICE("Service", Icons.Filled.Build), LINK("Link", Icons.Filled.Link) }

object Nav {
    var tab by mutableStateOf(Tab.TODAY)
    /** The trip log, a screen of its own reached from Today. */
    var log by mutableStateOf(false)
    /** The trouble codes screen, likewise. */
    var codes by mutableStateOf(false)
}

class Actions(val scan: () -> Unit, val keep: (Boolean) -> Unit, val showParked: () -> Unit, val unpair: () -> Unit, val walkBack: () -> Unit = {}, val askNotify: () -> Unit = {}, val askCalendar: () -> Unit = {})

@Composable
fun App(act: Actions) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = PanelTop)) {
        Column(
            Modifier.fillMaxSize().background(Bg)
                .drawBehind { drawRect(Brush.radialGradient(listOf(Accent.copy(alpha = 0.20f), Color.Transparent), center = Offset(size.width / 2, -size.width * 0.15f), radius = size.width * 1.05f)) }
                .systemBarsPadding().imePadding(),
        ) {
            Header()
            if (!Store.paired) Welcome(act) else {
                val logOpen = (Nav.log || Nav.codes) && Nav.tab == Tab.TODAY
                androidx.activity.compose.BackHandler(logOpen) { Nav.log = false; Nav.codes = false }
                // the trip log scrolls on its own, so opening it starts at its top and closing it returns to where Today was
                val main = rememberScrollState(); val log = rememberScrollState()
                androidx.compose.runtime.LaunchedEffect(logOpen) { if (logOpen) log.scrollTo(0) }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(if (logOpen) log else main).padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (Nav.tab) {
                        Tab.TODAY -> if (logOpen && Nav.codes) CodesScreen() else if (logOpen) TripLog() else TodayTab()
                        Tab.SEND -> SendTab(act)
                        Tab.PARKED -> ParkedTab(act)
                        Tab.SERVICE -> ServiceTab()
                        Tab.LINK -> LinkTab(act)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                BottomBar()
            }
        }
    }
}

// ---- pieces ----

@Composable
internal fun Label(text: String) = Text(text.uppercase(), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 3.sp, color = Dim)

@Composable
internal fun Body(text: String, color: Color = Ink, size: Int = 18, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) =
    Text(text, modifier, fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = size.sp, lineHeight = (size + 5).sp, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun Panel(modifier: Modifier = Modifier, glow: Color? = null, pad: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(Brush.verticalGradient(listOf(PanelTop, PanelBot)))
            .border(1.dp, glow?.copy(alpha = 0.55f) ?: Line, shape).padding(pad),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

@Composable
internal fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(shape)
            .background(if (enabled) Brush.horizontalGradient(listOf(Accent, Color(0xFF2B63F0))) else SolidColor(Line))
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) Color.White else Faint)
        Spacer(Modifier.width(10.dp))
        Text(text, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 19.sp, letterSpacing = 0.5.sp, color = if (enabled) Color.White else Faint)
    }
}

@Composable
internal fun Header() {
    val state = LinkClient.state
    val (word, tint) = when (state) {
        LinkClient.State.CONNECTED -> "LINKED" to Good
        LinkClient.State.SEARCHING -> "SEARCHING" to Warn
        else -> "NOT PAIRED" to Dim
    }
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 20.dp, top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("OTTO", fontFamily = Orbitron, fontSize = 28.sp, letterSpacing = 8.sp, color = Ink)
            Text("COMPANION", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 5.sp, color = Dim)
        }
        val pulse by rememberInfiniteTransition(label = "dot").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot")
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.10f)).border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tint.copy(alpha = if (state == LinkClient.State.SEARCHING) pulse else 1f)))
            Spacer(Modifier.width(8.dp))
            Text(word, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 2.sp, color = tint)
        }
    }
}

/** The phone, the tablet, and the line between them: lit and flowing when linked, a slow pulse while looking. */
@Composable
internal fun LinkDiagram(state: LinkClient.State, name: String) {
    val t by rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "flow")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DeviceTile(Icons.Filled.Smartphone, "This phone", lit = true)
        Canvas(Modifier.weight(1f).height(28.dp).padding(horizontal = 10.dp)) {
            val y = size.height / 2
            drawLine(Line, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            when (state) {
                LinkClient.State.CONNECTED -> {
                    drawLine(Brush.horizontalGradient(listOf(Accent, Cyan)), Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                    for (i in 0 until 3) { val x = ((t + i / 3f) % 1f) * size.width; drawCircle(Cyan, 3.dp.toPx(), Offset(x, y)); drawCircle(Cyan.copy(alpha = 0.25f), 7.dp.toPx(), Offset(x, y)) }
                }
                LinkClient.State.SEARCHING -> { val x = (if (t < 0.5f) t * 2 else 2 - t * 2) * size.width; drawCircle(Warn, 3.dp.toPx(), Offset(x, y)); drawCircle(Warn.copy(alpha = 0.2f), 7.dp.toPx(), Offset(x, y)) }
                else -> {}
            }
        }
        DeviceTile(Icons.Filled.DirectionsCar, name, lit = state == LinkClient.State.CONNECTED)
    }
}

@Composable
internal fun DeviceTile(icon: ImageVector, label: String, lit: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val shape = RoundedCornerShape(18.dp)
        Box(Modifier.size(64.dp).clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF1B222C), PanelBot))).border(1.dp, if (lit) Accent.copy(alpha = 0.6f) else Line, shape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = if (lit) Ink else Faint)
        }
        Text(label.uppercase(), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.5.sp, color = Dim, maxLines = 1)
    }
}

@Composable
internal fun NoteBanner() {
    val note = LinkClient.note ?: return
    val tint = if (LinkClient.noteGood) Good else Warn
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.08f)).border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (LinkClient.noteGood) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, Modifier.size(22.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Body(note, size = 17, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun PlaceRow(icon: ImageVector, tint: Color, text: String, onClick: (() -> Unit)?, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = tint)
        Spacer(Modifier.width(14.dp))
        Body(text, size = 18, modifier = Modifier.weight(1f), lines = 1)
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onRemove), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Remove", Modifier.size(18.dp), tint = Faint) }
    }
}

@Composable
internal fun BottomBar() {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Row(Modifier.fillMaxWidth().background(Color(0xFF0A0D12)).height(70.dp)) {
            Tab.entries.forEach { t ->
                val on = Nav.tab == t
                Column(Modifier.weight(1f).fillMaxSize().clickable { Nav.tab = t; Nav.log = false; Nav.codes = false }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.width(34.dp).height(3.dp).clip(RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp)).background(if (on) Accent else Color.Transparent))
                    Spacer(Modifier.height(11.dp))
                    Icon(t.icon, null, Modifier.size(24.dp), tint = if (on) Accent else Faint)
                    Spacer(Modifier.height(3.dp))
                    Text(t.label.uppercase(), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp, color = if (on) Ink else Faint, maxLines = 1)
                }
            }
        }
    }
}

// ---- screens ----

@Composable
internal fun ColumnScope.Welcome(act: Actions) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(pad = 22.dp) {
            LinkDiagram(LinkClient.State.NOT_PAIRED, "Otto")
            Text("Link this phone to your dashboard", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp, color = Ink)
            Body("Send a place to Otto before you get in, and find where you parked after you get out.", Dim, 17)
        }
        Panel {
            Step(1, "On the tablet, open Settings, then Phone.")
            Step(2, "Tap Pair a phone. A code appears.")
            Step(3, "Scan it here. That is the only setup.")
        }
        NoteBanner()
        PrimaryButton("Scan pairing code", Icons.Filled.QrCodeScanner, onClick = act.scan)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = Faint)
            Spacer(Modifier.width(8.dp))
            Body("Encrypted, phone to tablet. No account, no server.", Faint, 15)
        }
    }
}

@Composable
internal fun Step(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Accent.copy(alpha = 0.14f)).border(1.dp, Accent.copy(alpha = 0.5f), RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Text("$n", fontFamily = Orbitron, fontSize = 14.sp, color = Accent)
        }
        Spacer(Modifier.width(14.dp))
        Body(text, size = 18)
    }
}

@Composable
internal fun SendTab(act: Actions) {
    var typed by remember { mutableStateOf("") }
    fun go() { if (typed.isNotBlank()) { MainActivity.send(typed); typed = "" } }
    /** Puts what is typed on the trip being planned, in place of sending it now. */
    fun add() {
        val d = com.cardash.link.DestRules.fromShare(typed)
        if (d == null) LinkClient.say("There was no address or place in that to add.", good = false)
        else if (!Store.planAdd(d)) LinkClient.say("A trip holds up to ${com.cardash.link.TripRules.MAX} stops.", good = false)
        else typed = ""
    }
    Label("Send a place to Otto")
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Brush.verticalGradient(listOf(PanelTop, PanelBot))).border(1.dp, if (typed.isNotBlank()) Accent.copy(alpha = 0.6f) else Line, shape).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Place, null, Modifier.size(24.dp), tint = Accent)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (typed.isEmpty()) Body("Address or place", Faint, 20)
            BasicTextField(
                typed, { typed = it.take(200) }, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 20.sp, color = Ink), cursorBrush = SolidColor(Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { go() }),
            )
        }
        Spacer(Modifier.width(8.dp))
        val ready = typed.isNotBlank()
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(PanelBot).border(1.dp, if (ready) Accent.copy(alpha = 0.6f) else Line, RoundedCornerShape(14.dp)).clickable(enabled = ready) { add() },
            contentAlignment = Alignment.Center,
        ) { Text("+", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = if (ready) Accent else Faint) }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(if (ready) Brush.horizontalGradient(listOf(Accent, Color(0xFF2B63F0))) else SolidColor(Line)).clickable(enabled = ready) { go() },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Send to Otto", Modifier.size(22.dp), tint = if (ready) Color.White else Faint) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Icon(Icons.Filled.Share, null, Modifier.size(16.dp), tint = Faint)
        Spacer(Modifier.width(8.dp))
        Body("Or tap Share in Maps and choose Otto Companion. The + adds it as a stop on a trip.", Faint, 15)
    }
    CalendarPanel(act)
    TripPlan()
    NoteBanner()
    if (Store.queue.isNotEmpty() || Store.tripOut != null) {
        Label("Waiting for Otto")
        Panel(glow = Warn, pad = 14.dp) {
            Store.queue.toList().forEach { d -> PlaceRow(Icons.Filled.Schedule, Warn, d.label, null) { Store.done(d.id) } }
            Store.tripOut?.let { t -> PlaceRow(Icons.Filled.Schedule, Warn, "Trip: " + com.cardash.link.TripRules.line(t.stops), null) { Store.dropTrip() } }
        }
    }
    Label("Recent")
    if (Store.recent.isEmpty()) Panel { Body("Places you send show here, ready to send again with one tap.", Dim, 17) }
    else Panel(pad = 14.dp) { Store.recent.toList().forEach { d -> PlaceRow(Icons.Filled.History, Dim, d.label, { MainActivity.send(d.query ?: "geo:${d.lat},${d.lon}?q=${android.net.Uri.encode(d.label)}") }) { Store.forgetRecent(d) } } }
}

@Composable
internal fun ParkedTab(act: Actions) {
    val spot = Store.parked
    val live = LinkClient.live
    val linked = LinkClient.state == LinkClient.State.CONNECTED
    Label("Where I parked")
    Panel(glow = if (!linked && spot != null) Accent else null, pad = 22.dp) {
        when {
            linked -> {
                Tag("In reach", Good)
                Text("Otto is with you", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink)
                Body(if (live != null) "Its position is saved the moment the link drops, as long as the truck is standing still." else "Otto has no GPS position to give yet, so no spot can be saved right now.", Dim, 17)
            }
            spot != null -> {
                Tag("Parked", Accent)
                Text(ParkRules.ago(spot.at, System.currentTimeMillis()).replaceFirstChar { it.uppercase() }, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 34.sp, color = Ink)
                Body("From Otto's own GPS when the link dropped. Good to about ${spot.acc.toInt().coerceAtLeast(1)} m.", Dim, 17)
                PrimaryButton("Show on a map", Icons.Filled.Map, onClick = act.showParked)
                OutlineButton("Walk back to it", onClick = act.walkBack)
                TextButton({ Store.savePark(null) }, Modifier.align(Alignment.CenterHorizontally)) { Text("Forget this spot", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Dim) }
            }
            else -> {
                Tag("No spot yet", Dim)
                Text("Nothing saved", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink)
                Body("A spot is saved when the link to Otto drops while the truck is standing still with a good GPS position. Nothing is ever guessed.", Dim, 17)
            }
        }
    }
    ParkExtras(act)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Stay linked while driving", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Ink)
                Body("Stays linked with the app closed, so the spot is caught as you walk away. Shows a notification while on.", Dim, 15)
            }
            Switch(Store.keep, act.keep, colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.White, uncheckedTrackColor = PanelBot, uncheckedBorderColor = Line, uncheckedThumbColor = Faint))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = Faint)
        Spacer(Modifier.width(8.dp))
        Body("One spot, with its note, photo and timer, kept on this phone only. They are cleared when the phone is next back with Otto.", Faint, 15)
    }
}

@Composable
internal fun Tag(text: String, tint: Color) {
    Text(
        text.uppercase(), Modifier.clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.12f)).border(1.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 2.sp, color = tint,
    )
}

@Composable
internal fun LinkTab(act: Actions) {
    var ask by remember { mutableStateOf(false) }
    val state = LinkClient.state
    Label("Link")
    Panel(glow = if (state == LinkClient.State.CONNECTED) Accent else null, pad = 22.dp) {
        LinkDiagram(state, Store.tabletName)
        Text(if (state == LinkClient.State.CONNECTED) "Linked to ${Store.tabletName}" else "Looking for ${Store.tabletName}", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Ink)
        Body(if (state == LinkClient.State.CONNECTED) "Everything between the two is encrypted." else "Put the phone and the tablet on the same Wi-Fi or hotspot, with Otto open on the tablet.", Dim, 17)
    }
    Panel {
        Fact(Icons.Filled.Lock, "Encrypted with the code you scanned")
        Fact(Icons.Filled.Wifi, "Works on shared Wi-Fi or this phone's hotspot")
        Fact(Icons.Filled.CloudOff, "No server and no account")
    }
    Label("This phone's name")
    Panel(pad = 14.dp) {
        var name by remember { mutableStateOf(Store.myName) }
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
            if (name.isEmpty()) Body(android.os.Build.MODEL ?: "Phone", Faint, 20)
            BasicTextField(
                name, { name = it.take(40); Store.saveName(name) }, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 20.sp, color = Ink), cursorBrush = SolidColor(Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { LinkClient.rename() }),
            )
        }
        Body("Otto lists this phone by this name and shows it on the drives it was linked for. A first name works well.", Faint, 14)
    }
    KeysPanel()
    ListsPanel()
    BackupPanel()
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().height(54.dp).clip(shape).border(1.dp, Line, shape).clickable { ask = true }, contentAlignment = Alignment.Center) {
        Text("Unpair this phone", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Dim)
    }
    Text("Otto Companion ${BuildConfig.VERSION_NAME}", Modifier.fillMaxWidth().padding(top = 4.dp), fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 1.sp, color = Faint, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (ask) AlertDialog(
        onDismissRequest = { ask = false }, containerColor = PanelTop,
        title = { Text("Unpair from ${Store.tabletName}?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
        text = { Body("This phone forgets the tablet, the places waiting to be sent, and the parked spot. Remove the phone on the tablet too, under Settings, Phone.", Dim, 17) },
        confirmButton = { TextButton({ ask = false; act.unpair() }) { Text("Unpair", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Warn) } },
        dismissButton = { TextButton({ ask = false }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
    )
}

@Composable
internal fun Fact(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = Accent)
        Spacer(Modifier.width(14.dp))
        Body(text, size = 17)
    }
}
