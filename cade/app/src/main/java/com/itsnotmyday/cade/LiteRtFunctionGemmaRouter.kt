package com.itsnotmyday.cade

import android.content.Context
import android.app.ActivityManager
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-device FunctionGemma router backed by LiteRT-LM.
 *
 * The model only chooses an intent and produces structured function arguments.
 * All Android APIs, permissions and confirmations remain in Kotlin.
 */
object LiteRtFunctionGemmaRouter : LocalIntentRouter {
    private const val MAX_ROUTE_TOKENS = 128
    private const val MAX_LOCAL_TOOL_ROUNDS = 5
    private val mutex = Mutex()

    @Volatile private var appContext: Context? = null
    private var engine: Engine? = null
    private var loadedModelPath: String? = null

    fun configure(context: Context) {
        appContext = context.applicationContext
    }

    fun isReady(context: Context): Boolean = LocalModelStore.isInstalled(context)

    /**
     * Generate an ordinary assistant reply with the installed .litertlm model.
     * This path deliberately has no Gateway fallback and does not expose Android tools.
     */
    suspend fun generateText(
        history: List<CadeChatTurn>,
        onStatus: (String) -> Unit,
        onToolCall: (String) -> Unit,
        confirmAction: suspend (String) -> Boolean,
        onDelta: suspend (String) -> Unit
    ): String = mutex.withLock {
        val context = appContext ?: error("Локальная модель не настроена.")
        val modelPath = LocalModelStore.modelPath(context)
            ?: error("Локальная модель не установлена.")

        val latestUserIndex = history.indexOfLast { it.role == "user" }
        if (latestUserIndex < 0) error("В сообщении нет текста для локальной модели.")
        val userMessage = history[latestUserIndex].content as? String
            ?: error("Локальный режим пока поддерживает только текстовые сообщения. Обработка изображений ещё не подключена.")
        if (userMessage.isBlank()) error("Пустое сообщение нельзя передать локальной модели.")

        // FunctionGemma's Mobile Actions checkpoint does not know Cade's custom
        // timer API. Parse an explicit timer request and call Android directly.
        if (TimerCommandParser.isSetIntent(userMessage)) {
            val arguments = TimerCommandParser.parseArguments(userMessage)
            if (arguments == null) {
                val question = "На сколько поставить таймер? Например: «на 5 минут» или «на 1 час 30 минут»."
                onDelta(question)
                return@withLock question
            }
            onStatus("Запускаю системный таймер…")
            onToolCall("set_timer")
            val result = LocalActionExecutor.execute(context, "set_timer", arguments, confirmAction)
            onDelta(result)
            return@withLock result
        }

        val previousMessages = history.take(latestUserIndex).mapNotNull { turn ->
            val text = turn.content as? String ?: return@mapNotNull null
            if (text.isBlank()) return@mapNotNull null
            when (turn.role) {
                "user" -> Message.user(text)
                "assistant" -> Message.model(text)
                else -> null
            }
        }
        val supplementalInstructions = history.take(latestUserIndex)
            .filter { it.role == "system" }
            .mapNotNull { it.content as? String }
            .filter { it.isNotBlank() }
            .filterNot {
                it.startsWith("Ты Cade — помощник с доступом к инструментам Android на этом телефоне.")
            }

        // Include recent user turns so short follow-ups such as "удали её" still
        // receive the organizer/communication tools relevant to their context.
        val skillContext = history.take(latestUserIndex + 1)
            .filter { it.role == "user" }
            .mapNotNull { it.content as? String }
            .takeLast(3)
            .joinToString("\n")
        val enabledSkills = LocalSkillCatalog.selectCandidateSkills(skillContext)
        val candidateToolNames = LocalSkillCatalog.selectCandidateToolNames(skillContext, enabledSkills)
        // Keep the tool surface as small as possible for the on-device model.
        // Fall back to the full selected skill only when no specific action matched.
        val allowedToolNames = candidateToolNames.ifEmpty { LocalSkillCatalog.toolNamesFor(enabledSkills) }
        val localTools = buildLocalChatToolProviders(enabledSkills, allowedToolNames)

        val systemPrompt = buildString {
            append("Ты Cade — локальный ИИ-помощник, работающий непосредственно на Android-телефоне. ")
            append("Отвечай на русском языке, если пользователь не попросил другой язык. ")
            append("Для действий и получения сведений с телефона ОБЯЗАТЕЛЬНО используй подходящий Android-инструмент, если он доступен. ")
            append("Не говори, что действие выполнено, пока инструмент не вернул успешный результат. ")
            append("Используй только зарегистрированные инструменты; не выдумывай их названия, аргументы, ID заметок, задач, напоминаний или событий. ")
            append("Для звонка человеку используй call_contact; для поиска телефона в адресной книге — search_contacts. ")
            append("Для создания события календаря используй create_calendar_event с date в формате YYYY-MM-DD. ")
            append("Если время не указано, передай all_day=true и не выдумывай время; если время указано, передай start_epoch_ms. ")
            append("Для просмотра событий сначала используй list_calendar_events или search_calendar_events. ")
            append("Для изменения или удаления сначала найди запись и используй настоящий ID из результата. ")
            append("Для повторяющегося события передавай instance_begin_epoch_ms и instance_end_epoch_ms именно из результата поиска. ")
            append("При неоднозначности задай уточняющий вопрос, а не угадывай. ")
            append("Если действие требует разрешения или подтверждения, дождись результата приложения и сообщи его пользователю. ")
            append("В этом режиме все вычисления выполняются локально; не пытайся обращаться к Cade Gateway. ")
            append("Если подходящего локального инструмента нет, честно объясни ограничение и не утверждай, что выполнил действие. ")
            append("Текущая дата и время телефона: ")
            append(java.text.SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm:ss", java.util.Locale("ru")).format(java.util.Date()))
            append("; часовой пояс: ")
            append(java.util.TimeZone.getDefault().id)
            append(".")
            supplementalInstructions.forEach { append("\n\n").append(it) }
        }

        onStatus("Подготавливаю локальную модель…")
        val activeEngine = ensureEngine(context, modelPath)
        val conversation = withContext(Dispatchers.IO) {
            activeEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    initialMessages = previousMessages,
                    tools = localTools,
                    // Cade executes every function itself after permission and confirmation checks.
                    automaticToolCalling = false,
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.7),
                    maxOutputToken = 1024
                )
            )
        }

        val executedActions = mutableSetOf<String>()
        var nextMessage = Message.user(userMessage)
        try {
            // One model turn may request tools; tool results are returned to the
            // model as a tool message so it can reason and produce the final reply.
            repeat(MAX_LOCAL_TOOL_ROUNDS + 1) { round ->
                onStatus(if (round == 0) "Локальная модель анализирует запрос…" else "Локальная модель обрабатывает результаты инструментов…")
                val modelReply = withContext(Dispatchers.IO) {
                    conversation.sendMessage(nextMessage)
                }
                if (modelReply.toolCalls.isEmpty()) {
                    val finalText = modelReply.contents.toString().trim()
                    if (finalText.isBlank()) error("Локальная модель вернула пустой ответ.")
                    onDelta(finalText)
                    return@withLock finalText
                }

                if (round >= MAX_LOCAL_TOOL_ROUNDS) {
                    error("Локальная модель превысила лимит последовательных вызовов инструментов.")
                }

                val toolResponses = mutableListOf<Content>()
                for (call in modelReply.toolCalls) {
                    val arguments = JSONObject(call.arguments)
                    val actionKey = call.name + ":" + arguments.toString()
                    val result = when {
                        call.name !in allowedToolNames || !LocalSkillCatalog.isAndroidTool(call.name) ->
                            "Инструмент «${call.name}» не разрешён в текущем запросе. Используй только доступные инструменты."
                        !executedActions.add(actionKey) ->
                            "Этот же вызов инструмента уже был выполнен в рамках текущего сообщения. Не повторяй его."
                        else -> {
                            onToolCall(call.name)
                            try {
                                LocalActionExecutor.execute(
                                    context = context,
                                    toolName = call.name,
                                    arguments = arguments,
                                    confirmAction = confirmAction
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Throwable) {
                                "Не удалось выполнить инструмент: ${error.message ?: error.javaClass.simpleName}"
                            }
                        }
                    }
                    toolResponses += Content.ToolResponse(call.name, result)
                }

                nextMessage = Message.tool(Contents.of(toolResponses))
            }
            error("Локальная модель не завершила ответ.")
        } finally {
            withContext(Dispatchers.IO) { conversation.close() }
        }
    }

    override suspend fun route(
        userMessage: String,
        availableSkills: Set<String>,
        onStatus: (String) -> Unit
    ): LocalRouteDecision = mutex.withLock {
        onStatus("Проверяю доступность локальной модели…")
        val context = appContext ?: return@withLock LocalRouteDecision.NoToolCall
        val modelPath = LocalModelStore.modelPath(context)
            ?: return@withLock LocalRouteDecision.NoToolCall

        onStatus("Подбираю подходящие инструменты…")
        val candidateSkills = LocalSkillCatalog.selectCandidateSkills(userMessage)
            .intersect(availableSkills)
        val candidateTools = LocalSkillCatalog.selectCandidateToolNames(userMessage, candidateSkills)
        if ("set_timer" in candidateTools) {
            val arguments = TimerCommandParser.parseArguments(userMessage)
                ?: return@withLock LocalRouteDecision.Clarify(
                    "На сколько поставить таймер? Например: «на 5 минут» или «на 1 час 30 минут»."
                )
            onStatus("Запускаю системный таймер…")
            return@withLock LocalRouteDecision.ExecuteLocal(
                listOf(LocalToolCall("set_timer", arguments))
            )
        }
        if (candidateTools.isEmpty()) {
            onStatus("Подходящего локального инструмента не нашёл — передаю запрос старшей модели…")
            return@withLock LocalRouteDecision.HandoffToGateway(
                reason = "The request does not match a supported local Android action.",
                requiresDeviceContext = false
            )
        }

        // This checkpoint is fine-tuned for Google's Mobile Actions API only.
        // Do not ask it to invent calls for Cade-only tools that were absent from training.
        val mobileActionTools = FunctionGemmaMobileActionsAdapter.supportedTools(candidateTools)
        if (mobileActionTools.isEmpty()) {
            onStatus("Это действие не входит в Mobile Actions — передаю запрос старшей модели…")
            return@withLock LocalRouteDecision.HandoffToGateway(
                reason = "The installed FunctionGemma checkpoint is trained for Google Mobile Actions, not this Cade-specific tool.",
                requiresDeviceContext = false
            )
        }

        onStatus("Готовлю ${mobileActionTools.size} компактных описания инструментов…")
        onStatus("Запускаю FunctionGemma на телефоне…")
        val activeEngine = try {
            ensureEngine(context, modelPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IllegalStateException(
                "Не удалось загрузить локальную FunctionGemma: ${error.message ?: error.javaClass.simpleName}",
                error
            )
        }

        onStatus("Подготавливаю схемы Google Mobile Actions…")
        val tools = buildToolProviders(mobileActionTools)
        check(tools.size == mobileActionTools.size) {
            "Не все выбранные Mobile Actions удалось зарегистрировать в LiteRT-LM."
        }
        check(tools.isNotEmpty()) { "Для FunctionGemma не зарегистрировано ни одного инструмента." }

        val modelMessage = FunctionGemmaMobileActionsAdapter.toModelMessage(userMessage, mobileActionTools)
        onStatus("Передаю запрос и зарегистрированные функции в FunctionGemma…")
        val systemPrompt = if ("create_calendar_event" in candidateTools) {
            ROUTER_SYSTEM_PROMPT + "\nCurrent date and time given in YYYY-MM-DDTHH:MM:SS format: " +
                java.time.LocalDateTime.now().withNano(0).toString()
        } else {
            ROUTER_SYSTEM_PROMPT
        }
        // Do not enable constrained decoding here. The published LiteRT-LM
        // Android runtime is built without LLGuidance/FST constraints.
        val conversation = withContext(Dispatchers.IO) {
            activeEngine.createConversation(
                ConversationConfig(
                    // FunctionGemma's built-in template renders systemInstruction
                    // as the <start_of_turn>developer message and appends tool declarations.
                    systemInstruction = Contents.of(systemPrompt),
                    tools = tools,
                    samplerConfig = SamplerConfig(topK = 64, topP = 0.95, temperature = 0.0),
                    automaticToolCalling = false,
                    maxOutputToken = MAX_ROUTE_TOKENS
                )
            )
        }

        android.util.Log.d(
            "FunctionGemmaRouter",
            "Registered tools=" + mobileActionTools.sorted() +
                ", constrainedDecoding=false" +
                ", inputChars=" + modelMessage.length
        )

        try {
            onStatus("FunctionGemma анализирует команду…")
            val result = try {
                withContext(Dispatchers.IO) {
                    conversation.sendMessage(
                        modelMessage,
                        maxOutputToken = MAX_ROUTE_TOKENS
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val fallback = FunctionGemmaMobileActionsAdapter.deterministicFallback(
                    userMessage,
                    candidateTools,
                    mobileActionTools
                )
                if (fallback != null) {
                    android.util.Log.w(
                        "FunctionGemmaRouter",
                        "Inference failed; executing the explicit deterministic local action",
                        error
                    )
                    onStatus("FunctionGemma не смогла завершить inference; выполняю однозначное локальное действие без Gateway…")
                    return@withLock fallback
                }
                throw error
            }
            if (result.toolCalls.isEmpty()) {
                android.util.Log.w("FunctionGemmaRouter", "No tool call returned")
                val fallback = FunctionGemmaMobileActionsAdapter.deterministicFallback(
                    userMessage,
                    candidateTools,
                    mobileActionTools
                )
                if (fallback != null) {
                    onStatus("Модель не вернула функцию; использую безопасный локальный маршрут…")
                    return@withLock fallback
                }
                onStatus("Локальная модель не выбрала действие.")
                return@withLock LocalRouteDecision.NoToolCall
            }

            onStatus("Проверяю выбранные инструменты…")
            val calls = JSONArray()
            result.toolCalls.forEach { call ->
                calls.put(
                    JSONObject()
                        .put(
                            "function",
                            JSONObject()
                                .put("name", call.name)
                                .put("arguments", JSONObject(call.arguments))
                        )
                )
            }
            val parsedDecision = LocalRouterContract.parseToolCalls(calls)
            val mapDecision = FunctionGemmaMobileActionsAdapter.stabilizeMapDecision(
                userMessage,
                candidateTools,
                mobileActionTools,
                parsedDecision
            )
            val decision = FunctionGemmaMobileActionsAdapter.stabilizeCalendarDecision(
                userMessage,
                candidateTools,
                mobileActionTools,
                mapDecision
            )
            if (decision != parsedDecision && "open_map" in candidateTools) {
                onStatus("Проверил название места по исходной команде — выполняю поиск на карте локально…")
            } else if (decision != parsedDecision && "create_calendar_event" in candidateTools) {
                onStatus("Проверил дату и время по исходной команде — готовлю событие локально…")
            }
            when (decision) {
                is LocalRouteDecision.ExecuteLocal -> onStatus("Локальное действие выбрано — готовлю выполнение…")
                is LocalRouteDecision.Clarify -> onStatus("Нужно уточнить параметры действия…")
                is LocalRouteDecision.HandoffToGateway -> onStatus("Локальная модель решила передать запрос старшей…")
                LocalRouteDecision.NoToolCall -> onStatus("Локальная модель не выбрала действие.")
            }
            decision
        } finally {
            withContext(Dispatchers.IO) { conversation.close() }
        }
    }

    /**
     * Release model weights after the user disables local routing, replaces the
     * model, or asks Cade to free memory.
     */
    suspend fun release() = mutex.withLock {
        withContext(Dispatchers.IO) {
            engine?.let { active ->
                runCatching { active.close() }
            }
            engine = null
            loadedModelPath = null
        }
    }

    private suspend fun ensureEngine(context: Context, modelPath: String): Engine {
        if (engine != null && loadedModelPath == modelPath && engine?.isInitialized() == true) {
            return engine!!
        }
        val modelBytes = File(modelPath).length().coerceAtLeast(1L)
        val memoryManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        memoryManager.getMemoryInfo(memoryInfo)
        // Model file size is not equal to resident RAM: LiteRT-LM memory-maps
        // some tensors. Keep a conservative headroom check without requiring
        // 1.5x the full .litertlm file (which rejected Gemma 4 E2B).
        val minimumAvailableBytes = (modelBytes * 7L / 10L).coerceAtLeast(768L * 1024L * 1024L)
        if (memoryInfo.lowMemory || memoryInfo.availMem < minimumAvailableBytes) {
            val availableMb = memoryInfo.availMem / (1024L * 1024L)
            val requiredMb = minimumAvailableBytes / (1024L * 1024L)
            error("Недостаточно свободной оперативной памяти для локальной модели: доступно около ${availableMb} МБ, желательно не менее ${requiredMb} МБ. Закрой другие приложения и попробуй снова.")
        }
        withContext(Dispatchers.IO) {
            engine?.let { runCatching { it.close() } }
            engine = null
            loadedModelPath = null

            val cache = File(context.cacheDir, "litertlm-cache").apply { mkdirs() }
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val newEngine = Engine(
                EngineConfig(
                    modelPath = modelPath,
                    backend = Backend.CPU(threadCount = threads),
                    cacheDir = cache.absolutePath
                )
            )
            try {
                newEngine.initialize()
                engine = newEngine
                loadedModelPath = modelPath
            } catch (error: Throwable) {
                runCatching { if (newEngine.isInitialized()) newEngine.close() }
                val detail = error.message.orEmpty()
                if (detail.contains("tf_lite_prefill_decode not found", ignoreCase = true) ||
                    detail.contains("tf_lite_prefill_decode not found in the model", ignoreCase = true)
                ) {
                    throw IllegalStateException(
                        "LiteRT-LM не нашёл CPU decoder в этом файле. Возможно, выбран платформенный вариант: -web предназначен для браузерного WebGPU, а -gpu — для GPU backend. Cade использует Android CPU backend. Для Gemma 4 выбери обычный файл без этих суффиксов, например gemma-4-E4B-it.litertlm.",
                        error
                    )
                }
                throw error
            }
        }
        return engine ?: error("LiteRT-LM did not initialize the FunctionGemma engine.")
    }

    /**
     * Build the full native tool schemas for the skills detected in the recent
     * request context. Unlike the FunctionGemma adapter below, this keeps Cade's
     * own function names and argument schemas unchanged.
     */
    private fun buildLocalChatToolProviders(
        skillIds: Set<String>,
        selectedToolNames: Set<String>
    ): List<com.google.ai.edge.litertlm.ToolProvider> {
        if (skillIds.isEmpty() || selectedToolNames.isEmpty()) return emptyList()
        val definitions = LocalSkillCatalog.definitionsForSkills(
            skillIds = skillIds,
            includeGatewayHandoff = false
        )
        return (0 until definitions.length()).mapNotNull { index ->
            val function = definitions.optJSONObject(index)?.optJSONObject("function") ?: return@mapNotNull null
            val name = function.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (name !in selectedToolNames) return@mapNotNull null
            val description = functionDescription(
                name = name,
                description = function.optString("description"),
                // Keep parameter descriptions: they often contain crucial date,
                // permission and safety requirements for a tool's arguments.
                parameters = JSONObject((function.optJSONObject("parameters") ?: JSONObject().put("type", "object")).toString())
            )
            val provider = object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = description.toString()

                override fun execute(paramsJsonString: String): String =
                    """{"error":"Automatic tool execution is disabled. Cade must execute tools through LocalActionExecutor."}"""
            }
            tool(provider)
        }
    }

    private fun buildToolProviders(toolNames: Set<String>): List<com.google.ai.edge.litertlm.ToolProvider> {
        val registry = AndroidToolRegistry.definitions()
        val definitionsByName = buildMap {
            for (index in 0 until registry.length()) {
                val function = registry.optJSONObject(index)?.optJSONObject("function") ?: continue
                val name = function.optString("name")
                if (name.isNotBlank()) put(name, function)
            }
        }

        return toolNames.mapNotNull { internalName ->
            val modelName = when (internalName) {
                "torch_on" -> "turn_on_flashlight"
                "torch_off" -> "turn_off_flashlight"
                "open_wifi_panel" -> "open_wifi_settings"
                "open_map" -> "show_map"
                else -> internalName
            }

            val modelDescription: JSONObject
            when (internalName) {
                "torch_on" -> modelDescription = functionDescription(
                    modelName,
                    "Turns the flashlight on.",
                    JSONObject().put("type", "object").put("properties", JSONObject())
                )
                "torch_off" -> modelDescription = functionDescription(
                    modelName,
                    "Turns the flashlight off.",
                    JSONObject().put("type", "object").put("properties", JSONObject())
                )
                "open_wifi_panel" -> modelDescription = functionDescription(
                    modelName,
                    "Opens the Wi-Fi settings.",
                    JSONObject().put("type", "object").put("properties", JSONObject())
                )
                "open_map" -> modelDescription = functionDescription(
                    modelName,
                    "Shows a location on the map.",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject().put(
                                "query",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "The location to search for. May be the name of a place, a business, or an address.")
                            )
                        )
                        .put("required", org.json.JSONArray().put("query"))
                )
                "create_calendar_event" -> modelDescription = functionDescription(
                    modelName,
                    "Creates a new calendar event.",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "title",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "The title of the event.")
                                )
                                .put(
                                    "datetime",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "The date and time of the event in the format YYYY-MM-DDTHH:MM:SS.")
                                )
                        )
                        .put("required", org.json.JSONArray().put("title").put("datetime"))
                )
                else -> {
                    val original = definitionsByName[internalName] ?: return@mapNotNull null
                    val schema = compactSchema(original.optJSONObject("parameters") ?: JSONObject().put("type", "object"))
                    modelDescription = functionDescription(
                        modelName,
                        original.optString("description").take(72),
                        schema
                    )
                }
            }

            val openApiTool = object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = modelDescription.toString()

                override fun execute(paramsJsonString: String): String =
                    """{"error":"Automatic tool execution is disabled. Cade must execute tools through LocalActionExecutor."}"""
            }
            tool(openApiTool)
        }
    }

    private fun functionDescription(name: String, description: String, parameters: JSONObject): JSONObject =
        JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", parameters)

    /** Drop verbose schema annotations so tool metadata costs as few context tokens as possible. */
    private fun compactSchema(source: JSONObject): JSONObject {
        val compact = JSONObject()
        val iterator = source.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key in setOf("description", "title", "minimum", "maximum", "examples", "default", "format")) continue
            val value = source.opt(key)
            when (value) {
                is JSONObject -> compact.put(key, compactSchema(value))
                is org.json.JSONArray -> compact.put(key, value)
                else -> if (value != null && value != JSONObject.NULL) compact.put(key, value)
            }
        }
        return compact
    }

    // Exact developer instruction used by Google's FunctionGemma examples.
    // LiteRT-LM's FunctionGemma template emits it as the developer turn and
    // appends the registered function declarations in the same turn.
    private const val ROUTER_SYSTEM_PROMPT =
        "You are a model that can do function calling with the following functions"
}


/**
 * Compatibility adapter for Google's Mobile Actions FunctionGemma checkpoint.
 *
 * The published fine-tune is not a general Russian-language router. Keep its
 * function surface and phrasing close to the training task, while Cade retains
 * ownership of execution, permissions and confirmations.
 */
private object FunctionGemmaMobileActionsAdapter {
    private val supportedInternalTools = setOf(
        "torch_on",
        "torch_off",
        "open_wifi_panel",
        "open_map",
        "create_calendar_event"
    )

    private val deterministicFallbackTools = setOf(
        "torch_on",
        "torch_off",
        "open_wifi_panel",
        "open_map",
        "create_calendar_event"
    )

    fun supportedTools(candidateTools: Set<String>): Set<String> =
        candidateTools.intersect(supportedInternalTools)

    /**
     * The packaged Android runtime has no LLGuidance/FST constraint support,
     * so Required tool choice cannot be used. For a single unambiguous,
     * deterministic action only, preserve local-first behavior if inference
     * returns no function or fails. All actions still go through the native
     * permission and confirmation executor.
     */
    fun deterministicFallback(
        userMessage: String,
        candidateTools: Set<String>,
        modelTools: Set<String>
    ): LocalRouteDecision.ExecuteLocal? {
        if (candidateTools.size != 1 || modelTools.size != 1) return null
        val toolName = modelTools.single()
        if (toolName !in deterministicFallbackTools) return null

        val arguments = when (toolName) {
            "torch_on", "torch_off", "open_wifi_panel" -> JSONObject()
            "open_map" -> {
                val query = MapQueryParser.extractQuery(userMessage)
                if (query.isNullOrBlank() && !MapQueryParser.isOpenMapAppRequest(userMessage)) return null
                JSONObject().put("query", query.orEmpty())
            }
            "create_calendar_event" ->
                CalendarCommandParser.parse(userMessage)?.toToolArguments() ?: return null
            else -> return null
        }
        return LocalRouteDecision.ExecuteLocal(listOf(LocalToolCall(toolName, arguments)))
    }

    fun toModelMessage(userMessage: String, tools: Set<String>): String {
        return when {
            "torch_on" in tools -> "Turn on the flashlight."
            "torch_off" in tools -> "Turn off the flashlight."
            "open_wifi_panel" in tools -> "Open the WiFi settings."
            "open_map" in tools -> {
                val query = MapQueryParser.extractQuery(userMessage)
                if (query.isNullOrBlank()) {
                    "Open the map application."
                } else {
                    "Show $query on the map."
                }
            }
            "create_calendar_event" in tools -> {
                val draft = CalendarCommandParser.parse(userMessage)
                if (draft == null) {
                    "Create a new calendar event from this request: \"$userMessage\". " +
                        "Keep the event title in the user's language. Return datetime in YYYY-MM-DDTHH:MM:SS format."
                } else {
                    "Create a calendar event with title \"" + draft.title + "\" and local date/time \"" +
                        draft.modelDateTime() + "\". Return the exact same date and time in datetime " +
                        "using YYYY-MM-DDTHH:MM:SS format. Keep the title unchanged."
                }
            }
            else -> userMessage
        }
    }

    /**
     * Keep an explicit, single-intent map request local even if unconstrained
     * FunctionGemma predicts handoff or returns an unusable query.
     */
    fun stabilizeMapDecision(
        userMessage: String,
        candidateTools: Set<String>,
        modelTools: Set<String>,
        decision: LocalRouteDecision
    ): LocalRouteDecision {
        if ("open_map" !in candidateTools) return decision
        val fallback = deterministicFallback(userMessage, candidateTools, modelTools) ?: return decision
        return when (decision) {
            is LocalRouteDecision.ExecuteLocal ->
                if (decision.calls.singleOrNull()?.name == "open_map") fallback else decision
            is LocalRouteDecision.HandoffToGateway,
            is LocalRouteDecision.Clarify,
            LocalRouteDecision.NoToolCall -> fallback
        }
    }

    /**
     * A fully parsed calendar command is authoritative. Never let a model's
     * guessed date/time or handoff override an explicit date and time supplied
     * by the user.
     */
    fun stabilizeCalendarDecision(
        userMessage: String,
        candidateTools: Set<String>,
        modelTools: Set<String>,
        decision: LocalRouteDecision
    ): LocalRouteDecision {
        if ("create_calendar_event" !in candidateTools) return decision
        return deterministicFallback(userMessage, candidateTools, modelTools) ?: decision
    }
}
