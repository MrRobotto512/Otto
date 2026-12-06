package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The health checks, tried against made-up drives with a known fault and against drives recorded on the vehicles.
 * Each test name says what docs/CHECKS.md promises. A check is changed there first, then here, then in the code.
 */
class HealthChecksTest {
    private fun List<String>.has(part: String) = any { it.contains(part) }

    // ------------------------------------------------------------ nothing wrong

    @Test fun `a healthy truck that lowers its charging voltage raises nothing`() {
        val r = Replay()
        repeat(8) { assertEquals("drive ${it + 1}", emptyList<String>(), r.run(Replay.drive(20))) }
        val f = r.findings()
        assertFalse("no banner-level finding: $f", f.any { it.startsWith("1") || it.startsWith("2") })
        assertTrue("the low typical voltage is still noted for the maintainer: $f", f.has("Charging runs low, and the alternator is working"))
    }

    // ------------------------------------------------------------ charging

    @Test fun `a weak alternator that never reaches full voltage is reported at the next start`() {
        val r = Replay()
        repeat(3) { r.run(Replay.drive(20, volts = { 13.1f })) }
        assertTrue(r.findings().toString(), r.findings().has("1 Charging is weak"))
        assertTrue("banner at the fourth start", r.run(Replay.drive(20, volts = { 13.1f })).has("1 Charging is weak"))
        assertTrue("and kept in the warning history", Health.warned.any { it.title == "Charging is weak" && it.cleared == 0L })
    }

    @Test fun `the warning history records when a warning stops`() {
        val r = Replay()
        repeat(4) { r.run(Replay.drive(20, volts = { 13.1f })) }
        repeat(4) { r.run(Replay.drive(20)) } // alternator replaced
        val w = Health.warned.first { it.title == "Charging is weak" }
        assertTrue("stopped: cleared=${w.cleared}", w.cleared != 0L)
    }

    @Test fun `an alternator that dies on the road is called within four minutes`() {
        val r = Replay()
        // fine for ten minutes, then the voltage sags to battery level over a minute
        val got = r.run(Replay.drive(20, volts = { s -> if (s < 600) 14.0f else (14.0f - (s - 600) * 0.03f).coerceAtLeast(12.0f) }))
        assertTrue(got.toString(), got.has("2 The battery is not charging"))
        assertTrue("saved as an event", Health.events.any { it.title == "The battery is not charging" })
    }

    @Test fun `a short dip in voltage is not called a charging failure`() {
        val r = Replay()
        val got = r.run(Replay.drive(20, volts = { s -> if (s in 600..690) 12.2f else Replay.healthyVolts(s) }))
        assertFalse(got.toString(), got.has("not charging"))
    }

    @Test fun `resting at 12 point 7 volts is not called a charging failure while driving`() {
        val r = Replay()
        val got = r.run(Replay.drive(30, volts = { s -> if (s < 240) 14.2f else 12.7f }))
        assertFalse(got.toString(), got.has("not charging"))
    }

    // ------------------------------------------------------------ cooling

    @Test fun `overheating is called after ten seconds`() {
        val r = Replay()
        val got = r.run(Replay.drive(20, coolant = { s -> if (s < 900) 90f else (90f + (s - 900) * 0.2f).coerceAtMost(118f) }))
        assertTrue(got.toString(), got.has("2 The engine is overheating"))
    }

    @Test fun `a hot day at 108 C is not called overheating`() {
        val r = Replay()
        val got = r.run(Replay.drive(20, coolant = { s -> if (s < 600) 90f else 108f }))
        assertFalse(got.toString(), got.has("overheating"))
    }

    @Test fun `a five second sensor spike is not called overheating`() {
        val r = Replay()
        val got = r.run(Replay.drive(20, coolant = { s -> if (s in 700..704) 125f else 90f }))
        assertFalse(got.toString(), got.has("overheating"))
    }

    // ------------------------------------------------------------ check-engine light

    @Test fun `the check-engine light coming on mid-drive is reported and saved`() {
        val r = Replay()
        val got = r.run(Replay.drive(20, mil = { it > 700 }))
        assertTrue(got.toString(), got.has("1 The check-engine light just came on"))
        assertTrue(Health.events.any { it.title.contains("check-engine light") })
    }

    // ------------------------------------------------------------ unproven limits stay quiet

    @Test fun `limits not yet proven for the vehicle are noted but raise no banner`() {
        val r = Replay()
        // runs hot once warm, and far off on fuel: both general-practice limits
        repeat(4) { assertEquals(emptyList<String>(), r.run(Replay.drive(25, warmC = 108f, ltft1 = 22f))) }
        val f = r.findings()
        assertTrue(f.toString(), f.has("0 The engine is running hot") && f.has("0 Fuel mixture is far off on bank 1"))
    }

    // ------------------------------------------------------------ recordings

    @Test fun `a recorded line reads back as the same readings`() {
        val d = VehicleData(speedKmh = 62.4f, rpm = 2296f, coolantC = 88.5f, voltage = 13.12f, throttlePct = 18f, ltft1 = -1.6f, runtimeS = 700f, milOn = true, dtcCount = 2)
        val (ms, back) = DriveLog.parse(DriveLog.row(4000, d, null))!!
        assertEquals(4000L, ms)
        assertEquals(d.copy(rpm = 2296f), back)
        assertEquals(null, DriveLog.parse("#E 100 flare"))
    }

    @Test fun `the body computer's door byte is read one switch per bit`() {
        fun open(door: Int) = Body.decode(IntArray(45).also { it[4] = door }, Packs.byId("nissan-armada-2009"))!!.open
        assertEquals(listOf("Driver door"), open(0x20))
        assertEquals(listOf("Passenger door"), open(0x10))
        assertEquals(listOf("Rear right door"), open(0x08))
        assertEquals(listOf("Rear left door"), open(0x04))
        assertEquals(listOf("Tailgate"), open(0x02))
        assertEquals(emptyList<String>(), open(0x00))
        val b = Body.decode(IntArray(45).also { it[2] = 0x08; it[5] = 0x40 }, Packs.byId("nissan-armada-2009"))!!
        assertEquals(listOf("Parking lights"), Body.decode(IntArray(45).also { it[38] = 0x04 }, Packs.byId("nissan-armada-2009"))!!.lit)
        assertEquals(listOf("Headlights", "Fog lights"), Body.decode(IntArray(45).also { it[38] = 0x01; it[39] = 0x80 }, Packs.byId("nissan-armada-2009"))!!.lit)
        assertEquals(true, b.learned["Brake pedal"]); assertEquals(true, b.learned["Lock button"]); assertEquals(false, b.learned["Unlock button"])
    }

    @Test fun `a business asked for by name is the closest one of that name`() {
        val far = Place("Dairy Queen", "another town", 30.5, -97.0)
        val close = Place("Dairy Queen Grill & Chill", "this town", 30.01, -97.01)
        val other = Place("Queen Street Dairy", "", 30.001, -97.001)
        val burger = Place("Burger King", "", 30.0, -97.0)
        assertEquals(close, Nav.nearestNamed("the local dairy queen", listOf(far, burger, close), 30.0, -97.0))
        assertEquals(close, Nav.nearestNamed("Dairy Queen", listOf(far, other, close), 30.0, -97.0))
        assertEquals(null, Nav.nearestNamed("dairy queen", listOf(burger), 30.0, -97.0))
        // an address is left to the search service
        assertEquals(null, Nav.nearestNamed("100 Queen Street", listOf(other), 30.0, -97.0))
    }
    @Test fun `a shown number glides to its reading and ends exactly on it`() {
        var v: Float? = 30f
        val seen = ArrayList<Float>()
        repeat(120) { v = Shown.step(v, 60f, 1f / 60f, 0.15f, false); seen += v!! }
        assertTrue("never overshoots", seen.all { it in 30f..60f })
        assertTrue("always moving toward the reading", seen.zipWithNext().all { (a, b) -> b >= a })
        assertTrue("most of the way in a third of a second", seen[20] > 53f)
        assertEquals("exactly the reading within a second", 60f, seen[60], 0f)
        // no reading shows no number; a first reading shows at once, or from zero at start-up
        assertEquals(null, Shown.step(44f, null, 0.016f, 0.15f, false))
        assertEquals(72f, Shown.step(null, 72f, 0.016f, 0.15f, false))
        assertEquals(0f, Shown.step(null, 72f, 0.016f, 0.15f, true))
    }

    @Test fun `a music request is split into what to play and which app`() {
        fun s(t: String) = Music.split(t).let { it.first to it.second?.name }
        assertEquals("tame impala" to "Pandora", s("tame impala on pandora"))
        assertEquals("" to "Pandora", s("Pandora"))
        assertEquals("" to "Amazon Music", s("my amazon music"))
        assertEquals("90s rock playlist" to "YouTube Music", s("90s rock playlist from YouTube Music"))
        assertEquals("Hotel California by the Eagles" to null, s("Hotel California by the Eagles"))
        // a song that only mentions an app's name in passing is not sent there
        assertEquals("amazon by the band" to null, s("amazon by the band"))
        assertEquals("Amazon Music", Music.named("amazon music")?.name)
        assertEquals(null, Music.named(""))
    }

    @Test fun `trip fuel and cost follow the economy and the price the driver set`() {
        // too little of this trip behind us: the vehicle's usual figure
        assertEquals(15.0 to false, Fuel.mpg(5.0, 2.0, 15f))
        // 100 km on 20 L is 11.76 mpg, and it is the trip's own
        val (m, own) = Fuel.mpg(100.0, 20.0, 15f)
        assertEquals(11.76, m, 0.01); assertTrue(own)
        // a wild trip figure is held in bounds
        assertEquals(40.0, Fuel.mpg(100.0, 0.5, 15f).first, 0.0)
        // 30 miles at 15 mpg is 2 gallons; at $3.00 that is $6.00
        assertEquals(2.0, Fuel.gallons(30 * 1609.344, 15.0), 1e-9)
        assertEquals(6.0, Fuel.cost(30 * 1609.344, 15.0, 3f)!!, 1e-6)
        // no price set: no cost at all, rather than a guess
        assertEquals(null, Fuel.cost(30 * 1609.344, 15.0, 0f))
        assertEquals("$6.00", Fuel.money(6.0)); assertEquals("$42", Fuel.money(41.6))
    }

    @Test fun `low fuel is the gauge under 12 percent or a range short of the route`() {
        assertEquals(Fuel.LOW, Fuel.low(11.9f, 80.0, 0.0))
        assertEquals(null, Fuel.low(12f, 80.0, 0.0))
        assertEquals(null, Fuel.low(null, null, 50.0))
        // 100 km of range, 95 km to go: inside the 10% margin
        assertEquals(Fuel.SHORT, Fuel.low(40f, 100.0, 95.0))
        assertEquals(null, Fuel.low(40f, 100.0, 90.0))
        // no route under way: range alone raises nothing
        assertEquals(null, Fuel.low(40f, 30.0, 0.0))
        // both true: the gauge is the one given
        assertEquals(Fuel.LOW, Fuel.low(5f, 20.0, 95.0))
    }

    @Test fun `a gas price is taken only from words that give one`() {
        assertEquals(2.89f, Fuel.saidPrice("gas is 2.89"))
        assertEquals(3f, Fuel.saidPrice("set the gas price to $3"))
        assertEquals(2.89f, Fuel.saidPrice("Gas is at 289"))
        assertEquals(null, Fuel.saidPrice("navigate to gas at 5th street"))
        assertEquals(null, Fuel.saidPrice("gas is 45"))
        assertEquals(null, Fuel.saidPrice("how much gas is left"))
        assertEquals(3.29f, Fuel.saidPrice("premium gas is $3.29")); assertTrue(Fuel.saidPremium("Premium gas is $3.29"))
        assertEquals(2.65f, Fuel.saidPrice("regular is 2.65")); assertTrue(!Fuel.saidPremium("regular is 2.65"))
        // each vehicle is costed at the grade it takes
        assertEquals(true, Cars.list.first { it.id == "armada" }.premium)
        assertEquals(true, Cars.list.first { it.id == "qx56" }.premium)
        // four vehicles, each with its own name to match a decoded VIN against
        assertEquals(4, Cars.list.map { it.id }.toSet().size)
        assertEquals(4, Cars.list.map { it.name.substringAfterLast(' ').lowercase() }.toSet().size)
        val maxima = Cars.list.first { it.id == "maxima" }
        assertEquals(3.5f, maxima.litres); assertEquals("firewall side", maxima.bank1Side); assertEquals(false, maxima.rearClimate)
        assertEquals(null, Trans.box(maxima))
        assertEquals(7, Trans.box(Cars.list.first { it.id == "qx80" })!!.ratios.size)
        // premium unless the driver has said regular is in the tank
        assertEquals(true, Fuel.premiumFor(takesPremium = true, other = false))
        assertEquals(false, Fuel.premiumFor(takesPremium = true, other = true))
    }

    @Test fun `a question about deals names the restaurant, and an answer is made fit to speak`() {
        assertEquals("dairy queen", Deals.asked("Any deals at Dairy Queen?"))
        assertEquals("sonic", Deals.asked("coupons for sonic today"))
        assertEquals("", Deals.asked("are there any specials there"))
        assertEquals("", Deals.asked("any deals"))
        assertEquals(null, Deals.asked("take me to dairy queen"))
        assertEquals("Tuesday: buy one Blizzard, get one for 1.99. See dq.com", Deals.clean("**Tuesday:** buy one Blizzard,\n* get one for 1.99. See [dq.com](https://x.y)"))
        // a place is one to eat at only when the search's own labels say so
        assertTrue(Deals.isFood(listOf("fast food", "RESTAURANT")))
        assertTrue(Deals.isFood(listOf("ice_cream")))
        assertTrue(!Deals.isFood(listOf("petrol station", "PETROL_STATION")))
        assertTrue(!Deals.isFood(emptyList()))
        // a long answer stops at the end of a sentence
        val long = Deals.clean("One offer runs all week. ".repeat(40))
        assertTrue(long.length <= 420 && long.endsWith("."))
    }

    @Test fun `music a call stopped starts again when the call is over`() {
        // playing, the call rings and the player stops, nobody answers: back two seconds after the ringing ends
        var r = RingResume()
        assertEquals(null, r.step(0, false, "pandora"))
        assertEquals(null, r.step(1000, false, null))       // the player lost the sound a moment before the ring was seen
        assertEquals(null, r.step(2000, true, null))
        assertEquals(null, r.step(20000, true, null))
        assertEquals(null, r.step(21000, false, null))
        assertEquals("pandora", r.step(23000, false, null))
        assertEquals(null, r.step(24000, false, null))      // once only
        // the player came back by itself: left alone
        r = RingResume(); r.step(0, false, "ytm"); r.step(1000, true, null); r.step(9000, false, null)
        assertEquals(null, r.step(10000, false, "ytm")); assertEquals(null, r.step(13000, false, null))
        // nothing was playing before the call: nothing is started
        r = RingResume(); r.step(0, false, null); r.step(1000, true, null); r.step(5000, false, null)
        assertEquals(null, r.step(8000, false, null))
        // music paused a minute before the call stays paused
        r = RingResume(); r.step(0, false, "pandora"); r.step(60000, false, null); r.step(61000, true, null); r.step(70000, false, null)
        assertEquals(null, r.step(73000, false, null))
    }

    @Test fun `a week is the recorded drives added up`() {
        // ten minutes at 60 km/h and 20 g/s of air, a reading every second, then a minute stopped with the engine running
        val lines = ArrayList<String>()
        lines += "# cardash drive v=2 car=armada start=1000000"
        lines += DriveLog.COLUMNS.joinToString(",")
        for (s in 0..600) lines += DriveLog.row(s * 1000L, VehicleData(rpm = 1800f, speedKmh = 60f, mafGs = 20f), null)
        for (s in 601..660) lines += DriveLog.row(s * 1000L, VehicleData(rpm = 650f, speedKmh = 0f, mafGs = 4f), null)
        val d = Week.drive(lines.asSequence())!!
        assertEquals(1000000L, d.startMs)
        assertEquals(10.0, d.km, 0.01)                     // 600 s at 60 km/h
        assertEquals(660.0, d.runS, 0.01); assertEquals(60.0, d.idleS, 0.01)
        assertEquals((600 * 20 + 60 * 4) / 14.7 / 745.0, d.fuelL, 1e-6)
        // a hole in the readings counts for five seconds, not for its whole length
        val gap = Week.drive(sequenceOf("# cardash drive v=2 car=armada start=5", DriveLog.row(0, VehicleData(rpm = 1800f, speedKmh = 72f), null), DriveLog.row(60000, VehicleData(rpm = 1800f, speedKmh = 72f), null)))!!
        assertEquals(0.1, gap.km, 1e-6)
        assertEquals(null, Week.drive(sequenceOf("not a drive file")))
        // only the drives that started inside the seven days are counted
        val day = 86_400_000L
        val all = listOf(DriveSum(1 * day, 10.0, 3.0, 600.0, 60.0), DriveSum(9 * day, 20.0, 6.0, 1200.0, 0.0), DriveSum(12 * day, 5.0, 1.5, 300.0, 30.0))
        val w = Week.total(all, 13 * day - Week.DAYS_MS, 13 * day)
        assertEquals(2, w.drives); assertEquals(25.0, w.km, 1e-9)
        assertEquals(25 * 0.621371 / (7.5 / 3.78541), w.mpg!!, 1e-6)
        assertEquals(null, Week.total(all, 100 * day, 107 * day).mpg)
    }

    @Test fun `typed search shows both sources, the closest of the name first`() {
        val far = Place("Dairy Queen", "the map service's, far", 30.20, -97.00)
        val street = Place("Dairy Queen Road", "", 30.01, -97.01)
        val near = Place("Dairy Queen", "OpenStreetMap's, near", 30.002, -97.002)
        val same = Place("DQ Grill", "same spot as the far one", 30.2001, -97.0001)
        val got = Nav.merge("dairy queen", listOf(far, street), listOf(near, same), 30.0, -97.0)
        assertEquals(listOf(near, far, street), got)        // the near one first, the same-spot double left out
        // an address is not a business name: the map service's order is kept
        assertEquals(listOf(far, street, near), Nav.merge("123 main st", listOf(far, street), listOf(near), 30.0, -97.0))
        // no position: nothing can be called closest
        assertEquals(listOf(far, near), Nav.merge("dairy queen", listOf(far), listOf(near), null, null))
    }

    @Test fun `key off after a real drive gives the trip once`() {
        var k = KeyOff()
        var got: TripDone? = null
        for (s in 0 until 600) assertEquals(null, k.step(true, 100.0 + s * 0.01, 10.0 + s * 0.001))
        for (s in 0 until 5) assertEquals(null, k.step(false, 106.0, 10.6))   // could be a stall: wait
        got = k.step(false, 0.0, 0.0)                                         // the counters cleared as the link dropped
        assertEquals(5.99, got!!.km, 1e-9); assertEquals(0.599, got.fuelL, 1e-9); assertEquals(600, got.seconds)
        assertEquals(null, k.step(false, 106.0, 10.6))                        // once only
        // moving the truck in the driveway: nothing
        k = KeyOff(); repeat(40) { k.step(true, 1.0, 1.0) }; repeat(10) { assertEquals(null, k.step(false, 1.0, 1.0)) }
        // the trip computer zeroed mid-drive: counted from the zero
        k = KeyOff(); repeat(100) { k.step(true, 50.0, 5.0) }; repeat(100) { k.step(true, 2.0, 0.2) }
        repeat(5) { k.step(false, 2.0, 0.2) }
        assertEquals(2.0, k.step(false, 2.0, 0.2)!!.km, 1e-9)
    }

    @Test fun `only a whole short answer is an answer to a warning`() {
        assertEquals(Alerts.DETAILS, Alerts.answer("Details"))
        assertEquals(Alerts.DETAILS, Alerts.answer("hey otto, show me the details."))
        assertEquals(Alerts.DETAILS, Alerts.answer("what does that mean?"))
        assertEquals(Alerts.DISMISS, Alerts.answer("dismiss"))
        assertEquals(Alerts.DISMISS, Alerts.answer("Okay"))
        assertEquals(Alerts.DISMISS, Alerts.answer("otto close that warning"))
        assertEquals(null, Alerts.answer("show me the details of my last trip"))
        assertEquals(null, Alerts.answer("take me to walmart"))
        assertEquals(null, Alerts.answer("okay take me home"))
        assertEquals(null, Alerts.answer("clear the codes"))
        assertEquals(null, Alerts.answer(""))
    }

    @Test fun `a demo drive stays on the route line and stops at its end`() {
        // 100 m north, then 100 m east (near enough, at the equator)
        val step = 100.0 / 110574.0
        val lat = doubleArrayOf(0.0, step, step); val lon = doubleArrayOf(0.0, 0.0, 100.0 / 111320.0)
        val cum = doubleArrayOf(0.0, 100.0, 200.0)
        var p = DemoDrive.along(lat, lon, cum, 50.0)
        assertEquals(step / 2, p[0], 1e-9); assertEquals(0.0, p[1], 1e-9); assertEquals(0.0, p[2], 0.5)      // half way up, heading north
        p = DemoDrive.along(lat, lon, cum, 150.0)
        assertEquals(step, p[0], 1e-9); assertEquals(lon[2] / 2, p[1], 1e-9); assertEquals(90.0, p[2], 0.5)  // half way along, heading east
        p = DemoDrive.along(lat, lon, cum, 5000.0)
        assertEquals(lat[2], p[0], 1e-9); assertEquals(lon[2], p[1], 1e-9)                                   // never past the end
        p = DemoDrive.along(lat, lon, cum, -5.0)
        assertEquals(0.0, p[0], 1e-9); assertEquals(0.0, p[1], 1e-9)                                         // never before the start
    }

    @Test fun `chimes are short and quiet`() {
        for (kind in listOf(Chime.NOTE, Chime.URGENT, Chime.ARRIVE, Chime.WAKE)) {
            val s = Chime.samples(kind)
            assertTrue(s.size in 8000..66150)                                 // under a second and a half
            val peak = s.maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue(peak in 5000..7300)                                    // about a fifth of full scale, never more
            assertTrue(kotlin.math.abs(s.last().toInt()) < 400)               // died away by the end: no click
        }
    }

    @Test fun `the demo drive recorded on the tablet replays`() {
        val text = javaClass.getResource("/demo-drive.csv")!!.readText()
        val rows = text.lines().mapNotNull { DriveLog.parse(it) }
        assertTrue("rows: ${rows.size}", rows.size >= 120)
        assertTrue(rows.all { it.second.rpm != null && it.second.voltage != null })
        Replay().run(rows.map { it.second }) // must not throw
    }

    // ------------------------------------------------------------ the maintainer's report

    @Test fun `the report lays out what was kept, and nothing about where the vehicle was`() {
        val r = Replay()
        repeat(4) { r.run(Replay.drive(20, volts = { 13.1f })) }           // weak alternator
        r.run(Replay.drive(20, mil = { it > 700 }))                         // check-engine light on the road
        repeat(3) { r.run(Replay.drive(20)) }                               // repaired
        val html = Report.html()
        File("build").mkdirs(); File("build/report-sample.html").writeText(html)
        for (part in listOf("Warning history", "Charging is weak", "Stopped", "The check-engine light just came on", "Trends", "Drives", "Service", "Fuel"))
            assertTrue("report has: $part", html.contains(part))
        assertEquals("8 drives in the table", 8, Regex("<tr><td><span class=\"n\">\\d+ \\w+ \\d{4}, ").findAll(html.substringAfter("<h2>Drives</h2>").substringBefore("<h2>")).count())
        for (never in listOf("latitude", "longitude", "VIN"))
            assertFalse("report must not mention $never", html.contains(never, ignoreCase = true))
    }

    /** Every real drive pulled from the tablet into cardash/recordings is replayed, and what it raised is written to a report. */
    @Test fun `real recorded drives replay, with a report of what each raised`() {
        val dir = File("../recordings")
        val files = dir.listFiles { f -> f.name.endsWith(".csv") && !f.name.startsWith("demo-") }?.sortedBy { it.name } ?: emptyList()
        val out = StringBuilder("Replay of ${files.size} recorded drive(s)\n")
        files.groupBy { it.name.substringBefore('-') }.forEach { (car, drives) ->
            val r = Replay()
            out.append("\n$car\n")
            drives.forEach { f ->
                val rows = Replay.timed(f)

                val mins = if (rows.size > 1) (rows.last().first - rows.first().first) / 60_000 else 0
                val each = if (rows.size > 1) (rows.last().first - rows.first().first) / 100 / (rows.size - 1) / 10.0 else 0.0
                val got = r.run(rows.map { it.second }, rows.map { it.first }, trans = each <= 1.2)
                out.append("  ${f.name}: $mins min, a reading every $each s${if (each > 1.2) " (too far apart to replay the transmission checks)" else ""}, raised ${if (got.isEmpty()) "nothing" else got.joinToString("; ")}\n")
            }
            out.append("  findings after all drives: ${r.findings().ifEmpty { listOf("none") }.joinToString("; ")}\n")
            out.append("  events: ${Health.events.joinToString("; ") { it.title }.ifEmpty { "none" }}\n")
        }
        File("build").mkdirs()
        File("build/replay-report.txt").writeText(out.toString())
        println(out)
    }
}
