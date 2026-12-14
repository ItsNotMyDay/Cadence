package com.itsnotmyday.cade

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.CalendarContract
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Local Android capabilities exposed to Cade. Each action is deliberately
 * limited to public Android intents or Cade-owned local storage.
 */
object AndroidToolRegistry {
    private const val PREFS = "cade_local_tools"
    private const val REQUEST_READ_CALENDAR = 7101
    private const val REQUEST_READ_CONTACTS = 7102
    private const val REQUEST_CALL_PHONE = 7105

    fun definitions(): JSONArray = JSONArray().apply {
        put(tool("save_note", "Сохранить заметку локально на телефоне. Возвращает ID заметки.",
            """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["title","content"]}"""))
        put(tool("list_notes", "Показать сохранённые локальные заметки Cade.",
            """{"type":"object","properties":{} }"""))
        put(tool("update_note", "Изменить заметку после подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"},"title":{"type":"string"},"content":{"type":"string"}},"required":["id"]}"""))
        put(tool("delete_note", "Удалить заметку только после явного подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("search_notes", "Найти локальные заметки по словам в заголовке или тексте.",
            """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""))
        put(tool("set_alarm", "Установить будильник через системное приложение Часы. Передавай час и минуты; попроси систему не показывать промежуточный экран.",
            """{"type":"object","properties":{"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},"label":{"type":"string"}},"required":["hour","minute"]}"""))
        put(tool("set_timer", "Запустить таймер через системное приложение Часы, попросив систему не показывать промежуточный экран.",
            """{"type":"object","properties":{"seconds":{"type":"integer","minimum":1,"maximum":86400},"label":{"type":"string"}},"required":["seconds"]}"""))
        put(tool("schedule_reminder", "Создать локальное уведомление Cade на указанное время Unix milliseconds. Требуется разрешение на уведомления.",
            """{"type":"object","properties":{"title":{"type":"string"},"message":{"type":"string"},"at_epoch_ms":{"type":"integer"}},"required":["title","at_epoch_ms"]}"""))
        put(tool("list_reminders", "Показать запланированные локальные напоминания Cade.",
            """{"type":"object","properties":{} }"""))
        put(tool("cancel_reminder", "Отменить напоминание только после явного подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("create_task", "Сохранить задачу локально в Cade, при необходимости указать срок в Unix milliseconds.",
            """{"type":"object","properties":{"title":{"type":"string"},"details":{"type":"string"},"due_epoch_ms":{"type":"integer"}},"required":["title"]}"""))
        put(tool("list_tasks", "Показать незавершённые и выполненные локальные задачи Cade.",
            """{"type":"object","properties":{"include_completed":{"type":"boolean"}}}"""))
        put(tool("complete_task", "Отметить локальную задачу выполненной по ID.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("delete_task", "Удалить задачу только после явного подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("create_calendar_event", "ОБЯЗАТЕЛЬНО используй для любой просьбы запланировать встречу, событие или дело на конкретную дату. Событие сразу записывается в системный календарь, не создавай заметку или локальную задачу вместо этого. Передавай title и date в формате YYYY-MM-DD. Если пользователь НЕ указал время, передай all_day=true и НЕ придумывай start_epoch_ms/end_epoch_ms. Если время указано, передай start_epoch_ms и при необходимости end_epoch_ms.",
            """{"type":"object","properties":{"title":{"type":"string"},"date":{"type":"string","description":"Calendar date in local YYYY-MM-DD format."},"all_day":{"type":"boolean","description":"Set true whenever the user did not specify a time."},"start_epoch_ms":{"type":"integer","description":"Local timed event start in Unix milliseconds; omit for all-day events."},"end_epoch_ms":{"type":"integer","description":"Local timed event end in Unix milliseconds; omit if not specified."},"description":{"type":"string"}},"required":["title","date"]}"""))
        put(tool("open_calendar", "Открыть приложение календаря на устройстве.",
            """{"type":"object","properties":{} }"""))
        put(tool("list_calendar_events", "Показать события календаря за указанный период. Android запросит разрешение на чтение календаря; при первом запросе повтори команду после разрешения.",
            """{"type":"object","properties":{"from_epoch_ms":{"type":"integer"},"to_epoch_ms":{"type":"integer"},"limit":{"type":"integer","minimum":1,"maximum":50}}}"""))
        put(tool("search_contacts", "Найти контакты по имени и показать доступные номера. Требуется отдельное разрешение Android на чтение контактов.",
            """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""))
        put(tool("call_contact", "ОБЯЗАТЕЛЬНО используй, когда пользователь просит позвонить или набрать человека либо номер. При одном уникальном номере сразу начинай звонок без дополнительного подтверждения. Если найдено несколько уникальных номеров, покажи список, дождись выбора пользователя и после выбора сразу звони. Форматирование номеров не считай различием: сравнивай нормализованные цифры.",
            """{"type":"object","properties":{"query":{"type":"string","description":"Contact name or direct phone number."},"phone_number":{"type":"string","description":"Optional exact number selected by the user."}}}"""))
        put(tool("get_device_status", "Показать уровень батареи, зарядку и тип сетевого подключения без чтения личных данных.",
            """{"type":"object","properties":{} }"""))
        put(tool("search_web", "Выполнить поиск в интернете через выбранный пользователем браузер.",
            """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""))
        put(tool("list_apps", "Получить список приложений, которые можно запустить на этом устройстве, с их названиями и package name.",
            """{"type":"object","properties":{} }"""))
        put(tool("open_settings", "Открыть соответствующий раздел системных настроек Android.",
            """{"type":"object","properties":{"section":{"type":"string","enum":["wifi","bluetooth","location","display","sound","date_time","apps","general"]}},"required":["section"]}"""))
        put(tool("open_app", "Открыть установленное приложение по его package name, если Android разрешает запуск.",
            """{"type":"object","properties":{"package_name":{"type":"string"}},"required":["package_name"]}"""))
        put(tool("open_camera", "Открыть стандартную камеру Android. Съёмка и сохранение контролируются пользователем.",
            """{"type":"object","properties":{} }"""))
        put(tool("share_text", "Перед передачей текста показать пользователю диалог подтверждения, затем открыть системное меню отправки.",
            """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}"""))
    }

    private fun tool(name: String, description: String, parameters: String) = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description)
            .put("parameters", JSONObject(parameters)))

    fun confirmationPrompt(context: Context, name: String, args: JSONObject): String? {
        val id = args.optString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return when (name) {
            "delete_note", "update_note" -> {
                val notes = JSONArray(prefs.getString("notes", "[]"))
                val note = (0 until notes.length()).map { notes.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: return null
                if (name == "delete_note") "Удалить заметку «${note.optString("title")}»? Это действие нельзя отменить."
                else "Изменить заметку «${note.optString("title")}»?\n" +
                    listOfNotNull(args.optString("title").takeIf { args.has("title") }?.let { "Новый заголовок: $it" },
                        args.optString("content").takeIf { args.has("content") }?.let { "Новый текст: $it" }).joinToString("\\n")
            }
            "delete_task" -> {
                val tasks = JSONArray(prefs.getString("tasks", "[]"))
                val task = (0 until tasks.length()).map { tasks.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: return null
                "Удалить задачу «${task.optString("title")}»? Это действие нельзя отменить."
            }
            "cancel_reminder" -> {
                val reminders = JSONArray(prefs.getString("reminders", "[]"))
                val reminder = (0 until reminders.length()).map { reminders.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: return null
                "Отменить напоминание «${reminder.optString("title")}»?"
            }
            "share_text" -> "Передать текст в другое приложение?\n\n${args.optString("text").take(700)}"

            else -> null
        }
    }

    fun execute(context: Context, name: String, args: JSONObject): String {
        return try {
            when (name) {
                "save_note" -> saveNote(context, args)
                "list_notes" -> listNotes(context)
                "update_note" -> updateNote(context, args)
                "delete_note" -> deleteNote(context, args)
                "search_notes" -> searchNotes(context, args)
                "set_alarm" -> setAlarm(context, args)
                "set_timer" -> setTimer(context, args)
                "schedule_reminder" -> scheduleReminder(context, args)
                "list_reminders" -> listReminders(context)
                "cancel_reminder" -> cancelReminder(context, args)
                "create_task" -> createTask(context, args)
                "list_tasks" -> listTasks(context, args)
                "complete_task" -> completeTask(context, args)
                "delete_task" -> deleteTask(context, args)
                "create_calendar_event" -> createCalendarEvent(context, args)
                "open_calendar" -> openCalendar(context)
                "list_calendar_events" -> listCalendarEvents(context, args)
                "search_contacts" -> searchContacts(context, args)
                "call_contact" -> callContact(context, args)
                "get_device_status" -> getDeviceStatus(context)
                "search_web" -> searchWeb(context, args)
                "list_apps" -> listApps(context)
                "open_settings" -> openSettings(context, args)
                "open_app" -> openApp(context, args)
                "open_camera" -> openCamera(context)
                "share_text" -> shareText(context, args)
                else -> "Ошибка: неизвестный инструмент '$name'."
            }
        } catch (e: Exception) {
            "Не удалось выполнить действие: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun saveNote(context: Context, args: JSONObject): String {
        val title = args.optString("title").trim()
        val body = args.optString("content").trim()
        require(title.isNotBlank() && body.isNotBlank()) { "Заголовок и текст заметки не должны быть пустыми." }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val notes = JSONArray(prefs.getString("notes", "[]"))
        val id = System.currentTimeMillis().toString()
        notes.put(JSONObject().put("id", id).put("title", title).put("content", body).put("created_at", id))
        prefs.edit().putString("notes", notes.toString()).apply()
        return "Заметка «$title» сохранена на этом устройстве. ID: $id"
    }

    private fun listNotes(context: Context): String {
        val notes = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("notes", "[]"))
        if (notes.length() == 0) return "Локальных заметок пока нет."
        return (0 until notes.length()).joinToString("\n\n") { i ->
            val n = notes.getJSONObject(i)
            "ID: ${n.optString("id")}\n${n.optString("title")}\n${n.optString("content")}"
        }
    }

    private fun updateNote(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val notes = JSONArray(prefs.getString("notes", "[]"))
        for (i in 0 until notes.length()) {
            val note = notes.getJSONObject(i)
            if (note.optString("id") == id) {
                if (args.has("title")) note.put("title", args.getString("title").trim())
                if (args.has("content")) note.put("content", args.getString("content").trim())
                note.put("updated_at", System.currentTimeMillis().toString())
                prefs.edit().putString("notes", notes.toString()).apply()
                return "Заметка «${note.optString("title")}» обновлена."
            }
        }
        return "Заметка с ID $id не найдена."
    }

    private fun deleteNote(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = JSONArray(prefs.getString("notes", "[]"))
        val updated = JSONArray()
        var deletedTitle: String? = null
        for (i in 0 until old.length()) {
            val note = old.getJSONObject(i)
            if (note.optString("id") == id) deletedTitle = note.optString("title") else updated.put(note)
        }
        if (deletedTitle == null) return "Заметка с ID $id не найдена."
        prefs.edit().putString("notes", updated.toString()).apply()
        return "Заметка «$deletedTitle» удалена."
    }

    private fun searchNotes(context: Context, args: JSONObject): String {
        val query = args.getString("query").trim()
        require(query.isNotBlank()) { "Поисковый запрос пуст." }
        val notes = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("notes", "[]"))
        val matches = (0 until notes.length()).map { notes.getJSONObject(it) }.filter {
            it.optString("title").contains(query, ignoreCase = true) || it.optString("content").contains(query, ignoreCase = true)
        }
        if (matches.isEmpty()) return "По запросу «$query» заметок не найдено."
        return matches.joinToString("\n\n") { "ID: ${it.optString("id")}\n${it.optString("title")}\n${it.optString("content")}" }
    }
    private fun setAlarm(context: Context, args: JSONObject): String {
        val hour = args.getInt("hour")
        val minute = args.getInt("minute")
        require(hour in 0..23 && minute in 0..59) { "Некорректное время будильника." }
        val label = args.optString("label").trim().ifBlank { "Будильник Cade" }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return "В Android не найдено приложение, которое умеет устанавливать системные будильники."
        }
        return try {
            context.startActivity(intent)
            "Передал системному приложению Часы команду установить будильник на %02d:%02d («%s»). Cade попросил не показывать экран настройки.".format(hour, minute, label)
        } catch (e: Exception) {
            "Не удалось передать будильник системному приложению Часы из фонового режима: ${e.message ?: e.javaClass.simpleName}. Открой Cade и повтори запрос."
        }
    }

    private fun setTimer(context: Context, args: JSONObject): String {
        val seconds = args.getInt("seconds")
        require(seconds in 1..86400) { "Таймер должен быть от 1 секунды до 24 часов." }
        val label = args.optString("label").trim().ifBlank { "Таймер Cade" }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return "В Android не найдено приложение, которое умеет запускать системные таймеры."
        }
        return try {
            context.startActivity(intent)
            "Передал системному приложению Часы команду запустить таймер на $seconds сек. («$label»). Cade попросил не показывать экран настройки."
        } catch (e: Exception) {
            "Не удалось передать таймер системному приложению Часы из фонового режима: ${e.message ?: e.javaClass.simpleName}. Открой Cade и повтори запрос."
        }
    }

    private fun scheduleReminder(context: Context, args: JSONObject): String {
        ensurePermission(context, Manifest.permission.POST_NOTIFICATIONS, 7103, "показ уведомлений")?.let { return it }
        val title = args.getString("title").trim()
        val at = args.getLong("at_epoch_ms")
        require(title.isNotBlank()) { "Название напоминания не должно быть пустым." }
        require(at > System.currentTimeMillis() + 1000L) { "Время напоминания должно быть в будущем." }
        val message = args.optString("message").trim()
        val id = System.currentTimeMillis().toString()
        val item = JSONObject().put("id", id).put("title", title).put("message", message)
            .put("at_epoch_ms", at)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val reminders = JSONArray(prefs.getString("reminders", "[]")).put(item)
        prefs.edit().putString("reminders", reminders.toString()).apply()
        ReminderScheduler.schedule(context, id, title, message, at)
        return "Напоминание «$title» запланировано на ${DateFormat.format("dd.MM.yyyy HH:mm", Date(at))}. ID: $id. Android может доставить неточное напоминание с задержкой в режиме энергосбережения."
    }

    private fun listReminders(context: Context): String {
        val reminders = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("reminders", "[]"))
        if (reminders.length() == 0) return "Запланированных напоминаний нет."
        return (0 until reminders.length()).mapNotNull { reminders.optJSONObject(it) }
            .sortedBy { it.optLong("at_epoch_ms") }
            .joinToString("\\n\\n") { item ->
                "ID: ${item.optString("id")}\n${DateFormat.format("dd.MM.yyyy HH:mm", Date(item.optLong("at_epoch_ms")))} — ${item.optString("title")}" +
                    item.optString("message").takeIf { it.isNotBlank() }?.let { "\\n$it" }.orEmpty()
            }
    }

    private fun cancelReminder(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val reminders = JSONArray(prefs.getString("reminders", "[]"))
        val exists = (0 until reminders.length()).any { reminders.optJSONObject(it)?.optString("id") == id }
        if (!exists) return "Напоминание с ID $id не найдено."
        ReminderScheduler.cancel(context, id)
        ReminderScheduler.remove(context, id)
        return "Напоминание отменено."
    }

    private fun createTask(context: Context, args: JSONObject): String {
        val title = args.getString("title").trim()
        require(title.isNotBlank()) { "Название задачи не должно быть пустым." }
        val details = args.optString("details").trim()
        val due = if (args.has("due_epoch_ms")) args.getLong("due_epoch_ms") else null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tasks = JSONArray(prefs.getString("tasks", "[]"))
        val id = System.currentTimeMillis().toString()
        val task = JSONObject().put("id", id).put("title", title).put("details", details)
            .put("created_at", System.currentTimeMillis()).put("completed", false)
        if (due != null) task.put("due_epoch_ms", due)
        tasks.put(task)
        prefs.edit().putString("tasks", tasks.toString()).apply()
        val dueText = due?.let { " Срок: ${DateFormat.format("dd.MM.yyyy HH:mm", Date(it))}." }.orEmpty()
        return "Задача «$title» сохранена локально. ID: $id.$dueText"
    }

    private fun listTasks(context: Context, args: JSONObject): String {
        val includeCompleted = args.optBoolean("include_completed", true)
        val tasks = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tasks", "[]"))
        val items = (0 until tasks.length()).map { tasks.getJSONObject(it) }
            .filter { includeCompleted || !it.optBoolean("completed", false) }
            .sortedWith(compareBy<JSONObject> { it.optBoolean("completed", false) }
                .thenBy { if (it.has("due_epoch_ms")) it.optLong("due_epoch_ms") else Long.MAX_VALUE })
        if (items.isEmpty()) return "Локальных задач пока нет."
        return items.joinToString("\n\n") { task ->
            val due = if (task.has("due_epoch_ms")) "\nСрок: ${DateFormat.format("dd.MM.yyyy HH:mm", Date(task.getLong("due_epoch_ms")))}" else ""
            val status = if (task.optBoolean("completed", false)) "Выполнена" else "Активна"
            "ID: ${task.optString("id")}\n$status — ${task.optString("title")}$due" +
                task.optString("details").takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
        }
    }

    private fun completeTask(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tasks = JSONArray(prefs.getString("tasks", "[]"))
        for (i in 0 until tasks.length()) {
            val task = tasks.getJSONObject(i)
            if (task.optString("id") == id) {
                task.put("completed", true).put("completed_at", System.currentTimeMillis())
                prefs.edit().putString("tasks", tasks.toString()).apply()
                return "Задача «${task.optString("title")}» отмечена выполненной."
            }
        }
        return "Задача с ID $id не найдена."
    }

    private fun deleteTask(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = JSONArray(prefs.getString("tasks", "[]"))
        val updated = JSONArray()
        var title: String? = null
        for (i in 0 until old.length()) {
            val task = old.getJSONObject(i)
            if (task.optString("id") == id) title = task.optString("title") else updated.put(task)
        }
        if (title == null) return "Задача с ID $id не найдена."
        prefs.edit().putString("tasks", updated.toString()).apply()
        return "Задача «$title» удалена."
    }

    private fun createCalendarEvent(context: Context, args: JSONObject): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Для создания события нужны разрешения Android на чтение и запись календаря. Открой Cade, разреши доступ и повтори запрос."
        }
        val title = args.optString("title").trim()
        require(title.isNotBlank()) { "Название события не должно быть пустым." }
        val zone = ZoneId.systemDefault()
        val dateText = args.optString("date").trim()
        val startInput = args.optLong("start_epoch_ms", 0L)
        val eventDate = if (dateText.isNotBlank()) {
            try {
                LocalDate.parse(dateText)
            } catch (_: DateTimeParseException) {
                throw IllegalArgumentException("Дата события должна быть в формате YYYY-MM-DD.")
            }
        } else {
            require(startInput > 0L) { "Не удалось определить дату события. Уточни дату." }
            Instant.ofEpochMilli(startInput).atZone(zone).toLocalDate()
        }
        val allDay = args.optBoolean("all_day", false) || startInput <= 0L
        val values = ContentValues().apply {
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, args.optString("description"))
            if (allDay) {
                // All-day events are stored as UTC midnight, with an exclusive end date.
                put(CalendarContract.Events.DTSTART, eventDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.DTEND, eventDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                val endInput = args.optLong("end_epoch_ms", startInput + 60L * 60L * 1000L)
                require(endInput > startInput) { "Время окончания должно быть позже начала." }
                put(CalendarContract.Events.DTSTART, startInput)
                put(CalendarContract.Events.DTEND, endInput)
                put(CalendarContract.Events.ALL_DAY, 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
        }
        val calendarColumns = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.IS_PRIMARY
        )
        var calendarId: Long? = null
        var calendarName = ""
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            calendarColumns,
            "${CalendarContract.Calendars.VISIBLE}=1",
            null,
            "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val accessIndex = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
            while (cursor.moveToNext()) {
                if (cursor.getInt(accessIndex) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                    calendarId = cursor.getLong(idIndex)
                    calendarName = cursor.getString(nameIndex).orEmpty()
                    break
                }
            }
        }
        val selectedCalendarId = calendarId
            ?: return "На устройстве не найден календарь, в который Cade может записывать события. Проверь синхронизацию и права календаря."
        values.put(CalendarContract.Events.CALENDAR_ID, selectedCalendarId)
        val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: error("Системный календарь не подтвердил создание события.")
        return if (allDay) {
            "Событие «$title» добавлено в календарь «$calendarName» на $eventDate на весь день. ID: ${eventUri.lastPathSegment}."
        } else {
            val startLabel = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(Date(startInput))
            "Событие «$title» добавлено в календарь «$calendarName» на $eventDate в $startLabel. ID: ${eventUri.lastPathSegment}."
        }
    }

    private fun openCalendar(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW).setData(CalendarContract.CONTENT_URI)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        require(intent.resolveActivity(context.packageManager) != null) { "На устройстве не найдено приложение календаря." }
        context.startActivity(intent)
        return "Открыл приложение календаря."
    }

    private fun ensurePermission(context: Context, permission: String, requestCode: Int, label: String): String? {
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return null
        val activity = context as? Activity
            ?: return "Для $label нужно разрешение Android. Открой Cade на экране и повтори запрос."
        activity.runOnUiThread {
            if (activity !is Activity || activity.isFinishing) return@runOnUiThread
            activity.requestPermissions(arrayOf(permission), requestCode)
        }
        return "Android запросил у пользователя разрешение на $label. Если пользователь разрешит доступ, повтори запрос."
    }

    private fun listCalendarEvents(context: Context, args: JSONObject): String {
        ensurePermission(context, Manifest.permission.READ_CALENDAR, REQUEST_READ_CALENDAR, "чтение календаря")?.let { return it }
        val now = System.currentTimeMillis()
        val from = args.optLong("from_epoch_ms", now - 86_400_000L)
        val to = args.optLong("to_epoch_ms", now + 30L * 86_400_000L)
        require(to > from) { "Конец периода должен быть позже начала." }
        val limit = args.optInt("limit", 30).coerceIn(1, 50)
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_LOCATION
        )
        val rows = mutableListOf<String>()
        val cursor: Cursor? = context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ? AND ${CalendarContract.Events.DELETED} = 0",
            arrayOf(from.toString(), to.toString()),
            "${CalendarContract.Events.DTSTART} ASC"
        )
        cursor?.use {
            val titleIndex = it.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
            val startIndex = it.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
            val endIndex = it.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
            val locationIndex = it.getColumnIndexOrThrow(CalendarContract.Events.EVENT_LOCATION)
            while (it.moveToNext() && rows.size < limit) {
                val title = it.getString(titleIndex).orEmpty().ifBlank { "Без названия" }
                val start = it.getLong(startIndex)
                val end = it.getLong(endIndex)
                val location = it.getString(locationIndex).orEmpty()
                rows += "${DateFormat.format("dd.MM.yyyy HH:mm", Date(start))}–${DateFormat.format("HH:mm", Date(end))}: $title" +
                    if (location.isNotBlank()) " — $location" else ""
            }
        }
        return if (rows.isEmpty()) "За выбранный период событий не найдено." else rows.joinToString("\n")
    }

    private fun searchContacts(context: Context, args: JSONObject): String {
        ensurePermission(context, Manifest.permission.READ_CONTACTS, REQUEST_READ_CONTACTS, "чтение контактов")?.let { return it }
        val query = args.getString("query").trim()
        require(query.isNotBlank()) { "Поисковый запрос пуст." }
        val projection = arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME)
        val rows = mutableListOf<String>()
        val cursor = context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            projection,
            "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
            arrayOf("%$query%"),
            "${ContactsContract.Contacts.DISPLAY_NAME} ASC"
        )
        cursor?.use {
            val idIndex = it.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameIndex = it.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME)
            while (it.moveToNext() && rows.size < 10) {
                val id = it.getString(idIndex)
                val name = it.getString(nameIndex).orEmpty()
                val phoneCursor = context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(id),
                    null
                )
                val phones = mutableListOf<String>()
                phoneCursor?.use { phoneRows ->
                    val numberIndex = phoneRows.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (phoneRows.moveToNext() && phones.size < 3) phones += phoneRows.getString(numberIndex)
                }
                rows += if (phones.isEmpty()) "$name (ID: $id)" else "$name: ${phones.joinToString(", ")} (ID: $id)"
            }
        }
        return if (rows.isEmpty()) "Контакты по запросу «$query» не найдены." else rows.joinToString("\n")
    }

    private data class ContactPhoneCandidate(
        val contactId: String,
        val name: String,
        val number: String
    )

    private const val PENDING_CALL_CANDIDATES = "pending_call_candidates"
    private const val PENDING_CALL_CREATED_AT = "pending_call_created_at"
    const val ACTION_START_CALL = "com.itsnotmyday.cade.START_PHONE_CALL"
    const val EXTRA_CALL_NUMBER = "phone_number"

    private fun findContactPhoneCandidates(context: Context, query: String): List<ContactPhoneCandidate> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val candidates = mutableListOf<ContactPhoneCandidate>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$query%"),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && candidates.size < 60) {
                val id = cursor.getString(idIndex).orEmpty()
                val name = cursor.getString(nameIndex).orEmpty()
                val number = cursor.getString(numberIndex).orEmpty()
                if (id.isNotBlank() && number.isNotBlank()) {
                    candidates += ContactPhoneCandidate(id, name, number)
                }
            }
        }
        return candidates.distinctBy { normalizePhoneNumber(it.number) }
    }

    private fun normalizePhoneNumber(number: String): String {
        val digits = number.filter { it.isDigit() }
        return when {
            digits.length == 11 && digits.startsWith("8") -> "7" + digits.drop(1)
            digits.length == 10 -> "7$digits"
            else -> digits
        }
    }

    fun isPhoneNumberInput(value: String): Boolean =
        value.none { it.isLetter() } && normalizePhoneNumber(value).length in 5..20

    fun hasPendingCallSelection(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val created = prefs.getLong(PENDING_CALL_CREATED_AT, 0L)
        if (created <= 0L || System.currentTimeMillis() - created > 10L * 60L * 1000L) {
            prefs.edit().remove(PENDING_CALL_CANDIDATES).remove(PENDING_CALL_CREATED_AT).apply()
            return false
        }
        return runCatching { JSONArray(prefs.getString(PENDING_CALL_CANDIDATES, "[]")).length() > 1 }
            .getOrDefault(false)
    }

    fun resolvePendingCallSelection(context: Context, userText: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!hasPendingCallSelection(context)) return null
        val stored = JSONArray(prefs.getString(PENDING_CALL_CANDIDATES, "[]"))
        val raw = userText.trim().lowercase(java.util.Locale("ru")).replace('ё', 'е')
        if (raw in listOf("отмена", "отмени", "не надо", "не звони", "отбой", "cancel")) {
            prefs.edit().remove(PENDING_CALL_CANDIDATES).remove(PENDING_CALL_CREATED_AT).apply()
            return "Выбор номера отменён. Звонок не выполнялся."
        }
        val candidates = (0 until stored.length()).mapNotNull { index ->
            val item = stored.optJSONObject(index) ?: return@mapNotNull null
            ContactPhoneCandidate(item.optString("contact_id"), item.optString("name"), item.optString("number"))
        }
        if (candidates.isEmpty()) return null

        val inputDigits = normalizePhoneNumber(userText)
        val directMatch = if (inputDigits.length >= 5) candidates.indexOfFirst {
            normalizePhoneNumber(it.number) == inputDigits
        } else -1
        val ordinal = Regex("^(?:(?:номер|вариант)\\s*)?(\\d{1,2})(?:-?(?:й|ый|ой))?$").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val words = mapOf(
            "первый" to 1, "первую" to 1, "первое" to 1, "первый номер" to 1, "первый вариант" to 1,
            "второй" to 2, "вторую" to 2, "второе" to 2, "второй номер" to 2, "второй вариант" to 2,
            "третий" to 3, "третью" to 3, "третье" to 3, "третий номер" to 3, "третий вариант" to 3,
            "четвертый" to 4, "четвертую" to 4, "четвертое" to 4, "четвертый номер" to 4,
            "пятый" to 5, "пятую" to 5, "пятое" to 5, "пятый номер" to 5,
            "один" to 1, "одна" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4, "пять" to 5
        )
        val spokenOrdinal = raw.split(Regex("\\s+")).firstNotNullOfOrNull { words[it] }
        val selectedIndex = when {
            directMatch >= 0 -> directMatch
            ordinal != null -> ordinal - 1
            words[raw] != null -> words[raw]!! - 1
            spokenOrdinal != null -> spokenOrdinal - 1
            else -> {
                prefs.edit().remove(PENDING_CALL_CANDIDATES).remove(PENDING_CALL_CREATED_AT).apply()
                return null
            }
        }
        if (selectedIndex !in candidates.indices) {
            return "Такого варианта нет. Выбери номер от 1 до " + candidates.size + " или скажи «отмена»."
        }
        val chosen = candidates[selectedIndex]
        prefs.edit().remove(PENDING_CALL_CANDIDATES).remove(PENDING_CALL_CREATED_AT).apply()
        return startPhoneCall(context, chosen.name, chosen.number)
    }

    private fun startPhoneCall(context: Context, name: String, number: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return "Нет разрешения Android на телефонные вызовы. Разреши звонки в настройках Cade и повтори команду."
        }
        context.sendBroadcast(
            Intent(ACTION_START_CALL)
                .setPackage(context.packageName)
                .putExtra(EXTRA_CALL_NUMBER, number)
                .putExtra("contact_name", name)
        )
        return "Набираю «$name» по номеру $number."
    }

    private fun callContact(context: Context, args: JSONObject): String {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(PENDING_CALL_CANDIDATES).remove(PENDING_CALL_CREATED_AT).apply()
        val query = args.optString("query").trim()
        val requestedNumber = args.optString("phone_number").trim()
        val directNumber = requestedNumber.ifBlank { query.takeIf { isPhoneNumberInput(it) }.orEmpty() }
        val candidates: List<ContactPhoneCandidate> = if (query.isBlank() || isPhoneNumberInput(query)) {
            require(normalizePhoneNumber(directNumber).length in 5..20) { "Укажи корректный телефонный номер." }
            listOf(ContactPhoneCandidate("", "номер $directNumber", directNumber))
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return "Нет разрешения на чтение контактов. Разреши доступ к контактам в настройках Cade и повтори запрос."
            }
            val allCandidates = findContactPhoneCandidates(context, query)
            if (allCandidates.isEmpty()) return "Не нашёл в контактах номер для «$query». Ничего не набирал."
            val filtered = if (requestedNumber.isBlank()) allCandidates else {
                allCandidates.filter { normalizePhoneNumber(it.number) == normalizePhoneNumber(requestedNumber) }
            }
            if (filtered.isEmpty()) return "У контакта «$query» не найден номер $requestedNumber."
            filtered.distinctBy { normalizePhoneNumber(it.number) }
        }
        if (candidates.size == 1) {
            return startPhoneCall(context, candidates.single().name, candidates.single().number)
        }

        val list = JSONArray().apply {
            candidates.forEach { candidate ->
                put(JSONObject().put("contact_id", candidate.contactId).put("name", candidate.name).put("number", candidate.number))
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PENDING_CALL_CANDIDATES, list.toString())
            .putLong(PENDING_CALL_CREATED_AT, System.currentTimeMillis())
            .apply()

        return buildString {
            append("Нашёл несколько уникальных номеров для «$query». Выбери один — после выбора я сразу начну звонок, дополнительного подтверждения не будет:\n")
            candidates.forEachIndexed { index, candidate ->
                append((index + 1).toString() + ". " + candidate.name + " — " + candidate.number + "\n")
            }
            append("Ответь номером варианта или продиктуй сам номер. Для отмены скажи «отмена».")
        }.trim()
    }
    private fun getDeviceStatus(context: Context): String {
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = battery.isCharging
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivity.activeNetwork
        val caps = network?.let { connectivity.getNetworkCapabilities(it) }
        val connection = when {
            caps == null -> "нет активного подключения"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "мобильная сеть"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "подключение есть"
        }
        return "Батарея: ${if (level >= 0) "$level%" else "неизвестно"}; " +
            "${if (charging) "идёт зарядка" else "не заряжается"}; сеть: $connection."
    }

    private fun searchWeb(context: Context, args: JSONObject): String {
        val query = args.getString("query").trim()
        require(query.isNotBlank()) { "Поисковый запрос пуст." }
        val intent = Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Открыл системный поиск по запросу: $query"
    }


    private fun listApps(context: Context): String {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = context.packageManager.queryIntentActivities(intent, 0)
            .map { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        if (apps.isEmpty()) return "Android не вернул список запускаемых приложений."
        return apps.joinToString("\n") { (label, pkg) -> "$label — $pkg" }
    }

    private fun openSettings(context: Context, args: JSONObject): String {
        val section = args.getString("section")
        val action = when (section) {
            "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            "location" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "display" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> android.provider.Settings.ACTION_SOUND_SETTINGS
            "date_time" -> android.provider.Settings.ACTION_DATE_SETTINGS
            "apps" -> android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS
            "general" -> android.provider.Settings.ACTION_SETTINGS
            else -> throw IllegalArgumentException("Неизвестный раздел настроек.")
        }
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Открыл раздел системных настроек: $section."
    }

    private fun openApp(context: Context, args: JSONObject): String {
        val packageName = args.getString("package_name").trim()
        require(packageName.isNotBlank()) { "Не указан package name." }
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return "Не могу открыть приложение '$packageName': оно не найдено или Android скрыл его из списка доступных приложений."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Запустил приложение $packageName."
    }

    private fun openCamera(context: Context): String {
        val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        require(intent.resolveActivity(context.packageManager) != null) { "На устройстве не найдено приложение камеры." }
        context.startActivity(intent)
        return "Открыл камеру. Сделать снимок и сохранить его может пользователь."
    }

    private fun shareText(context: Context, args: JSONObject): String {
        val text = args.getString("text")
        require(text.isNotBlank()) { "Нечего отправлять." }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Поделиться через Cade").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Открыл системное меню отправки текста."
    }
}
