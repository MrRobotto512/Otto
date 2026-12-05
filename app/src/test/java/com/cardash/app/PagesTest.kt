package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagesTest {
    @Test fun `song position moves on only while playing and stays inside the song`() {
        assertEquals(65_000L, AudioRules.position(60_000, 1_000, 6_000, 1f, true, 200_000))
        assertEquals(60_000L, AudioRules.position(60_000, 1_000, 6_000, 1f, false, 200_000))
        assertEquals(200_000L, AudioRules.position(199_000, 1_000, 60_000, 1f, true, 200_000))
        assertEquals(60_000L, AudioRules.position(60_000, 0, 6_000, 1f, true, 200_000))
        // a player that gives no length (radio) gets no bar
        assertNull(AudioRules.position(60_000, 1_000, 6_000, 1f, true, 0))
        assertNull(AudioRules.position(-1, 1_000, 6_000, 1f, true, 200_000))
    }
    @Test fun `times read as a clock`() {
        assertEquals("0:00", AudioRules.clock(0)); assertEquals("3:07", AudioRules.clock(187_000)); assertEquals("1:02:07", AudioRules.clock(3_727_000))
    }
    @Test fun `volume as a percentage`() {
        assertEquals(0, AudioRules.percent(0, 15)); assertEquals(100, AudioRules.percent(15, 15)); assertEquals(46, AudioRules.percent(7, 15)); assertEquals(0, AudioRules.percent(3, 0))
    }
    @Test fun `climate shows a dash for anything not read`() {
        val t = { c: Float -> "${c.toInt()} C" }
        val none = ClimateRules.facts(null, null, null, null, null, t)
        assertEquals(listOf("A/C", "Fan", "Air to", "Recirculate", "Outside"), none.map { it.label })
        assertEquals(listOf<String?>(null, null, null, null, null), none.map { it.value })
        val some = ClimateRules.facts(fanOn = true, acOn = false, fanSpeed = null, ambientC = null, weatherC = 22f, temp = t)
        assertEquals(listOf("Off", "On", null, null, "22 C"), some.map { it.value })
        assertEquals("Weather service, not the vehicle", some[4].source)
        // the vehicle's own sensor and the climate module's fan speed win when they are read
        val full = ClimateRules.facts(true, true, 4, 18f, 22f, t)
        assertEquals("Speed 4", full[1].value); assertEquals("18 C", full[4].value); assertEquals("The vehicle's own sensor", full[4].source)
    }
    @Test fun `favorites survive being stored and unknown apps are dropped`() {
        val list = listOf(Favorites.Item("com.pandora.android", "Tame Impala"), Favorites.Item("com.amazon.mp3", "My Soundtrack"))
        val back = Favorites.unpack(Favorites.pack(list))
        assertEquals(list.map { it.pkg to it.query }, back.map { it.pkg to it.query })
        assertEquals("Pandora", Favorites.app(back[0]).name)
        assertEquals(0, Favorites.unpack("").size); assertEquals(0, Favorites.unpack("com.unknown.app|Jazz\ncom.pandora.android|").size)
        assertEquals(Favorites.MAX, Favorites.unpack((1..9).joinToString("\n") { "com.pandora.android|Station $it" }).size)
    }
}
