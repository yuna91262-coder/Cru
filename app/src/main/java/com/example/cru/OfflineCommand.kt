package com.example.cru

import java.util.Locale

sealed interface OfflineCommand {
    data object GoHome : OfflineCommand
    data object LockScreen : OfflineCommand
    data object UnlockScreen : OfflineCommand
    data object BatteryStatus : OfflineCommand
    data class OpenApp(val name: String) : OfflineCommand
    data class CallContact(val name: String) : OfflineCommand
    data class TextContact(val name: String, val message: String) : OfflineCommand
    data class Unknown(val phrase: String) : OfflineCommand
}

object OfflineCommandParser {
    private val callPattern =
        Regex("^(?:make\\s+(?:a\\s+)?)?call(?:\\s+to)?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val callVerbPattern =
        Regex("^(?:phone|dial)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val textPattern = Regex(
        "^(?:send\\s+)?(?:a\\s+)?(?:text|message)\\s+to\\s+(.+?)\\s+(?:saying|that says)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val textRecipientPattern = Regex(
        "^(?:send\\s+)?(?:a\\s+)?(?:text|message)\\s+to\\s+(.+?)(?:\\s+(?:saying|that says)\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )
    private val shortTextPattern =
        Regex("^(?:text|message)\\s+(.+?)\\s+saying\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun parse(phrase: String): OfflineCommand {
        val text = phrase.trim()
        val normalized = text.lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return OfflineCommand.Unknown(text)

        if (
            normalized.matches(
                Regex("^(?:unlock|un-lock)(?:\\s+(?:the|my))?\\s+(?:screen|phone|device)$")
            )
        ) {
            return OfflineCommand.UnlockScreen
        }
        if (normalized.matches(Regex("^(?:lock)(?:\\s+(?:the|my))?\\s+(?:screen|device)$"))) {
            return OfflineCommand.LockScreen
        }
        if (
            normalized in setOf(
                "home",
                "go home",
                "go to home",
                "go to home screen",
                "go to the home screen"
            )
        ) {
            return OfflineCommand.GoHome
        }
        if (
            normalized.contains("battery") ||
            normalized.contains("charging") ||
            normalized.contains("charge status")
        ) {
            return OfflineCommand.BatteryStatus
        }

        textPattern.matchEntire(text)?.let {
            return OfflineCommand.TextContact(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        textRecipientPattern.matchEntire(text)?.let {
            return OfflineCommand.TextContact(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        shortTextPattern.matchEntire(text)?.let {
            return OfflineCommand.TextContact(it.groupValues[1].trim(), it.groupValues[2].trim())
        }

        val callName = callPattern.matchEntire(text)?.groupValues?.get(1)
            ?: callVerbPattern.matchEntire(text)?.groupValues?.get(1)
        if (!callName.isNullOrBlank()) {
            return OfflineCommand.CallContact(callName.trim())
        }

        Regex("^(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenApp(it.groupValues[1].trim())
            }

        return OfflineCommand.Unknown(text)
    }
}
