package com.cardash.link

/** What the phone's home-screen widget says. [level] is -1 for nothing to judge, 0 fine, 1 have it checked, 2 urgent. */
class WidgetText(val title: String, val headline: String, val detail: String, val foot: String, val level: Int)

/**
 * The home-screen widget: the picked vehicle's summary in three lines. It only repeats what the app's Today tab
 * says, always with how old it is, and never says all is well about something Otto has not read.
 */
object WidgetRules {
    fun of(s: Snap?, snapAt: Long, now: Long, paired: Boolean, guest: Boolean): WidgetText = when {
        !paired -> WidgetText("Otto", "Not paired", "Open Otto Companion to pair with the tablet.", "", -1)
        guest -> WidgetText("Otto", "Guest", "The vehicle's details stay with its owner.", "", -1)
        s == null -> WidgetText("Otto", "No summary yet", "It arrives when this phone next links to Otto.", "", -1)
        else -> {
            val codes = s.codes
            val parts = listOfNotNull(
                s.fuelPct?.let { "Fuel ${Math.round(it)}%" } ?: "Fuel not read",
                // an estimate, so a whole number is all it is good for
                s.rangeKm?.let { "about " + if (s.imperial) "${Math.round(it * 0.621371)} mi" else "${Math.round(it)} km" },
                codes?.let { if (it == 0) "No codes" else "$it code" + if (it == 1) "" else "s" },
            )
            WidgetText(s.car, SnapRules.headline(s), parts.joinToString(" · "), "As of " + SnapRules.age(snapAt, now), maxOf(SnapRules.worst(s), if ((codes ?: 0) > 0) 1 else -1))
        }
    }
}
