package com.cardash.app

import java.util.Locale

/**
 * One on-board monitor test result (OBD mode 06): what the engine computer itself measured the
 * last time a monitor ran, with the limits it judges against. [mid] is the monitor, [tid] the test.
 */
class M06(val mid: Int, val tid: Int, val uas: Int, val raw: Int, val rawMin: Int, val rawMax: Int) {
    private val scale get() = Mode06.scale(uas)
    private fun conv(r: Int): Float {
        val s = scale
        val v = if (s.signed && r > 32767) r - 65536 else r
        return v * s.factor + s.offset
    }
    val value get() = conv(raw)
    val min get() = conv(rawMin)
    val max get() = conv(rawMax)
    val unit get() = scale.unit
    /** Pass is judged on the raw counts, so it does not depend on the unit table being complete. */
    val pass: Boolean get() {
        if (!scale.signed) return raw in rawMin..rawMax
        val s = { r: Int -> if (r > 32767) r - 65536 else r }
        return s(raw) >= s(rawMin) && s(raw) <= s(rawMax)
    }
    val name get() = Mode06.midName(mid)
    val test get() = Mode06.tidName(mid, tid)
    /** Misfire monitors: cylinder number, or null. */
    val cylinder: Int? get() = if (mid in 0xA2..0xAD) mid - 0xA1 else null

    fun fmt(v: Float): String = when {
        unit == "count" || (scale.factor == 1f && scale.offset == 0f) -> String.format(Locale.US, "%.0f", v)
        kotlin.math.abs(v) >= 100f -> String.format(Locale.US, "%.0f", v)
        kotlin.math.abs(v) >= 10f -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
    }
    val valueText get() = fmt(value) + if (unit == "raw" || unit == "count") "" else " $unit"
    val limitText get() = when {
        rawMin == 0 && rawMax == 0xFFFF -> "no limit"
        rawMax == 0xFFFF -> "≥ ${fmt(min)}"
        rawMin == 0 -> "≤ ${fmt(max)}"
        else -> "${fmt(min)} – ${fmt(max)}"
    }
}

object Mode06 {
    class Scale(val factor: Float, val offset: Float, val unit: String, val signed: Boolean)

    /** SAE J1979 unit-and-scaling ids. Unknown ids are shown as raw counts. */
    fun scale(id: Int): Scale {
        val signed = id >= 0x80
        return when (id) {
            0x01, 0x81 -> Scale(1f, 0f, "raw", signed)
            0x02, 0x82 -> Scale(0.1f, 0f, "raw", signed)
            0x03, 0x83 -> Scale(0.01f, 0f, "raw", signed)
            0x04, 0x84 -> Scale(0.001f, 0f, "raw", signed)
            0x05, 0x85 -> Scale(0.0000305f, 0f, "raw", signed)
            0x06, 0x86 -> Scale(0.000305f, 0f, "raw", signed)
            0x07 -> Scale(0.25f, 0f, "rpm", false)
            0x08 -> Scale(0.01f, 0f, "km/h", false)
            0x09 -> Scale(1f, 0f, "km/h", false)
            0x0A, 0x8A -> Scale(0.000122f, 0f, "V", signed)
            0x0B, 0x8B -> Scale(0.001f, 0f, "V", signed)
            0x0C, 0x8C -> Scale(0.01f, 0f, "V", signed)
            0x0D, 0x8D -> Scale(0.00390625f, 0f, "mA", signed)
            0x0E, 0x8E -> Scale(0.001f, 0f, "A", signed)
            0x0F -> Scale(0.01f, 0f, "A", false)
            0x10, 0x90 -> Scale(1f, 0f, "ms", signed)
            0x11 -> Scale(100f, 0f, "ms", false)
            0x12 -> Scale(1f, 0f, "s", false)
            0x13 -> Scale(0.001f, 0f, "Ω", false)
            0x14 -> Scale(1f, 0f, "Ω", false)
            0x15 -> Scale(1f, 0f, "kΩ", false)
            0x16 -> Scale(0.1f, -40f, "°C", false)
            0x96 -> Scale(0.1f, 0f, "°C", true)
            0x17 -> Scale(0.01f, 0f, "kPa", false)
            0x18 -> Scale(0.0117f, 0f, "kPa", false)
            0x19 -> Scale(0.079f, 0f, "kPa", false)
            0x1A -> Scale(1f, 0f, "kPa", false)
            0x1B -> Scale(10f, 0f, "kPa", false)
            0x1C, 0x9C -> Scale(0.01f, 0f, "°", signed)
            0x1D, 0x9D -> Scale(0.5f, 0f, "°", signed)
            0x1E -> Scale(0.0000305f, 0f, "λ", false)
            0x1F -> Scale(0.05f, 0f, "A/F", false)
            0x20 -> Scale(0.0039062f, 0f, "ratio", false)
            0x21 -> Scale(0.001f, 0f, "Hz", false)
            0x22 -> Scale(1f, 0f, "Hz", false)
            0x24 -> Scale(1f, 0f, "count", false)
            0x25 -> Scale(1f, 0f, "km", false)
            0x26 -> Scale(0.1f, 0f, "mV/ms", false)
            0x27 -> Scale(0.01f, 0f, "g/s", false)
            0x28 -> Scale(1f, 0f, "g/s", false)
            0x29 -> Scale(0.25f, 0f, "Pa/s", false)
            0x2B -> Scale(1f, 0f, "count", false)
            0x2F, 0xAF -> Scale(0.01f, 0f, "%", signed)
            0x30 -> Scale(0.001526f, 0f, "%", false)
            0x31 -> Scale(0.001f, 0f, "L", false)
            0x33 -> Scale(0.00024414f, 0f, "λ", false)
            0x34 -> Scale(1f, 0f, "min", false)
            0x35 -> Scale(10f, 0f, "ms", false)
            0xFD -> Scale(0.001f, 0f, "kPa", true)
            0xFE -> Scale(0.25f, 0f, "Pa", true)
            else -> Scale(1f, 0f, "raw", signed)
        }
    }

    fun midName(mid: Int): String = when (mid) {
        0x01 -> "A/F sensor B1 S1"; 0x02 -> "O2 sensor B1 S2"; 0x03 -> "O2 sensor B1 S3"
        0x05 -> "A/F sensor B2 S1"; 0x06 -> "O2 sensor B2 S2"; 0x07 -> "O2 sensor B2 S3"
        0x21 -> "Catalyst B1"; 0x22 -> "Catalyst B2"
        0x31 -> "EGR B1"; 0x32 -> "EGR B2"
        0x35 -> "Valve timing B1"; 0x36 -> "Valve timing B2"
        0x39 -> "EVAP (cap off)"; 0x3A -> "EVAP 0.090\" leak"; 0x3B -> "EVAP 0.040\" leak"; 0x3C -> "EVAP 0.020\" leak"; 0x3D -> "EVAP purge flow"
        0x41 -> "A/F heater B1 S1"; 0x42 -> "O2 heater B1 S2"; 0x43 -> "O2 heater B1 S3"
        0x45 -> "A/F heater B2 S1"; 0x46 -> "O2 heater B2 S2"; 0x47 -> "O2 heater B2 S3"
        0x71 -> "Secondary air"; 0x81 -> "Fuel system B1"; 0x82 -> "Fuel system B2"
        0xA1 -> "Misfire, all cylinders"
        in 0xA2..0xAD -> "Misfire cyl ${mid - 0xA1}"
        else -> String.format(Locale.US, "Monitor \$%02X", mid)
    }

    fun tidName(mid: Int, tid: Int): String = when {
        mid in 0xA1..0xAD && tid == 0x0B -> "avg, last 10 drives"
        mid in 0xA1..0xAD && tid == 0x0C -> "this drive"
        tid == 0x01 -> "rich→lean threshold"; tid == 0x02 -> "lean→rich threshold"
        tid == 0x05 -> "rich→lean time"; tid == 0x06 -> "lean→rich time"
        tid == 0x07 -> "minimum voltage"; tid == 0x08 -> "maximum voltage"
        tid == 0x09 -> "time between switches"; tid == 0x0A -> "sensor period"
        else -> String.format(Locale.US, "test \$%02X", tid)
    }

    /** Monitor ids flagged in a "supported" answer (4 bitmask bytes for ids [base]+1 … [base]+32). */
    fun supported(base: Int, b: IntArray): List<Int> =
        (0 until 32).filter { b.size > it / 8 && b[it / 8] and (0x80 shr (it % 8)) != 0 }.map { base + it + 1 }.filter { it % 0x20 != 0 }

    /** Results in the stitched hex answer to "06 [mid]": repeated groups of mid, test id, unit id, value, min, max. */
    fun parse(hex: String, mid: Int): List<M06> {
        val at = hex.indexOf(String.format(Locale.US, "46%02X", mid)); if (at < 0) return emptyList()
        val s = hex.substring(at + 2)
        val b = try { IntArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) } } catch (e: NumberFormatException) { return emptyList() }
        val out = ArrayList<M06>()
        var p = 0
        while (p + 9 <= b.size && b[p] == mid) {
            out += M06(mid, b[p + 1], b[p + 2], b[p + 3] * 256 + b[p + 4], b[p + 5] * 256 + b[p + 6], b[p + 7] * 256 + b[p + 8])
            p += 9
        }
        return out
    }

    /** Simulated results for demo mode: a failing bank 1 converter and a miss on cylinder 3. */
    fun demo(faulty: Boolean): List<M06> = listOf(
        M06(0x01, 0x80, 0x0B, 1650, 1200, 0xFFFF), M06(0x02, 0x07, 0x0B, 110, 0, 300), M06(0x02, 0x08, 0x0B, 790, 600, 0xFFFF),
        M06(0x05, 0x80, 0x0B, 1710, 1200, 0xFFFF), M06(0x06, 0x07, 0x0B, 95, 0, 300), M06(0x06, 0x08, 0x0B, 810, 600, 0xFFFF),
        M06(0x21, 0x80, 0x03, if (faulty) 412 else 96, 0, 250), M06(0x22, 0x80, 0x03, 88, 0, 250),
        M06(0x3C, 0x80, 0xFE, 52, 0, 400), M06(0x3D, 0x80, 0x03, 180, 60, 0xFFFF),
        M06(0x41, 0x81, 0x14, 9, 2, 30), M06(0x42, 0x81, 0x14, 11, 2, 30), M06(0x45, 0x81, 0x14, 9, 2, 30), M06(0x46, 0x81, 0x14, 12, 2, 30),
        M06(0x81, 0x80, 0x2F, if (faulty) 2440 else 310, 0, 2500), M06(0x82, 0x80, 0x2F, 280, 0, 2500),
    ) + (1..8).flatMap { c -> listOf(M06(0xA1 + c, 0x0B, 0x24, if (c == 3 && faulty) 6 else 0, 0, 0xFFFF), M06(0xA1 + c, 0x0C, 0x24, if (c == 3 && faulty) 14 else 0, 0, 0xFFFF)) }
}
