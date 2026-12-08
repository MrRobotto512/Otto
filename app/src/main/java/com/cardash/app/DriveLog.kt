package com.cardash.app

import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * The full record of a drive: every reading the engine computer gave, once a second, in a plain text table.
 *
 * The health check only keeps one summary figure per drive, which is not enough to try a new rule against past
 * driving. These files are. Each one can be read back into the same VehicleData the checks run on (see [parse]),
 * so a recorded drive can be replayed through them on a computer.
 *
 * Nothing about where the vehicle was is written: no position, no street, no vehicle number.
 * This file uses nothing from Android, so it can be used in tests on a computer.
 */
object DriveLog {
    const val VERSION = 3
    /** Column order. Adding a column goes at the end, with a new VERSION. */
    val COLUMNS = listOf(
        "ms", "rpm", "speedKmh", "coolantC", "voltage", "throttlePct", "loadPct", "fuelPct", "mafGs", "mapKpa", "baroKpa",
        "intakeC", "ambientC", "oilC", "stft1", "ltft1", "stft2", "ltft2", "o2b1s2", "o2b2s2", "runtimeS", "purgePct", "mil", "dtcCount",
        // the transmission computer's own figures, only while direct readings are on
        "tcmSlipRpm", "tcmRatio", "tcmLockAmps", "tcmFluidC",
        // version 2: battery voltage as the engine computer measures it, beside the adapter's own reading in "voltage"
        "ecuVolts",
        // version 3: what the climate system reports, where the vehicle gives it; saved from what is already read, nothing more is asked
        "cabinC", "outsideC", "sunDriverW", "sunPassengerW", "setDriverC", "setPassengerC", "setRearC", "fan",
    )
    private const val GAP_MS = 180_000L       // this long without a reading ends the file
    private const val MIN_LINES = 120         // shorter than two minutes is not worth keeping
    private const val CAP_BYTES = 300L * 1024 * 1024
    private const val DEMO_KEPT = 2

    private var dir: File? = null
    private var out: BufferedWriter? = null
    private var file: File? = null
    private var car = ""
    private var startMs = 0L
    private var lastMs = 0L
    private var flushedMs = 0L
    private var lines = 0

    @Synchronized
    fun init(d: File) {
        if (dir != null) return
        d.mkdirs(); dir = d
        // a file left open when the tablet lost power is complete up to its last flush; nothing to repair
    }

    /** One set of readings. Called for every poll; at most one line a second is written. */
    @Synchronized
    fun write(carId: String, d: VehicleData, tcm: FloatArray? = null, nowMs: Long = System.currentTimeMillis(), climate: FloatArray? = null) {
        val root = dir ?: return
        if (out != null && (carId != car || nowMs - lastMs > GAP_MS || nowMs < lastMs)) close()
        if (out == null) {
            car = carId; startMs = nowMs; lines = 0; flushedMs = nowMs; lastMs = 0
            val name = "$carId-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))}.csv"
            file = File(root, name)
            out = runCatching { file!!.bufferedWriter() }.getOrNull() ?: return
            line("# cardash drive v=$VERSION car=$carId start=$nowMs")
            line(COLUMNS.joinToString(","))
        } else if (nowMs - lastMs < 900) return
        lastMs = nowMs
        line(row(nowMs - startMs, d, tcm, climate))
        lines++
        if (nowMs - flushedMs > 15_000) { flushedMs = nowMs; runCatching { out?.flush() } }
    }

    /** A note in the file at the moment something happened (a warning, a flare), so it can be found again in the readings. */
    @Synchronized
    fun mark(text: String, nowMs: Long = System.currentTimeMillis()) {
        if (out == null) return
        line("#E ${nowMs - startMs} ${text.replace('\n', ' ')}")
    }

    @Synchronized
    fun close() {
        val f = file
        runCatching { out?.close() }
        out = null; file = null
        if (f != null && lines < MIN_LINES) f.delete()
        trim()
    }

    private fun line(s: String) { runCatching { out?.write(s); out?.newLine() } }

    private fun n(x: Float?, digits: Int = 1): String = when {
        x == null || x.isNaN() -> ""
        digits == 0 -> Math.round(x).toString()
        else -> String.format(Locale.US, "%.${digits}f", x)
    }

    fun row(ms: Long, d: VehicleData, tcm: FloatArray?, climate: FloatArray? = null): String = (listOf(
        ms.toString(), n(d.rpm, 0), n(d.speedKmh), n(d.coolantC), n(d.voltage, 2), n(d.throttlePct), n(d.loadPct), n(d.fuelPct), n(d.mafGs, 2), n(d.mapKpa), n(d.baroKpa),
        n(d.intakeC), n(d.ambientC), n(d.oilC), n(d.stft1), n(d.ltft1), n(d.stft2), n(d.ltft2), n(d.o2b1s2, 3), n(d.o2b2s2, 3), n(d.runtimeS, 0), n(d.purgePct), if (d.milOn) "1" else "0", d.dtcCount.toString(),
        n(tcm?.getOrNull(0), 0), n(tcm?.getOrNull(1), 3), n(tcm?.getOrNull(2), 3), n(tcm?.getOrNull(3)),
        n(d.ecuVolts, 2),
    ) + List(8) { i -> n(climate?.getOrNull(i), if (i == 7) 0 else 1) }).joinToString(",")

    /** One line of a file back into readings: milliseconds since the start of the file and the data. Null for notes and headers. */
    fun parse(line: String): Pair<Long, VehicleData>? {
        if (line.isEmpty() || line[0] == '#' || line[0] == 'm') return null
        val c = line.split(',')
        if (c.size < 24) return null
        fun f(i: Int) = c[i].toFloatOrNull()
        val ms = c[0].toLongOrNull() ?: return null
        return ms to VehicleData(
            rpm = f(1), speedKmh = f(2), coolantC = f(3), voltage = f(4), throttlePct = f(5), loadPct = f(6), fuelPct = f(7), mafGs = f(8), mapKpa = f(9), baroKpa = f(10),
            intakeC = f(11), ambientC = f(12), oilC = f(13), stft1 = f(14), ltft1 = f(15), stft2 = f(16), ltft2 = f(17), o2b1s2 = f(18), o2b2s2 = f(19), runtimeS = f(20), purgePct = f(21),
            milOn = c[22] == "1", dtcCount = c[23].toIntOrNull() ?: 0, ecuVolts = c.getOrNull(28)?.toFloatOrNull(),
        )
    }

    /** Oldest real drives go first once the folder is over its size limit; only the newest made-up drives are kept. */
    private fun trim() {
        val all = dir?.listFiles { f -> f.name.endsWith(".csv") }?.sortedBy { it.lastModified() } ?: return
        all.filter { it.name.startsWith("demo-") }.dropLast(DEMO_KEPT).forEach { it.delete() }
        val real = all.filter { !it.name.startsWith("demo-") && it.exists() }
        var total = real.sumOf { it.length() }
        for (f in real) { if (total <= CAP_BYTES) break; total -= f.length(); f.delete() }
    }

    /** The recorded drive files for a vehicle that were written to since [sinceMs], oldest first. */
    fun files(carId: String, sinceMs: Long): List<File> =
        dir?.listFiles { f -> f.name.startsWith("$carId-") && f.name.endsWith(".csv") && f.lastModified() >= sinceMs }?.sortedBy { it.name } ?: emptyList()

    /** Recorded drives for a vehicle (not the made-up ones): how many and how many bytes. */
    fun stored(carId: String): Pair<Int, Long> {
        val fs = dir?.listFiles { f -> f.name.startsWith("$carId-") && f.name.endsWith(".csv") } ?: return 0 to 0L
        return fs.size to fs.sumOf { it.length() }
    }
}
