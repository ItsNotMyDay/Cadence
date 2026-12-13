package com.itsnotmyday.cade

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

class WakeWordService : Service() {
    companion object {
        const val EXTRA_WAKE_MODE = "cade_wake_mode"
        const val ACTION_TRIGGER_DICTATION = "com.itsnotmyday.cade.TRIGGER_DICTATION"
        const val PREF_ACTIVITY_VISIBLE = "activity_visible"
        const val PREFS = "cade"
        const val MODE_NEW_CHAT_AND_DICTATE = "new_chat_and_dictate"
        const val MODE_DICTATE_CURRENT_CHAT = "dictate_current_chat"
        const val WAKE_NOTIFICATION_ID = 42

        private const val TAG = "CadeWakeWord"
        private const val CHANNEL_ID = "cade_voice"
        private const val WAKE_CHANNEL_ID = "cade_voice_wake_events"
        private const val FOREGROUND_ID = 41
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var stopped = false
    private var handlingWake = false

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(FOREGROUND_ID, buildNotification("Слушаю «Привет, Кэйд» и «Кэйд»"))
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showWakeNotification("Распознавание речи недоступно", "Проверь, что на телефоне установлен сервис распознавания речи.")
            stopSelf()
            return
        }

        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { speech ->
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    Log.w(TAG, "Speech recognition error: $error")
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        showWakeNotification("Нет доступа к микрофону", "Разреши Cade использовать микрофон и снова включи голосовой режим.")
                        stopSelf()
                    } else {
                        val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1800L else 500L
                        scheduleListening(delay)
                    }
                }

                override fun onResults(results: android.os.Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    modeForWakeWord(text)?.let { dispatchWake(it) } ?: scheduleListening(250)
                }

                override fun onPartialResults(partialResults: android.os.Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    modeForWakeWord(text)?.let { dispatchWake(it) }
                }

                override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
            })
        }
        scheduleListening(500)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun scheduleListening(delay: Long) {
        if (stopped || handlingWake) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ startListening() }, delay)
    }

    private fun startListening() {
        if (stopped || handlingWake) return
        val speech = recognizer ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        runCatching { speech.startListening(intent) }
            .onFailure {
                Log.w(TAG, "Unable to start speech recognition", it)
                scheduleListening(1500)
            }
    }

    private fun normalize(raw: String): String = raw.lowercase(Locale("ru", "RU"))
        .replace('ё', 'е')
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun modeForWakeWord(raw: String): String? {
        val normalized = normalize(raw)
        if (!isWakeListeningAllowedNow()) return null
        val newChat = Regex("\\bпривет\\s+(?:к[еэ]йд|кейт|кед)\\b").containsMatchIn(normalized)
        if (newChat) return MODE_NEW_CHAT_AND_DICTATE

        val appVisible = getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(PREF_ACTIVITY_VISIBLE, false)
        val shortWake = Regex("^(?:к[еэ]йд|кейт|кед)$").matches(normalized)
        return if (appVisible && shortWake) MODE_DICTATE_CURRENT_CHAT else null
    }

    private fun isWakeListeningAllowedNow(): Boolean {
        val prefs = getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val appVisible = prefs.getBoolean(PREF_ACTIVITY_VISIBLE, false)
        if (appVisible) return prefs.getBoolean("wake_minimized", false) || prefs.getBoolean("wake_locked", false)
        val locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        return if (locked) prefs.getBoolean("wake_locked", false) else prefs.getBoolean("wake_minimized", false)
    }
    private fun dispatchWake(mode: String) {
        if (handlingWake) return
        handlingWake = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()

        val appVisible = getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(PREF_ACTIVITY_VISIBLE, false)
        if (appVisible) {
            sendBroadcast(
                Intent(ACTION_TRIGGER_DICTATION)
                    .setPackage(packageName)
                    .putExtra(EXTRA_WAKE_MODE, mode)
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        // A short "Кэйд" is only meaningful in an already open chat.
        if (mode != MODE_NEW_CHAT_AND_DICTATE) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_MODE, MODE_NEW_CHAT_AND_DICTATE)
        }
        val pending = PendingIntent.getActivity(
            this, 7, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, WAKE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Кэйд услышал вас")
            .setContentText("Открываю новый чат и включаю диктовку.")
            .setStyle(Notification.BigTextStyle().bigText("Нажмите, чтобы открыть новый чат и сразу начать диктовать запрос."))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setPriority(Notification.PRIORITY_HIGH)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_NOTIFICATION_ID, notification)

        // Android may block background activity launches on some versions and devices.
        // Keep the high-priority notification as the guaranteed user-tap fallback.
        runCatching { startActivity(openIntent) }
            .onFailure { Log.w(TAG, "Android blocked direct wake activity launch; notification remains available.", it) }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun showWakeNotification(title: String, message: String) {
        val open = PendingIntent.getActivity(
            this, 8, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, WAKE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(Notification.PRIORITY_HIGH)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_NOTIFICATION_ID, notification)
    }

    private fun buildNotification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 8, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Cade слушает")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Голосовой режим Cade", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Показывает, что Cade постоянно ждёт ключевую фразу."
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(WAKE_CHANNEL_ID, "Активация Cade", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Уведомление при распознавании фразы «Привет, Кэйд»."
                    enableVibration(true)
                }
            )
        }
    }

    override fun onDestroy() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
