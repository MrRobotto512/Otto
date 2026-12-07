package com.cardash.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
    R.drawable.car_qx56_lines, R.drawable.car_qx56_fill, 1500f / 622f,
    headlamp = Offset(0.083f, 0.506f), taillamp = Offset(0.930f, 0.431f),
    frontDoor = floatArrayOf(0.310f, 0.346f, 0.530f, 0.759f), rearDoor = floatArrayOf(0.530f, 0.346f, 0.727f, 0.759f),
    hood = Offset(0.040f, 0.410f) to Offset(0.267f, 0.314f), tailgate = Offset(0.893f, 0.072f) to Offset(0.970f, 0.418f),
    topLines = R.drawable.car_qx56_top_lines, topFill = R.drawable.car_qx56_top_fill, topRatio = 1500f / 781f,
    topDoors = floatArrayOf(0.307f, 0.530f, 0.727f), topSides = floatArrayOf(0.075f, 0.943f),
    topHood = floatArrayOf(0.040f, 0.19f, 0.240f, 0.81f), topRear = 0.960f, topLampFront = 0.045f, topLampRear = 0.962f,
)

// Generic drawings for vehicles without a picture of their own: no make, no badges. Made with tools/lineart.ps1.
private val SEDAN = Art(
    R.drawable.car_sedan_lines, R.drawable.car_sedan_fill, 1500f / 527f,
    headlamp = Offset(0.075f, 0.500f), taillamp = Offset(0.940f, 0.370f),
    frontDoor = floatArrayOf(0.305f, 0.070f, 0.550f, 0.790f), rearDoor = floatArrayOf(0.550f, 0.070f, 0.740f, 0.780f),
    hood = Offset(0.030f, 0.470f) to Offset(0.270f, 0.320f), tailgate = Offset(0.890f, 0.245f) to Offset(0.975f, 0.280f),
    topLines = R.drawable.car_sedan_top_lines, topFill = R.drawable.car_sedan_top_fill, topRatio = 1500f / 642f,
    topDoors = floatArrayOf(0.310f, 0.560f, 0.750f), topSides = floatArrayOf(0.055f, 0.945f),
    topHood = floatArrayOf(0.030f, 0.140f, 0.260f, 0.860f), topRear = 0.985f, topLampFront = 0.030f, topLampRear = 0.975f,
)

private val PICKUP = Art(
    R.drawable.car_pickup_lines, R.drawable.car_pickup_fill, 1500f / 558f,
    headlamp = Offset(0.055f, 0.460f), taillamp = Offset(0.965f, 0.440f),
    frontDoor = floatArrayOf(0.275f, 0.050f, 0.475f, 0.740f), rearDoor = floatArrayOf(0.475f, 0.050f, 0.648f, 0.740f),
    hood = Offset(0.030f, 0.370f) to Offset(0.235f, 0.270f), tailgate = Offset(0.975f, 0.290f) to Offset(0.985f, 0.600f),
    topLines = R.drawable.car_pickup_top_lines, topFill = R.drawable.car_pickup_top_fill, topRatio = 1500f / 640f,
    topDoors = floatArrayOf(0.285f, 0.480f, 0.655f), topSides = floatArrayOf(0.105f, 0.915f),
    topHood = floatArrayOf(0.030f, 0.170f, 0.240f, 0.850f), topRear = 0.985f, topLampFront = 0.030f, topLampRear = 0.975f,
)

private val HATCH = Art(
    R.drawable.car_hatch_lines, R.drawable.car_hatch_fill, 1500f / 595f,
    headlamp = Offset(0.070f, 0.520f), taillamp = Offset(0.930f, 0.380f),
    frontDoor = floatArrayOf(0.320f, 0.070f, 0.570f, 0.800f), rearDoor = floatArrayOf(0.570f, 0.070f, 0.790f, 0.790f),
    hood = Offset(0.040f, 0.470f) to Offset(0.260f, 0.310f), tailgate = Offset(0.855f, 0.100f) to Offset(0.965f, 0.310f),
    topLines = R.drawable.car_hatch_top_lines, topFill = R.drawable.car_hatch_top_fill, topRatio = 1500f / 636f,
    topDoors = floatArrayOf(0.300f, 0.575f, 0.770f), topSides = floatArrayOf(0.045f, 0.955f),
    topHood = floatArrayOf(0.030f, 0.120f, 0.250f, 0.880f), topRear = 0.985f, topLampFront = 0.035f, topLampRear = 0.965f,
)

private val VAN = Art(
    R.drawable.car_van_lines, R.drawable.car_van_fill, 1500f / 616f,
    headlamp = Offset(0.075f, 0.520f), taillamp = Offset(0.965f, 0.450f),
    frontDoor = floatArrayOf(0.300f, 0.080f, 0.510f, 0.800f), rearDoor = floatArrayOf(0.510f, 0.060f, 0.740f, 0.800f),
    hood = Offset(0.030f, 0.500f) to Offset(0.200f, 0.340f), tailgate = Offset(0.935f, 0.050f) to Offset(0.985f, 0.500f),
    topLines = R.drawable.car_van_top_lines, topFill = R.drawable.car_van_top_fill, topRatio = 1500f / 643f,
    topDoors = floatArrayOf(0.300f, 0.508f, 0.730f), topSides = floatArrayOf(0.085f, 0.935f),
    topHood = floatArrayOf(0.030f, 0.140f, 0.200f, 0.860f), topRear = 0.985f, topLampFront = 0.035f, topLampRear = 0.975f,
)

/** The drawing that stands for a vehicle: its own where there is one, otherwise the generic one for its body style. */
private fun artFor(shape: String) = when (shape) { "armada" -> ARMADA; "sedan" -> SEDAN; "pickup" -> PICKUP; "hatch" -> HATCH; "van" -> VAN; else -> QX56 }

private val LINE: Color get() = tc(0xFFA9B4C6)
private val LAMP: Color get() = tc(0xFFFFE9A8)
private val TAIL: Color get() = tc(0xFFE5484D)
private val AMBER: Color get() = tc(0xFFFFA726)

/**
 * The selected vehicle as a line drawing in its paint colour, one view at a time.
 * The side view is the resting one. The view from above takes over while something is open or a turn signal
 * is on, because only it shows both sides, and stays a few seconds after so it does not flip with each blink.
 * A tap switches by hand until the vehicle next reports a change.
 * Lamps and doors are only lit or marked from readings; with nothing read the drawings stay plain.
 */
@Composable
fun TruckDrawing(car: Car, body: BodyData?, modifier: Modifier, all: Boolean = false) {
    val art = artFor(car.shape)
    val needsTop = body != null && (body.open.isNotEmpty() || body.leftTurn || body.rightTurn)
    var auto by remember(car.id) { mutableStateOf(false) }
    // 0 from the side, 1 from above, then the vehicle's other views; a tap moves to the next
    var byHand by remember(car.id) { mutableStateOf<Int?>(null) }
    val engine = EngineRules.art(car)
    // the views in order: side, above, then the engine and the performance figures where the vehicle has them
    val hasTorque = PerfRules.torqueJob(Packs.forCar(car)) != null
    // the engine and the performance figures have their own sections now; a caller that wants them here says so
    val kinds = listOfNotNull("side", "above", if (all && engine != null) "engine" else null, if (all && hasTorque) "perf" else null, if (all && hasTorque) "dyno" else null)
    val views = kinds.size
    LaunchedEffect(needsTop) {
        if (needsTop) { byHand = null; auto = true } else { delay(3000); auto = false }
    }
    val view = byHand ?: if (auto) 1 else 0
    Column(modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val tap = Modifier.weight(1f).fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { byHand = (view + 1) % views }
        val page: @Composable (Int) -> Unit = { shown ->
            val kind = kinds.getOrElse(shown) { "side" }
            if (kind == "engine" && engine != null) EngineView(car, engine, Modifier.fillMaxSize().padding(top = 6.dp))
            else if (kind == "perf") PerfView(Modifier.fillMaxSize().padding(top = 6.dp))
            else if (kind == "dyno") DynoView(Modifier.fillMaxSize().padding(top = 6.dp))
            else if (kind == "above") TruckFromAbove(car, body, Modifier.fillMaxWidth().fillMaxHeight().padding(vertical = 10.dp))
            else { val marks = marks(body); Picture(art.lines, art.fill, art.ratio, car, Modifier.fillMaxWidth()) { if (body != null) Canvas(Modifier.matchParentSize()) { sideMarks(art, marks) } } }
        }
        // Animation overload slides the next view in from the side; otherwise one fades into the other
        if (Prefs.overload) androidx.compose.animation.AnimatedContent(view, tap, transitionSpec = {
            (androidx.compose.animation.slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it / 3 } + androidx.compose.animation.fadeIn(tween(220)))
                .togetherWith(androidx.compose.animation.slideOutHorizontally(tween(260)) { -it / 3 } + androidx.compose.animation.fadeOut(tween(160)))
        }, label = "view") { page(it) }
        else Crossfade(view, tap, label = "view") { page(it) }
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until views) Box(Modifier.size(if (i == view) 9.dp else 7.dp).clip(CircleShape).background(if (i == view) Color.White else tc(0xFF3A4150)))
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
    val art = artFor(car.shape)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val len = minOf(maxHeight, maxWidth * art.topRatio)
        Box(Modifier.size(len / art.topRatio, len), contentAlignment = Alignment.Center) {
            // the stored picture has its front to the left; a quarter turn puts the front up and the driver on the left
            val marks = marks(body)
            Box(Modifier.requiredSize(len, len / art.topRatio).rotate(90f)) {
                Box(Modifier.matchParentSize().drawIn()) {
                    Image(painterResource(art.topFill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(paint))
                    Image(painterResource(art.topLines), car.name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(line))
                }
                if (body != null || psi != null) Canvas(Modifier.matchParentSize()) {
                    if (psi != null) tires(art, psi)
                    if (body != null) topMarks(art, marks)
                }
            }
        }
    }
}

/** A drawing at the largest size that fits, with [marks] laid exactly over it. */
/**
 * A plain line drawing of a part, at the largest size that fits: outlines over a faint fill, in the same style as
 * the vehicle drawings. It is a picture of the kind of part, not of this vehicle's own, and it shows no reading.
 */
@Composable
fun PartArt(lines: Int, fill: Int, ratio: Float, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val w = minOf(maxWidth, maxHeight * ratio)
        Box(Modifier.size(w, w / ratio)) {
            Image(painterResource(fill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(tc(0x338FA3C8)))
            Image(painterResource(lines), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(LINE))
        }
    }
}

@Composable
private fun Picture(lines: Int, fill: Int, ratio: Float, car: Car, modifier: Modifier, marks: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        val w = minOf(maxWidth, maxHeight * ratio)
        Box(Modifier.size(w, w / ratio)) {
            Box(Modifier.matchParentSize().drawIn()) {
                Image(painterResource(fill), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(car.body.copy(alpha = 0.30f)))
                Image(painterResource(lines), car.name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(LINE))
            }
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

/**
 * How far each door has swung and how bright each lamp is, from 0 to 1. Each follows its reading: a door takes a
 * third of a second to swing, a lamp a quarter to come up. Nothing moves unless a reading changed.
 */
private class Marks(
    val driver: State<Float>, val passenger: State<Float>, val rearLeft: State<Float>, val rearRight: State<Float>,
    val hood: State<Float>, val tailgate: State<Float>, val lamps: State<Float>, val high: State<Float>,
    val left: State<Float>, val right: State<Float>,
)

@Composable
private fun marks(body: BodyData?): Marks {
    val open = body?.open ?: emptyList()
    @Composable fun swing(on: Boolean) = animateFloatAsState(if (on) 1f else 0f, tween(340, easing = FastOutSlowInEasing), label = "swing")
    @Composable fun lamp(on: Boolean) = animateFloatAsState(if (on) 1f else 0f, tween(260), label = "lamp")
    return Marks(
        swing(body?.driverDoorOpen == true), swing(body?.passengerDoorOpen == true), swing("Rear left door" in open), swing("Rear right door" in open),
        swing("Hood" in open), swing("Tailgate" in open),
        lamp(body?.headlightsOn == true || body?.highBeamsOn == true), lamp(body?.highBeamsOn == true),
        blink(body?.leftTurn == true), blink(body?.rightTurn == true),
    )
}

/**
 * A turn signal's brightness. The signal is read every couple of seconds and the lamp itself blinks faster than
 * that, so a signal seen on is taken as signalling for the next three seconds and blinks here at the usual pace.
 */
@Composable
private fun blink(on: Boolean): State<Float> {
    var until by remember { mutableLongStateOf(0L) }
    var active by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (on) { until = Long.MAX_VALUE; active = true } else if (active) { delay(3000); active = false }
    }
    return if (active) rememberInfiniteTransition(label = "signal").animateFloat(1f, 0f, infiniteRepeatable(tween(350, delayMillis = 350, easing = LinearEasing), RepeatMode.Reverse), label = "blink")
    else remember { mutableStateOf(0f) }
}

/** When the link to the vehicle comes up, the drawing is laid down from nose to tail behind a bright edge. */
@Composable
private fun Modifier.drawIn(): Modifier {
    val reveal = remember { Animatable(1f) }
    var seen by remember { mutableIntStateOf(Shown.startTick) }
    LaunchedEffect(Shown.startTick) {
        if (Shown.startTick != seen) { seen = Shown.startTick; reveal.snapTo(0f); reveal.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    }
    return drawWithContent {
        val f = reveal.value
        if (f >= 1f) drawContent()
        else {
            clipRect(right = size.width * f) { this@drawWithContent.drawContent() }
            val x = size.width * f
            drawLine(Brush.verticalGradient(listOf(Color.Transparent, LAMP, Color.Transparent)), Offset(x, 0f), Offset(x, size.height), size.width * 0.006f)
        }
    }
}

private fun DrawScope.glow(c: Offset, color: Color, r: Float) = drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), c, r), r, c)

private fun DrawScope.sideMarks(art: Art, m: Marks) {
    val w = size.width; val h = size.height
    fun p(o: Offset) = Offset(o.x * w, o.y * h)
    fun door(r: FloatArray, a: Float) {
        if (a <= 0f) return
        val o = Offset(r[0] * w, r[1] * h); val sz = Size((r[2] - r[0]) * w, (r[3] - r[1]) * h)
        drawRoundRect(Warn.copy(alpha = 0.25f * a), o, sz, CornerRadius(w * 0.01f))
        drawRoundRect(Warn.copy(alpha = a), o, sz, CornerRadius(w * 0.01f), style = Stroke(w * 0.005f))
    }
    door(art.frontDoor, m.driver.value)
    door(art.rearDoor, m.rearLeft.value)
    if (m.hood.value > 0f) drawLine(Warn.copy(alpha = m.hood.value), p(art.hood.first), p(art.hood.second), w * 0.010f, cap = StrokeCap.Round)
    if (m.tailgate.value > 0f) drawLine(Warn.copy(alpha = m.tailgate.value), p(art.tailgate.first), p(art.tailgate.second), w * 0.010f, cap = StrokeCap.Round)
    val l = m.lamps.value
    if (l > 0f) {
        val c = p(art.headlamp)
        val reach = w * (0.18f + 0.12f * m.high.value) * l
        val beam = Path().apply { moveTo(c.x, c.y); lineTo(c.x - reach, c.y - h * 0.10f); lineTo(c.x - reach, c.y + h * 0.22f); close() }
        drawPath(beam, Brush.horizontalGradient(listOf(Color.Transparent, LAMP.copy(alpha = 0.40f * l)), c.x - reach, c.x))
        glow(c, LAMP.copy(alpha = l), w * 0.045f)
        glow(p(art.taillamp), TAIL.copy(alpha = l), w * 0.035f)
    }
    val s = m.left.value
    if (s > 0f) {
        drawCircle(AMBER.copy(alpha = s), w * 0.012f, p(art.headlamp) + Offset(w * 0.012f, h * 0.06f))
        drawCircle(AMBER.copy(alpha = s), w * 0.012f, p(art.taillamp) + Offset(0f, h * 0.07f))
    }
}

private fun DrawScope.topMarks(art: Art, m: Marks) {
    val w = size.width; val h = size.height
    val pass = art.topSides[0] * h; val drv = art.topSides[1] * h
    // a door swings out from its front edge
    fun door(x0: Float, x1: Float, y: Float, out: Float, swung01: Float) {
        if (swung01 <= 0.01f) return
        val hinge = Offset(x0 * w, y); val shut = Offset(x1 * w, y)
        val len = (x1 - x0) * w; val a = Math.toRadians(55.0 * swung01)
        val swung = Offset(hinge.x + len * cos(a).toFloat(), y + out * len * sin(a).toFloat())
        drawPath(Path().apply { moveTo(hinge.x, hinge.y); lineTo(shut.x, shut.y); lineTo(swung.x, swung.y); close() }, Warn.copy(alpha = 0.30f))
        drawLine(Warn, hinge, swung, w * 0.011f, cap = StrokeCap.Round)
    }
    val d = art.topDoors
    door(d[0], d[1], drv, 1f, m.driver.value)
    door(d[0], d[1], pass, -1f, m.passenger.value)
    door(d[1], d[2], drv, 1f, m.rearLeft.value)
    door(d[1], d[2], pass, -1f, m.rearRight.value)
    if (m.hood.value > 0f) art.topHood.let { r ->
        val o = Offset(r[0] * w, r[1] * h); val sz = Size((r[2] - r[0]) * w, (r[3] - r[1]) * h)
        drawRoundRect(Warn.copy(alpha = 0.25f * m.hood.value), o, sz, CornerRadius(w * 0.02f))
        drawRoundRect(Warn.copy(alpha = m.hood.value), o, sz, CornerRadius(w * 0.02f), style = Stroke(w * 0.006f))
    }
    // the tailgate lifts: its edge moves back from the body as it opens
    if (m.tailgate.value > 0f) (art.topRear * w + w * 0.035f * m.tailgate.value).let { x -> drawLine(Warn.copy(alpha = m.tailgate.value), Offset(x, h * 0.22f), Offset(x, h * 0.78f), w * 0.012f, cap = StrokeCap.Round) }

    val inset = (drv - pass) * 0.10f
    val fx = art.topLampFront * w; val rx = art.topLampRear * w
    val l = m.lamps.value
    if (l > 0f) {
        // the beams reach out as the lamps come up, and further for high beams
        val reach = w * (0.13f + 0.09f * m.high.value) * l
        for (y in listOf(pass + inset, drv - inset)) {
            val c = Offset(fx, y)
            val beam = Path().apply { moveTo(c.x, c.y); lineTo(c.x - reach, c.y - h * 0.16f); lineTo(c.x - reach, c.y + h * 0.16f); close() }
            drawPath(beam, Brush.horizontalGradient(listOf(Color.Transparent, LAMP.copy(alpha = 0.40f * l)), c.x - reach, c.x))
            glow(c, LAMP.copy(alpha = l), w * 0.04f)
            glow(Offset(rx, y), TAIL.copy(alpha = l), w * 0.035f)
        }
    }
    fun signal(a: Float, y: Float) { if (a > 0f) for (x in listOf(fx, rx)) { glow(Offset(x, y), AMBER.copy(alpha = a * 0.8f), w * 0.035f); drawCircle(AMBER.copy(alpha = a), w * 0.013f, Offset(x, y)) } }
    signal(m.left.value, drv - inset * 0.3f)
    signal(m.right.value, pass + inset * 0.3f)
}
