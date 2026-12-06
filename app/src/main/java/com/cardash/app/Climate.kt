package com.cardash.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the climate system reports. A null is a thing that was not read: nothing is filled in or guessed. */
class ClimateState(
    val driverC: Float?, val passengerC: Float?, val rearC: Float?, val fan: Int?, val mode: AirMode? = null,
    /** The fan is running, when that is known apart from its speed. */
    val fanOn: Boolean? = null,
    val ac: Boolean? = null, val auto: Boolean? = null, val dual: Boolean? = null, val off: Boolean? = null, val recirc: Boolean? = null,
)

/** One pop-up: what changed, the rest of the settings in a line, and a number that is new for every change. */
class ClimatePop(val what: List<String>, val rest: String, val seq: Int)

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
        if (s != null) {
            missed = 0
            val what = ClimateBus.changes(read, s) { Fmt.temp(it) + "°" }
            read = s
            if (what.isNotEmpty()) { hotUntil = android.os.SystemClock.elapsedRealtime() + 15_000; pop = ClimatePop(what, ClimateBus.summary(s) { Fmt.temp(it) + "°" }, ++popSeq) }
        } else if (++missed >= 3) read = null
    }

    /** The rear window defrost, from its own message (35D). Null when not heard. */
    var rearDefrost by mutableStateOf<Boolean?>(null)
    private var rearMissed = 0
    fun heardRear(lines: List<String>) {
        val now = ClimateBus.rearDefrost(ClimateBus.last(lines, 0x35D))
        if (now == null) { if (++rearMissed >= 3) rearDefrost = null; return }
        rearMissed = 0
        val was = rearDefrost; rearDefrost = now
        if (was != null && was != now) { hotUntil = android.os.SystemClock.elapsedRealtime() + 15_000; pop = ClimatePop(listOf(if (now) "Rear defrost on" else "Rear defrost off"), read?.let { ClimateBus.summary(it) { c -> Fmt.temp(c) + "°" } } ?: "", ++popSeq) }
    }

    /**
     * The climate module's own sensors, where the vehicle's pack reads them (the 2012 QX56): Celsius by "temp.cabin" and
     * "temp.outside", sunlight in W/m2 by "sun.driver" and "sun.passenger". Null when not read.
     */
    var sensors by mutableStateOf<Map<String, Float>?>(null)
    /** The page of the climate module that holds [sensors] on this vehicle, or null when its pack has none that are confirmed. */
    fun sensorPage(car: Car): Pair<PackModule, PackPage>? {
        val m = Packs.forCar(car)?.module("Climate") ?: return null
        val p = m.pages.firstOrNull { pg -> pg.signals.any { it.confirmed && !it.isBit } } ?: return null
        return m to p
    }
    /** The sensors in an adapter answer to [page], or null when the answer is not a whole one. */
    fun sensorsIn(resp: String, page: PackPage): Map<String, Float>? = Body.payload(resp, page.answer)?.let { PackRules.numbers(page, it) }?.takeIf { it.isNotEmpty() }

    /** Where the rear temperature dial is set, 0 = full cold to 1 = full hot, from the climate module's page. Null when not read. */
    var rearDial by mutableStateOf<Float?>(null)

    /** What just changed on the vehicle's own controls, for the pop-up shown away from the Climate page. Null when nothing is showing. */
    var pop by mutableStateOf<ClimatePop?>(null)
    private var popSeq = 0
    @Volatile private var hotUntil = 0L
    /** Listen often while the page is open or a control was just touched. */
    val eager get() = watching || android.os.SystemClock.elapsedRealtime() < hotUntil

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

    /** [d] is message 35D. On when both of its rear-defrost bits are set, off when both are clear. */
    fun rearDefrost(d: IntArray?): Boolean? = d?.let { when (it[0] and 0x06) { 0x06 -> true; 0x00 -> false; else -> null } }

    /** [page] is the climate module's reply to 21 02, from its 0x61 byte. The rear temperature dial is byte 11: 00 full cold, FF full hot. */
    fun rearDial(page: IntArray?): Float? = page?.takeIf { it.size > 11 && it[0] == 0x61 && it[1] == 0x02 }?.let { it[11] / 255f }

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
            // stepping the fan from lowest to highest gave 02 04 06 08 0A 0C 0E for the dash's 1 to 7 bars; the odd
            // values the automatic setting uses fall between two bars and are shown as the higher one
            fan = b?.let { if (on && it[2] in 1..0x0E) (it[2] + 1) / 2 else if (it[2] == 0 || !on) 0 else null },
            mode = if (on) mode else null,
            fanOn = b?.let { on && it[2] > 0 },
            ac = if (on) when (b!![0] and 0x18) { 0x18 -> true; 0x00 -> false; else -> null } else null,
            auto = if (on && mode != null) b!![1] and 0x80 != 0 else null,
            dual = if (on) when (b!![3] and 0xC0) { 0xC0 -> true; 0x00 -> false; else -> null } else null,
            // 24 is what the truck reported in windshield defrost, which always takes outside air; the button switched it to 12
            recirc = if (on) when (b!![3] and 0x3F) { 0x12 -> true; 0x24 -> false; else -> null } else null,
            off = off,
        )
    }

    /**
     * What a person changed between two readings, in words, for the pop-up. Only a value that was read both times and
     * differs counts, so the first reading says nothing. While Auto is on, the fan, the air direction and the A/C
     * move by themselves and are not reported.
     */
    fun changes(old: ClimateState?, new: ClimateState, temp: (Float) -> String): List<String> {
        if (old == null) return emptyList()
        if (old.off != null && new.off != null && old.off != new.off) return listOf(if (new.off) "Climate off" else "Climate on")
        if (new.off == true) return emptyList()
        val out = ArrayList<String>()
        fun <T> diff(a: T?, b: T?, say: (T) -> String) { if (a != null && b != null && a != b) out += say(b) }
        diff(old.driverC, new.driverC) { "Driver " + temp(it) }
        diff(old.passengerC, new.passengerC) { "Passenger " + temp(it) }
        diff(old.auto, new.auto) { if (it) "Auto on" else "Auto off" }
        if (new.auto != true) {
            diff(old.fan, new.fan) { "Fan $it" }
            diff(old.mode, new.mode) { "Air to ${it.label}" }
            diff(old.ac, new.ac) { if (it) "A/C on" else "A/C off" }
        }
        diff(old.dual, new.dual) { if (it) "Dual on" else "Dual off" }
        diff(old.recirc, new.recirc) { if (it) "Recirculate on" else "Recirculate off" }
        return out
    }

    /** The settings in one line, leaving out anything not read. */
    fun summary(s: ClimateState, temp: (Float) -> String): String = if (s.off == true) "Climate is off" else listOfNotNull(
        s.driverC?.let { "Driver " + temp(it) }, s.passengerC?.let { "Passenger " + temp(it) },
        if (s.auto == true) "Auto" else s.fan?.let { "Fan $it" }, s.mode?.label, s.ac?.let { if (it) "A/C on" else "A/C off" },
    ).joinToString("  ·  ")
}
