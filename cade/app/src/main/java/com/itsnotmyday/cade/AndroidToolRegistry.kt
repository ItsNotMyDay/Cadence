package com.itsnotmyday.cade

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local Android capabilities exposed to Cade. Each action is deliberately
 * limited to public Android intents or Cade-owned local storage.
 */
object AndroidToolRegistry {
    private const val PREFS = "cade_local_tools"

    fun definitions(): JSONArray = JSONArray().apply {
        put(tool("save_note", "Сохранить заметку локально на телефоне. Возвращает ID заметки.",
            """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["title","content"]}"""))
        put(tool("list_notes", "Показать сохранённые локальные заметки Cade.",
            """{"type":"object","properties":{} }"""))
        put(tool("update_note", "Изменить заголовок и/или текст существующей заметки по ID.",
            """{"type":"object","properties":{"id":{"type":"string"},"title":{"type":"string"},"content":{"type":"string"}},"required":["id"]}"""))
        put(tool("delete_note", "Удалить локальную заметку по ID.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("search_notes", "Найти локальные заметки по словам в заголовке или тексте.",
            """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""))
        put(tool("set_alarm", "Открыть системный экран создания будильника с указанным временем.",
            """{"type":"object","properties":{"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},"label":{"type":"string"}},"required":["hour","minute"]}"""))
        put(tool("create_calendar_event", "Открыть системный календарь для подтверждения создания события.",
            """{"type":"object","properties":{"title":{"type":"string"},"start_epoch_ms":{"type":"integer"},"end_epoch_ms":{"type":"integer"},"description":{"type":"string"}},"required":["title","start_epoch_ms","end_epoch_ms"]}"""))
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
        put(tool("share_text", "Открыть системное меню отправки текста в другое приложение.",
            """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}"""))
    }

    private fun tool(name: String, description: String, parameters: String) = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description)
            .put("parameters", JSONObject(parameters)))

    fun execute(context: Context, name: String, args: JSONObject): String {
        return try {
            when (name) {
                "save_note" -> saveNote(context, args)
                "list_notes" -> listNotes(context)
                "update_note" -> updateNote(context, args)
                "delete_note" -> deleteNote(context, args)
                "search_notes" -> searchNotes(context, args)
                "set_alarm" -> setAlarm(context, args)
                "create_calendar_event" -> createCalendarEvent(context, args)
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
        require(hour in 0..23 && minute in 0..59) { "Некорректное время." }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "Cade"))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Открыл системный экран будильника на %02d:%02d. Пользователь должен подтвердить сохранение.".format(hour, minute)
    }

    private fun createCalendarEvent(context: Context, args: JSONObject): String {
        val start = args.getLong("start_epoch_ms")
        val end = args.getLong("end_epoch_ms")
        require(end > start) { "Время окончания должно быть позже начала." }
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, args.getString("title"))
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            putExtra(CalendarContract.Events.DESCRIPTION, args.optString("description"))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Открыл форму календаря. Событие будет создано только после подтверждения пользователем."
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
