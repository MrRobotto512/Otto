package com.cardash.app

/**
 * The results of Otto's actions are written for the online brain to read: labels in capitals so it cannot mix up a
 * distance and a time, and notes to it in brackets. When that brain is out of reach the built-in one hands the same
 * text straight to the driver, so everything shown or spoken goes through [plain] first. It only removes and
 * rewords the scaffolding; no figure is changed.
 */
object OttoSay {
    private val NOTE = Regex("\\s*\\((?:When telling the driver|Note to the assistant|For the assistant)[^)]*\\)")
    private val TRIP = Regex("DISTANCE = ([^.]*(?:\\.\\d[^.]*)?)\\. DRIVING TIME = ([^.]*)\\.")
    private val LABEL = Regex("\\b([A-Z]{2,}(?: [A-Z]{2,})*)(?: =|:)")
    private val SHOUT = Regex("\\b(LAST SEVEN DAYS|WARNING|WARNINGS)\\b")

    fun plain(s: String): String {
        var t = NOTE.replace(s, "")
        t = TRIP.replace(t) { "It is ${it.groupValues[1]}, about ${it.groupValues[2]}." }
        t = t.replace(" Tell the driver.", "")
        // "ENGINE TIME = 3 hours" reads as "engine time 3 hours"; "WARNINGS: x" as "Warnings: x"
        t = LABEL.replace(t) { m -> m.groupValues[1].lowercase() + if (m.value.endsWith(":")) ":" else "" }
        t = SHOUT.replace(t) { it.value.lowercase() }
        // a sentence that now starts with a lower-case word gets its capital back
        t = Regex("(^|[.!?] )([a-z])").replace(t) { it.groupValues[1] + it.groupValues[2].uppercase() }
        return t.replace(Regex(" {2,}"), " ").trim()
    }
}
