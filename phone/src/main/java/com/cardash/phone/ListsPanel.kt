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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.Callee
import com.cardash.link.Chan
import com.cardash.link.ListRules

@Composable
private fun Field(value: String, hint: String, modifier: Modifier = Modifier, web: Boolean = false, set: (String) -> Unit) {
    val sh = RoundedCornerShape(12.dp)
    Box(modifier.clip(sh).border(1.dp, Line, sh).padding(horizontal = 12.dp, vertical = 11.dp)) {
        if (value.isEmpty()) Body(hint, Faint, 16)
        BasicTextField(
            value, set, Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = Ink), cursorBrush = SolidColor(Accent),
            keyboardOptions = if (web) KeyboardOptions(keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false) else KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )
    }
}

@Composable
private fun SmallKey(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, tap: () -> Unit) =
    Icon(icon, what, Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = tap).padding(6.dp), tint = Dim)

/**
 * Otto's video channels and call list, tidied from the phone. What is shown is the tablet's own list while linked;
 * a change is sent whole and the tablet saves it only after someone taps Save there.
 */
@Composable
internal fun ListsPanel() {
    if (Store.guest) return
    val linked = LinkClient.state == LinkClient.State.CONNECTED
    var editChannels by remember { mutableStateOf(false) }
    var editPeople by remember { mutableStateOf(false) }
    Label("Otto's lists")
    Panel(pad = 16.dp) {
        @Composable fun line(title: String, detail: String, tap: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Body(title, Ink, 20)
                Text(if (linked) detail else "Link to Otto to see", fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = if (linked) Dim else Faint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val shape = RoundedCornerShape(14.dp)
            Box(Modifier.height(44.dp).clip(shape).border(1.dp, if (linked) Accent else Line, shape).clickable(enabled = linked, onClick = tap).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text("Edit", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (linked) Accent else Faint)
            }
        }
        line("Video channels", LinkClient.channels.joinToString(", ") { it.name }.ifEmpty { "None saved" }) { editChannels = true }
        Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(1.dp).border(1.dp, Line))
        line("People Otto can call", LinkClient.people.joinToString(", ") { it.name }.ifEmpty { "Nobody yet. People are added on the tablet, from Messenger." }) { editPeople = true }
    }

    if (editChannels) {
        val list = remember { mutableStateListOf<Chan>().apply { addAll(LinkClient.channels) } }
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var wrong by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editChannels = false }, containerColor = PanelTop,
            title = { Text("Video channels", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.forEachIndexed { i, c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Body(c.name, Ink, 18, lines = 1)
                                Text(c.url.removePrefix("https://"), fontFamily = Raj, fontSize = 13.sp, color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (i > 0) SmallKey(Icons.Filled.ArrowUpward, "Move ${c.name} up") { list.add(i - 1, list.removeAt(i)) }
                            SmallKey(Icons.Filled.Close, "Remove ${c.name}") { list.removeAt(i) }
                        }
                    }
                    if (list.size < ListRules.MAX_CHANNELS) {
                        Field(name, "Name, like News", Modifier.fillMaxWidth()) { name = it.take(40); wrong = "" }
                        Field(url, "Web address of the live page", Modifier.fillMaxWidth(), web = true) { url = it.take(300); wrong = "" }
                        Text("Add to the list", Modifier.clickable {
                            val p = ListRules.channelProblem(name, url, list)
                            if (p != null) wrong = p else { list.add(Chan(ListRules.name(name)!!, ListRules.cleanUrl(url)!!)); name = ""; url = "" }
                        }.padding(vertical = 4.dp), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
                    } else Body("Otto keeps ${ListRules.MAX_CHANNELS} channels. Remove one to add another.", Faint, 14)
                    if (wrong.isNotEmpty()) Body(wrong, Warn, 15)
                    Body("\"Otto, play News\" opens the first channel with that name. Otto saves the list after someone taps Save on the tablet.", Faint, 14)
                }
            },
            confirmButton = {
                TextButton({
                    if (name.isNotBlank() || url.isNotBlank()) wrong = "Tap \"Add to the list\" first, or clear the two boxes."
                    else { LinkClient.sendChannels(list.toList()); editChannels = false }
                }) { Text("Send to Otto", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ editChannels = false }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }

    if (editPeople) {
        val list = remember { mutableStateListOf<Callee>().apply { addAll(LinkClient.people) } }
        var wrong by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editPeople = false }, containerColor = PanelTop,
            title = { Text("People Otto can call", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.isEmpty()) Body("Nobody is on the list.", Dim, 16)
                    list.forEachIndexed { i, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Field(p.name, "Name Otto says", Modifier.weight(1f)) { list[i] = p.copy(name = it.take(40)); wrong = "" }
                            if (i > 0) SmallKey(Icons.Filled.ArrowUpward, "Move up") { list.add(i - 1, list.removeAt(i)) }
                            SmallKey(Icons.Filled.Close, "Remove") { list.removeAt(i) }
                        }
                    }
                    if (wrong.isNotEmpty()) Body(wrong, Warn, 15)
                    Body("Change the name Otto listens for and says, the order, or take someone off. New people are added on the tablet, from Messenger's conversations. Otto saves the list after someone taps Save on the tablet.", Faint, 14)
                }
            },
            confirmButton = {
                TextButton({
                    val clean = list.map { it.copy(name = ListRules.name(it.name).orEmpty()) }
                    if (clean.any { it.name.isEmpty() }) wrong = "Everyone needs a name."
                    else if (clean.map { it.name.lowercase() }.toSet().size != clean.size) wrong = "Two people have the same name."
                    else { LinkClient.sendPeople(clean); editPeople = false }
                }) { Text("Send to Otto", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ editPeople = false }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
}
