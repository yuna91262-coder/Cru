package com.example.cru

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class OfflineAiActivity : AppCompatActivity(), RecognitionListener, TextToSpeech.OnInitListener {
    companion object {
        private const val MODEL_NAME = "Qwen3-0.6B.litertlm"
        private const val MAX_MODEL_BYTES = 10L * 1024 * 1024 * 1024
        private const val PREFERENCES_NAME = "cru_preferences"
        private const val VOICE_LANGUAGE_KEY = "voice_language"
        private const val AI_SPEECH_RATE_KEY = "ai_speech_rate_step"
        private const val DEFAULT_SPEECH_RATE_STEP = 4
        private const val MIN_SPEECH_RATE = 0.8f
        private const val SPEECH_RATE_STEP = 0.1f
        private const val MODEL_URL =
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/dd97997951bb15a2a71f539ba17f604707c0b11a/Qwen3-0.6B.litertlm"
        private const val MODEL_SYSTEM_INSTRUCTION =
            "You are Cru, a friendly, patient offline assistant. " +
                "Try to understand typos, incomplete sentences, and informal or mixed-language " +
                "messages. Reply in the same language as the user when possible, including Hindi " +
                "and Hinglish. Use simple everyday words and short sentences. " +
                "For a complicated explanation, start with a one-sentence summary, then give " +
                "a few simple steps. Keep replies concise and easy to understand when spoken; " +
                "avoid tables, markdown, and unusual symbols. If a request is unclear, ask one " +
                "kind, specific question " +
                "instead of guessing. Be honest when you do not know something. " +
                "You are running entirely on the user's device without internet access. " +
                "Do not claim to perform device actions; the user can use Cru's voice commands for those."
    }

    private lateinit var aiStatus: TextView
    private lateinit var aiProgress: ProgressBar
    private lateinit var modelActions: View
    private lateinit var aiAvatar: AssistantAvatarView
    private lateinit var chatMessages: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var aiPrompt: EditText
    private lateinit var aiSendButton: MaterialButton
    private lateinit var aiMicButton: MaterialButton
    private lateinit var speakRepliesSwitch: SwitchMaterial
    private lateinit var speechRateSeekBar: SeekBar
    private lateinit var speechRateLabel: TextView
    private lateinit var speechVoiceStatus: TextView
    private lateinit var downloadModelButton: MaterialButton
    private lateinit var importModelButton: MaterialButton
    private val worker = Executors.newSingleThreadExecutor()
    private val cancelDownload = AtomicBoolean(false)
    private val resultHandledThisSession = AtomicBoolean(false)
    @Volatile
    private var destroyed = false
    @Volatile
    private var engine: Engine? = null
    @Volatile
    private var conversation: Conversation? = null
    @Volatile
    private var speechModel: Model? = null
    private var speechService: SpeechService? = null
    private var isListening = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRate = 1.2f
    private val modelFile: File
        get() = File(File(filesDir, "offline-ai"), MODEL_NAME)

    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startVoiceInput()
            else aiStatus.text = getString(R.string.status_permission_required)
        }

    private val importModelLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importModel(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_offline_ai)
        aiStatus = findViewById(R.id.aiStatus)
        aiProgress = findViewById(R.id.aiProgress)
        modelActions = findViewById(R.id.modelActions)
        aiAvatar = findViewById(R.id.aiAvatar)
        chatMessages = findViewById(R.id.chatMessages)
        chatScroll = findViewById(R.id.chatScroll)
        aiPrompt = findViewById(R.id.aiPrompt)
        aiSendButton = findViewById(R.id.aiSendButton)
        aiMicButton = findViewById(R.id.aiMicButton)
        speakRepliesSwitch = findViewById(R.id.speakRepliesSwitch)
        speechRateSeekBar = findViewById(R.id.speechRateSeekBar)
        speechRateLabel = findViewById(R.id.speechRateLabel)
        speechVoiceStatus = findViewById(R.id.speechVoiceStatus)
        downloadModelButton = findViewById(R.id.downloadModelButton)
        importModelButton = findViewById(R.id.importModelButton)
        val savedRateStep = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getInt(AI_SPEECH_RATE_KEY, DEFAULT_SPEECH_RATE_STEP)
            .coerceIn(0, speechRateSeekBar.max)
        speechRateSeekBar.progress = savedRateStep
        updateSpeechRate(savedRateStep)
        speechRateSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                updateSpeechRate(progress)
                if (fromUser) {
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                        .edit()
                        .putInt(AI_SPEECH_RATE_KEY, progress)
                        .apply()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        tts = TextToSpeech(this, this)

        downloadModelButton.setOnClickListener { confirmModelDownload() }
        importModelButton.setOnClickListener {
            importModelLauncher.launch(arrayOf("application/octet-stream", "*/*"))
        }
        aiMicButton.setOnClickListener {
            if (isListening) stopVoiceInput()
            else if (
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                startVoiceInput()
            } else {
                microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        aiSendButton.setOnClickListener { sendPrompt() }
        aiPrompt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendPrompt()
                true
            } else {
                false
            }
        }

        if (modelFile.isFile && modelFile.length() > 0) {
            initializeModel()
        } else {
            updateModelState(getString(R.string.status_ai_model_missing))
        }
    }

    override fun onInit(status: Int) {
        val engine = tts
        if (status == TextToSpeech.SUCCESS && engine != null) {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    runOnUiThread { if (!destroyed) aiAvatar.setSpeaking(true) }
                }

                override fun onDone(utteranceId: String?) {
                    runOnUiThread { if (!destroyed) aiAvatar.setSpeaking(false) }
                }

                override fun onError(utteranceId: String?) {
                    runOnUiThread { if (!destroyed) aiAvatar.setSpeaking(false) }
                }
            })
            val languageKey = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                .getString(VOICE_LANGUAGE_KEY, null)
            val preferredLanguage = if (languageKey == "hindi") "hi" else "en"
            val voices = engine.voices.orEmpty()
            val voice = voices.minWithOrNull(
                compareBy<Voice>(
                    { if (it.locale.language == preferredLanguage) 0 else 1 },
                    { if (it.isNetworkConnectionRequired) 1 else 0 },
                    { -it.quality },
                    { it.latency }
                )
            )
            ttsReady = if (voice != null) {
                engine.voice = voice
                true
            } else {
                val locale =
                    if (preferredLanguage == "hi") Locale("hi", "IN") else Locale("en", "IN")
                engine.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
            }
            engine.setSpeechRate(speechRate)
            runOnUiThread {
                if (!destroyed) {
                    speechVoiceStatus.setText(
                        if (ttsReady) R.string.status_ai_tts_ready
                        else R.string.status_ai_tts_unavailable
                    )
                }
            }
        } else {
            ttsReady = false
            runOnUiThread {
                if (!destroyed) {
                    speechVoiceStatus.setText(R.string.status_ai_tts_unavailable)
                }
            }
        }
    }

    private fun updateSpeechRate(progress: Int) {
        speechRate = MIN_SPEECH_RATE + progress * SPEECH_RATE_STEP
        speechRateLabel.text = getString(R.string.label_ai_speech_speed, speechRate)
        speechRateSeekBar.contentDescription = speechRateLabel.text
        if (ttsReady) tts?.setSpeechRate(speechRate)
    }

    private fun confirmModelDownload() {
        AlertDialog.Builder(this)
            .setTitle(R.string.title_download_ai_model)
            .setMessage(R.string.message_download_ai_model)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_download) { _, _ -> downloadModel() }
            .show()
    }

    private fun downloadModel() {
        val directory = modelFile.parentFile
        if (directory == null || (!directory.exists() && !directory.mkdirs())) {
            updateModelState(getString(R.string.status_ai_storage_error))
            return
        }
        setBusy(true)
        cancelDownload.set(false)
        aiStatus.text = getString(R.string.status_ai_downloading_unknown)
        worker.execute {
            val partialFile = File(directory, "$MODEL_NAME.part")
            try {
                val connection = URL(MODEL_URL).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 20_000
                    connection.readTimeout = 120_000
                    connection.instanceFollowRedirects = true
                    connection.connect()
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IOException(
                            getString(
                                R.string.status_ai_download_http_error,
                                connection.responseCode
                            )
                        )
                    }
                    val expectedBytes = connection.contentLengthLong
                    if (expectedBytes > MAX_MODEL_BYTES) {
                        throw IOException(getString(R.string.status_ai_model_too_large))
                    }
                    if (expectedBytes > 0 && expectedBytes > directory.usableSpace) {
                        throw IOException(getString(R.string.status_ai_storage_space))
                    }
                    runOnUiThread {
                        if (!destroyed && expectedBytes > 0) {
                            aiStatus.text = getString(R.string.status_ai_downloading, 0)
                        }
                    }
                    connection.inputStream.use { input ->
                        FileOutputStream(partialFile).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var copied = 0L
                            var lastUpdate = 0L
                            while (true) {
                                if (cancelDownload.get()) {
                                    throw IOException(getString(R.string.status_ai_download_cancelled))
                                }
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (copied + count > MAX_MODEL_BYTES) {
                                    throw IOException(getString(R.string.status_ai_model_too_large))
                                }
                                if (directory.usableSpace < count) {
                                    throw IOException(getString(R.string.status_ai_storage_space))
                                }
                                output.write(buffer, 0, count)
                                copied += count
                                val now = System.currentTimeMillis()
                                if (expectedBytes > 0 && now - lastUpdate >= 400) {
                                    lastUpdate = now
                                    val percent =
                                        (copied * 100 / expectedBytes).toInt().coerceIn(0, 100)
                                    runOnUiThread {
                                        if (!destroyed) {
                                            aiStatus.text =
                                                getString(R.string.status_ai_downloading, percent)
                                        }
                                    }
                                }
                            }
                            output.fd.sync()
                            if (copied == 0L) {
                                throw IOException(getString(R.string.status_ai_empty_download))
                            }
                            if (expectedBytes > 0 && copied != expectedBytes) {
                                throw IOException(
                                    getString(
                                        R.string.status_ai_download_size_error,
                                        copied,
                                        expectedBytes
                                    )
                                )
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                if (!partialFile.renameTo(modelFile)) {
                    throw IOException(getString(R.string.status_ai_storage_error))
                }
                runOnUiThread { if (!destroyed) initializeModel() }
            } catch (exception: Exception) {
                partialFile.delete()
                runOnUiThread {
                    if (!destroyed) {
                        setBusy(false)
                        updateModelState(
                            getString(
                                R.string.status_ai_download_error,
                                exception.message ?: getString(R.string.status_unknown_error)
                            )
                        )
                    }
                }
            }
        }
    }

    private fun importModel(uri: Uri) {
        val directory = modelFile.parentFile
        if (directory == null || (!directory.exists() && !directory.mkdirs())) {
            updateModelState(getString(R.string.status_ai_storage_error))
            return
        }
        setBusy(true)
        worker.execute {
            val partialFile = File(directory, "$MODEL_NAME.part")
            try {
                val displayName = contentResolver.query(
                    uri,
                    arrayOf(
                        android.provider.OpenableColumns.DISPLAY_NAME,
                        android.provider.OpenableColumns.SIZE
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val sizeIndex =
                            cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                            cursor.getLong(sizeIndex)
                        } else {
                            -1L
                        }
                        if (size > MAX_MODEL_BYTES) {
                            throw IOException(getString(R.string.status_ai_model_too_large))
                        }
                        cursor.getString(
                            cursor.getColumnIndexOrThrow(
                                android.provider.OpenableColumns.DISPLAY_NAME
                            )
                        )
                    } else {
                        null
                    }
                }
                if (displayName?.endsWith(".litertlm", ignoreCase = true) != true) {
                    throw IOException(getString(R.string.status_ai_import_invalid))
                }
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(partialFile).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var copied = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (copied + count > MAX_MODEL_BYTES) {
                                throw IOException(getString(R.string.status_ai_model_too_large))
                            }
                            if (directory.usableSpace < count) {
                                throw IOException(getString(R.string.status_ai_storage_space))
                            }
                            output.write(buffer, 0, count)
                            copied += count
                        }
                        output.fd.sync()
                    }
                } ?: throw IOException(getString(R.string.status_ai_import_error))
                if (partialFile.length() == 0L) {
                    throw IOException(getString(R.string.status_ai_import_invalid))
                }
                if (modelFile.exists() && !modelFile.delete()) {
                    throw IOException(getString(R.string.status_ai_storage_error))
                }
                if (!partialFile.renameTo(modelFile)) {
                    throw IOException(getString(R.string.status_ai_storage_error))
                }
                runOnUiThread { if (!destroyed) initializeModel() }
            } catch (exception: Exception) {
                partialFile.delete()
                runOnUiThread {
                    if (!destroyed) {
                        setBusy(false)
                        updateModelState(
                            getString(
                                R.string.status_ai_import_error_detail,
                                exception.message ?: getString(R.string.status_unknown_error)
                            )
                        )
                    }
                }
            }
        }
    }

    private fun initializeModel() {
        setBusy(true)
        aiStatus.text = getString(R.string.status_ai_loading)
        worker.execute {
            var newEngine: Engine? = null
            var newConversation: Conversation? = null
            try {
                newEngine = Engine(
                    EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = cacheDir.absolutePath
                    )
                )
                newEngine.initialize()
                newConversation = newEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(MODEL_SYSTEM_INSTRUCTION),
                        maxOutputToken = 512
                    )
                )
                engine = newEngine
                conversation = newConversation
                runOnUiThread {
                    if (!destroyed) {
                        setBusy(false)
                        modelActions.visibility = View.GONE
                        aiStatus.text = getString(R.string.status_ai_ready)
                        aiSendButton.isEnabled = true
                    }
                }
            } catch (exception: Exception) {
                newConversation?.close()
                newEngine?.let { loadedEngine ->
                    if (loadedEngine.isInitialized()) loadedEngine.close()
                }
                runOnUiThread {
                    if (!destroyed) {
                        setBusy(false)
                        modelActions.visibility = View.VISIBLE
                        updateModelState(
                            getString(
                                R.string.status_ai_model_error,
                                exception.message ?: getString(R.string.status_unknown_error)
                            )
                        )
                    }
                }
            }
        }
    }

    private fun sendPrompt() {
        val prompt = aiPrompt.text.toString().trim()
        if (prompt.isEmpty()) return
        if (isListening) stopVoiceInput()
        aiPrompt.text.clear()
        addMessage(getString(R.string.label_you), prompt, true)
        val activeConversation = conversation
        setBusy(true)
        aiStatus.text = getString(R.string.status_ai_thinking)
        worker.execute {
            try {
                val modelAnswer = activeConversation
                    ?.sendMessage(Message.user(prompt))
                    ?.contents
                    ?.toString()
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
                val answer = modelAnswer ?: answerWithoutModel(prompt)
                runOnUiThread {
                    if (!destroyed) {
                        addMessage(getString(R.string.app_name), answer, false)
                        setBusy(false)
                        if (ttsReady && speakRepliesSwitch.isChecked) {
                            tts?.speak(
                                answer,
                                TextToSpeech.QUEUE_FLUSH,
                                null,
                                "cru_ai_reply"
                            )
                        }
                        aiStatus.text = getString(
                            if (modelAnswer == null) {
                                R.string.status_ai_fallback_ready
                            } else {
                                R.string.status_ai_ready
                            }
                        )
                    }
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    if (!destroyed) {
                        setBusy(false)
                        aiStatus.text = getString(
                            R.string.status_ai_response_error,
                            exception.message ?: getString(R.string.status_unknown_error)
                        )
                    }
                }
            }
        }
    }

    private fun startVoiceInput() {
        if (isListening) return
        aiMicButton.isEnabled = false
        aiStatus.text = getString(R.string.status_listening)
        val languageKey = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getString(VOICE_LANGUAGE_KEY, "english")
        val directoryName = if (languageKey == "hindi") {
            "vosk-model-small-hi-0.22"
        } else {
            "vosk-model-small-en-in-0.4"
        }
        val modelDirectory = File(filesDir, directoryName)
        worker.execute {
            try {
                val loadedModel = speechModel ?: if (
                    modelDirectory.isDirectory && File(modelDirectory, "am/final.mdl").exists()
                ) {
                    Model(modelDirectory.absolutePath).also { speechModel = it }
                } else {
                    throw IOException(getString(R.string.status_ai_voice_model_missing))
                }
                runOnUiThread {
                    if (!destroyed) {
                        try {
                            val recognizer = Recognizer(loadedModel, 16_000.0f)
                            speechService = SpeechService(recognizer, 16_000.0f)
                            resultHandledThisSession.set(false)
                            speechService?.startListening(this)
                            isListening = true
                            aiAvatar.setListening(true)
                            aiMicButton.text = getString(R.string.action_stop)
                            aiMicButton.isEnabled = true
                            aiStatus.text = getString(R.string.status_listening)
                        } catch (exception: IOException) {
                            releaseSpeechService()
                            aiMicButton.isEnabled = true
                            aiStatus.text = getString(
                                R.string.status_start_error,
                                exception.message ?: getString(R.string.status_unknown_error)
                            )
                        }
                    }
                }
            } catch (exception: Exception) {
                runOnUiThread {
                    if (!destroyed) {
                        aiMicButton.isEnabled = true
                        aiStatus.text = getString(
                            R.string.status_ai_voice_error,
                            exception.message ?: getString(R.string.status_unknown_error)
                        )
                    }
                }
            }
        }
    }

    private fun stopVoiceInput() {
        isListening = false
        aiAvatar.setListening(false)
        releaseSpeechService()
        aiMicButton.text = getString(R.string.action_voice_input)
        aiStatus.text = getString(R.string.status_ai_ready)
    }

    private fun releaseSpeechService() {
        val service = speechService
        speechService = null
        service?.stop()
        service?.shutdown()
    }

    override fun onPartialResult(hypothesis: String?) {
        val partial = parseRecognizedText(hypothesis, "partial")
        if (partial.isNotBlank()) {
            runOnUiThread {
                if (!destroyed && isListening) {
                    aiPrompt.setText(partial)
                    aiPrompt.setSelection(aiPrompt.text.length)
                }
            }
        }
    }

    override fun onResult(hypothesis: String?) {
        val text = parseRecognizedText(hypothesis, "text")
        if (text.isNotBlank() && resultHandledThisSession.compareAndSet(false, true)) {
            runOnUiThread {
                if (!destroyed) {
                    aiPrompt.setText(text)
                    aiPrompt.setSelection(aiPrompt.text.length)
                    stopVoiceInput()
                }
            }
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        onResult(hypothesis)
        runOnUiThread {
            if (!destroyed && isListening) stopVoiceInput()
        }
    }

    override fun onError(exception: Exception?) {
        runOnUiThread {
            if (!destroyed) {
                stopVoiceInput()
                aiStatus.text = getString(
                    R.string.status_ai_voice_error,
                    exception?.message ?: getString(R.string.status_unknown_error)
                )
            }
        }
    }

    override fun onTimeout() {
        runOnUiThread {
            if (!destroyed && isListening) stopVoiceInput()
        }
    }

    private fun parseRecognizedText(hypothesis: String?, key: String): String =
        try {
            JSONObject(hypothesis.orEmpty()).optString(key).trim()
        } catch (_: Exception) {
            ""
        }

    private fun answerWithoutModel(prompt: String): String {
        val normalized = prompt.lowercase(Locale.ROOT)
        return when {
            normalized == "hi" || normalized == "hello" ||
                normalized.startsWith("hey") || normalized.contains("नमस्ते") ||
                normalized.contains("नमस्कार") || normalized.contains("namaste") ->
                resources.getStringArray(R.array.reply_greetings).random()
            normalized.contains("how are you") || normalized.contains("kaise ho") ||
                normalized.contains("कैसे हो") || normalized.contains("कैसी हो") ->
                resources.getStringArray(R.array.reply_how_are_you).random()
            normalized.contains("who are you") || normalized.contains("your name") ||
                normalized.contains("तुम कौन हो") || normalized.contains("आप कौन हैं") ||
                normalized.contains("tum kaun ho") ->
                getString(R.string.reply_identity, getString(R.string.app_name))
            normalized == "help" || normalized.contains("what can you do") ||
                normalized.contains("how can you help") || normalized.contains("क्या कर सकते हो") ||
                normalized.contains("क्या कर सकती हो") || normalized.contains("मदद करो") ->
                getString(R.string.reply_capabilities)
            normalized.contains("tell me a joke") || normalized == "joke" ||
                normalized.contains("चुटकुला सुनाओ") || normalized.contains("joke sunao") ->
                getString(R.string.reply_joke)
            normalized.contains("time") || normalized.contains("समय") ||
                normalized.contains("samay") ->
                getString(
                    R.string.reply_time,
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
                )
            normalized.contains("date") || normalized.contains("तारीख") ||
                normalized.contains("tareekh") ->
                getString(
                    R.string.reply_date,
                    DateFormat.getDateInstance(DateFormat.FULL).format(Date())
                )
            normalized.contains("thank you") || normalized == "thanks" ||
                normalized.contains("धन्यवाद") || normalized.contains("शुक्रिया") ->
                resources.getStringArray(R.array.reply_thanks).random()
            else -> getString(R.string.status_ai_basic_reply)
        }
    }

    private fun addMessage(label: String, message: String, fromUser: Boolean) {
        val view = TextView(this).apply {
            text = getString(R.string.format_ai_message, label, message)
            textSize = 16f
            setTextColor(getColor(R.color.cru_text))
            setPadding(16, 12, 16, 12)
            background = getDrawable(
                if (fromUser) R.drawable.status_glow else R.drawable.pip_background
            )
        }
        val spacing = (12 * resources.displayMetrics.density).toInt()
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = spacing
        }
        chatMessages.addView(view, params)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateModelState(message: String) {
        setBusy(false)
        aiStatus.text = message
        modelActions.visibility = View.VISIBLE
    }

    private fun setBusy(busy: Boolean) {
        aiProgress.visibility = if (busy) View.VISIBLE else View.GONE
        downloadModelButton.isEnabled = !busy
        importModelButton.isEnabled = !busy
        aiSendButton.isEnabled = !busy
        aiMicButton.isEnabled = !busy
    }

    override fun onDestroy() {
        destroyed = true
        cancelDownload.set(true)
        releaseSpeechService()
        aiAvatar.setListening(false)
        aiAvatar.setSpeaking(false)
        tts?.stop()
        tts?.shutdown()
        tts = null
        worker.execute {
            val loadedConversation = conversation
            conversation = null
            try {
                loadedConversation?.close()
            } finally {
                engine?.close()
                engine = null
                speechModel?.close()
                speechModel = null
            }
        }
        worker.shutdown()
        super.onDestroy()
    }
}
