package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the climate system reports. A null is a thing that was not read: nothing is filled in or guessed. */
class ClimateState(val driverC: Float?, val passengerC: Float?, val rearC: Float?, val fan: Int?, val mode: AirMode? = null)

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
