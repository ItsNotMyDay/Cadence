package com.itsnotmyday.cade

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class LocalToolCall(
    val name: String,
    val arguments: JSONObject
)

sealed class LocalRouteDecision {
    data class ExecuteLocal(val calls: List<LocalToolCall>) : LocalRouteDecision()
    data class HandoffToGateway(val reason: String, val requiresDeviceContext: Boolean) : LocalRouteDecision()
    data class Clarify(val question: String) : LocalRouteDecision()
    data object NoToolCall : LocalRouteDecision()
}

/**
 * Stable boundary between the on-device LiteRT-LM FunctionGemma router and
 * the existing Gateway chat-completion path. LiteRtFunctionGemmaRouter provides
 * the model runtime; this contract keeps routing independent from model APIs.
 */
object LocalRouterContract {
    const val PROTOCOL_NAME = "cade-local-router"
    const val PROTOCOL_VERSION = 1
    const val HANDOFF_TOOL_NAME = "handoff_to_gateway"

    fun parseToolCalls(toolCalls: JSONArray): LocalRouteDecision {
        if (toolCalls.length() == 0) return LocalRouteDecision.NoToolCall

        val parsed = mutableListOf<LocalToolCall>()
        var handoff: JSONObject? = null

        for (index in 0 until toolCalls.length()) {
            val call = toolCalls.optJSONObject(index) ?: continue
            val function = call.optJSONObject("function") ?: call
            val modelName = function.optString("name").trim()
            if (modelName.isBlank()) continue
            val name = when (modelName) {
                "turn_on_flashlight" -> "torch_on"
                "turn_off_flashlight" -> "torch_off"
                "open_wifi_settings" -> "open_wifi_panel"
                "show_map" -> "open_map"
                else -> modelName
            }
            val rawArgs = function.opt("arguments")
            val args = when (rawArgs) {
                is JSONObject -> JSONObject(rawArgs.toString())
                is String -> try {
                    JSONObject(rawArgs)
                } catch (_: Exception) {
                    return LocalRouteDecision.Clarify(
                        "Не удалось разобрать аргументы локальной функции «$name». Повтори запрос."
                    )
                }
                null, JSONObject.NULL -> JSONObject()
                else -> return LocalRouteDecision.Clarify(
                    "Аргументы локальной функции «$name» имеют неподдерживаемый формат."
                )
            }
            if (name == HANDOFF_TOOL_NAME) {
                if (handoff != null || parsed.isNotEmpty() || toolCalls.length() != 1) {
                    return LocalRouteDecision.Clarify(
                        "Локальный маршрутизатор вернул смешанный вызов действий и передачи Gateway. Повтори запрос одним маршрутом."
                    )
                }
                handoff = args
            } else {
                if (handoff != null) {
                    return LocalRouteDecision.Clarify(
                        "Локальный маршрутизатор смешал передачу Gateway с Android-действиями. Повтори запрос одним маршрутом."
                    )
                }
                if (!LocalSkillCatalog.isAndroidTool(name)) {
                    return LocalRouteDecision.Clarify("Локальный маршрутизатор выбрал неизвестный инструмент «$name».")
                }
                if (name == "create_calendar_event" && args.has("datetime") && !args.has("date")) {
                    val value = args.optString("datetime").trim()
                    val localDateTime = runCatching { java.time.LocalDateTime.parse(value) }.getOrNull()
                    val offsetDateTime = runCatching { java.time.OffsetDateTime.parse(value) }.getOrNull()
                    val date = localDateTime?.toLocalDate() ?: offsetDateTime?.toLocalDate()
                        ?: runCatching { java.time.LocalDate.parse(value) }.getOrNull()
                    if (date != null) {
                        args.put("date", date.toString())
                        val instant = offsetDateTime?.toInstant()
                            ?: localDateTime?.atZone(java.time.ZoneId.systemDefault())?.toInstant()
                        if (instant != null) {
                            args.put("all_day", false)
                            args.put("start_epoch_ms", instant.toEpochMilli())
                        } else {
                            args.put("all_day", true)
                        }
                    } else {
                        return LocalRouteDecision.Clarify("Не удалось понять дату и время события. Уточни их и повтори запрос.")
                    }
                }
                parsed += LocalToolCall(name, args)
            }
        }

        handoff?.let {
            val reason = it.optString("reason").trim()
            if (reason.isBlank()) {
                return LocalRouteDecision.Clarify("Уточни, почему запрос нужно передать большой модели.")
            }
            return LocalRouteDecision.HandoffToGateway(
                reason = reason,
                requiresDeviceContext = it.optBoolean("requires_device_context", false)
            )
        }
        return if (parsed.isEmpty()) LocalRouteDecision.NoToolCall
        else LocalRouteDecision.ExecuteLocal(parsed)
    }

    /**
     * Envelope for a local-to-Gateway handoff. The caller should preserve the
     * user's original text and use the existing configured Gateway endpoint,
     * key and conversation history; never send local secrets or raw permissions.
     */
    fun createGatewayHandoff(
        originalUserMessage: String,
        reason: String,
        conversationHistory: JSONArray,
        deviceContext: JSONArray? = null
    ): JSONObject = JSONObject()
        .put("protocol", PROTOCOL_NAME)
        .put("version", PROTOCOL_VERSION)
        .put("route", "gateway")
        .put("user_message", originalUserMessage)
        .put("reason", reason)
        .put("history", conversationHistory)
        .put("device_context", deviceContext ?: JSONArray())

}

/**
 * Shared executor for model-requested Android actions. The model never calls
 * Android APIs directly: permissions, confirmations and system calls remain
 * inside this native Kotlin layer for both local and Gateway-backed chats.
 */
object LocalActionExecutor {
    suspend fun execute(
        context: Context,
        toolName: String,
        arguments: JSONObject,
        confirmAction: suspend (String) -> Boolean
    ): String {
        if (!LocalSkillCatalog.isAndroidTool(toolName)) {
            return "Неизвестный локальный инструмент «$toolName»."
        }
        val confirmation = AndroidToolRegistry.confirmationPrompt(context, toolName, arguments)
        if (confirmation != null && !confirmAction(confirmation)) {
            return "Пользователь отклонил действие. Никаких изменений не выполнено."
        }
        return withContext(Dispatchers.IO) {
            AndroidToolRegistry.execute(context, toolName, arguments)
        }
    }
}

/**
 * Runtime-neutral interface implemented by LiteRtFunctionGemmaRouter.
 * It keeps the request pipeline independent from the local model engine.
 */
interface LocalIntentRouter {
    suspend fun route(
        userMessage: String,
        availableSkills: Set<String>,
        onStatus: (String) -> Unit = {}
    ): LocalRouteDecision
}
