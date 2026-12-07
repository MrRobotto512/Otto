package com.cardash.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * An engine drawn from above with its front at the top, and where each cylinder's coil sits in the drawing
 * (fractions of it). Bank 1 holds the odd cylinders, numbered from the front; [bank1Right] says whether bank 1
 * is the right-hand side of the picture.
 */
class EngineArt(val image: Int, val aspect: Float, val bank1Right: Boolean, val rightX: Float, val leftX: Float, val rows: List<Float>) {
    val cylinders get() = rows.size * 2
    /** Where cylinder [n]'s coil is: x and y as fractions, and whether it is on the right of the picture. */
    fun place(n: Int): Triple<Float, Float, Boolean> {
        val bank1 = n % 2 == 1
        val right = bank1 == bank1Right
        return Triple(if (right) rightX else leftX, rows[(n - 1) / 2], right)
    }
}

/** What the engine computer has counted for one cylinder. Null counts were not reported. */
class CylinderState(val number: Int, val drive: Int?, val average: Int?, val coded: Boolean) {
    /** 0 nothing reported, 1 no misfires counted, 2 misfires counted, 3 a misfire code is stored for it. */
    val level get() = when { coded -> 3; drive == null && average == null -> 0; (drive ?: 0) > 0 || (average ?: 0) > 0 -> 2; else -> 1 }
}

object EngineRules {
    /**
     * The 5.6 litre V8 of the Armada, QX56 and QX80. The picture's front is up, so the driver is on its left; which
     * side bank 1 is on comes from the vehicle's own entry (driver side on the QX56, as its owner confirmed).
     */
    fun art(car: Car): EngineArt? = if (car.id in setOf("armada", "qx56", "qx80"))
        EngineArt(R.drawable.engine_v8, 1200f / 896f, car.bank1Side.startsWith("passenger"), 0.742f, 0.267f, listOf(0.393f, 0.504f, 0.616f, 0.731f)) else null

    /**
     * Each cylinder's misfire counters from the engine computer's own monitor results (mode 06: this drive, and
     * the average of the last ten), and whether a misfire code naming it is stored. Nothing is estimated: a
     * cylinder the computer did not report stays empty.
     */
    fun cylinders(count: Int, results: List<M06>, codes: Collection<String>): List<CylinderState> = (1..count).map { n ->
        fun read(tid: Int) = results.firstOrNull { it.cylinder == n && it.tid == tid }?.value?.toInt()
        CylinderState(n, read(0x0C), read(0x0B), String.format(Locale.US, "P03%02d", n) in codes)
    }

    /** The order the 5.6 V8's cylinders fire in. */
    val FIRING = listOf(1, 8, 7, 3, 6, 5, 4, 2)

    /** How many times a second the drawing goes round the firing order: an eighth of the true rate, at most four. Still under 400 rpm. */
    fun sweep(rpm: Float?): Float = if (rpm == null || rpm < 400f) 0f else (rpm / 120f / 8f).coerceAtMost(4f)

    /** How brightly cylinder [n] is lit, 0 to 1, when the round is at [phase] (0 to 1): full as its turn comes, gone a third of a round later. */
    fun glow(phase: Float, n: Int): Float {
        val slot = FIRING.indexOf(n); if (slot < 0) return 0f
        val since = ((phase - slot / FIRING.size.toFloat()) % 1f + 1f) % 1f
        return (1f - since * 3f).coerceAtLeast(0f)
    }

    fun trims(st: Float?, lt: Float?): String? = if (st == null && lt == null) null else
        listOfNotNull(st?.let { String.format(Locale.US, "short %+.1f%%", it) }, lt?.let { String.format(Locale.US, "long %+.1f%%", it) }).joinToString("  ")
}

/**
 * The engine from above: each cylinder's coil carries its number and the misfires the engine computer has counted
 * on it this drive; under each bank, its fuel trims. The monitor results are asked for when the view opens and
 * every half minute while it stays open; the request is a read.
 */
@Composable
fun EngineView(car: Car, art: EngineArt, modifier: Modifier, trims: Boolean = true) {
    val d = Obd.data
    LaunchedEffect(Unit) {
        while (true) {
            // the misfire watch reads the same counters every half minute while the engine runs; ask only when it has not
            if (Obd.live && System.currentTimeMillis() - maxOf(Diag.mode06At, MisfireWatch.at) > 45_000) Diag.requestMode06()
            delay(30_000)
        }
    }
    val codes = Diag.scan?.faults.orEmpty().map { it.code }
    val cyl = EngineRules.cylinders(art.cylinders, if (MisfireWatch.at > Diag.mode06At) MisfireWatch.results else Diag.mode06, codes)
    val rate = MisfireWatch.rate
    val phase = turning(if (Obd.live) EngineRules.sweep(d.rpm) else 0f)
    val lit = Prefs.overload && Obd.live && EngineRules.sweep(d.rpm) > 0f && art.cylinders == EngineRules.FIRING.size
    val slow = turning(if (lit && rate.isNotEmpty()) 0.6f else 0f)
    val any = cyl.any { it.level > 0 }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val h = minOf(maxHeight, maxWidth / art.aspect); val w = h * art.aspect
            Box(Modifier.size(w, h)) {
                Image(painterResource(art.image), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(tc(0xFFD3DCE9)), alpha = 0.55f)
                val dot = h * 0.085f
                // the number is sized to its ring, so a small drawing does not cut it off
                val numSize = with(androidx.compose.ui.platform.LocalDensity.current) { minOf((dot * 0.58f).toSp().value, 15f).sp }
                for (c in cyl) {
                    val (x, y, right) = art.place(c.number)
                    val tone = when (c.level) { 3 -> Bad; 2 -> Warn; 1 -> Good; else -> tc(0xFF5A6372) }
                    if (lit) {
                        // a cylinder whose count is rising misses its turn and pulses slowly instead
                        val rising = (rate[c.number] ?: 0) > 0
                        val g = if (rising) 0.5f - 0.5f * kotlin.math.cos(slow * 2 * Math.PI).toFloat() else EngineRules.glow(phase, c.number)
                        val halo = dot * (1.25f + 0.55f * g)
                        if (g > 0.02f) Box(Modifier.offset(w * x - halo / 2, h * y - halo / 2).size(halo).clip(CircleShape).background((if (rising) Warn else tc(0xFFBFE3FF)).copy(alpha = 0.34f * g)))
                    }
                    Box(
                        Modifier.offset(w * x - dot / 2, h * y - dot / 2).size(dot).clip(CircleShape)
                            .background(if (c.level >= 2) tone.copy(alpha = 0.92f) else tc(0xFF12161D)).border(2.dp, tone, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text(c.number.toString(), fontSize = numSize, lineHeight = numSize, fontWeight = FontWeight.Bold, color = if (c.level >= 2) tc(0xFF12161D) else tone, maxLines = 1) }
                    // the count sits outboard of the coil, over the exhaust side
                    val label = (c.drive?.toString() ?: if (c.average != null) "0" else "") + (rate[c.number]?.let { " +$it" } ?: "")
                    val lw = w * 0.16f
                    Text(
                        label, fontSize = if (c.level >= 2) 19.sp else 14.sp, fontWeight = if (c.level >= 2) FontWeight.Bold else FontWeight.Normal,
                        color = if (c.level >= 2) tone else Dim, maxLines = 1, textAlign = if (right) TextAlign.Start else TextAlign.End,
                        modifier = Modifier.offset(if (right) w * x + dot * 0.75f else w * x - dot * 0.75f - lw, h * y - 12.dp).width(lw),
                    )
                }
            }
        }
        if (trims) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            // bank 1 is under the side of the picture it is drawn on
            val b1 = "Bank 1 · ${car.bank1Side}" to EngineRules.trims(d.stft1, d.ltft1)
            val b2 = "Bank 2 · ${car.bank2Side}" to EngineRules.trims(d.stft2, d.ltft2)
            for ((i, b) in (if (art.bank1Right) listOf(b2, b1) else listOf(b1, b2)).withIndex()) Column(horizontalAlignment = if (i == 0) Alignment.Start else Alignment.End) {
                Text(b.first, fontSize = 13.sp, color = Dim, maxLines = 1)
                Text(b.second ?: "—", fontSize = 14.sp, color = if (b.second == null) Dim else tc(0xFFD5DAE1), maxLines = 1)
            }
        }
        Text(
            when {
                any -> "Misfires this drive, counted by the engine computer" + (if (rate.isNotEmpty()) "  ·  + last half minute" else "") + if (cyl.any { it.coded }) "  ·  red: a code is stored" else ""
                Diag.mode06Busy -> "Reading the engine computer's misfire counters…"
                !Obd.live -> "No misfire counts yet"
                else -> "This engine computer did not report misfire counters"
            },
            fontSize = 13.sp, color = Dim, maxLines = if (trims) 1 else 2, textAlign = TextAlign.Center, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** The misfire counts by bank and cylinder, as figures under the drawing. Nothing is drawn until the engine computer has reported them. */
@Composable
fun MisfireCounts(car: Car, art: EngineArt) {
    val codes = Diag.scan?.faults.orEmpty().map { it.code }
    val cyl = EngineRules.cylinders(art.cylinders, if (MisfireWatch.at > Diag.mode06At) MisfireWatch.results else Diag.mode06, codes)
    if (cyl.none { it.level > 0 }) return
    Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 8.dp)) {
        for (first in listOf(true, false)) {
            val side = cyl.filter { (art.place(it.number).third == art.bank1Right) == first }.sortedBy { it.number }
            if (side.isEmpty()) continue
            Text("Bank ${if (first) 1 else 2}, ${if (first) car.bank1Side else car.bank2Side}", fontSize = 12.sp, color = Dim, maxLines = 1)
            Row(Modifier.fillMaxWidth()) {
                side.forEach { c ->
                    Column(Modifier.weight(1f)) {
                        Text(c.drive?.toString() ?: if (c.average != null) "0" else "—", fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = when (c.level) { 3 -> Bad; 2 -> Warn; else -> Color.White }, maxLines = 1)
                        Text("cylinder ${c.number}", fontSize = 12.sp, color = Dim, maxLines = 1)
                    }
                }
            }
        }
    }
}
