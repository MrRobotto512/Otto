package com.cardash.app

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Look of the straight gauges: a big digital number over a horizontal bar. No round dials anywhere. */
class BarStyle(
    /** Colours along the bar, low to high. */
    val colors: List<Color>,
    val track: Color,
    val red: Color = Color(0xFFFF5A4D),
    val text: Color = Color.White,
    val label: Color = Color(0xFF8B94A1),
    val accent: Color = Color(0xFF8B94A1),
    /** 0 = one smooth bar; otherwise that many separate blocks. */
    val segments: Int = 0,
    val glow: Boolean = false,
    val barDp: Int = 10,
    val weight: FontWeight = FontWeight.SemiBold,
    val numFamily: FontFamily? = null,
    val family: FontFamily? = null,
    val tileBg: Color = Color(0xFF14181E),
    val corner: Int = 14,
)

object Bars {
    val clean = BarStyle(
        colors = listOf(Color(0xFF3D8BFF), Color(0xFF7FD4FF)), track = Color(0xFF1C222B), barDp = 8, weight = FontWeight.Light,
    )
    val neon = BarStyle(
        colors = listOf(NeonCyan, Color(0xFF4F8DFF), NeonPurple, NeonPink), track = Color(0xFF171C33), red = Color(0xFFFF6B8E),
        label = Color(0xFF9FB0E8), accent = NeonCyan, segments = 36, glow = true, barDp = 16, tileBg = Color(0xCC0C0F1F),
    )
    val spectrum = BarStyle(
        colors = listOf(Color(0xFF7B5CFF), Color(0xFF3D8BFF), Color(0xFF2FD3C6), Color(0xFFFFB02E)), track = Color(0xFF20252F),
        label = Color(0xFFAEB7C6), accent = Color(0xFFAEB7C6), glow = true, barDp = 12,
    )
    val cinematic = BarStyle(
        colors = listOf(Color(0xFF2F6BFF), Color(0xFF27C8F5), Color(0xFF5DE4F0)), track = Color(0xFF151C2E), red = Color(0xFFFF4D6A),
        label = Color(0xFFAFC4EA), accent = Color(0xFF5DE4F0), glow = true, barDp = 12, weight = FontWeight.Bold, tileBg = Color(0xFF111A2E),
    )
    val luxe = BarStyle(
        colors = listOf(Color(0xFF9C7A3C), Gold, GoldLight), track = Color(0xFF1A2136), red = Color(0xFFE38B6B), text = Color(0xFFFFF6DF),
        label = Color(0xFFCDBE96), accent = Gold, barDp = 5, weight = FontWeight.Normal, numFamily = FontFamily.Serif, family = FontFamily.Serif,
        tileBg = Color(0xFF141B30), corner = 10,
    )
}

private fun colorAt(colors: List<Color>, t: Float): Color {
    if (colors.size == 1) return colors[0]
    val x = t.coerceIn(0f, 1f) * (colors.size - 1)
    val i = x.toInt().coerceAtMost(colors.size - 2)
    return lerp(colors[i], colors[i + 1], x - i)
}

/** Horizontal level bar, smooth or segmented per the style. [redFrom] marks where the bar turns to the warning colour. */
@Composable
fun LevelBar(frac: Float?, s: BarStyle, modifier: Modifier, color: Color? = null, redFrom: Float = 2f, heightDp: Int = s.barDp) {
    val f by animateFloatAsState((frac ?: 0f).coerceIn(0f, 1f), tween(250), label = "bar")
    Canvas(modifier.height(heightDp.dp)) {
        val h = size.height
        val w = size.width
        fun col(t: Float) = if (t >= redFrom) s.red else color ?: colorAt(s.colors, t / redFrom.coerceAtMost(1f))
        if (s.segments > 0) {
            // fewer blocks on short bars so they never get thinner than a few pixels
            val n = min(s.segments, (w / (h * 0.55f)).toInt().coerceAtLeast(6))
            val slot = w / n
            val bw = slot * 0.72f
            val lit = (f * n).roundToInt()
            for (i in 0 until n) {
                val t = (i + 0.5f) / n
                val c = col(t)
                val x = i * slot + (slot - bw) / 2
                if (i < lit) {
                    if (s.glow) drawRect(c.copy(alpha = 0.22f), Offset(x - bw * 0.25f, -h * 0.25f), Size(bw * 1.5f, h * 1.5f))
                    drawRect(c, Offset(x, 0f), Size(bw, h))
                } else drawRect(c.copy(alpha = 0.16f), Offset(x, 0f), Size(bw, h))
            }
        } else {
            val r = CornerRadius(h / 2, h / 2)
            drawRoundRect(s.track, Offset.Zero, Size(w, h), r)
            if (redFrom < 1f) drawRoundRect(s.red.copy(alpha = 0.28f), Offset(w * redFrom, 0f), Size(w * (1f - redFrom), h), r)
            if (f > 0.004f) {
                val brush = if (color != null) Brush.horizontalGradient(listOf(color.copy(alpha = 0.75f), color), 0f, w)
                else Brush.horizontalGradient(s.colors + (if (redFrom < 1f) listOf(s.red) else emptyList()), 0f, w)
                if (s.glow) drawRoundRect(brush, Offset(0f, -h * 0.45f), Size(w * f, h * 1.9f), CornerRadius(h, h), alpha = 0.2f)
                drawRoundRect(brush, Offset.Zero, Size(w * f, h), r)
            }
        }
    }
}

/** RPM bar with a 0–8 (×1000) scale underneath and a redline zone from 7. */
@Composable
fun RpmBar(rpm: Float?, s: BarStyle, modifier: Modifier = Modifier) {
    Column(modifier) {
        val car = Cars.current
        val top = car.rpmMax / 1000
        LevelBar((rpm ?: 0f) / car.rpmMax, s, Modifier.fillMaxWidth(), redFrom = car.redline.toFloat() / car.rpmMax)
        Canvas(Modifier.fillMaxWidth().height(22.dp)) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 13.dp.toPx(); textAlign = Paint.Align.CENTER
                typeface = if (s.family == FontFamily.Serif) Typeface.SERIF else Typeface.DEFAULT_BOLD
            }
            for (i in 0..top) {
                val x = (size.width * i / top.toFloat()).coerceIn(paint.textSize * 0.35f, size.width - paint.textSize * 0.35f)
                val c = if (i * 1000 >= car.redline) s.red else s.label
                val tx = size.width * i / top.toFloat()
                drawLine(c.copy(alpha = 0.7f), Offset(tx, 2.dp.toPx()), Offset(tx, 6.dp.toPx()), 1.5.dp.toPx())
                paint.color = c.toArgb()
                drawContext.canvas.nativeCanvas.drawText("$i", x, 20.dp.toPx(), paint)
            }
        }
    }
}

/**
 * The main readout: a large digital speed, its unit, and the RPM bar. Sizes itself to whatever
 * box it is given. [below] adds extra lines under the bar.
 */
@Composable
fun SpeedBlock(
    kmh: Float?, rpm: Float?, source: String, s: BarStyle, modifier: Modifier,
    below: (@Composable ColumnScope.() -> Unit)? = null,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val roomy = maxHeight > 200.dp
        // As large as the box allows once the unit line, the bar and its scale have their room.
        val num = min(maxWidth.value * 0.40f, (maxHeight.value - if (roomy) 62f else 36f) / 1.42f).coerceIn(44f, 150f)
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                kmh?.let { Fmt.speed(it).toString() } ?: "–", fontSize = num.sp, lineHeight = (num * 1.04f).sp,
                fontWeight = s.weight, fontFamily = s.numFamily, color = s.text, maxLines = 1,
                style = if (s.glow) TextStyle(shadow = Shadow(s.colors.first().copy(alpha = 0.7f), Offset.Zero, num * 0.35f)) else TextStyle.Default,
            )
            Text(
                Fmt.speedUnit + if (source.isNotEmpty()) "  ·  $source" else "",
                fontSize = (num * 0.17f).coerceIn(16f, 20f).sp, color = s.accent, fontFamily = s.family, maxLines = 1,
            )
            Spacer(Modifier.height((num * 0.10f).dp))
            RpmBar(rpm, s, Modifier.fillMaxWidth())
            if (roomy) Text(
                rpm?.let { String.format(Locale.US, "%,d rpm", it.roundToInt()) } ?: "rpm ×1000",
                fontSize = 16.sp, color = s.label, fontFamily = s.family, maxLines = 1,
            )
            below?.invoke(this)
        }
    }
}

/** Small stat with a level bar: replaces the old ring gauges. */
@Composable
fun BarTile(label: String, value: String?, unit: String, frac: Float?, color: Color, s: BarStyle, modifier: Modifier) {
    val shape = RoundedCornerShape(s.corner.dp)
    Column(
        modifier.padding(3.dp).clip(shape).background(s.tileBg).border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, fontSize = 15.sp, color = s.label, fontFamily = s.family, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value ?: "—", fontSize = 24.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, fontFamily = s.numFamily,
                color = if (value == null) s.label else s.text, maxLines = 1,
                style = if (s.glow && value != null) TextStyle(shadow = Shadow(color.copy(alpha = 0.7f), Offset.Zero, 14f)) else TextStyle.Default,
            )
            Text(" $unit", fontSize = 15.sp, color = color, fontFamily = s.family, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        LevelBar(frac, s, Modifier.fillMaxWidth(), color = color, heightDp = (s.barDp * 0.6f).roundToInt().coerceIn(4, 8))
    }
}
