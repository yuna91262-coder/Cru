package com.example.cru

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.CalendarContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Rational
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.math.abs

class MainActivity : AppCompatActivity(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        private const val PERMISSIONS_REQUEST_RECORD_AUDIO = 1
        private const val PERMISSIONS_REQUEST_CONTACTS = 2
        private const val PERMISSIONS_REQUEST_NOTIFICATIONS = 3
        private const val PREFERENCES_NAME = "cru_preferences"
        private const val VOICE_LANGUAGE_KEY = "voice_language"
        private const val RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY =
            "resume_background_after_language_change"

        private fun selectedLanguage(context: Context): VoiceLanguage =
            VoiceLanguage.fromKey(
                context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                    .getString(VOICE_LANGUAGE_KEY, null)
            )
    }

    private enum class VoiceLanguage(
        val key: String,
        val locale: Locale,
        val ttsLocale: Locale,
        val modelDirectory: String,
        val modelUrl: String,
        val labelRes: Int
    ) {
        ENGLISH(
            "english",
            Locale("en", "IN"),
            Locale("en", "IN"),
            "vosk-model-small-en-in-0.4",
            "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
            R.string.voice_language_english
        ),
        HINGLISH(
            "hinglish",
            Locale.forLanguageTag("hi-Latn-IN"),
            Locale("en", "IN"),
            "vosk-model-small-en-in-0.4",
            "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
            R.string.voice_language_hinglish
        ),
        HINDI(
            "hindi",
            Locale("hi", "IN"),
            Locale("hi", "IN"),
            "vosk-model-small-hi-0.22",
            "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip",
            R.string.voice_language_hindi
        );

        companion object {
            fun fromKey(key: String?): VoiceLanguage =
                entries.firstOrNull { it.key == key } ?: ENGLISH
        }
    }

    private data class Contact(val name: String, val number: String)

    private lateinit var statusText: TextView
    private lateinit var speakButton: MaterialButton
    private lateinit var adminButton: MaterialButton
    private lateinit var languageButton: MaterialButton
    private lateinit var backgroundListeningSwitch: SwitchMaterial
    private lateinit var assistantAvatar: AssistantAvatarView
    private lateinit var pipAvatar: AssistantAvatarView
    private lateinit var normalContentGroup: View
    private lateinit var pipContent: View
    private var voiceLanguage = VoiceLanguage.ENGLISH
    private var model: Model? = null
    private var modelLanguage: VoiceLanguage? = null
    private var isModelLoading = false
    private var speechService: SpeechService? = null
    private var tts: TextToSpeech? = null
    private var offlineTtsAvailable: Boolean? = null
    private var isListening = false
    private val resultHandledThisSession = AtomicBoolean(false)
    private var pendingContactCommand: OfflineCommand? = null
    private var pendingBackgroundStart = false
    private var pendingWakeListen = false
    private var updatingBackgroundSwitch = false
    private var wakeReceiverRegistered = false
    private var isActivityResumed = false
    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handleWakeIntent(intent)
        }
    }
    private val devicePolicyManager by lazy {
        getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    }
    private val deviceAdminComponent by lazy {
        ComponentName(this, CruDeviceAdminReceiver::class.java)
    }

    override fun attachBaseContext(newBase: Context) {
        val language = selectedLanguage(newBase)
        val configuration = Configuration(newBase.resources.configuration).apply {
            setLocale(language.locale)
        }
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceLanguage = selectedLanguage(this)
        setContentView(R.layout.activity_main)

        LibVosk.setLogLevel(LogLevel.INFO)
        statusText = findViewById(R.id.statusText)
        speakButton = findViewById(R.id.speakButton)
        adminButton = findViewById(R.id.adminButton)
        languageButton = findViewById(R.id.languageButton)
        backgroundListeningSwitch = findViewById(R.id.backgroundListeningSwitch)
        assistantAvatar = findViewById(R.id.assistantAvatar)
        pipAvatar = findViewById(R.id.pipAvatar)
        normalContentGroup = findViewById(R.id.normalContentGroup)
        pipContent = findViewById(R.id.pipContent)
        updateLanguageButton()
        statusText.text = getString(R.string.status_initializing)
        tts = TextToSpeech(this, this)

        speakButton.setOnClickListener {
            toggleListening()
        }
        configureAvatarGestures()
        findViewById<MaterialButton>(R.id.cameraButton).setOnClickListener {
            startActivity(
                Intent(this, OfflineAiActivity::class.java)
                    .putExtra(OfflineAiActivity.EXTRA_OPEN_CAMERA, true)
            )
        }
        findViewById<MaterialButton>(R.id.floatButton).setOnClickListener {
            showFloatingAssistant()
        }
        pipContent.setOnClickListener {
            if (isListening) stopListening() else startListening()
        }
        languageButton.setOnClickListener { chooseVoiceLanguage() }
        findViewById<MaterialButton>(R.id.aiButton).setOnClickListener {
            openOfflineAi()
        }
        adminButton.setOnClickListener { requestDeviceAdmin() }
        backgroundListeningSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingBackgroundSwitch) return@setOnCheckedChangeListener
            if (checked) enableBackgroundListening() else disableBackgroundListening()
        }
        val resumeBackgroundListening = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY, false)
        if (resumeBackgroundListening) {
            pendingBackgroundStart = true
            setBackgroundSwitchChecked(true)
        }
        updateAdminButton()

        val permissionCheck = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        )
        if (permissionCheck != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                PERMISSIONS_REQUEST_RECORD_AUDIO
            )
        } else {
            initModel()
        }
        handleWakeIntent(intent)
    }

    private fun configureAvatarGestures() {
        assistantAvatar.isClickable = true
        assistantAvatar.setOnClickListener { toggleListening() }
        val swipeThreshold = 72 * resources.displayMetrics.density
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapUp(event: MotionEvent): Boolean {
                assistantAvatar.performClick()
                return true
            }

            override fun onFling(
                start: MotionEvent?,
                end: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val origin = start ?: return false
                val deltaY = end.y - origin.y
                if (abs(deltaY) < swipeThreshold || abs(deltaY) < abs(end.x - origin.x)) {
                    return false
                }
                if (deltaY < 0) {
                    openOfflineAi()
                } else if (isListening) {
                    stopListening()
                }
                return true
            }
        })
        assistantAvatar.setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
    }

    private fun toggleListening() {
        if (isListening) stopListening() else startListening()
    }

    private fun openOfflineAi() {
        startActivity(Intent(this, OfflineAiActivity::class.java))
    }

    override fun onInit(status: Int) {
        val engine = tts
        if (status == TextToSpeech.SUCCESS && engine != null) {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    runOnUiThread {
                        assistantAvatar.setSpeaking(true)
                        pipAvatar.setSpeaking(true)
                    }
                }

                override fun onDone(utteranceId: String?) {
                    runOnUiThread {
                        assistantAvatar.setSpeaking(false)
                        pipAvatar.setSpeaking(false)
                    }
                }

                override fun onError(utteranceId: String?) {
                    runOnUiThread {
                        assistantAvatar.setSpeaking(false)
                        pipAvatar.setSpeaking(false)
                    }
                }
            })
            val offlineVoices = engine.voices.orEmpty()
                .filter {
                    it.locale.language == voiceLanguage.ttsLocale.language &&
                        !it.isNetworkConnectionRequired
                }
            val offlineVoice = offlineVoices.minWithOrNull(
                compareBy<Voice>(
                    { if (hasFeminineVoiceName(it)) 0 else 1 },
                    { if (it.locale.country == voiceLanguage.ttsLocale.country) 0 else 1 }
                )
            )
            if (offlineVoice != null) {
                engine.voice = offlineVoice
                offlineTtsAvailable = true
            } else {
                val languageStatus = engine.setLanguage(voiceLanguage.ttsLocale)
                offlineTtsAvailable =
                    languageStatus >= TextToSpeech.LANG_AVAILABLE &&
                        engine.voice?.let {
                            it.locale.language == voiceLanguage.ttsLocale.language &&
                                !it.isNetworkConnectionRequired
                        } == true
            }
            engine.setPitch(1.05f)
            engine.setSpeechRate(0.92f)
            if (offlineTtsAvailable == false) {
                Toast.makeText(
                    this,
                    R.string.status_tts_offline_unavailable,
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            offlineTtsAvailable = false
            Toast.makeText(
                this,
                R.string.status_tts_offline_unavailable,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun hasFeminineVoiceName(voice: Voice): Boolean =
        Regex("(^|[^a-z])(female|woman|girl|samantha|zira|jenny|aria|susan|karen|moira|tessa|ava)([^a-z]|$)")
            .containsMatchIn(voice.name.lowercase(Locale.ROOT))

    private fun initModel() {
        if (model != null && modelLanguage?.modelDirectory == voiceLanguage.modelDirectory) {
            modelLanguage = voiceLanguage
            statusText.text = getString(R.string.status_ready)
            speakButton.isEnabled = true
            resumePendingWork()
            return
        }
        if (isModelLoading) return
        isModelLoading = true
        val selectedLanguage = voiceLanguage
        val modelDirectory = File(filesDir, selectedLanguage.modelDirectory)
        val modelReady = modelDirectory.isDirectory && File(modelDirectory, "am/final.mdl").exists()
        if (modelReady) {
            loadModel(modelDirectory, selectedLanguage)
            return
        }

        statusText.text = getString(R.string.status_model_download)
        speakButton.isEnabled = false
        Thread {
            try {
                val archive = File(cacheDir, "${selectedLanguage.modelDirectory}.zip")
                val connection = URL(selectedLanguage.modelUrl).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 20_000
                    connection.readTimeout = 60_000
                    connection.instanceFollowRedirects = true
                    connection.connect()
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IOException("Model download failed: HTTP ${connection.responseCode}")
                    }
                    connection.inputStream.use { input ->
                        FileOutputStream(archive).use { output -> input.copyTo(output) }
                    }
                } finally {
                    connection.disconnect()
                }

                val extractedDirectory = File(filesDir, "vosk-model-extracted")
                if (extractedDirectory.exists() && !extractedDirectory.deleteRecursively()) {
                    throw IOException("Could not clear the previous model extraction")
                }
                if (!extractedDirectory.mkdirs() && !extractedDirectory.isDirectory) {
                    throw IOException("Could not prepare model storage")
                }
                unzipArchive(archive, extractedDirectory)
                archive.delete()

                val extractedModel = File(extractedDirectory, selectedLanguage.modelDirectory)
                val readyDirectory = if (
                    extractedModel.isDirectory &&
                    File(extractedModel, "am/final.mdl").exists()
                ) extractedModel else extractedDirectory

                if (modelDirectory.exists() && !modelDirectory.deleteRecursively()) {
                    throw IOException("Could not replace the previous voice model")
                }
                if (!readyDirectory.renameTo(modelDirectory)) {
                    throw IOException("Could not prepare the voice model")
                }
                extractedDirectory.deleteRecursively()
                runOnUiThread {
                    isModelLoading = false
                    loadModel(modelDirectory, selectedLanguage)
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    isModelLoading = false
                    cancelPendingBackgroundStart()
                    statusText.text = getString(
                        R.string.status_model_error,
                        exception.message ?: getString(R.string.status_unknown_error)
                    )
                    speakButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun loadModel(modelDirectory: File, selectedLanguage: VoiceLanguage) {
        isModelLoading = false
        try {
            model?.close()
            model = null
            model = Model(modelDirectory.absolutePath)
            modelLanguage = selectedLanguage
            statusText.text = getString(R.string.status_ready)
            speakButton.isEnabled = true
            resumePendingWork()
        } catch (exception: IOException) {
            cancelPendingBackgroundStart()
            val error = exception.message ?: getString(R.string.status_unknown_error)
            val modelRemoved = !modelDirectory.exists() || modelDirectory.deleteRecursively()
            statusText.text = getString(
                R.string.status_model_error,
                if (modelRemoved) error else "$error; could not remove the invalid model"
            )
            speakButton.isEnabled = true
        }
    }

    private fun chooseVoiceLanguage() {
        if (isModelLoading) return
        val languages = VoiceLanguage.entries.toTypedArray()
        val selectedIndex = languages.indexOf(voiceLanguage).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.title_voice_language)
            .setSingleChoiceItems(
                languages.map { getString(it.labelRes) }.toTypedArray(),
                selectedIndex
            ) { dialog, index ->
                val selected = languages[index]
                dialog.dismiss()
                if (selected != voiceLanguage) {
                    val resumeBackgroundListening = isBackgroundListeningActive()
                    disableBackgroundListening(showStatus = false)
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                        .edit()
                        .putString(VOICE_LANGUAGE_KEY, selected.key)
                        .putBoolean(
                            RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY,
                            resumeBackgroundListening
                        )
                        .apply()
                    recreate()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun updateLanguageButton() {
        if (!::languageButton.isInitialized) return
        languageButton.text = getString(
            R.string.action_voice_language,
            getString(voiceLanguage.labelRes)
        )
    }

    private fun unzipArchive(archive: File, destination: File) {
        ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val outputFile = File(destination, entry.name)
                val destinationPath = destination.canonicalPath
                val outputPath = outputFile.canonicalPath
                if (
                    outputPath != destinationPath &&
                    !outputPath.startsWith(destinationPath + File.separator)
                ) {
                    throw IOException("Invalid model archive entry")
                }

                if (entry.isDirectory) {
                    outputFile.mkdirs()
                } else {
                    outputFile.parentFile?.mkdirs()
                    FileOutputStream(outputFile).use { output -> zip.copyTo(output) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun startListening() {
        if (isBackgroundListeningActive()) {
            disableBackgroundListening(showStatus = false)
            statusText.text = getString(R.string.status_background_listening_stopped)
            return
        }
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                PERMISSIONS_REQUEST_RECORD_AUDIO
            )
            statusText.text = getString(R.string.status_permission_required)
            return
        }
        val loadedModel = model
        if (loadedModel == null) {
            initModel()
            return
        }
        try {
            val recognizer = Recognizer(loadedModel, 16_000.0f)
            speechService = SpeechService(recognizer, 16_000.0f)
            resultHandledThisSession.set(false)
            speechService?.startListening(this)
            isListening = true
            assistantAvatar.setListening(true)
            pipAvatar.setListening(true)
            statusText.text = getString(R.string.status_listening)
            speakButton.text = getString(R.string.action_stop)
        } catch (exception: IOException) {
            statusText.text = getString(
                R.string.status_start_error,
                exception.message ?: getString(R.string.status_unknown_error)
            )
            releaseSpeechService()
        }
    }

    private fun stopListening() {
        isListening = false
        assistantAvatar.setListening(false)
        pipAvatar.setListening(false)
        releaseSpeechService()
        statusText.text = getString(R.string.status_ready)
        speakButton.text = getString(R.string.action_tap_to_speak)
    }

    private fun releaseSpeechService() {
        val service = speechService
        speechService = null
        service?.stop()
        service?.shutdown()
    }

    override fun onPartialResult(hypothesis: String?) {
        val partial = parseVoskText(hypothesis, "partial")
        if (partial.isNotEmpty()) {
            runOnUiThread {
                if (isListening) statusText.text = partial
            }
        }
    }

    override fun onResult(hypothesis: String?) {
        val text = parseVoskText(hypothesis, "text")
        if (text.isNotEmpty() && resultHandledThisSession.compareAndSet(false, true)) {
            runOnUiThread {
                stopListening()
                handleOfflineCommand(text)
            }
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        val text = parseVoskText(hypothesis, "text")
        if (text.isNotEmpty() && resultHandledThisSession.compareAndSet(false, true)) {
            runOnUiThread { handleOfflineCommand(text) }
        }
        runOnUiThread {
            isListening = false
            assistantAvatar.setListening(false)
            pipAvatar.setListening(false)
            releaseSpeechService()
            speakButton.text = getString(R.string.action_tap_to_speak)
            if (statusText.text == getString(R.string.status_listening)) {
                statusText.text = getString(R.string.status_ready)
            }
        }
    }

    override fun onError(exception: Exception?) {
        runOnUiThread {
            isListening = false
            assistantAvatar.setListening(false)
            pipAvatar.setListening(false)
            releaseSpeechService()
            statusText.text = getString(
                R.string.status_error,
                exception?.message ?: getString(R.string.status_unknown_error)
            )
            speakButton.text = getString(R.string.action_tap_to_speak)
        }
    }

    override fun onTimeout() {
        runOnUiThread { stopListening() }
    }

    private fun parseVoskText(jsonStr: String?, key: String): String {
        if (jsonStr.isNullOrBlank()) return ""
        return try {
            JSONObject(jsonStr).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun enableBackgroundListening() {
        pendingBackgroundStart = true
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                PERMISSIONS_REQUEST_RECORD_AUDIO
            )
            statusText.text = getString(R.string.status_permission_required)
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                PERMISSIONS_REQUEST_NOTIFICATIONS
            )
            return
        }
        if (model == null) {
            initModel()
            return
        }

        pendingBackgroundStart = false
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
            .putBoolean(BackgroundListeningState.ACTIVE_KEY, true)
            .apply()
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, WakeWordService::class.java)
            )
            statusText.text = getString(R.string.status_background_listening)
        } catch (exception: SecurityException) {
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                .edit()
                .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
                .putBoolean(BackgroundListeningState.ACTIVE_KEY, false)
                .apply()
            setBackgroundSwitchChecked(false)
            statusText.text = getString(
                R.string.status_wake_start_error,
                exception.message ?: getString(R.string.status_unknown_error)
            )
        }
    }

    private fun cancelPendingBackgroundStart() {
        if (!pendingBackgroundStart) return
        pendingBackgroundStart = false
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
            .apply()
        setBackgroundSwitchChecked(false)
    }

    private fun disableBackgroundListening(showStatus: Boolean = true) {
        pendingBackgroundStart = false
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
            .putBoolean(BackgroundListeningState.ACTIVE_KEY, false)
            .apply()
        stopService(Intent(this, WakeWordService::class.java))
        setBackgroundSwitchChecked(false)
        if (showStatus && ::statusText.isInitialized) {
            statusText.text = getString(R.string.status_background_listening_stopped)
        }
    }

    private fun setBackgroundSwitchChecked(checked: Boolean) {
        if (!::backgroundListeningSwitch.isInitialized) return
        updatingBackgroundSwitch = true
        backgroundListeningSwitch.isChecked = checked
        updatingBackgroundSwitch = false
    }

    private fun isBackgroundListeningActive(): Boolean =
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(BackgroundListeningState.ACTIVE_KEY, false)

    private fun resumePendingWork() {
        if (!isActivityResumed) return
        when {
            pendingWakeListen -> {
                pendingWakeListen = false
                startListening()
            }
            pendingBackgroundStart -> enableBackgroundListening()
        }
    }

    private fun handleWakeIntent(intent: Intent?) {
        if (intent?.hasExtra(WakeWordService.EXTRA_WAKE_ERROR) == true) {
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(BackgroundListeningState.ACTIVE_KEY, false)
                .apply()
            setBackgroundSwitchChecked(false)
            showStatus(intent.getStringExtra(WakeWordService.EXTRA_WAKE_ERROR).orEmpty())
            intent.removeExtra(WakeWordService.EXTRA_WAKE_ERROR)
        }
        if (intent?.hasExtra(WakeWordService.EXTRA_WAKE_COMMAND) != true) return
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(BackgroundListeningState.ACTIVE_KEY, false)
            .apply()
        setBackgroundSwitchChecked(false)
        val command = intent.getStringExtra(WakeWordService.EXTRA_WAKE_COMMAND).orEmpty()
        intent.removeExtra(WakeWordService.EXTRA_WAKE_COMMAND)
        if (command.isBlank()) {
            pendingWakeListen = true
            resumePendingWork()
        } else {
            handleOfflineCommand(command)
        }
    }

    private fun handleOfflineCommand(phrase: String) {
        when (val command = OfflineCommandParser.parse(phrase)) {
            OfflineCommand.GoHome -> {
                speakReply(getString(R.string.reply_home))
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                launchUserFacingIntent(intent)
            }
            OfflineCommand.LockScreen -> lockScreen()
            OfflineCommand.UnlockScreen ->
                speakReply(getString(R.string.reply_unlock_not_supported))
            OfflineCommand.BatteryStatus -> speakReply(getBatteryStatus())
            OfflineCommand.CheckTime -> speakReply(
                getString(
                    R.string.reply_time,
                    SimpleDateFormat("hh:mm a", voiceLanguage.locale).format(Date())
                )
            )
            OfflineCommand.CheckDate -> speakReply(
                getString(
                    R.string.reply_date,
                    SimpleDateFormat("EEEE, MMMM d, yyyy", voiceLanguage.locale).format(Date())
                )
            )
            OfflineCommand.ReadStatus -> speakReply(getBatteryStatus())
            OfflineCommand.GoBack -> onBackPressedDispatcher.onBackPressed()
            OfflineCommand.RecentApps -> speakReply(getString(R.string.reply_recent_apps))
            OfflineCommand.PlayMedia -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            OfflineCommand.PauseMedia -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            OfflineCommand.StopMedia -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_STOP)
            OfflineCommand.NextTrack -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            OfflineCommand.PreviousTrack -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            OfflineCommand.VolumeUp -> changeVolume(AudioManager.ADJUST_RAISE)
            OfflineCommand.VolumeDown -> changeVolume(AudioManager.ADJUST_LOWER)
            OfflineCommand.Mute -> changeVolume(AudioManager.ADJUST_MUTE)
            OfflineCommand.Unmute -> changeVolume(AudioManager.ADJUST_UNMUTE)
            OfflineCommand.FlashlightOn -> setFlashlight(true)
            OfflineCommand.FlashlightOff -> setFlashlight(false)
            OfflineCommand.OpenCamera ->
                openIntent(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
            OfflineCommand.OpenCalculator -> openKnownApp(
                "com.google.android.calculator",
                "com.android.calculator2"
            )
            OfflineCommand.OpenCalendar ->
                openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))
            OfflineCommand.OpenContacts ->
                openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS))
            OfflineCommand.OpenFiles ->
                openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES))
            OfflineCommand.OpenSettings ->
                openIntent(Intent(android.provider.Settings.ACTION_SETTINGS))
            OfflineCommand.OpenWifiSettings ->
                openIntent(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
            OfflineCommand.OpenBluetoothSettings ->
                openIntent(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            OfflineCommand.OpenLocationSettings ->
                openIntent(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            is OfflineCommand.SearchWeb -> searchWeb(command.query)
            is OfflineCommand.SearchYouTube -> searchYouTube(command.query)
            is OfflineCommand.OpenMap -> openMap(command.destination)
            is OfflineCommand.SetAlarm ->
                setAlarm(command.hour, command.minute, command.label)
            is OfflineCommand.SetTimer ->
                setTimer(command.seconds, command.label)
            is OfflineCommand.PlayMusic ->
                searchYouTube(command.query)
            is OfflineCommand.Weather ->
                openWeather(command.city)
            is OfflineCommand.LightControl ->
                speakReply(getString(R.string.reply_light_control_unavailable))
            is OfflineCommand.Navigate ->
                openMap(command.place)
            is OfflineCommand.AddReminder ->
                addReminder(command.task, command.time)
            is OfflineCommand.SetVolume ->
                setVolume(command.level)
            is OfflineCommand.BookCab ->
                bookCab(command.destination)
            OfflineCommand.CheckBalance ->
                speakReply(getString(R.string.reply_balance_unavailable))
            OfflineCommand.TellJoke ->
                speakReply(getString(R.string.reply_joke))
            is OfflineCommand.OpenApp -> openApp(command.name)
            is OfflineCommand.CallContact,
            is OfflineCommand.TextContact -> handleContactCommand(command)
            is OfflineCommand.Unknown -> answerLocally(command.phrase)
        }
    }

    private fun answerLocally(phrase: String) {
        val lower = phrase.lowercase(Locale.ROOT)
        val reply = when {
            lower.contains("how are you") || lower.contains("how're you") ||
                lower.contains("kaise ho") || lower.contains("kaisi ho") ||
                lower.contains("kaise hain") || lower.contains("कैसे हो") ||
                lower.contains("कैसी हो") || lower.contains("कैसे हैं") ->
                randomLocalReply(R.array.reply_how_are_you)
            lower.contains("are you human") || lower.contains("are you a person") ||
                lower.contains("are you alive") || lower.contains("can you think") ||
                lower.contains("do you have feelings") || lower.contains("do you understand me") ||
                lower.contains("can you learn") ||
                lower.contains("tum insaan ho") || lower.contains("aap insaan hain") ||
                lower.contains("kya tum soch") || lower.contains("kya aap soch") ||
                lower.contains("kya tum samajh") || lower.contains("kya aap samajh") ||
                lower.contains("kya tum seekh") ||
                lower.contains("क्या तुम इंसान हो") || lower.contains("क्या आप इंसान हैं") ||
                lower.contains("क्या तुम सोच") || lower.contains("क्या आप सोच") ||
                lower.contains("क्या तुम समझ") || lower.contains("क्या आप समझ") ||
                lower.contains("क्या तुम सीख") || lower.contains("क्या तुम्हारे पास भावनाएँ") ->
                getString(R.string.reply_ai_explanation)
            lower.contains("i am sad") || lower.contains("i'm sad") ||
                lower.contains("i feel sad") || lower.contains("i am upset") ||
                lower.contains("i feel lonely") || lower.contains("main dukhi hoon") ||
                lower.contains("mujhe bura lag") || lower.contains("main udaas hoon") ||
                lower.contains("मैं दुखी हूँ") || lower.contains("मैं उदास हूँ") ||
                lower.contains("मुझे बुरा लग") ->
                randomLocalReply(R.array.reply_empathy)
            lower.contains("thank you") || lower == "thanks" ||
                lower.contains("shukriya") || lower.contains("dhanyavaad") ||
                lower.contains("शुक्रिया") || lower.contains("धन्यवाद") ->
                randomLocalReply(R.array.reply_thanks)
            lower.contains("who are you") || lower.contains("what is your name") ||
                lower.contains("tum kaun ho") || lower.contains("aap kaun hain") ||
                lower.contains("तुम कौन हो") || lower.contains("आप कौन हैं") ||
                lower.contains("तुम्हारा नाम") ->
                getString(R.string.reply_identity, getString(R.string.app_name))
            lower == "help" || lower.contains("what can you do") ||
                lower.contains("how can you help") || lower.contains("kya kar sakte ho") ||
                lower.contains("kya kar sakti ho") || lower.contains("क्या कर सकते हो") ||
                lower.contains("क्या कर सकती हो") || lower.contains("मदद करो") ->
                getString(R.string.reply_capabilities)
            lower.contains("tell me a joke") || lower == "joke" ||
                lower.contains("joke sunao") || lower.contains("joke sunaao") ||
                lower.contains("मज़ाक सुनाओ") || lower.contains("चुटकुला सुनाओ") ->
                getString(R.string.reply_joke)
            lower == "bye" || lower.startsWith("goodbye") || lower.contains("alvida") ||
                lower.contains("अलविदा") || lower.contains("फिर मिलेंगे") ->
                randomLocalReply(R.array.reply_goodbye)
            lower.contains("hello") || lower == "hi" || lower.startsWith("hey ") ||
                lower.contains("namaste") || lower.contains("namaskar") ||
                lower.contains("pranaam") || lower.contains("नमस्ते") ||
                lower.contains("नमस्कार") || lower.contains("प्रणाम") ->
                randomLocalReply(R.array.reply_greetings)
            lower.contains("time") || lower.contains("samay") || lower.contains("समय") ->
                getString(
                    R.string.reply_time,
                    SimpleDateFormat("hh:mm a", voiceLanguage.locale).format(Date())
                )
            lower.contains("date") || lower.contains("tareekh") || lower.contains("तारीख") ->
                getString(
                    R.string.reply_date,
                    SimpleDateFormat("EEEE, MMMM d, yyyy", voiceLanguage.locale).format(Date())
                )
            else -> getString(R.string.reply_unknown_command)
        }
        speakReply(reply, phrase)
    }

    private fun randomLocalReply(arrayRes: Int): String =
        resources.getStringArray(arrayRes).random()

    private fun speakReply(reply: String, phrase: String? = null) {
        statusText.text = if (phrase == null) {
            getString(R.string.status_reply, reply)
        } else {
            getString(R.string.status_conversation, phrase, reply)
        }
        speakOffline(reply)
    }

    private fun showStatus(message: String) {
        statusText.text = message
        speakOffline(message)
    }

    private fun speakOffline(message: String) {
        when (offlineTtsAvailable) {
            true -> tts?.speak(
                message,
                TextToSpeech.QUEUE_FLUSH,
                Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.85f)
                },
                "cru_reply"
            )
            false -> Toast.makeText(
                this,
                R.string.status_tts_offline_unavailable,
                Toast.LENGTH_LONG
            ).show()
            null -> Unit
        }
    }

    private fun showFloatingAssistant() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            showStatus(getString(R.string.status_pip_unavailable))
            return
        }
        enterPictureInPictureMode(
            PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
        )
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        normalContentGroup.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        pipContent.visibility = if (isInPictureInPictureMode) View.VISIBLE else View.GONE
    }

    private fun sendMediaKey(keyCode: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
        speakReply(getString(R.string.reply_media_command))
    }

    private fun changeVolume(direction: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
        speakReply(getString(R.string.reply_volume_changed))
    }

    private fun setFlashlight(enabled: Boolean) {
        try {
            val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cameraManager.cameraIdList.firstOrNull()
            if (cameraId == null) {
                speakReply(getString(R.string.status_flashlight_unavailable))
                return
            }
            cameraManager.setTorchMode(cameraId, enabled)
            speakReply(
                getString(
                    if (enabled) R.string.reply_flashlight_on else R.string.reply_flashlight_off
                )
            )
        } catch (_: Exception) {
            speakReply(getString(R.string.status_flashlight_unavailable))
        }
    }

    private fun openIntent(intent: Intent) {
        speakReply(getString(R.string.reply_opening))
        launchUserFacingIntent(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openKnownApp(vararg packageNames: String) {
        for (packageName in packageNames) {
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                openIntent(it)
                return
            }
        }
        speakReply(getString(R.string.status_app_not_found, "that app"))
    }

    private fun searchWeb(query: String) {
        val uri = android.net.Uri.parse(
            "https://www.google.com/search?q=" + android.net.Uri.encode(query)
        )
        openIntent(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun searchYouTube(query: String) {
        val uri = android.net.Uri.parse(
            "https://www.youtube.com/results?search_query=" + android.net.Uri.encode(query)
        )
        openIntent(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun openMap(destination: String) {
        val uri = if (destination.isBlank()) {
            android.net.Uri.parse("geo:0,0?q=")
        } else {
            android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(destination))
        }
        openIntent(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun openWeather(city: String) {
        val query = if (city.isBlank()) "weather today" else "weather in " + city
        val uri = android.net.Uri.parse(
            "https://www.google.com/search?q=" + android.net.Uri.encode(query)
        )
        openIntent(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun bookCab(destination: String) {
        val uri = if (destination.isBlank()) {
            android.net.Uri.parse("https://m.uber.com/")
        } else {
            android.net.Uri.parse(
                "https://www.google.com/maps/search/?api=1&query=" +
                    android.net.Uri.encode(destination)
            )
        }
        openIntent(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun setVolume(level: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (level.coerceIn(0, 100) * max / 100)
        audioManager.setStreamVolume(
            AudioManager.STREAM_MUSIC,
            target,
            AudioManager.FLAG_SHOW_UI
        )
        speakReply(getString(R.string.reply_volume_changed))
    }

    private fun addReminder(task: String, time: String?) {
        val taskTitle = task.trim().ifBlank { getString(R.string.reply_reminder) }
        val parsedTime = parseReminderTime(time)
        val intent = if (parsedTime != null) {
            Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(android.provider.AlarmClock.EXTRA_HOUR, parsedTime.first)
                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, parsedTime.second)
                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, taskTitle)
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
            }
        } else {
            Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, taskTitle)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, System.currentTimeMillis() + 3_600_000)
                putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
            }
        }
        openIntent(intent)
    }

    private fun parseReminderTime(time: String?): Pair<Int, Int>? {
        if (time.isNullOrBlank()) return null
        val match = Regex(
            "(\\d{1,2})(?:[:.](\\d{1,2}))?\\s*(am|pm|baje|बजे)?",
            RegexOption.IGNORE_CASE
        ).find(time) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val period = match.groupValues[3].lowercase(Locale.ROOT)
        if (period == "pm" && hour < 12) hour += 12
        if (period == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    private fun setAlarm(hour: Int?, minute: Int?, label: String?) {
        val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
        if (hour != null) intent.putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour)
        if (minute != null) intent.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minute)
        if (!label.isNullOrBlank()) intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
        intent.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
        openIntent(intent)
    }

    private fun setTimer(seconds: Int, label: String?) {
        val intent = Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
            .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
        if (!label.isNullOrBlank()) {
            intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
        }
        openIntent(intent)
    }

    private fun openApp(requestedName: String) {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { resolveInfo ->
                val label = resolveInfo.loadLabel(packageManager).toString()
                Triple(label, resolveInfo.activityInfo.packageName, label.lowercase(Locale.ROOT))
            }
            .distinctBy { it.second }
        val target = apps.firstOrNull { it.third == requestedName.lowercase(Locale.ROOT) }
            ?: apps.firstOrNull { it.third.contains(requestedName.lowercase(Locale.ROOT)) }

        if (target == null) {
            speakReply(getString(R.string.status_app_not_found, requestedName))
            return
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(target.second)
        if (launchIntent == null) {
            speakReply(getString(R.string.status_app_not_found, requestedName))
            return
        }
        speakReply(getString(R.string.status_opening_app, target.first))
        launchUserFacingIntent(launchIntent)
    }

    private fun getBatteryStatus(): String {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery == null) return getString(R.string.status_battery_unavailable)

        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percentage = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val state = when (battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.battery_charging)
            BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.battery_full)
            BatteryManager.BATTERY_STATUS_DISCHARGING -> getString(R.string.battery_discharging)
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> getString(R.string.battery_not_charging)
            else -> getString(R.string.battery_status_unknown)
        }
        return if (percentage >= 0) {
            getString(R.string.reply_battery, percentage, state)
        } else {
            getString(R.string.reply_battery_without_level, state)
        }
    }

    private fun handleContactCommand(command: OfflineCommand) {
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingContactCommand = command
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_CONTACTS),
                PERMISSIONS_REQUEST_CONTACTS
            )
            showStatus(getString(R.string.status_contacts_permission))
            return
        }

        val requestedName = when (command) {
            is OfflineCommand.CallContact -> command.name
            is OfflineCommand.TextContact -> command.name
            else -> return
        }
        val contacts = try {
            findContacts(requestedName)
        } catch (exception: SecurityException) {
            showStatus(getString(R.string.status_contacts_denied))
            return
        }
        when {
            contacts.isEmpty() -> speakReply(getString(R.string.status_contact_not_found, requestedName))
            contacts.size == 1 -> confirmContactAction(command, contacts.single())
            else -> {
                val options = contacts.map { "${it.name} — ${it.number}" }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(R.string.title_choose_contact)
                    .setItems(options) { _, index ->
                        confirmContactAction(command, contacts[index])
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
        }
    }

    private fun findContacts(requestedName: String): List<Contact> {
        val contacts = mutableListOf<Contact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? ESCAPE '\\'"
        val escapedName = requestedName
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val selectionArgs = arrayOf("%$escapedName%")
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn).orEmpty()
                val number = cursor.getString(numberColumn).orEmpty()
                if (number.isNotBlank()) contacts.add(Contact(name, number))
            }
        }
        return contacts.distinctBy { it.name to it.number }
    }

    private fun confirmContactAction(command: OfflineCommand, contact: Contact) {
        when (command) {
            is OfflineCommand.CallContact -> {
                AlertDialog.Builder(this)
                    .setTitle(R.string.title_confirm_call)
                    .setMessage(getString(R.string.confirm_call, contact.name, contact.number))
                    .setNegativeButton(R.string.action_cancel, null)
                    .setPositiveButton(R.string.action_continue) { _, _ ->
                        val dialIntent = Intent(Intent.ACTION_DIAL).apply {
                            data = android.net.Uri.fromParts("tel", contact.number, null)
                        }
                        launchUserFacingIntent(dialIntent)
                    }
                    .show()
            }
            is OfflineCommand.TextContact -> {
                if (command.message.isBlank()) {
                    requestMessageText(contact)
                } else {
                    confirmText(contact, command.message)
                }
            }
            else -> Unit
        }
    }

    private fun requestMessageText(contact: Contact) {
        val input = EditText(this).apply { hint = getString(R.string.hint_message) }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_message_contact, contact.name))
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_continue) { _, _ ->
                val message = input.text.toString().trim()
                if (message.isBlank()) {
                    showStatus(getString(R.string.status_message_empty))
                } else {
                    confirmText(contact, message)
                }
            }
            .show()
    }

    private fun confirmText(contact: Contact, message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.title_confirm_text)
            .setMessage(getString(R.string.confirm_text, contact.name, contact.number, message))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_continue) { _, _ ->
                val smsIntent = Intent(
                    Intent.ACTION_SENDTO,
                    android.net.Uri.fromParts("smsto", contact.number, null)
                ).putExtra("sms_body", message)
                launchUserFacingIntent(smsIntent)
            }
            .show()
    }

    private fun launchUserFacingIntent(intent: Intent) {
        try {
            startActivity(intent)
        } catch (exception: ActivityNotFoundException) {
            showStatus(getString(R.string.status_action_error, exception.message.orEmpty()))
        } catch (exception: SecurityException) {
            showStatus(getString(R.string.status_action_error, exception.message.orEmpty()))
        }
    }

    private fun lockScreen() {
        if (!devicePolicyManager.isAdminActive(deviceAdminComponent)) {
            speakReply(getString(R.string.status_enable_screen_lock))
            return
        }
        try {
            speakReply(getString(R.string.reply_locking_screen))
            devicePolicyManager.lockNow()
        } catch (exception: SecurityException) {
            showStatus(getString(R.string.status_action_error, exception.message.orEmpty()))
        }
    }

    private fun requestDeviceAdmin() {
        if (devicePolicyManager.isAdminActive(deviceAdminComponent)) {
            showStatus(getString(R.string.status_screen_lock_enabled))
            updateAdminButton()
            return
        }
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, deviceAdminComponent)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_explanation))
        }
        launchUserFacingIntent(intent)
    }

    private fun updateAdminButton() {
        if (!::adminButton.isInitialized) return
        val enabled = devicePolicyManager.isAdminActive(deviceAdminComponent)
        adminButton.isEnabled = !enabled
        adminButton.text = getString(
            if (enabled) R.string.action_screen_lock_enabled else R.string.action_enable_screen_lock
        )
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(BackgroundListeningState.ACTIVITY_VISIBLE_KEY, true)
            .apply()
        if (!wakeReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                wakeReceiver,
                IntentFilter(WakeWordService.ACTION_WAKE_DETECTED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            wakeReceiverRegistered = true
        }
        if (::adminButton.isInitialized) updateAdminButton()
        if (::backgroundListeningSwitch.isInitialized && !pendingBackgroundStart) {
            setBackgroundSwitchChecked(isBackgroundListeningActive())
        }
        if (
            ::statusText.isInitialized &&
            model == null &&
            !isModelLoading &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED &&
            statusText.text == getString(R.string.status_permission_required)
        ) {
            initModel()
        }
        resumePendingWork()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
    }

    override fun onPause() {
        isActivityResumed = false
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(BackgroundListeningState.ACTIVITY_VISIBLE_KEY, false)
            .apply()
        if (wakeReceiverRegistered) {
            unregisterReceiver(wakeReceiver)
            wakeReceiverRegistered = false
        }
        if (isListening && !isInPictureInPictureMode) stopListening()
        super.onPause()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            PERMISSIONS_REQUEST_RECORD_AUDIO -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    initModel()
                } else {
                    pendingBackgroundStart = false
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                        .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
                        .apply()
                    setBackgroundSwitchChecked(false)
                    statusText.text = getString(R.string.status_permission_required)
                    speakButton.isEnabled = true
                }
            }
            PERMISSIONS_REQUEST_NOTIFICATIONS -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    if (pendingBackgroundStart && backgroundListeningSwitch.isChecked) {
                        enableBackgroundListening()
                    }
                } else {
                    pendingBackgroundStart = false
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                        .remove(RESUME_BACKGROUND_AFTER_LANGUAGE_CHANGE_KEY)
                        .apply()
                    setBackgroundSwitchChecked(false)
                    statusText.text = getString(R.string.status_notification_permission_required)
                }
            }
            PERMISSIONS_REQUEST_CONTACTS -> {
                val command = pendingContactCommand
                pendingContactCommand = null
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && command != null) {
                    handleContactCommand(command)
                } else {
                    showStatus(getString(R.string.status_contacts_denied))
                }
            }
        }
    }

    override fun onDestroy() {
        releaseSpeechService()
        model?.close()
        model = null
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
