package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Vehicle page's one look (docs/CHECKS.md 5j, "Look"): one flat panel with a hairline edge, four type sizes
 * (title 24, value 24, body 15, label 12), white values with grey units, and colour only for a warning.
 */
object Look {
    val Panel: Color get() = tc(0xFF171B20)
    val Edge: Color get() = tc(0xFF252A31)
    val Chosen: Color get() = if (Theme.alt) Theme.Green else Color(0xFF232A32)
    val Soft: Color get() = tc(0xFFD5DAE1)
    val Shape: RoundedCornerShape get() = RoundedCornerShape(when (Prefs.look) { 1 -> 20.dp; 2 -> 6.dp; else -> 12.dp })
}

/** A thin outline in the theme's line colour. */
fun Modifier.vborder(shape: androidx.compose.ui.graphics.Shape): Modifier = border(1.5.dp, Theme.Line, shape)

fun Modifier.vpanel(edge: Color = Look.Edge): Modifier =
    // the Green theme uses filled blocks: an outline only where a check has coloured it. Olive keeps thin outlines.
    if (Theme.blocks && edge == Look.Edge) clip(Look.Shape).background(Look.Panel)
    else clip(Look.Shape).background(Look.Panel).border(1.dp, edge, Look.Shape)

/** Amber or red when the health check of one of these names says so right now; white otherwise. */
fun checkTone(d: VehicleData, vararg names: String): Color =
    if (!Obd.live) Color.White else checks(d).firstOrNull { it.name in names && (it.color == Warn || it.color == Bad) }?.color ?: Color.White

/** A reading: its name, the value, the unit, then either its last minute as a line or how full it is as a straight bar. */
@Composable
fun VTile(label: String, value: String?, unit: String, modifier: Modifier, tone: Color = Color.White, labelLines: Int = 1, share: Float? = null, series: Series? = null, limit: String? = null, onClick: (() -> Unit)? = null) {
    Column(modifier.vpanel().clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(label, fontSize = 12.sp, lineHeight = 15.sp, color = Dim, minLines = labelLines, maxLines = labelLines, overflow = TextOverflow.Ellipsis)
        Row {
            Text(value ?: "—", fontSize = 24.sp, fontWeight = if (value == null) FontWeight.Normal else FontWeight.SemiBold, color = if (value == null) Dim else tone, maxLines = 1, modifier = Modifier.alignByBaseline())
            Text(" $unit", fontSize = 12.sp, color = Dim, modifier = Modifier.alignByBaseline(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (limit != null) Text(limit, fontSize = 11.sp, color = tc(0xFF6C7582), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (series != null) {
            val tick = Obd.histTick
            Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)) {
                val pts = series.ordered()
                if (tick < 0 || value == null || pts.size < 2) return@Canvas
                val lo = pts.min()
                val span = (pts.max() - lo).takeIf { it > 1e-3f } ?: 1f
                val dx = size.width / (series.size - 1)
                val x0 = size.width - dx * (pts.size - 1)
                fun y(v: Float) = size.height - (v - lo) / span * size.height * 0.84f - size.height * 0.08f
                val line = Path()
                pts.forEachIndexed { i, v -> if (i == 0) line.moveTo(x0, y(v)) else line.lineTo(x0 + i * dx, y(v)) }
                drawPath(line, tc(0xFF7C8794), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(tone, 2.6.dp.toPx(), Offset(size.width - 2.6.dp.toPx(), y(pts.last())))
            }
        } else Spacer(Modifier.weight(1f))
        if (share != null) Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Look.Edge)) {
            Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().background(tone))
        }
    }
}

/** A row that leads somewhere: what it opens, a short note, and a chevron. */
@Composable
fun VLink(title: String, note: String, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.vpanel().clickable(onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(note, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 12.dp))
        Icon(Icons.Filled.ChevronRight, null, tint = Dim)
    }
}

/** A quiet two-or-more-way switch between views of one section. */
@Composable
fun VSwitch(options: List<String>, chosen: Int, pick: (Int) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Look.Edge, RoundedCornerShape(10.dp))) {
        options.forEachIndexed { i, name ->
            Box(Modifier.background(if (i == chosen) Look.Chosen else Color.Transparent).clickable { pick(i) }.padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text(name, fontSize = 15.sp, fontWeight = if (i == chosen) FontWeight.Medium else FontWeight.Normal, color = if (i == chosen) Color.White else Dim)
            }
        }
    }
}

/** An engine in outline, for the rail: the icon set has none, and a gear there repeated the dock's Settings. */
val EngineIcon: ImageVector by lazy {
    val nodes = PathParser().parsePathString("M7,4V6H10V8H7L5,10V13H3V10H1V18H3V15H5V18H8L10,20H18V16H20V19H23V9H20V12H18V8H12V6H15V4H7Z").toNodes()
    ImageVector.Builder("Engine", 24.dp, 24.dp, 24f, 24f).addPath(nodes, fill = SolidColor(Color.White)).build()
}

/** A reading as the themes' mockups draw it: its name, then the figure large, with a line under it when there is something to add. */
@Composable
fun VBig(label: String, value: String?, unit: String, modifier: Modifier, tone: Color = Color.White, note: String? = null, size: Int = 32, onClick: (() -> Unit)? = null) {
    Column(modifier.vpanel().clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        Text(label, fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // the unit sits on the figure's own baseline, whatever the size; a missing figure is a light dash, not a heavy bar
        Row {
            Text(value ?: "—", fontSize = size.sp, lineHeight = (size + 2).sp, fontWeight = if (value == null) FontWeight.Normal else FontWeight.Bold, fontFamily = Type.numerals, color = if (value == null) Dim else tone, maxLines = 1, modifier = Modifier.alignByBaseline())
            Text(" $unit", fontSize = 13.sp, color = Dim, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
        if (note != null) Text(note, fontSize = 11.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
