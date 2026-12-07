package com.cardash.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Gps.start(this)
        Obd.restart()
        ObdService.sync(this)
        if (Prefs.wake) WakeWord.setEnabled(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        Tts.init(this)
        Offline.init(this)
        Otto.init(this)
        Otto.requestMic = { permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        Otto.requestPermission = { permissions.launch(arrayOf(it)) }
        if (BuildConfig.DEBUG) intent?.getStringExtra("showcase")?.let { DemoDrive.showcase = it == "1"; Prefs.demo = it == "1"; Prefs.save() }
        intent?.getStringExtra("otto")?.let { Otto.handle(it) }
        Apps.load(this)
        Obd.ensureStarted(this)
        ObdService.sync(this)
        Gps.start(this)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) setTurnScreenOn(true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.any { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED })
            permissions.launch(wanted.toTypedArray())

        setContent {
            MaterialTheme(
                typography = Type.typography(),
                colorScheme = if (Theme.alt) darkColorScheme(
                    primary = Theme.Mint, onPrimary = Theme.Bg, background = Theme.Bg, surface = Theme.Surf,
                    onSurface = Theme.Text, onBackground = Theme.Text, surfaceVariant = Theme.Line, onSurfaceVariant = Theme.Sub,
                    outline = Theme.Faint, outlineVariant = Theme.Line, secondaryContainer = Theme.Green, onSecondaryContainer = Theme.Text,
                    surfaceContainer = Theme.Surf, surfaceContainerHigh = Theme.Surf, surfaceContainerHighest = Theme.Line, surfaceContainerLow = Theme.Surf,
                ) else darkColorScheme(
                    primary = Accent, onPrimary = Color.White, background = Color.Black, surface = Color(0xFF14181E),
                    onSurface = Color.White, onBackground = Color.White, surfaceVariant = Color(0xFF1C222B),
                )
            ) {
                // with the truck off the screen is free to time out; it stays lit whenever the link is awake
                androidx.compose.runtime.LaunchedEffect(Obd.asleep) {
                    if (Obd.asleep) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                ShownDriver()
                androidx.compose.runtime.LaunchedEffect(Unit) { Health.chime = { Chime.play(if (it >= 2) Chime.URGENT else Chime.NOTE) } }
                Root()
            }
        }
    }

    /** Lets other apps or automation hand Otto a typed request: am start ... --es otto "take me home". */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (BuildConfig.DEBUG) intent.getStringExtra("showcase")?.let { DemoDrive.showcase = it == "1"; Prefs.demo = it == "1"; Prefs.save() }
        intent.getStringExtra("otto")?.let { Otto.handle(it) }
    }

    /** A touch while the link sleeps is a hint that someone is in the truck: look for it now. */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && Obd.asleep) Power.wake()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        Media.refresh(this)
        WakeWord.resume()
        Apps.load(this)
        hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        WakeWord.pause(leavingScreen = true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun Root() {
    var overlay by Ui::overlay
    // As a home-screen replacement, Back never leaves the dashboard; it only closes overlays.
    BackHandler { overlay = Overlay.NONE }
    val corner = when (Prefs.theme) { 6 -> 6.dp; 7, 9, 10 -> 0.dp; else -> 22.dp }
    val slotInset = if (Prefs.theme == 2 || Prefs.theme == 6) 2.dp else 0.dp
    val rawMap: @Composable (Modifier) -> Unit = { m -> MapSlot(m, corner, slotInset) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var area by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // Layouts with no separate music box (Default, Tesla) keep a small map inset over the big music view.
    val inset = Prefs.theme == 7
    // Tesla (7), Trio (8) and Glass (9) have no music/map swap.
    val swappable = !Theme.alt && Prefs.theme != 7 && Prefs.theme != 8 && Prefs.theme != 9 && Prefs.theme != 10
    androidx.compose.runtime.LaunchedEffect(Prefs.theme, Prefs.look) { if (!swappable) Ui.mediaFocus = false }
    val map: @Composable (Modifier) -> Unit = { m -> if (Ui.mediaFocus && swappable) NowPlayingBig(m, inset) else rawMap(m) }

    // everything above the dock: the home screen, then the pages and pop-ups over it
    val stage: @Composable (Modifier) -> Unit = { sm ->
        Box(sm.onGloballyPositioned { origin = it.positionInWindow(); area = it.size }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalRawMap provides rawMap) { if (Prefs.look == 1) GreenLayout(rawMap) else if (Prefs.look == 2) OliveLayout(rawMap) else when (Prefs.theme) {
                2 -> FancyLayout(map)
                6 -> AeroLayout(map)
                7 -> TeslaLayout(map)
                8 -> TrioLayout()
                9 -> GlassLayout(map)
                10 -> HoloLayout(map)
                else -> Row(Modifier.fillMaxSize()) {
                    // Instruments on the driver's side, map beside them.
                    ClusterPanel(Modifier.weight(0.36f).fillMaxHeight())
                    map(Modifier.weight(0.64f).fillMaxHeight().padding(top = 8.dp, end = 8.dp).clip(RoundedCornerShape(22.dp)))
                }
            } }
            MapOverlay(origin, area)
            Arrive(overlay == Overlay.APPS) { AppsOverlay { overlay = Overlay.NONE } }
            Arrive(overlay == Overlay.VEHICLE) { VehicleOverlay { overlay = Overlay.NONE } }
            Arrive(overlay == Overlay.SETTINGS) { SettingsOverlay { overlay = Overlay.NONE } }
            Arrive(overlay == Overlay.CLIMATE) { ClimateOverlay { overlay = Overlay.NONE } }
            Arrive(overlay == Overlay.AUDIO) { AudioOverlay { overlay = Overlay.NONE } }
            MomentLayer(Modifier.align(androidx.compose.ui.Alignment.Center))
            ResumeOffer(Modifier.align(androidx.compose.ui.Alignment.Center))
            // a demo drive says so for as long as it lasts: the position on the map is made up
            if (Gps.simulated && !DemoDrive.showcase) androidx.compose.material3.Text(
                "DEMO DRIVE  ·  made-up position", color = androidx.compose.ui.graphics.Color.White, fontSize = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 104.dp)
                    .background(tc(0xE6B25E00), androidx.compose.foundation.shape.RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 6.dp),
            )
            VideoLayer()
            ClimatePopup(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            CallLayer(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            PhoneOfferLayer(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            RestoreAskLayer(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            KeyAskLayer(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            ListAskLayer(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
            KeysWelcome(Modifier.align(androidx.compose.ui.Alignment.Center))
            if (!Health.open) OttoWarning()
            if (Otto.open) OttoPanel(Modifier.align(androidx.compose.ui.Alignment.BottomStart).padding(start = 12.dp))
        }
    }
    // the Green theme keeps its dock down the left side; the others along the bottom
    if (Prefs.look == 1) Row(Modifier.fillMaxSize().background(Theme.Bg)) {
        SideDock(overlay) { overlay = it }
        stage(Modifier.weight(1f).fillMaxHeight())
    } else Column(Modifier.fillMaxSize().background(if (Theme.alt) Theme.Bg else Color.Black)) {
        stage(Modifier.weight(1f))
        Dock(overlay) { overlay = it }
    }
}
