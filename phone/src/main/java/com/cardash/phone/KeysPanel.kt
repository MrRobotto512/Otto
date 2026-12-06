package com.cardash.phone

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.KeySetup

/**
 * Otto's service keys, set from the phone: how each stands on the tablet, and a box to paste a new one into. The key
 * is sent once and not kept here; the tablet stores it only after someone taps Save there.
 */
@Composable
internal fun KeysPanel() {
    if (Store.guest) return
    val ctx = LocalContext.current
    val linked = LinkClient.state == LinkClient.State.CONNECTED
    val states = LinkClient.keys
    var editing by remember { mutableStateOf<KeySetup.Kind?>(null) }
    Label("Otto's services")
    Panel(pad = 16.dp) {
        KeySetup.KINDS.forEachIndexed { i, kind ->
            if (i > 0) Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(1.dp).border(1.dp, Line))
            val s = states.firstOrNull { it.kind == kind.id }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Body(kind.label, Ink, 20)
                    Body(if (linked) KeySetup.line(s) else "Link to Otto to see", if (!linked || s == null) Faint else if (s.set && s.ok == true) Good else if (s.set && s.ok == null) Dim else Warn, 15)
                }
                val shape = RoundedCornerShape(14.dp)
                Box(Modifier.height(44.dp).clip(shape).border(1.dp, if (linked) Accent else Line, shape).clickable(enabled = linked) { editing = kind }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(if (s?.set == true) "Change" else "Set key", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (linked) Accent else Faint)
                }
            }
            Body(kind.powers, Faint, 14)
        }
    }
    editing?.let { kind ->
        var typed by remember(kind) { mutableStateOf("") }
        var wrong by remember(kind) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = null }, containerColor = PanelTop,
            title = { Text("${kind.label} key", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Body(kind.how, Dim, 16)
                    Text("Open ${Uri.parse(kind.site).host}", Modifier.clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(kind.site))) } }, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
                    val shape = RoundedCornerShape(12.dp)
                    Box(Modifier.fillMaxWidth().clip(shape).border(1.dp, Line, shape).padding(horizontal = 12.dp, vertical = 14.dp)) {
                        if (typed.isEmpty()) Body("Paste the key here", Faint, 17)
                        BasicTextField(
                            typed, { typed = it.take(400); wrong = "" }, Modifier.fillMaxWidth(), singleLine = true,
                            textStyle = TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = Ink), cursorBrush = SolidColor(Accent),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                        )
                    }
                    if (wrong.isNotEmpty()) Body(wrong, Warn, 15)
                    Body("Sent once over the encrypted link and not kept on this phone. Otto stores it after someone taps Save on the tablet.", Faint, 14)
                }
            },
            confirmButton = {
                TextButton({
                    val p = KeySetup.problem(KeySetup.clean(typed))
                    if (p != null) wrong = "${kind.label}: $p" else { LinkClient.sendKey(kind.id, typed); typed = ""; editing = null }
                }) { Text("Send to Otto", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
}
