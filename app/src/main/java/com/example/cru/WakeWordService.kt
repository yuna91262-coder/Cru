package com.example.cru

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

object BackgroundListeningState {
    const val PREFERENCES_NAME = "cru_preferences"
    const val ACTIVE_KEY = "background_listening_active"
    const val ACTIVITY_VISIBLE_KEY = "activity_visible"
}

object OfflineWakePhrase {
    private val pattern = Regex(
        "^(?:(?:hey|hi|ok)\\s+|(?:हे|हाय|अरे|ओके)\\s*)?(?:cru|crew|क्रू)(?=$|[\\s,.!?])\\s*[,!.?]*\\s*",
        RegexOption.IGNORE_CASE
    )

    fun commandAfterWake(phrase: String): String? {
        val match = pattern.find(phrase.trim()) ?: return null
        return phrase.trim().substring(match.range.last + 1).trim()
    }
}

class WakeWordService : Service(), RecognitionListener {
    companion object {
        const val ACTION_STOP = "com.example.cru.action.STOP_WAKE_LISTENING"
        const val ACTION_WAKE_DETECTED = "com.example.cru.action.WAKE_DETECTED"
        const val EXTRA_WAKE_COMMAND = "com.example.cru.extra.WAKE_COMMAND"
        const val EXTRA_WAKE_ERROR = "com.example.cru.extra.WAKE_ERROR"

        private const val CHANNEL_BACKGROUND = "cru_background_listening"
        private const val CHANNEL_WAKE = "cru_wake_detected"
        private const val NOTIFICATION_BACKGROUND_ID = 2301
        private const val NOTIFICATION_WAKE_ID = 2302
        private const val VOICE_LANGUAGE_KEY = "voice_language"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val modelExecutor = Executors.newSingleThreadExecutor()
    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var isActive = false
    @Volatile
    private var wakePrefixHeard = false
    private var consecutiveErrors = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (isActive) return START_NOT_STICKY
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        isActive = true
        setBackgroundListeningActive(true)
        val notification = buildBackgroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_BACKGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_BACKGROUND_ID, notification)
        }

        val preferences = getSharedPreferences(BackgroundListeningState.PREFERENCES_NAME, MODE_PRIVATE)
        val languageKey = preferences.getString(VOICE_LANGUAGE_KEY, "english")
        val modelDirectory = File(filesDir, modelDirectoryFor(languageKey))
        if (!File(modelDirectory, "am/final.mdl").isFile) {
            showErrorNotification(localizedString(R.string.status_wake_model_missing))
            stopSelf()
            return START_NOT_STICKY
        }

        modelExecutor.execute {
            try {
                LibVosk.setLogLevel(org.vosk.LogLevel.INFO)
                val loadedModel = Model(modelDirectory.absolutePath)
                mainHandler.post {
                    if (isActive) {
                        model = loadedModel
                        startListening()
                    } else {
                        loadedModel.close()
                    }
                }
            } catch (exception: IOException) {
                mainHandler.post {
                    if (isActive) {
                        showErrorNotification(
                            localizedString(
                                R.string.status_wake_start_error,
                                exception.message ?: localizedString(R.string.status_unknown_error)
                            )
                        )
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onPartialResult(hypothesis: String?) {
        val partial = parseVoskText(hypothesis, "partial")
        if (OfflineWakePhrase.commandAfterWake(partial) != null) {
            wakePrefixHeard = true
        }
    }

    override fun onResult(hypothesis: String?) {
        val phrase = parseVoskText(hypothesis, "text")
        mainHandler.post {
            if (!isActive) return@post
            val command = OfflineWakePhrase.commandAfterWake(phrase)
            if (command != null || wakePrefixHeard) {
                dispatchWake(command.orEmpty())
                stopSelf()
            } else {
                wakePrefixHeard = false
            }
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        val phrase = parseVoskText(hypothesis, "text")
        mainHandler.post {
            if (!isActive) return@post
            val command = OfflineWakePhrase.commandAfterWake(phrase)
            if (command != null || wakePrefixHeard) {
                dispatchWake(command.orEmpty())
                stopSelf()
            } else {
                startListening()
            }
        }
    }

    override fun onError(exception: Exception?) {
        mainHandler.post {
            if (!isActive) return@post
            consecutiveErrors += 1
            if (consecutiveErrors >= 3) {
                showErrorNotification(
                    localizedString(
                        R.string.status_wake_start_error,
                        exception?.message ?: localizedString(R.string.status_unknown_error)
                    )
                )
                stopSelf()
            } else {
                releaseSpeechService()
                mainHandler.postDelayed({ startListening() }, 1_000)
            }
        }
    }

    override fun onTimeout() {
        mainHandler.post {
            if (isActive) startListening()
        }
    }

    override fun onDestroy() {
        isActive = false
        setBackgroundListeningActive(false)
        releaseSpeechService()
        modelExecutor.shutdownNow()
        model?.close()
        model = null
        super.onDestroy()
    }

    private fun startListening() {
        if (!isActive) return
        val loadedModel = model ?: return
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            showErrorNotification(localizedString(R.string.status_wake_permission_missing))
            stopSelf()
            return
        }
        releaseSpeechService()
        wakePrefixHeard = false
        try {
            val recognizer = Recognizer(loadedModel, 16_000.0f)
            speechService = SpeechService(recognizer, 16_000.0f)
            speechService?.startListening(this)
            consecutiveErrors = 0
        } catch (exception: IOException) {
            showErrorNotification(
                localizedString(
                    R.string.status_wake_start_error,
                    exception.message ?: localizedString(R.string.status_unknown_error)
                )
            )
            stopSelf()
        }
    }

    private fun releaseSpeechService() {
        val service = speechService
        speechService = null
        service?.stop()
        service?.shutdown()
    }

    private fun showWakeNotification(command: String) {
        val activityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_COMMAND, command)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_WAKE_ID,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_WAKE)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(localizedString(R.string.notification_wake_title))
            .setContentText(localizedString(R.string.notification_wake_tap_to_continue))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_WAKE_ID, notification)
    }

    private fun dispatchWake(command: String) {
        if (isActivityVisible()) {
            sendBroadcast(
                Intent(ACTION_WAKE_DETECTED)
                    .setPackage(packageName)
                    .putExtra(EXTRA_WAKE_COMMAND, command)
            )
        } else {
            showWakeNotification(command)
        }
    }

    private fun isActivityVisible(): Boolean =
        getSharedPreferences(
            BackgroundListeningState.PREFERENCES_NAME,
            MODE_PRIVATE
        ).getBoolean(BackgroundListeningState.ACTIVITY_VISIBLE_KEY, false)

    private fun showErrorNotification(message: String) {
        if (isActivityVisible()) {
            sendBroadcast(
                Intent(ACTION_WAKE_DETECTED)
                    .setPackage(packageName)
                    .putExtra(EXTRA_WAKE_ERROR, message)
            )
            return
        }
        val activityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_ERROR, message)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_WAKE_ID,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_WAKE)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(localizedString(R.string.notification_wake_title))
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_WAKE_ID, notification)
    }

    private fun buildBackgroundNotification(): Notification {
        val stopIntent = Intent(this, WakeWordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            NOTIFICATION_BACKGROUND_ID,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_BACKGROUND)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(localizedString(R.string.notification_background_title))
            .setContentText(localizedString(R.string.notification_background_text))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .addAction(
                0,
                localizedString(R.string.action_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BACKGROUND,
                localizedString(R.string.notification_background_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WAKE,
                localizedString(R.string.notification_wake_channel),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    private fun modelDirectoryFor(languageKey: String?): String =
        if (languageKey == "hindi") "vosk-model-small-hi-0.22"
        else "vosk-model-small-en-in-0.4"

    private fun localizedString(resourceId: Int, vararg formatArgs: Any): String {
        val languageKey = getSharedPreferences(
            BackgroundListeningState.PREFERENCES_NAME,
            MODE_PRIVATE
        ).getString(VOICE_LANGUAGE_KEY, "english")
        val languageTag = when (languageKey) {
            "hindi" -> "hi-IN"
            "hinglish" -> "hi-Latn-IN"
            else -> "en-IN"
        }
        val configuration = Configuration(resources.configuration).apply {
            setLocale(Locale.forLanguageTag(languageTag))
        }
        val context = createConfigurationContext(configuration)
        return if (formatArgs.isEmpty()) context.getString(resourceId)
        else context.getString(resourceId, *formatArgs)
    }

    private fun parseVoskText(json: String?, key: String): String {
        if (json.isNullOrBlank()) return ""
        return try {
            JSONObject(json).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun setBackgroundListeningActive(active: Boolean) {
        getSharedPreferences(BackgroundListeningState.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(BackgroundListeningState.ACTIVE_KEY, active)
            .apply()
    }
}
