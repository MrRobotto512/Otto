@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.cardash.app

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The one live map, so a small slot can host it while music has the big slot. */
val LocalRawMap = staticCompositionLocalOf<@Composable (Modifier) -> Unit> { {} }

/** Where the live map should sit right now. Whichever [MapSlot] is on screen reports its position here. */
object MapHost {
    /** True when the layout's panels animate themselves away and back while the map is full screen. */
    var decorMoves by mutableStateOf(false)
    var rect by mutableStateOf<Rect?>(null)
    var corner by mutableStateOf(20.dp)
    /** Extra drawing a style wants on top of the map (HUD brackets etc.). */
    var decor by mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)
}

/**
 * A placeholder for the map. The real map is drawn once, above the layout, and glides to wherever
 * the current slot is, so swapping it between the big and small boxes never tears it down.
 * [inset] leaves room for a border drawn by [modifier].
 */
@Composable
fun MapSlot(modifier: Modifier, corner: Dp = 20.dp, inset: Dp = 0.dp) {
    Box(modifier) {
        Box(
            Modifier.fillMaxSize().padding(inset).onGloballyPositioned {
                val p = it.positionInWindow()
                MapHost.rect = Rect(p.x, p.y, p.x + it.size.width, p.y + it.size.height)
                MapHost.corner = corner
            }
        )
    }
}

/** The map in the music slot. One tap anywhere on it gives the map the big slot back. */
@Composable
fun MiniMap(modifier: Modifier) = MapSlot(modifier, 16.dp, 2.dp)

/** Draws the one live map at the current slot, animating position and size. [origin] is the parent's window position. */
@Composable
fun MapOverlay(origin: Offset, area: androidx.compose.ui.unit.IntSize = androidx.compose.ui.unit.IntSize.Zero) {
    val slot = MapHost.rect ?: return
    // looking for somewhere: the map glides out to the whole area above the dock, and back to its slot afterwards
    val full = Ui.mapFull && area.width > 0
    val target = if (full) Rect(origin.x, origin.y, origin.x + area.width, origin.y + area.height) else slot
    val r by animateRectAsState(target, tween(420), label = "map")
    val corner by androidx.compose.animation.core.animateDpAsState(if (full) 0.dp else MapHost.corner, tween(420), label = "corner")
    val density = LocalDensity.current
    Box(
        Modifier.offset { IntOffset((r.left - origin.x).roundToInt(), (r.top - origin.y).roundToInt()) }
            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
            .clip(RoundedCornerShape(corner)),
    ) {
        MapPanel(Modifier.fillMaxSize())
        if (Ui.mediaFocus) {
            // Catches every touch: the small map is a button, not something to pan around in.
            Box(Modifier.matchParentSize().combinedClickable(onClick = { Ui.mediaFocus = false }, onLongClick = { Apps.openMaps(Otto.app) }))
            Row(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(50)).background(Color(0xD9151920)).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.OpenInFull, null, Modifier.size(14.dp), tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text("Map", fontSize = 13.sp, color = Color.White)
            }
        } else MapHost.decor?.let { decor ->
            // a layout's own panels on the map: Glass slides its own away and back, the others fade
            if (MapHost.decorMoves) decor(this)
            else androidx.compose.animation.AnimatedVisibility(!full, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(tween(450, delayMillis = 150)), exit = androidx.compose.animation.fadeOut(tween(200))) {
                Box(Modifier.fillMaxSize()) { decor(this) }
            }
        }
    }
}
private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Music in the big slot: large album art, title, progress and big controls.
 * [inset] adds a small live map in the corner, for layouts that have no separate music box to put it in.
 */
@Composable
fun NowPlayingBig(modifier: Modifier, inset: Boolean, mapButton: Boolean = true) {
    val ctx = LocalContext.current
    val art = Media.art
    val now = ticker(1000)
    BoxWithConstraints(modifier.background(Color(0xFF0B0D11)).trackSwipe().combinedClickable(onClick = {}, onLongClick = { Apps.openPlayer(ctx) })) {
        val narrow = maxWidth < 480.dp
        // A width cap rather than a fixed width, so the art can shrink when a two-line title needs the height.
        val artMax = (maxWidth - 28.dp) * 0.62f
        if (art != null) Image(art, null, Modifier.matchParentSize().blur(60.dp), contentScale = ContentScale.Crop, alpha = 0.85f)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x73000000), Color(0xE6000000)))))

        val artBox: @Composable (Modifier) -> Unit = { m ->
            val am = m.aspectRatio(1f).clip(RoundedCornerShape(22.dp))
            if (art != null) Image(art, null, am.nowPlaying(art), contentScale = ContentScale.Crop)
            else Box(am.background(Brush.linearGradient(listOf(Color(0x40FFFFFF), Color(0x14FFFFFF)))), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MusicNote, null, Modifier.size(64.dp), tint = Color(0xB3FFFFFF))
            }
        }
        val details: @Composable ColumnScope.(Boolean) -> Unit = { centered ->
            val align = if (centered) Alignment.CenterHorizontally else Alignment.Start
            val app = Apps.all.firstOrNull { it.pkg == Media.pkg }
            if (app != null) Row(Modifier.align(align), verticalAlignment = Alignment.CenterVertically) {
                Image(app.icon, null, Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
                Spacer(Modifier.width(8.dp))
                Text(app.label, fontSize = 14.sp, color = Color(0xFFC3CAD6), maxLines = 1)
            }
            Text(
                Media.title ?: if (Media.hasAccess) "Nothing playing" else "Media",
                fontSize = if (narrow) 22.sp else 32.sp, lineHeight = if (narrow) 27.sp else 38.sp, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.align(align).padding(top = 6.dp),
            )
            Text(
                Media.artist ?: if (Media.hasAccess) "Start something in your music app" else "Allow track info in Settings",
                fontSize = if (narrow) 15.sp else 19.sp, color = Color(0xFFC3CAD6), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(align),
            )
            Waveform(Media.playing, Modifier.fillMaxWidth().height(if (narrow) 30.dp else 44.dp).padding(top = if (narrow) 8.dp else 14.dp), Color(0x99FFFFFF), Color.White, Color.White)
            if (Media.durationMs > 0) {
                val pos = (Media.posMs + if (Media.playing) ((SystemClock.elapsedRealtime() - Media.posAt) * Media.speed).toLong() else 0L).coerceIn(0, Media.durationMs)
                Spacer(Modifier.height(if (narrow) 10.dp else 16.dp))
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(glide(if (now > 0) pos.toFloat() / Media.durationMs else 0f)).fillMaxHeight().background(Color.White))
                }
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(clock(pos), fontSize = 12.sp, color = Color(0xFFAEB7C6))
                    Text(clock(Media.durationMs), fontSize = 12.sp, color = Color(0xFFAEB7C6))
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = if (narrow) 6.dp else 12.dp),
                horizontalArrangement = if (centered) Arrangement.SpaceEvenly else Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                ThumbButton(false, if (narrow) 48 else 60)
                if (!Media.canThumb) RoundIcon(Icons.Filled.SkipPrevious, "Previous", if (narrow) 56 else 68) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                if (Media.canReplay) RoundIcon(Icons.Filled.Replay, "Restart song", if (narrow) 56 else 68) { Media.replay() }
                if (!Media.playing) Box(
                    Modifier.size(if (narrow) 68.dp else 86.dp).clip(CircleShape).background(Color.White).clickable { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (Media.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", Modifier.size(if (narrow) 40.dp else 52.dp), tint = Color(0xFF14171C)) }
                RoundIcon(Icons.Filled.SkipNext, "Next", if (narrow) 56 else 68) { Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
                ThumbButton(true, if (narrow) 48 else 60)
            }
            Row(Modifier.align(align).padding(top = if (narrow) 8.dp else 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (app != null) Pill(Icons.Filled.OpenInNew, "Open ${app.label}") { Apps.launch(ctx, app.pkg) }
                if (mapButton) Pill(Icons.Filled.Map, "Map") { Ui.mediaFocus = false }
            }
        }

        if (narrow) Column(Modifier.fillMaxSize().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            artBox(Modifier.weight(1f, fill = false).widthIn(max = artMax))
            Spacer(Modifier.height(8.dp))
            details(true)
        } else Row(Modifier.fillMaxSize().padding(26.dp), verticalAlignment = Alignment.CenterVertically) {
            artBox(Modifier.weight(0.42f))
            Spacer(Modifier.width(26.dp))
            Column(Modifier.weight(0.58f)) { details(false) }
        }

        if (inset) {
            val shape = RoundedCornerShape(16.dp)
            MiniMap(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(230.dp, 138.dp).clip(shape).border(1.5.dp, Color(0x66FFFFFF), shape))
        }
    }
}

@Composable
private fun Pill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0x29FFFFFF)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = Color.White)
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 15.sp, color = Color.White, maxLines = 1)
    }
}

/**
 * Swipe across a music card to change track: left for the next song, right for the previous one
 * (players with no "previous", such as Pandora radio, ignore the right swipe).
 */
fun Modifier.trackSwipe(): Modifier = composed {
    val ctx = LocalContext.current
    pointerInput(Unit) {
        val need = 70.dp.toPx()
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                if (total <= -need) Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
                else if (total >= need) Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            },
            onHorizontalDrag = { _, dx -> total += dx },
        )
    }
}