package com.itsnotmyday.cade

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject

data class CadeChatTurn(val role: String, val content: Any)

object ToolCallingClient {
    suspend fun complete(
        context: Context,
        client: OkHttpClient,
        endpoint: String,
        apiKey: String,
        model: String,
        history: List<CadeChatTurn>,
        confirmAction: suspend (String) -> Boolean,
        onCallCreated: (Call?) -> Unit = {},
        onDelta: suspend (String) -> Unit
    ) {
        val latestUserText = history.lastOrNull { it.role == "user" }?.content
            ?.let { if (it is String) it else it.toString() }.orEmpty()
        AndroidToolRegistry.resolvePendingCallSelection(context, latestUserText)?.let { result ->
            onDelta(result)
            return
        }

        val turns = JSONArray().apply {
            history.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) }
        }

        val executedActions = mutableSetOf<String>()
        repeat(5) { round ->
            val payload = JSONObject()
                .put("model", model)
                .put("messages", turns)
                .put("tools", AndroidToolRegistry.definitions())
                .put("tool_choice", if (round == 0) forcedToolChoice(history) else "auto")
                .put("stream", true)

            val calls = sortedMapOf<Int, ToolCallBuffer>()
            var assistantText = ""
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(endpoint.trimEnd('/') + "/chat/completions")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val networkCall = client.newCall(request)
                onCallCreated(networkCall)
                try {
                    networkCall.execute().use { response ->
                        if (!response.isSuccessful) error("HTTP ${response.code}: ${response.body?.string().orEmpty().take(400)}")
                        val source = response.body?.source() ?: error("Пустой ответ от модели")
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            val delta = runCatching {
                                JSONObject(data).getJSONArray("choices").optJSONObject(0)?.optJSONObject("delta")
                            }.getOrNull() ?: continue

                            val text = delta.optString("content").takeUnless { it == "null" }.orEmpty()
                            if (text.isNotEmpty()) {
                                assistantText += text
                                onDelta(text)
                            }

                            val fragments = delta.optJSONArray("tool_calls") ?: continue
                            for (i in 0 until fragments.length()) {
                                val fragment = fragments.optJSONObject(i) ?: continue
                                val index = fragment.optInt("index", i)
                                val buffer = calls.getOrPut(index) { ToolCallBuffer() }
                                fragment.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { buffer.id = it }
                                val fn = fragment.optJSONObject("function") ?: continue
                                fn.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let { buffer.name = it }
                                fn.optString("arguments").takeIf { it.isNotBlank() && it != "null" }?.let { buffer.arguments.append(it) }
                            }
                        }
                    }
                } finally {
                    onCallCreated(null)
                }
            }

            if (calls.isEmpty()) return
            val toolCalls = JSONArray()
            val results = mutableListOf<Pair<String, String>>()
            calls.values.forEachIndexed { index, call ->
                if (call.name.isBlank()) return@forEachIndexed
                val id = call.id.ifBlank { "cade_tool_$index" }
                toolCalls.put(JSONObject()
                    .put("id", id)
                    .put("type", "function")
                    .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments.toString())))
                val result = try {
                    val args = JSONObject(call.arguments.toString())
                    val actionKey = if (call.name == "set_alarm" || call.name == "set_timer") {
                        call.name
                    } else {
                        call.name + ":" + args.toString()
                    }
                    if (!executedActions.add(actionKey)) {
                        "Это действие уже было обработано в рамках текущего сообщения. Не запускай его повторно; сообщи пользователю результат предыдущего вызова."
                    } else {
                        val confirmation = AndroidToolRegistry.confirmationPrompt(context, call.name, args)
                        if (confirmation != null && !confirmAction(confirmation)) {
                            "Пользователь отклонил действие. Никаких изменений не выполнено."
                        } else {
                            AndroidToolRegistry.execute(context, call.name, args)
                        }
                    }
                } catch (e: Exception) {
                    "Ошибка инструмента: ${e.message ?: "неизвестная ошибка"}"
                }
                results.add(id to result)
            }
            val directChoiceList = results.firstOrNull { it.second.startsWith("Нашёл несколько уникальных номеров") }
            if (directChoiceList != null) {
                onDelta(directChoiceList.second)
                return
            }
            turns.put(JSONObject()
                .put("role", "assistant")
                .put("content", if (assistantText.isBlank()) JSONObject.NULL else assistantText)
                .put("tool_calls", toolCalls))
            results.forEach { (id, result) ->
                turns.put(JSONObject().put("role", "tool").put("tool_call_id", id).put("content", result))
            }
        }
        error("Модель превысила лимит последовательных вызовов инструментов.")
    }

    /**
     * Small/local models sometimes ignore tool availability and answer that they
     * cannot access device data. For clear device requests, force the matching
     * Android function instead of relying on the model to choose it.
     */
    private fun forcedToolChoice(history: List<CadeChatTurn>): Any {
        val query = history.lastOrNull { it.role == "user" }?.content
            ?.let { content ->
                if (content is String) content.lowercase()
                else content.toString().lowercase()
            }.orEmpty()

        val changeVerb = listOf(
            "измени", "изменить", "поменяй", "поменять", "перенеси", "перенести",
            "сдвинь", "передвинь", "обнови", "редактируй", "отредактируй",
            "удали", "удалить", "убери", "отмени", "отменить", "сотри"
        ).any { it in query }
        val calendarObject = listOf("событи", "встреч", "календар").any { it in query }
        val function = when {
            listOf("батар", "заряд", "аккумулятор", "процент заряда").any { it in query } ->
                "get_device_status"
            calendarObject && listOf("запланируй", "запланировать", "добавь в календарь", "добавь событие",
                "создай событие", "запиши в календарь", "занеси в календарь", "назначь встречу", "поставь встречу").any { it in query } ->
                "create_calendar_event"
            calendarObject && changeVerb -> "search_calendar_events"
            listOf("заметк").any { it in query } && changeVerb -> "list_notes"
            listOf("напоминан").any { it in query } && changeVerb -> "list_reminders"
            listOf("будильник").any { it in query } &&
                listOf("измени", "изменить", "поменяй", "поменять", "перенеси", "перенести", "обнови", "редактируй").any { it in query } ->
                "update_alarm"
            listOf("будильник").any { it in query } &&
                listOf("удали", "удалить", "убери", "отмени", "отменить", "сотри").any { it in query } ->
                "delete_alarm"
            listOf("будильник").any { it in query } &&
                listOf("покажи", "список", "какие", "открой").any { it in query } ->
                "show_alarms"
            listOf("событи", "встреч", "календар", "что запланировано", "мои планы").any { it in query } &&
                listOf("создай", "добавь", "запиши", "назначь").none { it in query } ->
                "list_calendar_events"
            listOf("поставь таймер", "запусти таймер", "таймер на", "обратный отсчёт").any { it in query } ->
                "set_timer"
            listOf("поставь будильник", "разбуди", "будильник на").any { it in query } ->
                "set_alarm"
            listOf("позвони", "позвонить", "позвоните", "набери", "набрать", "наберите", "набери номер",
                "соверши звонок", "соверши вызов", "сделай звонок", "сделай вызов", "вызови номер",
                "вызови абонента", "вызови", "свяжись с").any { it in query } ->
                "call_contact"
            else -> null
        } ?: return "auto"

        return JSONObject()
            .put("type", "function")
            .put("function", JSONObject().put("name", function))
    }

    private class ToolCallBuffer {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()
    }
}
