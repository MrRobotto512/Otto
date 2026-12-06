package com.cardash.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the link to the tablet up while the app is not on screen, so the phone hears where the truck is right up to
 * the moment you walk away. Android requires a notification for this; it is there for as long as the switch is on.
 */
class LinkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Store.paired || !Store.keep) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Link to Otto", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher).setContentTitle("Otto Companion")
            .setContentText("Keeping the link to ${Store.tabletName} for where you parked").setOngoing(true).setContentIntent(open).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(1, n)
        LinkClient.hold(this, "service")
        return START_STICKY
    }

    override fun onDestroy() { LinkClient.release("service"); super.onDestroy() }

    companion object {
        private const val CHANNEL = "link"
        /** Starts or stops the background link to match the switch. Called only while the app is on screen. */
        fun sync(ctx: Context) {
            val i = Intent(ctx, LinkService::class.java)
            if (Store.paired && Store.keep) ctx.startForegroundService(i) else ctx.stopService(i)
        }
    }
}
