package com.cardash.app

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * Looking things up in the drive recordings (docs/CHECKS.md 5l): any recorded reading, over any span of time, added
 * up the same way whatever the question. Otto's brain asks and works the answer out itself, so no question has to
 * be thought of in advance here. Figures come back in the driver's units. Nothing here uses Android, so it is
 * tested on the computer.
 */
object Records {
    /** One reading kept in the recordings: the name Otto asks by, its column in the file, how it is shown, and what it is. */
    class Col(val key: String, val column: String, val kind: String, val about: String)

    val COLS = listOf(
        Col("engine_speed", "rpm", "rpm", "engine speed"),
        Col("road_speed", "speedKmh", "speed", "road speed"),
        Col("coolant_temp", "coolantC", "temp", "engine coolant temperature"),
        Col("oil_temp", "oilC", "temp", "engine oil temperature"),
        Col("intake_air_temp", "intakeC", "temp", "air temperature going into the engine"),
        Col("outside_temp", "ambientC", "temp", "outside air temperature from the engine computer"),
        Col("battery_volts", "voltage", "volts", "system voltage at the diagnostic plug"),
        Col("battery_volts_engine_computer", "ecuVolts", "volts", "system voltage as the engine computer measures it"),
        Col("throttle", "throttlePct", "pct", "throttle opening"),
        Col("engine_load", "loadPct", "pct", "engine load"),
        Col("fuel_level", "fuelPct", "pct", "fuel in the tank"),
        Col("air_flow", "mafGs", "gs", "air drawn in by the engine"),
        Col("manifold_pressure", "mapKpa", "kpa", "intake manifold pressure"),
        Col("barometer", "baroKpa", "kpa", "air pressure outside"),
        Col("short_fuel_trim_bank_1", "stft1", "trim", "short-term fuel trim, bank 1"),
        Col("long_fuel_trim_bank_1", "ltft1", "trim", "long-term fuel trim, bank 1"),
        Col("short_fuel_trim_bank_2", "stft2", "trim", "short-term fuel trim, bank 2"),
        Col("long_fuel_trim_bank_2", "ltft2", "trim", "long-term fuel trim, bank 2"),
        Col("rear_oxygen_sensor_bank_1", "o2b1s2", "volts", "oxygen sensor after the catalyst, bank 1"),
        Col("rear_oxygen_sensor_bank_2", "o2b2s2", "volts", "oxygen sensor after the catalyst, bank 2"),
        Col("evap_purge", "purgePct", "pct", "fuel vapour purge valve"),
        Col("check_engine_light", "mil", "share", "share of the time the check-engine light was on"),
        Col("stored_codes", "dtcCount", "num", "number of stored fault codes"),
        Col("converter_slip", "tcmSlipRpm", "rpm", "torque converter slip, from the transmission computer"),
        Col("gear_ratio", "tcmRatio", "num", "gear ratio, from the transmission computer"),
        Col("trans_fluid_temp", "tcmFluidC", "temp", "transmission fluid temperature"),
        // recorded from version 3 of the file; earlier drives do not have them
        Col("cabin_temp", "cabinC", "temp", "air temperature inside, from the climate module's one cabin sensor"),
        Col("outside_temp_climate", "outsideC", "temp", "outside air temperature from the climate module"),
        Col("sun_driver_side", "sunDriverW", "sun", "sunlight on the driver side"),
        Col("sun_passenger_side", "sunPassengerW", "sun", "sunlight on the passenger side"),
        Col("set_temp_driver", "setDriverC", "temp", "temperature the driver side is set to"),
        Col("set_temp_passenger", "setPassengerC", "temp", "temperature the passenger side is set to"),
        Col("set_temp_rear", "setRearC", "temp", "temperature the rear is set to"),
        Col("fan_speed", "fan", "num", "climate fan step"),
    )
    fun col(name: String): Col? = name.trim().lowercase(Locale.US).replace(' ', '_').let { n -> COLS.firstOrNull { it.key == n || it.column.lowercase(Locale.US) == n } }

    private val DAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    private val AGO = Regex("^(\\d{1,3}) ?(?:d|days?)(?: ago)?$")
    private val DATE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[t ](\\d{1,2}):(\\d{2}))?$")

    /**
     * A point in time from a word: now, today, yesterday, a weekday (the most recent one, today included), "3 days ago",
     * or a date with or without a time. A day alone means its first moment, or its last when [end] is set. Null when
     * the word is none of these.
     */
    fun moment(word: String, now: Long, end: Boolean, zone: TimeZone = TimeZone.getDefault()): Long? {
        val w = word.trim().lowercase(Locale.US)
        val c = Calendar.getInstance(zone); c.timeInMillis = now
        fun day(): Long {
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            if (end) c.add(Calendar.DAY_OF_YEAR, 1)
            return c.timeInMillis
        }
        if (w.isEmpty() || w == "now") return now
        if (w == "today") return day()
        if (w == "yesterday") { c.add(Calendar.DAY_OF_YEAR, -1); return day() }
        DAYS.indexOf(w).takeIf { it >= 0 }?.let { c.add(Calendar.DAY_OF_YEAR, -((c.get(Calendar.DAY_OF_WEEK) - (it + 1) + 7) % 7)); return day() }
        AGO.find(w)?.let { c.add(Calendar.DAY_OF_YEAR, -it.groupValues[1].toInt()); return day() }
        DATE.find(w)?.let { m ->
            val g = m.groupValues
            c.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt())
            if (g[4].isEmpty()) return day()
            c.set(Calendar.HOUR_OF_DAY, g[4].toInt()); c.set(Calendar.MINUTE, g[5].toInt()); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
        return null
    }

    /** From and to as milliseconds. No start means seven days back; no end means now. Null when a word is not understood or the span is empty. */
    fun span(from: String, to: String, now: Long, zone: TimeZone = TimeZone.getDefault()): Pair<Long, Long>? {
        val a = if (from.isBlank()) now - 7 * 86_400_000L else moment(from, now, false, zone) ?: return null
        val b = moment(to, now, true, zone) ?: return null
        return if (b > a) a to b else null
    }

    class Agg { var n = 0; var sum = 0.0; var min = Float.MAX_VALUE; var max = -Float.MAX_VALUE; var first = 0f; var last = 0f
        fun add(v: Float) { if (n == 0) first = v; n++; sum += v; if (v < min) min = v; if (v > max) max = v; last = v }
        val avg get() = (sum / n).toFloat()
    }
    /** What one group of readings adds up to: how long, how far, how much fuel, and each asked reading. */
    class Group(val name: String) {
        var samples = 0; var km = 0.0; var fuelL = 0.0; var runS = 0.0; var idleS = 0.0
        val drives = HashSet<Long>()
        val aggs = LinkedHashMap<String, Agg>()
    }

    /** Which readings count: all of them, or only those taken in one state of the engine. */
    val ONLY = listOf("any", "engine_running", "moving", "stopped_engine_running", "warmed_up")
    val SPLITS = listOf("none", "day", "drive")

    /**
     * Adds one drive file's readings between [from] and [to] into [groups]. Distance is road speed added up over time
     * and fuel is air flow turned into gasoline, the same sums as the weekly summary (an estimate, and said to be).
     */
    fun scan(lines: Sequence<String>, cols: List<Col>, from: Long, to: Long, only: String, split: String, zone: TimeZone, groups: LinkedHashMap<String, Group>) {
        var start = -1L
        var head = DriveLog.COLUMNS
        var idx = cols.map { head.indexOf(it.column) }
        var iRpm = head.indexOf("rpm"); var iSpeed = head.indexOf("speedKmh"); var iCool = head.indexOf("coolantC"); var iMaf = head.indexOf("mafGs")
        var last = -1L
        val dayFmt = SimpleDateFormat("EEE MMM d", Locale.US).apply { timeZone = zone }
        val driveFmt = SimpleDateFormat("EEE MMM d h:mm a", Locale.US).apply { timeZone = zone }
        for (line in lines) {
            if (line.isEmpty()) continue
            if (line.startsWith("# cardash drive")) { start = Regex("start=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: -1L; continue }
            if (line[0] == 'm') {
                head = line.split(','); idx = cols.map { head.indexOf(it.column) }
                iRpm = head.indexOf("rpm"); iSpeed = head.indexOf("speedKmh"); iCool = head.indexOf("coolantC"); iMaf = head.indexOf("mafGs"); continue
            }
            if (line[0] == '#' || start < 0) continue
            val c = line.split(',')
            val ms = c[0].toLongOrNull() ?: continue
            val t = start + ms
            val dt = if (last >= 0) (ms - last).coerceIn(0, 5000) / 1000.0 else 0.0
            last = ms
            if (t < from || t >= to) continue
            fun f(i: Int) = if (i < 0) null else c.getOrNull(i)?.toFloatOrNull()
            val rpm = f(iRpm) ?: 0f; val v = f(iSpeed) ?: 0f
            val gn = when (split) { "day" -> dayFmt.format(Date(t)); "drive" -> "Drive of " + driveFmt.format(Date(start)); else -> "" }
            val g = groups.getOrPut(gn) { Group(gn) }
            g.drives += start
            g.km += v * dt / 3600.0
            if (rpm > 400f) { g.runS += dt; if (v == 0f) g.idleS += dt; f(iMaf)?.let { g.fuelL += it * dt / 14.7 / 745.0 } }
            val counts = when (only) {
                "engine_running" -> rpm > 400f
                "moving" -> v > 0f
                "stopped_engine_running" -> rpm > 400f && v == 0f
                "warmed_up" -> (f(iCool) ?: 0f) >= 80f
                else -> true
            }
            if (!counts) continue
            g.samples++
            cols.forEachIndexed { j, col -> f(idx[j])?.let { g.aggs.getOrPut(col.key) { Agg() }.add(it) } }
        }
    }

    fun show(kind: String, v: Float, imperial: Boolean): String = when (kind) {
        "temp" -> if (imperial) "${Math.round(v * 9f / 5f + 32f)}°F" else "${Math.round(v)}°C"
        "speed" -> if (imperial) "${Math.round(v * 0.621371f)} mph" else "${Math.round(v)} km/h"
        "volts" -> String.format(Locale.US, "%.2f V", v)
        "rpm" -> "${Math.round(v)} rpm"
        "pct" -> String.format(Locale.US, "%.1f%%", v)
        "trim" -> String.format(Locale.US, "%+.1f%%", v)
        "kpa" -> "${Math.round(v)} kPa"
        "gs" -> String.format(Locale.US, "%.1f g/s", v)
        "share" -> "${Math.round(v * 100f)}% of the time"
        "sun" -> "${Math.round(v)} W/m2"
        else -> String.format(Locale.US, "%.2f", v)
    }
    private fun time(s: Double): String { val m = Math.round(s / 60.0); return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }

    /** The groups in words. A reading with nothing in a group is said to be not recorded there, never left out or filled in. */
    fun text(groups: Collection<Group>, cols: List<Col>, only: String, imperial: Boolean): String = groups.take(40).joinToString(" | ") { g ->
        val dist = if (imperial) String.format(Locale.US, "%.1f miles", g.km * 0.621371) else String.format(Locale.US, "%.1f km", g.km)
        val fuel = if (g.fuelL > 0.05) ", about " + (if (imperial) String.format(Locale.US, "%.2f gallons", g.fuelL / 3.78541) else String.format(Locale.US, "%.1f litres", g.fuelL)) + " of fuel (an estimate from air flow)" else ""
        val head = (if (g.name.isEmpty()) "" else g.name + ": ") + "${g.drives.size} drive${if (g.drives.size == 1) "" else "s"}, $dist, engine running ${time(g.runS)} of which ${time(g.idleS)} stopped$fuel."
        val rows = cols.joinToString(" ") { col ->
            val a = g.aggs[col.key]
            if (a == null || a.n == 0) "${col.key}: not recorded here."
            else "${col.key}: average ${show(col.kind, a.avg, imperial)}" + (if (col.kind == "share") "" else ", lowest ${show(col.kind, a.min, imperial)}, highest ${show(col.kind, a.max, imperial)}, first ${show(col.kind, a.first, imperial)}, last ${show(col.kind, a.last, imperial)}") + ", over ${time(a.n.toDouble())} of readings${if (only != "any" && only in ONLY) " taken while $only" else ""}."
        }
        if (rows.isEmpty()) head else "$head $rows"
    } + if (groups.size > 40) " | (${groups.size - 40} more not shown; ask for a shorter span)" else ""
}
