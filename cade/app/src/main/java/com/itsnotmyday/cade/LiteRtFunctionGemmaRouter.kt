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
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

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
        if (candidateSkills.isEmpty()) {
            onStatus("Подходящего локального инструмента не нашёл — передаю запрос старшей модели…")
            return@withLock LocalRouteDecision.HandoffToGateway(
                reason = "The request does not match a supported local Android skill.",
                requiresDeviceContext = false
            )
        }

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

        onStatus("Подготавливаю список локальных действий…")
        val tools = buildToolProviders(candidateSkills)
        val currentDateTime = ZonedDateTime.now()
        val temporalContext = currentDateTime.format(
            DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm:ss z", Locale("ru"))
        ) + "; часовой пояс: " + currentDateTime.zone.id
        val conversation = withContext(Dispatchers.IO) {
            activeEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        ROUTER_SYSTEM_PROMPT + "\nТекущие дата и время телефона: " + temporalContext +
                            ". Используй их для понимания относительных дат, например «сегодня» и «завтра»."
                    ),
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

    private fun buildToolProviders(skillIds: Set<String>): List<com.google.ai.edge.litertlm.ToolProvider> {
        val definitions = LocalSkillCatalog.definitionsForSkills(skillIds)
        val providers = mutableListOf<com.google.ai.edge.litertlm.ToolProvider>()
        for (index in 0 until definitions.length()) {
            val wrapper = definitions.optJSONObject(index) ?: continue
            val function = wrapper.optJSONObject("function") ?: continue
            val openApiDescription = JSONObject()
                .put("name", function.optString("name"))
                .put("description", function.optString("description"))
                .put("parameters", function.optJSONObject("parameters") ?: JSONObject().put("type", "object"))
            val openApiTool = object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = openApiDescription.toString()

                override fun execute(paramsJsonString: String): String =
                    """{"error":"Automatic tool execution is disabled. Cade must execute tools through LocalActionExecutor."}"""
            }
            providers += tool(openApiTool)
        }
        return providers
    }

    private const val ROUTER_SYSTEM_PROMPT = """
You are Cade's on-device intent router. You are NOT a chat assistant and must not answer the user conversationally.

The user may speak Russian. Understand the user's intent even if the wording is informal or contains speech-recognition mistakes.

Choose exactly one routing outcome:
- Call one or more provided Android functions when the request is a simple phone action covered by the available tools.
- Call handoff_to_gateway for explanations, general knowledge, reasoning, planning, research, unsupported capabilities, or any task requiring a large language model.
- If an essential detail is missing for a destructive or ambiguous action, do not guess. Call handoff_to_gateway so the larger assistant can clarify.

Rules:
- Never invent tool names or arguments.
- Do not claim that an action succeeded. You only choose the function; Cade executes it and reports the result.
- Prefer the narrowest available function set. Do not call tools unrelated to the request.
- Do not create a note when the user asks for a calendar event.
- Do not route a simple flashlight, volume, battery, Bluetooth, app-launch, alarm, timer, contact or calendar operation to the Gateway if the relevant function is available.
- For any non-trivial question or multi-step planning request, call handoff_to_gateway.
- Output function calls only. Do not produce natural-language explanations.
"""
}
