package com.itsnotmyday.cade

import org.json.JSONArray
import org.json.JSONObject

/**
 * Curated groups of native actions. Local models receive only the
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
     * action; the active local model selects the exact function and arguments.
     * Unknown or conversational requests remain ordinary local text generation.
     */
    fun selectCandidateSkills(userMessage: String): Set<String> {
        // Cheap prefilter only; FunctionGemma still chooses the exact tool and arguments.
        val text = userMessage.lowercase().replace('ё', 'е').replace(Regex("\\s+"), " ").trim()
        val selected = linkedSetOf<String>()

        if (CalendarCommandParser.isCreateIntent(text) || listOf(
                "замет", "запис", "сохрани", "сохран", "задач", "календар", "событи",
                "встреч", "будильник", "разбуд", "проснись", "таймер", "timer", "напомин",
                "запланир", "перенеси", "когда у меня", "мои планы", "план на завтра",
                "добавь задачу", "создай замет"
            ).any { it in text }) selected += "organizer"

        if (listOf(
                "позвон", "набери", "вызови", "контакт", "номер телефон", "найди номер",
                "покажи телефон", "телефон у", "номер у", "какой номер у", "найди телефон",
                "поделись", "отправь текст", "передай текст"
            ).any { it in text }) selected += "communication"

        if (listOf(
                "фонар", "вспышк", "подсветку телефона", "фонарь телефона",
                "яркост", "ярче", "темнее", "сделай экран", "громк", "тише",
                "потише", "погромче", "приглуш", "убавь звук", "прибавь звук",
                "беззвуч", "виброрежим", "режим вибрации", "wi-fi", "wifi",
                "вайфай", "вай-фай", "блютуз", "bluetooth", "настройк wifi",
                "панель wi-fi", "открой настройки", "открой настройку", "системные настройки",
                "настройки телефона", "настройки android", "разрешения", "режим энергосбережения"
            ).any { it in text }) selected += "device_control"

        if (MapQueryParser.isMapIntent(text) || listOf(
                "где я", "мое местополож", "местонахожд", "геопозиц", "координат",
                "найди меня", "где находится телефон", "навигац", "куда идти", "путь до",
                "погода", "новости", "найди в интернете", "поищи в интернете", "поиск в интернете",
                "открой сайт", "найди сайт"
            ).any { it in text }) selected += "navigation"

        val asksDeviceStatus = listOf(
            "какой", "какая", "какие", "сколько", "проверь", "проверить", "статус",
            "состояние", "текущ", "горит", "включен ли", "включена ли", "выключен ли",
            "работает ли", "уровень"
        ).any { it in text }
        val asksControlStatus = asksDeviceStatus && listOf(
            "фонар", "вспышк", "wi-fi", "wifi", "вайфай", "вай-фай",
            "блютуз", "bluetooth", "громк", "звук", "яркост", "экран"
        ).any { it in text }
        if (asksControlStatus || listOf(
                "батар", "заряд", "аккумулятор", "свободной памяти", "памяти осталось",
                "свободно места", "сколько места", "хранилищ", "сколько памяти",
                "какой телефон", "модель телефона", "версия android", "энергосбереж",
                "состояние телефона", "сколько процентов", "какой уровень сигнала",
                "какая громкость", "какая яркость", "сколько заряда"
            ).any { it in text }) selected += "device_status"

        val isSystemSettingsRequest = listOf(
            "настройк", "разрешен", "wi-fi", "wifi", "вайфай", "блютуз", "bluetooth",
            "яркост", "громк", "режим вибрации", "энергосбереж"
        ).any { it in text }
        if (!isSystemSettingsRequest && listOf(
                "открой", "запусти", "зайди в", "перейди в", "включи приложение",
                "открой приложение", "открой youtube", "открой камеру",
                "сделай фото", "сфотограф", "список приложений", "найди приложение"
            ).any { it in text }) selected += "media"

        return selected
    }
    /**
     * Select only the specific Android functions relevant to this utterance.
     * The on-device Mobile Actions checkpoint has a 1024-token KV context,
     * so passing every function in a skill makes even short commands overflow.
     */
    fun selectCandidateToolNames(userMessage: String, skillIds: Set<String>): Set<String> {
        val text = userMessage.lowercase().replace('ё', 'е').replace(Regex("\\s+"), " ").trim()
        val selected = linkedSetOf<String>()
        fun add(skill: String, tool: String) {
            if (skill in skillIds && isAndroidTool(tool)) selected += tool
        }
        val hasAny: (List<String>) -> Boolean = { words -> words.any { it in text } }

        // Timer setup is deterministic and should not be sent to the limited
        // Mobile Actions checkpoint as an unsupported custom function.
        if (skillIds == setOf("organizer") && TimerCommandParser.isSetIntent(userMessage)) {
            return setOf("set_timer")
        }

        if ("device_control" in skillIds) {
            val mentionsTorch = hasAny(listOf("фонар", "вспышк", "подсветку телефона", "фонарь телефона", "flashlight", "torch"))
            val explicitTorchOff = Regex(
                "(?iu)\\b(?:выключи|выключить|выключите|отключи|отключить|отключите|погаси|потуши|turn off|switch off)\\b"
            ).containsMatchIn(text)
            val explicitTorchOn = Regex(
                "(?iu)\\b(?:включи|включить|включите|зажги|зажечь|зажгите|вруби|врубить|врубите|активируй|активировать|turn on|switch on)\\b"
            ).containsMatchIn(text)

            when {
                mentionsTorch && explicitTorchOff && !hasAny(listOf("не выключ", "не отключ", "don't turn off", "do not turn off")) ->
                    add("device_control", "torch_off")
                mentionsTorch && explicitTorchOn &&
                    !hasAny(listOf("не включ", "не зажиг", "не вруби", "don't turn on", "do not turn on")) ->
                    add("device_control", "torch_on")
                hasAny(listOf("wi-fi", "wifi", "вайфай", "вай-фай")) &&
                    hasAny(listOf("открой", "открыть", "откройте", "перейди", "перейти", "покажи", "настройк", "open", "show")) ->
                    add("device_control", "open_wifi_panel")
                hasAny(listOf("блютуз", "bluetooth")) ->
                    add("device_control", if (hasAny(listOf("включ", "активируй"))) "request_bluetooth_enable" else "get_bluetooth_status")
                hasAny(listOf("яркост", "ярче", "темнее", "экран")) ->
                    add("device_control", if (hasAny(listOf("сколько", "какая", "проверь", "текущ"))) "get_brightness" else "set_brightness")
                hasAny(listOf("громк", "звук", "тише", "погромче", "потише")) ->
                    add("device_control", if (hasAny(listOf("сколько", "какая", "проверь", "текущ"))) "get_volume" else "adjust_volume")
                hasAny(listOf("настройк")) ->
                    add("device_control", "open_settings")
            }
        }

        if (selected.isEmpty() && "device_status" in skillIds) {
            when {
                hasAny(listOf("батар", "заряд", "аккумулятор")) -> add("device_status", "get_device_status")
                hasAny(listOf("wifi", "wi-fi", "вайфай")) -> add("device_status", "get_wifi_status")
                hasAny(listOf("блютуз", "bluetooth")) -> add("device_status", "get_bluetooth_status")
                hasAny(listOf("фонар", "вспышк")) -> add("device_status", "torch_status")
                hasAny(listOf("громк", "звук")) -> add("device_status", "get_volume")
                hasAny(listOf("яркост")) -> add("device_status", "get_brightness")
                hasAny(listOf("памят", "хранилищ", "места")) -> add("device_status", "get_storage_status")
                else -> add("device_status", "get_device_status")
            }
        }

        if (selected.isEmpty() && "navigation" in skillIds) {
            val hasMapDestination = !MapQueryParser.extractQuery(userMessage).isNullOrBlank()
            val explicitMapRequest = MapQueryParser.isMapIntent(text) &&
                (hasMapDestination || MapQueryParser.isOpenMapAppRequest(userMessage))
            when {
                hasAny(listOf("где я", "местополож", "геопозиц", "координат")) -> add("navigation", "get_location")
                explicitMapRequest -> add("navigation", "open_map")
                hasAny(listOf("найди", "поищи", "интернет", "сайт")) -> add("navigation", "search_web")
            }
        }

        if (selected.isEmpty() && "media" in skillIds) {
            when {
                hasAny(listOf("камер", "сделай фото", "сфотограф")) -> add("media", "open_camera")
                hasAny(listOf("список приложений", "какие приложения", "найди приложение")) -> add("media", "list_apps")
                hasAny(listOf("открой", "запусти", "зайди в", "перейди в")) -> add("media", "open_app")
            }
        }

        if (selected.isEmpty() && "communication" in skillIds) {
            when {
                hasAny(listOf("позвон", "набери", "вызови", "соверши звонок")) -> add("communication", "call_contact")
                hasAny(listOf("контакт", "номер телефон", "найди номер")) -> add("communication", "search_contacts")
                hasAny(listOf("поделись", "отправь текст", "передай текст")) -> add("communication", "share_text")
            }
        }

        if (selected.isEmpty() && "organizer" in skillIds) {
            when {
                hasAny(listOf("таймер", "timer")) && TimerCommandParser.isSetIntent(userMessage) ->
                    add("organizer", "set_timer")

                hasAny(listOf("будильник", "разбуд", "проснись")) -> when {
                    hasAny(listOf("покажи", "список", "какие", "мои")) -> add("organizer", "show_alarms")
                    hasAny(listOf("измени", "измени", "перенеси", "обнови")) -> add("organizer", "update_alarm")
                    hasAny(listOf("удали", "отмени", "выключи")) -> add("organizer", "delete_alarm")
                    else -> add("organizer", "set_alarm")
                }

                hasAny(listOf("напомин")) -> when {
                    hasAny(listOf("покажи", "список", "мои", "какие")) -> add("organizer", "list_reminders")
                    hasAny(listOf("отмени", "удали", "сними")) -> {
                        add("organizer", "list_reminders")
                        add("organizer", "cancel_reminder")
                    }
                    hasAny(listOf("измени", "перенеси", "обнови")) -> {
                        add("organizer", "list_reminders")
                        add("organizer", "update_reminder")
                    }
                    else -> add("organizer", "schedule_reminder")
                }

                CalendarCommandParser.parse(userMessage) != null ->
                    add("organizer", "create_calendar_event")

                hasAny(listOf("календар", "событи", "встреч")) -> when {
                    hasAny(listOf("удали", "отмени")) -> {
                        add("organizer", "search_calendar_events")
                        add("organizer", "delete_calendar_event")
                    }
                    hasAny(listOf("измени", "перенеси", "обнови")) -> {
                        add("organizer", "search_calendar_events")
                        add("organizer", "update_calendar_event")
                    }
                    hasAny(listOf("найди", "поиск", "ищи")) -> add("organizer", "search_calendar_events")
                    hasAny(listOf("открой", "запусти")) -> add("organizer", "open_calendar")
                    else -> add("organizer", "list_calendar_events")
                }

                hasAny(listOf("задач")) -> when {
                    hasAny(listOf("покажи", "список", "мои", "какие")) -> add("organizer", "list_tasks")
                    hasAny(listOf("выполни", "заверши", "готово", "отметь")) -> {
                        add("organizer", "list_tasks")
                        add("organizer", "complete_task")
                    }
                    hasAny(listOf("удали", "убери")) -> {
                        add("organizer", "list_tasks")
                        add("organizer", "delete_task")
                    }
                    else -> add("organizer", "create_task")
                }

                hasAny(listOf("замет", "запис", "сохрани")) -> when {
                    hasAny(listOf("найди", "поиск", "ищи")) -> add("organizer", "search_notes")
                    hasAny(listOf("покажи", "список", "мои", "какие")) -> add("organizer", "list_notes")
                    hasAny(listOf("удали", "убери")) -> {
                        add("organizer", "search_notes")
                        add("organizer", "delete_note")
                    }
                    hasAny(listOf("измени", "редактируй", "обнови")) -> {
                        add("organizer", "search_notes")
                        add("organizer", "update_note")
                    }
                    else -> add("organizer", "save_note")
                }
            }
        }

        return selected.take(2).toSet()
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
