package com.cardash.app

import com.cardash.app.EngineTests.Idle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every rule in docs/CHECKS.md section 5c. */
class EngineTestsTest {
    private fun levels(r: TestResult) = r.findings.map { it.level }
    private fun says(r: TestResult, s: String) = assertTrue(r.conclusion, r.conclusion.contains(s))

    // idle and A/C load
    @Test fun `a steady idle that holds under the AC passes`() {
        val r = EngineTests.idle(Idle(650f, 40f, 640f, 50f, 610f, 13.6f, true)); says(r, "The idle passes"); assertTrue(levels(r).none { it > 0 })
    }
    @Test fun `an idle unsteady before any load is judged on that first`() = says(EngineTests.idle(Idle(650f, 190f, 500f, 200f, 380f)), "unsteady before any load")
    @Test fun `no compressor seen means the load step proves nothing`() = says(EngineTests.idle(Idle(650f, 40f, 650f, 40f, 630f, acSeen = false)), "proves nothing")
    @Test fun `falling under 450 with the AC on is a near stall`() = says(EngineTests.idle(Idle(650f, 40f, 560f, 90f, 410f)), "nearly stalls")
    @Test fun `sagging more than 100 rpm with the AC on`() = says(EngineTests.idle(Idle(700f, 40f, 560f, 60f, 520f)), "sags 140 rpm")
    @Test fun `hunting only with the AC on`() = says(EngineTests.idle(Idle(650f, 40f, 640f, 180f, 520f)), "hunts with the A/C on")
    @Test fun `steady but outside the usual speed`() = says(EngineTests.idle(Idle(980f, 40f, 970f, 40f, 950f)), "outside the usual")
    @Test fun `a little unsteady is marginal, not failed`() = says(EngineTests.idle(Idle(650f, 120f, 640f, 60f, 600f)), "a little unsteady")
    @Test fun `low voltage with the AC on points at the alternator test`() = says(EngineTests.idle(Idle(650f, 40f, 640f, 50f, 610f, 12.2f)), "run the alternator test")

    // throttle sweep
    @Test fun `a smooth sweep passes`() = says(EngineTests.throttle(14f, listOf(14f, 22f, 37f, 55f, 71f, 86f, 86f, 70f, 48f, 25f, 14f)), "The throttle passes")
    @Test fun `a reading far below both neighbours is a dropout`() {
        val r = EngineTests.throttle(14f, listOf(14f, 30f, 48f, 5f, 66f, 85f, 60f, 30f, 14f)); says(r, "dropped out 1 time"); assertEquals(2, levels(r)[2])
    }
    @Test fun `a sweep that never moves is not judged`() {
        val r = EngineTests.throttle(14f, listOf(14f, 14f, 15f, 14f)); says(r, "did not move"); assertEquals(-1, levels(r)[2])
    }
    @Test fun `smooth but short of wide open`() = says(EngineTests.throttle(14f, listOf(14f, 30f, 50f, 62f, 62f, 40f, 14f)), "only reached 62%")
    @Test fun `high with the foot off`() = says(EngineTests.throttle(36f, listOf(36f, 50f, 70f, 88f, 60f, 36f)), "with the foot off")
    @Test fun `no throttle reading at all`() = says(EngineTests.throttle(null, emptyList()), "does not report throttle position")

    // air-flow sensor (5.6 litres: 4.5 to 7.8 g/s at idle)
    @Test fun `air flow in range that rises with speed passes`() = says(EngineTests.maf(5.6f, 5.2f, 17.5f, 60f), "sensor passes")
    @Test fun `low at idle is an under-reading sensor`() { val r = EngineTests.maf(5.6f, 3.4f, 12f, 40f); says(r, "reads low"); assertEquals(2, levels(r)[0]) }
    @Test fun `high at idle`() = says(EngineTests.maf(5.6f, 8.6f, 22f, 60f), "reads high")
    @Test fun `barely rising with engine speed`() = says(EngineTests.maf(5.6f, 5.2f, 7.5f, 9f), "barely rises")
    @Test fun `rising less than double is marginal`() { val r = EngineTests.maf(5.6f, 5.2f, 9.6f, 30f); says(r, "less than expected"); assertEquals(1, levels(r)[1]) }
    @Test fun `the blip peak is never judged`() = assertEquals(-1, levels(EngineTests.maf(5.6f, 5.2f, 17.5f, 1f))[2])

    // emissions readiness
    private fun mons(vararg done: Boolean) = done.mapIndexed { i, d -> Monitor(listOf("Misfire", "Catalyst", "EVAP system", "Oxygen sensor")[i], d) }
    @Test fun `all finished, light off, no codes is ready`() = says(EngineTests.readiness(false, mons(true, true, true, true), 0), "Ready:")
    @Test fun `the light on is not ready whatever has finished`() = says(EngineTests.readiness(true, mons(true, true, true, true), 1), "Not ready: the check-engine light")
    @Test fun `one unfinished is nearly ready and names it`() { val r = EngineTests.readiness(false, mons(true, true, false, true), 0); says(r, "Nearly ready"); says(r, "EVAP system"); says(r, "a night parked") }
    @Test fun `two unfinished is not ready`() = says(EngineTests.readiness(false, mons(true, false, false, true), 0), "Not ready: 2 self-checks")
    @Test fun `a code with the light off is pointed out`() = says(EngineTests.readiness(false, mons(true, true, true, true), 1), "holds 1 code")
    @Test fun `no self-checks reported is not judged`() = says(EngineTests.readiness(false, emptyList(), 0), "cannot be judged")
}
