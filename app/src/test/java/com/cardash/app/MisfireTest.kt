package com.cardash.app

import com.cardash.app.Misfire.Cause
import com.cardash.app.Misfire.Evidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test for each row of docs/CHECKS.md section 5a. */
class MisfireTest {
    private fun counts(vararg bad: Int) = (1..8).associateWith { if (it in bad) 14 to 6 else 0 to 0 }
    private fun top(e: Evidence) = Misfire.judge(e).ranked.first().cause
    private fun order(e: Evidence) = Misfire.judge(e).ranked.map { it.cause }

    @Test fun `one cylinder with mixture in range leads with coil or plug`() {
        val v = Misfire.judge(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f))
        assertEquals(Cause.IGNITION, v.ranked.first().cause)
        assertEquals(listOf(3), v.cylinders)
        assertTrue(v.text.contains("Swap the coil"))
        assertTrue(v.text.contains(Misfire.CANNOT))
        assertEquals(0, v.guideOrder.first())
    }

    @Test fun `one cylinder on a lean bank leads with injector or intake leak`() {
        assertEquals(Cause.INJECTOR, top(Evidence(counts(3), idleTrim1 = 14f, idleTrim2 = 2f)))
        // cylinder 4 is on bank 2: bank 1 being lean says nothing about it
        assertEquals(Cause.IGNITION, top(Evidence(counts(4), idleTrim1 = 14f, idleTrim2 = 2f)))
    }

    @Test fun `one cylinder with both banks lean is not blamed on its injector`() {
        assertEquals(Cause.IGNITION, top(Evidence(counts(3), idleTrim1 = 14f, idleTrim2 = 13f)))
    }

    @Test fun `neighbouring cylinders raise compression to second`() {
        val o = order(Evidence(counts(3, 5), idleTrim1 = 1f, idleTrim2 = 0f))
        assertEquals(listOf(Cause.PLUGS, Cause.COMPRESSION), o.take(2))
        // cylinders 1 and 5 are on the same bank but not next to each other
        assertTrue(order(Evidence(counts(1, 5), idleTrim1 = 1f, idleTrim2 = 0f)).indexOf(Cause.COMPRESSION) > 0)
        assertEquals(10, Misfire.judge(Evidence(counts(1, 5), idleTrim1 = 1f, idleTrim2 = 0f)).ranked.first { it.cause == Cause.COMPRESSION }.weight)
    }

    @Test fun `several cylinders lean at idle only is a vacuum leak`() {
        assertEquals(Cause.VACUUM, top(Evidence(counts(1, 4, 6), idleTrim1 = 18f, idleTrim2 = 16f, revTrim1 = 5f, revTrim2 = 4f)))
    }

    @Test fun `several cylinders lean at idle and at speed is fuel delivery or air metering`() {
        assertEquals(Cause.FUEL, top(Evidence(counts(1, 4, 6), idleTrim1 = 18f, idleTrim2 = 16f, revTrim1 = 17f, revTrim2 = 15f)))
    }

    @Test fun `several cylinders lean with no second reading is left unsplit`() {
        val v = Misfire.judge(Evidence(counts(1, 4, 6), idleTrim1 = 18f, idleTrim2 = 16f))
        assertEquals(Cause.LEAN_SHARED, v.ranked.first().cause)
        assertTrue(v.text.contains("Fuel trim test"))
    }

    @Test fun `several cylinders on one lean bank points at that bank`() {
        assertEquals(Cause.BANK, top(Evidence(counts(2, 6), idleTrim1 = 1f, idleTrim2 = 15f)))
    }

    @Test fun `several cylinders with mixture in range is plugs or coils`() {
        assertEquals(Cause.PLUGS, top(Evidence(counts(1, 4, 7), idleTrim1 = 3f, idleTrim2 = -2f)))
    }

    @Test fun `a rich bank leads with too much fuel`() {
        assertEquals(Cause.RICH, top(Evidence(counts(3), idleTrim1 = -15f, idleTrim2 = 0f)))
    }

    @Test fun `a coil circuit code for the missing cylinder outranks everything`() {
        assertEquals(Cause.COIL_CIRCUIT, top(Evidence(counts(3), idleTrim1 = 14f, idleTrim2 = 2f, otherCodes = listOf("P0353"))))
        // a coil code for a cylinder that is not missing changes nothing
        assertEquals(Cause.IGNITION, top(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 2f, otherCodes = listOf("P0356"))))
    }

    @Test fun `an injector circuit code for the missing cylinder leads`() {
        assertEquals(Cause.INJECTOR_CIRCUIT, top(Evidence(counts(5), idleTrim1 = 2f, idleTrim2 = 2f, otherCodes = listOf("P0205"))))
    }

    @Test fun `a crank or cam sensor code leads before any cylinder part`() {
        assertEquals(Cause.SENSOR, top(Evidence(counts(1, 4, 7), idleTrim1 = 3f, idleTrim2 = 2f, otherCodes = listOf("P0335"))))
    }

    @Test fun `low voltage leads only when several cylinders miss with mixture in range`() {
        assertEquals(Cause.VOLTAGE, top(Evidence(counts(1, 4, 7), idleTrim1 = 3f, idleTrim2 = 2f, lowestVolts = 11.6f)))
        val one = order(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f, lowestVolts = 11.6f))
        assertEquals(Cause.IGNITION, one.first()); assertTrue(Cause.VOLTAGE in one)
        // 12.0 V is the lowering this truck does on purpose, not a fault
        assertTrue(Cause.VOLTAGE !in order(Evidence(counts(1, 4, 7), idleTrim1 = 3f, idleTrim2 = 2f, lowestVolts = 12.0f)))
    }

    @Test fun `nothing counted and no cylinder named says it is not present now`() {
        val v = Misfire.judge(Evidence(counts(), idleTrim1 = 1f, idleTrim2 = 1f, freezeCoolantC = 20f, freezeRpm = 1400f, freezeLoadPct = 35f))
        assertTrue(v.ranked.isEmpty()); assertTrue(v.cylinders.isEmpty())
        assertTrue(v.text.contains("not present right now"))
        assertTrue(v.text.contains("with the engine cold, at 1400 rpm, under moderate load"))
    }

    @Test fun `without counters the cylinder named by the code is used`() {
        val v = Misfire.judge(Evidence(null, named = 6, idleTrim1 = 1f, idleTrim2 = 1f))
        assertEquals(listOf(6), v.cylinders)
        assertEquals(Cause.IGNITION, v.ranked.first().cause)
        assertTrue(v.text.contains("does not report its counters"))
        assertNull(v.setWhen)
        assertTrue(Misfire.judge(Evidence(null)).ranked.isEmpty())
    }

    @Test fun `a code set cold raises the injector`() {
        fun inj(cold: Boolean) = Misfire.judge(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f, freezeCoolantC = if (cold) 15f else 90f, freezeRpm = 1500f, freezeLoadPct = 30f)).ranked.first { it.cause == Cause.INJECTOR }.weight
        assertTrue(inj(true) > inj(false))
    }

    @Test fun `a code set under load raises the coil, and fuel delivery for several cylinders`() {
        fun w(e: Evidence, c: Cause) = Misfire.judge(e).ranked.firstOrNull { it.cause == c }?.weight ?: 0
        assertTrue(w(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f, freezeLoadPct = 80f, freezeRpm = 2500f, freezeCoolantC = 90f), Cause.IGNITION) > w(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f), Cause.IGNITION))
        assertTrue(w(Evidence(counts(1, 4, 7), idleTrim1 = 2f, idleTrim2 = 1f, freezeRpm = 3600f), Cause.FUEL) > 0)
    }

    @Test fun `a code set at idle raises a vacuum leak`() {
        val v = Misfire.judge(Evidence(counts(3), idleTrim1 = 2f, idleTrim2 = 1f, freezeRpm = 700f, freezeLoadPct = 20f, freezeCoolantC = 88f))
        assertTrue(v.ranked.any { it.cause == Cause.VACUUM })
        assertEquals("with the engine warm, at idle, under light load", v.setWhen)
    }
}
