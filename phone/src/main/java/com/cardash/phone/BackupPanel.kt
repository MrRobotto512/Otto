package com.cardash.phone

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.Backup
import com.cardash.link.BackupRules

/**
 * The copies of Otto's settings this phone holds, one per tablet, and the way to hand one back. They outlast
 * unpairing, so a tablet that was reset or replaced can have them once this phone is paired with it again.
 */
@Composable
internal fun BackupPanel() {
    val held = Store.backups
    if (held.isEmpty() && Store.guest) return
    var send by remember { mutableStateOf<Backup?>(null) }
    var forget by remember { mutableStateOf<Backup?>(null) }
    val linked = LinkClient.state == LinkClient.State.CONNECTED && !Store.guest
    Label("Otto's settings")
    Panel(pad = 16.dp) {
        if (held.isEmpty()) Body("Otto sends a copy of its settings here when the two are linked. Nothing has arrived yet.", Dim, 16)
        held.forEachIndexed { i, b ->
            if (i > 0) Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(1.dp).border(1.dp, Line))
            val mine = b.from == Store.tabletId
            Body(if (mine) "This Otto" else "An earlier Otto", Ink, 20)
            Body(BackupRules.line(b, java.time.ZoneId.systemDefault()), Accent, 16)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(14.dp)
                Box(
                    Modifier.weight(1f).height(48.dp).clip(shape).border(1.dp, if (linked) Accent else Line, shape).clickable(enabled = linked) { send = b },
                    contentAlignment = Alignment.Center,
                ) { Text("Send back to Otto", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (linked) Accent else Faint) }
                Box(Modifier.height(48.dp).clip(shape).border(1.dp, Line, shape).clickable { forget = b }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                    Text("Forget", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Dim)
                }
            }
        }
        if (held.isNotEmpty()) Column(Modifier.padding(top = 12.dp)) {
            Body(
                if (linked) "Units, voice, map and theme choices, saved places, favorites, the call list and added vehicles. No keys or pairings. Otto asks on the tablet before anything changes."
                else "Link to Otto to send a copy back. It holds settings and saved places, never keys or pairings.", Faint, 14,
            )
        }
    }
    send?.let { b ->
        AlertDialog(
            onDismissRequest = { send = null }, containerColor = PanelTop,
            title = { Text("Send these settings to ${Store.tabletName}?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = { Body(BackupRules.line(b, java.time.ZoneId.systemDefault()) + ". They replace the settings on the tablet once someone taps Restore there.", Dim, 17) },
            confirmButton = { TextButton({ send = null; LinkClient.restore(b) }) { Text("Send", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) } },
            dismissButton = { TextButton({ send = null }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
    forget?.let { b ->
        AlertDialog(
            onDismissRequest = { forget = null }, containerColor = PanelTop,
            title = { Text("Forget this copy?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = { Body("The phone deletes it. While linked, Otto sends a new copy of its settings as they are now.", Dim, 17) },
            confirmButton = { TextButton({ forget = null; Store.dropBackup(b.from) }) { Text("Forget", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Warn) } },
            dismissButton = { TextButton({ forget = null }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
}
