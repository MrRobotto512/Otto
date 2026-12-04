package com.cardash.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/*
 * Motion shared by the whole dashboard. Each piece is short and settles: nothing here keeps moving once it has
 * said what it has to say, except the road, which moves only while the truck does.
 */

/** A screen that comes over the dashboard (Apps, Vehicle, Settings): rises a little and fades in, and leaves faster than it came. */
@Composable
fun Arrive(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = fadeIn(tween(170)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 16 } + scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.985f),
        exit = fadeOut(tween(120)) + slideOutVertically(tween(150)) { it / 28 },
    ) { content() }
}

/** A card that pops into place each time [key] changes: a touch small, then just past full size, then still. */
@Composable
fun Modifier.popIn(key: Any?): Modifier {
    val a = remember { Animatable(0f) }
    LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 380f)) }
    return graphicsLayer { val s = 0.88f + 0.12f * a.value; scaleX = s; scaleY = s; alpha = a.value.coerceIn(0f, 1f) }
}

/** A warning dropping in from the top edge. An urgent one lands harder and bounces once. */
@Composable
fun Modifier.dropIn(key: Any?, urgent: Boolean): Modifier {
    val y = remember { Animatable(-1f) }
    LaunchedEffect(key) { y.snapTo(-1f); y.animateTo(0f, spring(dampingRatio = if (urgent) 0.45f else 0.85f, stiffness = if (urgent) 300f else 420f)) }
    return graphicsLayer { translationY = y.value * 140.dp.toPx(); alpha = (1f + y.value).coerceIn(0f, 1f) }
}

/** 1 at rest. For an urgent warning it dips and returns six times (about four and a half seconds), then stays at 1. */
@Composable
fun urgentPulse(key: Any?, on: Boolean): Float {
    val a = remember { Animatable(1f) }
    LaunchedEffect(key, on) { a.snapTo(1f); if (on) repeat(6) { a.animateTo(0.25f, tween(380)); a.animateTo(1f, tween(380)) } }
    return a.value
}

/**
 * How far along one dash-and-gap the lane markings have moved, 0 to 1, following road speed: slow at a crawl, quick
 * on the highway, and held where it is when stopped. No frames are drawn for it while the truck is still.
 */
@Composable
fun roadPhase(kmh: Float): State<Float> {
    val v = rememberUpdatedState(kmh)
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        snapshotFlow { v.value > 1f }.collectLatest { moving ->
            if (moving) {
                var last = 0L
                while (true) withFrameNanos { t ->
                    if (last != 0L) {
                        // one dash and gap stands for about 12 m of road; capped so the dashes never strobe
                        val perSec = (v.value / 3.6f / 12f).coerceIn(0.15f, 3.2f)
                        phase.floatValue = (phase.floatValue + (t - last) / 1e9f * perSec) % 1f
                    }
                    last = t
                }
            }
        }
    }
    return phase
}

/** Three rings spreading out once from the middle, for a moment worth marking (arriving, a fill-up). */
@Composable
fun Rings(key: Any?, color: Color, modifier: Modifier) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, tween(1500, easing = LinearOutSlowInEasing)) }
    Canvas(modifier) {
        val r = size.minDimension * 0.62f
        for (i in 0..2) {
            val p = ((a.value - i * 0.16f) / 0.68f).coerceIn(0f, 1f)
            if (p > 0f && p < 1f) drawCircle(color.copy(alpha = 0.7f * (1f - p)), r * (0.15f + 0.85f * p), style = Stroke(5.dp.toPx() * (1f - p) + 1f))
        }
    }
}

/** A new instruction (the next turn) slides in from the right a short way and firms up, each time [key] changes. */
@Composable
fun Modifier.stepIn(key: Any?): Modifier {
    val a = remember { Animatable(1f) }
    LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
    return graphicsLayer { translationX = (1f - a.value) * 28.dp.toPx(); alpha = 0.35f + 0.65f * a.value }
}

/** A bar's length moving smoothly between once-a-second updates. A big change (a new song, a new turn) is taken at once. */
@Composable
fun glide(target: Float): Float {
    val a = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (kotlin.math.abs(target - a.value) > 0.08f) a.snapTo(target)
        else a.animateTo(target, tween(1000, easing = androidx.compose.animation.core.LinearEasing))
    }
    return a.value
}

/**
 * For album art: a new cover fades up instead of snapping in, and while music is playing three small bars move in
 * the bottom corner. The bars are a pattern, not the real sound. Only this picture is redrawn for them.
 */
@Composable
fun Modifier.nowPlaying(art: Any?): Modifier {
    val fade = remember { Animatable(1f) }
    LaunchedEffect(art) { fade.snapTo(0.25f); fade.animateTo(1f, tween(420)) }
    val beat = if (Media.playing) androidx.compose.animation.core.rememberInfiniteTransition(label = "eq")
        .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "t") else null
    return graphicsLayer { alpha = fade.value }.drawWithContent {
        drawContent()
        val t = beat?.value ?: return@drawWithContent
        val w = size.minDimension
        val bw = w * 0.05f
        val x0 = w * 0.09f
        val y0 = size.height - w * 0.09f
        drawRoundRect(Color(0x99000000), androidx.compose.ui.geometry.Offset(x0 - bw * 0.8f, y0 - w * 0.24f), androidx.compose.ui.geometry.Size(bw * 6.6f, w * 0.24f + bw * 0.8f), androidx.compose.ui.geometry.CornerRadius(bw))
        for (i in 0..2) {
            val h = w * 0.20f * (0.3f + 0.7f * kotlin.math.abs(kotlin.math.sin(t * 2f * Math.PI.toFloat() * (if (i == 1) 2 else 1) + i * 1.9f)))
            drawRoundRect(Color.White, androidx.compose.ui.geometry.Offset(x0 + i * bw * 1.9f, y0 - h), androidx.compose.ui.geometry.Size(bw * 1.2f, h), androidx.compose.ui.geometry.CornerRadius(bw * 0.5f))
        }
    }
}
