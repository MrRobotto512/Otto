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
 * to press its own button. It also presses OK on the error box the old Pandora build shows at start-up.
 * For a Messenger call Otto was asked to place, it presses Messenger's "Video call" button (see Calls.kt).
 * The service is limited (res/xml/play_helper.xml) to YouTube Music's, Pandora's and Messenger's windows.
 */
class PlayHelper : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Pandora (this old build) opens with a "we've encountered an error" box that only needs OK pressed.
        // A dialog appearing is a window-state change, so that is the only moment worth looking.
        if (event?.packageName == MESSENGER) { if (SystemClock.elapsedRealtime() < callUntil) pressVideoCall(); return }
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.packageName != PANDORA) return
        dismissPandoraError()
        main.postDelayed({ dismissPandoraError() }, 600)
    }

    private fun dismissPandoraError() {
        val root = rootInActiveWindow ?: return
        if (root.packageName != PANDORA) return
        var isError = false
        var ok: AccessibilityNodeInfo? = null
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30) return
            val t = n.text?.toString()?.trim().orEmpty()
            if (t.contains("encountered an error", ignoreCase = true)) isError = true
            if (t.equals("OK", ignoreCase = true) && ok == null) ok = n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        if (!isError) return
        var b = ok
        while (b != null && !b.isClickable) b = b.parent
        val pressed = b?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        android.util.Log.i("PlayHelper", "Pandora error box: OK pressed=$pressed")
    }
    override fun onInterrupt() {}

    /** Whether Pandora is the app in front, as far as this helper can see. */
    private fun pandoraInFront() = rootInActiveWindow?.packageName == PANDORA

    /**
     * Whether Pandora's "download this track?" box is up: a small window of Pandora's that mentions downloading.
     * (Its full player screen is a far bigger window, so a "Download" button there is not taken for the box.)
     */
    private fun promptShowing(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName != PANDORA) return false
        var nodes = 0
        var mentions = false
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30 || nodes > 60) return
            nodes++
            if (n.text?.contains("download", ignoreCase = true) == true || n.contentDescription?.contains("download", ignoreCase = true) == true) mentions = true
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        lastLook = "$nodes parts, download ${if (mentions) "mentioned" else "not mentioned"}"
        return mentions && nodes <= 40
    }
    private var lastLook = ""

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

    /**
     * Presses Messenger's own "Video call" button in the conversation Otto has just opened, once, and only inside the
     * few seconds after Otto opened it for a call. Nothing else in Messenger is read or touched.
     */
    private fun pressVideoCall(): Boolean {
        if (SystemClock.elapsedRealtime() > callUntil) return false
        val root = rootInActiveWindow ?: return false
        if (root.packageName != MESSENGER) return false
        var hit: AccessibilityNodeInfo? = null
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || hit != null) return
            if (n.isClickable && n.contentDescription?.toString()?.trim().equals("Video call", ignoreCase = true)) { hit = n; return }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        if (hit?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) return false
        callUntil = 0
        android.util.Log.i("PlayHelper", "Messenger: video call pressed")
        callDone?.invoke(true); callDone = null
        val from = SystemClock.elapsedRealtime()
        main.postDelayed({ shrinkCall(from) }, 1200)
        return true
    }

    /**
     * Messenger shows a call full screen. Once its call screen is up (it has a button to end the call), go to the
     * home screen, which is Otto: Messenger then keeps the call in its own small floating window over whatever Otto
     * is showing. If no call screen appears within eight seconds, Messenger is left in front so the driver can see why.
     */
    private fun shrinkCall(from: Long) {
        val waited = SystemClock.elapsedRealtime() - from
        if (waited > 8000) { android.util.Log.i("PlayHelper", "Messenger: no call screen seen, left in front"); CallCover.hide(); return }
        val root = rootInActiveWindow
        var ending = false
        val seen = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            val d = n.contentDescription?.toString()?.trim().orEmpty()
            if (n.isClickable && d.isNotEmpty() && d.length < 30) { seen += d; if (CallRules.endsCall(d)) ending = true }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        if (root?.packageName == MESSENGER) walk(root, 0)
        if (!ending) { main.postDelayed({ shrinkCall(from) }, 400); return }
        android.util.Log.i("PlayHelper", "Messenger: call screen up after $waited ms (buttons: ${seen.distinct().take(12).joinToString("; ")}), going home")
        main.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME); CallCover.hideSoon(1100); main.postDelayed({ growCall(0) }, 1700) }, 500)
    }

    /**
     * Messenger's call window opens small. This spreads two fingers on it, the same pinch a person would make, so it
     * grows to the largest size Android allows. It is the only gesture the helper ever makes, and it is made once,
     * on the call window, right after a call Otto placed.
     */
    private fun growCall(tries: Int) {
        val pip = runCatching { windows.firstOrNull { it.isInPictureInPictureMode } }.getOrNull()
        if (pip == null) { if (tries < 10) main.postDelayed({ growCall(tries + 1) }, 300) else android.util.Log.i("PlayHelper", "Messenger: no call window found to enlarge"); return }
        val r = Rect(); pip.getBoundsInScreen(r)
        val screen = (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).currentWindowMetrics.bounds
        val p = CallRules.pinch(r.left, r.top, r.right, r.bottom, screen.width(), screen.height())
        fun stroke(x0: Float, y0: Float, x1: Float, y1: Float) =
            android.accessibilityservice.GestureDescription.StrokeDescription(android.graphics.Path().apply { moveTo(x0, y0); lineTo(x1, y1) }, 0, 500)
        val g = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke(p[0], p[1], p[2], p[3])).addStroke(stroke(p[4], p[5], p[6], p[7])).build()
        val sent = runCatching { dispatchGesture(g, null, null) }.getOrDefault(false)
        android.util.Log.i("PlayHelper", "Messenger: call window ${r.width()}x${r.height()}, enlarge gesture sent=$sent")
    }
    private fun lookForCall() {
        if (callUntil == 0L) return
        if (SystemClock.elapsedRealtime() > callUntil) { callUntil = 0; callDone?.invoke(false); callDone = null; CallCover.hide(); return }
        if (!pressVideoCall()) main.postDelayed({ lookForCall() }, 400)
    }

    companion object {
        const val MESSENGER = "com.facebook.orca"
        @Volatile private var callUntil = 0L
        @Volatile private var callDone: ((Boolean) -> Unit)? = null

        /** Whether the helper is switched on in Android's accessibility settings. */
        fun on() = instance != null

        /**
         * Messenger has just been opened on a conversation for a call: press its "Video call" button when it appears,
         * within [ms]. [done] hears whether it was pressed. Returns false at once when the helper is not switched on.
         */
        fun videoCall(ms: Long = 12000, done: (Boolean) -> Unit): Boolean {
            val s = instance ?: return false
            callDone = done
            callUntil = SystemClock.elapsedRealtime() + ms
            s.main.postDelayed({ s.lookForCall() }, 700)
            return true
        }

        const val YTM = "com.google.android.apps.youtube.music"
        const val PANDORA = "com.pandora.android"
        @Volatile private var armedUntil = 0L
        @Volatile private var instance: PlayHelper? = null

        /** Allow one press of Play during the next [ms]. */
        fun arm(ms: Long = 15000) {
            armedUntil = SystemClock.elapsedRealtime() + ms
            instance?.let { s -> s.main.postDelayed({ s.look() }, 800) }
        }

        /**
         * A thumbs up has just been sent to Pandora, which answers with a "download this track?" box on its own
         * screen. Calls [done] once that box has been answered. If no box is seen within 12 seconds, or one is left
         * unanswered for a minute and a half, [done] is called anyway. If the driver has meanwhile gone to another
         * app, nothing is done. Without the helper switched on there is only the old fixed wait.
         */
        fun afterPandoraPrompt(done: () -> Unit) {
            val s = instance
            if (s == null) { Handler(Looper.getMainLooper()).postDelayed(done, 6000); return }
            val start = SystemClock.elapsedRealtime()
            var seen = false
            var gone = 0
            fun finish(why: String) {
                android.util.Log.i("PlayHelper", "thumbs up: $why (${s.lastLook})")
                if (s.pandoraInFront()) done()
            }
            lateinit var poll: Runnable
            poll = Runnable {
                val t = SystemClock.elapsedRealtime() - start
                if (s.promptShowing()) {
                    if (!seen) android.util.Log.i("PlayHelper", "thumbs up: Pandora's box is up (${s.lastLook})")
                    seen = true; gone = 0
                } else if (seen && ++gone >= 2) { s.main.postDelayed({ finish("box answered") }, 400); return@Runnable }
                when {
                    !seen && t > 12_000 -> finish("no box seen")
                    seen && t > 90_000 -> finish("box left unanswered")
                    else -> s.main.postDelayed(poll, 400)
                }
            }
            s.main.postDelayed(poll, 400)
        }

        /** True when the user has switched the helper on in Android's Accessibility settings. */
        fun enabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, PlayHelper::class.java)
            return on.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
