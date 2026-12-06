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
}
