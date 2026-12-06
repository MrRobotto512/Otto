package com.cardash.phone

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.cardash.link.DestRules
import com.cardash.link.LinkRules
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

class MainActivity : ComponentActivity() {
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val askCal = registerForActivityResult(ActivityResultContracts.RequestPermission()) { Cal.check(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        take(intent)
        setContent { App(Actions(::scan, ::keep, ::showParked, ::unpair, ::walkBack, ::askToNotify, { askCal.launch(android.Manifest.permission.READ_CALENDAR) })) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    override fun onStart() { super.onStart(); OttoWidget.refresh(this); Cal.check(this); Meter.arm(this); LeaveBy.arm(this); LinkClient.hold(this, "screen"); LinkService.sync(this) }
    override fun onStop() { super.onStop(); LinkClient.release("screen") }

    /** What arrived with the launch: something shared from another app, or (test copies only) a pairing or an address to try. */
    private fun take(i: Intent?) {
        i ?: return
        if (BuildConfig.TEST_HOOKS) {
            i.getStringExtra("host")?.let { LinkClient.manualHost = it.takeIf { h -> h.isNotBlank() } }
            i.getStringExtra("pair")?.let { pairWith(it) }
            // made-up calendar entries to look at the Send screen with; gone when the app is closed, and nothing is read from the real calendar
            if (i.hasExtra("cal")) Cal.demo = System.currentTimeMillis().let { n -> val h = 3600_000L; listOf(
                com.cardash.link.CalEvent("Dentist", "400 Oak Ave", n + h, n + 2 * h, false),
                com.cardash.link.CalEvent("Dinner with the long-named party of eight", "Blue Door Cafe, 12 Main St", n + 26 * h, n + 28 * h, false),
                com.cardash.link.CalEvent("Standup", "Zoom", n + 2 * h, n + 3 * h, false)) }
            // a made-up summary to look at the Today screen with ("clear" removes it)
            i.getStringExtra("snap64")?.let { t -> if (t == "clear") Store.clearSnap() else runCatching { String(android.util.Base64.decode(t, android.util.Base64.URL_SAFE)) }.getOrNull()?.let { Store.saveSnap(it, record = false, now = System.currentTimeMillis()) } }
            // writes the health report into this app's own folder, to look at how it is drawn
            if (i.hasExtra("report")) Store.snap?.let { s -> runCatching { java.io.File(getExternalFilesDir(null), "report-test.pdf").outputStream().use { ReportPdf.write(this, s, it) } } }
            i.getStringExtra("tab")?.let { t -> Nav.log = t == "log"; Nav.codes = t == "codes"; if (t == "log" || t == "codes") Nav.tab = Tab.TODAY }
            i.getStringExtra("tab")?.let { t -> Tab.entries.firstOrNull { it.name.equals(t, ignoreCase = true) }?.let { Nav.tab = it } }
        }
        val shared = when (i.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> i.dataString
            else -> null
        } ?: return
        setIntent(Intent(this, MainActivity::class.java)) // a share is used once, not again on rotation
        Nav.tab = Tab.SEND
        send(shared)
    }

    private fun pairWith(text: String) {
        val p = LinkRules.parsePair(text)
        if (p == null) { LinkClient.say("That code is not an Otto pairing code.", good = false); return }
        LinkClient.reset(); Store.pair(p); LinkClient.say("Paired with ${p.name}."); LinkClient.hold(this, "screen")
    }

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { it.rawValue?.let(::pairWith) }
            .addOnFailureListener { LinkClient.say("The scanner did not open. It needs Google Play services.", good = false) }
    }

    /** The switch for the background link. Turning it on asks Android for leave to show the notification that goes with it. */
    private fun keep(on: Boolean) {
        Store.saveKeep(on)
        if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        LinkService.sync(this)
    }

    /** Opens the parked spot in a maps app of the owner's choosing, leaving this app out of the list. */
    private fun showParked() {
        val p = Store.parked ?: return
        val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(Parked)"))
        val pick = Intent.createChooser(view, "Show where I parked").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(this, MainActivity::class.java)))
        runCatching { startActivity(pick) }.onFailure { LinkClient.say("No maps app is installed to show it.", good = false) }
    }

    /** Walking directions to the spot, in a maps app on this phone. The spot goes to that app only, at this tap. */
    private fun walkBack() {
        val p = Store.parked ?: return
        val walk = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q=${p.lat},${p.lon}&mode=w"))
        if (runCatching { startActivity(walk) }.isFailure) showParked()
    }

    /** Asks Android for leave to show the meter reminder, the first time a timer is started. */
    private fun askToNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun unpair() { Meter.cancel(this); LinkClient.reset(); Store.unpair(); LinkClient.note = null; LinkService.sync(this); OttoWidget.refresh(this) }

    companion object {
        /** Queues a destination from shared or typed text, and sends it now if the tablet is connected. */
        fun send(text: String) {
            if (!Store.paired) { LinkClient.say("Pair with Otto first, then share it again.", good = false); return }
            val d = DestRules.fromShare(text)
            if (d == null) { LinkClient.say("There was no address or place in that to send.", good = false); return }
            Store.enqueue(d)
            if (LinkClient.state == LinkClient.State.CONNECTED) LinkClient.say("Sending ${d.label}…") else LinkClient.say("${d.label} is saved. It goes to Otto as soon as the two are in reach.")
            LinkClient.flush()
        }
    }
}
