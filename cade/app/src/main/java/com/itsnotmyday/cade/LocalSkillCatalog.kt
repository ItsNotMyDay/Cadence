package com.itsnotmyday.cade

import org.json.JSONArray
import org.json.JSONObject

/**
 * Curated groups of native actions. FunctionGemma should receive only the
 * skills relevant to the current request, rather than all Android tools.
 */
data class LocalSkill(
    val id: String,
    val title: String,
    val description: String,
    val toolNames: Set<String>
)

object LocalSkillCatalog {
    private val skills = listOf(
        LocalSkill(
            id = "organizer",
            title = "Personal Organizer",
            description = "Заметки, задачи, напоминания, календарь, события, будильники и таймеры.",
            toolNames = setOf(
                "save_note", "list_notes", "update_note", "delete_note", "search_notes",
                "set_alarm", "show_alarms", "delete_alarm", "update_alarm", "set_timer",
                "schedule_reminder", "list_reminders", "cancel_reminder", "update_reminder",
                "create_task", "list_tasks", "complete_task", "delete_task",
                "create_calendar_event", "open_calendar", "list_calendar_events",
                "search_calendar_events", "update_calendar_event", "delete_calendar_event"
            )
        ),
        LocalSkill(
            id = "communication",
            title = "Communication",
            description = "Контакты, телефонные вызовы и безопасная передача текста.",
            toolNames = setOf("search_contacts", "call_contact", "share_text")
        ),
        LocalSkill(
            id = "device_control",
            title = "Device Control",
            description = "Фонарик, громкость, яркость, Wi-Fi, Bluetooth и системные панели.",
            toolNames = setOf(
                "torch_on", "torch_off", "set_volume", "adjust_volume", "set_brightness",
                "open_wifi_panel", "request_bluetooth_enable", "open_settings"
            )
        ),
        LocalSkill(
            id = "navigation",
            title = "Navigation",
            description = "Геопозиция, карты и веб-поиск.",
            toolNames = setOf("get_location", "open_map", "search_web")
        ),
        LocalSkill(
            id = "device_status",
            title = "System Information",
            description = "Состояние батареи, сети, датчиков устройства, громкости и яркости.",
            toolNames = setOf(
                "get_device_status", "get_wifi_status", "get_bluetooth_status", "get_volume",
                "get_brightness", "torch_status", "get_device_info", "get_storage_status",
                "get_power_state"
            )
        ),
        LocalSkill(
            id = "media",
            title = "Media and Apps",
            description = "Запуск приложений и работа с камерой.",
            toolNames = setOf("list_apps", "open_app", "open_camera")
        )
    )

    private val byId = skills.associateBy { it.id }
    private val toolToSkill = skills.flatMap { skill ->
        skill.toolNames.map { it to skill.id }
    }.toMap()

    fun allSkills(): List<LocalSkill> = skills

    fun skillIds(): Set<String> = byId.keys

    /**
     * Lightweight candidate filtering before inference. It does not choose an
     * action; FunctionGemma still selects the exact function and arguments.
     * Unknown or conversational requests are handed to the Gateway directly.
     */
    fun selectCandidateSkills(userMessage: String): Set<String> {
        // Cheap prefilter only; FunctionGemma still chooses the exact tool and arguments.
        val text = userMessage.lowercase().replace('ё', 'е').replace(Regex("\\s+"), " ").trim()
        val selected = linkedSetOf<String>()

        if (listOf(
                "замет", "запис", "сохрани", "сохран", "задач", "календар", "событи",
                "встреч", "будильник", "разбуд", "проснись", "таймер", "напомин",
                "запланир", "перенеси", "когда у меня", "мои планы", "план на завтра",
                "добавь задачу", "создай замет"
            ).any { it in text }) selected += "organizer"

        if (listOf(
                "позвон", "набери", "вызови", "контакт", "номер телефон", "найди номер",
                "поделись", "отправь текст", "передай текст"
            ).any { it in text }) selected += "communication"

        if (listOf(
                "фонар", "вспышк", "подсветку телефона", "фонарь телефона",
                "яркост", "ярче", "темнее", "сделай экран", "громк", "тише",
                "потише", "погромче", "приглуш", "убавь звук", "прибавь звук",
                "беззвуч", "виброрежим", "режим вибрации", "wi-fi", "wifi",
                "вайфай", "вай-фай", "блютуз", "bluetooth", "настройк wifi",
                "панель wi-fi"
            ).any { it in text }) selected += "device_control"

        if (listOf(
                "где я", "мое местополож", "местонахожд", "геопозиц", "координат",
                "найди меня", "где находится телефон", "на карте", "покажи на карте",
                "маршрут", "навигац", "проложи", "как добраться", "куда идти",
                "путь до", "найди ближайш", "открой карту", "покажи карту"
            ).any { it in text }) selected += "navigation"

        if (listOf(
                "батар", "заряд", "аккумулятор", "свободной памяти", "памяти осталось",
                "свободно места", "сколько места", "хранилищ", "сколько памяти",
                "какой телефон", "модель телефона", "версия android", "энергосбереж",
                "состояние телефона", "сколько процентов", "какой уровень сигнала",
                "какая громкость", "какая яркость", "сколько заряда"
            ).any { it in text }) selected += "device_status"

        if (listOf(
                "открой", "запусти", "зайди в", "перейди в", "включи приложение",
                "открой приложение", "открой youtube", "открой камеру",
                "сделай фото", "список приложений", "найди приложение"
            ).any { it in text }) selected += "media"

        return selected
    }
    fun findSkill(id: String): LocalSkill? = byId[id]

    fun skillForTool(toolName: String): String? = toolToSkill[toolName]

    fun isAndroidTool(toolName: String): Boolean = toolToSkill.containsKey(toolName)

    fun toolNamesFor(skillIds: Set<String>): Set<String> =
        skillIds.flatMap { byId[it]?.toolNames.orEmpty() }.toSet()

    /**
     * Returns OpenAI-compatible function definitions for selected skills.
     * Unknown skill IDs are ignored so a stale preference cannot break routing.
     */
    fun definitionsForSkills(skillIds: Set<String>, includeGatewayHandoff: Boolean = true): JSONArray {
        val selected = toolNamesFor(skillIds)
        val all = AndroidToolRegistry.definitions()
        val result = JSONArray()
        for (index in 0 until all.length()) {
            val definition = all.optJSONObject(index) ?: continue
            val name = definition.optJSONObject("function")?.optString("name").orEmpty()
            if (name in selected) result.put(definition)
        }
        if (includeGatewayHandoff) result.put(gatewayHandoffDefinition())
        return result
    }

    fun skillIndexJson(): JSONArray = JSONArray().apply {
        skills.forEach { skill ->
            put(JSONObject()
                .put("id", skill.id)
                .put("title", skill.title)
                .put("description", skill.description)
                .put("tools", JSONArray(skill.toolNames.sorted())))
        }
    }

    fun gatewayHandoffDefinition(): JSONObject = JSONObject()
        .put("type", "function")
        .put("function", JSONObject()
            .put("name", LocalRouterContract.HANDOFF_TOOL_NAME)
            .put("description", "Передать исходный запрос большой модели через Cade Gateway, если требуются рассуждения, планирование, знания или веб-поиск. Не вызывай для простых локальных действий, если доступный навык покрывает запрос.")
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("reason", JSONObject().put("type", "string")
                        .put("description", "Кратко объясни, почему запрос нужно передать Gateway."))
                    .put("requires_device_context", JSONObject().put("type", "boolean")
                        .put("description", "True, если для ответа Gateway нужны данные телефона, предварительно полученные локальными инструментами.")))
                .put("required", JSONArray().put("reason"))))
}
