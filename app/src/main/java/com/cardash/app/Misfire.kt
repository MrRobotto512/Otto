package com.cardash.app

/**
 * Works out the likely reason for a misfire from what the vehicle reports. The rules are written out in
 * docs/CHECKS.md section 5a and must be changed there first. Nothing here talks to the vehicle or the screen,
 * so every rule runs as a test on the PC.
 */
object Misfire {
    /** Fuel trim at or beyond this, in percent, counts as lean (or rich when negative). */
    const val LEAN = 8f
    const val LOW_VOLTS = 12.0f

    enum class Cause(val title: String, val next: String, /** place in the Fault finder's misfire guide, when it has one */ val guide: Int?) {
        COIL_CIRCUIT("Coil circuit", "Check the coil connector and wiring, then swap the coil.", 0),
        INJECTOR_CIRCUIT("Injector circuit", "Check the injector connector and its resistance.", 1),
        SENSOR("Crank or cam sensor signal", "Follow the sensor code first; a bad signal causes misfires on its own.", null),
        IGNITION("Coil or spark plug", "Swap the coil with a neighbour, clear the code and drive: if the count moves with the coil, replace the coil; if it stays, check the plug.", 0),
        INJECTOR("Injector, or an intake leak at that cylinder", "Injector balance test or swap, and smoke-test that intake runner.", 1),
        VACUUM("Vacuum leak", "Smoke-test the intake, the PCV hose and the brake-booster hose.", 2),
        FUEL("Fuel delivery or air metering", "Check fuel pressure under load, then the air-flow sensor.", null),
        LEAN_SHARED("A shared lean cause", "Run the Fuel trim test to split a vacuum leak from fuel delivery.", 2),
        BANK("Intake leak or fuel supply on one bank", "Smoke-test that bank's intake and check its fuel rail.", 2),
        PLUGS("Worn spark plugs or aged coils", "Pull and inspect the plugs: gap, wear and oil.", 0),
        RICH("Too much fuel", "Run the Fuel trim test; suspect a leaking injector or a purge valve stuck open.", 1),
        VOLTAGE("Low system voltage", "Fix the charging fault first, then re-test: a weak supply weakens the spark.", null),
        COMPRESSION("Low compression", "Compression and leak-down test.", 3),
    }

    class Evidence(
        /** Cylinder to (this drive, ten-drive average). Null when the computer does not report counters. */
        val counts: Map<Int, Pair<Int, Int>>?,
        /** Cylinder named by a P0301 to P0308 code, if any. */
        val named: Int? = null,
        val idleTrim1: Float? = null, val idleTrim2: Float? = null,
        val revTrim1: Float? = null, val revTrim2: Float? = null,
        val freezeCoolantC: Float? = null, val freezeRpm: Float? = null, val freezeLoadPct: Float? = null,
        val lowestVolts: Float? = null,
        val otherCodes: List<String> = emptyList(),
    )

    class Ranked(val cause: Cause, val weight: Int, val why: List<String>)

    class Verdict(
        /** Cylinders the evidence points at, lowest first. */
        val cylinders: List<Int>,
        val ranked: List<Ranked>,
        /** In plain words, when the code set. Null without a freeze frame. */
        val setWhen: String?,
        val text: String,
    ) {
        /** Order for the Fault finder's four listed causes. */
        val guideOrder: List<Int> get() = (ranked.mapNotNull { it.cause.guide } + listOf(0, 1, 2, 3)).distinct()
    }

    const val CANNOT = "This cannot be seen from here: compression, the state of the plugs, how strong each coil is, and fuel pressure."

    fun bank(cyl: Int) = if (cyl % 2 == 1) 1 else 2

    fun judge(e: Evidence): Verdict {
        val counted = e.counts?.filter { it.value.first > 0 || it.value.second > 0 }?.keys?.sorted().orEmpty()
        val cyls = counted.ifEmpty { listOfNotNull(e.named) }
        val setWhen = setWhen(e)
        if (cyls.isEmpty()) {
            val how = if (e.counts == null) "The engine computer does not report misfire counters, and the code names no cylinder" else "No misfires are counted on any cylinder, this drive or over the last ten"
            val again = if (setWhen != null) " The code set $setWhen: recreate that, then run this test again." else " Run this test again after driving in the conditions where it misses."
            return Verdict(emptyList(), emptyList(), setWhen, "$how, so the miss is not present right now.$again $CANNOT")
        }

        val w = LinkedHashMap<Cause, Int>()
        val why = HashMap<Cause, MutableList<String>>()
        fun add(c: Cause, n: Int, reason: String) { w[c] = (w[c] ?: 0) + n; why.getOrPut(c) { ArrayList() } += reason }

        fun trim(b: Int) = if (b == 1) e.idleTrim1 else e.idleTrim2
        fun lean(b: Int) = (trim(b) ?: 0f) >= LEAN
        fun rich(b: Int) = (trim(b) ?: 0f) <= -LEAN
        val banks = cyls.map { bank(it) }.distinct()
        val one = cyls.size == 1
        val names = if (one) "cylinder ${cyls[0]}" else "cylinders ${cyls.joinToString(", ")}"
        val source = if (counted.isEmpty()) "The code names $names (the computer does not report its counters)" else "The computer has counted misfires on $names"

        // other codes that name a part outrank everything measured
        for (c in e.otherCodes) {
            val n = c.takeIf { it.length == 5 }?.last()?.digitToIntOrNull()
            when {
                c.startsWith("P035") && n != null && n in cyls -> add(Cause.COIL_CIRCUIT, 100, "$c is stored: a circuit fault on the coil for cylinder $n")
                c.startsWith("P020") && n != null && n in cyls -> add(Cause.INJECTOR_CIRCUIT, 100, "$c is stored: a circuit fault on the injector for cylinder $n")
                c in setOf("P0335", "P0340", "P0345") -> add(Cause.SENSOR, 90, "$c is stored: the computer is not getting a clean engine position signal")
            }
        }

        if (banks.any { rich(it) }) add(Cause.RICH, 70, "bank ${banks.first { rich(it) }} is running rich (${pct(trim(banks.first { rich(it) }))})")

        if (one) {
            val b = bank(cyls[0]); val other = 3 - b
            if (lean(b) && !lean(other)) {
                add(Cause.INJECTOR, 60, "bank $b is lean (${pct(trim(b))}) and the other bank is not, so the cause is fuel or air at this cylinder")
                add(Cause.IGNITION, 30, "a coil or plug fault is still possible; swap the coil to rule it out")
            } else {
                add(Cause.IGNITION, 60, "only one cylinder misses and its fuel mixture is in range, which points at spark")
                add(Cause.INJECTOR, 30, "an injector can fail without moving the bank's mixture much")
            }
            add(Cause.COMPRESSION, 15, "possible on any single cylinder; test it if the coil, plug and injector are good")
        } else {
            val bothLean = lean(1) && lean(2)
            val anyLean = banks.any { lean(it) }
            val neighbours = cyls.size == 2 && banks.size == 1 && kotlin.math.abs(cyls[0] - cyls[1]) == 2
            when {
                bothLean -> {
                    val idle = listOfNotNull(e.idleTrim1, e.idleTrim2).max()
                    val rev = listOfNotNull(e.revTrim1, e.revTrim2).maxOrNull()
                    when {
                        rev == null -> add(Cause.LEAN_SHARED, 60, "both banks are lean at idle (${pct(idle)}), so several cylinders share one cause")
                        idle - rev >= 6f -> add(Cause.VACUUM, 60, "both banks are lean at idle (${pct(idle)}) and much less so at 2,500 rpm (${pct(rev)}): unmetered air")
                        else -> add(Cause.FUEL, 60, "both banks are lean at idle (${pct(idle)}) and still lean at 2,500 rpm (${pct(rev)}), which points away from a vacuum leak")
                    }
                    add(Cause.PLUGS, 20, "several bad coils at once is less likely than one shared cause")
                }
                anyLean && banks.size == 1 -> {
                    add(Cause.BANK, 60, "every missing cylinder is on bank ${banks[0]}, and that bank is lean (${pct(trim(banks[0]))})")
                    add(Cause.PLUGS, 20, "worn plugs are still possible")
                }
                anyLean -> {
                    add(Cause.LEAN_SHARED, 50, "bank ${banks.first { lean(it) }} is lean (${pct(trim(banks.first { lean(it) }))}) with several cylinders missing")
                    add(Cause.PLUGS, 30, "worn plugs are still possible")
                }
                else -> {
                    add(Cause.PLUGS, 60, "several cylinders miss with the fuel mixture in range")
                    if (neighbours) add(Cause.COMPRESSION, 45, "cylinders ${cyls[0]} and ${cyls[1]} sit next to each other: a head gasket failed between them shows this way")
                    else add(Cause.COMPRESSION, 10, "less likely on several cylinders at once")
                }
            }
        }

        // when the code set
        val cold = e.freezeCoolantC?.let { it < 50f } == true
        val load = (e.freezeLoadPct ?: 0f) >= 60f || (e.freezeRpm ?: 0f) > 3000f
        val idleSet = e.freezeRpm?.let { it < 1000f } == true && !load
        if (cold) { add(Cause.INJECTOR, 15, "it set with the engine cold, when a poor injector or an intake gasket that seals once warm shows most"); add(if (one) Cause.IGNITION else Cause.PLUGS, 10, "worn plugs miss most when cold") }
        if (load) { add(if (one) Cause.IGNITION else Cause.PLUGS, 15, "it set under load, when a weak coil breaks down"); if (!one) add(Cause.FUEL, 15, "it set under load, when fuel demand is highest") }
        if (idleSet) { add(Cause.VACUUM, 15, "it set at idle, when a vacuum leak matters most"); add(Cause.INJECTOR, 10, "it set at idle, when a poor injector shows") }

        e.lowestVolts?.takeIf { it < LOW_VOLTS }?.let { v ->
            val mixOk = !lean(1) && !lean(2)
            add(Cause.VOLTAGE, if (!one && mixOk) 70 else 25, "battery voltage fell to ${String.format(java.util.Locale.US, "%.1f", v)} V with the engine running")
        }

        val ranked = w.entries.sortedByDescending { it.value }.map { Ranked(it.key, it.value, why[it.key].orEmpty()) }
        val top = ranked.first()
        val second = ranked.getOrNull(1)
        val text = buildString {
            append("$source. ")
            if (setWhen != null) append("The code set $setWhen. ")
            append("Most likely: ${top.cause.title.lowercase()}, because ${top.why.joinToString("; ")}. ")
            append("Next: ${top.cause.next} ")
            if (second != null) append("Then consider ${second.cause.title.lowercase()} (${second.why.first()}). ")
            append(CANNOT)
        }
        return Verdict(cyls, ranked, setWhen, text)
    }

    private fun setWhen(e: Evidence): String? {
        if (e.freezeCoolantC == null && e.freezeRpm == null && e.freezeLoadPct == null) return null
        val parts = listOfNotNull(
            e.freezeCoolantC?.let { if (it < 50f) "with the engine cold" else "with the engine warm" },
            e.freezeRpm?.let { r -> if (r < 1000f) "at idle" else "at ${(r / 100).toInt() * 100} rpm" },
            e.freezeLoadPct?.let { l -> if (l >= 60f) "under heavy load" else if (l >= 30f) "under moderate load" else "under light load" },
        )
        return parts.joinToString(", ")
    }

    private fun pct(v: Float?) = v?.let { String.format(java.util.Locale.US, "%+.0f%%", it) } ?: "not reported"
}
