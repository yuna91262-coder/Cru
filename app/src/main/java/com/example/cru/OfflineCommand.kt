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
    data class PlayMusic(val query: String) : OfflineCommand
    data class Weather(val city: String) : OfflineCommand
    data class LightControl(val room: String, val state: String) : OfflineCommand
    data class Navigate(val place: String) : OfflineCommand
    data class AddReminder(val task: String, val time: String?) : OfflineCommand
    data class SetVolume(val level: Int) : OfflineCommand
    data class BookCab(val destination: String) : OfflineCommand
    data object CheckBalance : OfflineCommand
    data object TellJoke : OfflineCommand
    data object CheckTime : OfflineCommand
    data object CheckDate : OfflineCommand
    data object ReadStatus : OfflineCommand
    data class OpenApp(val name: String) : OfflineCommand
    data class CallContact(val name: String) : OfflineCommand
    data class TextContact(val name: String, val message: String) : OfflineCommand
    data class Unknown(val phrase: String) : OfflineCommand
}

object OfflineCommandParser {
    private val politePrefixes = listOf(
        "could you please ",
        "would you please ",
        "can you please ",
        "please ",
        "could you ",
        "would you ",
        "can you ",
        "will you ",
        "zara ",
        "jara ",
        "kripya ",
        "kripaya ",
        "कृपया ",
        "ज़रा ",
        "जरा ",
        "मेहरबानी करके "
    )
    private val politeSuffixes = listOf(
        " please",
        " zara",
        " jara",
        " na",
        " ji",
        " kripya",
        " kripaya",
        " प्लीज़",
        " कृपया",
        " ज़रा",
        " जरा",
        " ना"
    )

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

    private fun normalizeCommand(phrase: String): String {
        var normalized = phrase.trim().replace(Regex("\\s+"), " ")
        normalized = normalized.trim { it.isWhitespace() || it in ".,!?।" }
        var changed: Boolean
        do {
            changed = false
            val lower = normalized.lowercase(Locale.ROOT)
            val prefix = politePrefixes.firstOrNull { lower.startsWith(it) }
            if (prefix != null) {
                normalized = normalized.drop(prefix.length).trim()
                changed = true
                continue
            }
            val hasMessageBody = listOf(
                " saying ",
                " that says ",
                " ko message bhejo ",
                " ko msg bhejo ",
                " को मैसेज भेजो "
            ).any { lower.contains(it) }
            val suffix = if (hasMessageBody) null else {
                politeSuffixes.firstOrNull { lower.endsWith(it) }
            }
            if (suffix != null) {
                normalized = normalized.dropLast(suffix.length).trim()
                changed = true
            }
        } while (changed)
        return normalized
    }

    private fun parseHindiTimer(text: String): OfflineCommand.SetTimer? {
        val patterns = listOf(
            Regex(
                "^(?:(\\d+)\\s*(hour|hours|ghante|घंटे)?(?:\\s*)?)?(?:(\\d+)\\s*(minute|minutes|min|मिनट)?(?:\\s*)?)?(?:(\\d+)\\s*(second|seconds|sec|सेकंड)?(?:\\s*)?)?(?:का\\s+)?(?:timer|टाइमर)(?:\\s+(?:lagao|लगाओ|chalu karo|चलू करो))?(?:\\s+(.+))?$",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                "^(?:timer|टाइमर)\\s+(?:(\\d+)\\s*(hour|hours|ghante|घंटे)?(?:\\s*)?)?(?:(\\d+)\\s*(minute|minutes|min|मिनट)?(?:\\s*)?)?(?:(\\d+)\\s*(second|seconds|sec|सेकंड)?(?:\\s*)?)?(?:ke\\s+liye|के\\s+लिए)?(?:\\s+(?:lagao|लगाओ|chalu karo|चलू करो))?(?:\\s+(.+))?$",
                RegexOption.IGNORE_CASE
            )
        )
        for (pattern in patterns) {
            val match = pattern.matchEntire(text) ?: continue
            val hours = match.groupValues[1].toIntOrNull() ?: 0
            val minutes = match.groupValues[3].toIntOrNull() ?: 0
            val seconds = match.groupValues[5].toIntOrNull() ?: 0
            val total = hours * 3600 + minutes * 60 + seconds
            if (total > 0) {
                val label = match.groupValues[7].trim().ifBlank { null }
                return OfflineCommand.SetTimer(total, label)
            }
        }
        return null
    }

    private fun parseHindiAlarm(text: String): OfflineCommand.SetAlarm? {
        val match = Regex(
            "^(?:(?:alarm|अलार्म)(?:\\s+(?:subah|सुबह))?|(?:subah|सुबह))\\s*(\\d{1,2})(?:[:.](\\d{1,2}))?(?:\\s*(baje|बजे))?(?:\\s+(?:ke\\s+liye|के\\s+लिए))?(?:\\s+(?:lagao|लगाओ|set karo|सेट करो))?(?:\\s+(?:called|named|नाम)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(text) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        if (text.lowercase(Locale.ROOT).contains("subah") ||
            text.contains("सुबह")
        ) {
            if (hour == 12) hour = 0
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        val label = match.groupValues[4].trim().ifBlank { null }
        return OfflineCommand.SetAlarm(hour, minute, label)
    }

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
        val text = normalizeCommand(phrase)
        val wakeCommand = OfflineWakePhrase.commandAfterWake(text)
        if (!wakeCommand.isNullOrBlank()) return parse(wakeCommand)
        val normalized = text.lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return OfflineCommand.Unknown(text)

        Regex("^(?:play(?:\\s+some)?|चलाओ|बजाओ)\\s+(.+?)(?:\\s+(?:songs?|गाने))?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val query = it.groupValues[1].trim()
                if (query.isNotBlank() && query.lowercase(Locale.ROOT) != "music") {
                    return OfflineCommand.PlayMusic(query)
                }
            }
        Regex("^(?:what(?:'s| is)?(?: the)? weather(?: in)?|weather in)\\s*(.+)?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.Weather(it.groupValues[1].trim())
            }
        Regex("^(?:will it rain today|aaj baarish hogi kya|आज बारिश होगी क्या)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.Weather("")
            }
        Regex("^(?:turn|switch)\\s+(on|off|चालू|बंद|जलाओ|बुझाओ)\\s+(?:the\\s+)?(.+?)(?:\\s+light)?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val rawState = it.groupValues[1].lowercase(Locale.ROOT)
                val state = if (rawState == "on" || rawState in setOf("चालू", "जलाओ")) "on" else "off"
                return OfflineCommand.LightControl(it.groupValues[2].trim(), state)
            }
        Regex("^(.+?)\\s+ki\\s+light\\s+(on|off|chalu|band|chaloo|bando)\\s*(?:karo|kar do)?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val state = if (it.groupValues[2].lowercase(Locale.ROOT) in setOf("on", "chalu", "chaloo")) "on" else "off"
                return OfflineCommand.LightControl(it.groupValues[1].trim(), state)
            }
        Regex("^(.+?)\\s+(?:की\\s+(?:बत्ती|लाइट))\\s+(चालू|बंद|करो)\\s*$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val state = if (it.groupValues[2].contains("चालू")) "on" else "off"
                return OfflineCommand.LightControl(it.groupValues[1].trim(), state)
            }
        Regex("^(?:navigate to|take me to|book a cab to|book a taxi to|रास्ता बताओ|ले चलो)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val place = it.groupValues[1].trim()
                return if (normalized.startsWith("book") || normalized.contains("कैब") || normalized.contains("टैक्सी"))
                    OfflineCommand.BookCab(place)
                else
                    OfflineCommand.Navigate(place)
            }
        Regex("^(.+?)\\s+(?:का\\s+रास्ता\\s+बताओ|का\\s+रास्ता\\s+दिखाओ)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.Navigate(it.groupValues[1].trim())
            }
        Regex("^remind me to\\s+(.+?)\\s+at\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.AddReminder(it.groupValues[1].trim(), it.groupValues[2].trim())
            }
        Regex("^remind me to\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.AddReminder(it.groupValues[1].trim(), null)
            }
        Regex("^(?:set a reminder to|मुझे .+ याद दिलाओ|.+ का रिमाइंडर लगाओ)\\s*(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.AddReminder(it.groupValues[1].trim(), null)
            }
        Regex("^(?:set|make)?\\s*volume\\s+(?:to\\s+)?(\\d{1,3})(?:\\s*(?:percent|%))?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                val level = it.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
                if (level != null) return OfflineCommand.SetVolume(level)
            }
        Regex("^(?:check (?:my )?bank balance|how much money do i have|मेरा बैंक बैलेंस|मेरे खाते में कितने पैसे हैं)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { return OfflineCommand.CheckBalance }
        Regex("^(?:tell me a joke|make me laugh|किसी?\\s*(?:मज़ाक|चुटकुला)|joke sunao|mujhe hasao)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { return OfflineCommand.TellJoke }

        when (normalized) {
            "go back", "back", "press back", "navigate back",
            "peechhe jao", "back jao", "wapas jao", "पीछे जाओ", "वापस जाओ", "वापस" ->
                return OfflineCommand.GoBack
            "recent apps", "show recent apps", "open recent apps", "multitasking", "task switcher",
            "recent apps dikhao", "हाल के ऐप्स दिखाओ", "recent apps kholo",
            "recent apps dikhao na", "पिछले ऐप दिखाओ" ->
                return OfflineCommand.RecentApps
            "play", "play music", "resume music", "start music", "play something",
            "gaana chalao", "gana chalao", "music chalao", "music play karo", "गाना चलाओ",
            "गाना बजाओ", "music chala do", "gaana play karo", "गाने चलाओ",
            "म्यूज़िक चलाओ", "म्यूजिक चलाओ" ->
                return OfflineCommand.PlayMedia
            "pause", "pause music", "stop music", "pause playback", "gaana roko",
            "music roko", "गाना रोक दो", "संगीत रोक दो", "gaana pause karo",
            "music pause karo", "गाना रोकिए", "म्यूज़िक रोक दो" ->
                return OfflineCommand.PauseMedia
            "stop", "stop playback", "stop the music", "gaana band karo", "गाना बंद करो" ->
                return OfflineCommand.StopMedia
            "next", "next song", "next track", "skip song", "skip track", "अगला गाना" ->
                return OfflineCommand.NextTrack
            "previous", "previous song", "previous track", "go back a song", "पिछला गाना" ->
                return OfflineCommand.PreviousTrack
            "volume up", "increase volume", "turn volume up", "louder", "awaaz badhao",
            "volume badhao", "आवाज़ बढ़ाओ", "आवाज बढ़ाओ", "वॉल्यूम बढ़ाओ",
            "awaaz tez karo", "sound badhao", "आवाज़ तेज़ करो", "आवाज तेज करो",
            "वॉल्यूम तेज़ करो" ->
                return OfflineCommand.VolumeUp
            "volume down", "decrease volume", "turn volume down", "quieter", "awaaz kam karo",
            "volume kam karo", "आवाज़ कम करो", "आवाज कम करो", "वॉल्यूम कम करो",
            "awaaz dheemi karo", "sound kam karo", "आवाज़ धीमी करो", "आवाज धीमी करो",
            "वॉल्यूम कम कर दो" ->
                return OfflineCommand.VolumeDown
            "mute", "mute volume", "mute sound", "आवाज़ बंद करो", "आवाज बंद करो" ->
                return OfflineCommand.Mute
            "unmute", "unmute volume", "unmute sound", "restore volume", "आवाज़ चालू करो",
            "आवाज चालू करो" ->
                return OfflineCommand.Unmute
            "flashlight on", "turn on flashlight", "switch flashlight on", "turn on torch",
            "torch on", "torch chalu", "torch on karo", "torch chalu karo",
            "टॉर्च चालू करो", "टॉर्च जला दो", "फ्लैशलाइट चालू करो" ->
                return OfflineCommand.FlashlightOn
            "flashlight off", "turn off flashlight", "switch flashlight off", "turn off torch",
            "torch off", "torch band", "torch band karo", "टॉर्च बंद करो", "टॉर्च बुझा दो",
            "फ्लैशलाइट बंद करो" ->
                return OfflineCommand.FlashlightOff
            "open camera", "camera", "take a picture", "take a photo", "camera kholo",
            "कैमरा खोलो", "कैमरा खोलिए", "फोटो खींचो", "camera kholo na",
            "कैमरा चालू करो", "कैमरा खोल दीजिए" ->
                return OfflineCommand.OpenCamera
            "open calculator", "calculator", "calculate", "calculator kholo", "कैलकुलेटर खोलो" ->
                return OfflineCommand.OpenCalculator
            "open calendar", "calendar", "show my calendar", "calendar kholo", "कैलेंडर खोलो" ->
                return OfflineCommand.OpenCalendar
            "open contacts", "contacts", "show contacts", "contacts kholo", "संपर्क खोलो" ->
                return OfflineCommand.OpenContacts
            "open files", "file manager", "show files", "open file manager", "files kholo",
            "फ़ाइलें खोलो", "फाइलें खोलो" ->
                return OfflineCommand.OpenFiles
            "open settings", "settings", "settings kholo", "सेटिंग्स खोलो", "सेटिंग खोलो",
            "settings khol do", "सेटिंग खोलिए", "सेटिंग्स खोल दीजिए" ->
                return OfflineCommand.OpenSettings
            "open wifi settings", "wifi settings", "turn on wifi", "open wi-fi", "wifi kholo",
            "वाईफाई सेटिंग्स खोलो", "वाईफाई खोलो" ->
                return OfflineCommand.OpenWifiSettings
            "open bluetooth settings", "bluetooth settings", "open bluetooth", "bluetooth kholo",
            "ब्लूटूथ सेटिंग्स खोलो" ->
                return OfflineCommand.OpenBluetoothSettings
            "open location settings", "location settings", "open gps", "location kholo",
            "लोकेशन सेटिंग्स खोलो" ->
                return OfflineCommand.OpenLocationSettings
            "what time is it", "what's the time", "what is the time now", "tell me the time",
            "check the time", "time", "time kya hua hai", "abhi time kya hai",
            "samay kya hua hai", "kitne baje hain", "समय क्या हुआ है", "अभी कितने बजे हैं",
            "अभी समय क्या है", "समय बताओ", "समय बताइए" ->
                return OfflineCommand.CheckTime
            "what day is it", "what is today's date", "what's today's date", "tell me the date", "date",
            "aaj ki date kya hai", "aaj ki tareekh kya hai", "आज की तारीख क्या है",
            "आज कौन सी तारीख है", "आज की डेट क्या है", "तारीख बताओ", "तारीख बताइए" ->
                return OfflineCommand.CheckDate
            "status", "device status", "read status", "battery status", "फोन का स्टेटस",
            "डिवाइस स्टेटस बताओ" ->
                return OfflineCommand.ReadStatus
            "home", "go home", "go to home", "go to home screen", "go to the home screen",
            "ghar jao", "ghar chalo", "home screen par jao", "घर जाओ", "होम पर जाओ",
            "ghar chalo na", "home kholo", "होम स्क्रीन खोलो" ->
                return OfflineCommand.GoHome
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
        Regex("^(?:yahan|यहाँ|वहां)\\s+(?:se\\s+)?(?:rasta|route|दिशा)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenMap(it.groupValues[1].trim())
            }
        Regex("^(.+?)\\s+(?:ka\\s+rasta|का\\s+रास्ता|पर\\s+रास्ता)\\s+(?:dikhao|दिखाओ)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenMap(it.groupValues[1].trim())
            }
        Regex("^youtube\\s+पर\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return OfflineCommand.SearchYouTube(it.groupValues[1].trim())
        }
        Regex("^(.+?)\\s+(?:youtube\\s+पर\\s+chalao|यूटीयूब\\s+पर\\s+चलाओ)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.SearchYouTube(it.groupValues[1].trim())
            }
        Regex("^google\\s+par\\s+(.+?)\\s+(?:search|ढूंढो)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.SearchWeb(it.groupValues[1].trim())
            }
        Regex("^(.+?)\\s+(?:search\\s+karo|सर्च\\s+करो|ढूंढो)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.SearchWeb(it.groupValues[1].trim())
            }

        parseTimer(text)?.let { return it }
        parseAlarm(text)?.let { return it }
        parseHindiTimer(text)?.let { return it }
        parseHindiAlarm(text)?.let { return it }

        if (
            normalized.matches(
                Regex("^(?:unlock|un-lock)(?:\\s+(?:the|my))?\\s+(?:screen|phone|device)$")
            ) || normalized in setOf("फोन अनलॉक करो", "स्क्रीन अनलॉक करो")
        ) {
            return OfflineCommand.UnlockScreen
        }
        if (
            normalized.matches(Regex("^(?:lock)(?:\\s+(?:the|my))?\\s+(?:screen|device)$")) ||
            normalized in setOf("फोन लॉक करो", "स्क्रीन लॉक करो")
        ) {
            return OfflineCommand.LockScreen
        }
        if (
            normalized.contains("battery") ||
            normalized.contains("charging") ||
            normalized.contains("charge status") ||
            normalized.contains("battery kitni hai") ||
            normalized.contains("battery kitna hai") ||
            normalized.contains("battery kitni bachi hai") ||
            normalized.contains("battery kitna bacha hai") ||
            normalized.contains("battery percentage") ||
            normalized.contains("how much battery is left") ||
            normalized.contains("how much charge is left") ||
            normalized.contains("चार्ज कितना बचा है") ||
            normalized.contains("बैटरी कितनी बची है") ||
            normalized.contains("बैटरी प्रतिशत") ||
            normalized.contains("battery status batao") ||
            normalized.contains("बैटरी कितनी है") ||
            normalized.contains("बैटरी कितना है") ||
            normalized.contains("बैटरी स्टेटस बताओ") ||
            normalized.contains("चार्जिंग हो रही है")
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
        Regex(
            "^(.+?)\\s+(?:ko\\s+(?:message|msg)\\s+bhejo|को\\s+मैसेज\\s+भेजो)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(text)?.let {
            return OfflineCommand.TextContact(it.groupValues[1].trim(), it.groupValues[2].trim())
        }

        val callName = callPattern.matchEntire(text)?.groupValues?.get(1)
            ?: callVerbPattern.matchEntire(text)?.groupValues?.get(1)
            ?: Regex("^(.+?)\\s+(?:ko\\s+call\\s+karo|को\\s+कॉल\\s+करो)$", RegexOption.IGNORE_CASE)
                .matchEntire(text)?.groupValues?.get(1)
        if (!callName.isNullOrBlank()) {
            return OfflineCommand.CallContact(callName.trim())
        }

        Regex("^(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenApp(it.groupValues[1].trim())
            }
        Regex("^(.+?)\\s+(?:kholo|kholiye|खोलो|खोलिए)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let {
                return OfflineCommand.OpenApp(it.groupValues[1].trim())
            }
        Regex("^(?:खोलो|खोलिए)\\s+(.+)$").matchEntire(text)?.let {
            return OfflineCommand.OpenApp(it.groupValues[1].trim())
        }

        return OfflineCommand.Unknown(text)
    }
}
