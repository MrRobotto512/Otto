package com.cardash.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

private val OttoA: Color get() = if (Theme.green) Color(0xFF2E7D5B) else Color(0xFF4F8DFF)
private val OttoB: Color get() = if (Theme.green) Theme.Green else Color(0xFF9B5CFF)
private val OttoC: Color get() = if (Theme.green) Theme.Mint else Color(0xFF22E4FF)

/** Mic button for the dock, in Otto's colours; the icon shows what he is doing. */
@Composable
fun OttoButton() {
    val active = Otto.state != Otto.State.IDLE
    // while Otto is doing something the button breathes, so a glance at the dock shows he is awake
    val beat = if (active) rememberInfiniteTransition(label = "mic").animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "beat").value else 0f
    Box(
        Modifier.padding(horizontal = 6.dp).size(54.dp).graphicsLayer { val s = 1f + 0.07f * beat; scaleX = s; scaleY = s }.clip(CircleShape)
            .background(Brush.linearGradient(if (active) listOf(OttoC, OttoB) else listOf(OttoA, OttoB)))
            .clickable { Otto.toggle() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when (Otto.state) {
                Otto.State.THINKING -> Icons.Filled.MoreHoriz
                Otto.State.SPEAKING -> Icons.Filled.GraphicEq
                else -> Icons.Filled.Mic
            },
            "Talk to Otto", Modifier.size(30.dp), tint = Color.White,
        )
    }
}

/** Floating conversation card: what Otto heard, what he said, and an orb showing what he's doing. */
@Composable
fun OttoPanel(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier.popIn(Unit).padding(bottom = 12.dp).widthIn(max = 760.dp).fillMaxWidth(0.8f)
            .shadow(24.dp, shape).clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xF71A1F2E), Color(0xF70D1019))))
            .border(1.5.dp, Brush.linearGradient(listOf(OttoC.copy(alpha = 0.8f), OttoB.copy(alpha = 0.8f))), shape)
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Orb(Modifier.size(70.dp).clip(CircleShape).clickable { Otto.toggle() })
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when (Otto.state) {
                    Otto.State.LISTENING -> "Listening…"
                    Otto.State.THINKING -> "Thinking…"
                    Otto.State.SPEAKING -> "Otto"
                    Otto.State.IDLE -> "Otto  ·  tap the orb to talk"
                },
                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OttoC, maxLines = 1,
            )
            if (Otto.heard.isNotBlank()) Text(
                "“${Otto.heard}”", fontSize = 15.sp, fontStyle = FontStyle.Italic, color = Color(0xFFAEB7C6),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (Otto.reply.isNotBlank()) {
                // Never cut a reply off: shrink the type for longer ones, and page anything too long for one card.
                val pages = remember(Otto.reply) { ottoPages(Otto.reply) }
                var page by remember(Otto.reply) { mutableIntStateOf(0) }
                val text = pages[page.coerceIn(0, pages.size - 1)]
                val size = when { text.length <= 110 -> 19; text.length <= 220 -> 17; else -> 15 }
                Text(text, fontSize = size.sp, lineHeight = (size * 1.3f).sp, color = Color.White, modifier = Modifier.padding(top = 2.dp))
                if (pages.size > 1) PagerBar(page, pages.size) { page = it }
            } else if (Otto.state == Otto.State.LISTENING && Otto.heard.isBlank()) Text(
                "Try “take me to the nearest gas station” or “how's the car doing?”", fontSize = 15.sp, color = Color(0xFF8B94A1),
            )
        }
        Box(Modifier.size(44.dp).clip(CircleShape).clickable { Otto.close() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, "Close", tint = Color(0xFF8B94A1))
        }
    }
}

@Composable
private fun Orb(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "orb")
    val pulse by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "spin")
    val state = Otto.state
    // the orb swells with the driver's voice while listening
    val loud by androidx.compose.animation.core.animateFloatAsState(if (state == Otto.State.LISTENING) Otto.level else 0f, tween(110), label = "loud")
    Canvas(modifier) {
        val r = size.minDimension / 2
        val core = when (state) {
            Otto.State.LISTENING -> 0.46f + 0.30f * loud + 0.05f * pulse
            Otto.State.SPEAKING -> 0.50f + 0.04f * pulse
            Otto.State.THINKING -> 0.52f
            Otto.State.IDLE -> 0.56f
        }
        drawCircle(Brush.radialGradient(listOf(OttoB.copy(alpha = 0.55f), Color.Transparent), center, r), r)
        if (state != Otto.State.IDLE) drawCircle(OttoC.copy(alpha = 0.22f * (1f - pulse)), r * (0.7f + 0.3f * pulse))
        drawCircle(Brush.sweepGradient(listOf(OttoC, OttoA, OttoB, if (Theme.green) Theme.Text else Color(0xFFFF5CC8), OttoC), center), r * core)
        // speaking: a ring of bars rising and falling like a voice (a pattern, not the real sound)
        if (state == Otto.State.SPEAKING) for (i in 0 until 20) {
            val ang = Math.toRadians(i * 18.0)
            val ph = Math.toRadians(spin.toDouble())
            val up = (0.5 + 0.5 * sin(ph * 3 + i * 1.7) * cos(ph * 2 + i * 0.6)).toFloat().coerceIn(0.08f, 1f)
            val a0 = r * (core + 0.10f); val a1 = a0 + r * 0.30f * up
            drawLine(OttoC.copy(alpha = 0.85f), Offset(center.x + a0 * cos(ang).toFloat(), center.y + a0 * sin(ang).toFloat()), Offset(center.x + a1 * cos(ang).toFloat(), center.y + a1 * sin(ang).toFloat()), r * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        // thinking: an arc chasing itself round the orb
        if (state == Otto.State.THINKING) drawArc(OttoC, spin * 2, 110f, false, Offset(center.x - r * 0.8f, center.y - r * 0.8f), androidx.compose.ui.geometry.Size(r * 1.6f, r * 1.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        // a highlight that orbits, faster while thinking
        val a = Math.toRadians((if (state == Otto.State.THINKING) spin * 2 else spin).toDouble())
        drawCircle(
            Color.White.copy(alpha = 0.55f), r * 0.13f,
            Offset(center.x + r * core * 0.55f * cos(a).toFloat(), center.y + r * core * 0.55f * sin(a).toFloat()),
        )
    }
}

/** Splits a long reply at sentence ends into card-sized pages. */
private fun ottoPages(reply: String, limit: Int = 340): List<String> {
    if (reply.length <= limit) return listOf(reply)
    val out = ArrayList<String>()
    val cur = StringBuilder()
    for (part in reply.split(Regex("(?<=[.!?;])\\s+"))) {
        var piece = part
        // a single run-on sentence longer than a page is broken at spaces
        while (piece.length > limit) {
            val cut = piece.lastIndexOf(' ', limit).takeIf { it > 0 } ?: limit
            if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
            out += piece.substring(0, cut)
            piece = piece.substring(cut).trim()
        }
        if (cur.length + piece.length + 1 > limit && cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
        if (cur.isNotEmpty()) cur.append(' ')
        cur.append(piece)
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}
