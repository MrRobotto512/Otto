package com.cardash.app

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

val Gold = Color(0xFFD9B36A)
val GoldLight = Color(0xFFF3DFA8)

/** Look of a [Dial]: colours of the value arc, face, bezel, ticks and pointer. */
class DialStyle(
    val arc: List<Color>,
    val track: Color,
    val face: List<Color> = emptyList(),
    val bezel: List<Color> = emptyList(),
    val tick: Color = Color(0xFFC9D4EA),
    val tickRed: Color = Color(0xFFFF6B81),
    val pointer: Color? = null,
    val glow: Boolean = true,
    /** Arc thickness as a fraction of the radius. */
    val stroke: Float = 0.075f,
)

object Dials {
    /** Violet → blue → teal → amber → red, no face: the clean arc from the "navigation split" boards. */
    val spectrum = DialStyle(
        arc = listOf(Color(0xFF7B5CFF), Color(0xFF3D8BFF), Color(0xFF2FD3C6), Color(0xFFFFB02E), Color(0xFFFF4D4D)),
        track = Color(0xFF20252F), stroke = 0.12f,
    )

    /** Machined bezel, deep blue face, cool arc ending in red: the "cinematic launcher" dial. */
    val cinematic = DialStyle(
        arc = listOf(Color(0xFF2F6BFF), Color(0xFF27C8F5), Color(0xFF5DE4F0), Color(0xFFFF4D6A)),
        track = Color(0xFF151C2E),
        face = listOf(Color(0xFF1B2540), Color(0xFF0D1220), Color(0xFF070A12)),
        bezel = listOf(Color(0xFF5B6884), Color(0xFF10141F), Color(0xFF8491AD), Color(0xFF10141F), Color(0xFF3B4660), Color(0xFF10141F), Color(0xFF5B6884)),
        pointer = Color.White,
    )

    /** Brushed-gold bezel on midnight blue: the "luxury grand-tourer" dial. */
    val luxe = DialStyle(
        arc = listOf(Color(0xFF9C7A3C), Gold, GoldLight),
        track = Color(0xFF1A2136),
        face = listOf(Color(0xFF1C2440), Color(0xFF10162A), Color(0xFF0A0E1C)),
        bezel = listOf(GoldLight, Color(0xFF6E5527), Gold, Color(0xFF4A3818), GoldLight, Color(0xFF6E5527), Gold, Color(0xFF4A3818), GoldLight),
        tick = Color(0xFFE6D3A3), tickRed = Color(0xFFE38B6B), pointer = GoldLight, glow = false, stroke = 0.05f,
    )

    /** Flat, thin and quiet: for the plain dark styles (Default, Modern). */
    val clean = DialStyle(arc = listOf(Color(0xFF3D8BFF), Color(0xFF7FD4FF)), track = Color(0xFF1C222B), tick = Color(0xFF5B6475), tickRed = Color(0xFFFF6B5E), stroke = 0.06f)

    /** Small gold-bezel dial with fine ticks and a pointer, matching the big Luxe dial. */
    fun luxeMini(color: Color) = DialStyle(
        arc = listOf(color), track = Color(0xFF1A2136), face = listOf(Color(0xFF1C2440), Color(0xFF0C1020)),
        bezel = listOf(GoldLight, Color(0xFF6E5527), Gold, Color(0xFF4A3818), GoldLight),
        tick = Color(0xFFBFA76A), tickRed = Color(0xFFE38B6B), pointer = GoldLight, glow = false, stroke = 0.05f,
    )

    fun ring(color: Color, bezel: List<Color>, face: List<Color>, track: Color) =
        DialStyle(arc = listOf(color), track = track, face = face, bezel = bezel, stroke = 0.11f)
}

/**
 * Round gauge: optional bezel and face, a track, a glowing value arc, tick marks with numerals
 * and a pointer. [content] is drawn in the middle and receives the dial diameter for sizing text.
 */
@Composable
fun Dial(
    frac: Float,
    style: DialStyle,
    modifier: Modifier = Modifier,
    start: Float = 135f,
    sweep: Float = 270f,
    majors: Int = 0,
    minorsPer: Int = 1,
    labelEvery: Int = 1,
    redFrom: Int = Int.MAX_VALUE,
    labelOf: (Int) -> String = { it.toString() },
    content: @Composable ColumnScope.(Dp) -> Unit,
) {
    val f by animateFloatAsState(frac.coerceIn(0f, 1f), tween(300), label = "dial")
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dim = min(maxWidth, maxHeight)
        Canvas(Modifier.size(dim)) {
            val rad = size.minDimension / 2
            val c = center
            var faceR = rad
            if (style.bezel.isNotEmpty()) {
                drawCircle(Brush.sweepGradient(style.bezel, c), rad, c)
                drawCircle(Color(0xFF04050A), rad * 0.962f, c)
                faceR = rad * 0.945f
            }
            if (style.face.isNotEmpty()) drawCircle(Brush.radialGradient(style.face, c, faceR), faceR, c)

            val sw = rad * style.stroke
            val ra = faceR - sw * (if (style.glow) 1.25f else 1.1f)
            val tl = Offset(c.x - ra, c.y - ra)
            val sz = Size(ra * 2, ra * 2)
            val k = sweep / 360f
            val n = style.arc.size
            val stops = Array(n + 1) { i ->
                if (i == n) 1f to style.arc.first() else (if (n == 1) 0f else i * k / (n - 1)) to style.arc[i]
            }
            val brush = Brush.sweepGradient(*stops, center = c)
            rotate(start, c) {
                drawArc(style.track, 0f, sweep, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                if (f > 0.004f) {
                    if (style.glow) for ((w, a) in listOf(2.8f to 0.07f, 2.0f to 0.13f, 1.45f to 0.22f))
                        drawArc(brush, 0f, sweep * f, false, tl, sz, alpha = a, style = Stroke(sw * w, cap = StrokeCap.Round))
                    drawArc(brush, 0f, sweep * f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                }
            }

            fun at(r: Float, deg: Float): Offset {
                val a = Math.toRadians(deg.toDouble())
                return Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
            }

            val tickOuter = ra - sw * 0.85f
            if (majors > 0) {
                val total = majors * minorsPer
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = rad * 0.098f; textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                for (i in 0..total) {
                    val deg = start + sweep * i / total
                    val major = i % minorsPer == 0
                    val m = i / minorsPer
                    val col = if (i >= redFrom * minorsPer) style.tickRed else style.tick
                    val inner = tickOuter - rad * (if (major) 0.075f else 0.038f)
                    drawLine(
                        col.copy(alpha = if (major) 1f else 0.5f), at(tickOuter, deg), at(inner, deg),
                        strokeWidth = rad * (if (major) 0.013f else 0.007f), cap = StrokeCap.Round,
                    )
                    if (major && m % labelEvery == 0) {
                        val p = at(tickOuter - rad * (0.135f + 0.022f * labelOf(m).length), deg)
                        paint.color = col.toArgb()
                        drawContext.canvas.nativeCanvas.drawText(labelOf(m), p.x, p.y + paint.textSize * 0.36f, paint)
                    }
                }
            }
            style.pointer?.let { col ->
                val deg = start + sweep * f
                val p1 = at(ra + sw * 0.7f, deg)
                val p2 = at(tickOuter - rad * 0.1f, deg)
                drawLine(col.copy(alpha = 0.3f), p1, p2, strokeWidth = rad * 0.04f, cap = StrokeCap.Round)
                drawLine(col, p1, p2, strokeWidth = rad * 0.017f, cap = StrokeCap.Round)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content(dim) }
    }
}

/** Small stat tile (formerly a ring gauge); kept under this name for the Luxe layout. */
@Composable
fun MiniDial(label: String, value: String?, unit: String, frac: Float?, style: DialStyle, modifier: Modifier, labelColor: Color = Color(0xFF9FB0D8), majors: Int = 0) =
    BarTile(label, value, unit, frac, style.arc.last(), Bars.luxe, modifier)