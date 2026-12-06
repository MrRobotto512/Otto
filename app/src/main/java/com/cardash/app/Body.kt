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
    /** Whether anything about doors and lamps can be read on this vehicle: by asking the body computer or by listening. */
    fun readable(car: Car) = supported(car) || Listen.frames(Packs.forCar(car)).isNotEmpty()

    /** What the body computer answered, and what was overheard; [data] is the two put together. Set from the adapter thread. */
    @Volatile var asked: BodyData? = null
    @Volatile var heard: Map<String, Boolean> = emptyMap()
    fun publish() { data = merge(asked, heard) }
    fun reset() { asked = null; heard = emptyMap(); data = null }

    /**
     * Adds overheard signals to what the body computer said. Where both report the same thing the body computer's
     * answer stands: it was asked a moment ago, the overheard one may be a few seconds old. With neither there is nothing.
     */
    fun merge(asked: BodyData?, heard: Map<String, Boolean>): BodyData? {
        if (heard.isEmpty()) return asked
        var d = asked ?: BodyData(driverDoorOpen = false, leftTurn = false, rightTurn = false, fanOn = false, acOn = false, lightV = 0f, known = emptySet())
        val fresh = heard.filterKeys { k -> d.known != null && k !in d.known!! && k !in d.learned }
        for ((k, v) in fresh) d = when (k) {
            "door.driver" -> d.copy(driverDoorOpen = v)
            "door.passenger" -> d.copy(passengerDoorOpen = v)
            "lamp.head" -> d.copy(headlightsOn = v)
            "lamp.high" -> d.copy(highBeamsOn = v)
            else -> d.copy(learned = d.learned + (k to v))
        }
        return d.copy(known = d.known?.plus(fresh.keys))
    }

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
