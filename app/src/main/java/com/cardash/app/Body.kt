package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the body computer reports. Only signals that have been matched to a recording are here. */
data class BodyData(
    val driverDoorOpen: Boolean,
    val passengerDoorOpen: Boolean = false,
    val headlightsOn: Boolean = false,
    val highBeamsOn: Boolean = false,
    val leftTurn: Boolean,
    val rightTurn: Boolean,
    val fanOn: Boolean,
    val acOn: Boolean,
    /** Ambient light sensor, volts. */
    val lightV: Float,
    /** Signals found with the bus recorder and checked by the owner: label to on/open. */
    val learned: Map<String, Boolean> = emptyMap(),
) {
    /** Everything known to be open right now. */
    val open: List<String> get() = (listOfNotNull("Driver door".takeIf { driverDoorOpen }, "Passenger door".takeIf { passengerDoorOpen }) + Can.OPENABLE.filter { learned[it] == true }).distinct()
    val lit: List<String> get() = (listOfNotNull("Headlights".takeIf { headlightsOn }, "High beams".takeIf { highBeamsOn }) + Can.LAMPS.filter { learned[it] == true }).distinct()
}

/**
 * Body control module of the 2009 Armada, read through the OBD port. The module is asked for its
 * live-data block (request 21 32 to id 745, reply on 765); nothing is ever written to it.
 * Bit positions were matched against a scan-tool recording made on the truck.
 */
object Body {
    /** null = not read (other vehicle, adapter off, or the module did not answer). */
    var data by mutableStateOf<BodyData?>(null)

    const val REQUEST_ID = "745"
    const val REPLY_ID = "765"
    const val SESSION = "10C0"
    const val LIVE = "2132"

    fun supported(car: Car) = car.id == "armada"

    /** Pulls the reply bytes, starting at the 0x61 service byte, out of an ELM327 answer (single or multi-line). */
    fun payload(resp: String): IntArray? {
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        val hex = if (multi.isNotEmpty()) multi.joinToString("") { it.substring(2) } else lines.joinToString("")
        val at = hex.indexOf("6132")
        if (at < 0) return null
        val body = hex.substring(at)
        val n = body.length / 2
        return try { IntArray(n) { body.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { null }
    }

    fun decode(b: IntArray): BodyData? {
        if (b.size < 45) return null
        return BodyData(
            driverDoorOpen = b[4] and 0x20 != 0,
            // from bus-recorder logs made on the truck, 2026-12-03
            passengerDoorOpen = b[4] and 0x10 != 0,
            headlightsOn = b[38] and 0x01 != 0,
            highBeamsOn = b[38] and 0x02 != 0,
            leftTurn = b[2] and 0x10 != 0,
            rightTurn = b[2] and 0x20 != 0,
            fanOn = b[44] and 0x40 != 0,
            acOn = b[44] and 0x20 != 0,
            lightV = b[35] * 5f / 255f,
            // from bus-recorder logs made on the truck, 2026-12-04: each worked several times inside its own marked window.
            // The door switches sit side by side in one byte: 0x20 driver, 0x10 passenger, 0x08 rear right, 0x04 rear left, 0x02 tailgate.
            learned = Can.learned(REQUEST_ID.toInt(16), b) + mapOf(
                "Rear left door" to (b[4] and 0x04 != 0), "Rear right door" to (b[4] and 0x08 != 0), "Tailgate" to (b[4] and 0x02 != 0),
                "Brake pedal" to (b[2] and 0x08 != 0), "Lock button" to (b[5] and 0x40 != 0), "Unlock button" to (b[5] and 0x20 != 0),
                // recorded again on 2026-12-04 with the switch held at each position: the parking-light bit is set with the
                // switch at parking lights and clear again once the headlights are on; the fog bit sits beside the lamp outputs
                "Parking lights" to (b[38] and 0x04 != 0), "Fog lights" to (b[39] and 0x80 != 0),
            ),
        )
    }
}
