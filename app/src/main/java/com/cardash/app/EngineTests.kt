package com.cardash.app

import java.util.Locale

/**
 * What the readings mean in four hand-run tests: idle and A/C load, throttle sweep, air-flow sensor, and emissions
 * readiness. The rules are in docs/CHECKS.md, section 5c, and every row there is a test in EngineTestsTest.kt.
 * Nothing here touches Android or the truck.
 */
object EngineTests {
    private fun rpm(x: Float) = String.format(Locale.US, "%.0f rpm", x)
    private fun pc(x: Float) = String.format(Locale.US, "%.0f%%", x)
    private fun gs(x: Float) = String.format(Locale.US, "%.1f g/s", x)

    // ------------------------------------------------------------ idle and A/C load

    /**
     * [baseRpm] and [baseSwing]: idle with the A/C off. The rest: with the A/C on. [acSeen] is whether the body
     * computer reported the compressor being asked for; null on a truck where that is not read.
     */
    class Idle(val baseRpm: Float?, val baseSwing: Float?, val acRpm: Float?, val acSwing: Float?, val acLow: Float?, val acVolts: Float? = null, val acSeen: Boolean? = null)

    fun idle(e: Idle): TestResult {
        val b = e.baseRpm; val bs = e.baseSwing; val a = e.acRpm; val asw = e.acSwing; val low = e.acLow
        fun swingL(s: Float?) = when { s == null -> -1; s > 150f -> 2; s > 100f -> 1; else -> 0 }
        val speedL = when { b == null -> -1; b < 500f || b > 900f -> 1; else -> 0 }
        val sag = if (b != null && a != null) b - a else null
        val sagL = when { sag == null -> -1; sag > 100f -> 1; else -> 0 }
        val lowL = when { low == null -> -1; low < 450f -> 2; else -> 0 }
        val voltL = when { e.acVolts == null -> -1; e.acVolts < 12.5f -> 1; else -> 0 }
        val f = ArrayList<Finding>()
        f += Finding("Idle speed, A/C off", b?.let { rpm(it) } ?: "not read", "500 to 900 rpm", speedL)
        f += Finding("Idle swing, A/C off", bs?.let { rpm(it) } ?: "not read", "under 100 rpm", swingL(bs))
        f += Finding("Idle speed, A/C on", a?.let { rpm(it) } ?: "not read", "within 100 of idle", sagL)
        f += Finding("Lowest, A/C on", low?.let { rpm(it) } ?: "not read", "450 rpm or more", lowL)
        f += Finding("Idle swing, A/C on", asw?.let { rpm(it) } ?: "not read", "under 100 rpm", swingL(asw))
        if (e.acVolts != null) f += Finding("Battery, A/C on", String.format(Locale.US, "%.1f V", e.acVolts), "12.5 V or more", voltL)
        if (e.acSeen != null) f += Finding("Compressor asked for", if (e.acSeen) "yes" else "not seen", "", if (e.acSeen) -1 else 1)
        val text = when {
            b == null || bs == null -> "Idle speed was not read, so the idle cannot be judged."
            swingL(bs) == 2 -> "The idle is unsteady before any load is added: it moves ${rpm(bs)} with the A/C off. Look for a vacuum leak, a dirty throttle body or a misfire. The fuel trim and misfire tests narrow it down."
            e.acSeen == false -> "The idle is steady at ${rpm(b)}, but the A/C compressor was not seen switching on, so the load step proves nothing. Check that the A/C really engages, then run this again."
            a == null -> "The idle is steady at ${rpm(b)}. The A/C step did not finish, so the idle under load was not judged."
            lowL == 2 -> "The engine nearly stalls when the A/C comes on: it fell to ${rpm(low!!)}. The computer is not adding enough air for the load. A dirty throttle body is the usual cause; after cleaning or a battery disconnect these engines also need their idle relearned."
            sagL == 1 -> "The idle sags ${rpm(sag!!)} with the A/C on (${rpm(b)} down to ${rpm(a)}), where the computer should hold it. Clean the throttle body and have the idle relearned."
            swingL(asw) == 2 -> "The idle is steady by itself but hunts with the A/C on, moving ${rpm(asw!!)}. Check the throttle body and that the compressor is not cycling rapidly, which points at refrigerant charge."
            speedL == 1 -> "The idle is steady and holds under the A/C, but sits at ${rpm(b)}, outside the usual 500 to 900 rpm for a warm engine in Park. If the engine is fully warm, have the idle relearned."
            swingL(bs) == 1 || swingL(asw) == 1 -> "The idle holds under the A/C but is a little unsteady (${rpm(maxOf(bs, asw ?: 0f))} of movement). Worth repeating fully warm; if it stays, run the fuel trim test."
            else -> "The idle passes: ${rpm(b)} and steady, and it holds at ${rpm(a)} with the A/C on."
        }
        val more = (if (voltL == 1) " Battery voltage fell under 12.5 V with the A/C on: run the alternator test." else "") + " Only a fully warm engine in Park gives a fair result."
        return TestResult(f, text + more, emptyList())
    }

    // ------------------------------------------------------------ throttle sweep

    /** [rest] with the foot off the pedal; [sweep] every reading while the pedal went slowly down and back up. */
    fun throttle(rest: Float?, sweep: List<Float>): TestResult {
        val top = sweep.maxOrNull()
        var dips = 0
        // a reading well below both its neighbours is the signal dropping out, not the pedal moving
        for (i in 1 until sweep.size - 1) if (sweep[i] < sweep[i - 1] - 12f && sweep[i] < sweep[i + 1] - 12f) dips++
        val moved = rest != null && top != null && top - rest >= 10f
        val f = ArrayList<Finding>()
        f += Finding("Foot off", rest?.let { pc(it) } ?: "not reported", "under 30%", when { rest == null -> -1; rest > 30f -> 1; else -> 0 })
        f += Finding("Fully pressed", top?.let { pc(it) } ?: "not reported", "75% or more", when { top == null || !moved -> -1; top < 75f -> 1; else -> 0 })
        f += Finding("Dropouts", if (moved) "$dips" else "not judged", "0", when { !moved -> -1; dips > 0 -> 2; else -> 0 })
        f += Finding("Readings taken", "${sweep.size}", "", -1)
        val text = when {
            rest == null || top == null -> "This engine computer does not report throttle position on the standard request, so the sweep cannot be run."
            !moved -> "The throttle reading did not move (${pc(rest)} throughout). Either the pedal was not pressed, or this truck does not open its throttle with the engine off, in which case this test cannot be run on it."
            dips > 0 -> "The throttle signal dropped out $dips time${if (dips > 1) "s" else ""} during the sweep. That is a worn spot in the sensor or a loose connector. Run it again, pressing once and slowly: a pedal that is pumped looks the same."
            top < 75f -> "The signal rose smoothly but only reached ${pc(top)}. If the pedal was on the floor, the throttle is not opening fully: check for a floor mat under the pedal, then the pedal sensor."
            rest > 30f -> "The signal is smooth, but reads ${pc(rest)} with the foot off, higher than a closed throttle should. A sticking throttle plate or a throttle body that needs its closed position relearned."
            else -> "The throttle passes: a smooth rise from ${pc(rest)} to ${pc(top)} and back, with no dropouts."
        }
        return TestResult(f, "$text The readings are a few a second, so a very brief dropout can be missed.", emptyList())
    }

    // ------------------------------------------------------------ air-flow sensor

    fun maf(litres: Float, idle: Float?, rev: Float?, peak: Float?): TestResult {
        val lo = litres * 0.8f; val hi = litres * 1.4f
        val idleL = when { idle == null -> -1; idle < lo * 0.85f || idle > hi * 1.2f -> 2; idle < lo || idle > hi -> 1; else -> 0 }
        val ratio = if (idle != null && rev != null && idle > 0f) rev / idle else null
        val ratioL = when { ratio == null -> -1; ratio < 1.6f -> 2; ratio < 2.0f -> 1; else -> 0 }
        val f = ArrayList<Finding>()
        f += Finding("Air flow at idle", idle?.let { gs(it) } ?: "not reported", String.format(Locale.US, "%.1f to %.1f", lo, hi), idleL)
        f += Finding("Air flow at 2,500", rev?.let { gs(it) } ?: "not read", "2x idle or more", ratioL)
        f += Finding("Peak on the blip", peak?.let { gs(it) } ?: "not read", "shown, not judged", -1)
        val text = when {
            idle == null -> "This engine computer does not report air flow on the standard request, so the sensor cannot be judged."
            idleL > 0 && idle < lo -> "Air flow reads low for this engine at idle: ${gs(idle)}, where ${String.format(Locale.US, "%.1f", lo)} or more is usual. A sensor that under-reads makes the engine run lean. Clean the sensor element and check the intake duct for leaks after the sensor, then run the fuel trim test."
            idleL > 0 -> "Air flow reads high for this engine at idle: ${gs(idle)}, where ${String.format(Locale.US, "%.1f", hi)} or less is usual. Make sure the A/C and other loads were off and the engine was fully warm. If so, suspect a contaminated sensor and run the fuel trim test."
            rev == null -> "Air flow at idle is in range (${gs(idle)}). The 2,500 rpm step did not finish."
            ratioL == 2 -> "Air flow barely rises with engine speed: ${gs(idle)} at idle and only ${gs(rev)} at 2,500 rpm. The sensor is not following the air going in. Check its connector, then substitute a known good sensor."
            ratioL == 1 -> "Air flow at idle is in range, but it rises less than expected with engine speed (${gs(idle)} to ${gs(rev)}). Clean the sensor element and run this again."
            else -> "The air-flow sensor passes: ${gs(idle)} at idle and ${gs(rev)} at 2,500 rpm, both where this engine should be."
        }
        return TestResult(f, "$text A parked test only covers light air flow: a sensor can be right here and wrong at full throttle.", emptyList())
    }

    // ------------------------------------------------------------ emissions readiness

    /** [engineCodes] is how many codes the engine computer holds, stored or pending. */
    fun readiness(milOn: Boolean, monitors: List<Monitor>, engineCodes: Int): TestResult {
        val left = monitors.filter { !it.complete }
        val f = ArrayList<Finding>()
        f += Finding("Check-engine light", if (milOn) "commanded on" else "off", "off", if (milOn) 2 else 0)
        f += Finding("Engine codes", "$engineCodes", "0", when { engineCodes == 0 -> 0; milOn -> 2; else -> 1 })
        f += Finding("Self-checks finished", if (monitors.isEmpty()) "not reported" else "${monitors.size - left.size} of ${monitors.size}", "all, or all but one", when { monitors.isEmpty() -> -1; left.size >= 2 -> 2; left.size == 1 -> 1; else -> 0 })
        if (left.isNotEmpty()) f += Finding("Still to run", left.joinToString(", ") { it.name }, "", -1)
        val how = if (left.isEmpty()) "" else " To finish them: start from cold, idle two minutes, drive steadily at 45 to 60 mph for ten minutes, then some stop-and-go." +
            (if (left.any { it.name.startsWith("EVAP") }) " The EVAP check also needs the tank between a quarter and three-quarters full and a night parked." else "")
        val text = when {
            monitors.isEmpty() -> "The engine computer did not report its self-checks, so readiness cannot be judged. Run a scan with the engine running."
            milOn -> "Not ready: the check-engine light is commanded on. An inspection fails on that alone, whatever else has finished. Fix the cause first."
            left.size >= 2 -> "Not ready: ${left.size} self-checks have not finished since the codes were last cleared or the battery was disconnected.$how"
            left.size == 1 -> "Nearly ready: one self-check (${left[0].name}) has not finished. Most states pass a 2001 or newer vehicle with one unfinished; check your own state's rule.$how"
            engineCodes > 0 -> "Every self-check has finished and the light is off, but the engine computer holds $engineCodes code${if (engineCodes > 1) "s" else ""}. A pending code can turn the light on at the next drive: look at it before an inspection."
            else -> "Ready: every self-check has finished, the light is off and no codes are stored."
        }
        return TestResult(f, text, emptyList())
    }
}
