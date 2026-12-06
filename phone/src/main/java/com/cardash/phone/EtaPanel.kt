package com.cardash.phone

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.EtaRules
import kotlinx.coroutines.delay
import java.time.ZoneId

/*
 * Sharing an arrival time. While Otto is guiding along a route and this phone is linked, the arrival estimate shows
 * here with two buttons that hand a sentence to whatever app is picked. Nothing is sent without that, and where the
 * truck is never goes with it.
 */
@Composable
internal fun EtaPanel() {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    val r = LinkClient.route?.takeIf { LinkClient.state == LinkClient.State.CONNECTED && EtaRules.current(it, now) } ?: return
    val zone = ZoneId.systemDefault()
    fun share(withPlace: Boolean) {
        val t = System.currentTimeMillis()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, EtaRules.text(r, t, zone, withPlace))
        runCatching { ctx.startActivity(Intent.createChooser(send, "Share arrival time")) }
    }
    Label("On the way")
    Panel(pad = 16.dp) {
        Text(r.dest, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(EtaRules.line(r, now, zone), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent, maxLines = 1)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Share time", Modifier.weight(1f)) { share(false) }
            OutlineButton("Time and place", Modifier.weight(1f)) { share(true) }
        }
        Body("Otto's navigation estimate. You pick who gets it; nothing is sent by itself.", Faint, 14)
    }
}
