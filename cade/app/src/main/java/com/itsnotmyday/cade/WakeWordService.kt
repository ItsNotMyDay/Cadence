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
        const val EXTRA_WAKE_COMMAND = "cade_wake_command"
        private const val TAG = "CadeWakeWord"
        private const val CHANNEL_ID = "cade_voice"
        private const val WAKE_CHANNEL_ID = "cade_voice_wake_events"
        private const val FOREGROUND_ID = 41
        private const val WAKE_ID = 42
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var stopped = false
    private var handlingWake = false

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(FOREGROUND_ID, buildNotification("Скажите «Привет, Кэйд»"))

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
                        val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1800L else 700L
                        scheduleListening(delay)
                    }
                }

                override fun onResults(results: android.os.Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (detectWakeWord(text)) notifyWake(text) else scheduleListening(250)
                }

                override fun onPartialResults(partialResults: android.os.Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    // Wait for at least one word after the wake phrase before firing,
                    // so the command is not cut off while the user is still speaking.
                    if (detectWakeWord(text) && extractCommand(text).isNotBlank()) notifyWake(text)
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

    private fun detectWakeWord(raw: String): Boolean {
        val normalized = normalize(raw)
        return Regex("\\b(привет|эй)\\s+(к[еэ]йд|кейт|кед)\\b").containsMatchIn(normalized)
    }

    private fun extractCommand(raw: String): String {
        val normalized = normalize(raw)
        val match = Regex("\\b(?:привет|эй)\\s+(?:к[еэ]йд|кейт|кед)\\b").find(normalized)
        return if (match == null) "" else normalized.substring(match.range.last + 1).trim()
    }

    private fun notifyWake(raw: String) {
        if (handlingWake) return
        handlingWake = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()

        val command = extractCommand(raw)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_WAKE_COMMAND, command)
        }
        val pending = PendingIntent.getActivity(
            this, 7, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, WAKE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Кэйд услышал вас")
            .setContentText(
                if (command.isBlank()) "Нажмите, чтобы открыть Cade и продолжить разговор."
                else command.take(90)
            )
            .setStyle(Notification.BigTextStyle().bigText(
                if (command.isBlank()) "Голосовой активатор сработал. Нажмите, чтобы открыть Cade."
                else "Распознано: $command"
            ))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setPriority(Notification.PRIORITY_HIGH)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_ID, notification)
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
        getSystemService(NotificationManager::class.java).notify(WAKE_ID, notification)
    }

    private fun buildNotification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 8, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Cade активен")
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
                    description = "Показывает, что Cade ждёт ключевую фразу."
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(WAKE_CHANNEL_ID, "Активация Cade", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Заметное уведомление при распознавании фразы «Привет, Кэйд»."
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
