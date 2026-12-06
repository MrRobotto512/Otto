package com.cardash.link

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class LinkTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun `key derivation matches the published test vector`() {
        // RFC 5869, test case 1
        val okm = Hkdf.derive(hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"), hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertArrayEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test fun `pairing text survives the round trip and rejects anything else`() {
        val secret = LinkRules.newSecret(); val id = LinkRules.newId()
        val p = LinkRules.parsePair(LinkRules.pairText(id, "Dad's truck: Armada", secret))!!
        assertEquals(id, p.tabletId); assertEquals("Dad's truck: Armada", p.name); assertArrayEquals(secret, p.secret)
        for (bad in listOf("", "hello", "otto-pair:1:xyz:abc:name", "otto-pair:2:$id:AAAA:n", "otto-pair:1:$id:AAAA:n", LinkRules.pairText(id, "n", secret).dropLast(60)))
            assertNull(bad, LinkRules.parsePair(bad))
        assertEquals(6, LinkRules.mark(secret).length); assertFalse(LinkRules.newId() == LinkRules.newId())
    }

    /** A phone and a tablet joined over the loopback network, the tablet's greeting on its own thread. Sockets stay open for the test. */
    private fun pair(phoneSecret: ByteArray, tabletSecrets: List<ByteArray>): Pair<Result<LinkChannel>, Result<LinkHandshake.Accepted>> {
        val server = ServerSocket(0)
        var t: Result<LinkHandshake.Accepted>? = null
        val th = thread { val c = server.accept(); t = runCatching { LinkHandshake.tablet(c.getInputStream(), c.getOutputStream()) { tabletSecrets } }; if (t!!.isFailure) c.close() }
        val c = Socket("127.0.0.1", server.localPort).apply { soTimeout = 5000 }
        val p = runCatching { LinkHandshake.phone(c.getInputStream(), c.getOutputStream(), "0123456789abcdef", phoneSecret) }
        th.join(5000); server.close()
        return p to t!!
    }

    @Test fun `two ends with the same secret talk both ways`() {
        val s = LinkRules.newSecret()
        val (p, t) = pair(s, listOf(LinkRules.newSecret(), s)) // the right secret is found among the candidates
        val phone = p.getOrThrow(); val tablet = t.getOrThrow()
        assertEquals("0123456789abcdef", tablet.phoneId); assertArrayEquals(s, tablet.secret)
        phone.send("one"); phone.send("two \u00e9\u4e2d"); tablet.channel.send("back")
        assertEquals("one", tablet.channel.receive()); assertEquals("two \u00e9\u4e2d", tablet.channel.receive()); assertEquals("back", phone.receive())
    }

    @Test fun `a phone with the wrong secret is turned away and learns nothing`() {
        val (p, t) = pair(LinkRules.newSecret(), listOf(LinkRules.newSecret()))
        assertTrue(t.exceptionOrNull() is LinkException); assertTrue(p.isFailure)
        val (p2, t2) = pair(LinkRules.newSecret(), emptyList())
        assertTrue(t2.exceptionOrNull() is LinkException); assertTrue(p2.isFailure)
    }

    @Test fun `a tablet without the secret cannot pass itself off`() {
        // a fake tablet that answers the greeting with made-up bytes
        val out = ByteArrayOutputStream()
        val fake = ByteArrayInputStream(ByteArray(16) { 7 } + byteArrayOf(0, 0, 0, 28) + ByteArray(28) { 9 })
        val r = runCatching { LinkHandshake.phone(fake, out, "0123456789abcdef", LinkRules.newSecret()) }
        assertTrue(r.exceptionOrNull() is LinkException)
    }

    @Test fun `changed, repeated and reordered messages end the link`() {
        val key = LinkRules.newSecret(); val other = LinkRules.newSecret()
        fun sealed(vararg texts: String): List<ByteArray> = texts.map { ByteArrayOutputStream().also { o -> LinkChannel(ByteArrayInputStream(ByteArray(0)), o, key, other).apply { repeat(texts.indexOf(it)) { _ -> send("pad") }; o.reset(); send(it) } }.toByteArray() }
        fun reader(bytes: ByteArray) = LinkChannel(ByteArrayInputStream(bytes), ByteArrayOutputStream(), other, key)
        val (a, b) = sealed("first", "second")
        assertEquals("first", reader(a + b).receive())
        reader(a + b).let { r -> r.receive(); assertEquals("second", r.receive()); assertNull(r.receive()) }
        assertTrue(runCatching { reader(a + a).apply { receive() }.receive() }.exceptionOrNull() is LinkException) // repeated
        assertTrue(runCatching { reader(b + a).receive() }.exceptionOrNull() is LinkException) // out of order
        val flipped = a.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertTrue(runCatching { reader(flipped).receive() }.exceptionOrNull() is LinkException)
        assertTrue(runCatching { reader(a.copyOf(a.size - 3)).receive() }.exceptionOrNull() is LinkException) // cut short
        assertTrue(runCatching { reader(byteArrayOf(0x7f, 0, 0, 0)).receive() }.exceptionOrNull() is LinkException) // absurd length
        assertTrue(runCatching { LinkChannel(ByteArrayInputStream(a), ByteArrayOutputStream(), key, other).receive() }.exceptionOrNull() is LinkException) // wrong key
    }

    @Test fun `it works over a real network socket`() {
        val s = LinkRules.newSecret()
        ServerSocket(0).use { server ->
            var got: String? = null
            val th = thread { server.accept().use { c -> val a = LinkHandshake.tablet(c.getInputStream(), c.getOutputStream()) { listOf(s) }; got = a.channel.receive(); a.channel.send(Msg.ack("0123456789abcdef", true, "On the map.")) } }
            Socket("127.0.0.1", server.localPort).use { c ->
                val ch = LinkHandshake.phone(c.getInputStream(), c.getOutputStream(), "0123456789abcdef", s)
                ch.send(Msg.dest(Dest("0123456789abcdef", "Home Depot", "Home Depot", null, null)))
                val ack = Msg.parse(ch.receive()!!)!!
                assertEquals("ack", ack.getString("t")); assertTrue(ack.getBoolean("ok"))
            }
            th.join(5000)
            assertEquals("Home Depot", Msg.readDest(JSONObject(got!!))!!.query)
        }
    }

    @Test fun `shared text becomes a destination without guessing`() {
        fun d(s: String) = DestRules.fromShare(s)
        d("1600 Amphitheatre Parkway, Mountain View, CA")!!.let { assertEquals("1600 Amphitheatre Parkway, Mountain View, CA", it.query); assertFalse(it.exact) }
        // a short link holds no place: the words shared with it become the search, the link is not used
        d("Franklin Barbecue\n900 E 11th St, Austin, TX 78702\nhttps://maps.app.goo.gl/AbCdEf123")!!.let { assertEquals("Franklin Barbecue, 900 E 11th St, Austin, TX 78702", it.query); assertFalse(it.exact) }
        assertNull(d("https://maps.app.goo.gl/AbCdEf123")); assertNull(d("   ")); assertNull(d("geo:0,0"))
        d("https://www.google.com/maps/place/Zilker+Park/@30.2669624,-97.7728593,15z/data=xyz")!!.let { assertTrue(it.exact); assertEquals(30.2669624, it.lat!!, 1e-9); assertEquals(-97.7728593, it.lon!!, 1e-9); assertEquals("Zilker Park", it.label) }
    }

    @Test fun `map links and geo addresses give exact points only when they hold them`() {
        fun d(s: String) = DestRules.fromShare(s)
        d("https://maps.google.com/?q=30.2500,-97.7500")!!.let { assertTrue(it.exact); assertEquals(30.25, it.lat!!, 1e-9); assertEquals("Dropped pin", it.label) }
        d("geo:30.2672,-97.7431")!!.let { assertTrue(it.exact); assertEquals(-97.7431, it.lon!!, 1e-9) }
        d("geo:0,0?q=30.2672,-97.7431(Capitol)")!!.let { assertTrue(it.exact); assertEquals(30.2672, it.lat!!, 1e-9) }
        d("geo:0,0?q=Texas+State+Capitol")!!.let { assertFalse(it.exact); assertEquals("Texas State Capitol", it.query) }
        assertNull(d("geo:95.0,200.0")); assertNull(d("https://example.com/@999.123,5.123"))
        // a destination crosses the link whole, and a malformed one is refused on arrival
        val back = Msg.readDest(JSONObject(Msg.dest(d("geo:30.2672,-97.7431?q=Capitol")!!)))!!
        assertTrue(back.exact); assertEquals("Capitol", back.label)
        assertNull(Msg.readDest(JSONObject("{\"t\":\"dest\",\"id\":\"0123456789abcdef\",\"lat\":300,\"lon\":1}")))
        assertNull(Msg.readDest(JSONObject("{\"t\":\"dest\",\"id\":\"nope\",\"query\":\"x\"}")))
        assertNull(Msg.readDest(JSONObject("{\"t\":\"dest\",\"id\":\"0123456789abcdef\",\"query\":\"  \"}")))
        assertNotNull(Msg.parse(Msg.ping())); assertNull(Msg.parse("not json")); assertNull(Msg.parse("{}"))
    }

    @Test fun `the parked spot is the last still, sharp, recent fix`() {
        val now = 1_000_000_000L
        fun pos(lat: Double, speed: Float = 0f, acc: Float = 8f, ageMs: Long = 5_000) = Pos(lat, -97.7, acc, speed, now - ageMs)
        assertNotNull(ParkRules.parked(pos(30.25), now))
        assertNull(ParkRules.parked(pos(30.25, speed = 12f), now))          // still driving when the link dropped
        assertNull(ParkRules.parked(pos(30.25, acc = 80f), now))            // too vague to walk to
        assertNull(ParkRules.parked(pos(30.25, ageMs = 200_000), now))      // too old to say where it stopped
        assertNull(ParkRules.parked(null, now)); assertNull(ParkRules.parked(Pos(30.25, -97.7, 8f, 0f, now + 5_000), now))
        val old = pos(30.25, ageMs = 86_400_000)
        // a good last fix replaces the old spot
        assertEquals(30.30, ParkRules.after(old, listOf(pos(30.28, speed = 20f, ageMs = 60_000), pos(30.30)), now)!!.lat, 1e-9)
        // nothing heard this time: the old spot stands
        assertEquals(30.25, ParkRules.after(old, emptyList(), now)!!.lat, 1e-9)
        // heard, never good, but never anywhere else either: the old spot stands
        assertEquals(30.25, ParkRules.after(old, listOf(pos(30.25, acc = 90f)), now)!!.lat, 1e-9)
        // seen somewhere else and no good last fix: the old spot is wrong and is forgotten, nothing is guessed
        assertNull(ParkRules.after(old, listOf(pos(30.40, speed = 25f)), now)); assertNull(ParkRules.after(null, listOf(pos(30.40, speed = 25f)), now))
        assertEquals(111_195.0, ParkRules.metres(30.0, -97.0, 31.0, -97.0), 50.0)
        assertEquals("just now", ParkRules.ago(now - 20_000, now)); assertEquals("1 minute ago", ParkRules.ago(now - 61_000, now)); assertEquals("3 hours ago", ParkRules.ago(now - 3 * 3_600_000L - 5, now)); assertEquals("2 days ago", ParkRules.ago(now - 49 * 3_600_000L, now))
    }

    @Test fun `a position crosses the link only when every figure is possible`() {
        val now = 5_000_000L
        val p = PosMsg.read(JSONObject(PosMsg.pos(30.2672, -97.7431, 6.5f, 0.2f, 4_000)), now)!!
        assertEquals(30.2672, p.lat, 1e-9); assertEquals(6.5f, p.acc, 1e-4f); assertEquals(now - 4_000, p.at)
        for (bad in listOf("{\"t\":\"pos\",\"lat\":30,\"lon\":-97}", "{\"t\":\"pos\",\"lat\":0,\"lon\":0,\"acc\":5,\"speed\":0,\"age\":1}", "{\"t\":\"pos\",\"lat\":95,\"lon\":1,\"acc\":5,\"speed\":0,\"age\":1}",
            "{\"t\":\"pos\",\"lat\":30,\"lon\":-97,\"acc\":5,\"speed\":0,\"age\":-5}", "{\"t\":\"pos\",\"lat\":30,\"lon\":-97,\"acc\":5,\"speed\":900,\"age\":1}", "{\"t\":\"dest\"}"))
            assertNull(bad, PosMsg.read(JSONObject(bad), now))
    }

    private fun sample(now: Long, id: String = "armada") = Snap(
        id, "Armada", true, 62f, now - 3_600_000, 380.0, 12.5f, now - 7_200_000, 0, now - 3_600_000, 15_530.0, 310f,
        listOf(SnapNote(0, "Engine oil and filter is due soon", "92% used, by distance"), SnapNote(1, "Charging is weak", "Usually 13.1 V")),
        listOf(SnapService("oil", "Engine oil and filter", 0.92f, "Last done 1 Jun"), SnapService("brake", "Brake fluid", null, "Not logged yet.")),
        listOf(SnapDrive(now - 2 * 86_400_000L, 20.0, 3.0, 1500, 300), SnapDrive(now - 9 * 86_400_000L, 100.0, 12.0, 4000, 200)),
        listOf(SnapFill(now - 5 * 86_400_000L, 18.5f, 96f, 5.9f)),
        listOf(SnapLog("oil", "Engine oil and filter", now - 150 * 86_400_000L)),
    )

    @Test fun `a summary survives the trip and impossible figures are dropped one by one`() {
        val now = 1_800_000_000_000L
        val s = SnapMsg.read(JSONObject(SnapMsg.write(sample(now))))!!
        assertEquals("Armada", s.car); assertEquals(62f, s.fuelPct!!, 1e-4f); assertEquals(now - 3_600_000, s.fuelAt); assertEquals(380.0, s.rangeKm!!, 1e-9)
        assertEquals(12.5f, s.restV!!, 1e-4f); assertEquals(0, s.codes); assertEquals(2, s.notes.size); assertEquals(2, s.service.size); assertNull(s.service[1].used)
        assertEquals(2, s.drives.size); assertTrue(s.drives[0].start < s.drives[1].start); assertEquals(5.9f, s.fills[0].kmPerL!!, 1e-4f)
        // a fuel level with no time, a voltage no battery has, a drive that idled longer than it ran: each is dropped alone
        val o = JSONObject(SnapMsg.write(sample(now)))
        o.remove("fuelAt"); o.put("restV", 40.0); o.getJSONArray("drives").getJSONObject(0).put("idleS", 999_999); o.getJSONArray("notes").getJSONObject(0).put("title", "")
        val b = SnapMsg.read(o)!!
        assertNull(b.fuelPct); assertNull(b.rangeKm); assertNull(b.restV); assertEquals(1, b.drives.size); assertEquals(1, b.notes.size); assertEquals(0, b.codes)
        // nothing known is nothing shown
        val bare = SnapMsg.read(JSONObject("{\"t\":\"snap\",\"id\":\"armada\",\"car\":\"Armada\"}"))!!
        assertNull(bare.fuelPct); assertNull(bare.codes); assertTrue(bare.drives.isEmpty())
        assertNull(SnapMsg.read(JSONObject("{\"t\":\"snap\"}"))); assertNull(SnapMsg.read(JSONObject("{\"t\":\"pos\",\"car\":\"x\"}")))
    }

    @Test fun `the summary is worded from what is known and nothing else`() {
        val now = 1_800_000_000_000L
        val s = sample(now)
        assertEquals("Have it checked this week", SnapRules.headline(s))
        fun with(notes: List<SnapNote>, codes: Int?, drives: List<SnapDrive> = s.drives) = Snap(s.id, s.car, true, null, 0, null, null, 0, codes, if (codes == null) 0 else now, 0.0, 0f, notes, emptyList(), drives, emptyList())
        assertEquals("Nothing to report", SnapRules.headline(with(emptyList(), 0)))
        assertEquals("2 fault codes stored", SnapRules.headline(with(emptyList(), 2)))
        assertEquals("One thing to keep an eye on", SnapRules.headline(with(listOf(SnapNote(0, "a", "")), 0)))
        assertEquals("Deal with this before driving far", SnapRules.headline(with(listOf(SnapNote(0, "a", ""), SnapNote(2, "b", "")), 0)))
        // never "nothing to report" about a truck Otto has not read
        assertEquals("Otto has not read the truck yet", SnapRules.headline(with(emptyList(), null, emptyList())))
        val w = SnapRules.total(s.drives, now - SnapRules.WEEK_MS, now)
        assertEquals(1, w.drives); assertEquals(20.0, w.km, 1e-9); assertEquals(1500L, w.runS)
        assertEquals(15.7, SnapRules.mpg(20.0, 3.0)!!, 0.05); assertNull(SnapRules.mpg(2.0, 3.0)); assertNull(SnapRules.mpg(20.0, 0.1))
        assertEquals("15.7 mpg", SnapRules.economy(20.0, 3.0, true)); assertEquals("15.0 L/100 km", SnapRules.economy(20.0, 3.0, false))
        assertEquals("12.4 mi", SnapRules.dist(20.0, true)); assertEquals("20.0 km", SnapRules.dist(20.0, false)); assertEquals("9,650 mi", SnapRules.dist(15_530.0, true))
        assertEquals("25 min", SnapRules.duration(1500)); assertEquals("1 h 7 min", SnapRules.duration(4000))
        assertEquals("just now", SnapRules.age(now - 30_000, now)); assertEquals("45 min ago", SnapRules.age(now - 45 * 60_000, now)); assertEquals("3 h ago", SnapRules.age(now - 3 * 3_600_000L, now)); assertEquals("2 days ago", SnapRules.age(now - 2 * 86_400_000L - 5, now))
        assertEquals(listOf("Engine oil and filter"), SnapRules.tracked(s).map { it.name })
    }

    @Test fun `a garage keeps each vehicle apart and a job done crosses only when it makes sense`() {
        val now = 1_800_000_000_000L
        val g = SnapMsg.readAll(JSONObject(SnapMsg.writeAll(Garage(listOf(sample(now), sample(now, "c-fordf150")), "c-fordf150"))))!!
        assertEquals(listOf("armada", "c-fordf150"), g.cars.map { it.id }); assertEquals("c-fordf150", g.current)
        assertEquals("oil", g.cars[0].service[0].key); assertEquals(1, g.cars[0].log.size)
        // a vehicle with no usable id is left out, the same vehicle twice counts once, and a "current" that is not listed is nobody
        val o = JSONObject(SnapMsg.writeAll(Garage(listOf(sample(now), sample(now), sample(now, "b")), "zzz")))
        o.getJSONArray("cars").getJSONObject(2).put("id", "Not An Id")
        val b = SnapMsg.readAll(o)!!
        assertEquals(1, b.cars.size); assertEquals("", b.current)
        assertNull(SnapMsg.readAll(JSONObject("{\"t\":\"snap\"}")))
        val id = LinkRules.newId()
        val d = SnapMsg.readDone(JSONObject(SnapMsg.done(SvcDone(id, "armada", "oil", "Engine oil and filter", now - 3_600_000))), now)!!
        assertEquals("armada", d.car); assertEquals("oil", d.key); assertEquals(now - 3_600_000, d.at)
        fun bad(car: String = "armada", key: String = "oil", at: Long = now) = SnapMsg.readDone(JSONObject(SnapMsg.done(SvcDone(id, car, key, "x", at))), now)
        assertNull(bad(car = "../etc")); assertNull(bad(key = "")); assertNull(bad(at = now + 3 * 86_400_000L)); assertNull(bad(at = 0)); assertNotNull(bad())
    }
}

class TripLogTest {
    private val utc = java.util.TimeZone.getTimeZone("UTC")
    private val t0 = 1_780_000_000_000L // 2026-05-28 20:26:40 UTC
    private fun d(n: Int, km: Double = 16.09344, fuelL: Double = 3.78541) = SnapDrive(t0 + n * 3_600_000L, km, fuelL, 1800, 300)

    @Test fun `the phone's record grows and the newer account of a drive wins`() {
        var h = History(emptyList(), emptyList())
        h = SnapRules.merge(h, listOf(d(0), d(1, km = 2.0)), listOf(SnapFill(t0, 20f, 95f, null)))
        // the same drive again, longer now; one new drive; the first has dropped out of the summary
        h = SnapRules.merge(h, listOf(d(2), d(1, km = 9.0)), listOf(SnapFill(t0, 20f, 95f, null), SnapFill(t0 + 5, 12f, 90f, 6.5f)))
        org.junit.Assert.assertEquals(listOf(16.09344, 9.0, 16.09344), h.drives.map { it.km })
        org.junit.Assert.assertEquals(2, h.fills.size)
        // it survives being kept in a file, and a damaged file is an empty record, not a crash
        val back = SnapMsg.readHistory(SnapMsg.history(h))
        org.junit.Assert.assertEquals(h.drives.map { it.start to it.km }, back.drives.map { it.start to it.km })
        org.junit.Assert.assertEquals(6.5f, back.fills[1].kmPerL)
        org.junit.Assert.assertTrue(SnapMsg.readHistory("not json").drives.isEmpty())
        org.junit.Assert.assertTrue(SnapMsg.readHistory("""{"drives":[{"start":5,"km":-1,"fuelL":1,"runS":10,"idleS":0}]}""").drives.isEmpty())
        // the oldest go first when it is full
        val many = SnapRules.merge(History(emptyList(), emptyList()), (0 until SnapRules.KEEP_DRIVES + 10).map { d(it) }, emptyList())
        org.junit.Assert.assertEquals(SnapRules.KEEP_DRIVES, many.drives.size); org.junit.Assert.assertEquals(d(10).start, many.drives.first().start)
    }

    @Test fun `cost needs a price and enough driving`() {
        // 10 miles on one gallon at 3.50
        org.junit.Assert.assertEquals(3.5, SnapRules.cost(3.78541, 3.5f)!!, 0.001)
        org.junit.Assert.assertEquals("35¢ a mile", SnapRules.perDist(16.09344, 3.78541, 3.5f, true))
        org.junit.Assert.assertEquals("22¢ a km", SnapRules.perDist(16.09344, 3.78541, 3.5f, false))
        org.junit.Assert.assertNull(SnapRules.cost(3.78541, null)); org.junit.Assert.assertNull(SnapRules.cost(3.78541, 0f))
        org.junit.Assert.assertNull(SnapRules.perDist(16.0, 3.7, null, true))
        // too short a drive for economy to mean anything: no cost per mile either
        org.junit.Assert.assertNull(SnapRules.perDist(1.0, 0.5, 3.5f, true))
        org.junit.Assert.assertEquals(42.0, SnapRules.fillCost(12f, 3.5f)!!, 0.001); org.junit.Assert.assertNull(SnapRules.fillCost(12f, null))
        org.junit.Assert.assertEquals("$42.00", SnapRules.money(42.0))
    }

    @Test fun `the price crosses with the summary only when it is believable`() {
        fun price(v: String) = SnapMsg.read(org.json.JSONObject("""{"t":"snap","id":"armada","car":"Truck","price":$v}"""))!!.price
        org.junit.Assert.assertEquals(3.09f, price("3.09")); org.junit.Assert.assertNull(price("0")); org.junit.Assert.assertNull(price("99")); org.junit.Assert.assertNull(price("\"x\""))
        org.junit.Assert.assertNull(SnapMsg.read(org.json.JSONObject("""{"t":"snap","id":"armada","car":"Truck"}"""))!!.price)
        val s = Snap("armada", "Truck", true, null, 0, null, null, 0, null, 0, 0.0, 0f, emptyList(), emptyList(), emptyList(), emptyList(), price = 3.09f)
        org.junit.Assert.assertEquals(3.09f, SnapMsg.read(org.json.JSONObject(SnapMsg.write(s)))!!.price)
    }

    @Test fun `the export says what is an estimate and leaves blank what is not known`() {
        val csv = SnapRules.drivesCsv(listOf(d(1, km = 1.0, fuelL = 0.1), d(0)), true, 3.5f, utc).split("\r\n")
        org.junit.Assert.assertEquals("Date,Start,Miles,Engine on (min),Standing (min),Fuel est. (gal),Economy est. (mpg),Fuel cost est.,Phones linked,Top speed (mph),Hard stops,Hard starts", csv[0])
        org.junit.Assert.assertEquals("2026-05-28,20:26,10.0,30,5,1.00,10.0,3.50,,,,", csv[1])
        // a short hop: no economy figure
        org.junit.Assert.assertEquals("2026-05-28,21:26,0.6,30,5,0.03,,0.09,,,,", csv[2])
        org.junit.Assert.assertEquals("", csv[3])
        val metric = SnapRules.drivesCsv(listOf(d(0)), false, null, utc).split("\r\n")
        org.junit.Assert.assertEquals("2026-05-28,20:26,16.1,30,5,3.79,23.5,,,,,", metric[1])
        val fills = SnapRules.fillsCsv(listOf(SnapFill(t0, 20.4f, 95f, null), SnapFill(t0 + 86_400_000L, 12f, 90f, 6.5f)), true, utc).split("\r\n")
        org.junit.Assert.assertEquals("2026-05-28,20:26,20.4,95,", fills[1]); org.junit.Assert.assertEquals("2026-05-29,20:26,12.0,90,15.3", fills[2])
    }
}

class ParkExtrasTest {
    private val min = 60_000L

    @Test fun `a note, photo or timer from the last stop is cleared back at the truck, one just made is kept`() {
        org.junit.Assert.assertFalse(ParkRules.finished(0, 1_000_000))
        org.junit.Assert.assertFalse(ParkRules.finished(1_000_000, 1_000_000 + 9 * min))
        org.junit.Assert.assertTrue(ParkRules.finished(1_000_000, 1_000_000 + 11 * min))
        org.junit.Assert.assertEquals("Level 3 row G", ParkRules.note("Level 3\u0007 row G"))
        org.junit.Assert.assertEquals(200, ParkRules.note("x".repeat(500)).length)
    }

    @Test fun `the meter never shows more time than there is`() {
        val now = 10_000_000L
        org.junit.Assert.assertEquals(now + 90 * min, ParkRules.meterUntil(now, 90))
        org.junit.Assert.assertNull(ParkRules.meterUntil(now, 0)); org.junit.Assert.assertNull(ParkRules.meterUntil(now, 24 * 60 + 1))
        val until = now + 65 * min
        org.junit.Assert.assertEquals("1 h 5 min left", ParkRules.left(until, now))
        org.junit.Assert.assertEquals("1 h 4 min left", ParkRules.left(until, now + 1))
        org.junit.Assert.assertEquals("59 min left", ParkRules.left(until, now + 5 * min + 1))
        org.junit.Assert.assertEquals("Under a minute left", ParkRules.left(until, until - 1))
        org.junit.Assert.assertEquals("Time is up", ParkRules.left(until, until)); org.junit.Assert.assertEquals("Time is up", ParkRules.left(until, until + 99 * min))
        // the early reminder is ten minutes ahead; a meter with less than that left gets only the final one
        org.junit.Assert.assertEquals(until - 10 * min, ParkRules.warnAt(until, now))
        org.junit.Assert.assertNull(ParkRules.warnAt(until, until - 10 * min)); org.junit.Assert.assertNull(ParkRules.warnAt(now + 5 * min, now))
    }
}

class CodesTest {
    private fun snap(codes: Int?, codesAt: Long, faults: List<SnapCode>, faultsAt: Long, mil: Boolean = false) =
        Snap("armada", "Truck", true, null, 0, null, null, 0, codes, codesAt, 0.0, 0f, emptyList(), emptyList(), emptyList(), emptyList(), faults = faults, faultsAt = faultsAt, milOn = mil)
    private val lean = SnapCode("P0171", "Engine", "Stored", "Fuel mixture too lean (driver-side bank 1)", listOf(SnapCause("Vacuum leak", "Smoke-test the intake."), SnapCause("Low fuel delivery", "Fuel pressure.")))
    private val net = SnapCode("U1000", "Body control", "Past", "Network code set by Body control", emptyList())

    @Test fun `codes cross with their meaning and causes, and anything not shaped like a code is dropped`() {
        val back = SnapMsg.read(org.json.JSONObject(SnapMsg.write(snap(1, 50, listOf(lean, net), 100, mil = true))))!!
        org.junit.Assert.assertEquals(listOf("P0171", "U1000"), back.faults.map { it.code })
        org.junit.Assert.assertEquals("Smoke-test the intake.", back.faults[0].causes[0].check); org.junit.Assert.assertTrue(back.faults[1].causes.isEmpty())
        org.junit.Assert.assertEquals(100L, back.faultsAt); org.junit.Assert.assertTrue(back.milOn)
        // never scanned: no list, no light, whatever the message claims
        val none = SnapMsg.read(org.json.JSONObject("""{"t":"snap","id":"a","car":"T","milOn":true,"faults":[{"code":"P0171"}]}"""))!!
        org.junit.Assert.assertTrue(none.faults.isEmpty()); org.junit.Assert.assertFalse(none.milOn); org.junit.Assert.assertEquals(0L, none.faultsAt)
        val odd = SnapMsg.readCodes(org.json.JSONArray("""[{"code":"hello"},{"code":"p0420","causes":[{"what":"","check":"x"},{"what":"Converter","check":"c"}]},{"code":"P04201"},7]"""))
        org.junit.Assert.assertEquals(listOf("P0420"), odd.map { it.code }); org.junit.Assert.assertEquals(listOf("Converter"), odd[0].causes.map { it.what })
        org.junit.Assert.assertEquals(SnapMsg.MAX_FAULTS, SnapMsg.readCodes(SnapMsg.codesJson(List(50) { lean })).size)
    }

    @Test fun `the codes line says only what was read, and says when the drive and the scan disagree`() {
        org.junit.Assert.assertEquals("Otto has not read this vehicle for codes yet", SnapRules.codesLine(snap(null, 0, emptyList(), 0)))
        org.junit.Assert.assertEquals("No codes on the last drive", SnapRules.codesLine(snap(0, 50, emptyList(), 0)))
        org.junit.Assert.assertEquals("2 stored, not yet scanned", SnapRules.codesLine(snap(2, 50, emptyList(), 0)))
        org.junit.Assert.assertEquals("No codes at the last scan", SnapRules.codesLine(snap(0, 50, emptyList(), 100)))
        org.junit.Assert.assertEquals("One code at the last scan", SnapRules.codesLine(snap(1, 50, listOf(lean), 100)))
        org.junit.Assert.assertEquals("2 codes at the last scan", SnapRules.codesLine(snap(1, 50, listOf(lean, net), 100)))
        // the drive was before the scan, or agrees with it: nothing to add
        org.junit.Assert.assertNull(SnapRules.codesChanged(snap(0, 50, listOf(lean), 100)))
        org.junit.Assert.assertNull(SnapRules.codesChanged(snap(1, 200, listOf(lean, net), 100)))
        org.junit.Assert.assertNull(SnapRules.codesChanged(snap(null, 0, listOf(lean), 100)))
        org.junit.Assert.assertTrue(SnapRules.codesChanged(snap(0, 200, listOf(lean), 100))!!.startsWith("On a drive since that scan the engine computer reported no codes"))
        org.junit.Assert.assertTrue(SnapRules.codesChanged(snap(3, 200, listOf(lean, net), 100))!!.contains("reported 3"))
    }
}

class ReportTest {
    private val utc = java.util.TimeZone.getTimeZone("UTC")
    private val now = 1_780_000_000_000L
    private val day = 86_400_000L
    private fun texts(b: List<ReportBlock>) = b.joinToString("\n") { it.text + (if (it.value.isEmpty()) "" else " = " + it.value) }

    @Test fun `a vehicle Otto knows nothing about is reported as not read, never as fine`() {
        val s = Snap("truck", "Old Truck", true, null, 0, null, null, 0, null, 0, 0.0, 0f, emptyList(), emptyList(), emptyList(), emptyList())
        val t = texts(Report.build(s, History(emptyList(), emptyList()), now, now, utc))
        org.junit.Assert.assertTrue(t.contains("Fuel level = not read")); org.junit.Assert.assertTrue(t.contains("Battery, engine off = not read")); org.junit.Assert.assertTrue(t.contains("Codes on the last drive = not read"))
        org.junit.Assert.assertTrue(t.contains("Otto has not yet driven with this vehicle")); org.junit.Assert.assertTrue(t.contains("No full scan has been run"))
        org.junit.Assert.assertTrue(t.contains("No drives recorded in the last 30 days."))
        org.junit.Assert.assertFalse(t.contains("Nothing flagged")); org.junit.Assert.assertFalse(t.contains("Recent fill-ups")); org.junit.Assert.assertFalse(t.contains("Work logged"))
        org.junit.Assert.assertEquals("otto-health-old-truck-2026-05-28.pdf", Report.fileName(s, now, utc))
        org.junit.Assert.assertEquals("otto-health-2009-nissan-armada-2026-05-28.pdf", Report.fileName(Snap("a", "2009 Nissan  Armada!", true, null, 0, null, null, 0, null, 0, 0.0, 0f, emptyList(), emptyList(), emptyList(), emptyList()), now, utc))
    }

    @Test fun `what is known is printed with the day it was read`() {
        val s = Snap(
            "armada", "2009 Nissan Armada", true, 62f, now - 2 * day, 400.0, 12.4f, now - 3 * day, 1, now - day, 1609.344, 31.26f,
            listOf(SnapNote(0, "Slow warm-up", "Took 14 minutes."), SnapNote(2, "Charging is weak", "13.1 V under load.")),
            listOf(SnapService("oil", "Engine oil", 1.2f, "5,400 mi since"), SnapService("air", "Air filter", null, "Not logged yet"), SnapService("plugs", "Spark plugs", 0.3f, "30% used")),
            emptyList(), emptyList(), listOf(SnapLog("oil", "Engine oil", now - 100 * day)), 3.5f,
            listOf(SnapCode("P0171", "Engine", "Stored", "Fuel mixture too lean", listOf(SnapCause("Vacuum leak", "x"), SnapCause("Low fuel delivery", "y")))), now - 5 * day, true,
        )
        val h = History(listOf(SnapDrive(now - 40 * day, 50.0, 8.0, 3000, 100), SnapDrive(now - 2 * day, 16.09344, 3.78541, 1800, 300)), listOf(SnapFill(now - 4 * day, 20f, 95f, 6.5f)))
        val b = Report.build(s, h, now - 3_600_000, now, utc); val t = texts(b)
        org.junit.Assert.assertEquals("Vehicle health report = 2009 Nissan Armada", t.lines()[0])
        org.junit.Assert.assertTrue(t.contains("Fuel level = 62% (read 26 May 2026)")); org.junit.Assert.assertTrue(t.contains("Battery, engine off = 12.4 V (read 25 May 2026)")); org.junit.Assert.assertTrue(t.contains("Codes on the last drive = 1 stored (read 27 May 2026)"))
        org.junit.Assert.assertTrue(t.contains("Distance Otto has counted = 1,000 mi")); org.junit.Assert.assertTrue(t.contains("Engine hours Otto has counted = 31.3"))
        // the worst first
        org.junit.Assert.assertTrue(t.indexOf("Deal with it: Charging is weak") in 0 until t.indexOf("Keep an eye on: Slow warm-up"))
        org.junit.Assert.assertTrue(t.contains("P0171 = Fuel mixture too lean · Engine, stored")); org.junit.Assert.assertTrue(t.contains("Usual causes: Vacuum leak; Low fuel delivery."))
        org.junit.Assert.assertTrue(t.contains("Check-engine light was commanded on"))
        // due jobs are marked, untracked ones are named as untracked
        org.junit.Assert.assertTrue(t.contains("Engine oil = 5,400 mi since  (due)")); org.junit.Assert.assertTrue(t.contains("Spark plugs = 30% used\n")); org.junit.Assert.assertTrue(t.contains("not tracked: Air filter."))
        org.junit.Assert.assertTrue(t.contains("17 Feb 2026 = Engine oil"))
        // only the drive inside 30 days counts for the month; the record's start is the older one
        org.junit.Assert.assertTrue(t.contains("Drives = 1\n")); org.junit.Assert.assertTrue(t.contains("Distance = 10.0 mi")); org.junit.Assert.assertTrue(t.contains("Fuel economy (estimate) = 10.0 mpg"))
        org.junit.Assert.assertTrue(t.contains("Fuel cost (estimate) = $3.50, 35¢ a mile at $3.50 a gallon")); org.junit.Assert.assertTrue(t.contains("record of drives starts 18 Apr 2026: 2 drives"))
        org.junit.Assert.assertTrue(t.contains("24 May 2026 = about 20 gal, tank to 95%, 15.3 mpg since the fill before"))
        org.junit.Assert.assertTrue(b.last().text.contains("not a mechanical inspection"))
    }
}

class TripTest {
    private fun d(name: String, exact: Boolean = true) = if (exact) Dest(LinkRules.newId(), name, null, 30.1, -97.2) else Dest(LinkRules.newId(), name, name, null, null)
    private val trip = Trip(LinkRules.newId(), listOf(d("Hardware store"), d("coffee near the lake", exact = false), d("Home")))

    @Test fun `a trip crosses whole or not at all`() {
        val back = Msg.readTrip(Msg.parse(Msg.trip(trip))!!)!!
        org.junit.Assert.assertEquals(listOf("Hardware store", "coffee near the lake", "Home"), back.stops.map { it.label })
        org.junit.Assert.assertTrue(back.stops[0].exact); org.junit.Assert.assertEquals("coffee near the lake", back.stops[1].query)
        fun read(stops: String) = Msg.readTrip(org.json.JSONObject("""{"t":"trip","id":"${trip.id}","stops":[$stops]}"""))
        val ok = """{"t":"dest","id":"${trip.id}","label":"A","lat":30.1,"lon":-97.2}"""
        org.junit.Assert.assertNull(read(ok)) // one stop is a destination, not a trip
        org.junit.Assert.assertNotNull(read("$ok,$ok"))
        org.junit.Assert.assertNull(read("$ok," + """{"t":"dest","id":"${trip.id}","label":"B","lat":300,"lon":0}"""))
        org.junit.Assert.assertNull(read(List(9) { ok }.joinToString(",")))
        org.junit.Assert.assertNull(Msg.readTrip(org.json.JSONObject("""{"t":"trip","id":"x","stops":[$ok,$ok]}""")))
    }

    @Test fun `the driver is asked before each stop and the trip ends after the last`() {
        var s: TripState? = TripRules.start(trip)
        org.junit.Assert.assertEquals("Trip from your phone · stop 1 of 3", TripRules.caption(s!!)); org.junit.Assert.assertFalse(s.driving)
        // some other route ends while the first stop is only on offer: the offer stands
        org.junit.Assert.assertSame(s, TripRules.legEnded(s))
        s = TripRules.accepted(s); org.junit.Assert.assertTrue(s.driving)
        s = TripRules.legEnded(s)!!
        org.junit.Assert.assertEquals(1, s.at); org.junit.Assert.assertFalse(s.driving)
        org.junit.Assert.assertEquals("Trip from your phone · stop 2 of 3 · Otto will search for it", TripRules.caption(s))
        // skipped
        s = TripRules.next(s)!!
        org.junit.Assert.assertEquals("Home", s.stop.label); org.junit.Assert.assertTrue(s.last)
        org.junit.Assert.assertNull(TripRules.legEnded(TripRules.accepted(s))); org.junit.Assert.assertNull(TripRules.next(s))
        org.junit.Assert.assertEquals("Trip with 3 stops is on Otto's screen, starting with Hardware store.", TripRules.taken(trip))
        org.junit.Assert.assertEquals("Hardware store → coffee near the lake → Home", TripRules.line(trip.stops))
    }

    @Test fun `a trip under way survives a restart, and a damaged record is no trip`() {
        val s = TripRules.accepted(TripRules.next(TripRules.start(trip))!!)
        val back = TripRules.unpack(TripRules.pack(s))!!
        org.junit.Assert.assertEquals(1, back.at); org.junit.Assert.assertTrue(back.driving); org.junit.Assert.assertEquals(3, back.trip.stops.size)
        org.junit.Assert.assertNull(TripRules.unpack("")); org.junit.Assert.assertNull(TripRules.unpack("{}"))
        org.junit.Assert.assertNull(TripRules.unpack(org.json.JSONObject(TripRules.pack(s)).put("at", 7).toString()))
    }

    @Test fun `stops move one place and stay put at the ends`() {
        val l = listOf("a", "b", "c")
        org.junit.Assert.assertEquals(listOf("b", "a", "c"), TripRules.moved(l, 1, -1)); org.junit.Assert.assertEquals(listOf("a", "c", "b"), TripRules.moved(l, 1, 1))
        org.junit.Assert.assertSame(l, TripRules.moved(l, 0, -1)); org.junit.Assert.assertSame(l, TripRules.moved(l, 2, 1)); org.junit.Assert.assertSame(l, TripRules.moved(l, 5, 1))
    }
}

class CalendarTest {
    private val zone = java.time.ZoneId.of("America/Chicago")
    private fun at(day: Int, h: Int, m: Int = 0) = java.time.ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun utc(day: Int) = java.time.ZonedDateTime.of(2026, 12, day, 0, 0, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    private val now = at(5, 14)

    @Test fun `only entries with somewhere to drive are offered, soonest first`() {
        val all = listOf(
            CalEvent("Dinner", "Blue Door Cafe, 12 Main St", at(6, 18), at(6, 20), false),
            CalEvent("Dentist", "400 Oak Ave", at(5, 15, 30), at(5, 16, 30), false),
            CalEvent("Dentist", "400 Oak Ave", at(5, 15, 30), at(5, 16, 30), false), // the same one from a second calendar
            CalEvent("Standup", "Zoom", at(5, 16), at(5, 17), false),
            CalEvent("Sync", "https://meet.example.com/abc", at(5, 16), at(5, 17), false),
            CalEvent("Lunch", "", at(5, 15), at(5, 16), false),
            CalEvent("Breakfast", "Pancake house", at(5, 8), at(5, 9), false), // over
            CalEvent("Far off", "Lake cabin", at(20, 9), at(20, 10), false), // more than a week out
            CalEvent("In progress", "City library", at(5, 13), at(5, 15), false),
        )
        assertEquals(listOf("In progress", "Dentist", "Dinner"), CalRules.upcoming(all, now, zone).map { it.title })
        assertNull(CalRules.dest(CalEvent("x", "Microsoft Teams Meeting", 0, 1, false)))
        // a real address that happens to hold such a word still counts
        assertNotNull(CalRules.dest(CalEvent("x", "Zoom Car Wash, 9 Elm St", 0, 1, false)))
        val d = CalRules.dest(all[1])!!
        assertEquals("400 Oak Ave", d.label); assertFalse(d.exact)
    }

    @Test fun `when an entry is, in a few words`() {
        assertEquals("Now", CalRules.whenText(CalEvent("a", "p", at(5, 13), at(5, 15), false), now, zone))
        assertEquals("Today 3:30 PM", CalRules.whenText(CalEvent("a", "p", at(5, 15, 30), at(5, 16), false), now, zone))
        assertEquals("Tomorrow 9:00 AM", CalRules.whenText(CalEvent("a", "p", at(6, 9), at(6, 10), false), now, zone))
        assertEquals("Tue 9:00 AM", CalRules.whenText(CalEvent("a", "p", at(8, 9), at(8, 10), false), now, zone))
    }

    @Test fun `an all-day entry goes by its own date, not the phone's clock`() {
        val today = CalEvent("Fair", "County fairgrounds", utc(5), utc(6), true)
        val tomorrow = CalEvent("Camp", "State park", utc(6), utc(8), true)
        val yesterday = CalEvent("Show", "Expo hall", utc(4), utc(5), true)
        assertEquals("Today", CalRules.whenText(today, now, zone)); assertEquals("Tomorrow", CalRules.whenText(tomorrow, now, zone))
        // late evening here is already tomorrow in UTC: today's all-day entry still shows, yesterday's does not
        val late = at(5, 22)
        assertEquals(listOf("Fair", "Camp"), CalRules.upcoming(listOf(tomorrow, yesterday, today), late, zone).map { it.title })
    }
}

class LeaveTest {
    private val zone = java.time.ZoneId.of("America/Chicago")
    private fun at(h: Int, m: Int = 0) = java.time.ZonedDateTime.of(2026, 12, 5, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val now = at(14)
    private val dentist = CalEvent("Dentist", "400 Oak Ave", at(15, 30), at(16, 30), false)

    @Test fun `only lead times still ahead are offered, and none for an all-day entry`() {
        assertEquals(listOf(10, 20, 30, 45, 60), LeaveRules.choices(dentist, now)) // 90 minutes before has passed
        assertEquals(listOf(10), LeaveRules.choices(dentist, at(15, 15)))
        assertTrue(LeaveRules.choices(dentist, at(15, 25)).isEmpty())
        assertTrue(LeaveRules.choices(CalEvent("Fair", "Fairgrounds", at(0), at(23), true), now).isEmpty())
        assertNull(LeaveRules.make(dentist, 90, now)); assertNull(LeaveRules.make(dentist, 25, now))
    }

    @Test fun `a reminder says when to leave and what for`() {
        val l = LeaveRules.make(dentist, 30, now)!!
        assertEquals(at(15), l.at)
        assertEquals("Leave by 3:00 PM · Dentist", LeaveRules.line(l, zone))
        assertEquals("Time to leave for Dentist", LeaveRules.title(l))
        assertEquals("It starts at 3:30 PM at 400 Oak Ave. You asked to be reminded 30 min before.", LeaveRules.text(l, zone))
        assertEquals("1 h 30", LeaveRules.lead(90)); assertEquals("1 h", LeaveRules.lead(60))
    }

    @Test fun `one reminder per entry, a moved entry is another, and a started one is dropped`() {
        val a = LeaveRules.make(dentist, 30, now)!!
        var list = LeaveRules.put(emptyList(), a)!!
        list = LeaveRules.put(list, LeaveRules.make(dentist, 60, now)!!)!!
        assertEquals(1, list.size); assertEquals(60, list[0].lead)
        val moved = CalEvent("Dentist", "400 Oak Ave", at(16, 30), at(17, 30), false)
        assertFalse(LeaveRules.id(moved) == LeaveRules.id(dentist))
        list = LeaveRules.put(list, LeaveRules.make(moved, 10, now)!!)!!
        assertEquals(2, list.size)
        assertEquals(1, LeaveRules.live(list, at(15, 45)).size); assertTrue(LeaveRules.live(list, at(17)).isEmpty())
        var full = emptyList<Leave>()
        for (i in 0 until LeaveRules.MAX) full = LeaveRules.put(full, LeaveRules.make(CalEvent("e$i", "p", at(18, i), at(19), false), 10, now)!!)!!
        assertNull(LeaveRules.put(full, a))
    }

    @Test fun `reminders are kept across a restart and a damaged record is none`() {
        val list = listOf(LeaveRules.make(dentist, 30, now)!!)
        val back = LeaveRules.unpack(LeaveRules.pack(list))
        assertEquals(1, back.size); assertEquals(list[0].id, back[0].id); assertEquals(list[0].at, back[0].at); assertEquals("400 Oak Ave", back[0].where)
        assertTrue(LeaveRules.unpack("").isEmpty()); assertTrue(LeaveRules.unpack("[{}]").isEmpty())
        assertTrue(LeaveRules.unpack(JSONObject().toString()).isEmpty())
    }
}

class RemoteTest {
    @Test fun `only the remote's own buttons are understood`() {
        for (a in Remote.ACTS) assertEquals(a, Remote.readAct(Msg.parse(Remote.act(a))!!))
        assertNull(Remote.readAct(JSONObject().put("t", "remote").put("act", "thumbup")))
        assertNull(Remote.readAct(JSONObject().put("t", "remote")))
        assertNull(Remote.readAct(JSONObject().put("t", "dest").put("act", "next")))
    }

    @Test fun `taps too close together count once`() {
        assertTrue(Remote.allowed(0, 1000)); assertFalse(Remote.allowed(1000, 1050)); assertTrue(Remote.allowed(1000, 1120))
        assertTrue(Remote.allowed(5000, 100)) // the clock started over
    }

    @Test fun `what is playing crosses whole, and a senseless volume is not shown`() {
        val n = Remote.readNow(Msg.parse(Remote.now(NowPlaying("Song", "Band", true, 7, 15, false)))!!)!!
        assertEquals("Song", n.title); assertEquals("Band", n.artist); assertTrue(n.playing); assertEquals(7, n.vol); assertEquals(15, n.max); assertFalse(n.canPrev)
        val quiet = Remote.readNow(Msg.parse(Remote.now(NowPlaying(null, " ", false, 0, 15, true)))!!)!!
        assertNull(quiet.title); assertNull(quiet.artist); assertFalse(quiet.playing)
        assertNull(Remote.readNow(JSONObject().put("t", "now").put("vol", 20).put("max", 15)))
        assertNull(Remote.readNow(JSONObject().put("t", "now").put("vol", 3)))
        assertNull(Remote.readNow(JSONObject().put("t", "garage").put("vol", 3).put("max", 15)))
    }
}

class GuestTest {
    @Test fun `a guest may send places and work the remote, and nothing else`() {
        for (k in listOf("hello", "ping", "dest", "trip", "remote")) assertTrue(k, GuestRules.may(k, true))
        assertFalse(GuestRules.may("svc", true)); assertFalse(GuestRules.may("anything-new", true))
        assertTrue(GuestRules.may("svc", false))
    }

    @Test fun `a guest pairing ends at its time, and a full one never does`() {
        assertFalse(GuestRules.expired(0, 1_000_000)); assertFalse(GuestRules.expired(5000, 4999)); assertTrue(GuestRules.expired(5000, 5000))
        val z = java.time.ZoneId.of("America/Chicago")
        val t = java.time.ZonedDateTime.of(2026, 12, 6, 20, 30, 0, 0, z).toInstant().toEpochMilli()
        assertEquals("until Sun 8:30 PM", GuestRules.until(t, z))
    }

    @Test fun `the phone is told its role, and a muddled message tells it nothing`() {
        assertEquals(0L, GuestRules.readRole(Msg.parse(GuestRules.role(0))!!))
        assertEquals(9000L, GuestRules.readRole(Msg.parse(GuestRules.role(9000))!!))
        assertNull(GuestRules.readRole(JSONObject().put("t", "role").put("guest", true)))
        assertNull(GuestRules.readRole(JSONObject().put("t", "now").put("guest", true).put("until", 5)))
    }
}

class EtaTest {
    private val zone = java.time.ZoneId.of("America/Chicago")
    private fun at(h: Int, m: Int, sec: Int = 0) = java.time.ZonedDateTime.of(2026, 12, 6, h, m, sec, 0, zone).toInstant().toEpochMilli()

    @Test fun `the route crosses to the minute, and no route is said plainly`() {
        val r = EtaRules.readRoute(Msg.parse(EtaRules.route(RouteNow("Blue Door Cafe", at(15, 45, 37), 18_460)))!!)!!
        assertEquals("Blue Door Cafe", r.dest); assertEquals(at(15, 45), r.at); assertEquals(18_400, r.meters)
        assertNull(EtaRules.readRoute(Msg.parse(EtaRules.route(null))!!))
        assertNull(EtaRules.readRoute(JSONObject().put("t", "route").put("dest", "x").put("m", 5)))
        assertNull(EtaRules.readRoute(JSONObject().put("t", "now").put("dest", "x").put("at", 5).put("m", 5)))
    }

    @Test fun `the words give the estimate as an estimate`() {
        val r = RouteNow("Blue Door Cafe", at(15, 45), 18_400); val now = at(15, 22, 30)
        assertEquals(23, EtaRules.minutes(r, now))
        assertEquals("About 3:45 PM · 23 min away", EtaRules.line(r, now, zone))
        assertEquals("On my way. I should arrive about 3:45 PM, around 23 min from now.", EtaRules.text(r, now, zone, false))
        assertEquals("On my way to Blue Door Cafe. I should arrive about 3:45 PM, around 23 min from now.", EtaRules.text(r, now, zone, true))
        assertEquals("1 h 5 min", EtaRules.away(65)); assertEquals("2 h", EtaRules.away(120))
        assertEquals(1, EtaRules.minutes(r, at(15, 44, 50)))
    }

    @Test fun `an estimate whose time has passed is not offered`() {
        val r = RouteNow("Home", at(15, 45), 0)
        assertTrue(EtaRules.current(r, at(15, 45, 30))); assertFalse(EtaRules.current(r, at(15, 46, 1)))
    }
}

class PresenceTest {
    private val m = 60_000L
    @Test fun `a phone linked through a drive is named on it, and a brief touch is not`() {
        var l = emptyList<Seen>()
        for (t in 0..20) l = PresenceRules.note(l, "a", "Dad", 1000 * m + t * m)          // linked 20 minutes
        l = PresenceRules.note(l, "b", "Teen", 1005 * m); l = PresenceRules.note(l, "b", "Teen", 1005 * m + 30_000) // half a minute
        assertEquals(listOf("Dad"), PresenceRules.aboard(l, 1002 * m, 1015 * m))
        assertEquals(emptyList<String>(), PresenceRules.aboard(l, 1030 * m, 1040 * m))
        assertEquals(emptyList<String>(), PresenceRules.aboard(l, 1019 * m + 30_000, 1040 * m)) // only the last half minute overlaps
    }

    @Test fun `a link that drops for a moment is one stretch, a long gap starts another`() {
        var l = PresenceRules.note(emptyList(), "a", "Dad", 100 * m)
        l = PresenceRules.note(l, "a", "Dad", 101 * m + 30_000); assertEquals(1, l.size)
        l = PresenceRules.note(l, "a", "Dad", 110 * m); assertEquals(2, l.size)
        // the gap is not counted as time aboard
        assertEquals(emptyList<String>(), PresenceRules.aboard(l, 103 * m, 109 * m))
    }

    @Test fun `a renamed phone goes by its new name, and old stretches are forgotten`() {
        var l = emptyList<Seen>()
        for (t in 0..5) l = PresenceRules.note(l, "a", "SM-S942U", 100 * m + t * m)
        for (t in 0..5) l = PresenceRules.note(l, "a", "Dad", 500 * m + t * m)
        assertEquals(listOf("Dad"), PresenceRules.aboard(l, 100 * m, 106 * m))
        val later = PresenceRules.note(l, "a", "Dad", 500 * m + PresenceRules.KEEP_MS)
        assertEquals(2, later.size) // the stretch at 100 min is past keeping; the one at 500 min ends exactly at the limit
        val back = PresenceRules.unpack(PresenceRules.pack(l)); assertEquals(l.size, back.size); assertEquals("Dad", back.last().name)
        assertTrue(PresenceRules.unpack("junk").isEmpty())
    }

    @Test fun `who was linked crosses with the drive and is totalled by phone`() {
        val d1 = SnapDrive(1000, 10.0, 1.0, 600, 60, listOf("Dad", "Teen")); val d2 = SnapDrive(2000, 5.0, 0.5, 300, 0, listOf("Teen")); val d3 = SnapDrive(3000, 2.0, 0.2, 300, 0)
        val h = SnapMsg.readHistory(SnapMsg.history(History(listOf(d1, d2, d3), emptyList())))!!
        assertEquals(listOf("Dad", "Teen"), h.drives[0].who); assertTrue(h.drives[2].who.isEmpty())
        assertEquals(listOf(Triple("Teen", 2, 15.0), Triple("Dad", 1, 10.0)), SnapRules.byPhone(h.drives, 0, 5000))
        assertTrue(SnapRules.drivesCsv(listOf(d1), true, null, java.util.TimeZone.getTimeZone("UTC")).split("\r\n")[1].endsWith(",Dad + Teen,,,"))
    }
}

class StyleTest {
    private fun run(vararg v: Float?, stepMs: Long = 1000): SnapStyle { val c = StyleRules.Counter(); v.forEachIndexed { i, x -> c.feed(i * stepMs, x) }; return c.done() }

    @Test fun `gentle driving counts nothing, and the top speed is the highest reading`() {
        val s = run(0f, 5f, 12f, 20f, 28f, 35f, 40f, 40f, 36f, 30f, 24f, 18f, 10f, 4f, 0f)
        assertEquals(40, s.topKmh); assertEquals(0, s.hardStops); assertEquals(0, s.hardStarts); assertEquals(0, s.fastS)
    }

    @Test fun `one stretch of hard braking is one hard stop however long it lasts`() {
        val s = run(80f, 80f, 66f, 52f, 38f, 30f, 30f, 30f, 18f, 5f, 5f)
        assertEquals(2, s.hardStops); assertEquals(0, s.hardStarts)
        assertEquals(1, run(0f, 14f, 28f, 40f, 44f).hardStarts)
    }

    @Test fun `a missing or impossible reading is not a stop`() {
        // the reading drops out and comes back: nothing is counted across the gap
        assertEquals(0, run(60f, 60f, null, 60f, 60f).hardStops)
        // 60 to 0 to 60 in two seconds is a glitch, not braking at more than a g
        val g = run(60f, 60f, 0f, 60f, 60f); assertEquals(0, g.hardStops); assertEquals(0, g.hardStarts)
        // readings five seconds apart say nothing about what happened in between
        assertEquals(0, run(60f, 20f, stepMs = 5000).hardStops)
    }

    @Test fun `time over 80 mph is counted only between two fast readings`() {
        val v = arrayOfNulls<Float>(62).also { a -> for (i in a.indices) a[i] = if (i == 0 || i == 61) 120f else 135f }
        assertEquals(59, run(*v).fastS)
    }

    @Test fun `the figures cross with the drive and read plainly`() {
        val d = SnapDrive(1000, 10.0, 1.0, 600, 60, style = SnapStyle(100, 1, 0, 0)); val old = SnapDrive(2000, 5.0, 0.5, 300, 0)
        val h = SnapMsg.readHistory(SnapMsg.history(History(listOf(d, old), emptyList())))!!
        assertEquals(100, h.drives[0].style!!.topKmh); assertEquals(1, h.drives[0].style!!.hardStops); assertNull(h.drives[1].style)
        assertEquals("Top 62 mph · 1 hard stop · 0 hard starts", StyleRules.line(d.style!!, true))
        assertEquals("Top 100 km/h · 1 hard stop · 0 hard starts", StyleRules.line(d.style!!, false))
        assertEquals("Top 81 mph · 2 hard stops · 3 hard starts · 5 min over 80 mph", StyleRules.line(SnapStyle(130, 2, 3, 300), true))
        assertNull(StyleRules.total(listOf(old)))
        val t = StyleRules.total(listOf(d, old, SnapDrive(3000, 1.0, 0.1, 100, 0, style = SnapStyle(120, 2, 1, 40))))!!
        assertEquals(120, t.topKmh); assertEquals(3, t.hardStops); assertEquals(1, t.hardStarts); assertEquals(40, t.fastS)
    }
}

class WidgetTest {
    private fun snap(fuel: Float?, range: Double?, codes: Int?, notes: List<SnapNote> = emptyList()) =
        Snap("armada", "2009 Truck", true, fuel, 0, range, null, 0, codes, 0, 0.0, 0f, notes, emptyList(), emptyList(), emptyList())

    @Test fun `the widget repeats the summary with its age`() {
        val w = WidgetRules.of(snap(45.4f, 160.9344, 0), 1_000_000, 1_000_000 + 2 * 3_600_000, true, false)
        assertEquals("2009 Truck", w.title); assertEquals("Fuel 45% · about 100 mi · No codes", w.detail); assertEquals("As of 2 h ago", w.foot)
        assertEquals(SnapRules.headline(snap(45.4f, 160.9344, 0)), w.headline)
    }

    @Test fun `what was not read is said, not guessed, and a problem raises the level`() {
        val w = WidgetRules.of(snap(null, null, null), 1, 60_000, true, false)
        assertEquals("Fuel not read", w.detail); assertEquals(-1, w.level)
        assertEquals(1, WidgetRules.of(snap(50f, null, 2), 1, 2, true, false).level)
        assertEquals("Fuel 50% · 2 codes", WidgetRules.of(snap(50f, null, 2), 1, 2, true, false).detail)
        assertEquals(2, WidgetRules.of(snap(50f, null, 0, listOf(SnapNote(2, "Overheating", "x"))), 1, 2, true, false).level)
    }

    @Test fun `an unpaired phone, a guest and a phone with nothing yet each say so`() {
        assertEquals("Not paired", WidgetRules.of(null, 0, 1, false, false).headline)
        assertEquals("Guest", WidgetRules.of(snap(50f, null, 0), 1, 2, true, true).headline)
        assertEquals("No summary yet", WidgetRules.of(null, 0, 1, true, false).headline)
    }
}

class BackupTest {
    private val id = "0123456789abcdef"
    private val other = "fedcba9876543210"
    private val zone = java.time.ZoneId.of("UTC")
    private fun b(from: String = id, at: Long = 1_800_000_000_000, theme: Int = 2) =
        BackupRules.make(from, at, mapOf("imperial" to true, "theme" to theme, "gasPrice" to 3.29f, "car" to "armada", "recents" to "[]"))

    @Test fun `only named settings of the right kind are kept`() {
        val made = BackupRules.make(id, 5, mapOf(
            "imperial" to true, "theme" to "blue", "gasPrice" to 3.5f, "car" to "armada",
            "obdMac" to "AA", "demo" to true, "tomtom" to "secret", "phones" to "x", "voiceName" to null, "voiceRate" to Float.NaN,
        ))
        assertEquals(setOf("imperial", "gasPrice", "car"), made.items.keys)
        assertTrue(BackupRules.KEYS.keys.none { it.contains("obd") || it.contains("key", true) || it == "demo" || it == "trip" })
    }

    @Test fun `a copy survives the trip to the phone and back`() {
        val sent = b()
        val got = BackupRules.read(org.json.JSONObject(BackupRules.msg(sent)))!!
        assertTrue(BackupRules.same(sent, got))
        assertEquals(id, got.from); assertEquals(sent.at, got.at)
        assertEquals(true, got.items["imperial"]); assertEquals(2, got.items["theme"]); assertEquals("armada", got.items["car"])
        assertEquals(3.29, got.items["gasPrice"] as Double, 0.001)
        val back = org.json.JSONObject(BackupRules.restore("r1", got))
        assertEquals("restore", back.getString("t")); assertEquals("r1", back.getString("id"))
        assertTrue(BackupRules.same(sent, BackupRules.read(back)))
    }

    @Test fun `what is not a sensible copy is refused`() {
        fun read(s: String) = BackupRules.read(org.json.JSONObject(s))
        assertNull(read("""{"t":"restore","v":2,"from":"$id","at":5,"s":{"imperial":true}}"""))
        assertNull(read("""{"t":"restore","v":1,"from":"nobody","at":5,"s":{"imperial":true}}"""))
        assertNull(read("""{"t":"restore","v":1,"from":"$id","at":0,"s":{"imperial":true}}"""))
        assertNull(read("""{"t":"restore","v":1,"from":"$id","at":5,"s":{"obdMac":"AA","imperial":"yes"}}"""))
        assertNull(read("""{"t":"restore","v":1,"from":"$id","at":5}"""))
        val long = "x".repeat(BackupRules.MAX_TEXT + 1)
        assertNull(read("""{"t":"restore","v":1,"from":"$id","at":5,"s":{"recents":"$long"}}"""))
        // a stray setting is dropped, the rest stands
        assertEquals(setOf("imperial"), read("""{"t":"restore","v":1,"from":"$id","at":5,"s":{"imperial":false,"secret":"x","theme":1.5}}""")!!.items.keys)
    }

    @Test fun `the phone keeps one copy for each tablet and the newest three`() {
        var held = BackupRules.keep(emptyList(), b(at = 100))
        // the same settings again later: nothing changes, the date stays
        held = BackupRules.keep(held, b(at = 900))
        assertEquals(listOf(100L), held.map { it.at })
        // a setting changed: the copy for that tablet is replaced
        held = BackupRules.keep(held, b(at = 1000, theme = 1))
        assertEquals(1, held.size); assertEquals(1, held[0].items["theme"])
        // a fresh install is another tablet: its defaults do not write over the copy worth having
        held = BackupRules.keep(held, b(from = other, at = 2000, theme = 0))
        assertEquals(listOf(other, id), held.map { it.from })
        held = BackupRules.keep(held, b(from = "aaaaaaaaaaaaaaaa", at = 3000))
        held = BackupRules.keep(held, b(from = "bbbbbbbbbbbbbbbb", at = 4000))
        assertEquals(3, held.size); assertTrue(held.none { it.from == id })
        val again = BackupRules.unpack(BackupRules.pack(held))
        assertEquals(held.map { it.from to it.at }, again.map { it.from to it.at })
        assertTrue(held.indices.all { BackupRules.same(held[it], again[it]) })
        assertEquals(emptyList<Backup>(), BackupRules.unpack("not a list"))
    }

    @Test fun `a copy is described by its size and date`() {
        assertEquals("5 settings · saved Fri 15 Jan", BackupRules.line(b(), zone))
        assertEquals("1 setting · saved Thu 1 Jan", BackupRules.line(BackupRules.make(id, 1000, mapOf("voice" to true)), zone))
    }

    @Test fun `a guest may not send a copy back`() {
        assertFalse(GuestRules.may("restore", guest = true)); assertTrue(GuestRules.may("restore", guest = false))
    }
}

class KeySetupTest {
    private val k = "abcdEFGH1234-5678_xyz"

    @Test fun `a pasted key is tidied and checked before it is sent`() {
        assertEquals(k, KeySetup.clean(" \"$k\"\n"))
        assertEquals(k, KeySetup.clean("https://example.test/search?key=$k&x=1"))
        assertNull(KeySetup.problem(k))
        assertNotNull(KeySetup.problem("short")); assertNotNull(KeySetup.problem("has/slash/in/it/0123456789")); assertNotNull(KeySetup.problem("x".repeat(201)))
        assertNull(KeySetup.send("i1", "tomtom", "short"))
        assertNull(KeySetup.send("i1", "weather", k))
        val o = org.json.JSONObject(KeySetup.send("i1", "gemini", "  $k ")!!)
        assertEquals("gemini" to k, KeySetup.readSend(o))
        assertEquals("i1", o.getString("id"))
    }

    @Test fun `the tablet refuses what is not a key for one of its services`() {
        fun read(s: String) = KeySetup.readSend(org.json.JSONObject(s))
        assertNull(read("""{"t":"key","kind":"weather","key":"$k"}"""))
        assertNull(read("""{"t":"key","kind":"tomtom","key":"short"}"""))
        assertNull(read("""{"t":"key","kind":"tomtom","key":" $k"}"""))
        assertNull(read("""{"t":"dest","kind":"tomtom","key":"$k"}"""))
        assertNull(read("""{"t":"key","kind":"tomtom"}"""))
    }

    @Test fun `the phone is told how each key stands and never the key`() {
        val sent = listOf(KeyState("tomtom", true, true, "Working"), KeyState("gemini", true, false, "Refused (403): the service did not accept this key."), KeyState("youtube", false, null, ""), KeyState("other", true, true, "x"))
        val text = KeySetup.state(sent)
        assertFalse(text.contains("\"key\""))
        val got = KeySetup.readState(org.json.JSONObject(text))!!
        assertEquals(sent.take(3), got)
        assertEquals("Working", KeySetup.line(got[0])); assertTrue(KeySetup.line(got[1]).startsWith("Refused")); assertEquals("Not set", KeySetup.line(got[2]))
        assertEquals("Set, not checked yet", KeySetup.line(KeyState("tomtom", true, null, "")))
        assertEquals("Otto has not said yet", KeySetup.line(null))
        assertEquals(1, KeySetup.working(got))
        assertNull(KeySetup.readState(org.json.JSONObject("""{"t":"keys"}""")))
    }

    @Test fun `a guest may not set a key`() { assertFalse(GuestRules.may("key", guest = true)) }
}

class SvcRulesTest {
    private val zone = java.time.ZoneId.of("America/Chicago")
    private val now = java.time.ZonedDateTime.of(2026, 12, 6, 9, 30, 0, 0, zone).toInstant().toEpochMilli()
    private fun day(d: Int) = java.time.LocalDate.of(2026, 12, d)

    @Test fun `a job is dated today as now and an earlier day at its midday`() {
        assertEquals(now, SvcRules.at(day(6), now, zone))
        val y = SvcRules.at(day(5), now, zone)!!
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 5, 12, 0, 0, 0, zone).toInstant().toEpochMilli(), y)
        assertNull(SvcRules.at(day(7), now, zone))
        assertNull(SvcRules.at(java.time.LocalDate.of(2010, 1, 1), now, zone))
        // what the phone makes, the tablet accepts
        assertNotNull(SnapMsg.readDone(JSONObject(SnapMsg.done(SvcDone("0123456789abcdef", "armada", "oil", "Engine oil and filter", y))), now))
    }

    @Test fun `the day is named plainly`() {
        assertEquals("today", SvcRules.label(now, now, zone))
        assertEquals("yesterday", SvcRules.label(SvcRules.at(day(5), now, zone)!!, now, zone))
        assertEquals("on Sat 28 Nov 2026", SvcRules.label(SvcRules.at(java.time.LocalDate.of(2026, 11, 28), now, zone)!!, now, zone))
    }

    @Test fun `an entry to take out names its vehicle, job and moment`() {
        val u = SvcRules.readUndo(JSONObject(SvcRules.undo(SvcUndo("0123456789abcdef", "armada", "oil", 12345))))!!
        assertEquals("armada", u.car); assertEquals("oil", u.key); assertEquals(12345L, u.at)
        assertNull(SvcRules.readUndo(JSONObject("""{"t":"svcundo","id":"0123456789abcdef","car":"Armada!","key":"oil","at":5}""")))
        assertNull(SvcRules.readUndo(JSONObject("""{"t":"svcundo","id":"0123456789abcdef","car":"armada","key":"oil"}""")))
        assertNull(SvcRules.readUndo(JSONObject("""{"t":"svc","id":"0123456789abcdef","car":"armada","key":"oil","at":5}""")))
        assertFalse(GuestRules.may("svcundo", guest = true))
    }
}

class SvcCostTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Test fun `a typed cost is an amount, empty, or refused`() {
        assertEquals(45f, SvcRules.cost("45")); assertEquals(45.5f, SvcRules.cost(" $45.50 ")); assertEquals(1250f, SvcRules.cost("$1,250"))
        assertEquals(0f, SvcRules.cost("  "))
        assertNull(SvcRules.cost("about 40")); assertNull(SvcRules.cost("45.505")); assertNull(SvcRules.cost("-5")); assertNull(SvcRules.cost("0")); assertNull(SvcRules.cost("999999"))
        assertEquals("$45", SvcRules.money(45f)); assertEquals("$45.50", SvcRules.money(45.5f)); assertEquals("$1,250", SvcRules.money(1250f))
    }

    @Test fun `cost and note travel with the job and come back in the log`() {
        val d = SnapMsg.readDone(JSONObject(SnapMsg.done(SvcDone("0123456789abcdef", "armada", "oil", "Engine oil and filter", now - day, 62.4f, "Shop on Main\nreceipt 1182"))), now)!!
        assertEquals(62.4f, d.cost); assertEquals("Shop on Mainreceipt 1182", d.note)
        // without them nothing extra is sent, and nonsense is dropped
        assertFalse(SnapMsg.done(SvcDone("0123456789abcdef", "armada", "oil", "x", now)).contains("cost"))
        val odd = SnapMsg.readDone(JSONObject("""{"t":"svc","id":"0123456789abcdef","car":"armada","key":"oil","name":"x","at":$now,"cost":-4,"note":"${"n".repeat(200)}"}"""), now)!!
        assertEquals(0f, odd.cost); assertEquals(SvcRules.MAX_NOTE, odd.note.length)
    }

    @Test fun `what was spent counts only entries with a cost in the last year`() {
        val log = listOf(SnapLog("oil", "Oil", now - 10 * day, 60f), SnapLog("rotate", "Rotate", now - 40 * day), SnapLog("brake", "Brakes", now - 100 * day, 240.5f), SnapLog("oil", "Oil", now - 500 * day, 55f))
        assertEquals(300.5f to 2, SvcRules.spent(log, now))
        assertEquals("$300.50 over 2 jobs in the last 12 months", SvcRules.spentLine(log, now))
        assertNull(SvcRules.spentLine(log.filter { it.cost == 0f }, now))
    }
}

class JobRulesTest {
    private val id = "0123456789abcdef"

    @Test fun `a job needs a name and at least one sensible interval`() {
        assertNull(JobRules.problem("Cabin filter", 15000, 12, 0))
        assertNull(JobRules.problem("Wiper blades", 0, 12, 0))
        assertNotNull(JobRules.problem(null, 15000, 12, 0)); assertNotNull(JobRules.problem("Cabin filter", 0, 0, 0))
        assertNotNull(JobRules.problem("Cabin filter", 100, 0, 0)); assertNotNull(JobRules.problem("Cabin filter", 0, 500, 0))
        assertNotNull(JobRules.problem("Cabin filter", null, 12, 0)); assertNotNull(JobRules.problem("Cabin filter", 15000, 12, JobRules.MAX))
        assertEquals(15000, JobRules.number("15,000")); assertEquals(0, JobRules.number(" ")); assertNull(JobRules.number("often"))
        assertEquals("Cabin filter", JobRules.name("  Cabin \n  filter ")); assertNull(JobRules.name("x"))
        assertEquals("Every 15,000 mi or 12 months", JobRules.every(15000, 12)); assertEquals("Every 1 month", JobRules.every(0, 1)); assertEquals("Every 60,000 mi", JobRules.every(60000, 0))
    }

    @Test fun `jobs are kept per vehicle with keys of their own`() {
        var held = JobRules.add(emptyList(), "armada", "Cabin filter", 15000, 12)!!
        assertEquals("x-cabin-filter", held[0].key)
        assertNull(JobRules.add(held, "armada", "cabin FILTER", 20000, 0))
        held = JobRules.add(held, "qx56", "Cabin filter", 15000, 0)!!
        held = JobRules.add(held, "armada", "Cabin-filter!", 0, 6)!!
        assertEquals(listOf("x-cabin-filter", "x-cabin-filter", "x-cabin-filter-2"), held.map { it.key })
        assertEquals("x-job", JobRules.key("Ёлка", emptySet()))
        var full = emptyList<CustomJob>()
        repeat(JobRules.MAX) { full = JobRules.add(full, "armada", "Job number $it", 1000, 0)!! }
        assertNull(JobRules.add(full, "armada", "One more", 1000, 0)); assertNotNull(JobRules.add(full, "qx56", "One more", 1000, 0))
        assertEquals(held, JobRules.unpack(JobRules.pack(held)))
        assertEquals(emptyList<CustomJob>(), JobRules.unpack(org.json.JSONArray("""[{"car":"armada","key":"oil","name":"Oil","miles":5000,"months":6},{"car":"armada","key":"x-a","name":"A job","miles":0,"months":0}]""")))
    }

    @Test fun `add and remove requests are checked on the way in`() {
        val a = JobRules.readAdd(JSONObject(JobRules.addMsg(id, "armada", "Timing belt", 105000, 84)))!!
        assertEquals("Timing belt", a.name); assertEquals(105000, a.miles); assertEquals(84, a.months)
        assertNull(JobRules.readAdd(JSONObject(JobRules.addMsg(id, "armada", "Timing belt", 0, 0))))
        assertNull(JobRules.readAdd(JSONObject(JobRules.addMsg(id, "Armada!", "Timing belt", 1000, 0))))
        assertEquals("x-timing-belt", JobRules.readDel(JSONObject(JobRules.delMsg(id, "armada", "x-timing-belt")))!!.key)
        // a built-in job cannot be taken off
        assertNull(JobRules.readDel(JSONObject(JobRules.delMsg(id, "armada", "oil"))))
        assertFalse(GuestRules.may("job", guest = true)); assertFalse(GuestRules.may("jobdel", guest = true))
    }
}

class ReceiptTest {
    @Test fun `a receipt is filed under its vehicle, job and moment`() {
        assertEquals("armada_x-cabin-filter_1800000000000.jpg", SvcRules.receiptName("armada", "x-cabin-filter", 1_800_000_000_000))
        assertNull(SvcRules.receiptName("../etc", "oil", 5)); assertNull(SvcRules.receiptName("armada", "oil", 0))
    }

    @Test fun `only the newest receipts are kept`() {
        val names = (1..SvcRules.MAX_RECEIPTS + 2).map { "armada_oil_${1000 + it}.jpg" }.shuffled() + "notes.txt"
        assertEquals(listOf("armada_oil_1001.jpg", "armada_oil_1002.jpg"), SvcRules.receiptsOver(names))
        assertEquals(emptyList<String>(), SvcRules.receiptsOver(names.take(10)))
    }
}

class ListRulesTest {
    private val id = "0123456789abcdef"
    private val news = Chan("News", "https://example.test/live")

    @Test fun `a channel needs a name and a secure address`() {
        assertEquals("https://example.test/live", ListRules.cleanUrl("example.test/live"))
        assertEquals("https://example.test/a", ListRules.cleanUrl("http://example.test/a"))
        assertNull(ListRules.cleanUrl("ftp://example.test")); assertNull(ListRules.cleanUrl("not a site")); assertNull(ListRules.cleanUrl("javascript:alert(1)"))
        assertNull(ListRules.channelProblem("Weather", "example.test/w", listOf(news)))
        assertNotNull(ListRules.channelProblem("news", "example.test/w", listOf(news)))
        assertNotNull(ListRules.channelProblem(" ", "example.test/w", emptyList())); assertNotNull(ListRules.channelProblem("Weather", "nope", emptyList()))
        assertNotNull(ListRules.channelProblem("Weather", "example.test", List(ListRules.MAX_CHANNELS) { Chan("C$it", "https://example.test/$it") }))
    }

    @Test fun `the lists reach the phone without Messenger's handles`() {
        val handle = "messenger-thread-12345"
        val text = ListRules.state(listOf(news), listOf(Callee(ListRules.ref(handle), "Sam")))
        assertFalse(text.contains(handle))
        val (c, p) = ListRules.readState(JSONObject(text))!!
        assertEquals(listOf(news), c); assertEquals(listOf(Callee(ListRules.ref(handle), "Sam")), p)
        assertTrue(LinkRules.validId(ListRules.ref(handle)))
    }

    @Test fun `a change is one whole list, or it is refused`() {
        val ch = ListRules.readChange(JSONObject(ListRules.setChannels(id, listOf(news, Chan("Weather", "example.test/w")))))!!
        assertEquals(listOf("News", "Weather"), ch.channels!!.map { it.name }); assertNull(ch.people); assertEquals("2 channels", ListRules.count(ch))
        assertNull(ListRules.readChange(JSONObject("""{"t":"setlist","id":"$id","kind":"channels","items":[{"n":"News","u":"https://example.test"},{"n":"Bad","u":"ftp://x"}]}""")))
        assertNull(ListRules.readChange(JSONObject("""{"t":"setlist","id":"$id","kind":"keys","items":[]}""")))
        assertNull(ListRules.readChange(JSONObject("""{"t":"setlist","id":"$id","kind":"people"}""")))
        assertEquals("0 channels", ListRules.count(ListRules.readChange(JSONObject(ListRules.setChannels(id, emptyList())))!!))
        assertFalse(GuestRules.may("setlist", guest = true))
    }

    @Test fun `the phone can rename, reorder and drop people but not add them`() {
        val held = listOf("h-sam" to "Sam", "h-alex" to "Alex", "h-jo" to "Jo")
        val change = listOf(Callee(ListRules.ref("h-jo"), "Joanna"), Callee(ListRules.ref("h-sam"), "Sam"), Callee(ListRules.ref("h-stranger"), "Mallory"))
        val p = ListRules.readChange(JSONObject(ListRules.setPeople(id, change)))!!
        assertEquals("3 people", ListRules.count(p))
        val next = ListRules.applyPeople(held, { it.first }, p.people!!) { was, name -> was.first to name }
        assertEquals(listOf("h-jo" to "Joanna", "h-sam" to "Sam"), next)
    }
}
