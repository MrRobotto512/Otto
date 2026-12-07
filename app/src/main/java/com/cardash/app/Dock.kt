@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.basicMarquee
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

enum class Overlay { NONE, APPS, VEHICLE, SETTINGS, CLIMATE, AUDIO }

/** Bottom bar: screens, pinned apps, media and volume. */
@Composable
fun Dock(overlay: Overlay, onOverlay: (Overlay) -> Unit) {
    val ctx = LocalContext.current
    // The bar takes its background and highlight from the style above it, so it reads as part of the same screen.
    val (bg, accent) = if (Theme.alt) Theme.Bg to Theme.Mint else when (Prefs.theme) {
        9 -> Color(0xFF0A0F17) to Color(0xFF7FD4FF)
        10 -> Color(0xFF03080F) to Color(0xFF63E6FF)
        6 -> Color(0xFF05090D) to Color(0xFF35E0FF)
        else -> Color(0xFF0C0E12) to Accent
    }
    Row(
        Modifier.fillMaxWidth().height(84.dp).background(bg).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        fun toggle(o: Overlay) = onOverlay(if (overlay == o) Overlay.NONE else o)
        OttoButton()
        RoundIcon(Icons.Filled.VolumeDown, "Volume down", 50) { Media.volume(ctx, false) }
        RoundIcon(Icons.Filled.VolumeUp, "Volume up", 50) { Media.volume(ctx, true) }
        Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(44.dp).background(tc(0xFF262C36)))
        DockButton(Icons.Filled.Map, "Map", overlay == Overlay.NONE, accent) { onOverlay(Overlay.NONE) }
        DockButton(Icons.Filled.Apps, "Apps", overlay == Overlay.APPS, accent) { toggle(Overlay.APPS) }
        DockButton(Icons.Filled.DirectionsCar, "Vehicle", overlay == Overlay.VEHICLE, accent) { toggle(Overlay.VEHICLE) }
        DockButton(Icons.Filled.AcUnit, "Climate", overlay == Overlay.CLIMATE, accent) { toggle(Overlay.CLIMATE) }
        DockButton(Icons.Filled.LibraryMusic, "Audio", overlay == Overlay.AUDIO, accent) { toggle(Overlay.AUDIO) }
        DockButton(Icons.Filled.Settings, "Settings", overlay == Overlay.SETTINGS, accent) { toggle(Overlay.SETTINGS) }

        Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(44.dp).background(tc(0xFF262C36)))

        val pinned = Prefs.pinned.mapNotNull { p -> Apps.all.firstOrNull { it.pkg == p } }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            pinned.forEach { app ->
                Image(
                    app.icon, app.label,
                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).clickable { Apps.launch(ctx, app.pkg) },
                    // Toned down so a row of bright app logos does not outshine the instruments.
                    alpha = 0.82f,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0.3f) }),
                )
            }
        }

    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Column(
        Modifier.width(61.dp).fillMaxHeight().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, label, Modifier.size(30.dp), tint = if (selected) accent else tc(0xFFD5DAE1))
        Text(label, fontSize = 13.sp, color = if (selected) accent else Dim, maxLines = 1)
    }
}

@Composable
fun RoundIcon(icon: ImageVector, desc: String, size: Int = 56, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(size.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, Modifier.size((size * 0.58f).dp), tint = tint)
    }
}

@Composable
private fun MediaWidget() {
    val ctx = LocalContext.current
    Row(
        Modifier.clip(RoundedCornerShape(18.dp)).background(Card).trackSwipe().combinedClickable(onClick = { Ui.mediaFocus = !Ui.mediaFocus }, onLongClick = { Apps.openPlayer(ctx) }).padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = Media.art
        if (art != null) Image(art, null, Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)).nowPlaying(art))
        else Box(Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)).background(tc(0xFF242B35)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MusicNote, null, tint = Dim)
        }
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier.width(120.dp).clickable(enabled = !Media.hasAccess) {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        ) {
            Text(
                Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                fontSize = 16.sp, color = Color.White, maxLines = 1, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
            )
            Text(
                Media.artist ?: if (Media.hasAccess) "" else "Tap for track info",
                fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (Media.canThumb) ThumbButton(false, 44) else RoundIcon(Icons.Filled.SkipPrevious, "Previous", 48) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 48) { Media.replay() }
        if (!Media.playing) RoundIcon(Icons.Filled.PlayArrow, "Play", 54) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        RoundIcon(Icons.Filled.SkipNext, "Next", 48) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
        ThumbButton(true, 44)
    }
}

@Composable
fun OverlayPanel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxSize(), color = tc(0xFF0A0C10), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 28.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.Close, "Close", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppsOverlay(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    OverlayPanel("Apps", onClose) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // As many rows and columns as fit; the rest go on further pages. Nothing scrolls.
            val cols = (maxWidth / 112.dp).toInt().coerceAtLeast(3)
            val rows = ((maxHeight - 56.dp) / 92.dp).toInt().coerceAtLeast(1)
            val pages = Apps.all.chunked(cols * rows)
            val p = page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            Column(Modifier.fillMaxSize()) {
                val lines = pages.getOrNull(p)?.chunked(cols) ?: emptyList()
                Column(Modifier.weight(1f)) {
                    lines.forEach { line ->
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            line.forEach { app ->
                                val pinned = app.pkg in Prefs.pinned
                                Column(
                                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(onClick = { Apps.launch(ctx, app.pkg); onClose() }, onLongClick = { Prefs.togglePin(app.pkg) }),
                                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                                ) {
                                    Box {
                                        Image(app.icon, null, Modifier.size(54.dp))
                                        if (pinned) Icon(
                                            Icons.Filled.PushPin, "Pinned", tint = Color.White,
                                            modifier = Modifier.align(Alignment.TopEnd).offset(8.dp, (-6).dp).size(22.dp).clip(CircleShape).background(Accent).padding(4.dp),
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(app.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
                                }
                            }
                            repeat(cols - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    repeat(rows - lines.size) { Spacer(Modifier.weight(1f)) }
                }
                PagerBar(p, pages.size, "Tap to open  ·  hold to pin to the dock") { page = it }
            }
        }
    }
}
@SuppressLint("MissingPermission")
private fun pairedDevices(ctx: Context): List<Triple<String, String, Boolean>> = try {
    val a = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    a?.bondedDevices?.map { Triple(it.name ?: it.address, it.address, it.type == android.bluetooth.BluetoothDevice.DEVICE_TYPE_LE) }?.sortedWith(compareBy({ n -> !listOf("obd", "elm", "vlink", "veepeak").any { n.first.contains(it, ignoreCase = true) } }, { it.first.lowercase() })) ?: emptyList()
} catch (e: SecurityException) {
    emptyList()
}

private enum class SetTab(val label: String, val icon: ImageVector) {
    DISPLAY("Display", Icons.Filled.Dashboard), MAP("Map", Icons.Filled.Map), OTTO("Otto", Icons.Filled.Mic),
    VEHICLE("Vehicle", Icons.Filled.DirectionsCar), ADAPTER("OBD adapter", Icons.Filled.Bluetooth), BUS("Bus recorder", Icons.Filled.Sensors), CALLS("Calls", Icons.Filled.VideoCall), PHONE("Phone", Icons.Filled.Smartphone), KEYS("Keys", Icons.Filled.VpnKey), SYSTEM("System", Icons.Filled.Settings),
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsOverlay(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(if (Keys.openPage) SetTab.KEYS else SetTab.DISPLAY) }
    LaunchedEffect(Unit) { Keys.openPage = false }
    fun open(action: String) = runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    OverlayPanel("Settings", onClose) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(Modifier.width(210.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SetTab.entries.forEach { t ->
                    // every tab stays on screen: on a shorter display or with larger text the rows share the height instead of the last ones falling off the bottom
                    Row(
                        Modifier.weight(1f, fill = false).fillMaxWidth().height(38.dp).clip(RoundedCornerShape(14.dp)).background(if (tab == t) tc(0xFF12305E) else Color.Transparent)
                            .clickable { tab = t }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(t.icon, null, Modifier.size(24.dp), tint = if (tab == t) Accent else tc(0xFFD5DAE1))
                        Spacer(Modifier.width(12.dp))
                        Text(t.label, fontSize = 18.sp, maxLines = 1, color = if (tab == t) Color.White else tc(0xFFD5DAE1))
                    }
                }
            }
            // the adapter and bus pages lay themselves out to fill the height; the others scroll when they are longer than the screen
            val fills = tab == SetTab.ADAPTER || tab == SetTab.BUS || tab == SetTab.CALLS || tab == SetTab.KEYS || tab == SetTab.PHONE
            Column(Modifier.weight(1f).fillMaxHeight().then(if (fills) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp))) {
                when (tab) {
                    SetTab.DISPLAY -> {
                        Text("Theme", fontSize = 16.sp, color = Dim)
                        FlowRow(Modifier.padding(top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Theme.NAMES.forEachIndexed { i, n ->
                                if (Prefs.look == i) Button({}) { Text(n, fontSize = 16.sp) }
                                else OutlinedButton({ Prefs.look = i; Prefs.save() }) { Text(n, fontSize = 16.sp) }
                            }
                        }
                        Text(if (Theme.alt) "Dashboard style  ·  used with the Classic theme" else "Dashboard style", fontSize = 16.sp, color = Dim)
                        FlowRow(Modifier.padding(top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            THEMES.forEach { i ->
                                val n = THEME_NAMES[i]
                                if (Prefs.theme == i) Button({}) { Text(n, fontSize = 16.sp) }
                                else OutlinedButton({ Prefs.theme = i; Prefs.save() }) { Text(n, fontSize = 16.sp) }
                            }
                        }
                        Toggle("Imperial units", "mph, °F, mpg", Prefs.imperial) { Prefs.imperial = it; Prefs.save() }
                        Toggle("Animation overload", "Live readings move: figures glide, the engine drawing fires in order, views slide", Prefs.overload) { Prefs.saveOverload(it) }
                    }
                    SetTab.MAP -> {
                        Toggle("Avoid toll roads", "Routes stay off toll roads where there is another way. If there is none, you are told the route has a toll", Prefs.avoidTolls) {
                            Prefs.avoidTolls = it; Prefs.save(); Nav.tripTolls = null
                            Nav.route?.let { r -> Nav.navigateTo(r.dest, reroute = true) } // a trip under way is planned again with the new wish
                        }
                        Toggle("Offer restaurant deals", "When Otto starts a route to a place to eat, he asks if you want to hear deals. They come from a web search and are not checked", Prefs.dealsAsk) { Prefs.dealsAsk = it; Prefs.save() }
                        Toggle("Running regular in the ${Cars.current.name}", "It takes ${if (Cars.current.premium) "premium" else "regular"}. Turn on while regular is in the tank, so trip costs use the regular price", !Fuel.premiumNow()) { Fuel.setGrade(!it) }
                        for (prem in listOf(false, true)) Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            val now = if (prem) Prefs.gasPremium else Prefs.gasPrice
                            Column(Modifier.weight(1f)) {
                                Text(if (prem) "Premium gas price" else "Regular gas price", fontSize = 18.sp)
                                Text((if (Fuel.premiumNow() == prem) "Used for the ${Cars.current.name}'s trip cost estimate. " else "Not used for the ${Cars.current.name}. ") + "Per gallon, as you set it; station prices are not known", fontSize = 13.sp, lineHeight = 17.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            fun step(by: Float) { val v = (Math.round(((if (now <= 0f) 3f else now) + by) * 100f) / 100f).coerceIn(0.5f, 15f); if (prem) Prefs.gasPremium = v else Prefs.gasPrice = v; Prefs.save() }
                            OutlinedButton({ step(-0.10f) }) { Text("−10¢", fontSize = 15.sp) }
                            Spacer(Modifier.width(6.dp))
                            OutlinedButton({ step(-0.01f) }) { Text("−1¢", fontSize = 15.sp) }
                            Text(if (now > 0f) String.format(java.util.Locale.US, "$%.2f", now) else "Not set", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
                            OutlinedButton({ step(0.01f) }) { Text("+1¢", fontSize = 15.sp) }
                            Spacer(Modifier.width(6.dp))
                            OutlinedButton({ step(0.10f) }) { Text("+10¢", fontSize = 15.sp) }
                        }
                        Text("Map layout", fontSize = 16.sp, color = Dim, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.padding(top = 6.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf("Classic", "Navigator").forEachIndexed { i, n ->
                                if (Prefs.mapLayout == i) Button({}) { Text(n, fontSize = 16.sp) }
                                else OutlinedButton({ Prefs.mapLayout = i; Prefs.save() }) { Text(n, fontSize = 16.sp) }
                            }
                        }
                        Text(
                            if (Prefs.mapLayout == 1) "Dedicated-GPS style: big turn banner, lane arrows, Up Ahead stops, speed and trip bar."
                            else "The original map: search pill, compact turn card, controls that hide themselves.",
                            fontSize = 13.sp, color = Dim, modifier = Modifier.padding(bottom = 6.dp),
                        )
                        if (Prefs.mapLayout == 1) {
                            Row(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Map colours", fontSize = 18.sp, modifier = Modifier.weight(1f))
                                listOf("Auto", "Day", "Night").forEachIndexed { i, n ->
                                    if (Prefs.mapMode == i) Button({}) { Text(n, fontSize = 15.sp) }
                                    else OutlinedButton({ Prefs.mapMode = i; Prefs.save() }) { Text(n, fontSize = 15.sp) }
                                }
                            }
                        } else
                        Toggle("Dark map", "Easier on the eyes at night", Prefs.darkMap) { Prefs.darkMap = it; Prefs.save() }
                        Toggle("Live traffic", "Colour roads by current traffic speed", Prefs.traffic) { Prefs.traffic = it; Prefs.save() }
                        Toggle("3D navigation", "Tilted chase view with 3D buildings while a route is running", Prefs.nav3d) { Prefs.nav3d = it; Prefs.save() }
                        OfflineSection()
                    }
                    SetTab.OTTO -> {
                        Toggle("Hey Otto wake word", if (Prefs.wake || WakeWord.downloading) WakeWord.status else "Hands-free trigger. Turning it on downloads a 40 MB offline speech model once", Prefs.wake) { WakeWord.setEnabled(it) }
                        if (Prefs.wake) {
                            Text("Hey Otto sensitivity", fontSize = 18.sp, modifier = Modifier.padding(top = 6.dp))
                            Text(
                                "Higher hears you more easily over road noise and music, but can wake by mistake. " + WakeWord.last,
                                fontSize = 14.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                WakeRules.LEVELS.forEachIndexed { i, n ->
                                    if (Prefs.wakeLevel == i) Button({}, Modifier.weight(1f).height(52.dp)) { Text(n, fontSize = 16.sp, maxLines = 1) }
                                    else OutlinedButton({ Prefs.saveWakeLevel(i) }, Modifier.weight(1f).height(52.dp)) { Text(n, fontSize = 16.sp, maxLines = 1) }
                                }
                            }
                        }
                        Toggle("Voice guidance", "Spoken turn-by-turn directions", Prefs.voice) { Prefs.voice = it; Prefs.save() }
                        OttoVoice()
                        Text(
                            if (Gemini.enabled) "Otto is using Gemini for conversation, with built-in commands as a fallback."
                            else "Otto is using built-in commands only. Add a Gemini key to the app for conversation.",
                            fontSize = 14.sp, color = Dim, modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    SetTab.VEHICLE -> {
                        VehiclePicker()
                        Spacer(Modifier.height(6.dp))
                        Toggle("Turbocharged engine", "Show boost readouts. Leave off for non-turbo cars", Prefs.turbo) { Prefs.turbo = it; Prefs.save() }
                        Toggle("Spoken health check", "One line at start-up, and when something needs attention. Urgent warnings are always spoken", Prefs.healthVoice) { Prefs.healthVoice = it; Prefs.save() }
                        Toggle("Chimes", "A soft tone when a warning arrives, on arrival, and when Otto hears his name. Music dips for it", Prefs.chimes) { Prefs.chimes = it; Prefs.save(); if (it) Chime.play(Chime.NOTE) }
                        Toggle("Demo mode", "Simulated vehicle data, no adapter needed", Prefs.demo) { Prefs.demo = it; Prefs.save(); Obd.restart(); ObdService.sync(ctx) }
                    }
                    SetTab.ADAPTER -> AdapterPage(ctx) { open(Settings.ACTION_BLUETOOTH_SETTINGS) }
                    SetTab.BUS -> BusPage(ctx)
                    SetTab.CALLS -> CallsPage(ctx)
                    SetTab.PHONE -> PhonePage(ctx)
                    SetTab.KEYS -> KeysPage(ctx)
                    SetTab.SYSTEM -> {
                        Spacer(Modifier.height(4.dp))
                        UpdateRow(ctx)
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton({ open(Settings.ACTION_HOME_SETTINGS) }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 16.dp)) { Text("Make Otto the home screen", fontSize = 17.sp) }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton({ open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 16.dp)) {
                            Text(if (Media.hasAccess) "Track info access: on" else "Allow track info (notification access)", fontSize = 17.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        var channels by remember { mutableStateOf(false) }
                        OutlinedButton({ channels = true }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 16.dp)) { Text("Video channels: " + (Prefs.channels.joinToString(", ") { it.name }.ifEmpty { "none" }), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (channels) VideoChannelsDialog { channels = false }
                    }
                }
            }
        }
    }
}

/** Paired Bluetooth devices, four to a page. */
@Composable
private fun ColumnScope.AdapterPage(ctx: Context, openBluetooth: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    val paired = remember(tick) { pairedDevices(ctx) }
    // adapters found by scanning come first, then the paired list
    val likely = listOf("obd", "veepeak", "vlink", "elm", "vgate")
    val devices = (BleScan.found + paired).distinctBy { it.second }.sortedBy { n -> if (likely.any { n.first.contains(it, ignoreCase = true) }) 0 else 1 }
    val pages = devices.chunked(4)
    val p = page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    Text(BleScan.message ?: "Bluetooth LE adapters (Veepeak BLE): tap Scan. Classic adapters: pair in Android Bluetooth settings first, then pick here.", fontSize = 14.sp, color = if (BleScan.message != null) Warn else Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        pages.getOrNull(p)?.forEach { (name, mac, le) ->
            val sel = mac == Prefs.obdMac
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (sel) tc(0xFF12305E) else Card)
                    .clickable {
                        if (sel) { Prefs.obdMac = null; Prefs.obdName = null; Prefs.obdBle = false } else { Prefs.obdMac = mac; Prefs.obdName = name; Prefs.obdBle = le }
                        Prefs.save(); Obd.restart(); ObdService.sync(ctx)
                    }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Bluetooth, null, tint = if (sel) Accent else Dim)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(mac + if (le) "  ·  Bluetooth LE" else "", fontSize = 12.sp, color = Dim)
                }
                if (sel) Icon(Icons.Filled.Check, "Selected", tint = Accent)
            }
        }
        if (devices.isEmpty()) Text("No paired Bluetooth devices found.", fontSize = 16.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pages.size > 1) PagerBar(p, pages.size) { page = it }
        Spacer(Modifier.weight(1f))
        OutlinedButton(openBluetooth) { Text("Bluetooth settings") }
        Button({ BleScan.start(ctx) }, enabled = !BleScan.scanning) { Text(if (BleScan.scanning) "Scanning…" else "Scan") }
        OutlinedButton({ tick++ }) { Text("Refresh") }
    }
}

@Composable
private fun OfflineSection() {
    val loc = Gps.loc
    Spacer(Modifier.height(8.dp))
    Text("Offline maps  ·  save the map around you (search, routing and traffic still need a connection)", fontSize = 14.sp, color = Dim)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(25, 50, 100).forEach { mi ->
            OutlinedButton(
                {
                    loc?.let {
                        val stamp = android.text.format.DateFormat.format("MMM d", System.currentTimeMillis())
                        Offline.download(it.latitude, it.longitude, mi, "${Weather.place ?: "Area"} · $mi mi · $stamp")
                    }
                },
                enabled = loc != null && Offline.progress == null,
            ) { Text("$mi miles") }
        }
        Text(Offline.message ?: if (loc == null) "Waiting for a GPS fix" else "", fontSize = 13.sp, color = tc(0xFFD5DAE1), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Offline.progress?.let {
        LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    }
    Offline.areas.takeLast(2).forEach { a ->
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(Card).padding(start = 16.dp, top = 2.dp, bottom = 2.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.DownloadDone, null, tint = Good)
            Spacer(Modifier.width(12.dp))
            Text(a.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(String.format(Locale.US, "%.0f MB", a.bytes / 1048576.0), fontSize = 13.sp, color = Dim)
            IconButton({ Offline.delete(a) }) { Icon(Icons.Filled.Delete, "Delete", tint = Dim) }
        }
    }
    if (Offline.areas.size > 2) Text("+ ${Offline.areas.size - 2} more saved area(s)", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Toggle(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp)
            Text(sub, fontSize = 13.sp, lineHeight = 17.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(14.dp))
        Switch(value, onChange)
    }
}
/** Guided recorder for finding door / light / switch signals in the truck's modules or on its network. One fixed page. */
@Composable
private fun ColumnScope.BusPage(ctx: Context) {
    LaunchedEffect(Prefs.car) { if (!Can.active) Can.load(ctx) }
    val recording = Can.phase != Can.Phase.IDLE
    val capturing = Can.phase == Can.Phase.CAPTURING
    val canAsk = Can.sources(Cars.current).isNotEmpty()
    var sel by remember { mutableStateOf<String?>(null) }
    val tick = Can.frames // read so the live dots follow each new reading
    Text(
        if (Can.asking) "Finds where doors, lights and switches report on ${Cars.current.name} by asking its body, engine-room and climate modules for live data. Read requests only."
        else "Finds where doors, lights and switches report on ${Cars.current.name}. Listen-only: nothing is sent to the car. Ignition on, then Start.",
        fontSize = 14.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (recording) OutlinedButton({ Can.stop() }, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Stop", fontSize = 17.sp) }
        else Button({ Can.start(ctx) }, enabled = Obd.live, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Start", fontSize = 17.sp) }
        Spacer(Modifier.width(8.dp))
        Button({ Teach.show() }, enabled = !capturing && !Climate.busy && !Tires.busy, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) { Text("Teach step by step", fontSize = 17.sp, maxLines = 1) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (!recording && Climate.testNote != null) Climate.testNote!! else if (!Obd.live && !recording) "Connect the OBD adapter first (or turn on demo mode to try it)." else Can.status,
                fontSize = if (Climate.asking) 18.sp else 15.sp, lineHeight = if (Climate.asking) 22.sp else 19.sp, fontWeight = if (Climate.asking) FontWeight.SemiBold else FontWeight.Normal, color = if (capturing || Climate.asking) Warn else Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (recording) Text("$tick readings  ·  ${Can.ids} sources" + if (Can.countdown > 0) "  ·  ${Can.countdown} s" else "", fontSize = 13.sp, color = Dim)
        }
        if (Cars.current.id == "armada") {
            OutlinedButton({ Tires.probe() }, enabled = Obd.live && Obd.status != ObdStatus.DEMO && !recording && !Tires.busy && !Climate.busy, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                Text(Tires.status ?: "Tire read test", fontSize = 14.sp, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            // the three climate tests: every page read (C11), listen only (C12), vent doors (C13)
            Box {
                var menu by remember { mutableStateOf(false) }
                val free = Obd.live && Obd.status != ObdStatus.DEMO && !recording && !Climate.busy && !Tires.busy
                OutlinedButton({ menu = true }, enabled = free, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                    Text(if (Climate.busy) "Climate test running" else Climate.status ?: "Climate tests", fontSize = 14.sp, maxLines = 1)
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Read test: every page of the climate module", fontSize = 16.sp) }, { menu = false; Climate.probe() })
                    DropdownMenuItem({ Text("Listen test: nothing is sent, about 25 seconds", fontSize = 16.sp) }, { menu = false; Climate.listen() })
                    DropdownMenuItem({ Text("Vent door test: set each air direction when asked", fontSize = 16.sp) }, { menu = false; Climate.vents() })
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        if (canAsk) OutlinedButton({ Can.listenOnly = !Can.listenOnly }, enabled = !recording, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
            Text(if (Can.listenOnly) "Mode: listen only" else "Mode: ask modules", fontSize = 14.sp)
        }
    }
    // signals the app already reads from this vehicle's body computer without any recording: they are not "not tried"
    val body = Body.data
    val builtIn: Map<String, Boolean?> = if (Cars.current.id == "armada") mapOf(
        "Driver door" to body?.driverDoorOpen, "Passenger door" to body?.passengerDoorOpen, "Headlights" to body?.headlightsOn,
        "High beams" to body?.highBeamsOn, "Left signal" to body?.leftTurn, "Right signal" to body?.rightTurn,
        "Rear left door" to body?.learned?.get("Rear left door"), "Rear right door" to body?.learned?.get("Rear right door"), "Tailgate" to body?.learned?.get("Tailgate"),
        "Parking lights" to body?.learned?.get("Parking lights"), "Fog lights" to body?.learned?.get("Fog lights"), "Brake pedal" to body?.learned?.get("Brake pedal"), "Lock button" to body?.learned?.get("Lock button"), "Unlock button" to body?.learned?.get("Unlock button"),
    ) else emptyMap()
    TeachDialog(ctx, builtIn.keys)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // signals already working (read without a recording, or put on the dashboard) are left off the page
        val todo = Can.ALL.filter { BusRules.listed(it, Can.findings[it] != null, it in builtIn, it in Can.used, Can.current == it) }
        if (todo.isEmpty()) Text("Every signal on this vehicle is already read. Nothing left to record.", fontSize = 16.sp, color = Dim, modifier = Modifier.padding(top = 12.dp))
        todo.chunked(4).forEach { line ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { label ->
                    val found = Can.findings[label]
                    val mine = Can.current == label
                    val known = found == null && label in builtIn
                    val on = if (known) builtIn[label] else if (recording) found?.firstOrNull()?.let { Can.isOn(it) } else null
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                            .background(when { mine -> tc(0xFF3A2A12); sel == label -> Accent.copy(alpha = 0.28f); !found.isNullOrEmpty() || known -> tc(0xFF13291C); else -> Card })
                            .clickable(enabled = !capturing) { sel = label; if (Can.phase == Can.Phase.READY && found.isNullOrEmpty()) Can.capture(label) }
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 14.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), color = if (Can.phase == Can.Phase.READY || mine || found != null || known) Color.White else Dim)
                            if (on != null) Box(Modifier.size(11.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Good else tc(0x33FFFFFF)))
                        }
                        Text(
                            when {
                                mine -> if (label in Can.CLIMATE) "Change, wait, change back…" else if (label in Can.BUTTONS) "Hold 1 s, 3 times…" else "Work it 3 times…"
                                known -> "Already read"
                                found == null -> "Not tried"
                                found.isEmpty() -> "Nothing found"
                                else -> found.first().toString() + if (label in Can.used) "  ✓" else ""
                            },
                            fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (mine) Warn else if (!found.isNullOrEmpty() || known) Good else Dim,
                        )
                    }
                }
                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    Row(Modifier.padding(top = 4.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        val s = sel
        val found = s?.let { Can.findings[it] }
        if (s == null || found.isNullOrEmpty()) Text(
            "Everything closed and off. Tap a switch, then work it three times. Working signals are not listed.",
            fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        ) else {
            val b = found.first()
            val on = if (recording) Can.isOn(b) else null
            Text("$s: $b", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(when (on) { true -> "ON now"; false -> "off now"; null -> "" }, fontSize = 14.sp, color = if (on == true) Good else Dim, modifier = Modifier.padding(horizontal = 8.dp))
            androidx.compose.material3.TextButton({ Can.capture(s) }, enabled = Can.phase == Can.Phase.READY) { Text("Record again", fontSize = 14.sp) }
            if (found.size > 1) androidx.compose.material3.TextButton({ Can.next(s) }, enabled = !capturing) { Text("Next of ${found.size}", fontSize = 14.sp) }
            // a signal Otto can already ask the body computer for goes on the dashboard; one that was only overheard is marked right so it can be shared
            if (b.id == Body.REQUEST_ID.toInt(16) && Body.supported(Cars.current)) androidx.compose.material3.TextButton({ Can.toggleUse(s) }) { Text(if (s in Can.used) "Stop using" else "Use on dashboard", fontSize = 14.sp) }
            else if (s in Can.ACTIONS) androidx.compose.material3.TextButton({ Can.toggleUse(s) }) { Text(if (s in Can.used) "Not right after all" else "It follows the switch", fontSize = 14.sp) }
        }
        val mine = remember(Can.used, Can.findings, Prefs.car) { PackShare.mine() }
        LaunchedEffect(Can.used, Can.findings, Prefs.car) { if (!Prefs.demo) PackShare.keep(ctx) }
        var sharing by remember { mutableStateOf(false) }
        if (mine != null) OutlinedButton({ sharing = true }, enabled = !capturing, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), modifier = Modifier.padding(start = 8.dp)) { Text("Share ${PackLibrary.count(mine)} found", fontSize = 14.sp, maxLines = 1) }
        if (sharing && mine != null) ShareFoundDialog(mine) { sharing = false }
    }
}

/** Choosing the voice Otto and the directions speak with: tap to hear and keep. */
@Composable
private fun OttoVoice() {
    androidx.compose.runtime.LaunchedEffect(Unit) { Tts.applyVoice() }
    val voices = Tts.voices
    if (Gemini.enabled) {
        Toggle("Natural voice for Otto's replies", "An online voice that sounds more human. Needs a connection and adds a short pause; directions and warnings always use the built-in voice", Prefs.cloudVoice) { Prefs.cloudVoice = it; Prefs.save() }
        if (Prefs.cloudVoice) {
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                CloudVoice.VOICES.forEach { (name, style) ->
                    val on = name == Prefs.cloudVoiceName
                    OutlinedButton({ CloudVoice.choose(name) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                        Text((if (on) "✓ " else "") + style, fontSize = 14.sp, color = if (on) Good else androidx.compose.ui.graphics.Color.Unspecified, maxLines = 1)
                    }
                }
            }
            CloudVoice.status?.let { Text(it, fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
    Text(if (Gemini.enabled) "Built-in voice" else "Otto's voice", fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
    Text(
        if (voices.isEmpty()) "No English voices were found on this tablet." else "Tap one to hear it and keep it. Women's voices are listed first.",
        fontSize = 14.sp, color = Dim,
    )
    voices.take(24).chunked(4).forEach { line ->
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            line.forEach { v ->
                val on = v.name == Tts.currentName
                OutlinedButton({ Tts.choose(v) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                    Text((if (on) "✓ " else "") + Tts.label(v), fontSize = 14.sp, color = if (on) Good else androidx.compose.ui.graphics.Color.Unspecified, maxLines = 1)
                }
            }
        }
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        Text("Speed", fontSize = 16.sp)
        listOf("Slower" to 0.88f, "Normal" to 1f, "Faster" to 1.12f).forEach { (name, r) ->
            val on = Prefs.voiceRate == r
            OutlinedButton({ Tts.rate(r) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                Text((if (on) "✓ " else "") + name, fontSize = 14.sp, color = if (on) Good else androidx.compose.ui.graphics.Color.Unspecified)
            }
        }
    }
}

/** Which signals the bus recorder still lists. Tested in PagesTest.kt. */
object BusRules {
    /** Listed unless it already works: read without any recording, or recorded and put on the dashboard. The one being recorded always stays. */
    fun listed(label: String, recorded: Boolean, builtIn: Boolean, used: Boolean, recordingNow: Boolean): Boolean =
        recordingNow || !((builtIn && !recorded) || used)
}
