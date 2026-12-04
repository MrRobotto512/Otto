package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/**
 * One vehicle's line drawing (driver's side, front to the left) and where its parts are on it,
 * as fractions of the picture's width and height.
 */
private class Art(
    val lines: Int, val fill: Int, val ratio: Float,
    val headlamp: Offset, val taillamp: Offset,
    /** Left, top, right, bottom. */
    val frontDoor: FloatArray, val rearDoor: FloatArray,
    val hood: Pair<Offset, Offset>, val tailgate: Pair<Offset, Offset>,
)

private val ARMADA = Art(
    R.drawable.car_armada_lines, R.drawable.car_armada_fill, 1500f / 607f,
    headlamp = Offset(0.070f, 0.46f), taillamp = Offset(0.945f, 0.44f),
    frontDoor = floatArrayOf(0.305f, 0.36f, 0.520f, 0.76f), rearDoor = floatArrayOf(0.520f, 0.36f, 0.665f, 0.76f),
    hood = Offset(0.045f, 0.375f) to Offset(0.245f, 0.335f), tailgate = Offset(0.930f, 0.11f) to Offset(0.962f, 0.53f),
)

private val QX56 = Art(
    R.drawable.car_qx56_lines, R.drawable.car_qx56_fill, 1500f / 598f,
    headlamp = Offset(0.080f, 0.49f), taillamp = Offset(0.935f, 0.43f),
    frontDoor = floatArrayOf(0.300f, 0.35f, 0.517f, 0.75f), rearDoor = floatArrayOf(0.517f, 0.35f, 0.722f, 0.75f),
    hood = Offset(0.045f, 0.375f) to Offset(0.255f, 0.31f), tailgate = Offset(0.895f, 0.11f) to Offset(0.962f, 0.42f),
)

/**
 * The selected vehicle as a line drawing in its paint colour.
 * Lamps and doors are only lit or marked from readings; with nothing read the drawing stays plain.
 */
@Composable
fun TruckDrawing(car: Car, body: BodyData?, modifier: Modifier) {
    val art = if (car.id == "qx56") QX56 else ARMADA
    Box(modifier.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().aspectRatio(art.ratio)) {
            Image(painterResource(art.fill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(car.body.copy(alpha = 0.30f)))
            Image(painterResource(art.lines), car.name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(Color(0xFFA9B4C6)))
            if (body != null) Canvas(Modifier.matchParentSize()) {
                val w = size.width; val h = size.height
                fun p(o: Offset) = Offset(o.x * w, o.y * h)
                val open = body.open
                fun door(r: FloatArray, isOpen: Boolean) {
                    if (!isOpen) return
                    val o = Offset(r[0] * w, r[1] * h); val sz = Size((r[2] - r[0]) * w, (r[3] - r[1]) * h)
                    drawRoundRect(Warn.copy(alpha = 0.25f), o, sz, CornerRadius(w * 0.01f))
                    drawRoundRect(Warn, o, sz, CornerRadius(w * 0.01f), style = Stroke(w * 0.005f))
                }
                door(art.frontDoor, body.driverDoorOpen)
                door(art.rearDoor, "Rear left door" in open)
                if ("Hood" in open) drawLine(Warn, p(art.hood.first), p(art.hood.second), w * 0.010f, cap = StrokeCap.Round)
                if ("Tailgate" in open) drawLine(Warn, p(art.tailgate.first), p(art.tailgate.second), w * 0.010f, cap = StrokeCap.Round)

                if (body.headlightsOn || body.highBeamsOn) {
                    val c = p(art.headlamp)
                    val reach = w * (if (body.highBeamsOn) 0.30f else 0.18f)
                    val beam = Path().apply { moveTo(c.x, c.y); lineTo(c.x - reach, c.y - h * 0.10f); lineTo(c.x - reach, c.y + h * 0.22f); close() }
                    drawPath(beam, Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFFFFE9A8).copy(alpha = 0.40f)), c.x - reach, c.x))
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE9A8), Color(0xFFFFE9A8).copy(alpha = 0f)), c, w * 0.045f), w * 0.045f, c)
                    val t = p(art.taillamp)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFE5484D), Color(0xFFE5484D).copy(alpha = 0f)), t, w * 0.035f), w * 0.035f, t)
                }
                if (body.leftTurn) {
                    drawCircle(Color(0xFFFFA726), w * 0.012f, p(art.headlamp) + Offset(w * 0.012f, h * 0.06f))
                    drawCircle(Color(0xFFFFA726), w * 0.012f, p(art.taillamp) + Offset(0f, h * 0.07f))
                }
            }
        }
    }
}
