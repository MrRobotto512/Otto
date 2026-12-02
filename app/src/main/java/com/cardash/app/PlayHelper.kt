package com.cardash.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Presses "Play" in YouTube Music after Otto has opened it on a song search, so asking for a song is hands-free.
 *
 * YouTube Music will not start playback for another app, so the only way to finish the job without a touch is
 * to press its own button. The service is limited (res/xml/play_helper.xml) to YouTube Music's windows, and it
 * only acts during the few seconds after Otto asks: the rest of the time it does nothing.
 */
class PlayHelper : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /**
     * The search results arrive a moment after the screen opens and YouTube Music does not announce them,
     * so look for the button a few times a second until it is there or the time is up.
     */
    private fun look() {
        if (SystemClock.elapsedRealtime() > armedUntil) return
        if (!press()) main.postDelayed({ look() }, 400)
    }

    private fun press(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName != YTM) return false
        // The top search result card has a button described as "Play <title>". The mini-player's button
        // ("Play video") would resume the previous track, so it is never the one pressed.
        val bounds = Rect()
        val found = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            val d = n.contentDescription?.toString()?.trim().orEmpty()
            if (n.isClickable && d.startsWith("Play ") && d != "Play video" && n.viewIdResourceName?.contains("mini_player") != true) found.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        val hit = found.minByOrNull { it.getBoundsInScreen(bounds); bounds.top } ?: return false
        if (!hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return false
        armedUntil = 0
        return true
    }

    companion object {
        const val YTM = "com.google.android.apps.youtube.music"
        @Volatile private var armedUntil = 0L
        @Volatile private var instance: PlayHelper? = null

        /** Allow one press of Play during the next [ms]. */
        fun arm(ms: Long = 15000) {
            armedUntil = SystemClock.elapsedRealtime() + ms
            instance?.let { s -> s.main.postDelayed({ s.look() }, 800) }
        }

        /** True when the user has switched the helper on in Android's Accessibility settings. */
        fun enabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, PlayHelper::class.java)
            return on.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
