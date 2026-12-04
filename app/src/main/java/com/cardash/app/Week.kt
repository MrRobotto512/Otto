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
class DriveSum(val startMs: Long, val km: Double, val fuelL: Double, val runS: Double, val idleS: Double)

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
        for (line in lines) {
            if (line.startsWith("# cardash drive")) { start = Regex("start=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: -1L; continue }
            val (ms, d) = DriveLog.parse(line) ?: continue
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
        return if (start < 0) null else DriveSum(start, km, fuel, run, idle)
    }

    /** The drives that started in [from, to). */
    fun total(all: List<DriveSum>, from: Long, to: Long): WeekSum {
        val l = all.filter { it.startMs in from until to }
        return WeekSum(l.size, l.sumOf { it.km }, l.sumOf { it.fuelL }, l.sumOf { it.runS }, l.sumOf { it.idleS })
    }
}
