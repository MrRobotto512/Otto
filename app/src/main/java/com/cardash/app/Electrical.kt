package com.cardash.app

import java.util.Locale

/**
 * The battery test and the alternator test: what the readings mean. The rules are in docs/CHECKS.md, section 5b,
 * and every row there is a test in ElectricalTest.kt. Nothing here touches Android or the truck.
 *
 * Both tests judge voltage only. Neither measures current, so neither is a capacity test, and both say so.
 */
object Electrical {
    const val REST_GOOD = 12.4f
    const val REST_LOW = 12.2f
    /** How far under a limit still counts as marginal instead of failed. */
    const val BAND = 0.6f
    const val CHARGE_GOOD = 13.5f
    const val CHARGE_BAD = 13.0f
    const val NOT_CHARGING = 12.6f
    const val OVER_WARN = 15.1f
    const val OVER_BAD = 15.6f
    const val UNSTEADY = 0.5f

    const val CAVEAT = "These are readings at the diagnostic plug, which can sit a few tenths below the battery posts. A meter across the posts settles a borderline result."

    /** The voltage a healthy battery holds while cranking: lower in the cold. */
    fun crankLimit(outsideC: Float?): Float = when {
        outsideC == null || outsideC >= 21f -> 9.6f
        outsideC >= 10f -> 9.4f
        outsideC >= -1f -> 9.1f
        outsideC >= -7f -> 8.9f
        outsideC >= -12f -> 8.7f
        else -> 8.5f
    }

    private fun v(x: Float) = String.format(Locale.US, "%.1f V", x)

    /** [restV] key on, engine off. [crankMinV] the lowest reading while the starter turned. [afterV] just after it started. */
    class Battery(val restV: Float?, val crankMinV: Float?, val afterV: Float?, val outsideC: Float? = null)

    fun battery(e: Battery): TestResult {
        val limit = crankLimit(e.outsideC)
        val rest = e.restV; val crank = e.crankMinV; val after = e.afterV
        val restL = when { rest == null -> -1; rest < REST_LOW -> 2; rest < REST_GOOD -> 1; else -> 0 }
        val crankL = when { crank == null -> -1; crank < limit - BAND -> 2; crank < limit -> 1; else -> 0 }
        val notRising = rest != null && after != null && after < rest + 0.3f
        val f = ArrayList<Finding>()
        f += Finding("At rest, engine off", rest?.let { v(it) } ?: "not read", "12.4 V or more", restL)
        f += Finding("Lowest while cranking", crank?.let { v(it) } ?: "start not seen", v(limit).replace(" V", "") + " V or more", crankL)
        f += Finding("Just after starting", after?.let { v(it) } ?: "not read", "above resting", if (after == null) -1 else if (notRising) 1 else 0)
        val text = when {
            rest == null && crank == null -> "No voltage was read, so the battery cannot be judged."
            restL == 2 -> "The battery is discharged: ${v(rest!!)} at rest. A crank test on a discharged battery proves nothing either way. Charge it fully, let it rest an hour and run this again. If it will not hold 12.4 V after a full charge, replace it."
            crankL == 2 -> "The battery fell to ${v(crank!!)} while cranking, well under the ${v(limit)} a healthy one holds" + (if (rest != null) ", though it rests at ${v(rest)}" else "") + ". It fails under load. Check that the terminals are clean and tight, then replace it."
            crankL == 1 -> "The battery is weak: ${v(crank!!)} while cranking against ${v(limit)}. It still starts the truck, but cold mornings will find it first. Charge it fully and run this again; if the result repeats, plan to replace it."
            restL == 1 && crankL == 0 -> "It cranks well (${v(crank!!)}) but rests at ${v(rest!!)}, which is a battery only partly charged. Short trips or weak charging are the usual reasons: run the alternator test."
            restL == 1 -> "The battery rests at ${v(rest!!)}, which is only partly charged. The engine start was not seen, so the load part of the test did not run."
            crank == null -> "Resting voltage is good (${v(rest!!)}). The engine start was not seen, so the load part of the test did not run."
            else -> "The battery passes: " + (if (rest != null) "${v(rest)} at rest and " else "") + "${v(crank)} while cranking (limit ${v(limit)})."
        }
        val more = (if (notRising && restL != 2) " After the start the voltage did not rise above the resting figure: run the alternator test." else "") +
            " A battery that was charged or driven in the last hour reads high at rest. This test sees voltage only, not how much charge the battery can hold. " + CAVEAT
        return TestResult(f, text + more, emptyList())
    }

    /**
     * [idleV] at idle with everything electrical off; [loadV] at idle with headlights, rear defrost and fan on;
     * [revV] at 2,000 rpm with the same loads; [spread] how far the voltage moved while held at 2,000 rpm.
     */
    class Alternator(val idleV: Float?, val loadV: Float?, val revV: Float?, val spread: Float? = null)

    fun alternator(e: Alternator): TestResult {
        val idle = e.idleV; val load = e.loadV; val rev = e.revV; val spread = e.spread
        val top = listOfNotNull(idle, load, rev).maxOrNull()
        val revL = when { rev == null -> -1; rev > OVER_BAD || rev < CHARGE_BAD -> 2; rev > OVER_WARN || rev < CHARGE_GOOD -> 1; else -> 0 }
        val loadL = when { load == null -> -1; load > OVER_BAD -> 2; load > OVER_WARN || load < NOT_CHARGING -> 1; else -> 0 }
        val unsteady = spread != null && spread > UNSTEADY
        val f = ArrayList<Finding>()
        f += Finding("Idle, loads off", idle?.let { v(it) } ?: "not read", "varies by design", -1)
        f += Finding("Idle, loads on", load?.let { v(it) } ?: "not read", "12.6 V or more", loadL)
        f += Finding("2,000 rpm, loads on", rev?.let { v(it) } ?: "not read", "13.5 to 15.1 V", revL)
        if (spread != null) f += Finding("Movement at 2,000", v(spread), "0.5 V or less", if (unsteady) 1 else 0)
        val text = when {
            rev == null -> "The test did not reach the 2,000 rpm step, so charging cannot be judged."
            top != null && top > OVER_BAD -> "Overcharging: ${v(top)}. The regulator is letting the voltage run away, which boils the battery and can damage electronics. Have the alternator tested before driving far."
            rev < NOT_CHARGING -> "Not charging: with the loads on at 2,000 rpm the system sits at ${v(rev)}, which is just the battery. The truck is running off the battery and will stop when it is empty. Check the belt and the alternator's connections, then the alternator."
            rev < CHARGE_BAD -> "Charging is not keeping up: ${v(rev)} at 2,000 rpm with the loads on, where a healthy system holds 13.5 V or more. Check belt tension and the connections at the alternator and battery, then have the alternator tested."
            rev < CHARGE_GOOD -> "Charging is weak: ${v(rev)} at 2,000 rpm with the loads on, a little under the 13.5 V a healthy system holds. Check belt tension and clean the connections, then run this again."
            top != null && top > OVER_WARN -> "Charging voltage is on the high side: ${v(top)}. Not a failure by itself, but worth a second reading with a meter at the battery."
            loadL == 1 -> "It charges at speed (${v(rev)}) but not at idle with the loads on (${v(load!!)}). Output is low at idle: a slipping belt, worn brushes or a low idle speed."
            else -> "The alternator keeps up: " + (if (load != null) "${v(load)} at idle and " else "") + "${v(rev)} at 2,000 rpm with the headlights, rear defrost and fan on." +
                (if (idle != null && idle < CHARGE_BAD) " With the loads off it sat at ${v(idle)}: these trucks lower the voltage on purpose at light load, so that figure is not judged." else "")
        }
        val more = (if (unsteady && rev != null) " The voltage moved ${v(spread!!)} while the engine was held steady, more than a healthy system: suspect a slipping belt or a failed diode." else "") +
            " The test cannot tell whether the loads were really switched on. " + CAVEAT
        return TestResult(f, text + more, emptyList())
    }
}
