package com.cardash.app

/**
 * What the driver can say to Otto about the warning he is showing. Only a whole short answer counts ("details",
 * "dismiss", "okay"), so an ordinary request that happens to contain one of the words is never taken for an answer.
 * Hiding the card clears nothing on the truck. Pure, so it is tested on the PC.
 */
object Alerts {
    const val DETAILS = 1
    const val DISMISS = 2

    private val details = Regex("(?:show (?:me )?(?:the )?details|details|more details|tell me more|show me|what does (?:that|it|this) mean|what is (?:that|it|this))")
    private val dismiss = Regex("(?:dismiss|close|hide)(?: it| that| this)?(?: warning)?|ok|okay|got it|thanks|thank you|i know")

    fun answer(said: String): Int? {
        val t = said.lowercase().trim().removePrefix("hey otto").removePrefix("otto").trim(' ', ',', '.', '!', '?')
        return when {
            details.matches(t) -> DETAILS
            dismiss.matches(t) -> DISMISS
            else -> null
        }
    }
}
