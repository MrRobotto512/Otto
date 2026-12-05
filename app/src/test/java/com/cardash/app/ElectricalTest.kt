package com.cardash.app

import com.cardash.app.Electrical.Alternator
import com.cardash.app.Electrical.Battery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every rule in docs/CHECKS.md section 5b. */
class ElectricalTest {
    private fun levels(r: TestResult) = r.findings.map { it.level }

    @Test fun `a healthy battery passes`() {
        val r = Electrical.battery(Battery(12.6f, 10.4f, 14.0f))
        assertEquals(listOf(0, 0, 0), levels(r)); assertTrue(r.conclusion.startsWith("The battery passes"))
    }
    @Test fun `a discharged battery is not judged on its cranking`() {
        val r = Electrical.battery(Battery(11.9f, 8.0f, 13.9f))
        assertEquals(2, levels(r)[0]); assertTrue(r.conclusion.startsWith("The battery is discharged")); assertTrue(r.conclusion.contains("Charge it fully"))
    }
    @Test fun `good at rest but collapsing under the starter fails`() {
        val r = Electrical.battery(Battery(12.6f, 8.7f, 14.0f))
        assertEquals(2, levels(r)[1]); assertTrue(r.conclusion.contains("fails under load"))
    }
    @Test fun `a little under the cranking limit is weak, not failed`() {
        val r = Electrical.battery(Battery(12.5f, 9.3f, 14.0f))
        assertEquals(1, levels(r)[1]); assertTrue(r.conclusion.startsWith("The battery is weak"))
    }
    @Test fun `the cranking limit is lower in the cold`() {
        assertEquals(9.6f, Electrical.crankLimit(null)); assertEquals(9.6f, Electrical.crankLimit(27f))
        assertEquals(9.4f, Electrical.crankLimit(12f)); assertEquals(9.1f, Electrical.crankLimit(0f)); assertEquals(8.5f, Electrical.crankLimit(-18f))
        // 9.3 V fails nothing on a freezing morning
        assertEquals(0, levels(Electrical.battery(Battery(12.5f, 9.3f, 14.0f, outsideC = 0f)))[1])
    }
    @Test fun `cranks well but rests low points at charging`() {
        val r = Electrical.battery(Battery(12.3f, 10.1f, 14.0f))
        assertEquals(listOf(1, 0, 0), levels(r)); assertTrue(r.conclusion.contains("run the alternator test"))
    }
    @Test fun `no start seen gives a verdict on rest only`() {
        val r = Electrical.battery(Battery(12.6f, null, null))
        assertEquals(listOf(0, -1, -1), levels(r)); assertTrue(r.conclusion.contains("start was not seen"))
    }
    @Test fun `voltage that does not rise after the start is flagged`() {
        val r = Electrical.battery(Battery(12.6f, 10.2f, 12.6f))
        assertEquals(1, levels(r)[2]); assertTrue(r.conclusion.contains("did not rise"))
    }
    @Test fun `every battery verdict says what it cannot see`() {
        for (b in listOf(Battery(12.6f, 10.4f, 14f), Battery(11.9f, 8f, 13f), Battery(12.6f, null, null)))
            assertTrue(Electrical.battery(b).conclusion.contains(Electrical.CAVEAT))
    }

    @Test fun `an alternator that holds its voltage under load passes, and a low figure with loads off is not judged`() {
        val r = Electrical.alternator(Alternator(12.9f, 13.6f, 14.1f, 0.2f))
        assertEquals(listOf(-1, 0, 0, 0), levels(r)); assertTrue(r.conclusion.startsWith("The alternator keeps up")); assertTrue(r.conclusion.contains("on purpose"))
    }
    @Test fun `battery voltage at speed with loads on is not charging`() {
        val r = Electrical.alternator(Alternator(12.3f, 12.1f, 12.2f, 0.1f))
        assertEquals(2, levels(r)[2]); assertTrue(r.conclusion.startsWith("Not charging"))
    }
    @Test fun `under 13 volts at speed is not keeping up`() {
        val r = Electrical.alternator(Alternator(13.0f, 12.7f, 12.8f, 0.1f))
        assertEquals(2, levels(r)[2]); assertTrue(r.conclusion.startsWith("Charging is not keeping up"))
    }
    @Test fun `between 13 and 13_5 at speed is weak`() {
        val r = Electrical.alternator(Alternator(13.2f, 13.0f, 13.3f, 0.1f))
        assertEquals(1, levels(r)[2]); assertTrue(r.conclusion.startsWith("Charging is weak"))
    }
    @Test fun `good at speed but sagging at idle with loads is low output at idle`() {
        val r = Electrical.alternator(Alternator(13.4f, 12.4f, 14.0f, 0.2f))
        assertEquals(listOf(-1, 1, 0, 0), levels(r)); assertTrue(r.conclusion.contains("not at idle"))
    }
    @Test fun `runaway voltage is overcharging`() {
        val r = Electrical.alternator(Alternator(15.2f, 15.4f, 15.9f, 0.2f))
        assertEquals(2, levels(r)[2]); assertTrue(r.conclusion.startsWith("Overcharging"))
    }
    @Test fun `voltage that wanders while held steady is flagged`() {
        val r = Electrical.alternator(Alternator(13.8f, 13.7f, 14.0f, 0.8f))
        assertEquals(1, levels(r)[3]); assertTrue(r.conclusion.contains("slipping belt or a failed diode"))
    }
    @Test fun `a test that never reached 2000 rpm judges nothing`() {
        val r = Electrical.alternator(Alternator(13.8f, 13.6f, null))
        assertTrue(r.conclusion.contains("cannot be judged"))
    }
}
