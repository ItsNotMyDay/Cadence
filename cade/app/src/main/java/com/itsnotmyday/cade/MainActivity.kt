package com.itsnotmyday.cade

import android.Manifest
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

private data class ChatMessage(val role: String, val text: String, val imageData: String? = null)

private fun restartWakeWordServiceIfEnabled(context: Context) {
    val prefs = context.getSharedPreferences("cade", Context.MODE_PRIVATE)
    val enabled = prefs.getBoolean("wake_minimized", false) || prefs.getBoolean("wake_locked", false)
    val microphoneGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val isGenerating = context.getSharedPreferences(CadeResponseService.PREFS, Context.MODE_PRIVATE)
        .getBoolean(CadeResponseService.KEY_RUNNING, false)
    if (enabled && microphoneGranted && !isGenerating) {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java)) }
    } else if (!enabled) {
        context.stopService(Intent(context, WakeWordService::class.java))
    }
}

private fun loadBackgroundConversation(context: Context, conversationId: String): List<ChatMessage>? {
    val prefs = context.getSharedPreferences(CadeResponseService.PREFS, Context.MODE_PRIVATE)
    if (prefs.getString(CadeResponseService.KEY_CONVERSATION_ID, null) != conversationId) return null
    val saved = runCatching { JSONArray(prefs.getString(CadeResponseService.KEY_DISPLAY_MESSAGES, "[]")) }
        .getOrElse { JSONArray() }
    val response = prefs.getString(CadeResponseService.KEY_RESPONSE, "").orEmpty()
    val result = (0 until saved.length()).mapNotNull { index ->
        val item = saved.optJSONObject(index) ?: return@mapNotNull null
        ChatMessage(
            role = item.optString("role"),
            text = item.optString("text"),
            imageData = if (item.optBoolean("has_image")) "background-image" else null
        )
    }.toMutableList()
    val assistantIndex = result.indexOfLast { it.role == "assistant" }
    if (assistantIndex >= 0) result[assistantIndex] = result[assistantIndex].copy(text = response)
    return result
}

class MainActivity : ComponentActivity() {
    private var pendingVoiceMode by mutableStateOf<String?>(null)
    private val wakeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AndroidToolRegistry.ACTION_START_CALL -> {
                    val number = intent.getStringExtra(AndroidToolRegistry.EXTRA_CALL_NUMBER).orEmpty()
                    if (number.isNotBlank() &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)))
                        }.onFailure {
                            Toast.makeText(this@MainActivity, "Не удалось начать звонок: ${it.message}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        Toast.makeText(this@MainActivity, "Не хватает разрешения на телефонные вызовы.", Toast.LENGTH_LONG).show()
                    }
                }
                else -> pendingVoiceMode = intent?.getStringExtra(WakeWordService.EXTRA_WAKE_MODE)
            }
        }
    }
    private var wakeReceiverRegistered = false
    private var confirmCallOnResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingVoiceMode = intent.getStringExtra(WakeWordService.EXTRA_WAKE_MODE)
        confirmCallOnResume = intent.getBooleanExtra(CadeResponseService.EXTRA_CONFIRM_BACKGROUND_CALL, false)
        window.statusBarColor = android.graphics.Color.rgb(17, 18, 24)
        window.navigationBarColor = android.graphics.Color.rgb(17, 18, 24)
        val supportsFreeformWindows = AndroidToolRegistry.detectWindowModeSupport(this)
        getSharedPreferences("cade", Context.MODE_PRIVATE).edit()
            .putBoolean("freeform_window_support", supportsFreeformWindows).apply()
        setContent {
            CadeApp(
                pendingVoiceMode = pendingVoiceMode,
                onVoiceModeHandled = { pendingVoiceMode = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingVoiceMode = intent.getStringExtra(WakeWordService.EXTRA_WAKE_MODE)
        confirmCallOnResume = intent.getBooleanExtra(CadeResponseService.EXTRA_CONFIRM_BACKGROUND_CALL, false)
        getSystemService(android.app.NotificationManager::class.java).cancel(WakeWordService.WAKE_NOTIFICATION_ID)
        if (confirmCallOnResume && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            confirmCallOnResume = false
            intent.removeExtra(CadeResponseService.EXTRA_CONFIRM_BACKGROUND_CALL)
            CadeResponseService.confirmPending(this, true)
        }
    }

    override fun onResume() {
        super.onResume()
        if (confirmCallOnResume) {
            confirmCallOnResume = false
            intent?.removeExtra(CadeResponseService.EXTRA_CONFIRM_BACKGROUND_CALL)
            CadeResponseService.confirmPending(this, true)
        }
    }

    override fun onStart() {
        super.onStart()
        getSharedPreferences("cade", Context.MODE_PRIVATE).edit()
            .putBoolean(WakeWordService.PREF_ACTIVITY_VISIBLE, true).apply()
        val filter = android.content.IntentFilter().apply {
            addAction(WakeWordService.ACTION_TRIGGER_DICTATION)
            addAction(AndroidToolRegistry.ACTION_START_CALL)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(wakeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(wakeReceiver, filter)
        }
        wakeReceiverRegistered = true
        getSystemService(android.app.NotificationManager::class.java).cancel(WakeWordService.WAKE_NOTIFICATION_ID)
        if (pendingVoiceMode == null) restartWakeWordServiceIfEnabled(this)
    }

    override fun onStop() {
        getSharedPreferences("cade", Context.MODE_PRIVATE).edit()
            .putBoolean(WakeWordService.PREF_ACTIVITY_VISIBLE, false).apply()
        if (wakeReceiverRegistered) {
            runCatching { unregisterReceiver(wakeReceiver) }
            wakeReceiverRegistered = false
        }
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CadeApp(
    pendingVoiceMode: String? = null,
    onVoiceModeHandled: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as ComponentActivity
    val prefs = remember { context.getSharedPreferences("cade", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val client = remember { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "") ?: "") }
    var apiKey by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "") ?: "") }
    var models by remember { mutableStateOf(listOf<String>()) }
    val localRouterPrefs = remember { context.getSharedPreferences(LocalModelStore.PREFS_NAME, Context.MODE_PRIVATE) }
    var localRouterEnabled by remember { mutableStateOf(localRouterPrefs.getBoolean(LocalModelStore.KEY_ENABLED, false)) }
    var localOnlyEnabled by remember { mutableStateOf(localRouterPrefs.getBoolean(LocalModelStore.KEY_LOCAL_ONLY, false)) }
    var localModelStatus by remember { mutableStateOf(LocalModelStore.modelStatus(context)) }
    var localModelBusy by remember { mutableStateOf(false) }
    var permissionStates by remember { mutableStateOf(loadPermissionStates(context)) }
    var memoryEnabled by remember { mutableStateOf(prefs.getBoolean("memory_enabled", false)) }
    var showMemoryConsent by remember { mutableStateOf(!prefs.getBoolean("memory_consent_decided", false)) }
    var showClearMemoryConfirm by remember { mutableStateOf(false) }
    var memorySyncEnabled by remember { mutableStateOf(prefs.getBoolean("memory_sync_enabled", false)) }
    var showSyncConsent by remember { mutableStateOf(false) }
    var showClearRemoteMemoryConfirm by remember { mutableStateOf(false) }
    var showFullWipeConfirm by remember { mutableStateOf(false) }
    var deleteRemoteOnFullWipe by remember { mutableStateOf(false) }
    var memorySyncStatus by remember { mutableStateOf("Синхронизация не настроена") }
    var incognito by remember { mutableStateOf(false) }
    var conversationId by remember { mutableStateOf(prefs.getString("active_conversation_id", null) ?: UUID.randomUUID().toString()) }
    var messages by remember(conversationId) {
        mutableStateOf(
            loadBackgroundConversation(context, conversationId) ?: if (prefs.getBoolean("memory_enabled", false))
                CadeMemoryStore.loadConversation(context, conversationId).map { ChatMessage(it.first, it.second) }
            else emptyList()
        )
    }
    var input by remember { mutableStateOf("") }
    var pendingImageData by remember { mutableStateOf<String?>(null) }
    val responsePrefs = remember { context.getSharedPreferences(CadeResponseService.PREFS, Context.MODE_PRIVATE) }
    var busy by remember(conversationId) { mutableStateOf(CadeResponseService.isRunning(context, conversationId)) }
    var progressStatus by remember(conversationId) {
        mutableStateOf(
            if (responsePrefs.getString(CadeResponseService.KEY_CONVERSATION_ID, null) == conversationId)
                responsePrefs.getString(CadeResponseService.KEY_PROGRESS, "").orEmpty()
            else ""
        )
    }
    var errorMessage by remember(conversationId) {
        mutableStateOf(
            if (responsePrefs.getString(CadeResponseService.KEY_CONVERSATION_ID, null) == conversationId)
                responsePrefs.getString(CadeResponseService.KEY_ERROR, null)?.takeIf { it.isNotBlank() }
            else null
        )
    }
    var settings by remember { mutableStateOf(endpoint.isBlank() && !localOnlyEnabled) }
    var menu by remember { mutableStateOf(false) }
    var historySearch by remember { mutableStateOf("") }
    var historyChats by remember { mutableStateOf(CadeMemoryStore.listConversations(context)) }
    var openChatMenu by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<CadeConversationSummary?>(null) }
    var renameTitle by remember { mutableStateOf("") }
    var deleteChatTarget by remember { mutableStateOf<CadeConversationSummary?>(null) }
    var wakeWhenMinimized by remember { mutableStateOf(prefs.getBoolean("wake_minimized", false)) }
    var wakeWhenLocked by remember { mutableStateOf(prefs.getBoolean("wake_locked", false)) }
    var voiceStatus by remember { mutableStateOf("Голосовой вызов выключен") }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStates = loadPermissionStates(context)
                localModelStatus = LocalModelStore.modelStatus(context)
                val installed = LocalModelStore.isInstalled(context)
                localRouterEnabled = installed && localRouterPrefs.getBoolean(LocalModelStore.KEY_ENABLED, false)
                localOnlyEnabled = installed && localRouterPrefs.getBoolean(LocalModelStore.KEY_LOCAL_ONLY, false)
                if (!installed) {
                    localRouterPrefs.edit()
                        .putBoolean(LocalModelStore.KEY_ENABLED, false)
                        .putBoolean(LocalModelStore.KEY_LOCAL_ONLY, false)
                        .apply()
                }
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(conversationId) { prefs.edit().putString("active_conversation_id", conversationId).apply() }

    DisposableEffect(responsePrefs, conversationId) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == CadeResponseService.KEY_RESPONSE || key == CadeResponseService.KEY_STATUS ||
                key == CadeResponseService.KEY_ERROR || key == CadeResponseService.KEY_PROGRESS ||
                key == CadeResponseService.KEY_DISPLAY_MESSAGES || key == CadeResponseService.KEY_CONVERSATION_ID ||
                key == CadeResponseService.KEY_RUNNING) {
                activity.runOnUiThread {
                    if (responsePrefs.getString(CadeResponseService.KEY_CONVERSATION_ID, null) == conversationId) {
                        loadBackgroundConversation(context, conversationId)?.let { messages = it }
                        busy = CadeResponseService.isRunning(context, conversationId)
                        progressStatus = responsePrefs.getString(CadeResponseService.KEY_PROGRESS, "").orEmpty()
                        errorMessage = responsePrefs.getString(CadeResponseService.KEY_ERROR, null)?.takeIf { it.isNotBlank() }
                        if (!busy) historyChats = CadeMemoryStore.listConversations(context)
                    }
                }
            }
        }
        responsePrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { responsePrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val filteredHistory = historyChats.filter { chat ->
        historySearch.isBlank() ||
            chat.title.contains(historySearch, ignoreCase = true) ||
            chat.preview.contains(historySearch, ignoreCase = true)
    }

    val createNewChat: () -> Unit = {
        if (!busy) {
            conversationId = UUID.randomUUID().toString()
            messages = emptyList()
            input = ""
            pendingImageData = null
            errorMessage = null
            incognito = false
            scope.launch { drawerState.close() }
        }
    }

    val openSavedChat: (CadeConversationSummary) -> Unit = { chat ->
        if (!busy && memoryEnabled) {
            conversationId = chat.id
            messages = CadeMemoryStore.loadConversation(context, chat.id).map { ChatMessage(it.first, it.second) }
            pendingImageData = null
            input = ""
            errorMessage = null
            incognito = false
            scope.launch { drawerState.close() }
        }
    }

    val tts = remember { TextToSpeech(context) {} }
    DisposableEffect(tts) { onDispose { tts.shutdown() } }

    var queuedVoiceMessage by remember { mutableStateOf<String?>(null) }
    var pendingCallPermissionPrompt by remember { mutableStateOf<String?>(null) }
    var approvedCallPermissionPrompt by remember { mutableStateOf<String?>(null) }
    var pendingCallNeedsContacts by remember { mutableStateOf(true) }
    var pendingCallNeedsPhone by remember { mutableStateOf(false) }
    var pendingCalendarPermissionPrompt by remember { mutableStateOf<String?>(null) }
    var pendingCalendarNeedsWrite by remember { mutableStateOf(false) }
    var approvedCalendarPermissionPrompt by remember { mutableStateOf<String?>(null) }
    var pendingToolPermissionPrompt by remember { mutableStateOf<String?>(null) }
    var pendingToolPermissions by remember { mutableStateOf(emptyList<String>()) }
    var approvedToolPermissionPrompt by remember { mutableStateOf<String?>(null) }
    val callPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val prompt = pendingCallPermissionPrompt
        pendingCallPermissionPrompt = null
        val phoneGranted = !pendingCallNeedsPhone ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val contactsGranted = !pendingCallNeedsContacts ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (prompt != null && phoneGranted && contactsGranted) {
            approvedCallPermissionPrompt = prompt
        } else if (prompt != null) {
            val missing = buildList {
                if (pendingCallNeedsPhone && !phoneGranted) add("телефонные вызовы")
                if (pendingCallNeedsContacts && !contactsGranted) add("чтение контактов")
            }
            errorMessage = "Не выданы разрешения: ${missing.joinToString(" и ")}."
        }
        pendingCallNeedsPhone = false
        pendingCallNeedsContacts = false
    }

    val localToolPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val prompt = pendingToolPermissionPrompt
        pendingToolPermissionPrompt = null
        val locationGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val missing = pendingToolPermissions.filter { permission ->
            if (permission == Manifest.permission.ACCESS_COARSE_LOCATION ||
                permission == Manifest.permission.ACCESS_FINE_LOCATION
            ) {
                !locationGranted
            } else {
                ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
            }
        }.distinct()
        pendingToolPermissions = emptyList()
        if (prompt != null && missing.isEmpty()) {
            approvedToolPermissionPrompt = prompt
        } else if (prompt != null) {
            errorMessage = "Не выданы необходимые разрешения Android. Проверь раздел «Разрешения Android» в настройках Cade."
        }
    }

    val calendarWritePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val prompt = pendingCalendarPermissionPrompt
        pendingCalendarPermissionPrompt = null
        val readGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val writeGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val permissionsGranted = readGranted && (!pendingCalendarNeedsWrite || writeGranted)
        if (prompt != null && permissionsGranted) {
            approvedCalendarPermissionPrompt = prompt
        } else if (prompt != null) {
            errorMessage = if (pendingCalendarNeedsWrite) {
                "Для этого действия нужны разрешения на чтение и запись календаря."
            } else {
                "Для просмотра календаря нужно разрешение на чтение."
            }
        }
        pendingCalendarNeedsWrite = false
    }


    val submitMessage: (String?) -> Unit = submit@{ recognizedText ->
        val sourceText = recognizedText ?: input
        val prompt = sourceText.trim().ifBlank {
            if (pendingImageData != null) "Посмотри на это фото и опиши, что на нём." else ""
        }
        if (busy) {
            if (recognizedText != null && prompt.isNotBlank()) {
                input = prompt
                queuedVoiceMessage = prompt
            }
            return@submit
        }
        val normalizedCallPrompt = prompt.lowercase(Locale("ru")).replace('ё', 'е')
        val explicitCall = listOf(
            "позвони", "позвонить", "позвоните", "набери", "набрать", "наберите", "набери номер",
            "соверши звонок", "сделай звонок", "сделай вызов", "вызови", "вызвать", "вызовите", "свяжись с"
        ).any { it in normalizedCallPrompt }
        val explicitContactSearch = listOf(
            "контакт", "контактах", "найди номер", "найти номер", "номер телефона",
            "телефон контакта", "покажи телефон", "телефон у", "номер у",
            "какой номер у", "найди телефон", "найди человека в контактах"
        ).any { it in normalizedCallPrompt }
        val hasDirectNumber = AndroidToolRegistry.isPhoneNumberInput(prompt) || Regex("""(?:\+?\d[\d\s().-]{5,})""").containsMatchIn(prompt)
        val createsCalendarEvent = listOf(
            "запланируй", "запланировать", "добавь в календарь", "добавь событие",
            "создай событие", "запиши в календарь", "занеси в календарь", "назначь встречу", "поставь встречу"
        ).any { it in normalizedCallPrompt }
        val changesCalendarEvent = listOf("событи", "встреч", "календар").any { it in normalizedCallPrompt } &&
            listOf("измени", "изменить", "поменяй", "поменять", "перенеси", "перенести", "сдвинь",
                "передвинь", "обнови", "редактируй", "отредактируй", "удали", "удалить", "убери",
                "отмени", "отменить", "сотри").any { it in normalizedCallPrompt }
        val reminderWriteRequest = "напомин" in normalizedCallPrompt && listOf(
            "напомни", "напомнить", "создай", "создать", "добавь", "добавить", "сделай",
            "поставь", "поставить", "запланируй", "запланировать", "обнови", "обновить",
            "измени", "изменить", "перенеси", "перенести"
        ).any { it in normalizedCallPrompt }
        val locationRequest = listOf(
            "где я", "местополож", "геопозиц", "координат", "найди меня", "где находится телефон"
        ).any { it in normalizedCallPrompt }
        val bluetoothRequest = listOf("блютуз", "bluetooth").any { it in normalizedCallPrompt }
        val calendarRequest = createsCalendarEvent || changesCalendarEvent
        val mentionsCalendarData = listOf("календар", "событи", "встреч", "план", "мои планы", "что запланировано").any {
            it in normalizedCallPrompt
        }
        val calendarReadRequest = mentionsCalendarData && listOf(
            "покажи", "показать", "найди", "найти", "список", "какие", "что", "посмотреть",
            "просмотр", "мои планы", "что запланировано", "на сегодня", "на завтра",
            "недел", "месяц", "когда"
        ).any { it in normalizedCallPrompt }
        val calendarAccessRequest = calendarRequest || calendarReadRequest
        val localToolPermissions = buildList {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                reminderWriteRequest &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
            if (locationRequest &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (bluetoothRequest && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (localToolPermissions.isNotEmpty()) {
            pendingToolPermissionPrompt = prompt
            pendingToolPermissions = localToolPermissions
            context.stopService(Intent(context, WakeWordService::class.java))
            localToolPermissionLauncher.launch(localToolPermissions.toTypedArray())
            return@submit
        }
        val needCalendarRead = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        val needCalendarWrite = calendarRequest &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
        if (calendarAccessRequest && (needCalendarRead || needCalendarWrite)) {
            pendingCalendarPermissionPrompt = prompt
            pendingCalendarNeedsWrite = calendarRequest
            val permissions = buildList {
                if (needCalendarRead) add(Manifest.permission.READ_CALENDAR)
                if (needCalendarWrite) add(Manifest.permission.WRITE_CALENDAR)
            }.toTypedArray()
            context.stopService(Intent(context, WakeWordService::class.java))
            calendarWritePermissionLauncher.launch(permissions)
            return@submit
        }
        val hasPendingNumberChoice = AndroidToolRegistry.hasPendingCallSelection(context)
        val cancelsPendingCall = normalizedCallPrompt in listOf(
            "отмена", "отмени", "не надо", "не звони", "отбой", "cancel"
        )
        val needPhonePermission = (explicitCall || (hasPendingNumberChoice && !cancelsPendingCall)) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED
        val needsContactRead = explicitContactSearch || (explicitCall && !hasDirectNumber)
        val needContactsPermission = needsContactRead &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        if (needPhonePermission || needContactsPermission) {
            pendingCallPermissionPrompt = prompt
            pendingCallNeedsPhone = needPhonePermission
            pendingCallNeedsContacts = needsContactRead
            val permissions = buildList {
                if (needPhonePermission) add(Manifest.permission.CALL_PHONE)
                if (needContactsPermission) add(Manifest.permission.READ_CONTACTS)
            }.toTypedArray()
            context.stopService(Intent(context, WakeWordService::class.java))
            callPermissionLauncher.launch(permissions)
            return@submit
        }
        val attachedImage = pendingImageData
        if (prompt.isBlank() && attachedImage == null) return@submit
        input = ""
        pendingImageData = null
        val historyMessages = messages + ChatMessage("user", prompt, attachedImage)
        val visibleMessages = historyMessages + ChatMessage("assistant", "")
        messages = visibleMessages
        busy = true
        progressStatus = "Подготавливаю запрос…"
        errorMessage = null

        val toolHistory = buildList {
            add(CadeChatTurn("system", buildString {
                append("Ты Cade — помощник с доступом к инструментам Android на этом телефоне. ")
                append("Не утверждай, что у тебя нет доступа к календарю, будильникам, таймерам или состоянию батареи: ")
                append("Для создания события в календаре ОБЯЗАТЕЛЬНО используй create_calendar_event; если время не указано, передай date YYYY-MM-DD и all_day=true. Для поиска используй search_calendar_events, для просмотра дат и конкретных вхождений — list_calendar_events. Перед изменением или удалением найди запись и возьми её ID. Если событие повторяется, выбери нужное вхождение из list_calendar_events и передай instance_begin_epoch_ms и instance_end_epoch_ms; не удаляй и не меняй всю серию вместо одного вхождения. Затем используй update_calendar_event или delete_calendar_event. Не используй заметки вместо календаря. ")
                append("Для редактирования или удаления заметок сначала вызови list_notes или search_notes, затем update_note или delete_note с настоящим ID. Для локальных напоминаний используй list_reminders, затем update_reminder или cancel_reminder. Не выдумывай ID. ")
                append("Для будильников set_alarm создаёт новый. show_alarms открывает список системных Часов, delete_alarm отключает будильник по названию или времени, update_alarm заменяет старый по old_label либо old_hour+old_minute и устанавливает новый. Android не даёт читать список будильников напрямую. Таймер — set_timer; батарея — get_device_status. ")
                append("Если пользователь явно просит позвонить, набрать или вызвать человека либо номер, ОБЯЗАТЕЛЬНО вызови call_contact. Не используй search_contacts вместо звонка и не отвечай только инструкцией. Если найден один уникальный номер, вызов начинается сразу без дополнительного подтверждения. Если номеров несколько, покажи список и жди выбора; после выбора вызови соответствующий номер немедленно без подтверждения. Считай номера одинаковыми, если после удаления пробелов и знаков остаются те же цифры. ")
                append("Если инструмент вернул ошибку или запросил разрешение, честно сообщи именно результат. ")
                append("Текущая дата и время телефона: ")
                append(java.text.SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm:ss", Locale("ru")).format(java.util.Date()))
                append("; часовой пояс: ")
                append(java.util.TimeZone.getDefault().id)
                append(". Используй это время для вопросов о сегодняшней дате и дне недели.")
            }))
            if (memoryEnabled && !incognito) {
                val recalled = CadeMemoryStore.findRelevant(context, prompt, conversationId)
                if (recalled.isNotBlank()) add(CadeChatTurn("system",
                    "Ниже — фрагменты прошлых обычных чатов, найденные локально по теме текущего сообщения. Используй их только как контекст, не считай безусловно актуальными фактами:\\n" + recalled))
            }
            addAll(historyMessages.map { message ->
                val content: Any = if (message.imageData == null) message.text else JSONArray()
                    .put(JSONObject().put("type", "text").put("text", message.text))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", message.imageData)))
                CadeChatTurn(message.role, content)
            })
        }
        val historyJson = JSONArray().apply {
            toolHistory.forEach { turn ->
                put(JSONObject().put("role", turn.role).put("content", turn.content))
            }
        }
        val displayJson = JSONArray().apply {
            visibleMessages.forEach { message ->
                put(JSONObject().put("role", message.role).put("text", message.text)
                    .put("has_image", message.imageData != null))
            }
        }
        val request = JSONObject()
            .put("endpoint", endpoint.trim().trimEnd('/'))
            .put("api_key", apiKey)
            .put("model", model)
            .put("conversation_id", conversationId)
            .put("memory_enabled", memoryEnabled)
            .put("incognito", incognito)
            .put("history", historyJson)
            .put("display_messages", displayJson)
        try {
            CadeResponseService.enqueue(context, request)
        } catch (e: Throwable) {
            busy = false
            errorMessage = e.message ?: "Не удалось запустить фоновый ответ."
            responsePrefs.edit()
                .putString(CadeResponseService.KEY_CONVERSATION_ID, conversationId)
                .putString(CadeResponseService.KEY_DISPLAY_MESSAGES, displayJson.toString())
                .putString(CadeResponseService.KEY_STATUS, "error")
                .putBoolean(CadeResponseService.KEY_RUNNING, false)
                .putString(CadeResponseService.KEY_ERROR, errorMessage)
                .apply()
        }
    }

    LaunchedEffect(approvedCallPermissionPrompt) {
        val prompt = approvedCallPermissionPrompt ?: return@LaunchedEffect
        approvedCallPermissionPrompt = null
        submitMessage(prompt)
    }

    LaunchedEffect(approvedCalendarPermissionPrompt) {
        val prompt = approvedCalendarPermissionPrompt ?: return@LaunchedEffect
        approvedCalendarPermissionPrompt = null
        submitMessage(prompt)
    }
    LaunchedEffect(approvedToolPermissionPrompt) {
        val prompt = approvedToolPermissionPrompt ?: return@LaunchedEffect
        approvedToolPermissionPrompt = null
        submitMessage(prompt)
    }
    LaunchedEffect(busy, queuedVoiceMessage) {
        if (!busy) {
            val queued = queuedVoiceMessage ?: return@LaunchedEffect
            queuedVoiceMessage = null
            submitMessage(queued)
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == android.app.Activity.RESULT_OK && !spoken.isNullOrBlank()) {
            input = spoken
            submitMessage(spoken)
        }
        restartWakeWordServiceIfEnabled(context)
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val encoded = withContext(Dispatchers.IO) { encodeImage(context, uri) }
            pendingImageData = encoded
            if (encoded == null) errorMessage = "Не удалось прочитать изображение."
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) scope.launch { pendingImageData = withContext(Dispatchers.Default) { encodeBitmap(bitmap) } }
    }
    val localModelPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            localModelBusy = true
            localModelStatus = "Импортирую модель…"
            try {
                LiteRtFunctionGemmaRouter.release()
                withContext(Dispatchers.IO) { LocalModelStore.importModel(context, uri) }
                localModelStatus = LocalModelStore.modelStatus(context)
                errorMessage = null
            } catch (error: Throwable) {
                localModelStatus = "Ошибка импорта: ${error.message ?: "неизвестная ошибка"}"
            } finally {
                localModelBusy = false
            }
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Слушаю")
            }
            speechLauncher.launch(intent)
        } else {
            errorMessage = "Для голосового ввода нужен доступ к микрофону."
            restartWakeWordServiceIfEnabled(context)
        }
    }
    val startVoiceCapture: () -> Unit = {
        context.stopService(Intent(context, WakeWordService::class.java))
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Слушаю")
            }
            speechLauncher.launch(intent)
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(pendingVoiceMode) {
        val mode = pendingVoiceMode ?: return@LaunchedEffect
        if (mode == WakeWordService.MODE_NEW_CHAT_AND_DICTATE) {
            conversationId = UUID.randomUUID().toString()
            messages = emptyList()
            input = ""
            pendingImageData = null
            errorMessage = null
            incognito = false
            scope.launch { drawerState.close() }
        }
        kotlinx.coroutines.delay(300)
        startVoiceCapture()
        onVoiceModeHandled()
    }

    LaunchedEffect(busy) {
        if (busy) context.stopService(Intent(context, WakeWordService::class.java))
        else restartWakeWordServiceIfEnabled(context)
    }
    val wakePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val microphoneGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (microphoneGranted && (wakeWhenMinimized || wakeWhenLocked)) {
            val serviceIntent = Intent(context, WakeWordService::class.java)
            ContextCompat.startForegroundService(context, serviceIntent)
            voiceStatus = if (wakeWhenLocked) "Ожидание фразы даже при заблокированном экране" else "Ожидание фразы в фоне"
        } else {
            context.stopService(Intent(context, WakeWordService::class.java))
            voiceStatus = "Голосовой вызов выключен"
            if (!microphoneGranted) errorMessage = "Без разрешения на микрофон фоновое ожидание невозможно."
        }
    }
    val settingsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionStates = loadPermissionStates(context)
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFB7A7FF), background = Color(0xFF111218), surface = Color(0xFF1B1D26))) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !busy,
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.fillMaxHeight().widthIn(max = 360.dp),
                    drawerContainerColor = Color(0xFF1B1D26)
                ) {
                    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("История чатов", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { scope.launch { drawerState.close() } }) { Text("Назад") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(onClick = createNewChat, enabled = !busy) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Новый чат")
                            }
                        }
                        OutlinedTextField(
                            value = historySearch,
                            onValueChange = { historySearch = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            singleLine = true,
                            label = { Text("Поиск по чатам") }
                        )
                        when {
                            !memoryEnabled -> {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text(
                                        "Чтобы сохранять и открывать историю, включи память Cade в настройках.",
                                        modifier = Modifier.padding(24.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            filteredHistory.isEmpty() -> {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (historyChats.isEmpty()) "Сохранённых чатов пока нет." else "По запросу ничего не найдено.",
                                        modifier = Modifier.padding(24.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            else -> LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredHistory, key = { it.id }) { chat ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (chat.id == conversationId && !incognito)
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f)
                                                    .clickable(enabled = !busy) { openSavedChat(chat) }
                                                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp)
                                            ) {
                                                Text(
                                                    chat.title,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (chat.preview.isNotBlank()) {
                                                    Text(
                                                        chat.preview,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(
                                                    formatChatDate(chat.updatedAt),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Box {
                                                IconButton(onClick = { openChatMenu = chat.id }) {
                                                    Icon(Icons.Default.MoreVert, contentDescription = "Действия с чатом")
                                                }
                                                DropdownMenu(
                                                    expanded = openChatMenu == chat.id,
                                                    onDismissRequest = { openChatMenu = null }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("Переименовать") },
                                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                                        onClick = {
                                                            renameTitle = chat.title
                                                            renameTarget = chat
                                                            openChatMenu = null
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Удалить с телефона") },
                                                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                                        onClick = {
                                                            deleteChatTarget = chat
                                                            openChatMenu = null
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) {
        Scaffold(
            modifier = Modifier.imePadding(),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                "Cade",
                                modifier = Modifier.clickable {
                                    historyChats = CadeMemoryStore.listConversations(context)
                                    scope.launch { drawerState.open() }
                                }
                            )
                            Text(
                                model.ifBlank { "Подключи модель" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clickable(enabled = models.isNotEmpty()) { menu = true }
                            )
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                models.forEach { id ->
                                    DropdownMenuItem(text = { Text(id) }, onClick = { model = id; prefs.edit().putString("model", id).apply(); menu = false }) 
                                }
                            }
                        }
                    },
                    actions = {
                        TextButton(onClick = {
                            conversationId = UUID.randomUUID().toString()
                            messages = emptyList()
                            pendingImageData = null
                            incognito = !incognito
                        }, enabled = !busy) { Text(if (incognito) "Инкогнито: вкл." else "Инкогнито") }
                        IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, contentDescription = "Настройки") }
                    }
                )
            },
            bottomBar = {
                Surface(
                    modifier = Modifier.navigationBarsPadding(),
                    tonalElevation = 4.dp
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        if (pendingImageData != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Фото прикреплено", color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                TextButton(onClick = { pendingImageData = null }) { Text("Убрать") }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { galleryLauncher.launch("image/*") }, enabled = !busy) { Icon(Icons.Default.Image, contentDescription = "Выбрать фото") }
                        IconButton(onClick = { cameraLauncher.launch(null) }, enabled = !busy) { Icon(Icons.Default.CameraAlt, contentDescription = "Сделать фото") }
                        BasicTextField(
                            value = input, onValueChange = { input = it },
                            modifier = Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(22.dp)).padding(14.dp),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                            decorationBox = { inner -> Box { if (input.isEmpty()) Text("Напиши сообщение…"); inner() } }
                        )
                        IconButton(enabled = !busy, onClick = { startVoiceCapture() }) {
                            Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод")
                        }
                        if (busy) {
                            IconButton(onClick = { CadeResponseService.cancel(context, conversationId) }) {
                                Icon(Icons.Default.Stop, contentDescription = "Остановить генерацию")
                            }
                        } else {
                            IconButton(enabled = (input.isNotBlank() || pendingImageData != null), onClick = {
                                submitMessage(null)
                            }) { Icon(Icons.Default.Send, contentDescription = "Отправить") }
                        }
                        }
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                if (messages.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Привет, я Cade", style = MaterialTheme.typography.headlineSmall)
                        Text("Локальный AI-ассистент", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(voiceStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { settings = true }) { Text("Настроить подключение") }
                    }
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(messages) { message ->
                        val isUserMessage = message.role == "user"
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (isUserMessage) Arrangement.End else Arrangement.Start
                        ) {
                            Column(
                                modifier = if (isUserMessage) Modifier.fillMaxWidth(.88f)
                                    else Modifier.weight(1f, fill = false).fillMaxWidth(.88f),
                                horizontalAlignment = if (isUserMessage) Alignment.End else Alignment.Start
                            ) {
                                Surface(
                                    color = if (isUserMessage) Color(0xFF353044) else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(14.dp)) {
                                        if (message.imageData != null) Text("📷 Фото", color = MaterialTheme.colorScheme.primary)
                                        if (message.text.isNotBlank()) {
                                            SelectionContainer { Text(message.text) }
                                        } else if (busy && message.role == "assistant") {
                                            Text(
                                                progressStatus.ifBlank { "Обрабатываю запрос…" },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                if (isUserMessage && (message.text.isNotBlank() || message.imageData != null)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = {
                                                if (message.text.isNotBlank()) {
                                                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                                    clipboard?.setPrimaryClip(ClipData.newPlainText("Cade", message.text))
                                                    Toast.makeText(context, "Сообщение скопировано", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            enabled = message.text.isNotBlank()
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Скопировать сообщение")
                                        }
                                        IconButton(
                                            onClick = {
                                                if (!busy) {
                                                    pendingImageData = message.imageData?.takeUnless { it == "background-image" }
                                                    submitMessage(message.text)
                                                }
                                            },
                                            enabled = !busy
                                        ) {
                                            Icon(Icons.Default.Replay, contentDescription = "Повторить отправку")
                                        }
                                    }
                                }
                            }
                            if (message.role == "assistant" && message.text.isNotBlank()) {
                                IconButton(onClick = {
                                    tts.language = Locale("ru", "RU")
                                    tts.speak(message.text, TextToSpeech.QUEUE_FLUSH, null, "cade-response")
                                }) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = "Озвучить ответ")
                                }
                            }
                        }
                    }
                }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        }
        if (showMemoryConsent) AlertDialog(
            onDismissRequest = {
                memoryEnabled = false
                prefs.edit().putBoolean("memory_enabled", false).putBoolean("memory_consent_decided", true).apply()
                showMemoryConsent = false
            },
            title = { Text("Разрешить Cade использовать память?") },
            text = { Text("Если включить память, Cade будет сохранять текст обычных переписок в закрытом хранилище приложения на этом телефоне и искать в них контекст для будущих ответов. Фотографии не сохраняются. Найденные фрагменты прошлых чатов могут передаваться выбранной модели вместе с запросом как контекст; синхронизация с Gateway включается отдельно и только по отдельному согласию в настройках. В любой момент можно выключить память или удалить сохранённые записи. Для отдельных разговоров доступен режим инкогнито.") },
            confirmButton = {
                Button(onClick = {
                    memoryEnabled = true
                    prefs.edit().putBoolean("memory_enabled", true).putBoolean("memory_consent_decided", true).apply()
                    showMemoryConsent = false
                }) { Text("Разрешить память") }
            },
            dismissButton = {
                TextButton(onClick = {
                    memoryEnabled = false
                    prefs.edit().putBoolean("memory_enabled", false).putBoolean("memory_consent_decided", true).apply()
                    showMemoryConsent = false
                }) { Text("Не разрешать") }
            }
        )
        if (showSyncConsent) AlertDialog(
            onDismissRequest = { showSyncConsent = false },
            title = { Text("Разрешить синхронизацию памяти?") },
            text = { Text("Текст обычных переписок будет передаваться с этого телефона на твой компьютер по локальной сети и храниться в Cade Gateway. При синхронизации Cade также получает записи с компьютера. Фотографии и чаты инкогнито не передаются. Доступ защищён отдельным токеном Gateway. Можно отключить синхронизацию в любой момент; уже отправленные копии останутся на компьютере, пока ты отдельно их не удалишь.") },
            confirmButton = {
                Button(onClick = {
                    memorySyncEnabled = true
                    prefs.edit().putBoolean("memory_sync_enabled", true).apply()
                    showSyncConsent = false
                    memorySyncStatus = "Синхронизация разрешена"
                }) { Text("Разрешить") }
            },
            dismissButton = {
                TextButton(onClick = { showSyncConsent = false }) { Text("Отмена") }
            }
        )
        if (showClearRemoteMemoryConfirm) AlertDialog(
            onDismissRequest = { showClearRemoteMemoryConfirm = false },
            title = { Text("Удалить память с компьютера?") },
            text = { Text("Будут удалены все переписки, ранее синхронизированные на Cade Gateway. Локальная память на телефоне останется. Это действие нельзя отменить.") },
            confirmButton = {
                Button(onClick = {
                    showClearRemoteMemoryConfirm = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val base = endpoint.trim().trimEnd('/')
                                if (!isSafeMemorySyncEndpoint(base)) error("Используй HTTPS или IP-адрес приватной локальной сети.")
                                val request = Request.Builder().url("$base/memory")
                                    .header("Authorization", "Bearer $apiKey").delete().build()
                                client.newCall(request).execute().use { response ->
                                    if (!response.isSuccessful) error("Gateway вернул HTTP ${response.code}")
                                }
                            }
                            memorySyncStatus = "Копия на компьютере удалена"
                        } catch (e: Throwable) {
                            memorySyncStatus = "Не удалось удалить копию: ${e.message ?: "нет соединения"}"
                        }
                    }
                }) { Text("Удалить копию") }
            },
            dismissButton = { TextButton(onClick = { showClearRemoteMemoryConfirm = false }) { Text("Отмена") } }
        )
        if (showClearMemoryConfirm) AlertDialog(
            onDismissRequest = { showClearMemoryConfirm = false },
            title = { Text("Удалить всю локальную память?") },
            text = { Text("Будут удалены только переписки из памяти на этом телефоне. Заметки, задачи, напоминания и настройки останутся.") },
            confirmButton = {
                Button(onClick = {
                    CadeResponseService.clear(context)
                    CadeMemoryStore.clear(context)
                    historyChats = emptyList()
                    showClearMemoryConfirm = false
                    messages = emptyList()
                    conversationId = UUID.randomUUID().toString()
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { showClearMemoryConfirm = false }) { Text("Отмена") } }
        )
        if (showFullWipeConfirm) AlertDialog(
            onDismissRequest = { showFullWipeConfirm = false },
            title = { Text("Полностью очистить Cade?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("С телефона будут удалены все данные Cade: переписки и память, заметки, задачи, напоминания, настройки подключения и токен. Все запланированные напоминания Cade будут отменены. Личные фотографии, контакты, календарь и системные будильники не затрагиваются. Выданные Android-разрешения управляются самой системой и после очистки могут остаться включёнными.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = deleteRemoteOnFullWipe, onCheckedChange = { deleteRemoteOnFullWipe = it })
                        Text("Также удалить синхронизированную память с компьютера")
                    }
                    Text("Для удаления копии на компьютере нужен доступный Gateway в локальной сети. Если удаление не удастся, локальные данные останутся нетронутыми.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    showFullWipeConfirm = false
                    scope.launch {
                        try {
                            if (deleteRemoteOnFullWipe) {
                                withContext(Dispatchers.IO) {
                                    val base = endpoint.trim().trimEnd('/')
                                    if (!isSafeMemorySyncEndpoint(base)) error("Используй HTTPS или IP-адрес приватной локальной сети.")
                                    if (apiKey.isBlank()) error("Не указан токен Gateway.")
                                    val request = Request.Builder().url("$base/memory")
                                        .header("Authorization", "Bearer $apiKey").delete().build()
                                    client.newCall(request).execute().use { response ->
                                        if (!response.isSuccessful) error("Gateway вернул HTTP ${response.code}")
                                    }
                                }
                            }
                            LiteRtFunctionGemmaRouter.release()
                            CadeResponseService.clear(context)
                            withContext(Dispatchers.IO) { CadeDataCleaner.clearLocal(context) }
                            endpoint = ""
                            apiKey = ""
                            model = ""
                            models = emptyList()
                            localRouterEnabled = false
                            localOnlyEnabled = false
                            localModelStatus = "Модель не установлена"
                            localRouterPrefs.edit().clear().apply()
                            permissionStates = loadPermissionStates(context)
                            memoryEnabled = false
                            memorySyncEnabled = false
                            wakeWhenMinimized = false
                            wakeWhenLocked = false
                            incognito = false
                            messages = emptyList()
                            historyChats = emptyList()
                            input = ""
                            pendingImageData = null
                            conversationId = UUID.randomUUID().toString()
                            memorySyncStatus = "Данные Cade полностью очищены"
                            voiceStatus = "Голосовой вызов выключен"
                            settings = false
                            showMemoryConsent = true
                            errorMessage = null
                        } catch (e: Throwable) {
                            errorMessage = "Очистка не завершена: ${e.message ?: "ошибка соединения"}. Локальные данные сохранены."
                        }
                    }
                }) { Text("Удалить всё") }
            },
            dismissButton = { TextButton(onClick = { showFullWipeConfirm = false }) { Text("Отмена") } }
        )
        renameTarget?.let { chat ->
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text("Переименовать чат") },
                text = {
                    OutlinedTextField(
                        value = renameTitle,
                        onValueChange = { renameTitle = it },
                        singleLine = true,
                        label = { Text("Название чата") }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val newTitle = renameTitle.trim()
                            if (newTitle.isNotBlank()) {
                                CadeMemoryStore.renameConversation(context, chat.id, newTitle)
                                historyChats = CadeMemoryStore.listConversations(context)
                            }
                            renameTarget = null
                        },
                        enabled = renameTitle.isNotBlank()
                    ) { Text("Сохранить") }
                },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Отмена") } }
            )
        }
        deleteChatTarget?.let { chat ->
            AlertDialog(
                onDismissRequest = { deleteChatTarget = null },
                title = { Text("Удалить чат?") },
                text = { Text("Чат будет удалён с этого телефона. Синхронизированная копия на компьютере этим действием не удаляется.") },
                confirmButton = {
                    Button(onClick = {
                        CadeMemoryStore.deleteConversation(context, chat.id)
                        historyChats = CadeMemoryStore.listConversations(context)
                        if (conversationId == chat.id) {
                            conversationId = UUID.randomUUID().toString()
                            messages = emptyList()
                            incognito = false
                        }
                        deleteChatTarget = null
                    }) { Text("Удалить") }
                },
                dismissButton = { TextButton(onClick = { deleteChatTarget = null }) { Text("Отмена") } }
            )
        }
        if (settings) AlertDialog(
            onDismissRequest = { settings = false },
            title = { Text("Настройки Cade") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.65f).dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Память Cade", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (memoryEnabled) "Память включена" else "Память выключена")
                            Text("Локальные записи: ${CadeMemoryStore.conversationCount(context)} чатов", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = memoryEnabled, onCheckedChange = {
                            memoryEnabled = it
                            prefs.edit().putBoolean("memory_enabled", it).putBoolean("memory_consent_decided", true).apply()
                        })
                    }
                    Text("При включении Cade сохраняет текст обычных чатов на этом телефоне и может находить в них полезные фрагменты. Фото не сохраняются. При ответе найденные фрагменты передаются выбранной модели как часть запроса. Инкогнито-чаты не читают и не пополняют память.", style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Синхронизация с компьютером", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (memorySyncEnabled) "Синхронизация разрешена" else "Только локальная память")
                            Text("Отдельное согласие, не включается вместе с памятью.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = memorySyncEnabled, onCheckedChange = { enabled ->
                            if (enabled && !memorySyncEnabled) showSyncConsent = true
                            else {
                                memorySyncEnabled = false
                                prefs.edit().putBoolean("memory_sync_enabled", false).apply()
                                memorySyncStatus = "Синхронизация выключена"
                            }
                        })
                    }
                    Text(memorySyncStatus, style = MaterialTheme.typography.bodySmall)
                    Button(
                        enabled = memorySyncEnabled && memoryEnabled && endpoint.isNotBlank() && !busy,
                        onClick = {
                            scope.launch {
                                memorySyncStatus = "Синхронизация…"
                                try {
                                    if (!isSafeMemorySyncEndpoint(endpoint)) {
                                        error("Для синхронизации используй HTTPS или IP-адрес приватной локальной сети.")
                                    }
                                    withContext(Dispatchers.IO) {
                                        val base = endpoint.trim().trimEnd('/')
                                        val auth = "Bearer $apiKey"
                                        val getRequest = Request.Builder().url("$base/memory")
                                            .header("Authorization", auth).get().build()
                                        val remote = client.newCall(getRequest).execute().use { response ->
                                            if (!response.isSuccessful) error("Gateway вернул HTTP ${response.code}")
                                            JSONObject(response.body?.string().orEmpty())
                                        }
                                        CadeMemoryStore.mergeSnapshot(context, remote)
                                        val snapshot = CadeMemoryStore.exportSnapshot(context)
                                        val body = snapshot.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                                        val putRequest = Request.Builder().url("$base/memory")
                                            .header("Authorization", auth).put(body).build()
                                        client.newCall(putRequest).execute().use { response ->
                                            if (!response.isSuccessful) error("Gateway вернул HTTP ${response.code}")
                                        }
                                    }
                                    memorySyncStatus = "Память синхронизирована"
                                } catch (e: Throwable) {
                                    memorySyncStatus = "Ошибка синхронизации: ${e.message ?: "нет соединения"}"
                                }
                            }
                        }
                    ) { Text("Синхронизировать сейчас") }
                    Text("Двусторонняя синхронизация текстовых переписок с Cade Gateway.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { showClearMemoryConfirm = true }) { Text("Удалить всю локальную память") }
                    TextButton(onClick = { deleteRemoteOnFullWipe = memorySyncEnabled; showFullWipeConfirm = true }) { Text("Полностью очистить все данные Cade") }
                    Divider()
                    Text("Подключение к ЛЛМ", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("Адрес API, например http://192.168.1.10:8765/v1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API-ключ") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Divider()
                    Text("Локальная модель", style = MaterialTheme.typography.titleSmall)
                    Text(
                        localModelStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (LocalModelStore.isInstalled(context)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Cade использует Android LiteRT-LM с CPU backend. Для Gemma 4 E4B выбирай gemma-4-E4B-it.litertlm — не варианты -web или -gpu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Локальная маршрутизация", modifier = Modifier.weight(1f))
                        Switch(
                            checked = localRouterEnabled,
                            enabled = LocalModelStore.isInstalled(context) && !localModelBusy && !localOnlyEnabled,
                            onCheckedChange = { enabled ->
                                localRouterEnabled = enabled
                                localRouterPrefs.edit().putBoolean(LocalModelStore.KEY_ENABLED, enabled).apply()
                                if (!enabled) scope.launch { LiteRtFunctionGemmaRouter.release() }
                            }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Использовать только локальную модель", modifier = Modifier.weight(1f))
                        Switch(
                            checked = localOnlyEnabled,
                            enabled = LocalModelStore.isInstalled(context) && !localModelBusy,
                            onCheckedChange = { enabled ->
                                localOnlyEnabled = enabled
                                localRouterPrefs.edit().putBoolean(LocalModelStore.KEY_LOCAL_ONLY, enabled).apply()
                            }
                        )
                    }
                    if (localOnlyEnabled) {
                        Text(
                            "Запросы и Android-действия выполняются на телефоне без Gateway. Разрешения и подтверждения Android сохраняются; обработка фото пока не поддерживается.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (localModelBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            enabled = !localModelBusy,
                            onClick = { localModelPickerLauncher.launch(arrayOf("*/*")) }
                        ) { Text("Импортировать файл") }
                        Button(
                            modifier = Modifier.weight(1f),
                            enabled = !localModelBusy,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/blob/main/gemma-4-E4B-it.litertlm")
                                        )
                                    )
                                }.onFailure {
                                    errorMessage = "Не удалось открыть страницу модели: ${it.message ?: "ошибка"}"
                                }
                            }
                        ) { Text("Скачать") }
                    }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = LocalModelStore.isInstalled(context) && !localModelBusy && !busy,
                        onClick = {
                            scope.launch {
                                localModelBusy = true
                                try {
                                    LiteRtFunctionGemmaRouter.release()
                                    Toast.makeText(
                                        context,
                                        "Локальная модель выгружена из памяти. Файл сохранён.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (error: Throwable) {
                                    errorMessage = "Не удалось выгрузить модель из памяти: ${error.message ?: "ошибка"}"
                                } finally {
                                    localModelBusy = false
                                }
                            }
                        }
                    ) { Text("Выгрузить из памяти") }
                    Text(
                        "Освобождает оперативную память, но не удаляет файл модели. При следующем локальном запросе она загрузится снова.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Divider()
                    Text("Разрешения Android", style = MaterialTheme.typography.titleSmall)
                    val openAppSettings = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }.onFailure {
                            errorMessage = "Не удалось открыть настройки Android."
                        }
                    }
                    val changeRuntimePermission: (Boolean, Array<String>) -> Unit = { enabled, requested ->
                        if (enabled) {
                            settingsPermissionLauncher.launch(requested)
                        } else {
                            Toast.makeText(context, "Отключи доступ в настройках Android.", Toast.LENGTH_SHORT).show()
                            openAppSettings()
                        }
                    }
                    PermissionToggleRow(
                        title = "Уведомления",
                        checked = permissionStates["notifications"] == true
                    ) { enabled ->
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            changeRuntimePermission(enabled, arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        } else {
                            openAppSettings()
                        }
                    }
                    PermissionToggleRow(
                        title = "Микрофон",
                        checked = permissionStates["microphone"] == true
                    ) { enabled ->
                        changeRuntimePermission(enabled, arrayOf(Manifest.permission.RECORD_AUDIO))
                    }
                    PermissionToggleRow(
                        title = "Контакты",
                        checked = permissionStates["contacts"] == true
                    ) { enabled ->
                        changeRuntimePermission(enabled, arrayOf(Manifest.permission.READ_CONTACTS))
                    }
                    PermissionToggleRow(
                        title = "Чтение календаря",
                        checked = permissionStates["calendar_read"] == true
                    ) { enabled ->
                        changeRuntimePermission(enabled, arrayOf(Manifest.permission.READ_CALENDAR))
                    }
                    PermissionToggleRow(
                        title = "Запись в календарь",
                        checked = permissionStates["calendar_write"] == true
                    ) { enabled ->
                        changeRuntimePermission(enabled, arrayOf(Manifest.permission.WRITE_CALENDAR))
                    }
                    PermissionToggleRow(
                        title = "Телефонные вызовы",
                        checked = permissionStates["calls"] == true
                    ) { enabled ->
                        changeRuntimePermission(enabled, arrayOf(Manifest.permission.CALL_PHONE))
                    }
                    PermissionToggleRow(
                        title = "Геолокация",
                        checked = permissionStates["location"] == true
                    ) { enabled ->
                        changeRuntimePermission(
                            enabled,
                            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                        )
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        PermissionToggleRow(
                            title = "Bluetooth",
                            checked = permissionStates["bluetooth"] == true
                        ) { enabled ->
                            changeRuntimePermission(enabled, arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                        }
                    }
                    PermissionToggleRow(
                        title = "Изменение системных настроек",
                        checked = permissionStates["system_settings"] == true
                    ) {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }.onFailure {
                            errorMessage = "Не удалось открыть настройки системного доступа."
                        }
                    }
                    Text("Голосовая активация", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = wakeWhenMinimized, onCheckedChange = { wakeWhenMinimized = it })
                        Column {
                            Text("Когда приложение свёрнуто")
                            Text("Постоянно ждёт «Привет, Кэйд». В открытом чате короткое «Кэйд» включает диктовку.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = wakeWhenLocked, onCheckedChange = { wakeWhenLocked = it })
                        Column {
                            Text("На заблокированном экране")
                            Text("Отдельное разрешение слушать микрофон при заблокированном телефоне.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Статус: $voiceStatus", style = MaterialTheme.typography.bodySmall)
                    Text("Android может ограничивать фоновый микрофон энергосбережением. Для надёжной работы разреши Cade работу без ограничений батареи.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = {
                    prefs.edit().putString("endpoint", endpoint.trim().trimEnd('/')).putString("key", apiKey).putString("model", model)
                        .putBoolean("wake_minimized", wakeWhenMinimized).putBoolean("wake_locked", wakeWhenLocked).apply()
                    settings = false
                    if (wakeWhenMinimized || wakeWhenLocked) {
                        wakePermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                    } else {
                        context.stopService(Intent(context, WakeWordService::class.java))
                        voiceStatus = "Голосовой вызов выключен"
                    }
                    scope.launch {
                        if (localOnlyEnabled) {
                            models = emptyList()
                            errorMessage = null
                        } else {
                            try {
                                models = withContext(Dispatchers.IO) {
                                    val req = Request.Builder().url(endpoint.trimEnd('/') + "/models").header("Authorization", "Bearer " + apiKey).build()
                                    client.newCall(req).execute().use { res ->
                                        if (!res.isSuccessful) error("Не удалось получить модели: HTTP " + res.code)
                                        val data = JSONObject(res.body?.string().orEmpty()).optJSONArray("data") ?: JSONArray()
                                        (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
                                    }
                                }
                                if (model.isBlank() || model !in models) model = models.firstOrNull().orEmpty()
                                prefs.edit().putString("model", model).apply()
                                errorMessage = null
                            } catch (e: Throwable) { errorMessage = e.message ?: "Ошибка подключения" }
                        }
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { settings = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun PermissionToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun loadPermissionStates(context: Context): Map<String, Boolean> {
    fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val notificationsEnabled =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            granted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        }

    val locationGranted = granted(Manifest.permission.ACCESS_COARSE_LOCATION) ||
        granted(Manifest.permission.ACCESS_FINE_LOCATION)

    return mapOf(
        "notifications" to notificationsEnabled,
        "microphone" to granted(Manifest.permission.RECORD_AUDIO),
        "contacts" to granted(Manifest.permission.READ_CONTACTS),
        "calendar_read" to granted(Manifest.permission.READ_CALENDAR),
        "calendar_write" to granted(Manifest.permission.WRITE_CALENDAR),
        "calls" to granted(Manifest.permission.CALL_PHONE),
        "location" to locationGranted,
        "bluetooth" to (
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
                granted(Manifest.permission.BLUETOOTH_CONNECT)
            ),
        "system_settings" to android.provider.Settings.System.canWrite(context)
    )
}

private fun isSafeMemorySyncEndpoint(value: String): Boolean {
    val uri = Uri.parse(value.trim())
    if (uri.scheme.equals("https", ignoreCase = true)) return true
    if (!uri.scheme.equals("http", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    if (host == "localhost") return true
    if (host.contains(':')) {
        return host == "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")
    }

    val octets = host.split(".").map { it.toIntOrNull() ?: return false }
    if (octets.size != 4 || octets.any { it !in 0..255 }) return false
    val (first, second) = octets
    return first == 10 ||
        first == 127 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168) ||
        (first == 169 && second == 254)
}

private fun formatChatDate(timestamp: Long): String =
    if (timestamp > 0L) java.text.SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru")).format(java.util.Date(timestamp))
    else ""

private fun encodeImage(context: Context, uri: Uri): String? {
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
    return encodeBitmap(bitmap)
}

private fun encodeBitmap(source: Bitmap): String {
    val maxSide = 1280
    val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
    val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true) else source
    val output = java.io.ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)
    if (bitmap !== source) bitmap.recycle()
    return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
}
