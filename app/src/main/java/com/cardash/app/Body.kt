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
    /** Which of the named signals this vehicle's pack actually reads. One that is not read is never worded as "off" or "closed". Null = all of them. */
    val known: Set<String>? = null,
) {
    private fun has(key: String) = known == null || key in known
    /** The fan and A/C request, or null where the pack does not read them. */
    val fan: Boolean? get() = fanOn.takeIf { has("fan") }
    val ac: Boolean? get() = acOn.takeIf { has("ac") }
    val signalsKnown get() = has("turn.left") && has("turn.right")
    val frontDoorsKnown get() = has("door.driver") && has("door.passenger")
    /** Everything known to be open right now. */
    val open: List<String> get() = (listOfNotNull("Driver door".takeIf { driverDoorOpen }, "Passenger door".takeIf { passengerDoorOpen }) + Can.OPENABLE.filter { learned[it] == true }).distinct()
    val lit: List<String> get() = (listOfNotNull("Headlights".takeIf { headlightsOn }, "High beams".takeIf { highBeamsOn }) + Can.LAMPS.filter { learned[it] == true }).distinct()
}

/**
 * The body computer, read through the OBD port where the vehicle's pack (Pack.kt) says how: which module, which
 * page of live data, and which bit is which door or lamp. The module is only ever asked to read.
 */
object Body {
    /** null = not read (no pack for this vehicle, adapter off, or the module did not answer). */
    var data by mutableStateOf<BodyData?>(null)

    private fun module(car: Car = Cars.current) = Packs.forCar(car)?.module("Body")
    val REQUEST_ID: String get() = module()?.request ?: "000"
    val REPLY_ID: String get() = module()?.reply ?: "000"
    val SESSION: String get() = module()?.session ?: ""
    val LIVE: String get() = module()?.pages?.firstOrNull()?.read ?: ""

    fun supported(car: Car) = module(car)?.pages?.isNotEmpty() == true

    /** Pulls the reply bytes, starting at the service byte of a good answer, out of an ELM327 answer (single or multi-line). */
    fun payload(resp: String, answer: String = module()?.pages?.firstOrNull()?.answer ?: ""): IntArray? {
        if (answer.isEmpty()) return null
        val lines = resp.split('\r', '\n').map { it.replace(" ", "") }.filter { it.isNotEmpty() }
        val multi = lines.filter { it.length > 2 && it[1] == ':' }
        val hex = if (multi.isNotEmpty()) multi.joinToString("") { it.substring(2) } else lines.joinToString("")
        val at = hex.indexOf(answer)
        if (at < 0) return null
        val body = hex.substring(at)
        val n = body.length / 2
        return try { IntArray(n) { body.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { null }
    }

    /** Signals with a place of their own in [BodyData]; every other confirmed signal is reported under its label. */
    private val KEYS = setOf("door.driver", "door.passenger", "lamp.head", "lamp.high", "turn.left", "turn.right", "fan", "ac", "light.sensor")

    fun decode(b: IntArray, pack: Pack? = Packs.forCar(Cars.current)): BodyData? {
        val mod = pack?.module("Body") ?: return null
        val page = mod.pages.firstOrNull() ?: return null
        val on = PackRules.bits(page, b) ?: return null
        val num = PackRules.numbers(page, b) ?: return null
        return BodyData(
            driverDoorOpen = on["door.driver"] == true,
            passengerDoorOpen = on["door.passenger"] == true,
            headlightsOn = on["lamp.head"] == true,
            highBeamsOn = on["lamp.high"] == true,
            leftTurn = on["turn.left"] == true,
            rightTurn = on["turn.right"] == true,
            fanOn = on["fan"] == true,
            acOn = on["ac"] == true,
            lightV = num["light.sensor"] ?: 0f,
            // signals the owner found with the bus recorder, then the pack's own, which win where both name the same thing
            learned = Can.learned(mod.request.toInt(16), b) + on.filterKeys { it !in KEYS },
            known = on.keys + num.keys,
        )
    }
}
