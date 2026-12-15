package com.itsnotmyday.cade

import android.content.Context
import android.app.ActivityManager
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    private val mutex = Mutex()

    @Volatile private var appContext: Context? = null
    private var engine: Engine? = null
    private var loadedModelPath: String? = null

    fun configure(context: Context) {
        appContext = context.applicationContext
    }

    fun isReady(context: Context): Boolean = LocalModelStore.isInstalled(context)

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
        if (candidateTools.isEmpty()) {
            onStatus("Подходящего локального инструмента не нашёл — передаю запрос старшей модели…")
            return@withLock LocalRouteDecision.HandoffToGateway(
                reason = "The request does not match a supported local Android action.",
                requiresDeviceContext = false
            )
        }

        onStatus("Готовлю ${candidateTools.size} компактных описания инструментов…")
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

        onStatus("Подготавливаю компактные схемы выбранных действий…")
        val tools = buildToolProviders(candidateTools)
        val systemPrompt = if ("create_calendar_event" in candidateTools) {
            ROUTER_SYSTEM_PROMPT + "\\nCurrent local date and time: " + java.time.LocalDateTime.now().toString()
        } else {
            ROUTER_SYSTEM_PROMPT
        }
        val conversation = withContext(Dispatchers.IO) {
            activeEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    tools = tools,
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1),
                    automaticToolCalling = false,
                    maxOutputToken = MAX_ROUTE_TOKENS
                )
            )
        }

        try {
            onStatus("FunctionGemma анализирует команду…")
            val result = withContext(Dispatchers.IO) {
                conversation.sendMessage(userMessage, maxOutputToken = MAX_ROUTE_TOKENS)
            }
            if (result.toolCalls.isEmpty()) {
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
            val decision = LocalRouterContract.parseToolCalls(calls)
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
        val minimumAvailableBytes = (modelBytes * 3L / 2L).coerceAtLeast(512L * 1024L * 1024L)
        if (memoryInfo.lowMemory || memoryInfo.availMem < minimumAvailableBytes) {
            val availableMb = memoryInfo.availMem / (1024L * 1024L)
            val requiredMb = minimumAvailableBytes / (1024L * 1024L)
            error("Недостаточно свободной оперативной памяти для локальной модели: доступно около ${availableMb} МБ, желательно не менее ${requiredMb} МБ. Cade переключится на Gateway.")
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
                throw error
            }
        }
        return engine ?: error("LiteRT-LM did not initialize the FunctionGemma engine.")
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
                "torch_on" -> modelDescription = functionDescription(modelName, "Turn on the phone flashlight.", JSONObject().put("type", "object").put("properties", JSONObject()))
                "torch_off" -> modelDescription = functionDescription(modelName, "Turn off the phone flashlight.", JSONObject().put("type", "object").put("properties", JSONObject()))
                "open_wifi_panel" -> modelDescription = functionDescription(modelName, "Open Android Wi-Fi settings.", JSONObject().put("type", "object").put("properties", JSONObject()))
                "open_map" -> modelDescription = functionDescription(modelName, "Show a place on the map.", JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                    .put("required", org.json.JSONArray().put("query")))
                "create_calendar_event" -> modelDescription = functionDescription(modelName, "Create a calendar event.", JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject()
                        .put("title", JSONObject().put("type", "string"))
                        .put("datetime", JSONObject().put("type", "string")))
                    .put("required", org.json.JSONArray().put("title").put("datetime")))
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

    private const val ROUTER_SYSTEM_PROMPT = """
You route short Android commands to the provided function.
Understand Russian and English commands.
Call the single best matching function. Do not answer in prose.
Never invent function names or arguments. If no function matches, return no call.
"""
}
