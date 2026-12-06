package com.cardash.phone

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.DestRules
import com.cardash.link.LinkRules
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

private val Accent = Color(0xFF3D8BFF)
private val Dim = Color(0xFF8B94A1)
private val Card = Color(0xFF14181E)
private val Good = Color(0xFF6FE08A)
private val Warn = Color(0xFFFFB02E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        take(intent)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Color(0xFF0B0E13), surface = Card)) { Screen(::scan) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    override fun onStart() { super.onStart(); LinkClient.start(this) }
    override fun onStop() { super.onStop(); LinkClient.stop() }

    /** What arrived with the launch: something shared from another app, or (test copies only) a pairing or an address to try. */
    private fun take(i: Intent?) {
        i ?: return
        if (BuildConfig.TEST_HOOKS) {
            i.getStringExtra("host")?.let { LinkClient.manualHost = it.takeIf { h -> h.isNotBlank() } }
            i.getStringExtra("pair")?.let { pairWith(it) }
        }
        val shared = when (i.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> i.dataString
            else -> null
        } ?: return
        setIntent(Intent(this, MainActivity::class.java)) // a share is used once, not again on rotation
        send(shared)
    }

    private fun pairWith(text: String) {
        val p = LinkRules.parsePair(text)
        if (p == null) { LinkClient.note = "That code is not an Otto pairing code."; return }
        LinkClient.stop(); Store.pair(p); LinkClient.note = "Paired with ${p.name}."; LinkClient.start(this)
    }

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { it.rawValue?.let(::pairWith) }
            .addOnFailureListener { LinkClient.note = "The scanner did not open. It needs Google Play services." }
    }

    companion object {
        /** Queues a destination from shared or typed text, and sends it now if the tablet is connected. */
        fun send(text: String) {
            if (!Store.paired) { LinkClient.note = "Pair with Otto first, then share it again."; return }
            val d = DestRules.fromShare(text)
            if (d == null) { LinkClient.note = "There was no address or place in that to send."; return }
            Store.enqueue(d)
            LinkClient.note = if (LinkClient.state == LinkClient.State.CONNECTED) "Sending ${d.label}…" else "${d.label} is saved and will be sent when Otto is in reach."
            LinkClient.flush()
        }
    }
}

@Composable
private fun Screen(scan: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var unpair by remember { mutableStateOf(false) }
    val state = LinkClient.state
    Column(
        Modifier.fillMaxSize().background(Color(0xFF0B0E13)).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Otto Companion", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White)

        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(when (state) { LinkClient.State.CONNECTED -> Good; LinkClient.State.SEARCHING -> Warn; else -> Dim }))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    when (state) {
                        LinkClient.State.CONNECTED -> "Connected to ${Store.tabletName}"
                        LinkClient.State.SEARCHING -> "Looking for ${Store.tabletName}"
                        else -> "Not paired"
                    },
                    fontSize = 19.sp, color = Color.White,
                )
                Text(
                    when (state) {
                        LinkClient.State.CONNECTED -> "Encrypted, on this network only."
                        LinkClient.State.SEARCHING -> "The phone and the tablet must be on the same Wi-Fi or hotspot, with Otto open."
                        else -> "On the tablet open Settings, Phone, then scan the code it shows."
                    },
                    fontSize = 14.sp, color = Dim,
                )
            }
        }

        if (!Store.paired) {
            Button(scan, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 16.dp)) { Text("Scan the code on the tablet", fontSize = 17.sp) }
        } else {
            Text("Send a destination", fontSize = 15.sp, color = Dim)
            fun go() { if (typed.isNotBlank()) { MainActivity.send(typed); typed = "" } }
            OutlinedTextField(
                typed, { typed = it.take(200) }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Address or place") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { go() }),
            )
            Button({ go() }, Modifier.fillMaxWidth(), enabled = typed.isNotBlank(), contentPadding = PaddingValues(vertical = 16.dp)) { Text("Send to Otto", fontSize = 17.sp) }
            Text("Or use Share in Maps or any other app and pick Otto Companion.", fontSize = 14.sp, color = Dim)

            if (Store.queue.isNotEmpty()) {
                Text("Waiting to be sent", fontSize = 15.sp, color = Dim)
                Store.queue.toList().forEach { d ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(d.label, Modifier.weight(1f), fontSize = 16.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton({ Store.done(d.id) }) { Text("Remove") }
                    }
                }
            }
        }

        LinkClient.note?.let { Text(it, fontSize = 16.sp, color = Color.White) }

        if (Store.paired) {
            Spacer(Modifier.height(8.dp))
            TextButton({ unpair = true }) { Text("Unpair this phone", color = Dim) }
        }
    }
    if (unpair) AlertDialog(
        onDismissRequest = { unpair = false },
        title = { Text("Unpair from ${Store.tabletName}?") },
        text = { Text("This phone forgets the tablet and anything waiting to be sent. Remove the phone on the tablet too, under Settings, Phone.") },
        confirmButton = { TextButton({ unpair = false; LinkClient.stop(); Store.unpair(); LinkClient.note = null; LinkClient.stop() }) { Text("Unpair") } },
        dismissButton = { TextButton({ unpair = false }) { Text("Cancel") } },
    )
}
