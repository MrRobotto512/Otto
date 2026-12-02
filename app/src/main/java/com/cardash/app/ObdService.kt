package com.cardash.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the OBD link (the polling loop in [Obd]) alive while another app,
 * such as a music player or a different navigation app, is in front. It runs whenever a real
 * adapter is selected and shows the link state in an ongoing notification.
 */
class ObdService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Vehicle link", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows that CarDash is connected to the OBD adapter"
                setShowBadge(false)
            }
        )
        try {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTE_ID, build(Obd.statusText), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(NOTE_ID, build(Obd.statusText))
        } catch (e: Exception) {
            // e.g. Bluetooth permission not granted yet; the activity starts us again once it is.
            stopSelf(); return
        }
        Prefs.init(this)
        Obd.ensureStarted(this)
        scope.launch {
            snapshotFlow { Obd.statusText }.distinctUntilChanged().collect { nm.notify(NOTE_ID, build(it)) }
        }
    }

    // If Android kills the process, bring the link back without the user opening the app.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(status: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("CarDash vehicle link")
            .setContentText("${Prefs.obdName ?: "OBD adapter"}: $status")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "obd_link"
        private const val NOTE_ID = 41

        /** Runs the service exactly when a real adapter is selected; stops it otherwise. */
        fun sync(ctx: Context) {
            val app = ctx.applicationContext
            val btOk = Build.VERSION.SDK_INT < 31 ||
                app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val want = Prefs.obdMac != null && !Prefs.demo && btOk
            val intent = Intent(app, ObdService::class.java)
            if (want) runCatching { app.startForegroundService(intent) } else app.stopService(intent)
        }
    }
}
