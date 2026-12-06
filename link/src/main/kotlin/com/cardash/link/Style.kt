package com.cardash.link

import java.util.Locale

/** How a drive was driven, counted from the vehicle's own speed readings. */
class SnapStyle(val topKmh: Int, val hardStops: Int, val hardStarts: Int, val fastS: Int)

/**
 * The new-driver figures: top speed, hard stops, hard starts and time at high speed. They are counted from the speed
 * the engine computer reports about once a second, so a very short jab can be missed and nothing here is a
 * measurement of g-force. The thresholds are fixed and stated on the screen that shows the counts.
 */
object StyleRules {
    /** A change of this much speed in one second is "hard": 11 km/h, about 7 mph, roughly a third of a g. */
    const val HARD_KMH_S = 11.0
    /** Past this a reading is a glitch, not driving: no truck stops at more than a g. */
    const val GLITCH_KMH_S = 40.0
    /** "Fast" is 80 mph and over. */
    const val FAST_KMH = 129.0
    private const val MI = 0.621371

    /** Fed each speed reading of a drive in order; [done] gives the counts. A missing reading breaks the chain, it is not zero. */
    class Counter {
        private var lastMs = -1L; private var lastV = 0.0
        private var top = 0.0; private var stops = 0; private var starts = 0; private var fastMs = 0L
        private var braking = false; private var surging = false

        fun feed(ms: Long, kmh: Float?) {
            if (kmh == null || kmh < 0f || kmh > 300f) { lastMs = -1; braking = false; surging = false; return }
            val v = kmh.toDouble()
            if (lastMs >= 0) {
                val dt = (ms - lastMs) / 1000.0
                if (dt in 0.5..2.5) {
                    val rate = (v - lastV) / dt
                    if (Math.abs(rate) > GLITCH_KMH_S) { braking = false; surging = false }
                    else {
                        // one stretch of hard braking is one stop, however many readings it spans
                        if (rate <= -HARD_KMH_S) { if (!braking) stops++; braking = true } else if (rate > -HARD_KMH_S / 2) braking = false
                        if (rate >= HARD_KMH_S) { if (!surging) starts++; surging = true } else if (rate < HARD_KMH_S / 2) surging = false
                        if (v >= FAST_KMH && lastV >= FAST_KMH) fastMs += (ms - lastMs)
                    }
                } else { braking = false; surging = false }
            }
            if (v > top) top = v
            lastMs = ms; lastV = v
        }

        fun done() = SnapStyle(Math.round(top).toInt(), stops, starts, (fastMs / 1000).toInt())
    }

    fun speed(kmh: Int, imperial: Boolean): String = if (imperial) "${Math.round(kmh * MI)} mph" else "$kmh km/h"
    private fun count(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"
    private fun fast(s: Int): String? = if (s < 30) null else if (s < 90) "about a minute over 80 mph" else "${Math.round(s / 60.0)} min over 80 mph"

    /** One line for a drive: "Top 62 mph · 1 hard stop · 0 hard starts". */
    fun line(s: SnapStyle, imperial: Boolean): String =
        listOfNotNull("Top " + speed(s.topKmh, imperial), count(s.hardStops, "hard stop"), count(s.hardStarts, "hard start"), fast(s.fastS)).joinToString(" · ")

    /** Several drives together. Null when none of them carries the figures. */
    fun total(drives: List<SnapDrive>): SnapStyle? {
        val s = drives.mapNotNull { it.style }
        return if (s.isEmpty()) null else SnapStyle(s.maxOf { it.topKmh }, s.sumOf { it.hardStops }, s.sumOf { it.hardStarts }, s.sumOf { it.fastS })
    }

    /** What the thresholds are, for the foot of the panel that shows the counts. */
    fun note(imperial: Boolean): String = String.format(Locale.US,
        "A hard stop or start is a change of %s or more in a second. Counted from the vehicle's speed reading every second or two, so a very brief one can be missed.",
        if (imperial) "7 mph" else "11 km/h")
}
