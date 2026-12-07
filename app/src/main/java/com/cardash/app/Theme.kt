package com.cardash.app

import androidx.compose.ui.graphics.Color

/**
 * The app's theme: its colours everywhere, whatever dashboard style (layout) is chosen.
 * Classic is the original cool grey; Green is warm near-black with cream text and dark green for what is chosen.
 */
object Theme {
    val NAMES = listOf("Classic", "Green")
    val green: Boolean get() = Prefs.look == 1

    val Bg = Color(0xFF191715)
    val Surf = Color(0xFF27231F)
    val Line = Color(0xFF3D3732)
    val Faint = Color(0xFF6B645A)
    val Sub = Color(0xFFB8AE9E)
    val Text = Color(0xFFF4EDE0)
    val Green = Color(0xFF1F4D3A)
    val Mint = Color(0xFF8FD9B0)
    val Warn = Color(0xFFF2B33D)
    val Bad = Color(0xFFF0705A)

    private val ramp = listOf(0f to 0x191715, 0.05f to 0x191715, 0.09f to 0x27231F, 0.16f to 0x3D3732, 0.30f to 0x6B645A, 0.55f to 0xB8AE9E, 0.85f to 0xF4EDE0, 1f to 0xF4EDE0)
    private val cache = java.util.concurrent.ConcurrentHashMap<Long, Color>()

    /** A Classic colour as the Green theme shows it. Greys and pale blues land on the warm scale by brightness, strong blues become green, and amber, red and green are kept. Transparency is kept. */
    fun warm(v: Long): Color = cache.getOrPut(v) { Color(warmArgb(v)) }

    fun warmArgb(v: Long): Long {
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
                val i = ramp.indexOfFirst { it.first >= lum }.coerceAtLeast(1)
                val (l0, c0) = ramp[i - 1]; val (l1, c1) = ramp[i]
                val t = if (l1 > l0) ((lum - l0) / (l1 - l0)).coerceIn(0f, 1f) else 0f
                fun mix(s: Int) = (((c0 shr s) and 0xFF) + (((c1 shr s) and 0xFF) - ((c0 shr s) and 0xFF)) * t).toInt()
                (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
            }
            blue -> if (lum < 0.3f) 0x1F4D3A else 0x8FD9B0
            else -> (r shl 16) or (g shl 8) or b
        }
        return (a shl 24) or rgb.toLong()
    }
}

/** A colour written for the Classic theme, shown as the chosen theme wants it. */
fun tc(v: Long): Color = if (Prefs.look == 0) Color(v) else Theme.warm(v)
fun tc(v: Int): Color = tc(v.toLong() and 0xFFFFFFFFL)
