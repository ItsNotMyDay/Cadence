package com.itsnotmyday.cade

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject

data class CadeChatTurn(val role: String, val content: String)

object ToolCallingClient {
    /**
     * Streams assistant text and transparently executes native Android tools.
     * Tool calls are capped per user turn to avoid accidental infinite loops.
     */
    suspend fun complete(
        context: Context,
        client: OkHttpClient,
        endpoint: String,
        apiKey: String,
        model: String,
        history: List<CadeChatTurn>,
        onDelta: suspend (String) -> Unit
    ) {
        val turns = history.toMutableList()
        repeat(5) {
            val messages = JSONArray().apply {
                turns.forEach { turn -> put(JSONObject().put("role", turn.role).put("content", turn.content)) }
            }
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("tools", AndroidToolRegistry.definitions())
                .put("tool_choice", "auto")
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
                client.newCall(request).execute().use { response ->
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
            }

            if (calls.isEmpty()) return
            val toolCalls = JSONArray()
            turns.add(CadeChatTurn("assistant", assistantText))
            calls.values.forEachIndexed { index, call ->
                if (call.name.isBlank()) return@forEachIndexed
                val id = call.id.ifBlank { "cade_tool_$index" }
                toolCalls.put(JSONObject()
                    .put("id", id)
                    .put("type", "function")
                    .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments.toString())))
                val result = runCatching {
                    AndroidToolRegistry.execute(context, call.name, JSONObject(call.arguments.toString()))
                }.getOrElse { "Ошибка инструмента: ${it.message ?: "неизвестная ошибка"}" }
                turns.add(CadeChatTurn("tool", resultWithId(id, result)))
            }
            // Replace the assistant turn with the OpenAI tool-call message. This
            // format is understood by OpenAI-compatible servers that support tools.
            turns.removeAt(turns.lastIndex - calls.size)
            turns.add(CadeChatTurn("assistant", JSONObject().put("tool_calls", toolCalls).toString()))
        }
        error("Модель превысила лимит последовательных вызовов инструментов.")
    }

    private fun resultWithId(id: String, result: String): String =
        JSONObject().put("_tool_call_id", id).put("result", result).toString()

    private class ToolCallBuffer {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()
    }
}
