package com.itsnotmyday.cade

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps an in-flight model response alive after MainActivity is no longer visible.
 * The request payload is stored in app-private files; the service intent carries
 * only a short job ID to avoid Binder's transaction-size limit for image prompts.
 */
class CadeResponseService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var responseJob: Job? = null
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null
    @Volatile private var activeCall: okhttp3.Call? = null
    @Volatile private var activeConversationId: String? = null
    @Volatile private var cancelRequested = false
    private lateinit var manager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONFIRM -> {
                pendingConfirmation?.complete(intent.getBooleanExtra(EXTRA_APPROVED, false))
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                val requestedConversation = intent.getStringExtra(EXTRA_CONVERSATION_ID)
                if (requestedConversation.isNullOrBlank() || activeConversationId == null || requestedConversation == activeConversationId) {
                    cancelRequested = true
                    pendingConfirmation?.complete(false)
                    activeCall?.cancel()
                    responseJob?.cancel(CancellationException("Генерация остановлена пользователем."))
                    if (responseJob?.isActive != true) {
                        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString(KEY_STATUS, "cancelled")
                            .putString(KEY_PROGRESS, "")
                            .putString(KEY_ERROR, "")
                            .putBoolean(KEY_RUNNING, false)
                            .putString(KEY_PENDING_CONFIRMATION, "")
                            .apply()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(startId)
                    }
                }
                return START_NOT_STICKY
            }
        }

        if (responseJob?.isActive == true) return START_NOT_STICKY
        val jobId = intent?.getStringExtra(EXTRA_JOB_ID)
        if (jobId.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startAsForeground("Обрабатываю запрос…")
        responseJob = serviceScope.launch {
            val requestFile = requestFile(jobId)
            try {
                if (!requestFile.exists()) error("Не найден сохранённый запрос Cade.")
                executeRequest(JSONObject(requestFile.readText()))
            } catch (cancelled: CancellationException) {
                if (cancelRequested) {
                    getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_STATUS, "cancelled")
                        .putString(KEY_PROGRESS, "")
                        .putString(KEY_ERROR, "")
                        .putBoolean(KEY_RUNNING, false)
                        .putString(KEY_PENDING_CONFIRMATION, "")
                        .apply()
                } else {
                    throw cancelled
                }
            } catch (error: Throwable) {
                if (cancelRequested) {
                    getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_STATUS, "cancelled")
                        .putString(KEY_PROGRESS, "")
                        .putString(KEY_ERROR, "")
                        .putBoolean(KEY_RUNNING, false)
                        .putString(KEY_PENDING_CONFIRMATION, "")
                        .apply()
                } else {
                    val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    prefs.edit()
                        .putString(KEY_ERROR, error.message ?: "Не удалось получить ответ от модели.")
                        .putString(KEY_STATUS, "error")
                        .putString(KEY_PROGRESS, "")
                        .putBoolean(KEY_RUNNING, false)
                        .apply()
                    showCompletionNotification("Не удалось получить ответ", error.message ?: "Проверь подключение к модели.")
                }
            } finally {
                requestFile.delete()
                pendingConfirmation = null
                activeCall = null
                activeConversationId = null
                cancelRequested = false
                responseJob = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun executeRequest(request: JSONObject) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val conversationId = request.getString("conversation_id")
        activeConversationId = conversationId
        val response = StringBuilder()
        val historyJson = request.getJSONArray("history")
        val history = (0 until historyJson.length()).mapNotNull { index ->
            val item = historyJson.optJSONObject(index) ?: return@mapNotNull null
            val content = item.opt("content").let { if (it == JSONObject.NULL) "" else it }
            CadeChatTurn(item.optString("role"), content)
        }
        prefs.edit()
            .putString(KEY_CONVERSATION_ID, conversationId)
            .putString(KEY_RESPONSE, "")
            .putString(KEY_ERROR, "")
            .putString(KEY_PROGRESS, "Подготавливаю запрос…")
            .putString(KEY_PENDING_CONFIRMATION, "")
            .putString(KEY_STATUS, "running")
            .putBoolean(KEY_RUNNING, true)
            .putString(KEY_DISPLAY_MESSAGES, request.optJSONArray("display_messages")?.toString() ?: "[]")
            .apply()

        val localPrefs = getSharedPreferences(LocalModelStore.PREFS_NAME, Context.MODE_PRIVATE)
        val localRouterEnabled = localPrefs.getBoolean(LocalModelStore.KEY_ENABLED, false)
        val localOnlyEnabled = localPrefs.getBoolean(LocalModelStore.KEY_LOCAL_ONLY, false)
        val latestUserText = history.lastOrNull { it.role == "user" }
            ?.content
            ?.let { it as? String }
            .orEmpty()
        var gatewayHistory = history
        var localHandled = false
        var localRouteExplanation: String? = null

        if (localOnlyEnabled) {
            if (!LocalModelStore.isInstalled(applicationContext)) {
                error("Включён режим «Использовать только локальную модель», но локальная модель не установлена.")
            }
            val pendingCallChoice = AndroidToolRegistry.resolvePendingCallSelection(
                applicationContext,
                latestUserText
            )
            if (pendingCallChoice != null) {
                updateProgressStatus("Обрабатываю выбранный номер…")
                response.append(pendingCallChoice)
            } else {
                updateProgressStatus("Запускаю локальную модель на телефоне…")
                LiteRtFunctionGemmaRouter.configure(applicationContext)
                try {
                    LiteRtFunctionGemmaRouter.generateText(
                        history = history,
                        onStatus = { status -> updateProgressStatus(status) },
                        onToolCall = { toolName -> updateProgressStatus(localActionProgress(toolName)) },
                        confirmAction = { prompt -> confirmInNotification(prompt) },
                        onDelta = { delta ->
                            response.append(delta)
                            prefs.edit()
                                .putString(KEY_RESPONSE, response.toString())
                                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                                .apply()
                        }
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    throw IllegalStateException("Локальная модель не смогла ответить: $detail", error)
                }
            }
            localHandled = true
        } else if (!localRouterEnabled) {
            localRouteExplanation = "Локальная маршрутизация выключена"
            updateProgressStatus("Локальная маршрутизация выключена — готовлю запрос для старшей модели…")
        } else if (latestUserText.isBlank()) {
            localRouteExplanation = "В запросе нет текста для локальной маршрутизации"
            updateProgressStatus("В запросе нет текста для локальной маршрутизации…")
        } else if (!LocalModelStore.isInstalled(applicationContext)) {
            localRouteExplanation = "Локальная модель не установлена"
            updateProgressStatus("Локальная модель не установлена — перехожу к старшей модели…")
        } else {
            updateProgressStatus("Проверяю доступные локальные навыки…")
            val decision = try {
                LiteRtFunctionGemmaRouter.configure(applicationContext)
                LiteRtFunctionGemmaRouter.route(
                    latestUserText,
                    LocalSkillCatalog.skillIds(),
                    onStatus = { status -> updateProgressStatus(status) }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                localRouteExplanation = "Локальная модель не запустилась: ${detail.take(180)}"
                updateProgressStatus("$localRouteExplanation. Перехожу к старшей…")
                null
            }

            when (decision) {
                is LocalRouteDecision.ExecuteLocal -> {
                    val results = mutableListOf<String>()
                    val seen = mutableSetOf<String>()
                    for (call in decision.calls) {
                        currentCoroutineContext().ensureActive()
                        val actionKey = call.name + ":" + call.arguments.toString()
                        if (!seen.add(actionKey)) continue
                        updateProgressStatus(localActionProgress(call.name))
                        val result = LocalActionExecutor.execute(
                            applicationContext,
                            call.name,
                            call.arguments,
                            confirmAction = { prompt -> confirmInNotification(prompt) }
                        )
                        results += result
                    }
                    response.append(results.joinToString("\n\n"))
                    localHandled = true
                }
                is LocalRouteDecision.Clarify -> {
                    updateProgressStatus("Подготавливаю уточняющий вопрос…")
                    response.append(decision.question)
                    localHandled = true
                }
                is LocalRouteDecision.HandoffToGateway -> {
                    localRouteExplanation = if (decision.reason.contains("does not match supported local", ignoreCase = true))
                        "Не найден подходящий локальный навык"
                    else "Локальная модель решила передать запрос старшей модели"
                    updateProgressStatus("Передаю запрос старшей модели через Gateway…")
                    // The handoff reason is model-generated and untrusted.
                    // Preserve the original conversation without promoting it
                    // into a system instruction for the Gateway model.
                    gatewayHistory = history
                }
                LocalRouteDecision.NoToolCall -> {
                    localRouteExplanation = "Локальная модель не выбрала инструмент"
                    updateProgressStatus("Локальная модель не выбрала инструмент — передаю запрос старшей…")
                }
                null -> {
                    // The exact local error is already shown in the progress status.
                }
            }
        }

        if (!localHandled) {
            val gatewayProgress = localRouteExplanation?.let {
                "$it. Отправляю запрос старшей модели через Gateway…"
            } ?: "Отправляю запрос старшей модели через Gateway…"
            updateProgressStatus(gatewayProgress)
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build()

            try {
                ToolCallingClient.complete(
                context = applicationContext,
                client = client,
                endpoint = request.getString("endpoint"),
                apiKey = request.optString("api_key"),
                model = request.getString("model"),
                history = gatewayHistory,
                confirmAction = { prompt -> confirmInNotification(prompt) },
                onCallCreated = { call ->
                    activeCall = call
                    val waitingStatus = localRouteExplanation?.let {
                        "$it. Ожидаю ответ старшей модели…"
                    } ?: "Ожидаю ответ старшей модели…"
                    updateProgressStatus(waitingStatus)
                }
                ) { delta ->
                response.append(delta)
                prefs.edit()
                    .putString(KEY_RESPONSE, response.toString())
                    .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                    .apply()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                val routeNote = localRouteExplanation?.let { "$it. " }.orEmpty()
                throw IllegalStateException("${routeNote}Gateway недоступен: $detail", error)
            }
        } else {
            prefs.edit()
                .putString(KEY_RESPONSE, response.toString())
                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                .apply()
        }

        currentCoroutineContext().ensureActive()
        if (request.optBoolean("memory_enabled") && !request.optBoolean("incognito")) {
            val display = request.optJSONArray("display_messages") ?: JSONArray()
            val saved = mutableListOf<Pair<String, String>>()
            for (index in 0 until display.length()) {
                val item = display.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val text = item.optString("text")
                if ((role == "user" || role == "assistant") && text.isNotBlank()) saved.add(role to text)
            }
            if (response.isNotBlank()) saved.add("assistant" to response.toString())
            CadeMemoryStore.saveConversation(applicationContext, conversationId, saved)
        }

        currentCoroutineContext().ensureActive()
        prefs.edit()
            .putString(KEY_RESPONSE, response.toString())
            .putString(KEY_STATUS, "complete")
            .putString(KEY_PROGRESS, "")
            .putBoolean(KEY_RUNNING, false)
            .putString(KEY_PENDING_CONFIRMATION, "")
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        showCompletionNotification("Ответ Cade готов", response.toString().take(180).ifBlank { "Открой Cade, чтобы посмотреть результат." })
    }

    private suspend fun confirmInNotification(prompt: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val decision = CompletableDeferred<Boolean>()
        pendingConfirmation = decision
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PENDING_CONFIRMATION, prompt).apply()
        updateForegroundNotification(prompt, showConfirmationActions = true)
        return try {
            decision.await()
        } finally {
            pendingConfirmation = null
            getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PENDING_CONFIRMATION, "").apply()
            updateForegroundNotification("Продолжаю обработку запроса…", showConfirmationActions = false)
        }
    }

    private fun startAsForeground(message: String) {
        val notification = buildNotification("Cade отвечает", message)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateProgressStatus(message: String) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROGRESS, message)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        updateForegroundNotification(message, showConfirmationActions = false)
    }

    private fun localActionProgress(toolName: String): String = when (toolName) {
        "torch_on" -> "Включаю фонарик…"
        "torch_off" -> "Выключаю фонарик…"
        "torch_status" -> "Проверяю состояние фонарика…"
        "set_volume" -> "Настраиваю громкость…"
        "adjust_volume" -> "Изменяю громкость…"
        "get_volume" -> "Проверяю громкость…"
        "set_brightness" -> "Настраиваю яркость экрана…"
        "get_brightness" -> "Проверяю яркость экрана…"
        "open_wifi_panel" -> "Открываю настройки Wi-Fi…"
        "request_bluetooth_enable" -> "Запрашиваю включение Bluetooth…"
        "get_wifi_status" -> "Проверяю подключение Wi-Fi…"
        "get_bluetooth_status" -> "Проверяю Bluetooth…"
        "open_settings" -> "Открываю системные настройки…"
        "get_device_status" -> "Собираю сведения о состоянии телефона…"
        "get_device_info" -> "Проверяю модель и версию Android…"
        "get_storage_status" -> "Проверяю свободное место…"
        "get_power_state" -> "Проверяю режим питания…"
        "save_note" -> "Сохраняю заметку…"
        "list_notes", "search_notes" -> "Ищу заметки…"
        "update_note" -> "Обновляю заметку…"
        "delete_note" -> "Удаляю заметку…"
        "create_task" -> "Создаю задачу…"
        "list_tasks" -> "Загружаю список задач…"
        "complete_task" -> "Отмечаю задачу выполненной…"
        "delete_task" -> "Удаляю задачу…"
        "schedule_reminder" -> "Создаю напоминание…"
        "list_reminders" -> "Проверяю напоминания…"
        "update_reminder" -> "Обновляю напоминание…"
        "cancel_reminder" -> "Отменяю напоминание…"
        "set_alarm" -> "Устанавливаю будильник…"
        "show_alarms" -> "Открываю список будильников…"
        "update_alarm" -> "Изменяю будильник…"
        "delete_alarm" -> "Отключаю будильник…"
        "set_timer" -> "Запускаю таймер…"
        "create_calendar_event" -> "Добавляю событие в календарь…"
        "open_calendar" -> "Открываю календарь…"
        "list_calendar_events", "search_calendar_events" -> "Ищу события в календаре…"
        "update_calendar_event" -> "Изменяю событие календаря…"
        "delete_calendar_event" -> "Удаляю событие из календаря…"
        "search_contacts" -> "Ищу контакт…"
        "call_contact" -> "Готовлю телефонный вызов…"
        "share_text" -> "Готовлю текст для отправки…"
        "get_location" -> "Определяю последнюю известную геопозицию…"
        "open_map" -> "Открываю карту…"
        "search_web" -> "Готовлю веб-поиск…"
        "list_apps" -> "Получаю список приложений…"
        "open_app" -> "Открываю приложение…"
        "open_camera" -> "Открываю камеру…"
        else -> "Выполняю локальное действие…"
    }

    private fun updateForegroundNotification(message: String, showConfirmationActions: Boolean) {
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(
                if (showConfirmationActions) "Cade ждёт подтверждения" else "Cade отвечает",
                message,
                showConfirmationActions
            )
        )
    }

    private fun buildNotification(
        title: String,
        message: String,
        showConfirmationActions: Boolean = false
    ): Notification {
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)
        val openPending = openIntent?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setOngoing(!showConfirmationActions)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
        if (showConfirmationActions && message.trimStart().startsWith("Позвонить")) {
            builder.setOngoing(true)
                .addAction(
                    android.R.drawable.ic_menu_call,
                    "Открыть Cade и позвонить",
                    phoneCallApprovalPendingIntent()
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Отклонить",
                    confirmationPendingIntent(false)
                )
        } else if (showConfirmationActions) {
            builder.setOngoing(true)
                .addAction(
                    android.R.drawable.ic_menu_send,
                    "Подтвердить",
                    confirmationPendingIntent(true)
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Отклонить",
                    confirmationPendingIntent(false)
                )
        }
        return builder.build()
    }

    private fun confirmationPendingIntent(approved: Boolean): PendingIntent {
        val intent = Intent(this, CadeResponseService::class.java)
            .setAction(ACTION_CONFIRM)
            .putExtra(EXTRA_APPROVED, approved)
        return PendingIntent.getService(
            this,
            if (approved) 701 else 702,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    private fun phoneCallApprovalPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_CONFIRM_BACKGROUND_CALL, true)
        }
        return PendingIntent.getActivity(
            this, 703, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showCompletionNotification(title: String, message: String) {
        val notification = buildNotification(title, message).also { /* non-ongoing below */ }
        manager.notify(
            COMPLETION_NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(notification.contentIntent)
                .build()
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ответы Cade", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Статус генерации ответов Cade в фоне"
                }
            )
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        responseJob?.cancel(CancellationException("Android ограничил время фоновой передачи данных."))
        stopSelf(startId)
    }

    override fun onDestroy() {
        activeCall?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun requestFile(jobId: String) = File(filesDir, "cade-response-$jobId.json")

    companion object {
        const val PREFS = "cade_response"
        const val KEY_CONVERSATION_ID = "conversation_id"
        const val KEY_DISPLAY_MESSAGES = "display_messages"
        const val KEY_RESPONSE = "response_text"
        const val KEY_PROGRESS = "progress_text"
        const val KEY_ERROR = "error"
        const val KEY_STATUS = "status"
        const val KEY_RUNNING = "running"
        const val KEY_PENDING_CONFIRMATION = "pending_confirmation"
        const val KEY_UPDATED_AT = "updated_at"

        private const val CHANNEL_ID = "cade_background_responses"
        private const val NOTIFICATION_ID = 7301
        private const val COMPLETION_NOTIFICATION_ID = 7302
        private const val EXTRA_JOB_ID = "job_id"
        private const val EXTRA_APPROVED = "approved"
        const val EXTRA_CONFIRM_BACKGROUND_CALL = "confirm_background_call"
        private const val ACTION_CONFIRM = "com.itsnotmyday.cade.CONFIRM_BACKGROUND_TOOL"
        private const val ACTION_CANCEL = "com.itsnotmyday.cade.CANCEL_BACKGROUND_RESPONSE"
        private const val EXTRA_CONVERSATION_ID = "conversation_id"

        fun confirmPending(context: Context, approved: Boolean) {
            val intent = Intent(context, CadeResponseService::class.java)
                .setAction(ACTION_CONFIRM)
                .putExtra(EXTRA_APPROVED, approved)
            context.startService(intent)
        }

        fun cancel(context: Context, conversationId: String) {
            val intent = Intent(context, CadeResponseService::class.java)
                .setAction(ACTION_CANCEL)
                .putExtra(EXTRA_CONVERSATION_ID, conversationId)
            context.startService(intent)
        }

        fun enqueue(context: Context, payload: JSONObject) {
            val jobId = java.util.UUID.randomUUID().toString()
            val request = File(context.filesDir, "cade-response-$jobId.json")
            request.writeText(payload.toString(), Charsets.UTF_8)
            val intent = Intent(context, CadeResponseService::class.java)
                .putExtra(EXTRA_JOB_ID, jobId)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: Throwable) {
                request.delete()
                throw error
            }
        }

        fun isRunning(context: Context, conversationId: String): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getString(KEY_CONVERSATION_ID, null) == conversationId &&
                prefs.getBoolean(KEY_RUNNING, false)
        }

        fun clear(context: Context) {
            context.stopService(Intent(context, CadeResponseService::class.java))
            context.getSystemService(NotificationManager::class.java).apply {
                cancel(NOTIFICATION_ID)
                cancel(COMPLETION_NOTIFICATION_ID)
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            context.filesDir.listFiles()
                ?.filter { it.name.startsWith("cade-response-") && it.name.endsWith(".json") }
                ?.forEach { it.delete() }
        }
    }
}
