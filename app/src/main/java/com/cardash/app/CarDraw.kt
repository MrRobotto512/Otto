package com.cardash.app

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * One vehicle's line drawings and where its parts are on them, as fractions of each picture's width and height.
 * Both pictures are stored with the front to the left: the side view is the driver's side, and in the view from
 * above the driver's side is the lower edge. On screen the view from above is turned to point up ([TruckFromAbove]),
 * which puts the driver on the left; its marks are still worked out on the stored picture and turn with it.
 */
private class Art(
    val lines: Int, val fill: Int, val ratio: Float,
    val headlamp: Offset, val taillamp: Offset,
    /** Left, top, right, bottom. */
    val frontDoor: FloatArray, val rearDoor: FloatArray,
    val hood: Pair<Offset, Offset>, val tailgate: Pair<Offset, Offset>,
    val topLines: Int, val topFill: Int, val topRatio: Float,
    /** From above: the front door's hinge, the pillar between the doors, the back of the rear door. */
    val topDoors: FloatArray,
    /** From above: the passenger's and the driver's side of the body. */
    val topSides: FloatArray,
    /** From above: the hood as left, top, right, bottom; and how far back the tailgate and the lamps are. */
    val topHood: FloatArray, val topRear: Float, val topLampFront: Float, val topLampRear: Float,
)

private val ARMADA = Art(
    R.drawable.car_armada_lines, R.drawable.car_armada_fill, 1500f / 607f,
    headlamp = Offset(0.070f, 0.46f), taillamp = Offset(0.945f, 0.44f),
    frontDoor = floatArrayOf(0.305f, 0.36f, 0.520f, 0.76f), rearDoor = floatArrayOf(0.520f, 0.36f, 0.665f, 0.76f),
    hood = Offset(0.045f, 0.375f) to Offset(0.245f, 0.335f), tailgate = Offset(0.930f, 0.11f) to Offset(0.962f, 0.53f),
    topLines = R.drawable.car_armada_top_lines, topFill = R.drawable.car_armada_top_fill, topRatio = 1500f / 729f,
    topDoors = floatArrayOf(0.320f, 0.523f, 0.710f), topSides = floatArrayOf(0.098f, 0.900f),
    topHood = floatArrayOf(0.063f, 0.20f, 0.235f, 0.79f), topRear = 0.962f, topLampFront = 0.050f, topLampRear = 0.962f,
)

private val QX56 = Art(
    R.drawable.car_qx56_lines, R.drawable.car_qx56_fill, 1500f / 598f,
    headlamp = Offset(0.080f, 0.49f), taillamp = Offset(0.935f, 0.43f),
    frontDoor = floatArrayOf(0.300f, 0.35f, 0.517f, 0.75f), rearDoor = floatArrayOf(0.517f, 0.35f, 0.722f, 0.75f),
    hood = Offset(0.045f, 0.375f) to Offset(0.255f, 0.31f), tailgate = Offset(0.895f, 0.11f) to Offset(0.962f, 0.42f),
    topLines = R.drawable.car_qx56_top_lines, topFill = R.drawable.car_qx56_top_fill, topRatio = 1500f / 716f,
    topDoors = floatArrayOf(0.313f, 0.523f, 0.710f), topSides = floatArrayOf(0.100f, 0.905f),
    topHood = floatArrayOf(0.047f, 0.20f, 0.233f, 0.80f), topRear = 0.955f, topLampFront = 0.060f, topLampRear = 0.955f,
)

private val LINE = Color(0xFFA9B4C6)
private val LAMP = Color(0xFFFFE9A8)
private val TAIL = Color(0xFFE5484D)
private val AMBER = Color(0xFFFFA726)

/**
 * The selected vehicle as a line drawing in its paint colour, one view at a time.
 * The side view is the resting one. The view from above takes over while something is open or a turn signal
 * is on, because only it shows both sides, and stays a few seconds after so it does not flip with each blink.
 * A tap switches by hand until the vehicle next reports a change.
 * Lamps and doors are only lit or marked from readings; with nothing read the drawings stay plain.
 */
@Composable
fun TruckDrawing(car: Car, body: BodyData?, modifier: Modifier) {
    val art = if (car.id == "qx56") QX56 else ARMADA
    val needsTop = body != null && (body.open.isNotEmpty() || body.leftTurn || body.rightTurn)
    var auto by remember(car.id) { mutableStateOf(false) }
    var byHand by remember(car.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(needsTop) {
        if (needsTop) { byHand = null; auto = true } else { delay(3000); auto = false }
    }
    val top = byHand ?: auto
    Column(modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Crossfade(top, Modifier.weight(1f).fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { byHand = !top }, label = "view") { fromAbove ->
            if (fromAbove) TruckFromAbove(car, body, Modifier.fillMaxWidth().fillMaxHeight().padding(vertical = 10.dp))
            else Picture(art.lines, art.fill, art.ratio, car, Modifier.fillMaxWidth()) { if (body != null) Canvas(Modifier.matchParentSize()) { sideMarks(art, body) } }
        }
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in listOf(false, true)) Box(Modifier.size(if (i == top) 9.dp else 7.dp).clip(CircleShape).background(if (i == top) Color.White else Color(0xFF3A4150)))
        }
    }
}

/**
 * The selected vehicle from above, pointing up, at the largest size that fits. Every style uses this one drawing.
 * Doors, lamps and signals are marked from [body]; with nothing read it stays plain. [psi] colours the four tires
 * (front left, front right, rear left, rear right) when their pressures are known.
 */
@Composable
fun TruckFromAbove(car: Car, body: BodyData?, modifier: Modifier, psi: List<Float>? = null, line: Color = LINE, paint: Color = car.body.copy(alpha = 0.30f)) {
    val art = if (car.id == "qx56") QX56 else ARMADA
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val len = minOf(maxHeight, maxWidth * art.topRatio)
        Box(Modifier.size(len / art.topRatio, len), contentAlignment = Alignment.Center) {
            // the stored picture has its front to the left; a quarter turn puts the front up and the driver on the left
            Box(Modifier.requiredSize(len, len / art.topRatio).rotate(90f)) {
                Image(painterResource(art.topFill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(paint))
                Image(painterResource(art.topLines), car.name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(line))
                if (body != null || psi != null) Canvas(Modifier.matchParentSize()) {
                    if (psi != null) tires(art, psi)
                    if (body != null) topMarks(art, body)
                }
            }
        }
    }
}

/** A drawing at the largest size that fits, with [marks] laid exactly over it. */
@Composable
private fun Picture(lines: Int, fill: Int, ratio: Float, car: Car, modifier: Modifier, marks: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        val w = minOf(maxWidth, maxHeight * ratio)
        Box(Modifier.size(w, w / ratio)) {
            Image(painterResource(fill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(car.body.copy(alpha = 0.30f)))
            Image(painterResource(lines), car.name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(LINE))
            marks()
        }
    }
}

/** A coloured patch beside each wheel, on the stored (front to the left) picture. */
private fun DrawScope.tires(art: Art, psi: List<Float>) {
    val w = size.width; val h = size.height
    val drv = art.topSides[1] * h; val pass = art.topSides[0] * h
    val tl = w * 0.10f; val tt = h * 0.06f
    val spots = listOf(0.19f to drv, 0.19f to pass - tt, 0.79f to drv, 0.79f to pass - tt)
    spots.forEachIndexed { i, (x, y) ->
        val p = psi.getOrNull(i) ?: return@forEachIndexed
        drawRoundRect(if (p < 28f) Bad else if (p < 31f) Warn else Good, Offset(x * w - tl / 2, y), Size(tl, tt), CornerRadius(tt * 0.3f))
    }
}

private fun DrawScope.glow(c: Offset, color: Color, r: Float) = drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), c, r), r, c)

private fun DrawScope.sideMarks(art: Art, body: BodyData) {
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
        drawPath(beam, Brush.horizontalGradient(listOf(Color.Transparent, LAMP.copy(alpha = 0.40f)), c.x - reach, c.x))
        glow(c, LAMP, w * 0.045f)
        glow(p(art.taillamp), TAIL, w * 0.035f)
    }
    if (body.leftTurn) {
        drawCircle(AMBER, w * 0.012f, p(art.headlamp) + Offset(w * 0.012f, h * 0.06f))
        drawCircle(AMBER, w * 0.012f, p(art.taillamp) + Offset(0f, h * 0.07f))
    }
}

private fun DrawScope.topMarks(art: Art, body: BodyData) {
    val w = size.width; val h = size.height
    val open = body.open
    val pass = art.topSides[0] * h; val drv = art.topSides[1] * h
    // a door swings out from its front edge
    fun door(x0: Float, x1: Float, y: Float, out: Float, isOpen: Boolean) {
        if (!isOpen) return
        val hinge = Offset(x0 * w, y); val shut = Offset(x1 * w, y)
        val len = (x1 - x0) * w; val a = Math.toRadians(55.0)
        val swung = Offset(hinge.x + len * cos(a).toFloat(), y + out * len * sin(a).toFloat())
        drawPath(Path().apply { moveTo(hinge.x, hinge.y); lineTo(shut.x, shut.y); lineTo(swung.x, swung.y); close() }, Warn.copy(alpha = 0.30f))
        drawLine(Warn, hinge, swung, w * 0.011f, cap = StrokeCap.Round)
    }
    val d = art.topDoors
    door(d[0], d[1], drv, 1f, body.driverDoorOpen)
    door(d[0], d[1], pass, -1f, body.passengerDoorOpen)
    door(d[1], d[2], drv, 1f, "Rear left door" in open)
    door(d[1], d[2], pass, -1f, "Rear right door" in open)
    if ("Hood" in open) art.topHood.let { r ->
        val o = Offset(r[0] * w, r[1] * h); val sz = Size((r[2] - r[0]) * w, (r[3] - r[1]) * h)
        drawRoundRect(Warn.copy(alpha = 0.25f), o, sz, CornerRadius(w * 0.02f))
        drawRoundRect(Warn, o, sz, CornerRadius(w * 0.02f), style = Stroke(w * 0.006f))
    }
    if ("Tailgate" in open) drawLine(Warn, Offset(art.topRear * w, h * 0.22f), Offset(art.topRear * w, h * 0.78f), w * 0.012f, cap = StrokeCap.Round)

    val inset = (drv - pass) * 0.10f
    val fx = art.topLampFront * w; val rx = art.topLampRear * w
    if (body.headlightsOn || body.highBeamsOn) {
        val reach = w * (if (body.highBeamsOn) 0.22f else 0.13f)
        for (y in listOf(pass + inset, drv - inset)) {
            val c = Offset(fx, y)
            val beam = Path().apply { moveTo(c.x, c.y); lineTo(c.x - reach, c.y - h * 0.16f); lineTo(c.x - reach, c.y + h * 0.16f); close() }
            drawPath(beam, Brush.horizontalGradient(listOf(Color.Transparent, LAMP.copy(alpha = 0.40f)), c.x - reach, c.x))
            glow(c, LAMP, w * 0.04f)
            glow(Offset(rx, y), TAIL, w * 0.035f)
        }
    }
    if (body.leftTurn) { drawCircle(AMBER, w * 0.013f, Offset(fx, drv - inset * 0.3f)); drawCircle(AMBER, w * 0.013f, Offset(rx, drv - inset * 0.3f)) }
    if (body.rightTurn) { drawCircle(AMBER, w * 0.013f, Offset(fx, pass + inset * 0.3f)); drawCircle(AMBER, w * 0.013f, Offset(rx, pass + inset * 0.3f)) }
}
