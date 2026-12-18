package com.example.cru

import java.util.Locale

sealed interface OfflineCommand {
    data object GoHome : OfflineCommand
    data object GoBack : OfflineCommand
    data object RecentApps : OfflineCommand
    data object LockScreen : OfflineCommand
    data object UnlockScreen : OfflineCommand
    data object BatteryStatus : OfflineCommand
    data object PlayMedia : OfflineCommand
    data object PauseMedia : OfflineCommand
    data object StopMedia : OfflineCommand
    data object NextTrack : OfflineCommand
    data object PreviousTrack : OfflineCommand
    data object VolumeUp : OfflineCommand
    data object VolumeDown : OfflineCommand
    data object Mute : OfflineCommand
    data object Unmute : OfflineCommand
    data object FlashlightOn : OfflineCommand
    data object FlashlightOff : OfflineCommand
    data object OpenCamera : OfflineCommand
    data object OpenCalculator : OfflineCommand
    data object OpenCalendar : OfflineCommand
    data object OpenContacts : OfflineCommand
    data object OpenFiles : OfflineCommand
    data object OpenSettings : OfflineCommand
    data object OpenWifiSettings : OfflineCommand
    data object OpenBluetoothSettings : OfflineCommand
    data object OpenLocationSettings : OfflineCommand
    data class SearchWeb(val query: String) : OfflineCommand
    data class SearchYouTube(val query: String) : OfflineCommand
    data class OpenMap(val destination: String) : OfflineCommand
    data class SetAlarm(val hour: Int?, val minute: Int?, val label: String?) : OfflineCommand
    data class SetTimer(val seconds: Int, val label: String?) : OfflineCommand
    data object CheckTime : OfflineCommand
    data object CheckDate : OfflineCommand
    data object ReadStatus : OfflineCommand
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

    private fun parseTimer(text: String): OfflineCommand.SetTimer? {
        val match = Regex(
            "^(?:set\\s+(?:a\\s+)?)?timer(?:\\s+for)?\\s+(?:(\\d+)\\s*(hours?|hrs?|h))?(?:\\s*)?(?:(\\d+)\\s*(minutes?|mins?|m))?(?:\\s*)?(?:(\\d+)\\s*(seconds?|secs?|s))?(?:\\s+(?:called|named|for)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(text) ?: return null

        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[3].toIntOrNull() ?: 0
        val seconds = match.groupValues[5].toIntOrNull() ?: 0
        val total = hours * 3600 + minutes * 60 + seconds
        if (total <= 0) return null
        return OfflineCommand.SetTimer(total, match.groupValues[7].trim().ifBlank { null })
    }

    private fun parseAlarm(text: String): OfflineCommand.SetAlarm? {
        val match = Regex(
            "^(?:set\\s+(?:an\\s+)?)?(?:alarm|wake me)(?:\\s+(?:at|for))?\\s+(\\d{1,2})(?:[:.]([0-5]?\\d))?(?:\\s*(am|pm))?(?:\\s+(?:called|named|for)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(text) ?: return null

        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val period = match.groupValues[3].lowercase(Locale.ROOT)
        if (period == "pm" && hour < 12) hour += 12
        if (period == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        val label = match.groupValues[4].trim().ifBlank { null }
        return OfflineCommand.SetAlarm(hour, minute, label)
    }

    fun parse(phrase: String): OfflineCommand {
        val text = phrase.trim()
        val normalized = text.lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return OfflineCommand.Unknown(text)

        when (normalized) {
            "go back", "back", "press back", "navigate back" -> return OfflineCommand.GoBack
            "recent apps", "show recent apps", "open recent apps", "multitasking", "task switcher" ->
                return OfflineCommand.RecentApps
            "play", "play music", "resume music", "start music", "play something" ->
                return OfflineCommand.PlayMedia
            "pause", "pause music", "stop music", "pause playback" ->
                return OfflineCommand.PauseMedia
            "stop", "stop playback", "stop the music" -> return OfflineCommand.StopMedia
            "next", "next song", "next track", "skip song", "skip track" ->
                return OfflineCommand.NextTrack
            "previous", "previous song", "previous track", "go back a song" ->
                return OfflineCommand.PreviousTrack
            "volume up", "increase volume", "turn volume up", "louder" ->
                return OfflineCommand.VolumeUp
            "volume down", "decrease volume", "turn volume down", "quieter" ->
                return OfflineCommand.VolumeDown
            "mute", "mute volume", "mute sound" -> return OfflineCommand.Mute
            "unmute", "unmute volume", "unmute sound", "restore volume" ->
                return OfflineCommand.Unmute
            "flashlight on", "turn on flashlight", "turn on torch", "torch on" ->
                return OfflineCommand.FlashlightOn
            "flashlight off", "turn off flashlight", "turn off torch", "torch off" ->
                return OfflineCommand.FlashlightOff
            "open camera", "camera", "take a picture", "take a photo" ->
                return OfflineCommand.OpenCamera
            "open calculator", "calculator", "calculate" -> return OfflineCommand.OpenCalculator
            "open calendar", "calendar", "show my calendar" -> return OfflineCommand.OpenCalendar
            "open contacts", "contacts", "show contacts" -> return OfflineCommand.OpenContacts
            "open files", "file manager", "show files", "open file manager" ->
                return OfflineCommand.OpenFiles
            "open settings", "settings" -> return OfflineCommand.OpenSettings
            "open wifi settings", "wifi settings", "turn on wifi", "open wi-fi" ->
                return OfflineCommand.OpenWifiSettings
            "open bluetooth settings", "bluetooth settings", "open bluetooth" ->
                return OfflineCommand.OpenBluetoothSettings
            "open location settings", "location settings", "open gps" ->
                return OfflineCommand.OpenLocationSettings
            "what time is it", "tell me the time", "check the time", "time" ->
                return OfflineCommand.CheckTime
            "what day is it", "what is today's date", "tell me the date", "date" ->
                return OfflineCommand.CheckDate
            "status", "device status", "read status", "battery status" ->
                return OfflineCommand.ReadStatus
        }

        Regex("^(?:search|find|look for|play)\\s+(.+?)\\s+(?:on\\s+)?youtube$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.SearchYouTube(it.groupValues[1].trim())
            }
        Regex("^youtube\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return OfflineCommand.SearchYouTube(it.groupValues[1].trim())
        }
        Regex("^(?:search(?:\\s+(?:on|for))?|google|look up)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.SearchWeb(it.groupValues[1].trim())
            }
        Regex("^(?:navigate to|directions to|take me to|map)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenMap(it.groupValues[1].trim())
            }

        parseTimer(text)?.let { return it }
        parseAlarm(text)?.let { return it }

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
