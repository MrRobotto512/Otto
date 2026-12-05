package com.cardash.app

/**
 * The parts of the two climate tests on the Bus recorder page that do not need the adapter. Both tests are read-only:
 * the listen test sends nothing at all, and the vent door test reads the climate page the recorder already reads.
 * Checklist C12 and C13. Tested in PagesTest.kt.
 */
object ClimateTests {
    /**
     * Messages the listen test looks for. On related Nissans the climate computer reports its settings in 54A and 54B
     * and a head unit sends button presses in 540 and 541; 35D and 625 carry compressor and rear-defrost state.
     * Whether this vehicle uses them is what the test finds out.
     */
    val LISTEN_IDS = listOf(0x540, 0x541, 0x54A, 0x54B, 0x35D, 0x625)

    /** The message id at the start of one monitor line such as "54A 3C 3E 7F 80 48 48 00 5A", or null when it is not one. */
    fun frameId(line: String): Int? {
        val t = line.trim().split(' ').filter { it.isNotEmpty() }
        if (t.size < 2 || t[0].length != 3 || t.drop(1).any { it.length != 2 || it.toIntOrNull(16) == null }) return null
        return t[0].toIntOrNull(16)
    }

    /** What the listen test found, in one line. [others] is how many different messages of any kind were heard. */
    fun listenSummary(counts: Map<Int, Int>, others: Int): String {
        val found = LISTEN_IDS.filter { (counts[it] ?: 0) > 0 }
        fun hex(id: Int) = String.format("%03X", id)
        return when {
            found.isNotEmpty() -> "Climate listen: found " + found.joinToString(" ") { hex(it) } + (if (0x54A in found || 0x54B in found) " (settings are broadcast)" else "")
            others > 0 -> "Climate listen: none of the climate messages among $others kinds heard"
            else -> "Climate listen: the adapter heard nothing, so this proves nothing. Key on?"
        }
    }

    /** The air directions the vent door test asks for, in order. */
    val STEPS = AirMode.entries

    /** The reply bytes of the climate page (21 02), starting at its 0x61 service byte, from an adapter answer of one or several lines. */
    fun page(resp: String): IntArray? {
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        val hex = if (multi.isNotEmpty()) multi.joinToString("") { it.substring(2) } else lines.joinToString("")
        val at = hex.indexOf("6102")
        if (at < 0) return null
        val body = hex.substring(at)
        return try { IntArray(body.length / 2) { body.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { null }
    }

    /** Where the mode door and the defrost door report on that page. */
    const val MODE_BYTE = 13
    const val DEFROST_BYTE = 17

    fun volts(raw: Int) = raw * 5f / 255f

    /** The middle value of the later half of a step's readings, so the door has finished moving. Null with fewer than four readings. */
    fun settled(readings: List<Int>): Int? {
        if (readings.size < 4) return null
        val late = readings.drop(readings.size / 2).sorted()
        return late[late.size / 2]
    }

    /** One line for the end of the vent door test: the mode door's voltage at each direction asked for, "—" where it was not read. */
    fun doorSummary(byStep: List<List<Int>>): String =
        "mode door " + byStep.joinToString(" ") { s -> settled(s)?.let { String.format(java.util.Locale.US, "%.1f", volts(it)) } ?: "—" } + " V"
}
