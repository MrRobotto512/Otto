package com.cardash.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.CalEvent
import com.cardash.link.CalRules
import com.cardash.link.TripRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

/*
 * Places from the phone's calendar. The calendar is read here, when the Send tab is open, and nothing from it is kept
 * or sent anywhere: only the place of an entry the owner taps goes to Otto, the same as if it had been typed.
 */
internal object Cal {
    var granted by mutableStateOf(false)
    var events by mutableStateOf<List<CalEvent>>(emptyList())
    /** Goes up each time the app comes to the front, so the list is read afresh. */
    var tick by mutableIntStateOf(0)
    /** Made-up entries for looking at the screen in a test copy. Never set otherwise. */
    var demo by mutableStateOf<List<CalEvent>?>(null)

    fun check(ctx: Context) { granted = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED; tick++ }

    suspend fun load(ctx: Context) {
        val now = System.currentTimeMillis()
        demo?.let { events = CalRules.upcoming(it, now, ZoneId.systemDefault()); return }
        if (!granted) { events = emptyList(); return }
        val read = withContext(Dispatchers.IO) {
            runCatching {
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now - 24L * 3600 * 1000); ContentUris.appendId(it, now + CalRules.AHEAD_MS) }.build()
                val cols = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)
                val out = ArrayList<CalEvent>()
                ctx.contentResolver.query(uri, cols, "${CalendarContract.Instances.VISIBLE} = 1", null, null)?.use { c ->
                    while (c.moveToNext() && out.size < 500) {
                        val where = c.getString(1) ?: continue
                        if (where.isBlank()) continue
                        out.add(CalEvent(c.getString(0).orEmpty().ifBlank { "Event" }, where, c.getLong(2), c.getLong(3), c.getInt(4) != 0))
                    }
                }
                out
            }.getOrNull()
        }
        if (read == null) { events = emptyList(); return }
        // a reminder whose entry was moved or removed in the calendar would come at the wrong time: it is dropped
        val still = read.map { com.cardash.link.LeaveRules.id(it) }.toSet()
        Store.leaves.toList().filter { it.id !in still }.forEach { LeaveBy.drop(ctx, it) }
        events = CalRules.upcoming(read, now, ZoneId.systemDefault())
    }
}

@Composable
internal fun CalendarPanel(act: Actions) {
    val ctx = LocalContext.current
    LaunchedEffect(Cal.granted, Cal.tick, Cal.demo) { Cal.load(ctx) }
    if (!Cal.granted && Cal.demo == null) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { act.askCalendar() }.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Event, null, Modifier.size(16.dp), tint = Accent)
            Spacer(Modifier.width(8.dp))
            Body("Show places from your calendar. It is read on this phone only.", Dim, 15)
        }
        LeaveList()
        return
    }
    val list = Cal.events
    if (list.isEmpty()) { LeaveList(); return }
    var asking by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    Label("From your calendar")
    Panel(pad = 14.dp) {
        list.forEachIndexed { i, e ->
            if (i > 0) Rule()
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { MainActivity.send(e.where) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Event, null, Modifier.size(22.dp), tint = Accent)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(CalRules.whenText(e, now, ZoneId.systemDefault()), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Accent, maxLines = 1)
                    Text(e.where.trim().replace('\n', ' '), fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                StepKey("+", true) {
                    val d = CalRules.dest(e)
                    if (d != null && !Store.planAdd(d)) LinkClient.say("A trip holds up to ${TripRules.MAX} stops.", good = false)
                }
                Spacer(Modifier.width(6.dp))
                val id = com.cardash.link.LeaveRules.id(e)
                val set = Store.leaves.any { it.id == id }
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(PanelBot).border(1.dp, if (set || asking == id) Accent.copy(alpha = 0.6f) else Line, RoundedCornerShape(10.dp)).clickable { asking = if (asking == id) null else id }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Notifications, "Remind me to leave", Modifier.size(20.dp), tint = if (set) Accent else Ink)
                }
            }
            if (asking == com.cardash.link.LeaveRules.id(e)) LeaveChoices(e, act) { asking = null }
        }
        Body("Tap one to send its place to Otto, + to add it to a trip, or the bell for a reminder to leave.", Faint, 14)
    }
    LeaveList()
}
