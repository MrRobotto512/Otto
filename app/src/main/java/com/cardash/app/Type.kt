package com.cardash.app

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * The typeface each theme is drawn in. Classic keeps the tablet's own; Green is set in Bricolage Grotesque and
 * Olive in Barlow, with Barlow Condensed for its large figures. The files are in res/font, their licences in docs/fonts.
 */
object Type {
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private val bricolage by lazy {
        // one file holds every weight up to 800; the heavier steps are there for a tablet set to bold text, which asks for each weight 300 heavier
        FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map {
            Font(R.font.bricolage, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
        })
    }
    private val barlow by lazy {
        FontFamily(
            Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium),
            Font(R.font.barlow_semibold, FontWeight.SemiBold), Font(R.font.barlow_bold, FontWeight.Bold),
            Font(R.font.barlow_extrabold, FontWeight.ExtraBold), Font(R.font.barlow_black, FontWeight.Black),
        )
    }
    private val condensed by lazy {
        FontFamily(
            Font(R.font.barlow_condensed_medium, FontWeight.Medium), Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
            Font(R.font.barlow_condensed_bold, FontWeight.Bold), Font(R.font.barlow_condensed_extrabold, FontWeight.ExtraBold),
        )
    }

    /** The theme's typeface, or null to leave the tablet's own. */
    val family: FontFamily? get() = when (Prefs.look) { 1 -> bricolage; 2 -> barlow; else -> null }

    /** The face for large figures where the theme has a separate one; null takes the theme's typeface. */
    val numerals: FontFamily? get() = if (Prefs.look == 2) condensed else null

    /** Material's type scale in the theme's typeface, so every text that names no face of its own is set in it. */
    fun typography(): Typography {
        val t = Typography()
        val f = family ?: return t
        return Typography(
            displayLarge = t.displayLarge.copy(fontFamily = f), displayMedium = t.displayMedium.copy(fontFamily = f), displaySmall = t.displaySmall.copy(fontFamily = f),
            headlineLarge = t.headlineLarge.copy(fontFamily = f), headlineMedium = t.headlineMedium.copy(fontFamily = f), headlineSmall = t.headlineSmall.copy(fontFamily = f),
            titleLarge = t.titleLarge.copy(fontFamily = f), titleMedium = t.titleMedium.copy(fontFamily = f), titleSmall = t.titleSmall.copy(fontFamily = f),
            bodyLarge = t.bodyLarge.copy(fontFamily = f), bodyMedium = t.bodyMedium.copy(fontFamily = f), bodySmall = t.bodySmall.copy(fontFamily = f),
            labelLarge = t.labelLarge.copy(fontFamily = f), labelMedium = t.labelMedium.copy(fontFamily = f), labelSmall = t.labelSmall.copy(fontFamily = f),
        )
    }
}
