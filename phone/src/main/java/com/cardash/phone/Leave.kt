package com.cardash.phone

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cardash.link.CalEvent
import com.cardash.link.Leave
import com.cardash.link.LeaveRules
import java.time.ZoneId

/*
 * Leave-by reminders for calendar entries. The owner picks how long before the start to be reminded; the alarm is
 * handed to Android so it comes whether or not the app is open. The entry's name and place are kept on this phone
 * only for the reminders that are set, and dropped once the entry has started.
 */
object LeaveBy {
    private const val CHANNEL = "leave"
    private fun code(l: Leave) = 1000 + (l.id.hashCode() and 0xFFFF)
    private fun alarm(ctx: Context, l: Leave): PendingIntent =
        PendingIntent.getBroadcast(ctx, code(l), Intent(ctx, LeaveReceiver::class.java).putExtra("id", l.id).putExtra("at", l.at), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun set(ctx: Context, e: CalEvent, lead: Int): Boolean {
        val l = LeaveRules.make(e, lead, System.currentTimeMillis()) ?: return false
        if (!Store.putLeave(l)) return false
        arm(ctx); return true
    }

    fun drop(ctx: Context, l: Leave) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarm(ctx, l))
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(code(l))
        Store.dropLeave(l.id)
    }

    /** Hands Android every reminder still ahead. Safe to call again: each alarm replaces its earlier self. */
    fun arm(ctx: Context) {
        val now = System.currentTimeMillis()
        Store.pruneLeaves(now)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        Store.leaves.filter { it.at > now }.forEach { l ->
            val pi = alarm(ctx, l)
            runCatching { if (Meter.onTime(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, l.at, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, l.at, pi) }
                .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, l.at, pi) }
        }
    }

    fun notify(ctx: Context, l: Leave) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Time to leave", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 4, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        // the button hands the place to the app the same way a share from Maps does
        val send = PendingIntent.getActivity(ctx, code(l), Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, l.where), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = LeaveRules.text(l, ZoneId.systemDefault())
        runCatching {
            nm.notify(code(l), Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_launcher).setContentTitle(LeaveRules.title(l))
                .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Send place to Otto", send).build()).build())
        }
    }
}

class LeaveReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        // a reminder that was removed or changed since says nothing true any more
        val l = Store.leaves.firstOrNull { it.id == id && it.at == i.getLongExtra("at", 0) } ?: return
        LeaveBy.notify(ctx, l)
    }
}

/** The lead times to pick from for one entry, shown under its row. */
@Composable
internal fun LeaveChoices(e: CalEvent, act: Actions, done: () -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val choices = LeaveRules.choices(e, now)
    if (choices.isEmpty()) { Body(if (e.allDay) "An all-day entry has no start time to be reminded before." else "It starts too soon for a reminder.", Dim, 15); return }
    Body("Remind me to leave this long before it starts:", Dim, 15)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { m ->
            Chip(LeaveRules.lead(m).replace(" min", " m")) {
                act.askNotify()
                if (!LeaveBy.set(ctx, e, m)) LinkClient.say("Up to ${LeaveRules.MAX} leave reminders can be set at once.", good = false)
                done()
            }
        }
    }
}

/** The reminders that are set, each with a way to remove it. */
@Composable
internal fun LeaveList() {
    val ctx = LocalContext.current
    val list = Store.leaves.toList()
    if (list.isEmpty()) return
    Label("Leave reminders")
    Panel(pad = 14.dp) {
        list.forEach { l -> PlaceRow(Icons.Filled.Notifications, Accent, LeaveRules.line(l, ZoneId.systemDefault()), null) { LeaveBy.drop(ctx, l) } }
        if (!Meter.allowed(ctx)) Body("Notifications are off for Otto Companion, so these cannot show. Turn them on in the phone's settings.", Warn, 14)
        else if (!Meter.onTime(ctx)) Body("This phone may deliver a reminder a few minutes late.", Faint, 14)
    }
}
