package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the climate system reports. A null is a thing that was not read: nothing is filled in or guessed. */
class ClimateState(
    val driverC: Float?, val passengerC: Float?, val rearC: Float?, val fan: Int?, val mode: AirMode? = null,
    /** The fan is running, when that is known apart from its speed. */
    val fanOn: Boolean? = null,
    val ac: Boolean? = null, val auto: Boolean? = null, val dual: Boolean? = null, val off: Boolean? = null,
)

/** Where the front air is sent. [face], [feet] and [defrost] are the outlets that blow in that setting. */
enum class AirMode(val label: String, val face: Boolean, val feet: Boolean, val defrost: Boolean) {
    FACE("face vents", true, false, false),
    FACE_FEET("face vents and feet", true, true, false),
    FEET("feet", false, true, false),
    FEET_DEFROST("feet and windshield", false, true, true),
    DEFROST("windshield defrost", false, false, true),
}

/**
 * Three-zone climate: driver, passenger and rear, on both trucks. The QX56 has digital rear controls; the Armada's
 * rear control is a plain knob, which may never report a figure.
 *
 * Neither truck's climate settings are decoded yet, so nothing sets [read] and the card says so. The Armada's one
 * recorded page (2102) turned out to be sensor and flap feedback; the read test here looks for the others (checklist C11). Demo mode shows made-up settings so the card can be seen.
 */
object Climate {
    var read by mutableStateOf<ClimateState?>(null)

    /** True while the Climate page is open, so the settings are listened for more often. */
    @Volatile var watching = false
    /** Set when the engine readings stopped answering after a listen: no more listening until the app restarts. */
    @Volatile var liveBroken = false
    private var missed = 0

    /** Lines heard in one short listen. Old settings are dropped after three listens in a row with nothing heard. */
    fun heard(lines: List<String>) {
        val s = ClimateBus.decode(ClimateBus.last(lines, 0x54A), ClimateBus.last(lines, 0x54B))
        if (s != null) { missed = 0; read = s } else if (++missed >= 3) read = null
    }

    /** Progress of the read test that looks for the page of the climate module holding the settings. */
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun probe() { if (Obd.live && Obd.status != ObdStatus.DEMO && !busy) { busy = true; status = "Climate read…"; Obd.requestClimateSweep() } }
    fun done(text: String) { status = text; busy = false }

    /** Progress and result of the listen test and the vent door test (checklist C12, C13). */
    var testNote by mutableStateOf<String?>(null)
    /** True while the vent door test is asking for an air direction, so the page can make the request stand out. */
    var asking by mutableStateOf(false)
    private fun free() = Obd.live && Obd.status != ObdStatus.DEMO && !busy
    fun listen() { if (free()) { busy = true; testNote = "Climate listen: starting…"; Obd.requestClimateListen() } }
    fun vents() { if (free()) { busy = true; testNote = "Vent door test: starting…"; Obd.requestVentDoors() } }
    fun testDone(text: String) { testNote = text; asking = false; busy = false }

    private val DEMO = ClimateState(22.2f, 21.1f, 21.1f, 3)

    fun shown(): ClimateState? = if (Obd.status == ObdStatus.DEMO) DEMO else read

    /** How the rear zone is set on this truck. */
    fun rearNote(carId: String): String? = when (carId) { "armada" -> "Knob"; "qx56", "qx80" -> "Digital controls"; else -> null }
}

/**
 * The climate computer's own broadcast on the Armada, messages 54A and 54B, found by the listen test on 2026-12-05
 * (checklist C12; docs/CHECKS.md 5d). Only values seen on the truck are decoded; anything else is left null.
 * Tested in PagesTest.kt.
 */
object ClimateBus {
    /** The data bytes of the last line for [id] among monitor lines such as "54B 5A 04 04 E4 00 00 00 00". */
    fun last(lines: List<String>, id: Int): IntArray? {
        for (l in lines.asReversed()) {
            if (ClimateTests.frameId(l) != id) continue
            val t = l.trim().split(' ').filter { it.isNotEmpty() }.drop(1)
            if (t.size == 8) return IntArray(8) { t[it].toInt(16) }
        }
        return null
    }

    private fun setC(f: Int): Float? = if (f in 60..90) (f - 32) / 1.8f else null

    /** [a] is 54A, [b] is 54B. Null when neither was heard. */
    fun decode(a: IntArray?, b: IntArray?): ClimateState? {
        if (a == null && b == null) return null
        val inF = a != null && a.size >= 6 && a[3] == 0x80
        val off = b?.let { it[0] and 0x80 != 0 }
        val mode = b?.let {
            when (it[1] and 0x7F) { 0x04 -> AirMode.FACE; 0x08 -> AirMode.FACE_FEET; 0x0C -> AirMode.FEET; 0x10 -> AirMode.FEET_DEFROST; 0x34 -> AirMode.DEFROST; else -> null }
        }
        val on = off == false
        return ClimateState(
            driverC = if (inF) setC(a!![4]) else null, passengerC = if (inF) setC(a!![5]) else null, rearC = null,
            fan = null, // the raw value moves with the fan but its scale is not confirmed on this truck
            mode = if (on) mode else null,
            fanOn = b?.let { on && it[2] > 0 },
            ac = if (on) when (b!![0] and 0x18) { 0x18 -> true; 0x00 -> false; else -> null } else null,
            auto = if (on && mode != null) b!![1] and 0x80 != 0 else null,
            dual = if (on) when (b!![3] and 0xC0) { 0xC0 -> true; 0x00 -> false; else -> null } else null,
            off = off,
        )
    }
}
