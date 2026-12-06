package com.cardash.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The rules of the step-by-step teacher, kept free of Android so they can be tested.
 *
 * The free recorder counts how often a bit changes while the owner works a switch, which a jittery sensor can
 * imitate. The teacher asks for one state at a time instead ("open the driver door", "close it") and takes a short
 * still reading at the end of each step. A signal is accepted only if it sat still during every reading, read one
 * way every time the thing was closed, and the other way every time it was open.
 */
object TeachRules {
    /** One still reading: the latest data of every source heard during it, and which of its bits changed meanwhile. */
    class Snap(val values: Map<Int, ByteArray>, val moved: Map<Int, BooleanArray>)

    /** A bit that followed every step. [bit] 7 is the top bit; [active] is its value while the thing is open or on. */
    data class Hit(val id: Int, val byte: Int, val bit: Int, val active: Int)

    /** Something the teacher can find: what to say for each state, how long each step lasts, and how many times round. */
    class Item(val label: String, val on: String, val off: String, val seconds: Int = 7, val cycles: Int = 3)

    /** Seconds at the end of every step during which the reading is taken and nothing may be touched. */
    const val HOLD = 3

    private fun door(label: String, secs: Int = 7, cycles: Int = 3) = Item(label, "Open the ${label.lowercase()}", "Close the ${label.lowercase()}", secs, cycles)
    private fun lamp(label: String) = Item(label, "Switch the ${label.lowercase()} on", "Switch the ${label.lowercase()} off", 6)

    /** Things that stay one way or the other. Buttons and turn signals come and go, so they stay with the free recorder. */
    val ITEMS = listOf(
        door("Driver door"), door("Passenger door"), door("Rear left door"), door("Rear right door"),
        door("Tailgate", 14, 2), door("Hood", 20, 2),
        lamp("Headlights"), lamp("Parking lights"), lamp("High beams"), lamp("Fog lights"),
        Item("Brake pedal", "Press the brake pedal and hold it", "Let go of the brake pedal", 6),
    )

    fun item(label: String) = ITEMS.firstOrNull { it.label == label }

    /** What must be true before a run starts. */
    const val REST = "Close every door, the tailgate and the hood. Lights off, foot off the brake."

    /** How long a whole run takes, in seconds: one resting reading, then on and off for each time round. */
    fun length(item: Item) = HOLD + 1 + item.cycles * 2 * item.seconds

    /**
     * The bits that followed every step. [snaps] alternate, starting at rest: rest, on, rest, on, rest…
     * A source missing from any reading is left out, since its data may be stale. Bits of [first] (the body
     * computer, where there is one) come first; bits in [taken], already confirmed as something else, come last,
     * because a bit that also follows another door is "any door open" or the dome lamp, not this door.
     */
    fun match(snaps: List<Snap>, first: Int? = null, taken: Set<Hit> = emptySet()): List<Hit> {
        if (snaps.size < 3) return emptyList()
        val ids = snaps.map { it.values.keys }.reduce { a, b -> a intersect b }
        val out = ArrayList<Hit>()
        for (id in ids) {
            val size = snaps.first().values.getValue(id).size
            if (snaps.any { it.values.getValue(id).size != size }) continue
            for (i in 0 until size * 8) {
                if (snaps.any { it.moved[id]?.getOrNull(i) == true }) continue
                val at = { s: Snap -> (s.values.getValue(id)[i / 8].toInt() shr (7 - i % 8)) and 1 }
                val rest = at(snaps[0])
                if (snaps.withIndex().all { (n, s) -> at(s) == if (n % 2 == 0) rest else 1 - rest }) out += Hit(id, i / 8, 7 - i % 8, 1 - rest)
            }
        }
        val gone = taken.map { Triple(it.id, it.byte, it.bit) }.toSet()
        return out.sortedWith(compareBy({ if (Triple(it.id, it.byte, it.bit) in gone) 1 else 0 }, { if (it.id == first) 0 else 1 }, { it.id }, { it.byte }, { -it.bit })).take(6)
    }

    /** What to tell the owner when a run ends, from how many signals followed and whether anything was heard at all. */
    fun verdict(label: String, hits: Int, heard: Boolean): String = when {
        !heard -> "Nothing arrived from the vehicle during the run. Check the ignition is on and the adapter is connected, then try again."
        hits == 0 -> "Nothing followed the ${label.lowercase()} every time. Either this vehicle does not report it where the adapter can see it, or a step was missed. Try once more, a little slower."
        hits == 1 -> "One signal followed the ${label.lowercase()} every time."
        else -> "$hits signals followed the ${label.lowercase()} every time. The most likely one is shown first."
    }
}

/** The step-by-step teacher itself: runs the steps, speaks them, and hands what it finds to the recorder's store. */
object Teach {
    enum class Stage { PICK, WAIT, RUN, RESULT }

    var open by mutableStateOf(false)
    var stage by mutableStateOf(Stage.PICK)
    var item by mutableStateOf<TeachRules.Item?>(null)
    /** The instruction on screen now. */
    var text by mutableStateOf("")
    /** True for the last seconds of a step, while the reading is being taken. */
    var holding by mutableStateOf(false)
    var left by mutableIntStateOf(0)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(1)
    var hits by mutableStateOf(listOf<Can.Bit>())
    var at by mutableIntStateOf(0)
    var note by mutableStateOf("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** The teacher started the recorder itself, so it stops it again when closed. */
    private var started = false
    private val demo get() = Obd.status == ObdStatus.DEMO

    fun show() { open = true; stage = Stage.PICK; item = null }

    fun close() {
        job?.cancel(); job = null
        Can.demoOn = null; Can.demoFor = null; Can.sampleEnd()
        if (Can.current == item?.label) Can.current = null
        if (started && Can.active) Can.stop()
        started = false; open = false; stage = Stage.PICK; item = null
    }

    /** Back to the list without closing, leaving the recorder running for the next item. */
    fun back() {
        job?.cancel(); job = null
        Can.demoOn = null; Can.demoFor = null; Can.sampleEnd()
        if (Can.current == item?.label) Can.current = null
        stage = Stage.PICK; item = null
    }

    fun begin(ctx: Context, i: TeachRules.Item) {
        val it = i
        item = it; hits = emptyList(); at = 0; note = ""; holding = false
        total = TeachRules.length(it); done = 0
        job?.cancel()
        job = scope.launch {
            stage = Stage.WAIT
            text = TeachRules.REST
            Tts.say(TeachRules.REST)
            if (!Can.active) { Can.start(ctx); started = true }
            while (Can.phase != Can.Phase.READY) { left = Can.countdown; delay(200) }
            val before = Can.frames
            stage = Stage.RUN
            Can.current = it.label; Can.demoFor = it.label
            Can.mark("teach", it.label)
            val snaps = ArrayList<TeachRules.Snap>()
            suspend fun step(say: String, seconds: Int, on: Boolean?) {
                text = say; holding = false
                Tts.say(say)
                for (s in seconds downTo 1) {
                    left = s
                    if (s == seconds - 1 && on != null) Can.demoOn = on
                    if (s == TeachRules.HOLD) { holding = true; Can.sampleStart() }
                    delay(1000); done++
                }
                snaps += Can.sampleEnd()
            }
            step("Leave everything closed and off", TeachRules.HOLD + 1, false)
            repeat(i.cycles) { step(i.on, i.seconds, true); step(i.off, i.seconds, false) }
            Can.mark("teach-end", it.label)
            Can.current = null
            holding = false
            val taken = (Can.used - it.label).mapNotNull { l -> Can.findings[l]?.firstOrNull() }.map { b -> TeachRules.Hit(b.id, b.byte, b.bit, b.active) }.toSet()
            val body = Body.REQUEST_ID.toIntOrNull(16)
            hits = TeachRules.match(snaps, body, taken).map { h -> Can.Bit(h.id, h.byte, h.bit, 6, h.active) }
            note = TeachRules.verdict(it.label, hits.size, Can.frames > before)
            if (hits.isNotEmpty()) Can.keep(it.label, hits)
            stage = Stage.RESULT
            Tts.say(if (hits.isEmpty()) "I could not find the ${it.label.lowercase()}." else "Found it. ${it.on} once more and watch the screen.")
            // made-up data has nobody working a real switch, so the demo works it for them
            while (demo) { delay(2500); Can.demoOn = Can.demoOn != true }
        }
    }

    /** The owner watched the signal follow the real thing. */
    fun yes() {
        val it = item ?: return
        if (hits.isNotEmpty() && !demo) {
            Can.keep(it.label, hits.drop(at) + hits.take(at))
            if (it.label !in Can.used) Can.toggleUse(it.label)
        }
        back()
    }

    /** It did not follow: show the next signal that matched. */
    fun other() { if (hits.size > 1) at = (at + 1) % hits.size }
}

/** The teacher's window: pick something, follow the spoken steps, then confirm by watching it follow the real thing. */
@Composable
fun TeachDialog(ctx: Context, known: Set<String>) {
    if (!Teach.open) return
    val tick = Can.frames // read so the live light follows each new reading
    Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.width(900.dp).height(560.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF14181E)).border(1.dp, Color(0xFF2A313B), RoundedCornerShape(22.dp)).padding(24.dp),
        ) {
            val it = Teach.item
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (it == null) "Teach Otto your vehicle" else it.label, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
                if (Obd.status == ObdStatus.DEMO) Text("Demo: made-up signals, nothing is kept", fontSize = 14.sp, color = Warn, modifier = Modifier.padding(end = 14.dp))
                OutlinedButton({ if (Teach.stage == Teach.Stage.PICK) Teach.close() else Teach.back() }) { Text(if (Teach.stage == Teach.Stage.PICK) "Close" else if (Teach.stage == Teach.Stage.RESULT) "Back to the list" else "Cancel", fontSize = 16.sp) }
            }
            when (Teach.stage) {
                Teach.Stage.PICK -> {
                    Text(
                        "Pick something. Otto tells you, out loud, when to open or switch it and when to put it back, then shows what it found for you to check. Ignition on, engine off, parked. Otto only reads; nothing on the vehicle is changed.",
                        fontSize = 16.sp, lineHeight = 22.sp, color = Dim, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
                    )
                    if (!Obd.live) Text("Connect the OBD adapter first, or turn on demo mode to try it.", fontSize = 16.sp, color = Warn, modifier = Modifier.padding(bottom = 10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TeachRules.ITEMS.chunked(4).forEach { line ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                line.forEach { i ->
                                    val found = Can.findings[i.label]
                                    val state = when {
                                        i.label in Can.used -> "Learned"
                                        found == null && i.label in known -> "Already read"
                                        !found.isNullOrEmpty() -> "Found, not checked yet"
                                        else -> "${TeachRules.length(i)} seconds"
                                    }
                                    val ok = state == "Learned" || state == "Already read"
                                    Column(
                                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(if (ok) Color(0xFF13291C) else Color(0xFF1C222B))
                                            .clickable(enabled = Obd.live) { Teach.begin(ctx, i) }.padding(horizontal = 14.dp),
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(i.label, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = if (Obd.live) Color.White else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(state, fontSize = 14.sp, color = if (ok) Good else Dim, maxLines = 1)
                                    }
                                }
                                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Text("Buttons, turn signals and climate come and go too quickly for this; find those on the Bus recorder page behind this window.", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 10.dp))
                }
                Teach.Stage.WAIT -> Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Getting ready", fontSize = 18.sp, color = Dim)
                    Text(Teach.text, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(vertical = 18.dp))
                    Text(if (Teach.left > 0) "Starting in ${Teach.left} s. Don't touch anything yet." else "Starting…", fontSize = 20.sp, color = Warn)
                }
                Teach.Stage.RUN -> Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (Teach.holding) "Hold it there. Reading…" else "Now", fontSize = 20.sp, color = if (Teach.holding) Good else Warn)
                    Text(Teach.text, fontSize = 44.sp, lineHeight = 52.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(vertical = 18.dp))
                    Text("${Teach.left}", fontSize = 64.sp, fontWeight = FontWeight.Bold, color = if (Teach.holding) Good else Color.White)
                    LinearProgressIndicator(progress = { Teach.done.toFloat() / Teach.total }, modifier = Modifier.padding(top = 22.dp).fillMaxWidth(0.8f).height(8.dp).clip(RoundedCornerShape(4.dp)))
                    Text("$tick readings so far", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 10.dp))
                }
                Teach.Stage.RESULT -> Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    val b = Teach.hits.getOrNull(Teach.at)
                    Text(Teach.note, fontSize = 20.sp, lineHeight = 27.sp, color = if (b == null) Warn else Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (b != null && it != null) {
                        val on = Can.isOn(b)
                        Row(Modifier.padding(vertical = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(54.dp).clip(CircleShape).background(if (on == true) Good else Color(0x33FFFFFF)))
                            Column(Modifier.padding(start = 18.dp)) {
                                Text(when (on) { true -> if (it.on.startsWith("Open")) "Open" else "On"; false -> if (it.on.startsWith("Open")) "Closed" else "Off"; null -> "No reading" }, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = if (on == true) Good else Color.White)
                                Text("$b" + if (Teach.hits.size > 1) "   ·   ${Teach.at + 1} of ${Teach.hits.size}" else "", fontSize = 14.sp, color = Dim)
                            }
                        }
                        Text("Do it once more, there and back. Does the light follow the ${it.label.lowercase()}, and nothing else?", fontSize = 18.sp, color = Dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (b != null) Button({ Teach.yes() }, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 14.dp)) { Text("Yes, that's it", fontSize = 18.sp) }
                        if (Teach.hits.size > 1) OutlinedButton({ Teach.other() }, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) { Text("No, try the next one", fontSize = 18.sp) }
                        if (it != null) OutlinedButton({ Teach.begin(ctx, it) }, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) { Text("Run it again", fontSize = 18.sp) }
                    }
                }
            }
        }
    }
}
