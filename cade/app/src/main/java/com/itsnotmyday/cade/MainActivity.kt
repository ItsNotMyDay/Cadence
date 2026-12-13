package com.itsnotmyday.cade

import android.os.Bundle
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private data class ChatMessage(val role: String, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(17, 18, 24)
        window.navigationBarColor = android.graphics.Color.rgb(17, 18, 24)
        setContent { CadeApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CadeApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("cade", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val client = remember { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "") ?: "") }
    var apiKey by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var model by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(listOf<String>()) }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(endpoint.isBlank()) }
    var menu by remember { mutableStateOf(false) }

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
                        Button(onClick = { settings = true }) { Text("Настроить подключение") }
                    }
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(messages) { message ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.role == "user") Arrangement.End else Arrangement.Start) {
                            Surface(color = if (message.role == "user") Color(0xFF353044) else MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(.88f)) {
                                Text(message.text.ifBlank { if (busy) "…" else "" }, Modifier.padding(14.dp))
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
            title = { Text("Подключение к Strata") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("API URL, например https://pc.tailnet.ts.net/v1") }, singleLine = true)
                    OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API-ключ (если требуется)") }, singleLine = true)
                    Text("Endpoint должен поддерживать /models и /chat/completions. Используй приватный VPN.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    prefs.edit().putString("endpoint", endpoint.trim().trimEnd('/')).putString("key", apiKey).apply()
                    settings = false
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
                }) { Text("Сохранить и подключиться") }
            },
            dismissButton = { TextButton(onClick = { settings = false }) { Text("Отмена") } }
        )
    }
}
