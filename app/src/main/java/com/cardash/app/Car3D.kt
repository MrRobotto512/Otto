package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Hand-built low-poly 3D models of the two trucks, drawn with a small software renderer
 * (flat shading, back-face culling, far-to-near sorting). Units are metres: x forward, y up, z right.
 */

private class V(val x: Float, val y: Float, val z: Float)
private class Face(val v: List<V>, val color: Color, ref: V, /** Wheel faces carry their wheel's centre so near-side wheels can be drawn over the body. */ val wheel: V? = null) {
    val cx = v.sumOf { it.x.toDouble() }.toFloat() / v.size
    val cy = v.sumOf { it.y.toDouble() }.toFloat() / v.size
    val cz = v.sumOf { it.z.toDouble() }.toFloat() / v.size
    val nx: Float; val ny: Float; val nz: Float

    init {
        val ax = v[1].x - v[0].x; val ay = v[1].y - v[0].y; val az = v[1].z - v[0].z
        val bx = v[2].x - v[0].x; val by = v[2].y - v[0].y; val bz = v[2].z - v[0].z
        var x = ay * bz - az * by; var y = az * bx - ax * bz; var z = ax * by - ay * bx
        val len = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
        x /= len; y /= len; z /= len
        // make the normal point away from the inside of the part
        if (x * (cx - ref.x) + y * (cy - ref.y) + z * (cz - ref.z) < 0) { x = -x; y = -y; z = -z }
        nx = x; ny = y; nz = z
    }
}

/** One slice across the body: position along the truck, beltline height, top height, and how far the top tucks in. */
private class St(val x: Float, val belt: Float, val top: Float, val wTop: Float)

private class Spec(val halfWidth: Float, val stations: List<St>, val pillars: List<Float>, val axles: List<Float>, val wheelR: Float)

private fun specFor(id: String): Spec = if (id == "sedan") Spec(
    // a low four-door saloon with a separate boot, sized as the 2010 Maxima
    halfWidth = 0.93f,
    stations = listOf(
        St(-2.42f, 0.78f, 0.84f, 0.80f), St(-2.25f, 0.98f, 1.04f, 0.84f), St(-1.55f, 1.00f, 1.06f, 0.84f),
        St(-0.95f, 0.98f, 1.42f, 0.72f), St(-0.20f, 0.97f, 1.47f, 0.74f), St(0.45f, 0.95f, 1.40f, 0.72f),
        St(1.15f, 0.92f, 0.98f, 0.84f), St(2.00f, 0.84f, 0.90f, 0.84f), St(2.30f, 0.74f, 0.80f, 0.78f), St(2.42f, 0.60f, 0.66f, 0.70f),
    ),
    pillars = listOf(-0.85f, -0.15f, 0.40f), axles = listOf(-1.42f, 1.36f), wheelR = 0.34f,
) else if (id == "armada") Spec(
    // 2009 Nissan Armada: upright and square, with the roof stepping up over the rear doors
    halfWidth = 1.00f,
    stations = listOf(
        St(-2.63f, 0.96f, 1.02f, 0.92f), St(-2.57f, 1.14f, 1.90f, 0.86f), St(-2.30f, 1.15f, 1.97f, 0.87f),
        St(-0.55f, 1.15f, 1.97f, 0.87f), St(-0.28f, 1.14f, 1.90f, 0.87f), St(0.60f, 1.13f, 1.89f, 0.86f),
        St(1.12f, 1.13f, 1.85f, 0.84f), St(1.62f, 1.11f, 1.17f, 0.90f), St(2.42f, 1.08f, 1.13f, 0.92f), St(2.63f, 0.92f, 0.98f, 0.90f),
    ),
    pillars = listOf(-1.55f, -0.40f, 0.62f), axles = listOf(-1.56f, 1.57f), wheelR = 0.40f,
) else Spec(
    // 2012 Infiniti QX56: rounder, with a long sloping bonnet, raked screen and tapering tail
    halfWidth = 1.015f,
    stations = listOf(
        St(-2.64f, 0.92f, 0.98f, 0.84f), St(-2.50f, 1.10f, 1.74f, 0.76f), St(-2.10f, 1.12f, 1.89f, 0.80f),
        St(-0.60f, 1.11f, 1.92f, 0.81f), St(0.25f, 1.10f, 1.91f, 0.80f), St(0.80f, 1.08f, 1.84f, 0.77f),
        St(1.55f, 1.05f, 1.12f, 0.84f), St(2.20f, 1.00f, 1.06f, 0.84f), St(2.52f, 0.90f, 0.95f, 0.78f), St(2.65f, 0.72f, 0.78f, 0.70f),
    ),
    pillars = listOf(-1.50f, -0.42f, 0.42f), axles = listOf(-1.54f, 1.54f), wheelR = 0.42f,
)

private fun isCabin(s: St) = s.top - s.belt > 0.4f

private fun ring(s: St, hw: Float): List<V> {
    val yb = 0.36f
    return listOf(
        V(s.x, yb, hw * 0.95f), V(s.x, (yb + s.belt) / 2, hw), V(s.x, s.belt, hw * 0.97f),
        V(s.x, s.top - if (isCabin(s)) 0.09f else 0.03f, hw * s.wTop), V(s.x, s.top, hw * s.wTop * 0.6f),
    )
}

private fun mirror(v: V) = V(v.x, v.y, -v.z)

private fun buildMesh(car: Car): List<Face> {
    val spec = specFor(car.shape)
    val hw = spec.halfWidth
    val glass = Color(0xFF141920)
    val trim = Color(0xFF1B1E23)

    // insert a pair of slices around each pillar so the glass band can be interrupted there
    val base = spec.stations
    fun at(x: Float): St {
        val i = (1 until base.size).firstOrNull { base[it].x >= x } ?: (base.size - 1)
        val a = base[i - 1]; val b = base[i]
        val t = ((x - a.x) / (b.x - a.x)).coerceIn(0f, 1f)
        return St(x, a.belt + (b.belt - a.belt) * t, a.top + (b.top - a.top) * t, a.wTop + (b.wTop - a.wTop) * t)
    }
    val st = (base + spec.pillars.flatMap { listOf(at(it - 0.05f), at(it + 0.05f)) }).sortedBy { it.x }

    val faces = ArrayList<Face>()
    for (i in 0 until st.size - 1) {
        val a = st[i]; val b = st[i + 1]
        val ra = ring(a, hw); val rb = ring(b, hw)
        val mid = (a.x + b.x) / 2
        val ref = V(mid, 1.0f, 0f)
        val ca = isCabin(a); val cb = isCabin(b)
        val pillar = spec.pillars.any { kotlin.math.abs(mid - it) < 0.05f }
        val transition = ca != cb
        for (k in 0..3) {
            val color = when {
                k == 0 && true -> lerp(car.body, car.shade, 0.35f)
                k == 2 && (ca || cb) && !pillar -> glass
                k == 3 && transition -> glass
                else -> car.body
            }
            faces += Face(listOf(ra[k], rb[k], rb[k + 1], ra[k + 1]), color, ref)
            faces += Face(listOf(mirror(ra[k]), mirror(rb[k]), mirror(rb[k + 1]), mirror(ra[k + 1])), color, ref)
        }
        faces += Face(listOf(ra[4], rb[4], mirror(rb[4]), mirror(ra[4])), if (transition) glass else car.body, ref)
        // sill / lower cladding
        val yb = 0.36f
        for (side in listOf(1f, -1f)) faces += Face(
            listOf(V(a.x, yb, side * hw * 0.95f), V(b.x, yb, side * hw * 0.95f), V(b.x, yb - 0.10f, side * hw * 0.90f), V(a.x, yb - 0.10f, side * hw * 0.90f)), trim, ref,
        )
    }
    // nose and tail
    val first = st.first(); val last = st.last()
    fun cap(s: St, dir: Float) {
        val r = ring(s, hw)
        faces += Face(r + r.reversed().map(::mirror), lerp(car.body, car.shade, 0.5f), V(s.x - dir, 1f, 0f))
    }
    cap(first, -1f); cap(last, 1f)
    val fx = last.x + 0.012f
    val nose = V(last.x - 1f, 0.8f, 0f)
    faces += Face(listOf(V(fx, 0.46f, -hw * 0.42f), V(fx, 0.46f, hw * 0.42f), V(fx, last.belt - 0.04f, hw * 0.42f), V(fx, last.belt - 0.04f, -hw * 0.42f)), trim, nose)
    for (side in listOf(1f, -1f)) {
        faces += Face(listOf(V(fx, last.belt - 0.22f, side * hw * 0.48f), V(fx, last.belt - 0.22f, side * hw * 0.80f), V(fx, last.belt - 0.03f, side * hw * 0.80f), V(fx, last.belt - 0.03f, side * hw * 0.48f)), Color(0xFFFFF4C2), nose)
        val rx = first.x - 0.012f
        faces += Face(listOf(V(rx, 0.66f, side * hw * 0.62f), V(rx, 0.66f, side * hw * 0.88f), V(rx, first.belt - 0.02f, side * hw * 0.88f), V(rx, first.belt - 0.02f, side * hw * 0.62f)), Color(0xFFD92B2B), V(first.x + 1f, 0.8f, 0f))
    }
    // wheels
    val n = 14
    for (ax in spec.axles) for (side in listOf(1f, -1f)) {
        val r = spec.wheelR
        val zc = side * (hw - 0.13f)
        val c = V(ax, r, zc)
        val zo = zc + side * 0.15f; val zi = zc - side * 0.15f
        val outer = (0 until n).map { val a = it * 2 * Math.PI / n; V(ax + r * cos(a).toFloat(), r + r * sin(a).toFloat(), zo) }
        val inner = outer.map { V(it.x, it.y, zi) }
        // dark wheel arch on the body side, then the tyre
        val arch = (0..n).map { val a = it * Math.PI / n; V(ax + r * 1.24f * cos(a).toFloat(), r + r * 1.24f * sin(a).toFloat(), side * (hw + 0.006f)) }
        faces += Face(arch, Color(0xFF0A0B0D), V(ax, r, 0f), c)
        for (k in 0 until n) faces += Face(listOf(outer[k], outer[(k + 1) % n], inner[(k + 1) % n], inner[k]), Color(0xFF16181C), c, c)
        faces += Face(outer, Color(0xFF1D2025), c, c)
        val rim = (0 until n).map { val a = it * 2 * Math.PI / n; V(ax + r * 0.62f * cos(a).toFloat(), r + r * 0.62f * sin(a).toFloat(), zo + side * 0.012f) }
        faces += Face(rim, Color(0xFFB4BAC4), c, c)
        val hub = (0 until n).map { val a = it * 2 * Math.PI / n; V(ax + r * 0.2f * cos(a).toFloat(), r + r * 0.2f * sin(a).toFloat(), zo + side * 0.024f) }
        faces += Face(hub, Color(0xFF4A505B), c, c)
    }
    return faces
}

/** Slowly rotating 3D view of the selected truck. Drag sideways to spin it by hand. */
@Composable
fun Car3D(car: Car, modifier: Modifier) {
    val mesh = remember(car.id) { buildMesh(car) }
    var yaw by remember { mutableFloatStateOf(2.3f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { withFrameNanos { }; if (!dragging) yaw += 0.0035f }
    }
    Canvas(
        modifier.pointerInput(Unit) {
            detectDragGestures(onDragStart = { dragging = true }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { change, drag ->
                change.consume(); yaw += drag.x * 0.008f
            }
        }
    ) {
        val pitch = -0.30f
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        val dist = 9.5f
        val f = min(size.width * 1.38f, size.height * 2.9f)
        val ox = size.width / 2; val oy = size.height * 0.56f

        fun tx(x: Float, y: Float, z: Float): FloatArray {
            val x1 = x * cy + z * sy
            val z1 = -x * sy + z * cy
            val yy = y - 0.95f
            return floatArrayOf(x1, yy * cp - z1 * sp, yy * sp + z1 * cp)
        }

        // soft shadow on the ground
        drawOval(
            Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent), Offset(ox, oy + f * 0.105f), f * 0.30f),
            Offset(ox - f * 0.30f, oy + f * 0.06f), Size(f * 0.60f, f * 0.09f),
        )

        val lx = -0.35f; val ly = 0.80f; val lz = -0.49f
        class Drawn(val depth: Float, val path: Path, val color: Color, val layer: Int)
        val out = ArrayList<Drawn>(mesh.size)
        for (face in mesh) {
            val c = tx(face.cx, face.cy, face.cz)
            // rotate the normal (no translation)
            val nx1 = face.nx * cy + face.nz * sy
            val nz1 = -face.nx * sy + face.nz * cy
            val ny2 = face.ny * cp - nz1 * sp
            val nz2 = face.ny * sp + nz1 * cp
            // camera sits at z = -dist looking towards +z
            if (nx1 * (0 - c[0]) + ny2 * (0 - c[1]) + nz2 * (-dist - c[2]) <= 0) continue
            val light = (nx1 * lx + ny2 * ly + nz2 * lz).coerceIn(0f, 1f)
            val shade = 0.42f + 0.58f * light
            val col = Color(face.color.red * shade, face.color.green * shade, face.color.blue * shade)
            val path = Path()
            face.v.forEachIndexed { i, p ->
                val t = tx(p.x, p.y, p.z)
                val d = t[2] + dist
                val px = ox + f * t[0] / d; val py = oy - f * t[1] / d
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            // far-side wheels go behind the body, near-side wheels in front of it
            // a wheel counts as near-side only when its outer face is turned towards the camera
            val layer = face.wheel?.let { w -> val s = if (w.z > 0) 1f else -1f; if (-(s * cy * cp) > 0.2f) 2 else 0 } ?: 1
            out += Drawn(c[2], path, col, layer)
        }
        out.sortWith(compareBy<Drawn> { it.layer }.thenByDescending { it.depth })
        for (d in out) {
            drawPath(d.path, d.color)
            drawPath(d.path, d.color, style = Stroke(1.2f)) // hides hairline gaps between neighbouring faces
        }
    }
}
