package com.itsnotmyday.cade

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
import java.util.concurrent.TimeUnit

private data class ChatMessage(val role: String, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(17, 18, 24)
        window.navigationBarColor = android.graphics.Color.rgb(17, 18, 24)
        setContent { CadeApp(intent.getStringExtra(WakeWordService.EXTRA_WAKE_COMMAND).orEmpty()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CadeApp(initialPrompt: String = "") {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as ComponentActivity
    val prefs = remember { context.getSharedPreferences("cade", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "") ?: "") }
    var apiKey by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var model by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(listOf<String>()) }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var input by remember { mutableStateOf(initialPrompt) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(endpoint.isBlank()) }
    var menu by remember { mutableStateOf(false) }
    var wakeWhenMinimized by remember { mutableStateOf(prefs.getBoolean("wake_minimized", false)) }
    var wakeWhenLocked by remember { mutableStateOf(prefs.getBoolean("wake_locked", false)) }
    var voiceStatus by remember { mutableStateOf("Голосовой вызов выключен") }

    val tts = remember { TextToSpeech(context) {} }
    DisposableEffect(tts) { onDispose { tts.shutdown() } }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Слушаю")
            }
            speechLauncher.launch(intent)
        } else errorMessage = "Для голосового ввода нужен доступ к микрофону."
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

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFB7A7FF), background = Color(0xFF111218), surface = Color(0xFF1B1D26))) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Column { Text("Cade"); Text(model.ifBlank { "Подключи модель" }, style = MaterialTheme.typography.labelSmall) } },
                    actions = {
                        TextButton(onClick = { menu = true }) { Text("Модель") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            models.forEach { id -> DropdownMenuItem(text = { Text(id) }, onClick = { model = id; menu = false }) }
                        }
                        IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, contentDescription = "Настройки") }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 4.dp) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = input, onValueChange = { input = it },
                            modifier = Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(22.dp)).padding(14.dp),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                            decorationBox = { inner -> Box { if (input.isEmpty()) Text("Напиши сообщение…"); inner() } }
                        )
                        IconButton(onClick = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Слушаю")
                                }
                                speechLauncher.launch(intent)
                            } else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }) { Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод") }
                        IconButton(enabled = input.isNotBlank() && !busy, onClick = {
                            val prompt = input.trim()
                            input = ""
                            val history = messages + ChatMessage("user", prompt)
                            messages = history + ChatMessage("assistant", "")
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        val msgJson = JSONArray().apply { history.forEach { put(JSONObject().put("role", it.role).put("content", it.text)) } }
                                        val payload = JSONObject().put("model", model).put("messages", msgJson).put("stream", true)
                                        val request = Request.Builder().url(endpoint.trimEnd('/') + "/chat/completions")
                                            .header("Authorization", "Bearer " + apiKey)
                                            .header("Content-Type", "application/json")
                                            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
                                        client.newCall(request).execute().use { response ->
                                            if (!response.isSuccessful) error("HTTP " + response.code + ": " + response.body?.string().orEmpty().take(300))
                                            val source = response.body?.source() ?: error("Пустой ответ")
                                            while (!source.exhausted()) {
                                                val line = source.readUtf8Line() ?: break
                                                if (!line.startsWith("data:")) continue
                                                val data = line.removePrefix("data:").trim()
                                                if (data == "[DONE]") break
                                                val delta = runCatching {
                                                    JSONObject(data).getJSONArray("choices").optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty()
                                                }.getOrDefault("")
                                                if (delta.isNotEmpty()) withContext(Dispatchers.Main) {
                                                    val copy = messages.toMutableList()
                                                    val last = copy.last()
                                                    copy[copy.lastIndex] = last.copy(text = last.text + delta)
                                                    messages = copy
                                                }
                                            }
                                        }
                                    }
                                } catch (e: Throwable) { errorMessage = e.message ?: "Ошибка подключения" }
                                busy = false
                            }
                        }) { Icon(Icons.Default.Send, contentDescription = "Отправить") }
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
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (message.role == "user") Arrangement.End else Arrangement.Start) {
                            Surface(color = if (message.role == "user") Color(0xFF353044) else MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f, fill = false).fillMaxWidth(.88f)) {
                                Text(message.text.ifBlank { if (busy) "…" else "" }, Modifier.padding(14.dp))
                            }
                            if (message.role == "assistant" && message.text.isNotBlank()) {
                                IconButton(onClick = { tts.language = Locale("ru", "RU"); tts.speak(message.text, TextToSpeech.QUEUE_FLUSH, null, "cade-response") }) {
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
        if (settings) AlertDialog(
            onDismissRequest = { settings = false },
            title = { Text("Настройки Cade") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Подключение к Strata", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("API URL, например https://pc.tailnet.ts.net/v1") }, singleLine = true)
                    OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API-ключ (если требуется)") }, singleLine = true)
                    Text("Endpoint должен поддерживать /models и /chat/completions. Используй приватный VPN.", style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Голосовой вызов «Привет, Кэйд»", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = wakeWhenMinimized, onCheckedChange = { wakeWhenMinimized = it })
                        Column {
                            Text("Когда приложение свёрнуто")
                            Text("Кэйд ждёт ключевую фразу в фоне.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = wakeWhenLocked, onCheckedChange = { wakeWhenLocked = it })
                        Column {
                            Text("На заблокированном экране")
                            Text("Требует постоянно работающего микрофона и уведомления.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Статус: $voiceStatus", style = MaterialTheme.typography.bodySmall)
                    Text("Android может ограничивать фоновый микрофон энергосбережением. Для надёжной работы разреши Cade работу без ограничений батареи.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = {
                    prefs.edit().putString("endpoint", endpoint.trim().trimEnd('/')).putString("key", apiKey)
                        .putBoolean("wake_minimized", wakeWhenMinimized).putBoolean("wake_locked", wakeWhenLocked).apply()
                    settings = false
                    if (wakeWhenMinimized || wakeWhenLocked) {
                        wakePermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                    } else {
                        context.stopService(Intent(context, WakeWordService::class.java))
                        voiceStatus = "Голосовой вызов выключен"
                    }
                    scope.launch {
                        try {
                            models = withContext(Dispatchers.IO) {
                                val req = Request.Builder().url(endpoint.trimEnd('/') + "/models").header("Authorization", "Bearer " + apiKey).build()
                                client.newCall(req).execute().use { res ->
                                    if (!res.isSuccessful) error("Не удалось получить модели: HTTP " + res.code)
                                    val data = JSONObject(res.body?.string().orEmpty()).optJSONArray("data") ?: JSONArray()
                                    (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
                                }
                            }
                            if (model.isBlank()) model = models.firstOrNull().orEmpty()
                            errorMessage = null
                        } catch (e: Throwable) { errorMessage = e.message ?: "Ошибка подключения" }
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { settings = false }) { Text("Отмена") } }
        )
    }
}
