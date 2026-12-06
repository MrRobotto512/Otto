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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
                    if (queued) Icon(Icons.Filled.Schedule, "Waiting for Otto", Modifier.size(22.dp), tint = Warn)
                    else Text(
                        "DONE TODAY", Modifier.clip(shape).background(Accent.copy(alpha = 0.12f)).border(1.dp, Accent.copy(alpha = 0.5f), shape).clickable { asking = j }.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.5.sp, color = Accent,
                    )
                }
                if (u != null) Bar(u, c)
            }
        }
    }

    Label("History")
    Panel(pad = 16.dp) {
        if (s.log.isEmpty()) Body("Nothing has been logged for this vehicle. Mark a job done and Otto counts its interval from that day.", Dim, 16)
        else {
            val day = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
            s.log.takeLast(12).reversed().forEachIndexed { i, e ->
                if (i > 0) Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.name, Modifier.weight(1f), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Body(day.format(Date(e.at)), Dim, 15)
                }
            }
        }
    }
    Body("Intervals are counted from the distance and engine hours Otto records in this vehicle. An entry made by mistake is removed on Otto's Health page.", Faint, 14, Modifier.padding(horizontal = 4.dp))

    asking?.let { j ->
        AlertDialog(
            onDismissRequest = { asking = null }, containerColor = PanelTop,
            title = { Text("${j.name}: done today?", fontFamily = Raj, fontWeight = FontWeight.Bold, color = Ink) },
            text = { Body("Otto logs it for the ${s.car} and counts the next interval from today." + (if (LinkClient.state != LinkClient.State.CONNECTED) " Otto is not in reach, so it is sent the next time the two link." else ""), Dim, 17) },
            confirmButton = {
                TextButton({
                    Store.markDone(s.id, j.key, j.name, System.currentTimeMillis()); asking = null
                    if (LinkClient.state == LinkClient.State.CONNECTED) LinkClient.say("Sending to Otto…") else LinkClient.say("${j.name} is saved. It goes to Otto as soon as the two are in reach.")
                    LinkClient.flush()
                }) { Text("Log it", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent) }
            },
            dismissButton = { TextButton({ asking = null }) { Text("Cancel", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink) } },
        )
    }
}
