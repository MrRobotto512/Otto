package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachRulesTest {
    private fun snap(vararg src: Pair<Int, IntArray>, moved: Map<Int, List<Int>> = emptyMap()) = TeachRules.Snap(
        src.associate { (id, b) -> id to ByteArray(b.size) { b[it].toByte() } },
        moved.mapValues { (id, bits) -> BooleanArray(src.first { it.first == id }.second.size * 8).also { a -> bits.forEach { a[it] = true } } },
    )
    private val closed = intArrayOf(0x00, 0x10, 0x55)
    private val open = intArrayOf(0x00, 0x18, 0x55)

    @Test fun findsTheBitThatFollowsEveryStep() {
        val hits = TeachRules.match(listOf(snap(1 to closed), snap(1 to open), snap(1 to closed), snap(1 to open), snap(1 to closed)))
        assertEquals(listOf(TeachRules.Hit(1, 1, 3, 1)), hits)
    }

    @Test fun aBitThatRestsHighIsActiveLow() {
        val hits = TeachRules.match(listOf(snap(1 to open), snap(1 to closed), snap(1 to open)))
        assertEquals(listOf(TeachRules.Hit(1, 1, 3, 0)), hits)
    }

    @Test fun aBitThatMissedOneStepIsDropped() {
        // followed the first opening but stayed put for the second: a coincidence, not the door
        assertTrue(TeachRules.match(listOf(snap(1 to closed), snap(1 to open), snap(1 to closed), snap(1 to closed), snap(1 to closed))).isEmpty())
        // changed once and never came back: the dome lamp timing out, a counter
        assertTrue(TeachRules.match(listOf(snap(1 to closed), snap(1 to open), snap(1 to open), snap(1 to open), snap(1 to open))).isEmpty())
    }

    @Test fun aBitThatMovedDuringAReadingIsDropped() {
        // bit index 12 is byte 1, bit 3: right values at every step, but it was flickering while one was read
        val hits = TeachRules.match(listOf(snap(1 to closed), snap(1 to open, moved = mapOf(1 to listOf(12))), snap(1 to closed)))
        assertTrue(hits.isEmpty())
    }

    @Test fun aSourceMissingFromAReadingIsLeftOut() {
        assertTrue(TeachRules.match(listOf(snap(1 to closed), snap(2 to open), snap(1 to closed))).isEmpty())
        assertTrue(TeachRules.match(listOf(snap(1 to closed), snap(1 to open))).isEmpty())
    }

    @Test fun bodyComputerFirstAndBitsAlreadyTakenLast() {
        val a = listOf(snap(5 to closed, 9 to closed), snap(5 to open, 9 to open), snap(5 to closed, 9 to closed))
        assertEquals(listOf(5, 9), TeachRules.match(a).map { it.id })
        assertEquals(listOf(9, 5), TeachRules.match(a, first = 9).map { it.id })
        // source 9's bit was already confirmed as another door, so it is "any door open": offered last
        assertEquals(listOf(5, 9), TeachRules.match(a, first = 9, taken = setOf(TeachRules.Hit(9, 1, 3, 1))).map { it.id })
    }

    @Test fun everyItemHasWordsAndARunFitsItsSteps() {
        TeachRules.ITEMS.forEach {
            assertTrue(it.on.isNotBlank() && it.off.isNotBlank() && it.seconds > TeachRules.HOLD && it.cycles >= 2)
            assertTrue(it.label in Can.ACTIONS)
            assertEquals(TeachRules.HOLD + 1 + it.cycles * 2 * it.seconds, TeachRules.length(it))
        }
        assertEquals("Open the driver door", TeachRules.item("Driver door")!!.on)
    }

    @Test fun verdictSaysWhatHappened() {
        assertTrue(TeachRules.verdict("Hood", 0, heard = false).contains("ignition"))
        assertTrue(TeachRules.verdict("Hood", 0, heard = true).contains("Nothing followed the hood"))
        assertTrue(TeachRules.verdict("Hood", 1, heard = true).startsWith("One signal"))
        assertTrue(TeachRules.verdict("Hood", 3, heard = true).startsWith("3 signals"))
    }
}
