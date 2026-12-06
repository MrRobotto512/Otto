package com.cardash.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.SnapService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The vehicles Otto has told this phone about, to pick which one the screens show. Nothing is drawn for a single vehicle. */
@Composable
internal fun VehicleSwitch() {
    val cars = Store.cars
    if (cars.size < 2) return
    val on = Store.snap?.id
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cars.forEach { c ->
            val sel = c.id == on
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.clip(shape).background(if (sel) Accent.copy(alpha = 0.16f) else PanelBot).border(1.dp, if (sel) Accent.copy(alpha = 0.7f) else Line, shape).clickable { Store.pick(c.id) }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // the dot marks the vehicle the tablet is in
                if (c.id == Store.currentCar) { Box(Modifier.size(7.dp).clip(CircleShape).background(Good)); Spacer(Modifier.width(8.dp)) }
                Text(c.car, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (sel) Ink else Dim, maxLines = 1)
            }
        }
    }
}

/**
 * The service log for the vehicle on screen: each routine job with how much of its interval is used, and a way to
 * mark one done. The log itself lives on the tablet; a job marked here waits on this phone until Otto confirms it.
 */
@Composable
internal fun ServiceTab() {
    val s = Store.snap
    if (s == null) {
        Label("Service")
        Panel(pad = 22.dp) {
            Tag("Waiting for Otto", Dim)
            Text("No service log yet", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink)
            Body("It arrives the next time this phone links to Otto.", Dim, 17)
        }
        return
    }
    var asking by remember { mutableStateOf<SnapService?>(null) }
    var whenDone by remember { mutableStateOf<Long?>(null) }
    var costText by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    // the receipt being photographed, by file name: it has to outlast the camera app taking the screen
    var shooting by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var viewing by remember { mutableStateOf<com.cardash.link.SnapLog?>(null) }
    var photoSaid by remember { mutableStateOf<String?>(null) }
    val receiptsAt = Store.receiptsAt
    val camCtx = androidx.compose.ui.platform.LocalContext.current
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok ->
        photoSaid = if (ok && Store.receiptTaken(shooting, System.currentTimeMillis())) null else if (ok) "The photo could not be kept." else null
        shooting = ""
    }
    fun shoot(e: com.cardash.link.SnapLog) {
        val f = Store.receiptNew ?: return
        shooting = com.cardash.link.SvcRules.receiptName(s.id, e.key, e.at) ?: return
        runCatching { f.delete(); camera.launch(androidx.core.content.FileProvider.getUriForFile(camCtx, "com.cardash.phone.files", f)) }.onFailure { photoSaid = "No camera app opened." }
    }
    var dropJob by remember { mutableStateOf<SnapService?>(null) }
    var noteText by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<com.cardash.link.SnapLog?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val zone = remember { java.time.ZoneId.systemDefault() }
    val waiting = Store.svcQueue.filter { it.car == s.id }

    VehicleSwitch()
    Label(s.car)
    NoteBanner()
    Panel(pad = 16.dp) {
        s.service.forEachIndexed { i, j ->
            if (i > 0) Rule()
            val u = j.used
            val c = if (u == null) Faint else if (u >= 1.1f) Bad else if (u >= 0.9f) Warn else Accent
            val queued = waiting.any { it.key == j.key }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(j.name, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when { queued -> "Waiting for Otto"; u == null -> "Not logged yet"; u >= 1.1f -> "Overdue"; u >= 0.9f -> "Due soon"; else -> "${(u * 100).toInt()}% of its interval used" },
                            fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = if (queued) Warn else if (u != null && u >= 0.9f) c else Dim,
                        )
                    }
                    val shape = RoundedCornerShape(12.dp)
                    if (com.cardash.link.JobRules.isCustom(j.key)) Icon(Icons.Filled.Close, "Remove this job", Modifier.padding(end = 8.dp).size(30.dp).clip(RoundedCornerShape(8.dp)).clickable { dropJob = j }.padding(5.dp), tint = Faint)
                    if (queued) Icon(Icons.Filled.Schedule, "Waiting for Otto", Modifier.size(22.dp), tint = Warn)
                    else Text(
                        "MARK DONE", Modifier.clip(shape).background(Accent.copy(alpha = 0.12f)).border(1.dp, Accent.copy(alpha = 0.5f), shape).clickable { whenDone = null; costText = ""; noteText = ""; asking = j }.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.5.sp, color = Accent,
                    )
                }
                if (u != null) Bar(u, c)
            }
        }
    }

    if (!Store.guest && s.service.count { com.cardash.link.JobRules.isCustom(it.key) } < com.cardash.link.JobRules.MAX) {
        val sh = RoundedCornerShape(16.dp)
        Box(Modifier.fillMaxWidth().height(50.dp).clip(sh).border(1.dp, Line, sh).clickable { adding = true }, contentAlignment = Alignment.Center) {
            Text("Add a job of your own", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
        }
    }
    Label("History")
    Panel(pad = 16.dp) {
        com.cardash.link.SvcRules.spentLine(s.log, System.currentTimeMillis())?.let { Body(it, Accent, 16); Rule() }
        if (s.log.isEmpty()) Body("Nothing has been logged for this vehicle. Mark a job done and Otto counts its interval from that day.", Dim, 16)
        else {
            val day = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
            s.log.takeLast(12).reversed().forEachIndexed { i, e ->
                if (i > 0) Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.name, Modifier.weight(1f), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (e.cost > 0f) Body(com.cardash.link.SvcRules.money(e.cost) + "  ", Accent, 15)
                    Body(day.format(Date(e.at)), Dim, 15)
                    val has = remember(receiptsAt, e.key, e.at, s.id) { Store.receipt(s.id, e.key, e.at)?.isFile == true }
                    Icon(if (has) Icons.Filled.ReceiptLong else Icons.Filled.PhotoCamera, if (has) "Show the receipt" else "Photograph the receipt", Modifier.padding(start = 10.dp).size(30.dp).clip(RoundedCornerShape(8.dp)).clickable { if (has) viewing = e else shoot(e) }.padding(5.dp), tint = if (has) Accent else Faint)
                    Icon(Icons.Filled.Close, "Remove this entry", Modifier.padding(start = 10.dp).size(30.dp).clip(RoundedCornerShape(8.dp)).clickable { removing = e }.padding(5.dp), tint = Faint)
                }
            }
        }
    }
    photoSaid?.let { Body(it, Warn, 15) }
    Body("Intervals are counted from the distance and engine hours Otto records in this vehicle. Tap the cross beside an entry made by mistake to take it out again. The camera beside an entry keeps a photo of its receipt, on this phone only.", Faint, 14, Modifier.padding(horizontal = 4.dp))

    if (adding) {
        var name by remember { mutableStateOf("") }
        var miles by remember { mutableStateOf("") }
        var months by remember { mutableStateOf("") }
        var wrong by remember { mutableStateOf("") }
        val linked = LinkClient.state == LinkClient.State.CONNECTED
        @Composable fun field(value: String, hint: String, number: Boolean, set: (String) -> Unit) {
            val sh = RoundedCornerShape(12.dp)
            Box(Modifier.fillMaxWidth().clip(sh).border(1.dp, Line, sh).padding(horizontal = 12.dp, vertical = 12.dp)) {
                if (value.isEmpty()) Body(hint, Faint, 16)
                androidx.compose.foundation.text.BasicTextField(
                    value, { set(it); wrong = "" }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = Ink), cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (number) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                )
            }
        }
        AlertDialog(
            onDismissRequest = { adding = false }, containerColor = PanelTop,
            title = { Text("A job for the ${s.car}", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    field(name, "Name, like Cabin air filter", false) { name = it.take(40) }
                    field(miles, "Every how many miles (optional)", true) { miles = it.take(7) }
                    field(months, "Every how many months (optional)", true) { months = it.take(3) }
                    if (wrong.isNotEmpty()) Body(wrong, Warn, 15)
                    Body(if (linked) "Otto counts it by whichever comes first, starting from the day you first mark it done." else "Otto is not in reach. Link the two, then add it.", Faint, 14)
                }
            },
            confirmButton = {
                if (linked) TextButton({
                    val n = com.cardash.link.JobRules.name(name); val mi = com.cardash.link.JobRules.number(miles); val mo = com.cardash.link.JobRules.number(months)
                    val p = com.cardash.link.JobRules.problem(n, mi, mo, s.service.count { com.cardash.link.JobRules.isCustom(it.key) })
                        ?: if (s.service.any { it.name.equals(n, ignoreCase = true) }) "There is already a job with that name." else null
                    if (p != null) wrong = p else { LinkClient.addJob(s.id, n!!, mi!!, mo!!); adding = false }
                }) { Text("Add", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
    dropJob?.let { j ->
        val linked = LinkClient.state == LinkClient.State.CONNECTED
        AlertDialog(
            onDismissRequest = { dropJob = null }, containerColor = PanelTop,
            title = { Text("Remove ${j.name}?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = { Body(if (linked) "Otto stops tracking it for the ${s.car}. Its past entries leave the history shown here." else "Otto is not in reach. Link the two, then remove it.", Dim, 17) },
            confirmButton = { if (linked) TextButton({ LinkClient.removeJob(s.id, j.key); dropJob = null }) { Text("Remove", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Warn) } },
            dismissButton = { TextButton({ dropJob = null }) { Text(if (linked) "Cancel" else "OK", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
    viewing?.let { e ->
        val pic = remember(receiptsAt, e.key, e.at) { loadPhotoFile(Store.receipt(s.id, e.key, e.at), 1600) }
        if (pic == null) viewing = null
        else androidx.compose.ui.window.Dialog({ viewing = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.Image(pic.asImageBitmap(), "Receipt for ${e.name}", Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { viewing = null }, contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("Take it again") { viewing = null; shoot(e) }
                    Chip("Remove") { Store.removeReceipt(s.id, e.key, e.at); viewing = null }
                }
            }
        }
    }
    removing?.let { e ->
        val linked = LinkClient.state == LinkClient.State.CONNECTED
        AlertDialog(
            onDismissRequest = { removing = null }, containerColor = PanelTop,
            title = { Text("Remove this entry?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = { Body("${e.name}, ${SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(e.at))}. " + if (linked) "Otto takes it out of the ${s.car}'s log and counts that job from the entry before it." else "Otto is not in reach. Link the two, then remove it.", Dim, 17) },
            confirmButton = { if (linked) TextButton({ LinkClient.undoService(s.id, e.key, e.at); Store.removeReceipt(s.id, e.key, e.at); removing = null }) { Text("Remove", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Warn) } },
            dismissButton = { TextButton({ removing = null }) { Text(if (linked) "Cancel" else "OK", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
    asking?.let { j ->
        AlertDialog(
            onDismissRequest = { asking = null }, containerColor = PanelTop,
            title = { Text("${j.name}: done?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = {
                val now = System.currentTimeMillis()
                val at = whenDone ?: now
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val today = java.time.LocalDate.now(zone)
                        @Composable fun pick(text: String, on: Boolean, tap: () -> Unit) {
                            val sh = RoundedCornerShape(12.dp)
                            Text(text, Modifier.clip(sh).background(if (on) Accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent).border(1.dp, if (on) Accent else Line, sh).clickable(onClick = tap).padding(horizontal = 12.dp, vertical = 9.dp), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (on) Accent else Dim)
                        }
                        val lab = com.cardash.link.SvcRules.label(at, now, zone)
                        pick("Today", lab == "today") { whenDone = null }
                        pick("Yesterday", lab == "yesterday") { whenDone = com.cardash.link.SvcRules.at(today.minusDays(1), now, zone) }
                        pick(if (lab.startsWith("on ")) lab.removePrefix("on ") else "Another day", lab.startsWith("on ")) {
                            val d = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
                            android.app.DatePickerDialog(ctx, { _, y, m, dd -> com.cardash.link.SvcRules.at(java.time.LocalDate.of(y, m + 1, dd), System.currentTimeMillis(), zone)?.let { whenDone = it } }, d.year, d.monthValue - 1, d.dayOfMonth)
                                .apply { datePicker.maxDate = now; datePicker.minDate = now - com.cardash.link.SvcRules.MAX_DAYS * 86_400_000L }.show()
                        }
                    }
                    @Composable fun box(value: String, hint: String, number: Boolean, set: (String) -> Unit) {
                        val sh = RoundedCornerShape(12.dp)
                        Box(Modifier.fillMaxWidth().clip(sh).border(1.dp, Line, sh).padding(horizontal = 12.dp, vertical = 12.dp)) {
                            if (value.isEmpty()) Body(hint, Faint, 16)
                            androidx.compose.foundation.text.BasicTextField(
                                value, set, Modifier.fillMaxWidth(), singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = Ink), cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (number) androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Text),
                            )
                        }
                    }
                    box(costText, "Cost in dollars (optional)", true) { costText = it.take(10) }
                    if (com.cardash.link.SvcRules.cost(costText) == null) Body("That is not an amount. Use digits, like 45 or 45.50.", Warn, 14)
                    box(noteText, "Note: shop, part, receipt number (optional)", false) { noteText = it.take(com.cardash.link.SvcRules.MAX_NOTE) }
                    Body("Otto logs it for the ${s.car} as done ${com.cardash.link.SvcRules.label(at, now, zone)} and counts the next interval from then, using the drives it recorded since." + (if (LinkClient.state != LinkClient.State.CONNECTED) " Otto is not in reach, so it is sent the next time the two link." else ""), Dim, 17)
                }
            },
            confirmButton = {
                TextButton({
                    val cost = com.cardash.link.SvcRules.cost(costText) ?: return@TextButton
                    Store.markDone(s.id, j.key, j.name, whenDone ?: System.currentTimeMillis(), cost, noteText.trim()); asking = null
                    if (LinkClient.state == LinkClient.State.CONNECTED) LinkClient.say("Sending to Otto…") else LinkClient.say("${j.name} is saved. It goes to Otto as soon as the two are in reach.")
                    LinkClient.flush()
                }) { Text("Log it", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ asking = null }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
}
