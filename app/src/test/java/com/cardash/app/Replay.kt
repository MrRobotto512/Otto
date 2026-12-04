package com.cardash.app

import java.io.File

/**
 * Runs drives through the real health checks on a computer, at the times in the drive.
 *
 * A drive is a list of readings one second apart. It can be made up (see [drive]) or read from a file the tablet
 * recorded (see [file]). Everything the checks would have shown the driver is collected in [raised].
 */
class Replay {
    private var upMs = 1_000_000L
    private var wallMs = 1_800_000_000_000L
    /** Every warning raised, in order: "level title". */
    val raised = ArrayList<String>()
    /** Everything that would have been said aloud. */
    val spoken = ArrayList<String>()

    init {
        Clock.up = { upMs }
        Clock.wall = { wallMs }
        Health.wipe()
        Health.onRaise = { raised += "${it.level} ${it.title}" }
        Health.speak = { spoken += it }
    }

    /** One key-on to key-off. Returns what was raised during this drive only. */
    /** [trans] off leaves the transmission checks out: they need readings about half a second apart, as the tablet sees them live. */
    fun run(samples: List<VehicleData>, times: List<Long>? = null, trans: Boolean = true): List<String> {
        val before = raised.size
        Health.linkUp()
        for ((i, d) in samples.withIndex()) {
            // a recorded drive is replayed at its own times: the tablet does not manage a reading every second
            val step = if (times == null || i == 0) 1000L else (times[i] - times[i - 1]).coerceIn(1L, 600_000L)
            upMs += step; wallMs += step
            Health.feed(d)
            if (trans) Trans.watch(d)
        }
        Health.finish()
        // parked overnight
        upMs += 12 * 3_600_000L; wallMs += 12 * 3_600_000L
        return raised.subList(before, raised.size).toList()
    }

    fun findings(): List<String> = Health.findings(Health.shown()).map { "${it.level} ${it.title}" }

    companion object {
        /**
         * A made-up drive, parked with the engine running so the transmission checks stay out of it.
         * The engine warms from [startC] to [warmC] over eight minutes. [volts] and [coolant] take the second of the drive.
         */
        fun drive(
            minutes: Int,
            startC: Float = 20f, warmC: Float = 90f,
            volts: (Int) -> Float = { healthyVolts(it) },
            coolant: ((Int) -> Float)? = null,
            mil: (Int) -> Boolean = { false },
            ltft1: Float = 2f, ltft2: Float = 1f,
        ): List<VehicleData> = List(minutes * 60) { s ->
            val c = coolant?.invoke(s) ?: (startC + (warmC - startC) * (s / 480f).coerceAtMost(1f))
            VehicleData(
                speedKmh = 0f, rpm = 700f, coolantC = c, voltage = volts(s), throttlePct = 12f, loadPct = 20f, fuelPct = 60f,
                ltft1 = ltft1, ltft2 = ltft2, stft1 = 0f, stft2 = 0f, runtimeS = s.toFloat(), milOn = mil(s), dtcCount = if (mil(s)) 1 else 0,
            )
        }

        /** What a Nissan with charging control does: full voltage for a few minutes after the start, then lowered on purpose. */
        fun healthyVolts(s: Int): Float = if (s < 240) 14.2f else 13.1f

        /** A drive the tablet recorded. */
        fun file(f: File): List<VehicleData> = f.readLines().mapNotNull { DriveLog.parse(it)?.second }

        /** The same drive with the time of each reading, in milliseconds. */
        fun timed(f: File): List<Pair<Long, VehicleData>> = f.readLines().mapNotNull { DriveLog.parse(it) }
    }
}
