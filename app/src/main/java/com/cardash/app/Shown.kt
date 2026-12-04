package com.cardash.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp

/**
 * The readings as the dashboards draw them. Everything is the vehicle's own reading except that speed and engine
 * speed glide to each new value over about a third of a second, because readings arrive in steps. They always end
 * exactly on the reading, and nothing else in the app (checks, warnings, recordings, Otto) uses this copy.
 */
object Shown {
    var data by mutableStateOf(VehicleData())
        internal set

    /** Goes up by one each time the link to the vehicle comes up; the start-up animations play on it. */
    var startTick by mutableIntStateOf(0)
        internal set

    /** How quickly a shown number closes on its reading, in seconds (time to cover about two thirds of the gap). */
    const val GLIDE_S = 0.16f

    /** One step of the glide. Pure, so it is tested on the PC. */
    fun step(shown: Float?, reading: Float?, dt: Float, snap: Float, fromZero: Boolean): Float? = when {
        reading == null -> null
        shown == null -> if (fromZero) 0f else reading
        abs(reading - shown) <= snap -> reading
        else -> shown + (reading - shown) * (1f - exp(-dt / GLIDE_S))
    }
}

/** Speed for the dashboards: the gliding copy when it comes from the vehicle, otherwise GPS as it is. */
fun shownSpeed(): Pair<Float?, String> {
    val (kmh, src) = currentSpeed()
    return (if (src == "OBD") Shown.data.speedKmh ?: kmh else kmh) to src
}

/** Keeps [Shown] following the readings. Runs only while a number is still moving. */
@Composable
fun ShownDriver() {
    LaunchedEffect(Unit) {
        var wasLive = false
        var zeroUntil = 0L
        var last = 0L
        var s: Float? = null
        var r: Float? = null
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
            last = now
            val t = Obd.data
            val live = Obd.live
            if (live && !wasLive) { Shown.startTick++; zeroUntil = now + 3_000_000_000L; s = null; r = null }
            wasLive = live
            // at start-up the numbers count up from nothing to the first readings
            val fromZero = now < zeroUntil
            s = Shown.step(s, t.speedKmh, dt, 0.15f, fromZero)
            r = Shown.step(r, t.rpm, dt, 3f, fromZero)
            val out = if (s == t.speedKmh && r == t.rpm) t else t.copy(speedKmh = s, rpm = r)
            if (out != Shown.data) Shown.data = out
            if (out === t) {
                // settled: wait for the next reading without waking every frame
                snapshotFlow { Obd.data to Obd.live }.first { it.first !== t || it.second != live }
                last = 0L
            }
        }
    }
}
