package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Values from the Nissan live-data session recorded with AnyScan (July 2025). They stand in for
 * readings CarDash cannot fetch itself yet, and are always shown with a SAMPLE tag.
 */
private object Recorded {
    const val coolantC = 84f        // 183.2 °F
    const val batteryV = 12.08f
    const val ignitionOn = true
    const val parkNeutral = true
    const val brakePressed = false
    const val acOn = false
    const val heaterFanOn = false
    const val cruiseMainOn = false
}

/** Vehicle screen: an at-a-glance overview first, with the detailed diagnostics one tap away. */
@Composable
fun VehicleOverlay(onClose: () -> Unit) {
    if (Ui.vehicleDiag && Diag.open) FaultFinder(onClose = { Diag.open = false })
    else if (Ui.vehicleDiag && Health.open) HealthPage(onClose = { Health.open = false })
    else if (Ui.vehicleDiag && Trans.open) TransPage(onClose = { Trans.open = false })
    else if (Ui.vehicleDiag) DiagnosticsOverlay(onClose = { Ui.vehicleDiag = false })
    else CarOverview(onClose)
}

@Composable
private fun CarOverview(onClose: () -> Unit) {
    val d = Obd.data
    val car = Cars.current
    val live = Obd.live
    val (kmh, _) = currentSpeed()
    val state = when {
        (kmh ?: 0f) > 2f -> "Driving"
        live && (d.rpm ?: 0f) > 400f -> "Engine running"
        else -> "Parked"
    }
    val range = Cars.rangeKm()
    val fault = d.milOn || d.dtcCount > 0
    val body = Body.data

    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0D10), contentColor = Color.White) {
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            // ---- the car
            Column(Modifier.weight(0.46f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon(Icons.Filled.Close, "Close", 48, onClick = onClose)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(car.name.substringAfter(' '), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(16.dp), tint = Dim)
                            Text(
                                "  " + (range?.let { Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') } ?: "— mi"),
                                fontSize = 16.sp, color = Color(0xFFD5DAE1),
                            )
                            Text("   ·   $state", fontSize = 16.sp, color = Dim)
                        }
                    }
                }
                SuvOutline(car, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Glance(Icons.Filled.Lock, "Locks", null)
                    Glance(Icons.Filled.PowerSettingsNew, "Ignition", if (live) Good else if (Recorded.ignitionOn) Accent else null)
                    Glance(Icons.Filled.Warning, if (fault) "Fault" else "No faults", if (fault) Warn else if (live) Good else null)
                    Glance(Icons.Filled.SensorDoor, if (body?.open?.isNotEmpty() == true) "Door open" else "Doors", body?.let { if (it.open.isNotEmpty()) Warn else Good })
                }
            }
            // ---- status rows
            Column(Modifier.weight(0.54f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val gear = if (Recorded.parkNeutral) "In Park / Neutral" else "In gear"
                StatusRow(
                    Icons.Filled.DirectionsCar, "Controls",
                    listOf(if (Recorded.ignitionOn) "Ignition on" else "Ignition off", gear, if (Recorded.brakePressed) "Brake pressed" else "Brake released").joinToString(" · "),
                    sample = true,
                )
                if (body != null) StatusRow(
                    Icons.Filled.Lightbulb, "Lights & doors",
                    listOf(
                        when { body.open.isNotEmpty() -> body.open.joinToString(", ") + " open"; body.learned.keys.any { it in Can.OPENABLE } -> "Doors closed"; else -> "Front doors closed" },
                        if (body.lit.isNotEmpty()) body.lit.joinToString(", ") + " on" else null,
                        when { body.leftTurn && body.rightTurn -> "Hazards on"; body.leftTurn -> "Left signal"; body.rightTurn -> "Right signal"; else -> "Signals off" },
                    ).joinToString(" · "),
                ) else StatusRow(
                    Icons.Filled.Lightbulb, "Lights & doors",
                    if (Body.supported(car)) "Not read yet · needs the adapter connected" else "Not mapped for this vehicle yet", muted = true,
                )
                StatusRow(
                    Icons.Filled.AcUnit, "Climate",
                    listOfNotNull(
                        if (body?.acOn ?: Recorded.acOn) "A/C on" else "A/C off", if (body?.fanOn ?: Recorded.heaterFanOn) "Fan on" else "Fan off",
                        Weather.tempC?.let { "Outside ${Fmt.temp(it)}${Fmt.tempUnit}" },
                    ).joinToString(" · "),
                    sample = body == null,
                )
                val econ = Fmt.economy(Obd.tripKm, Obd.tripFuelL)
                StatusRow(
                    Icons.Filled.LocalGasStation, "Fuel",
                    if (d.fuelPct != null) listOfNotNull(
                        "${d.fuelPct.roundToInt()}%", range?.let { Fmt.tripDist(it).substringBefore('.') + " mi" }, econ?.let { "$it ${Fmt.economyUnit} avg" },
                    ).joinToString(" · ") else "Connect the adapter to read the tank · ${car.tankGal.toInt()} gal tank",
                    muted = d.fuelPct == null,
                )
                val coolant = d.coolantC ?: Recorded.coolantC
                val volts = d.voltage ?: Recorded.batteryV
                StatusRow(
                    Icons.Filled.Speed, "Engine & battery",
                    "Coolant ${Fmt.temp(coolant)}${Fmt.tempUnit} · Battery ${String.format(Locale.US, "%.1f", volts)} V" + if (fault) " · ${d.dtcCount.coerceAtLeast(1)} fault code(s)" else "",
                    sample = d.coolantC == null || d.voltage == null,
                )
                StatusRow(Icons.Filled.Build, "Diagnostics", "Health check · fault finder · transmission · trip", onClick = { Ui.vehicleDiag = true })
            }
        }
    }
}

@Composable
private fun Glance(icon: ImageVector, label: String, color: Color?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, Modifier.size(30.dp), tint = color ?: Color(0xFF4A515C))
        Text(label, fontSize = 12.sp, color = if (color == null) Color(0xFF4A515C) else Dim)
    }
}

@Composable
private fun ColumnScope.StatusRow(icon: ImageVector, title: String, sub: String, sample: Boolean = false, muted: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF14181E))
            .clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = if (muted) Color(0xFF4A515C) else Color(0xFFD5DAE1))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = if (muted) Dim else Color.White)
                if (sample) Text(
                    "SAMPLE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Warn,
                    modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(5.dp)).background(Warn.copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            Text(sub, fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
    }
}

/** Side view of a full-size SUV in the selected vehicle's colour. */
@Composable
private fun SuvSide(car: Car, modifier: Modifier) {
    Canvas(modifier.padding(horizontal = 10.dp)) {
        val w = size.width.coerceAtMost(size.height * 2.3f)
        val h = w * 0.44f
        val ox = (size.width - w) / 2
        val oy = (size.height - h) / 2
        fun p(x: Float, y: Float) = Offset(ox + x * w, oy + y * h)

        drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), p(0.5f, 0.97f), w * 0.5f), p(0.04f, 0.88f), Size(w * 0.92f, h * 0.2f))
        val body = Path().apply {
            moveTo(p(0.05f, 0.80f).x, p(0.05f, 0.80f).y)
            lineTo(p(0.035f, 0.40f).x, p(0.035f, 0.40f).y)
            quadraticBezierTo(p(0.04f, 0.14f).x, p(0.04f, 0.14f).y, p(0.11f, 0.12f).x, p(0.11f, 0.12f).y)
            lineTo(p(0.60f, 0.12f).x, p(0.60f, 0.12f).y)
            lineTo(p(0.73f, 0.44f).x, p(0.73f, 0.44f).y)
            quadraticBezierTo(p(0.95f, 0.47f).x, p(0.95f, 0.47f).y, p(0.97f, 0.58f).x, p(0.97f, 0.58f).y)
            lineTo(p(0.975f, 0.80f).x, p(0.975f, 0.80f).y)
            close()
        }
        drawPath(body, Brush.verticalGradient(listOf(car.body, car.body, car.shade), oy, oy + h))
        drawPath(body, Color.Black.copy(alpha = 0.4f), style = Stroke(2.5f))
        // glass
        val glass = Path().apply {
            moveTo(p(0.075f, 0.19f).x, p(0.075f, 0.19f).y); lineTo(p(0.585f, 0.19f).x, p(0.585f, 0.19f).y)
            lineTo(p(0.685f, 0.43f).x, p(0.685f, 0.43f).y); lineTo(p(0.075f, 0.43f).x, p(0.075f, 0.43f).y); close()
        }
        drawPath(glass, Color(0xFF15191F))
        for (x in listOf(0.235f, 0.40f, 0.555f)) drawLine(car.body, p(x, 0.19f), p(x + if (x > 0.5f) 0.03f else 0f, 0.43f), w * 0.012f)
        // roof rails, door lines, handles
        drawLine(Color(0xFF2A2D33), p(0.14f, 0.095f), p(0.56f, 0.095f), w * 0.008f)
        for (x in listOf(0.24f, 0.41f, 0.59f)) drawLine(Color.Black.copy(alpha = 0.25f), p(x, 0.44f), p(x, 0.78f), 2f)
        for (x in listOf(0.27f, 0.44f)) drawRoundRect(car.shade, p(x, 0.50f), Size(w * 0.04f, h * 0.025f), CornerRadius(4f, 4f))
        // lamps and lower cladding
        drawRoundRect(Color(0xFFFFF4C2), p(0.925f, 0.52f), Size(w * 0.04f, h * 0.07f), CornerRadius(6f, 6f))
        drawRoundRect(Color(0xFFE03131), p(0.036f, 0.38f), Size(w * 0.018f, h * 0.16f), CornerRadius(4f, 4f))
        drawRect(Color(0xFF1B1E23), p(0.05f, 0.76f), Size(w * 0.925f, h * 0.05f))
        // wheels
        for (x in listOf(0.215f, 0.785f)) {
            val c = p(x, 0.80f)
            drawCircle(Color(0xFF0B0D10), w * 0.098f, c)
            drawCircle(Color(0xFF1B1E23), w * 0.085f, c)
            drawCircle(Color(0xFFB9BEC7), w * 0.052f, c)
            drawCircle(Color(0xFF2A2D33), w * 0.018f, c)
            for (k in 0 until 5) {
                val a = Math.toRadians(k * 72.0 - 90)
                drawLine(Color(0xFF6B7280), c, Offset(c.x + (w * 0.05f) * kotlin.math.cos(a).toFloat(), c.y + (w * 0.05f) * kotlin.math.sin(a).toFloat()), w * 0.006f)
            }
        }
    }
}

/** Rendered views of the truck. Tap, or swipe sideways, to walk around it. */
@Composable
private fun CarViews(car: Car, modifier: Modifier) {
    var index by androidx.compose.runtime.saveable.rememberSaveable(car.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    val n = car.views.size
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        var drag = 0f
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(car.views[index % n]), car.name,
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                .clickable(interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { index = (index + 1) % n }
                .pointerInput(n) {
                    detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                        if (drag < -60f) index = (index + 1) % n else if (drag > 60f) index = (index - 1 + n) % n
                    }) { _, dx -> drag += dx }
                },
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(n) { i -> Box(Modifier.size(if (i == index % n) 9.dp else 7.dp).clip(CircleShape).background(if (i == index % n) Color.White else Color(0xFF3A4150))) }
        }
    }
}

/** Placeholder until a real 3D model is added: a clean line drawing of an SUV with a hint of the truck's colour. */
@Composable
private fun SuvOutline(car: Car, modifier: Modifier) {
    Canvas(modifier.padding(horizontal = 28.dp)) {
        val w = size.width.coerceAtMost(size.height * 2.5f)
        val h = w * 0.40f
        val ox = (size.width - w) / 2
        val oy = (size.height - h) / 2
        fun p(x: Float, y: Float) = Offset(ox + x * w, oy + y * h)
        val line = Color(0xFF7C8798)
        val thin = Stroke(w * 0.004f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val bold = Stroke(w * 0.006f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)

        // ground line and a soft glow in the truck's colour
        drawOval(Brush.radialGradient(listOf(car.body.copy(alpha = 0.16f), Color.Transparent), p(0.5f, 0.55f), w * 0.5f), p(0f, 0.05f), Size(w, h))
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, line.copy(alpha = 0.6f), Color.Transparent), ox, ox + w), p(0.02f, 0.93f), p(0.98f, 0.93f), w * 0.003f)

        val r = 0.105f
        val wheels = listOf(0.225f, 0.775f)
        // body, with open arches over the wheels
        val body = Path().apply {
            moveTo(p(wheels[0] - r - 0.02f, 0.80f).x, p(0f, 0.80f).y)
            lineTo(p(0.06f, 0.80f).x, p(0f, 0.80f).y)
            quadraticBezierTo(p(0.035f, 0.80f).x, p(0f, 0.80f).y, p(0.035f, 0.70f).x, p(0f, 0.70f).y)
            lineTo(p(0.04f, 0.36f).x, p(0f, 0.36f).y)
            quadraticBezierTo(p(0.045f, 0.12f).x, p(0f, 0.12f).y, p(0.12f, 0.11f).x, p(0f, 0.11f).y)
            lineTo(p(0.58f, 0.11f).x, p(0f, 0.11f).y)
            quadraticBezierTo(p(0.62f, 0.115f).x, p(0f, 0.115f).y, p(0.645f, 0.17f).x, p(0f, 0.17f).y)
            lineTo(p(0.735f, 0.42f).x, p(0f, 0.42f).y)
            quadraticBezierTo(p(0.93f, 0.45f).x, p(0f, 0.45f).y, p(0.955f, 0.56f).x, p(0f, 0.56f).y)
            lineTo(p(0.965f, 0.72f).x, p(0f, 0.72f).y)
            quadraticBezierTo(p(0.965f, 0.80f).x, p(0f, 0.80f).y, p(0.94f, 0.80f).x, p(0f, 0.80f).y)
            lineTo(p(wheels[1] + r + 0.02f, 0.80f).x, p(0f, 0.80f).y)
        }
        drawPath(body, line, style = bold)
        drawLine(line, p(wheels[0] + r + 0.02f, 0.80f), p(wheels[1] - r - 0.02f, 0.80f), bold.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        for (x in wheels) {
            drawArc(line, 180f, 180f, false, Offset(p(x, 0f).x - (r + 0.02f) * w, p(0f, 0.80f).y - (r + 0.02f) * w), Size((r + 0.02f) * 2 * w, (r + 0.02f) * 2 * w), style = bold)
            drawCircle(line, r * w * 0.86f, p(x, 0.80f), style = bold)
            drawCircle(line.copy(alpha = 0.6f), r * w * 0.50f, p(x, 0.80f), style = thin)
            drawCircle(line.copy(alpha = 0.6f), r * w * 0.12f, p(x, 0.80f))
        }
        // glass and door lines
        val glass = Path().apply {
            moveTo(p(0.085f, 0.19f).x, p(0f, 0.19f).y); lineTo(p(0.595f, 0.19f).x, p(0f, 0.19f).y)
            lineTo(p(0.675f, 0.41f).x, p(0f, 0.41f).y); lineTo(p(0.085f, 0.41f).x, p(0f, 0.41f).y); close()
        }
        drawPath(glass, car.body.copy(alpha = 0.10f))
        drawPath(glass, line.copy(alpha = 0.8f), style = thin)
        for (x in listOf(0.245f, 0.41f, 0.565f)) drawLine(line.copy(alpha = 0.8f), p(x, 0.19f), p(x + if (x > 0.5f) 0.035f else 0f, 0.41f), thin.width)
        for (x in listOf(0.245f, 0.41f, 0.60f)) drawLine(line.copy(alpha = 0.35f), p(x, 0.43f), p(x, 0.76f), thin.width)
        drawLine(line.copy(alpha = 0.5f), p(0.045f, 0.47f), p(0.73f, 0.47f), thin.width)
        // lamps in colour, the only accents
        drawLine(Color(0xFFFFE9A8), p(0.935f, 0.53f), p(0.955f, 0.60f), w * 0.008f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(Color(0xFFE5484D), p(0.04f, 0.40f), p(0.04f, 0.54f), w * 0.008f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}
