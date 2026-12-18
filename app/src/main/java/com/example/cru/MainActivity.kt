package com.example.cru

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity(), RecognitionListener, TextToSpeech.OnInitListener {

    companion object {
        private const val PERMISSIONS_REQUEST_RECORD_AUDIO = 1
        private const val MODEL_DIRECTORY_NAME = "vosk-model-small-en-in-0.4"
        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    }

    private lateinit var statusText: TextView
    private lateinit var speakButton: MaterialButton
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var tts: TextToSpeech? = null
    private var isListening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        LibVosk.setLogLevel(LogLevel.INFO)

        statusText = findViewById(R.id.statusText)
        speakButton = findViewById(R.id.speakButton)
        statusText.text = getString(R.string.status_initializing)
        tts = TextToSpeech(this, this)

        speakButton.setOnClickListener {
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
        val modelDirectory = File(filesDir, MODEL_DIRECTORY_NAME)
        val modelReady = modelDirectory.isDirectory && File(modelDirectory, "am/final.mdl").exists()

        if (modelReady) {
            loadModel(modelDirectory)
            return
        }

        statusText.text = getString(R.string.status_model_download)
        speakButton.isEnabled = false
        Thread {
            try {
                val archive = File(cacheDir, "$MODEL_DIRECTORY_NAME.zip")
                val connection = URL(MODEL_URL).openConnection() as HttpURLConnection
                connection.connectTimeout = 20_000
                connection.readTimeout = 60_000
                connection.instanceFollowRedirects = true
                connection.connect()

                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("Model download failed: HTTP ${connection.responseCode}")
                }

                connection.inputStream.use { input ->
                    FileOutputStream(archive).use { output ->
                        input.copyTo(output)
                    }
                }

                val extractedDirectory = File(filesDir, "vosk-model-extracted")
                if (extractedDirectory.exists()) extractedDirectory.deleteRecursively()
                extractedDirectory.mkdirs()
                unzipArchive(archive, extractedDirectory)
                archive.delete()

                val extractedModel = File(extractedDirectory, MODEL_DIRECTORY_NAME)
                val readyDirectory = if (
                    extractedModel.isDirectory &&
                    File(extractedModel, "am/final.mdl").exists()
                ) {
                    extractedModel
                } else {
                    extractedDirectory
                }

                if (modelDirectory.exists()) modelDirectory.deleteRecursively()
                if (!readyDirectory.renameTo(modelDirectory)) {
                    throw IOException("Could not prepare the voice model")
                }

                runOnUiThread { loadModel(modelDirectory) }
            } catch (exception: Exception) {
                runOnUiThread {
                    statusText.text = getString(R.string.status_model_error, exception.message)
                    speakButton.isEnabled = false
                }
            }
        }.start()
    }

    private fun loadModel(modelDirectory: File) {
        try {
            model = Model(modelDirectory.absolutePath)
            statusText.text = getString(R.string.status_ready)
            speakButton.isEnabled = true
        } catch (exception: IOException) {
            statusText.text = getString(R.string.status_model_error, exception.message)
            speakButton.isEnabled = false
        }
    }

    private fun unzipArchive(archive: File, destination: File) {
        ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val outputFile = File(destination, entry.name)
                val destinationPath = destination.canonicalFile
                val outputPath = outputFile.canonicalFile
                if (!outputPath.toPath().startsWith(destinationPath.toPath())) {
                    throw IOException("Invalid model archive entry")
                }

                if (entry.isDirectory) {
                    outputFile.mkdirs()
                } else {
                    outputFile.parentFile?.mkdirs()
                    FileOutputStream(outputFile).use { output ->
                        zip.copyTo(output)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun startListening() {
        val loadedModel = model
        if (loadedModel == null) {
            statusText.text = getString(R.string.status_model_loading)
            return
        }
        try {
            val recognizer = Recognizer(loadedModel, 16000.0f)
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            isListening = true
            statusText.text = getString(R.string.status_listening)
            speakButton.text = getString(R.string.action_stop)
        } catch (e: IOException) {
            statusText.text = getString(R.string.status_start_error, e.message)
        }
    }

    private fun stopListening() {
        speechService?.stop()
        speechService = null
        isListening = false
        statusText.text = getString(R.string.status_ready)
        speakButton.text = getString(R.string.action_tap_to_speak)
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
        speakButton.text = getString(R.string.action_tap_to_speak)
    }

    override fun onError(exception: Exception?) {
        statusText.text = getString(R.string.status_error, exception?.message)
        isListening = false
        speakButton.text = getString(R.string.action_tap_to_speak)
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
            lower.contains("hello") || lower.contains("hi") ->
                "Hello! I am Cru, your offline voice assistant."
            lower.contains("time") -> {
                val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                "The current time is $time."
            }
            lower.contains("date") -> {
                val date = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
                "Today is $date."
            }
            else -> "You said: $command"
        }
        statusText.text = getString(R.string.status_conversation, command, reply)
        tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "cru_reply")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSIONS_REQUEST_RECORD_AUDIO) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                initModel()
            } else {
                statusText.text = getString(R.string.status_permission_required)
                speakButton.isEnabled = false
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
