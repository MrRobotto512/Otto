package com.cardash.app

/*
 * The weekly summary: what the recorded drives of the last seven days add up to.
 *
 * It is worked out from the drive recordings themselves (DriveLog), so it covers every recorded drive, including ones
 * from before this was written. A drive shorter than two minutes is not recorded and so is not counted.
 *
 * Distance is road speed added up over time. Fuel is the engine's measured air flow turned into gasoline (14.7 parts
 * air to one of fuel, 745 g to the litre): an estimate, and said to be one. Nothing here uses Android, so it is
 * tested on the computer.
 */

/** One recorded drive, added up. */
class DriveSum(val startMs: Long, val km: Double, val fuelL: Double, val runS: Double, val idleS: Double, val style: com.cardash.link.SnapStyle? = null)

/** Several drives together. */
class WeekSum(val drives: Int, val km: Double, val fuelL: Double, val runS: Double, val idleS: Double) {
    /** Null until there is enough driving and fuel for the figure to mean anything. */
    val mpg: Double? get() = if (km > 3 && fuelL > 0.2) (km * 0.621371) / (fuelL / 3.78541) else null
    val gallons: Double get() = fuelL / 3.78541
}

object Week {
    const val DAYS_MS = 7 * 86_400_000L

    /** Adds up one drive file. Null when it has no start time (not a drive file). */
    fun drive(lines: Sequence<String>): DriveSum? {
        var start = -1L
        var last = -1L
        var km = 0.0; var fuel = 0.0; var run = 0.0; var idle = 0.0
        val style = com.cardash.link.StyleRules.Counter()
        for (line in lines) {
            if (line.startsWith("# cardash drive")) { start = Regex("start=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: -1L; continue }
            val (ms, d) = DriveLog.parse(line) ?: continue
            style.feed(ms, d.speedKmh)
            if (last >= 0) {
                // a gap in the readings counts for five seconds at most, the same as the live counters
                val dt = (ms - last).coerceIn(0, 5000) / 1000.0
                val v = d.speedKmh ?: 0f
                km += v * dt / 3600.0
                if ((d.rpm ?: 0f) > 400f) {
                    run += dt
                    if (v == 0f) idle += dt
                    d.mafGs?.let { fuel += it * dt / 14.7 / 745.0 }
                }
            }
            last = ms
        }
        return if (start < 0) null else DriveSum(start, km, fuel, run, idle, style.done())
    }

    /** The drives that started in [from, to). */
    fun total(all: List<DriveSum>, from: Long, to: Long): WeekSum {
        val l = all.filter { it.startMs in from until to }
        return WeekSum(l.size, l.sumOf { it.km }, l.sumOf { it.fuelL }, l.sumOf { it.runS }, l.sumOf { it.idleS })
    }
}

/** What a finished drive came to, for the card shown at key-off. */
class TripDone(val km: Double, val fuelL: Double, val seconds: Int)

/**
 * Notices the end of a drive. Fed once a second with whether the engine is running and the trip computer's distance
 * and fuel. Six seconds after an engine that ran for at least a minute and a half stops, it gives the trip once.
 * A shorter run (moving the truck in the driveway) gives nothing. Pure, so it is tested on the PC.
 */
class KeyOff {
    private var ran = 0
    private var off = 0
    private var km0 = 0.0
    private var fuel0 = 0.0
    private var km = 0.0
    private var fuel = 0.0

    fun step(running: Boolean, tripKm: Double, tripFuelL: Double): TripDone? {
        if (running) {
            if (ran == 0) { km0 = tripKm; fuel0 = tripFuelL }
            // the trip computer was zeroed on the way: count from the zero
            if (tripKm < km0 || tripFuelL < fuel0) { km0 = 0.0; fuel0 = 0.0 }
            // the figures are taken while the engine runs: the counters can be cleared when the link to the truck drops
            km = tripKm - km0; fuel = tripFuelL - fuel0
            ran++; off = 0
            return null
        }
        if (ran == 0 || ++off < 6) return null
        val done = if (ran >= 90) TripDone(km, fuel, ran) else null
        ran = 0; off = 0
        return done
    }
}
