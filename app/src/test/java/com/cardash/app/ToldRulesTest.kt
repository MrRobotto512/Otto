package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToldRulesTest {
    private fun drive(start: Long, cyl7: Int) = MisfireDrive(start, start + 600_000, "qx56", mapOf(7 to cyl7, 3 to 0), emptyMap(), emptyMap())

    @Test fun `the sentence the owner said is understood`() {
        val w = ToldRules.parse("I changed the # 7 ignition coil")!!
        assertEquals("fix-spark", w.key); assertEquals("ignition coil", w.part); assertEquals(7, w.cylinder)
        assertEquals("Ignition coil, cylinder 7", ToldRules.note(w.part, w.cylinder))
    }
    @Test fun `cylinders are heard however they are said`() {
        assertEquals(7, ToldRules.cylinder("i replaced the number seven coil"))
        assertEquals(3, ToldRules.cylinder("swapped the coil on cylinder 3"))
        assertEquals(5, ToldRules.cylinder("put a new plug in #5"))
        assertEquals(8, ToldRules.cylinder("changed coil 8"))
        assertNull(ToldRules.cylinder("i changed the coils"))
        assertNull(ToldRules.cylinder("i changed 2 coils"))
    }
    @Test fun `other work lands in its own group`() {
        assertEquals("fix-charge", ToldRules.parse("we got a new battery yesterday")!!.key)
        assertEquals("fix-cool", ToldRules.parse("the shop replaced the coolant hose")!!.key)
        assertEquals("coolant", ToldRules.parse("i flushed the coolant")!!.key)
        assertEquals("oil", ToldRules.parse("i got an oil change today")!!.key)
        assertEquals("air", ToldRules.parse("i changed the air filter")!!.key)
        assertEquals("fix-fuel", ToldRules.parse("i cleaned the maf sensor")!!.key)
        assertNull("a service names no cylinder", ToldRules.parse("i changed the oil on number 7")!!.cylinder)
    }
    @Test fun `questions and requests are not taken as work done`() {
        assertNull(ToldRules.parse("when should i change the oil"))
        assertNull(ToldRules.parse("do i need a new battery"))
        assertNull(ToldRules.parse("find a new battery near me"))
        assertNull(ToldRules.parse("how much is an ignition coil"))
        assertNull(ToldRules.parse("the coil is bad"))
        assertNull("a part it does not know is left alone", ToldRules.parse("i replaced the flux capacitor"))
    }
    @Test fun `the brain's words map to log keys and anything else is a remark`() {
        assertEquals("fix-spark", ToldRules.key("ignition")); assertEquals("oil", ToldRules.key("Oil_Change"))
        assertEquals(ToldRules.SAID, ToldRules.key("noticed")); assertEquals(ToldRules.SAID, ToldRules.key("something else"))
    }
    @Test fun `a note gives its cylinder and part back`() {
        assertEquals(7, ToldRules.cylinderOf("Ignition coil, cylinder 7")); assertNull(ToldRules.cylinderOf("Battery"))
        assertEquals("ignition coil", ToldRules.partOf("Ignition coil, cylinder 7"))
    }
    @Test fun `counts are split at the repair and only three before are kept`() {
        val at = 5_000_000L
        val (b, s) = ToldRules.counts(7, at, listOf(drive(1_000_000, 40), drive(2_000_000, 14), drive(3_000_000, 9), drive(4_000_000, 22), drive(5_000_000, 0), drive(6_000_000, 0)))
        assertEquals(listOf(14, 9, 22), b); assertEquals(listOf(0, 0), s)
    }
    @Test fun `no verdict before three drives since`() {
        val l = ToldRules.misfireLines(7, listOf(14, 9, 22), listOf(0, 0))
        assertEquals("Cylinder 7 misfires counted by the engine computer on the 3 drives before: 14, 9, 22.", l[0])
        assertEquals("On the 2 drives since: 0, 0.", l[1]); assertEquals(2, l.size)
        assertEquals("1 of 3 drives since", ToldRules.progress(1)); assertNull(ToldRules.progress(3))
    }
    @Test fun `after three drives the counts speak for themselves`() {
        assertTrue(ToldRules.misfireLines(7, listOf(22), listOf(0, 0, 0)).last().startsWith("None counted on cylinder 7"))
        assertTrue(ToldRules.misfireLines(7, listOf(22), listOf(0, 3, 0)).last().startsWith("Misfires are still counted"))
        assertTrue(ToldRules.misfireLines(7, emptyList(), emptyList())[0].startsWith("There are no misfire records for cylinder 7"))
    }
}
