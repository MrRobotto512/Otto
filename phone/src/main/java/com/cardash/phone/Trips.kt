package com.cardash.phone

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.SnapDrive
import com.cardash.link.SnapRules
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * The trip log: every drive and fill-up Otto has told this phone about, month by month, with what the fuel cost.
 * The phone adds each summary to its own record, so this reaches back further than one summary does. Fuel use is
 * Otto's estimate from air flow, and costs use the gas price set on the tablet now: both are worded as estimates.
 */
@Composable
internal fun TripLog() {
    val s = Store.snap
    if (s == null) { Nav.log = false; return }
    val h = Store.historyOf(s)
    val now = remember { System.currentTimeMillis() }
    val ctx = LocalContext.current
    var said by remember { mutableStateOf<String?>(null) }

    Row(Modifier.clip(RoundedCornerShape(50)).clickable { Nav.log = false }.padding(end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Accent)
        Text("  TODAY", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 2.sp, color = Accent)
    }
    VehicleSwitch()
    Label("Trip log · ${s.car}")

    val month = SnapRules.total(h.drives, now - 30 * 86_400_000L, now + 1)
    Panel(glow = Accent, pad = 20.dp) {
        Tag("Last 30 days", Accent)
        if (month.drives == 0) Body("No drives recorded in the last 30 days.", Dim, 17)
        else {
            Row(Modifier.fillMaxWidth()) {
                Figure("${month.drives}", if (month.drives == 1) "drive" else "drives")
                Figure(SnapRules.dist(month.km, s.imperial).substringBeforeLast(' '), if (s.imperial) "miles" else "km")
                val eco = SnapRules.economy(month.km, month.fuelL, s.imperial)
                Figure(eco?.substringBefore(' ') ?: "–", if (eco == null) "economy" else eco.substringAfter(' ') + ", est.")
            }
            val cost = SnapRules.cost(month.fuelL, s.price)
            if (cost != null) {
                Rule()
                Row(Modifier.fillMaxWidth()) {
                    // three figures share the row: from a hundred dollars up the cents are dropped so it fits
                    Figure(if (cost >= 100) String.format(Locale.US, "$%,.0f", cost) else SnapRules.money(cost), "fuel, est.")
                    val per = SnapRules.perDist(month.km, month.fuelL, s.price, s.imperial)
                    Figure(per?.substringBefore(' ') ?: "–", if (per == null) "per ${if (s.imperial) "mile" else "km"}" else per.substringAfter(' ') + ", est.")
                    Figure(SnapRules.money(s.price!!.toDouble()), "a gallon, set")
                }
            } else Body("Set a gas price in Otto's settings on the tablet to see what the fuel cost.", Dim, 15)
        }
    }

    // months, newest first; the newest is open
    val cal = remember { Calendar.getInstance() }
    val recent = remember(h.drives, now) { h.drives.filter { it.start >= now - 30 * 86_400_000L } }
    com.cardash.link.StyleRules.total(recent)?.let { st ->
        Label("How it was driven · 30 days")
        Panel(pad = 16.dp) {
            Body(com.cardash.link.StyleRules.line(st, s.imperial), Ink, 17)
            // each named phone's own drives, for a household with a new driver
            recent.flatMap { it.who }.distinct().sorted().forEach { n ->
                com.cardash.link.StyleRules.total(recent.filter { n in it.who })?.let { Body("$n aboard: " + com.cardash.link.StyleRules.line(it, s.imperial), Dim, 15) }
            }
            Body(com.cardash.link.StyleRules.note(s.imperial), Faint, 14)
        }
    }
    val who = remember(h.drives, now) { SnapRules.byPhone(h.drives, now - 30 * 86_400_000L, now + 1) }
    if (who.isNotEmpty()) {
        Label("Phones linked on drives · 30 days")
        Panel(pad = 16.dp) {
            who.forEach { (n, count, km) -> Body("$n · $count drive${if (count == 1) "" else "s"} · ${SnapRules.dist(km, s.imperial)}", Ink, 17, lines = 1) }
            Body("A phone counts when it was linked to Otto for at least a minute of the drive. That shows who was aboard, not who was at the wheel.", Faint, 14)
        }
    }
    val months = remember(h.drives) { h.drives.groupBy { d -> cal.timeInMillis = d.start; cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH) }.toSortedMap(compareByDescending { it }) }
    var open by remember(s.id) { mutableStateOf(months.keys.firstOrNull()) }
    val title = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val day = remember { SimpleDateFormat("EEE d · h:mm a", Locale.getDefault()) }
    if (months.isEmpty()) Panel { Body("No drives yet. They appear here after Otto has recorded one and this phone has linked to it.", Dim, 17) }
    months.forEach { (key, list) ->
        val t = SnapRules.total(list, Long.MIN_VALUE, Long.MAX_VALUE)
        val isOpen = open == key
        Panel(pad = 16.dp) {
            Row(Modifier.fillMaxWidth().clickable { open = if (isOpen) null else key }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title.format(Date(list.first().start)), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink)
                    Body(listOfNotNull("${t.drives} drive${if (t.drives == 1) "" else "s"}", SnapRules.dist(t.km, s.imperial), SnapRules.economy(t.km, t.fuelL, s.imperial), SnapRules.cost(t.fuelL, s.price)?.let { "about " + SnapRules.money(it) }).joinToString(" · "), Dim, 14, lines = 1)
                }
                Text(if (isOpen) "–" else "+", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Accent)
            }
            if (isOpen) list.asReversed().forEach { d ->
                Rule()
                DriveRow(d, day.format(Date(d.start)), s.imperial, s.price)
            }
        }
    }

    if (h.fills.isNotEmpty()) {
        val fday = remember { SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()) }
        Label("Fill-ups")
        Panel(pad = 16.dp) {
            h.fills.takeLast(24).asReversed().forEachIndexed { i, f ->
                if (i > 0) Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fday.format(Date(f.at)), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                        Body(String.format(Locale.US, "about %.0f gal · tank to %.0f%%", f.gal, f.toPct), Dim, 14)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        SnapRules.fillCost(f.gal, s.price)?.let { Text("~" + SnapRules.money(it), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) }
                        f.kmPerL?.let { k -> Body(if (s.imperial) String.format(Locale.US, "%.1f mpg", k * 2.35215f) else String.format(Locale.US, "%.1f L/100 km", 100f / k), Dim, 14) }
                    }
                }
            }
            if (h.fills.size > 24) Body("${h.fills.size - 24} older fill-ups are in the export.", Faint, 14)
        }
    }

    // export: the owner picks where the file goes; nothing is sent anywhere
    val stamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var pending by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) said = if (runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(pending.toByteArray()) } }.isSuccess) "Saved." else "The file could not be saved there."
    }
    if (h.drives.isNotEmpty() || h.fills.isNotEmpty()) {
        Label("Export")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ExportButton("Drives (${h.drives.size})", h.drives.isNotEmpty()) { pending = SnapRules.drivesCsv(h.drives, s.imperial, s.price, TimeZone.getDefault()); save.launch("otto-drives-${s.id}-$stamp.csv") }
            ExportButton("Fill-ups (${h.fills.size})", h.fills.isNotEmpty()) { pending = SnapRules.fillsCsv(h.fills, s.imperial, TimeZone.getDefault()); save.launch("otto-fillups-${s.id}-$stamp.csv") }
        }
        said?.let { Body(it, if (it == "Saved.") Good else Warn, 15) }
    }

    val first = h.drives.firstOrNull()?.start
    Body(
        (if (first != null) "This record starts ${SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(first))} and is kept on this phone only. " else "") +
            "Fuel use is estimated from air flow. Costs use the gas price set on the tablet now, not what was paid on the day. Fill-ups are read from the gauge, so gallons are approximate.",
        Faint, 14, Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun DriveRow(d: SnapDrive, time: String, imperial: Boolean, price: Float?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(time, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1)
            Body(SnapRules.duration(d.runS.toLong()) + (if (d.idleS >= 60) " · ${SnapRules.duration(d.idleS.toLong())} standing" else ""), Dim, 14)
            if (d.who.isNotEmpty()) Body("Linked: " + d.who.joinToString(", "), Accent, 14, lines = 1)
            d.style?.takeIf { d.km >= 0.1 }?.let { Body(com.cardash.link.StyleRules.line(it, imperial), if (it.hardStops + it.hardStarts > 0 || it.fastS >= 30) Warn else Dim, 14) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (d.km < 0.1) "Not driven" else SnapRules.dist(d.km, imperial), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (d.km < 0.1) Dim else Ink)
            Body(listOfNotNull(SnapRules.economy(d.km, d.fuelL, imperial), SnapRules.cost(d.fuelL, price)?.let { "~" + SnapRules.money(it) }).joinToString(" · "), Dim, 14)
        }
    }
}

@Composable
private fun RowScope.ExportButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.weight(1f).height(52.dp).clip(shape).background(PanelBot).border(1.dp, if (enabled) Accent.copy(alpha = 0.6f) else Line, shape).clickable(enabled = enabled, onClick = onClick), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (enabled) Ink else Faint)
    }
}
