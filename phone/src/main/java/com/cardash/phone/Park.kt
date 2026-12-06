package com.cardash.phone

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.cardash.link.ParkRules
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * For the stop under way: a note ("level 3, row G"), one photo of the spot, and a parking meter timer that reminds
 * ten minutes before the time runs out and again when it does. All three stay on this phone and are cleared when the
 * phone is next back with Otto.
 */

/** The parking meter reminder: two alarms handed to Android, so they come whether or not the app is open. */
object Meter {
    private const val CHANNEL = "meter"

    private fun alarm(ctx: Context, end: Boolean, until: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, if (end) 2 else 1, Intent(ctx, MeterReceiver::class.java).putExtra("end", end).putExtra("until", until), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Whether Android will deliver the reminder on the minute. Where it will not, it can come several minutes late, and the screen says so. */
    fun onTime(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 || (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
    fun allowed(ctx: Context): Boolean = (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()

    fun start(ctx: Context, minutes: Int) {
        val now = System.currentTimeMillis()
        Store.saveMeter(ParkRules.meterUntil(now, minutes) ?: return, now)
        arm(ctx)
    }

    fun stop(ctx: Context) { Store.saveMeter(0, System.currentTimeMillis()); cancel(ctx) }

    fun cancel(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(alarm(ctx, false, 0)); am.cancel(alarm(ctx, true, 0))
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(7)
    }

    /** Hands Android the reminders for the timer that is running. Safe to call again: the same two alarms are replaced. */
    fun arm(ctx: Context) {
        val until = Store.meterUntil; val now = System.currentTimeMillis()
        if (until <= now) return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        fun at(t: Long, end: Boolean) {
            val pi = alarm(ctx, end, until)
            runCatching { if (onTime(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi) }
                .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi) }
        }
        ParkRules.warnAt(until, now)?.let { at(it, false) } ?: am.cancel(alarm(ctx, false, 0))
        at(until, true)
    }

    fun notify(ctx: Context, end: Boolean, until: Long) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Parking meter", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(until))
        val text = if (end) "The time you set ran out at $time." else "The time you set runs out at $time. " + ParkRules.left(until, System.currentTimeMillis()) + "."
        runCatching {
            nm.notify(7, Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_launcher).setContentTitle(if (end) "Parking meter: time is up" else "Parking meter running out")
                .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open).build())
        }
    }
}

class MeterReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val until = i.getLongExtra("until", 0)
        // a reminder for a timer that was stopped or replaced since says nothing true any more
        if (until == 0L || until != Store.meterUntil) return
        Meter.notify(ctx, i.getBooleanExtra("end", false), until)
    }
}

/** The photo, turned the way it was taken and small enough to show. Null when there is none or it cannot be read. */
private fun loadPhoto(maxSide: Int): Bitmap? = loadPhotoFile(Store.photoFile, maxSide)

/** Any photo this app keeps, turned the way it was taken and small enough to show. */
internal fun loadPhotoFile(file: java.io.File?, maxSide: Int): Bitmap? = runCatching {
    val f = file?.takeIf { it.isFile } ?: return null
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
    var sample = 1
    while (maxOf(size.outWidth, size.outHeight) / sample > maxSide * 2) sample *= 2
    val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val turn = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
    }
    if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
}.getOrNull()

@Composable
internal fun OutlineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().height(52.dp).clip(shape).background(PanelBot).border(1.dp, if (enabled) Accent.copy(alpha = 0.6f) else Line, shape).clickable(enabled = enabled, onClick = onClick), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (enabled) Ink else Faint)
    }
}

@Composable
internal fun RowScope.Chip(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.weight(1f).height(46.dp).clip(shape).background(PanelBot).border(1.dp, Line, shape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, maxLines = 1)
    }
}

@Composable
internal fun ParkExtras(act: Actions) {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); now = System.currentTimeMillis() } }

    Label("For this stop")
    Panel(pad = 18.dp) {
        // ---- note
        Tag("Note", Dim)
        var text by remember { mutableStateOf(Store.note) }
        LaunchedEffect(Store.note) { if (Store.note != text) text = Store.note }
        val box = RoundedCornerShape(14.dp)
        BasicTextField(
            text, { text = ParkRules.note(it); Store.saveNote(text, System.currentTimeMillis()) },
            Modifier.fillMaxWidth().clip(box).background(androidx.compose.ui.graphics.Color(0x66070A0E)).border(1.dp, Line, box).padding(horizontal = 14.dp, vertical = 13.dp),
            textStyle = TextStyle(fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 19.sp, color = Ink), cursorBrush = SolidColor(Accent), maxLines = 3,
            decorationBox = { inner -> Box { if (text.isEmpty()) Text("Level, row, street, which entrance…", fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 19.sp, color = Faint); inner() } },
        )

        // ---- photo
        Rule()
        Tag("Photo", Dim)
        val at = Store.photoAt
        val thumb = remember(at) { if (at == 0L) null else loadPhoto(900) }
        var big by remember { mutableStateOf(false) }
        var said by remember { mutableStateOf<String?>(null) }
        val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            said = if (ok && Store.photoTaken(System.currentTimeMillis())) null else if (ok) "The photo could not be kept." else null
        }
        fun shoot() {
            val f = Store.photoNew ?: return
            runCatching { f.delete(); camera.launch(FileProvider.getUriForFile(ctx, "com.cardash.phone.files", f)) }.onFailure { said = "No camera app opened." }
        }
        if (thumb != null) {
            Image(thumb.asImageBitmap(), "The parked spot", Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)).clickable { big = true }, contentScale = ContentScale.Crop)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("Take it again") { shoot() }
                Chip("Remove") { Store.removePhoto() }
            }
            if (big) Dialog({ big = false }) { Image(thumb.asImageBitmap(), "The parked spot", Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { big = false }, contentScale = ContentScale.FillWidth) }
        } else OutlineButton("Take a photo of the spot") { shoot() }
        said?.let { Body(it, Warn, 15) }

        // ---- meter
        Rule()
        Tag("Parking meter", Dim)
        val until = Store.meterUntil
        if (until > 0) {
            val up = until <= now
            Text(ParkRules.left(until, now), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 32.sp, color = if (up) Bad else if (until - now < ParkRules.WARN_MS) Warn else Ink)
            Body((if (up) "Ran out at " else "Runs out at ") + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(until)) + (if (up) "." else ". A reminder comes ten minutes before, and again when it does."), Dim, 15)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!up) Chip("+15 min") { Store.saveMeter(until + 15 * 60_000L, System.currentTimeMillis()); Meter.arm(ctx) }
                Chip(if (up) "Clear" else "Stop the timer") { Meter.stop(ctx) }
            }
            if (!up && !Meter.allowed(ctx)) Body("Notifications are off for Otto Companion, so no reminder will come. Only this countdown shows the time.", Warn, 15)
            else if (!up && !Meter.onTime(ctx)) {
                Body("Android may deliver the reminder several minutes late. Allowing alarms for Otto Companion makes it come on time.", Warn, 15)
                if (Build.VERSION.SDK_INT >= 31) OutlineButton("Open that setting") { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName))) } }
            }
        } else {
            Body("How long did you pay for?", Dim, 16)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ParkRules.METER_CHOICES.forEach { m -> Chip(if (m < 60) "$m m" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60}") { act.askNotify(); Meter.start(ctx, m) } }
            }
        }
    }
}
