package com.example.cru

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        private const val PERMISSIONS_REQUEST_RECORD_AUDIO = 1
        private const val MODEL_ASSET_PATH = "android-models/vosk-model-small-en-in-0.4"
    }

    private lateinit var statusText: TextView
    private var speakButton: Button? = null
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var tts: TextToSpeech? = null
    private var isListening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        LibVosk.setLogLevel(LogLevel.INFO)

        statusText = findViewById(R.id.statusText)
        val speakBtnId = resources.getIdentifier("speakButton", "id", packageName)
        if (speakBtnId != 0) {
            speakButton = findViewById(speakBtnId)
        }

        statusText.text = "Initializing Cru..."
        tts = TextToSpeech(this, this)

        val tapTarget = speakButton ?: statusText
        tapTarget.setOnClickListener {
            if (isListening) {
                stopListening()
            } else {
                startListening()
            }
        }

        val permissionCheck = ContextCompat.checkSelfPermission(
            applicationContext,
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
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
        }
    }

    private fun initModel() {
        StorageService.unpack(
            this,
            MODEL_ASSET_PATH,
            "model",
            { unpackedModel: Model -&gt;
                this.model = unpackedModel
                statusText.text = "Model loaded. Tap to speak."
            },
            { exception: IOException -&gt;
                statusText.text = "Failed to unpack model: ${exception.message}"
            }
        )
    }

    private fun startListening() {
        val loadedModel = model
        if (loadedModel == null) {
            statusText.text = "Model not ready yet."
            return
        }
        try {
            val recognizer = Recognizer(loadedModel, 16000.0f)
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            isListening = true
            statusText.text = "Listening..."
        } catch (e: IOException) {
            statusText.text = "Error starting mic: ${e.message}"
        }
    }

    private fun stopListening() {
        speechService?.stop()
        speechService = null
        isListening = false
        statusText.text = "Tap to speak."
    }

    override fun onPartialResult(hypothesis: String?) {
        val partial = parseVoskText(hypothesis, "partial")
        if (partial.isNotEmpty()) {
            statusText.text = partial
        }
    }

    override fun onResult(hypothesis: String?) {
        val text = parseVoskText(hypothesis, "text")
        if (text.isNotEmpty()) {
            handleOfflineCommand(text)
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        val text = parseVoskText(hypothesis, "text")
        if (text.isNotEmpty()) {
            handleOfflineCommand(text)
        }
        isListening = false
    }

    override fun onError(exception: Exception?) {
        statusText.text = "Error: ${exception?.message}"
        isListening = false
    }

    override fun onTimeout() {
        stopListening()
    }

    private fun parseVoskText(jsonStr: String?, key: String): String {
        if (jsonStr.isNullOrBlank()) return ""
        return try {
            JSONObject(jsonStr).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun handleOfflineCommand(command: String) {
        val lower = command.lowercase(Locale.getDefault())
        val reply = when {
            lower.contains("hello") || lower.contains("hi") -&gt;
                "Hello! I am Cru, your offline voice assistant."
            lower.contains("time") -&gt; {
                val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                "The current time is $time."
            }
            lower.contains("date") -&gt; {
                val date = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
                "Today is $date."
            }
            else -&gt; "You said: $command"
        }
        statusText.text = "You: $command\nCru: $reply"
        tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "cru_reply")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array&lt;out String&gt;,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSIONS_REQUEST_RECORD_AUDIO) {
            if (grantResults.isNotEmpty() &amp;&amp; grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                initModel()
            } else {
                statusText.text = "Microphone permission is required."
            }
        }
    }

    override fun onDestroy() {
        speechService?.stop()
        speechService?.shutdown()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
