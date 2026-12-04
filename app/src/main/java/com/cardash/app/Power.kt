package com.cardash.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.PowerManager
import androidx.core.content.ContextCompat

/**
 * Helps the vehicle link sleep while the truck is off and wake when it comes back.
 *
 * Key off is decided by [Obd]: the engine computer stops answering and the battery voltage is not
 * at charging level. While asleep the link looks at the adapter's voltage reading on a schedule
 * (nothing is sent to the truck for that) and this object supplies the faster hints: the tablet
 * moving, its screen coming on, a touch, or a charger appearing. None of them is relied on alone.
 */
object Power {
    /** Changes whenever something suggests the truck may be on, cutting the link's wait short. */
    @Volatile var kick = 0
        private set
    @Volatile var screenOn = true
        private set

    private const val CHECK = "com.cardash.app.KEY_CHECK"
    private var app: Context? = null
    private var lock: PowerManager.WakeLock? = null

    fun wake() { hold(); kick++ }

    /** Keeps the processor up long enough for one look at the adapter. */
    private fun hold() { runCatching { lock?.acquire(25_000) } }

    fun register(ctx: Context) {
        if (app != null) return
        val a = ctx.applicationContext
        app = a
        val pm = a.getSystemService(Context.POWER_SERVICE) as PowerManager
        screenOn = pm.isInteractive
        lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cardash:keycheck").apply { setReferenceCounted(false) }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(CHECK)
        }
        ContextCompat.registerReceiver(a, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; Gps.start(a); wake() }
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; if (Obd.asleep) Gps.pause() }
                    Intent.ACTION_POWER_CONNECTED -> wake()
                    CHECK -> hold()
                }
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Wakes the tablet for the link's next scheduled look, even if Android has put it into deep sleep. */
    fun schedule(atElapsed: Long) {
        val a = app ?: return
        val pi = PendingIntent.getBroadcast(a, 0, Intent(CHECK).setPackage(a.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { (a.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsed, pi) }
    }

    /** Called by [Obd] when the link falls asleep or wakes. */
    fun sleeping(on: Boolean) {
        val a = app ?: return
        if (on) {
            if (!screenOn) Gps.pause()
            armMotion()
        } else {
            Gps.start(a)
            // key on with the screen dark: light it and put the dashboard in front
            if (!screenOn) runCatching {
                a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
    }

    private val motion = object : TriggerEventListener() {
        override fun onTrigger(e: TriggerEvent?) { wake(); if (Obd.asleep) armMotion() }
    }

    /** The low-power "the device has started moving" sensor: fires once, so it is set again each time. */
    private fun armMotion() {
        val sm = app?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { runCatching { sm.requestTriggerSensor(motion, it) } }
    }
}

/** Brings the vehicle link back after the tablet restarts, without anyone opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        Prefs.init(c.applicationContext)
        ObdService.sync(c)
    }
}
