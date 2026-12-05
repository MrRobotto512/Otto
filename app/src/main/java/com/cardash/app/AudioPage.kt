package com.cardash.app

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The sums behind the audio page that do not need Android. Tested in PagesTest.kt. */
object AudioRules {
    /** What a sideways pull on the cover means once let go: -1 next song, 1 the one before, 0 nothing. A quarter of the cover's width is far enough. */
    fun swipe(pulled: Float, width: Float): Int = if (width <= 0f) 0 else if (pulled <= -width / 4) -1 else if (pulled >= width / 4) 1 else 0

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

    /**
     * The page's background for an album cover of average colour [argb]: the same hue, darkened so white text and
     * buttons stay readable on it, and never darker than the app's own near-black.
     */
    fun wash(argb: Int): Int {
        fun ch(shift: Int) = (((argb shr shift) and 0xFF) * 0.42f).toInt().coerceIn(14, 110)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/**
 * Favorites and recents: things to play again with one tap, each in a named app, started the same way as asking
 * Otto for them ([Music.play]). Nothing is typed: the heart on the page (or "save this" to Otto) keeps what is
 * playing, and what has been played is remembered on its own. The music apps on this tablet refuse to hand their own
 * station lists to another app (tried on Pandora, Amazon Music and YouTube Music), so the list is kept here.
 */
object Favorites {
    class Item(val pkg: String, val query: String)

    /** Kept favorites; the row has four places, and recents fill the ones left over. */
    const val MAX = 4
    const val RECENTS = 6

    /** One line each, "package|what to play". Lines for apps Otto does not know, and empty ones, are dropped. */
    fun pack(list: List<Item>) = list.joinToString("\n") { it.pkg + "|" + it.query.replace("\n", " ") }
    fun unpack(text: String, max: Int = MAX): List<Item> = text.split('\n').mapNotNull { l ->
        val pkg = l.substringBefore('|').trim(); val q = l.substringAfter('|', "").trim()
        if (q.isEmpty() || Music.APPS.none { it.pkg == pkg }) null else Item(pkg, q)
    }.take(max)

    fun app(i: Item) = Music.APPS.first { it.pkg == i.pkg }
    fun same(a: Item, b: Item) = a.pkg == b.pkg && a.query.equals(b.query, ignoreCase = true)

    /** What to keep for the song that is on: its artist (so the app plays more like it), in the app playing it. */
    fun from(pkg: String?, artist: String?, title: String?): Item? {
        if (pkg == null || Music.APPS.none { it.pkg == pkg }) return null
        val q = artist?.trim()?.takeIf { it.isNotEmpty() } ?: title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Item(pkg, q.take(60))
    }

    /** [item] put first in [list], once, with the oldest dropped past [max]. */
    fun pushed(list: List<Item>, item: Item, max: Int): List<Item> = (listOf(item) + list.filterNot { same(it, item) }).take(max)

    /** The row's tiles: kept favorites first (true), then recents that are not already kept (false), [n] at most. */
    fun tiles(favs: List<Item>, recents: List<Item>, n: Int = MAX): List<Pair<Item, Boolean>> =
        (favs.map { it to true } + recents.filter { r -> favs.none { same(it, r) } }.map { it to false }).take(n)

    fun isKept(i: Item?) = i != null && Prefs.favorites.any { same(it, i) }

    /** Keeps what is playing. The answer is said to the driver, so it states plainly what was or was not kept. */
    fun saveCurrent(): String {
        val i = from(Media.pkg, Media.artist, Media.title) ?: return if (Media.title == null) "Nothing is playing to save." else "I can only save what plays in Pandora, Amazon Music or YouTube Music."
        if (isKept(i)) return "${i.query} is already a favorite."
        if (Prefs.favorites.size >= MAX) return "Favorites are full. Hold one on the audio page to remove it first."
        Prefs.saveFavorites(Prefs.favorites + i)
        return "Saved ${i.query} on ${app(i).name} as a favorite."
    }

    fun remove(i: Item) = Prefs.saveFavorites(Prefs.favorites.filterNot { same(it, i) })

    /** Called as songs change: remembers what is playing as a recent. */
    fun noteRecent(pkg: String?, artist: String?, title: String?, playing: Boolean) {
        if (!playing) return
        val i = from(pkg, artist, title) ?: return
        if (Prefs.recentPlays.firstOrNull()?.let { same(it, i) } == true) return
        Prefs.saveRecentPlays(pushed(Prefs.recentPlays, i, RECENTS))
    }
}

private val Glass = Color(0x1FFFFFFF)

/**
 * Audio: what is playing, large; big controls that can be found at a glance while driving; which app plays;
 * favorites and recents; the volume. One fixed page, washed in the colour of the album cover.
 */
@Composable
fun AudioOverlay(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember(Apps.all) { Music.APPS.filter { a -> Apps.all.any { it.pkg == a.pkg } } }
    var note by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Favorites.Item?>(null) }
    val art = Media.art
    val wash = remember(art) {
        art?.let { a -> runCatching { Color(AudioRules.wash(android.graphics.Bitmap.createScaledBitmap(a.asAndroidBitmap(), 1, 1, true).getPixel(0, 0))) }.getOrNull() } ?: Color(0xFF0A0C10)
    }
    val bg by animateColorAsState(wash, tween(700), label = "wash")
    Surface(Modifier.fillMaxSize(), color = bg, contentColor = Color.White) {
        // one grid: a header across the page, then two columns that start and end on the same lines, 12dp between everything
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.offset(x = (-12).dp)) { RoundIcon(Icons.Filled.Close, "Close", onClick = onClose) }
            Text("Audio", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(24.dp))
            Text(note ?: "", Modifier.weight(1f), fontSize = 15.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.width(300.dp).fillMaxHeight()) {
                // swipe the cover: to the left for the next song, to the right for the one before
                var pull by remember { mutableStateOf(0f) }
                val slide by androidx.compose.animation.core.animateFloatAsState(pull, label = "pull")
                Crossfade(art, animationSpec = tween(500), label = "art") { a ->
                    Box(Modifier.size(300.dp).graphicsLayer { translationX = slide; alpha = 1f - (kotlin.math.abs(slide) / size.width).coerceIn(0f, 0.6f) }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    val far = AudioRules.swipe(pull, size.width.toFloat())
                                    pull = 0f
                                    if (far < 0) Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) else if (far > 0 && !Media.canThumb) Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                },
                                onDragCancel = { pull = 0f },
                            ) { _, dx -> pull = (pull + dx).coerceIn(-size.width * 0.6f, size.width * 0.6f) }
                        }
                        .background(Color(0x33000000)), contentAlignment = Alignment.Center) {
                        if (a != null) Image(a, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        else Icon(Icons.Filled.MusicNote, null, Modifier.size(110.dp), tint = Color(0x55FFFFFF))
                    }
                }
                // what is playing sits under its cover, so the right side is all buttons
                Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Media.title ?: if (Media.hasAccess) "Nothing playing" else "Track info needs notification access", fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        (Media.artist ?: installed.firstOrNull { it.pkg == Media.pkg }?.name)?.let { Text(it, fontSize = 17.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Spacer(Modifier.width(12.dp))
                    LevelBars(Media.playing)
                }
                Progress(Modifier)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // the same controls as the music card, large: no pause button while a song plays
                Row(Modifier.fillMaxWidth().weight(1.3f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (Media.canThumb) Big(Icons.Filled.ThumbDown, "Thumbs down", tint = if (Media.thumbed == -1) Bad else Color.White) { Media.thumb(false) }
                    else Big(Icons.Filled.SkipPrevious, "Previous") { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                    // four across: when paused, Play stands where Restart was
                    if (Media.canReplay && Media.playing) Big(Icons.Filled.Replay, "Restart song") { Media.replay() }
                    if (!Media.playing) Big(Icons.Filled.PlayArrow, "Play", strong = true) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                    Big(Icons.Filled.SkipNext, "Next") { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
                    if (Media.canThumb) Big(Icons.Filled.ThumbUp, "Thumbs up", tint = if (Media.thumbed == 1) Good else Color.White) { Media.thumb(true) }
                    val now = Favorites.from(Media.pkg, Media.artist, Media.title)
                    val kept = Favorites.isKept(now)
                    Big(if (kept) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (kept) "Remove favorite" else "Save as favorite", tint = if (kept) Color(0xFFFF7A90) else if (now == null) Color(0x55FFFFFF) else Color.White) {
                        note = if (kept && now != null) { Favorites.remove(now); "Removed ${now.query} from favorites." } else Favorites.saveCurrent()
                    }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (installed.isEmpty() && Apps.all.isNotEmpty()) Text("No music app Otto knows is installed.", fontSize = 16.sp, color = Color(0xCCFFFFFF))
                    installed.forEach { a ->
                        val on = Media.pkg == a.pkg
                        val shape = RoundedCornerShape(18.dp)
                        Row(
                            Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (on) Color(0x40FFFFFF) else Glass).then(if (on) Modifier.border(1.5.dp, Color.White, shape) else Modifier)
                                .clickable { if (!(on && Media.playing)) { note = "Starting ${a.name}…"; scope.launch { note = Music.play(a, "") } } }.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Apps.all.firstOrNull { it.pkg == a.pkg }?.let { Image(it.icon, null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))) }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (on) Text(if (Media.playing) "Playing" else "Paused", fontSize = 12.sp, color = Color(0xCCFFFFFF))
                            }
                        }
                    }
                }
                FavoriteRow(Modifier.fillMaxWidth().weight(1.2f), { note = it }) { removing = it }
                VolumeRow(ctx, Modifier.fillMaxWidth().weight(0.8f))
            }
        }
        }
    }
    removing?.let { f ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${f.query}?") },
            text = { Text("It is taken off this page only. Nothing changes in ${Favorites.app(f).name}.", fontSize = 15.sp) },
            confirmButton = { androidx.compose.material3.TextButton({ Favorites.remove(f); removing = null }) { Text("Remove", fontSize = 18.sp) } },
            dismissButton = { androidx.compose.material3.TextButton({ removing = null }) { Text("Keep", fontSize = 18.sp) } },
        )
    }
}

/** A control big enough to hit without looking for it. */
@Composable
private fun RowScope.Big(icon: ImageVector, label: String, strong: Boolean = false, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(if (strong) Color(0x59FFFFFF) else Glass).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(46.dp), tint = tint) }
}

/** Four bars that move while something plays. They show that sound is on; they are not a measurement of it. */
@Composable
private fun LevelBars(playing: Boolean) {
    val t = rememberInfiniteTransition(label = "bars")
    Row(Modifier.height(30.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(520, 760, 430, 640).forEachIndexed { i, ms ->
            val f by t.animateFloat(0.2f, 1f, infiniteRepeatable(tween(ms), RepeatMode.Reverse), label = "bar$i")
            Box(Modifier.width(6.dp).fillMaxHeight(if (playing) f else 0.15f).clip(RoundedCornerShape(3.dp)).background(if (playing) Color.White else Color(0x55FFFFFF)))
        }
    }
}

@Composable
private fun Progress(modifier: Modifier) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = android.os.SystemClock.elapsedRealtime(); delay(1000) } }
    val pos = AudioRules.position(Media.posMs, Media.posAt, now, Media.speed, Media.playing, Media.durationMs) ?: return
    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x33FFFFFF))) {
            Box(Modifier.fillMaxWidth(pos.toFloat() / Media.durationMs).fillMaxHeight().background(Color.White))
        }
        Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
            Text(AudioRules.clock(pos), fontSize = 13.sp, color = Color(0xCCFFFFFF))
            Spacer(Modifier.weight(1f))
            Text(AudioRules.clock(Media.durationMs), fontSize = 13.sp, color = Color(0xCCFFFFFF))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteRow(modifier: Modifier, say: (String?) -> Unit, askRemove: (Favorites.Item) -> Unit) {
    val scope = rememberCoroutineScope()
    val tiles = Favorites.tiles(Prefs.favorites, Prefs.recentPlays)
    Column(modifier) {
        Text(if (tiles.isEmpty()) "Favorites and recent  ·  tap the heart to keep what is playing" else "Favorites and recent  ·  hold a favorite to remove it", fontSize = 13.sp, lineHeight = 16.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (n in 0 until Favorites.MAX) {
                val t = tiles.getOrNull(n)
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (t != null) Glass else Color(0x0DFFFFFF))
                        .then(if (t == null) Modifier else Modifier.combinedClickable(
                            onClick = { say("Starting ${t.first.query}…"); scope.launch { say(Music.play(Favorites.app(t.first), t.first.query)) } },
                            onLongClick = { if (t.second) askRemove(t.first) },
                        )).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (t != null) {
                        Icon(if (t.second) Icons.Filled.Favorite else Icons.Filled.History, null, Modifier.size(22.dp), tint = if (t.second) Color(0xFFFF7A90) else Color(0xAAFFFFFF))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.first.query, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Favorites.app(t.first).name, fontSize = 12.sp, color = Color(0xAAFFFFFF), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VolumeRow(ctx: Context, modifier: Modifier) {
    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var step by remember { mutableIntStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var muted by remember { mutableStateOf(am.isStreamMute(AudioManager.STREAM_MUSIC)) }
    // the dock's volume buttons and the tablet's own keys change it too
    LaunchedEffect(Unit) { while (true) { step = am.getStreamVolume(AudioManager.STREAM_MUSIC); muted = am.isStreamMute(AudioManager.STREAM_MUSIC); delay(700) } }
    fun set(v: Int) { step = v.coerceIn(0, max); runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) } }
    val panel = remember {
        Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, 0)
            .takeIf { it.resolveActivity(ctx.packageManager) != null }
    }
    Row(modifier.clip(RoundedCornerShape(18.dp)).background(Glass).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        // the speaker is also the mute button
        Box(Modifier.width(64.dp).fillMaxHeight().clip(RoundedCornerShape(18.dp)).clickable {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0); muted = am.isStreamMute(AudioManager.STREAM_MUSIC)
        }, contentAlignment = Alignment.Center) {
            Icon(if (muted || step == 0) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, if (muted) "Sound on" else "Mute", Modifier.size(30.dp), tint = if (muted) Color(0xFFFFB74D) else Color.White)
        }
        // one long strip, a segment per volume step: tap a spot or slide along it
        fun at(x: Float, w: Int) = set(kotlin.math.ceil(x / w.coerceAtLeast(1) * max).toInt())
        Row(Modifier.weight(1f).fillMaxHeight()
            .pointerInput(max) { detectTapGestures { at(it.x, size.width) } }
            .pointerInput(max) { detectHorizontalDragGestures { change, _ -> at(change.position.x, size.width) } },
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 1..max) Box(Modifier.weight(1f).height(26.dp).clip(RoundedCornerShape(5.dp)).background(if (i <= step && !muted) Color.White else Color(0x33FFFFFF)))
        }
        Box(Modifier.width(64.dp).fillMaxHeight().clip(RoundedCornerShape(18.dp)).clickable {
            // the tablet's own equalizer when it has one, else its sound settings
            val ok = panel != null && runCatching { (ctx as? android.app.Activity)?.startActivityForResult(panel, 0) ?: ctx.startActivity(panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (!ok) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Tune, if (panel != null) "Equalizer" else "Sound settings", Modifier.size(26.dp), tint = Color(0xB3FFFFFF))
        }
    }
}

