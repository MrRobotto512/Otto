package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the climate system reports. A null is a thing that was not read: nothing is filled in or guessed. */
class ClimateState(val driverC: Float?, val passengerC: Float?, val rearC: Float?, val fan: Int?)

/**
 * Three-zone climate: driver, passenger and rear, on both trucks. The QX56 has digital rear controls; the Armada's
 * rear control is a plain knob, which may never report a figure.
 *
 * Neither truck's climate data is decoded yet (truck checklist C8 and E5), so nothing sets [read] and the card says
 * so. Demo mode shows made-up settings so the card can be seen.
 */
object Climate {
    var read by mutableStateOf<ClimateState?>(null)

    private val DEMO = ClimateState(22.2f, 21.1f, 21.1f, 3)

    fun shown(): ClimateState? = if (Obd.status == ObdStatus.DEMO) DEMO else read

    /** How the rear zone is set on this truck. */
    fun rearNote(carId: String): String? = when (carId) { "armada" -> "Knob"; "qx56" -> "Digital controls"; else -> null }
}
