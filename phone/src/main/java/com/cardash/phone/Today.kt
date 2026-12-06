package com.cardash.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.Snap
import com.cardash.link.SnapRules
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val Bad = Color(0xFFFF5A5A)

/**
 * What Otto last knew about the truck, shown wherever the phone is. Everything here came from the tablet in one
 * summary; the phone works nothing out beyond adding up drives, and a figure Otto did not have shows as a dash.
 */
@Composable
internal fun TodayTab() {
    RemotePanel()
    EtaPanel()
    if (Store.guest) {
        Label("Guest")
        Panel(pad = 22.dp) {
            Tag("Guest of this Otto", Accent)
            Text("Paired " + com.cardash.link.GuestRules.until(Store.guestUntil, java.time.ZoneId.systemDefault()), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Ink)
            Body("You can send places and trips from the Send tab and work the music here while you are linked. The vehicle's details stay with its owner.", Dim, 17)
        }
        return
    }
    val s = Store.snap
    if (s == null) {
        Label("Today")
        Panel(pad = 22.dp) {
            Tag("Waiting for Otto", Dim)
            Text("No summary yet", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink)
            Body("Otto sends one each time this phone links to it. After that it stays here, so you can check the truck from anywhere.", Dim, 17)
        }
        return
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val linked = LinkClient.state == LinkClient.State.CONNECTED
    val worst = SnapRules.worst(s)
    val tint = when { worst == 2 -> Bad; worst == 1 -> Warn; worst == 0 -> Accent; (s.codes ?: 0) > 0 -> Warn; s.codes == null && s.drives.isEmpty() -> Dim; else -> Good }

    VehicleSwitch()
    Label(s.car)
    Panel(glow = tint, pad = 20.dp) {
        Tag(if (linked) "Live from Otto" else "As of " + SnapRules.age(Store.snapAt, now), if (linked) Good else Dim)
        Text(SnapRules.headline(s), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp, color = Ink)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Fuel", s.fuelPct?.let { "${it.toInt()}%" }, s.rangeKm?.let { "~" + SnapRules.dist(it, s.imperial).replace(Regex("\\.\\d"), "") }, s.fuelAt, now, bar = s.fuelPct?.let { it / 100f }, barTint = if ((s.fuelPct ?: 100f) < 15f) Warn else Accent)
            Stat("Battery", s.restV?.let { String.format(Locale.US, "%.1f V", it) }, "engine off", s.restAt, now)
            Stat("Codes", s.codes?.let { if (it == 0) "None" else "$it" }, "stored", s.codesAt, now, valueTint = if ((s.codes ?: 0) > 0) Warn else Ink)
        }
    }

    if (s.notes.isNotEmpty()) {
        Label("Otto noticed")
        Panel(pad = 16.dp) {
            s.notes.forEachIndexed { i, n ->
                if (i > 0) Rule()
                Row {
                    Box(Modifier.padding(top = 7.dp).size(9.dp).clip(CircleShape).background(listOf(Accent, Warn, Bad)[n.level]))
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(n.title, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp, color = Ink)
                        if (n.detail.isNotEmpty()) Body(n.detail, Dim, 15)
                    }
                }
            }
        }
    }

    if (s.faultsAt > 0 || (s.codes ?: 0) > 0) OpenRow("Trouble codes explained", SnapRules.codesLine(s)) { Nav.codes = true }

    val week = SnapRules.total(s.drives, now - SnapRules.WEEK_MS, now + 1)
    val before = SnapRules.total(s.drives, now - 2 * SnapRules.WEEK_MS, now - SnapRules.WEEK_MS)
    Label("Last 7 days")
    Panel {
        if (week.drives == 0) Body("No drives recorded in the last seven days.", Dim, 17)
        else {
            Row(Modifier.fillMaxWidth()) {
                Figure("${week.drives}", if (week.drives == 1) "drive" else "drives")
                Figure(SnapRules.dist(week.km, s.imperial).substringBeforeLast(' '), if (s.imperial) "miles" else "km")
                val eco = SnapRules.economy(week.km, week.fuelL, s.imperial)
                Figure(eco?.substringBefore(' ') ?: "–", if (eco == null) "economy" else eco.substringAfter(' ') + ", est.")
            }
            Body("Engine on for ${SnapRules.duration(week.runS)}, ${SnapRules.duration(week.idleS)} of it standing still.", Dim, 15)
        }
        if (before.drives > 0) Body("The seven days before: ${before.drives} drive${if (before.drives == 1) "" else "s"}, ${SnapRules.dist(before.km, s.imperial)}.", Faint, 15)
    }

    if (s.drives.isNotEmpty()) {
        val day = remember { SimpleDateFormat("EEE d MMM · h:mm a", Locale.getDefault()) }
        Label("Recent drives")
        Panel(pad = 16.dp) {
            s.drives.takeLast(8).reversed().forEachIndexed { i, d ->
                if (i > 0) Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(day.format(Date(d.start)), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1)
                        Body(SnapRules.duration(d.runS.toLong()) + (if (d.idleS >= 60) " · ${SnapRules.duration(d.idleS.toLong())} standing" else ""), Dim, 14)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (d.km < 0.1) "Not driven" else SnapRules.dist(d.km, s.imperial), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (d.km < 0.1) Dim else Ink)
                        SnapRules.economy(d.km, d.fuelL, s.imperial)?.let { Body(it, Dim, 14) }
                    }
                }
            }
        }
    }

    if (s.drives.isNotEmpty() || s.fills.isNotEmpty() || Store.historyOf(s).drives.isNotEmpty()) OpenRow("Trip log, fuel and costs", "Every drive Otto has told this phone about, with export") { Nav.log = true }

    if (s.fills.isNotEmpty()) {
        val day = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
        Label("Fill-ups")
        Panel(pad = 16.dp) {
            s.fills.takeLast(4).reversed().forEachIndexed { i, f ->
                if (i > 0) Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(day.format(Date(f.at)), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                        Body(String.format(Locale.US, "about %.0f gal · tank to %.0f%%", f.gal, f.toPct), Dim, 14)
                    }
                    f.kmPerL?.let { k -> Body(if (s.imperial) String.format(Locale.US, "%.1f mpg", k * 2.35215f) else String.format(Locale.US, "%.1f L/100 km", 100f / k), Dim, 15) }
                }
            }
        }
    }

    // one printable page or two of everything above, for a mechanic, a buyer or the glovebox
    ReportButton(s)

    Body(
        "Otto has counted ${SnapRules.dist(s.km, s.imperial)} and ${if (s.engineH < 10f) String.format(Locale.US, "%.1f", s.engineH) else s.engineH.toInt().toString()} engine hours in this truck. Fuel use is estimated from air flow; fill-ups are read from the gauge.",
        Faint, 14, Modifier.padding(horizontal = 4.dp),
    )
}

/** One of the three figures at the top: a name, the value, what it means, and how old the reading is. A dash when Otto has none. */
@Composable
private fun RowScope.Stat(name: String, value: String?, sub: String?, at: Long, now: Long, bar: Float? = null, barTint: Color = Accent, valueTint: Color = Ink) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.weight(1f).fillMaxHeight().clip(shape).background(Color(0x66070A0E)).border(1.dp, Line, shape).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name.uppercase(), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 2.sp, color = Dim)
        Text(value ?: "–", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = if (value == null) Faint else valueTint, maxLines = 1)
        if (value == null) Body("not read yet", Faint, 13)
        else {
            if (bar != null) { Bar(bar, barTint); Spacer(Modifier.height(2.dp)) }
            if (sub != null) Body(sub, Dim, 13, lines = 1)
            Body(SnapRules.age(at, now), Faint, 13, lines = 1)
        }
    }
}

/** A row that opens another screen. */
@Composable
internal fun OpenRow(title: String, sub: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(Accent.copy(alpha = 0.10f)).border(1.dp, Accent.copy(alpha = 0.55f), shape).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink, maxLines = 1)
            Body(sub, Dim, 14, lines = 1)
        }
        Text("›", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Accent)
    }
}

@Composable
internal fun RowScope.Figure(value: String, unit: String) {
    Column(Modifier.weight(1f)) {
        Text(value, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Ink, maxLines = 1)
        Text(unit.uppercase(), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.5.sp, color = Dim, maxLines = 1)
    }
}

@Composable
internal fun Bar(part: Float, tint: Color) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Line)) {
        Box(Modifier.fillMaxWidth(part.coerceIn(0.02f, 1f)).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Brush.horizontalGradient(listOf(tint.copy(alpha = 0.7f), tint))))
    }
}

@Composable
internal fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Line.copy(alpha = 0.6f)))
