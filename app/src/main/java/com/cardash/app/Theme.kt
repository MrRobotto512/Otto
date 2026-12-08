package com.cardash.app

import androidx.compose.ui.graphics.Color

/** One theme's colours, darkest ground to text, then what is chosen, the highlight, and the two warning colours. */
class Palette(val bg: Int, val surf: Int, val line: Int, val faint: Int, val sub: Int, val text: Int, val chosen: Int, val mid: Int, val light: Int, val warn: Int, val bad: Int) {
    val ramp = listOf(0f to bg, 0.05f to bg, 0.09f to surf, 0.16f to line, 0.30f to faint, 0.55f to sub, 0.85f to text, 1f to text)
}

/**
 * The app's theme: its colours everywhere, whatever dashboard style (layout) is chosen.
 * Classic is the original cool grey. Green is warm near-black with cream text, filled blocks and dark green for what is chosen.
 * Olive is a dark olive ground with thin outlines and lime for what is chosen.
 */
object Theme {
    val NAMES = listOf("Classic", "Green", "Olive")
    /** Any theme but Classic. */
    val alt: Boolean get() = Prefs.look != 0
    /** Panels are filled blocks with no outline. */
    val blocks: Boolean get() = Prefs.look == 1

    private val GREEN = Palette(0x191715, 0x27231F, 0x3D3732, 0x6B645A, 0xB8AE9E, 0xF4EDE0, 0x1F4D3A, 0x2E7D5B, 0x8FD9B0, 0xF2B33D, 0xF0705A)
    private val OLIVE = Palette(0x12150F, 0x1B1F16, 0x343A2B, 0x5E6550, 0xA9AE98, 0xF1F0E4, 0x2E3526, 0x7C8F2E, 0xCFE46A, 0xF2B33D, 0xF0705A)
    /** Classic's own cool greys, so the pages every theme shares can ask the theme for a colour. */
    private val CLASSIC = Palette(0x0B0D10, 0x171B20, 0x252A31, 0x6C7582, 0x8B94A1, 0xFFFFFF, 0x2A323C, 0x8B94A1, 0xD5DAE1, 0xFFB02E, 0xFF5A4D)
    private fun pal(look: Int) = when (look) { 0 -> CLASSIC; 2 -> OLIVE; else -> GREEN }
    private val p: Palette get() = pal(Prefs.look)
    private fun c(rgb: Int) = Color(0xFF000000 or rgb.toLong())

    val Bg: Color get() = c(p.bg)
    val Surf: Color get() = c(p.surf)
    val Line: Color get() = c(p.line)
    val Faint: Color get() = c(p.faint)
    val Sub: Color get() = c(p.sub)
    val Text: Color get() = c(p.text)
    /** Fill behind what is chosen. */
    val Green: Color get() = c(p.chosen)
    val Mid: Color get() = c(p.mid)
    /** Highlight: buttons, the chosen dock item, switches. */
    val Mint: Color get() = c(p.light)
    val Warn: Color get() = c(p.warn)
    val Bad: Color get() = c(p.bad)

    private val cache = java.util.concurrent.ConcurrentHashMap<Long, Color>()

    /** A Classic colour as the chosen theme shows it. */
    fun warm(v: Long): Color { val look = Prefs.look; return cache.getOrPut((look.toLong() shl 32) or v) { Color(warmArgb(v, look)) } }

    /** Greys and pale blues land on the theme's scale by brightness, strong blues become its chosen or highlight colour, and amber, red and green are kept. Transparency is kept. */
    fun warmArgb(v: Long, look: Int = 1): Long {
        val q = pal(look)
        val a = (v shr 24) and 0xFF
        val r = ((v shr 16) and 0xFF).toInt(); val g = ((v shr 8) and 0xFF).toInt(); val b = (v and 0xFF).toInt()
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        val sat = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
        val hue = when {
            mx == mn -> 0f
            mx == r -> (60f * (g - b) / (mx - mn) + 360f) % 360f
            mx == g -> 60f * (b - r) / (mx - mn) + 120f
            else -> 60f * (r - g) / (mx - mn) + 240f
        }
        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        val blue = hue in 185f..285f
        val rgb: Int = when {
            sat < 0.28f || (blue && sat < 0.5f) -> {
                val i = q.ramp.indexOfFirst { it.first >= lum }.coerceAtLeast(1)
                val (l0, c0) = q.ramp[i - 1]; val (l1, c1) = q.ramp[i]
                val t = if (l1 > l0) ((lum - l0) / (l1 - l0)).coerceIn(0f, 1f) else 0f
                fun mix(s: Int) = (((c0 shr s) and 0xFF) + (((c1 shr s) and 0xFF) - ((c0 shr s) and 0xFF)) * t).toInt()
                (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
            }
            blue -> if (lum < 0.3f) q.chosen else q.light
            else -> (r shl 16) or (g shl 8) or b
        }
        return (a shl 24) or rgb.toLong()
    }
}

/** A colour written for the Classic theme, shown as the chosen theme wants it. */
fun tc(v: Long): Color = if (Prefs.look == 0) Color(v) else Theme.warm(v)
fun tc(v: Int): Color = tc(v.toLong() and 0xFFFFFFFFL)
