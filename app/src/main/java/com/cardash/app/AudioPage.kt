package com.cardash.app

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The sums behind the audio page that do not need Android. Tested in AudioRulesTest.kt. */
object AudioRules {
    /**
     * Where the song is now: the last position the player reported, moved on by the time since, while it plays.
     * Null when the player gave no length, so no bar is drawn from a guess.
     */
    fun position(posMs: Long, posAt: Long, now: Long, speed: Float, playing: Boolean, durationMs: Long): Long? {
        if (durationMs <= 0 || posMs < 0) return null
        val moved = if (playing && posAt > 0 && now > posAt) ((now - posAt) * speed).toLong() else 0L
        return (posMs + moved).coerceIn(0, durationMs)
    }

    /** 187000 → "3:07"; an hour or more → "1:02:07". */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** Volume as a whole percentage of the loudest step. */
    fun percent(step: Int, max: Int) = if (max <= 0) 0 else (step * 100f / max).toInt().coerceIn(0, 100)
}

/**
 * Favorites: things to play that the driver saved, each in a named app, started with one tap the same way as asking
 * Otto for them ([Music.play]). The music apps on this tablet refuse to hand their own station lists to another app
 * (tried on Pandora, Amazon Music and YouTube Music), so the list is kept here instead.
 */
object Favorites {
    class Item(val pkg: String, val query: String)

    const val MAX = 6

    /** One line each, "package|what to play". Lines for apps Otto does not know, and empty ones, are dropped. */
    fun pack(list: List<Item>) = list.joinToString("\n") { it.pkg + "|" + it.query.replace("\n", " ") }
    fun unpack(text: String): List<Item> = text.split('\n').mapNotNull { l ->
        val pkg = l.substringBefore('|').trim(); val q = l.substringAfter('|', "").trim()
        if (q.isEmpty() || Music.APPS.none { it.pkg == pkg }) null else Item(pkg, q)
    }.take(MAX)

    fun app(i: Item) = Music.APPS.first { it.pkg == i.pkg }
}

/** Audio: what is playing, which app plays, saved favorites, and the volume. One fixed page. */
@Composable
fun AudioOverlay(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember(Apps.all) { Music.APPS.filter { a -> Apps.all.any { it.pkg == a.pkg } } }
    var note by remember { mutableStateOf<String?>(null) }
    // the app a new favorite is saved for: the one last tapped, else the one playing, else the first installed
    var picked by remember { mutableStateOf<Music.App?>(null) }
    val source = picked ?: installed.firstOrNull { it.pkg == Media.pkg } ?: installed.firstOrNull()
    OverlayPanel("Audio", onClose) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            NowPlaying(Modifier.width(300.dp).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text("Source", fontSize = 13.sp, color = Dim)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (installed.isEmpty() && Apps.all.isNotEmpty()) Text("No music app Otto knows is installed.", fontSize = 15.sp, color = Dim)
                    installed.forEach { a ->
                        val on = Media.pkg == a.pkg
                        Row(
                            Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Color(0xFF12305E) else Card)
                                .clickable {
                                    picked = a
                                    if (!(on && Media.playing)) { note = "Starting ${a.name}…"; scope.launch { note = Music.play(a, "") } }
                                }.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Apps.all.firstOrNull { it.pkg == a.pkg }?.let { Image(it.icon, null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))) }
                            Spacer(Modifier.width(10.dp))
                            Text(a.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (on) Text(if (Media.playing) "Playing" else "Paused", fontSize = 12.sp, color = Accent)
                        }
                    }
                }
                FavoriteList(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp), note, source) { note = it }
                VolumeRow(ctx)
            }
        }
    }
}

@Composable
private fun NowPlaying(modifier: Modifier) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = android.os.SystemClock.elapsedRealtime(); delay(1000) } }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val art = Media.art
        Box(Modifier.weight(1f, fill = false).size(250.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B2129)), contentAlignment = Alignment.Center) {
            if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Icon(Icons.Filled.MusicNote, null, Modifier.size(90.dp), tint = Color(0xFF3A4150))
        }
        Text(
            Media.title ?: if (Media.hasAccess) "Nothing playing" else "Track info needs notification access",
            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
        )
        Text(Media.artist ?: "", fontSize = 15.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val pos = AudioRules.position(Media.posMs, Media.posAt, now, Media.speed, Media.playing, Media.durationMs)
        if (pos != null) {
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF2A313B))) {
                Box(Modifier.fillMaxWidth(pos.toFloat() / Media.durationMs).fillMaxHeight().background(Accent))
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Text(AudioRules.clock(pos), fontSize = 12.sp, color = Dim)
                Spacer(Modifier.weight(1f))
                Text(AudioRules.clock(Media.durationMs), fontSize = 12.sp, color = Dim)
            }
        } else Spacer(Modifier.height(10.dp))
        // the same controls as the music card: no pause button while a song plays
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (Media.canThumb) ThumbButton(false, 52) else RoundIcon(Icons.Filled.SkipPrevious, "Previous", 56) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", 56) { Media.replay() }
            if (!Media.playing) RoundIcon(Icons.Filled.PlayArrow, "Play", 64) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
            RoundIcon(Icons.Filled.SkipNext, "Next", 56) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
            ThumbButton(true, 52)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FavoriteList(modifier: Modifier, note: String?, source: Music.App?, say: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val list = Prefs.favorites
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Favorites.Item?>(null) }
    Column(modifier) {
        Text("Favorites", fontSize = 13.sp, color = Dim)
        // six places, two to a line; the first empty one adds a favorite
        val cells: List<Favorites.Item?> = list + List(Favorites.MAX - list.size) { null }
        Column(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cells.chunked(2).forEachIndexed { r, line ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    line.forEachIndexed { c, f ->
                        val first = f == null && r * 2 + c == list.size
                        Row(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(if (f != null || first) Card else Color(0xFF0F1216))
                                .then(when {
                                    f != null -> Modifier.combinedClickable(onClick = { say("Starting ${f.query}…"); scope.launch { say(Music.play(Favorites.app(f), f.query)) } }, onLongClick = { removing = f })
                                    first && source != null -> Modifier.clickable { adding = true }
                                    else -> Modifier
                                }).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (f != null) {
                                Apps.all.firstOrNull { it.pkg == f.pkg }?.let { Image(it.icon, null, Modifier.size(28.dp).clip(RoundedCornerShape(7.dp))) }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.query, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Favorites.app(f).name, fontSize = 12.sp, color = Dim, maxLines = 1)
                                }
                            } else if (first) {
                                Icon(Icons.Filled.Add, null, Modifier.size(24.dp), tint = Dim)
                                Spacer(Modifier.width(10.dp))
                                Text(if (source != null) "Add a favorite" else "Install a music app to add favorites", fontSize = 15.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        Text(note ?: if (list.isEmpty()) "A favorite is an artist, station or playlist to start with one tap." else "Tap to play  ·  hold to remove", fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
    if (adding && source != null) {
        var text by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a favorite for ${source.name}") },
            text = {
                Column {
                    Text("Type what you would ask for: an artist, a station or a playlist. Tap another source first to save it for that app.", fontSize = 14.sp, color = Dim)
                    androidx.compose.material3.OutlinedTextField(text, { text = it.take(40) }, Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true, label = { Text("What to play") })
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    val q = text.trim()
                    if (q.isNotEmpty()) Prefs.saveFavorites((list.filterNot { it.pkg == source.pkg && it.query.equals(q, ignoreCase = true) } + Favorites.Item(source.pkg, q)).takeLast(Favorites.MAX))
                    adding = false
                }) { Text("Save", fontSize = 16.sp) }
            },
            dismissButton = { androidx.compose.material3.TextButton({ adding = false }) { Text("Cancel", fontSize = 16.sp) } },
        )
    }
    removing?.let { f ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${f.query}?") },
            text = { Text("It is taken off this page only. Nothing changes in ${Favorites.app(f).name}.", fontSize = 14.sp, color = Dim) },
            confirmButton = { androidx.compose.material3.TextButton({ Prefs.saveFavorites(list - f); removing = null }) { Text("Remove", fontSize = 16.sp) } },
            dismissButton = { androidx.compose.material3.TextButton({ removing = null }) { Text("Keep", fontSize = 16.sp) } },
        )
    }
}

@Composable
private fun VolumeRow(ctx: Context) {
    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var step by remember { mutableIntStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var muted by remember { mutableStateOf(am.isStreamMute(AudioManager.STREAM_MUSIC)) }
    // the dock's volume buttons and the tablet's own keys change it too
    LaunchedEffect(Unit) { while (true) { step = am.getStreamVolume(AudioManager.STREAM_MUSIC); muted = am.isStreamMute(AudioManager.STREAM_MUSIC); delay(700) } }
    val panel = remember {
        Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, 0)
            .takeIf { it.resolveActivity(ctx.packageManager) != null }
    }
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(if (muted || step == 0) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, if (muted) "Sound on" else "Mute", 50, if (muted) Color(0xFFFFB74D) else Color.White) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0); muted = am.isStreamMute(AudioManager.STREAM_MUSIC)
        }
        Slider(
            step.toFloat(), { v -> step = v.toInt(); runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) } },
            Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..max.toFloat(), steps = (max - 1).coerceAtLeast(0),
        )
        Text(if (muted) "Muted" else "${AudioRules.percent(step, max)}%", fontSize = 15.sp, color = if (muted) Color(0xFFFFB74D) else Color.White, modifier = Modifier.width(56.dp))
        OutlinedButton({
            // the tablet's own equalizer when it has one, else its sound settings
            val ok = panel != null && runCatching { (ctx as? android.app.Activity)?.startActivityForResult(panel, 0) ?: ctx.startActivity(panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (!ok) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }) { Text(if (panel != null) "Equalizer" else "Sound settings", fontSize = 15.sp) }
    }
}
