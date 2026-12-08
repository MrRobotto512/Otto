package com.cardash.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RecordsTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long = Calendar.getInstance(utc).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis
    // Monday 7 December 2026, 15:00
    private val now = at(2026, 12, 7, 15)

    @Test fun aDayMeansItsStartOrItsEnd() {
        assertEquals(at(2026, 12, 7), Records.moment("today", now, false, utc))
        assertEquals(at(2026, 12, 8), Records.moment("today", now, true, utc))
        assertEquals(at(2026, 12, 6), Records.moment("yesterday", now, false, utc))
        assertEquals(at(2026, 12, 6), Records.moment("Sunday", now, false, utc))
        assertEquals(at(2026, 12, 7), Records.moment("sunday", now, true, utc))
        assertEquals(at(2026, 12, 7), Records.moment("monday", now, false, utc))
        assertEquals(at(2026, 12, 1), Records.moment("tuesday", now, false, utc))
        assertEquals(at(2026, 12, 4), Records.moment("3 days ago", now, false, utc))
        assertEquals(at(2026, 11, 30), Records.moment("2026-11-30", now, false, utc))
        assertEquals(at(2026, 11, 30, 8, 30), Records.moment("2026-11-30T08:30", now, true, utc))
        assertEquals(now, Records.moment("", now, true, utc))
        assertNull(Records.moment("last full moon", now, false, utc))
    }

    @Test fun aSpanDefaultsToTheLastSevenDaysAndRefusesNonsense() {
        assertEquals((now - 7 * 86_400_000L) to now, Records.span("", "", now, utc))
        assertEquals(at(2026, 12, 6) to at(2026, 12, 7), Records.span("sunday", "sunday", now, utc))
        assertNull(Records.span("today", "yesterday", now, utc))
        assertNull(Records.span("whenever", "", now, utc))
    }

    @Test fun everyReadingNamesARealColumn() {
        Records.COLS.forEach { assertTrue(it.column, it.column in DriveLog.COLUMNS) }
        assertEquals(Records.COLS.size, Records.COLS.map { it.key }.toSet().size)
        assertEquals("coolantC", Records.col("Coolant temp")?.column)
        assertEquals("coolantC", Records.col("coolantC")?.column)
        assertNull(Records.col("tyre pressure"))
    }

    private fun row(head: List<String>, ms: Long, vararg v: Pair<String, Number>): String { val m = v.toMap(); return head.joinToString(",") { if (it == "ms") ms.toString() else m[it]?.toString() ?: "" } }
    private fun drive(start: Long, head: List<String>, secs: Int, f: (Int) -> Array<Pair<String, Number>>) =
        sequenceOf("# cardash drive v=3 car=x start=$start", head.joinToString(",")) + (0 until secs).asSequence().map { row(head, it * 1000L, *f(it)) }

    @Test fun addsUpAnyReadingOverTheSpanAsked() {
        val start = at(2026, 12, 6, 10)
        val g = LinkedHashMap<String, Records.Group>()
        val cols = listOf(Records.col("coolant_temp")!!, Records.col("cabin_temp")!!)
        // an hour at 60 km/h; coolant climbs from 20 to 90 over the first ten minutes
        val lines = drive(start, DriveLog.COLUMNS, 3600) { s -> arrayOf("rpm" to 1500, "speedKmh" to 60, "coolantC" to minOf(90, 20 + s * 70 / 600), "mafGs" to 10, "cabinC" to 22) }
        Records.scan(lines, cols, at(2026, 12, 6), at(2026, 12, 7), "any", "none", utc, g)
        val t = g.values.single()
        assertEquals(60.0, t.km, 0.1)
        assertEquals(1, t.drives.size)
        assertEquals(3600.0, t.runS, 1.5)
        assertEquals(20f, t.aggs["coolant_temp"]!!.min); assertEquals(90f, t.aggs["coolant_temp"]!!.max)
        assertEquals(22f, t.aggs["cabin_temp"]!!.avg, 0.01f)
        val warm = LinkedHashMap<String, Records.Group>()
        Records.scan(lines, cols, at(2026, 12, 6), at(2026, 12, 7), "warmed_up", "none", utc, warm)
        assertTrue(warm.values.single().aggs["coolant_temp"]!!.min >= 80f)
        // only the second half hour
        val half = LinkedHashMap<String, Records.Group>()
        Records.scan(lines, cols, start + 1_800_000L, at(2026, 12, 7), "any", "none", utc, half)
        assertEquals(30.0, half.values.single().km, 0.1)
        // none of it on another day
        val none = LinkedHashMap<String, Records.Group>()
        Records.scan(lines, cols, at(2026, 12, 5), at(2026, 12, 6), "any", "none", utc, none)
        assertTrue(none.isEmpty())
    }

    @Test fun anOlderFileWithoutAColumnSaysNotRecordedRatherThanGuessing() {
        val old = DriveLog.COLUMNS.filter { it != "cabinC" }
        val g = LinkedHashMap<String, Records.Group>()
        val cols = listOf(Records.col("coolant_temp")!!, Records.col("cabin_temp")!!)
        Records.scan(drive(at(2026, 12, 6, 10), old, 120) { arrayOf("rpm" to 700, "speedKmh" to 0, "coolantC" to 88) }, cols, 0, now, "any", "day", utc, g)
        assertEquals("Sun Dec 6", g.keys.single())
        val said = Records.text(g.values, cols, "any", true)
        assertTrue(said, "cabin_temp: not recorded here." in said)
        assertTrue(said, "coolant_temp: average 190°F" in said)
        assertTrue(said, "0.0 miles" in said)
    }

    @Test fun splitsByDriveAndByDay() {
        val g = LinkedHashMap<String, Records.Group>()
        val cols = listOf(Records.col("road_speed")!!)
        for (h in listOf(8, 17)) Records.scan(drive(at(2026, 12, 6, h), DriveLog.COLUMNS, 600) { arrayOf("rpm" to 1500, "speedKmh" to 36) }, cols, 0, now, "any", "drive", utc, g)
        assertEquals(2, g.size)
        assertTrue(g.keys.first(), g.keys.first().startsWith("Drive of Sun Dec 6 8:00"))
        assertEquals(6.0, g.values.first().km, 0.05)
    }

    @Test fun theRowCarriesTheClimateColumns() {
        val c = DriveLog.row(0, VehicleData(), null, floatArrayOf(22.5f, 30f, Float.NaN, 400f, 21f, 23f, Float.NaN, 3f)).split(',')
        assertEquals(DriveLog.COLUMNS.size, c.size)
        assertEquals("22.5", c[DriveLog.COLUMNS.indexOf("cabinC")])
        assertEquals("", c[DriveLog.COLUMNS.indexOf("sunDriverW")])
        assertEquals("3", c[DriveLog.COLUMNS.indexOf("fan")])
        assertEquals(DriveLog.COLUMNS.size, DriveLog.row(0, VehicleData(), null).split(',').size)
    }
}
