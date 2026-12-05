package com.cardash.app

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The parts of Messenger calling that do not need Android: who a spoken name means, and how the list is kept. Tested in PagesTest.kt. */
object CallRules {
    /** Someone Otto may call: the name to say, and Messenger's own handle for the conversation with them. */
    class Person(val name: String, val id: String)

    /** At most this many people: the list is one row on one page. */
    const val MAX = 6
    /** Seconds between Otto saying the name and the call being placed. */
    const val WAIT_S = 4

    private fun words(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotBlank() }

    /**
     * The saved person a spoken name means, or null. The whole name, or one word of it (a first name), must match
     * exactly, and it must point at one person only: "John" with two Johns saved is nobody.
     */
    fun match(spoken: String, list: List<Person>): Person? {
        val w = words(spoken)
        if (w.isEmpty()) return null
        list.firstOrNull { words(it.name) == w }?.let { return it }
        val hits = list.filter { p -> val n = words(p.name); w.all { it in n } }
        return hits.singleOrNull()
    }

    /** The name in a request such as "video call Mom", "call Mom on Messenger" or "messenger call Mom", or null when it is not one. */
    fun wanted(said: String): String? {
        val t = said.lowercase().trim(' ', '.', '?', '!')
        val m = Regex("^(?:please )?(?:make a |start a |place a )?(?:(?:facebook )?messenger )?video ?(?:call|chat)(?: to| with)? (.+?)(?: on (?:facebook )?messenger)?$").find(t)
            ?: Regex("^(?:please )?(?:(?:facebook )?messenger (?:call|video) |call (?=.+ on (?:facebook )?messenger$))(.+?)(?: on (?:facebook )?messenger)?$").find(t)
        return m?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** Whether a button's label is the one that ends a call, which is how the call screen is told from the conversation. */
    fun endsCall(label: String): Boolean = Regex("^(end|leave|hang up|end call|leave call|end video call|hang up call)$", RegexOption.IGNORE_CASE).matches(label.trim())

    /**
     * The two finger paths that enlarge the call window at ([l], [t])-([r], [b]) on a screen [w] by [h]: both start
     * inside the window, a fifth of the way out from its middle, and move apart along its diagonal, each stopping
     * 40 pixels short of the screen's edge. Returned as x0, y0, x1, y1 for one finger, then the other. A finger that
     * has no room to move outward stays where it started.
     */
    fun pinch(l: Int, t: Int, r: Int, b: Int, w: Int, h: Int): FloatArray {
        val cx = (l + r) / 2f; val cy = (t + b) / 2f; val dx = (r - l) * 0.2f; val dy = (b - t) * 0.2f
        val ax = cx - dx; val ay = cy - dy; val bx = cx + dx; val by = cy + dy
        val reach = 8f // how many times its start distance each finger tries to travel
        return floatArrayOf(
            ax, ay, minOf(ax, maxOf(40f, cx - dx * reach)), minOf(ay, maxOf(40f, cy - dy * reach)),
            bx, by, maxOf(bx, minOf(w - 40f, cx + dx * reach)), maxOf(by, minOf(h - 40f, cy + dy * reach)),
        )
    }

    fun pack(list: List<Person>) = list.joinToString("\n") { it.name.replace("|", " ").replace("\n", " ") + "|" + it.id }
    fun unpack(text: String): List<Person> = text.split('\n').mapNotNull { l ->
        val name = l.substringBefore('|').trim(); val id = l.substringAfter('|', "").trim()
        if (name.isEmpty() || id.isEmpty()) null else Person(name, id)
    }.take(MAX)
}

/** A call Otto has announced and will place when the seconds run out. */
class CallPending(val name: String, val seconds: Int)

/**
 * Messenger video calls by voice. Only people saved on the Calls page of Settings can be called. Otto says the name,
 * waits a few seconds in which the call can be cancelled, then opens that person's Messenger conversation and has its
 * helper press Messenger's own "Video call" button. When the call screen is up the helper goes back to Otto, and
 * Messenger keeps the call in its own small floating window over whatever Otto is showing.
 * Otto never sees or handles the call itself: sound, picture and camera stay Messenger's.
 */
object Calls {
    const val MESSENGER = "com.facebook.orca"
    var pending by mutableStateOf<CallPending?>(null)
    var note by mutableStateOf<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    /** Messenger's conversations as it offers them to the home screen, most recent first. Empty when it offers none. */
    fun people(ctx: Context): List<CallRules.Person> {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return emptyList()
        if (!runCatching { la.hasShortcutHostPermission() }.getOrDefault(false)) return emptyList()
        fun ask(flags: Int) = runCatching {
            la.getShortcuts(LauncherApps.ShortcutQuery().setPackage(MESSENGER).setQueryFlags(flags), Process.myUserHandle()).orEmpty()
        }.getOrNull()
        val base = LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
        val found = ask(base or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED) ?: ask(base) ?: return emptyList()
        return found.sortedBy { it.rank }.mapNotNull { s ->
            val name = (s.shortLabel ?: s.longLabel)?.toString()?.trim().orEmpty()
            if (name.isEmpty() || !s.isEnabled) null else CallRules.Person(name, s.id)
        }.distinctBy { it.id }
    }

    /** Whether Otto is allowed to read Messenger's conversations: only the home-screen app is. */
    fun allowed(ctx: Context) = runCatching { ctx.getSystemService(LauncherApps::class.java)?.hasShortcutHostPermission() == true }.getOrDefault(false)

    /** Asked for by voice. Returns what Otto says. */
    fun request(spoken: String): String {
        val list = Prefs.callPeople
        if (list.isEmpty()) return "Nobody is on the call list yet. Add people in Settings, under Calls."
        val p = CallRules.match(spoken, list) ?: return "I can only call people on the call list: ${list.joinToString(", ") { it.name }}."
        job?.cancel()
        job = scope.launch {
            for (s in CallRules.WAIT_S downTo 1) { pending = CallPending(p.name, s); delay(1000) }
            pending = null
            place(Otto.app, p)
        }
        return "Calling ${p.name} on Messenger."
    }

    fun cancel(): String {
        val was = pending
        job?.cancel(); job = null; pending = null
        return if (was != null) "Cancelled the call to ${was.name}." else "No call was about to start."
    }

    private fun place(ctx: Context, p: CallRules.Person) {
        val la = ctx.getSystemService(LauncherApps::class.java)
        CallCover.show(ctx, p.name)
        // the conversation opens full screen for a moment: Messenger starts its call screen full screen whatever
        // window the conversation is in, and it is the call, not the conversation, that ends up in a small window
        val ok = runCatching { la!!.startShortcut(MESSENGER, p.id, null, null, Process.myUserHandle()) }
        if (ok.isFailure) {
            CallCover.hide()
            android.util.Log.w("Calls", "could not open the conversation", ok.exceptionOrNull())
            show("Messenger no longer offers ${p.name}. Open your chat with them in Messenger, then save them again in Settings, Calls.")
            return
        }
        if (!PlayHelper.videoCall { pressed -> if (!pressed) CallCover.hide(); if (!pressed) show("Messenger is open on ${p.name}. Tap its video call button: Otto could not press it.") })
            { CallCover.hide(); show("Messenger is open on ${p.name}. Tap its video call button. To have Otto press it, switch on Otto's helper in Android's accessibility settings.") }
    }

    private fun show(text: String) { note = text; scope.launch { delay(9000); if (note == text) note = null } }
}

/**
 * A plain "Calling ..." screen held over everything while Messenger opens the conversation, starts its full-screen
 * call and shrinks it to its small window, so none of that flashes past. It takes no touches and no focus, so
 * Messenger underneath works as usual. Lifted when the call is in its window, when anything goes wrong, and in any
 * case after twelve seconds.
 */
object CallCover {
    private var view: android.view.View? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var seq = 0

    fun show(ctx: Context, name: String) {
        hide()
        if (!android.provider.Settings.canDrawOverlays(ctx)) return
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val v = android.widget.TextView(ctx).apply {
            text = "Calling $name…"; textSize = 44f; setTextColor(0xFFFFFFFF.toInt()); gravity = android.view.Gravity.CENTER
            setBackgroundColor(0xFF0A0C10.toInt())
        }
        val lp = android.view.WindowManager.LayoutParams(
            android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.OPAQUE,
        ).apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (runCatching { wm.addView(v, lp) }.isFailure) return
        view = v
        val mine = ++seq
        main.postDelayed({ if (seq == mine) hide() }, 12000)
    }

    fun hide() {
        val v = view ?: return
        view = null; seq++
        runCatching { (v.context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).removeView(v) }
    }

    /** Lift the cover a moment from now, once the screen underneath has settled. */
    fun hideSoon(ms: Long) { val mine = seq; main.postDelayed({ if (seq == mine) hide() }, ms) }
}

/** The few seconds before a call: who is about to be called, and a large Cancel. Also any note about a call that could not be finished. */
@Composable
fun CallLayer(modifier: Modifier) {
    val p = Calls.pending
    val note = Calls.note
    if (p == null && note == null) return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.VideoCall, null, Modifier.size(44.dp), tint = Accent)
        Spacer(Modifier.width(16.dp))
        if (p != null) {
            Column {
                Text("Calling ${p.name}", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                Text("Messenger video call in ${p.seconds}", fontSize = 16.sp, color = Dim)
            }
            Spacer(Modifier.width(26.dp))
            OutlinedButton({ Calls.cancel() }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 34.dp, vertical = 18.dp)) { Text("Cancel", fontSize = 22.sp) }
        } else Text(note!!, fontSize = 18.sp, color = Color.White, maxLines = 3, modifier = Modifier.width(620.dp).clickable { Calls.note = null })
    }
}

/** Settings, Calls: the people Otto may call, picked from the conversations Messenger offers. Nothing is typed. */
@Composable
fun ColumnScope.CallsPage(ctx: Context) {
    var tick by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    val offered = remember(tick) { Calls.people(ctx) }
    val saved = Prefs.callPeople
    Text(
        "Say \"Hey Otto, video call\" and a name. Otto says who it is calling, waits ${CallRules.WAIT_S} seconds so you can cancel, then rings them on Messenger in a window. Only the people picked here can be called.",
        fontSize = 14.sp, color = Dim, maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.padding(top = 8.dp).height(46.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (saved.isEmpty()) "Nobody picked yet" else "Can be called:", fontSize = 15.sp, color = if (saved.isEmpty()) Warn else Dim)
        saved.forEach { p ->
            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF12305E)).padding(horizontal = 14.dp, vertical = 8.dp)) { Text(p.name, fontSize = 15.sp, maxLines = 1) }
        }
    }
    val pages = offered.chunked(8)
    val pg = page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (offered.isEmpty()) Text(
            if (!Calls.allowed(ctx)) "Otto can only read Messenger's conversations while it is the tablet's home screen (Settings, System, \"Make Otto the home screen\")."
            else "Messenger is not offering any conversations. Open Messenger, open the chat with the person you want, come back and tap Refresh.",
            fontSize = 16.sp, color = Color.White,
        )
        pages.getOrNull(pg)?.chunked(2)?.forEach { line ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { p ->
                    val on = saved.any { it.id == p.id }
                    Row(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(if (on) Color(0xFF12305E) else Card)
                            .clickable {
                                val next = if (on) saved.filter { it.id != p.id } else if (saved.size < CallRules.MAX) saved + p else saved
                                Prefs.saveCallPeople(next)
                            }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Person, null, tint = if (on) Accent else Dim)
                        Spacer(Modifier.width(12.dp))
                        Text(p.name, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (on) Icon(Icons.Filled.Check, "Picked", tint = Accent)
                    }
                }
                if (line.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        // rows keep their size when the last page is short
        repeat(4 - (pages.getOrNull(pg)?.chunked(2)?.size ?: 4)) { Spacer(Modifier.weight(1f)) }
    }
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pages.size > 1) PagerBar(pg, pages.size) { page = it }
        Text(
            if (saved.size >= CallRules.MAX) "The list is full (${CallRules.MAX}). Tap a picked name to remove it." else if (!PlayHelper.on()) "Otto's helper is off, so you would have to tap Messenger's video call button yourself." else "",
            fontSize = 13.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        OutlinedButton({ tick++ }) { Text("Refresh") }
    }
}
