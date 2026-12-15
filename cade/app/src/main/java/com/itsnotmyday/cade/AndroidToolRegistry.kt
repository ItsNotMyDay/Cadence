package com.itsnotmyday.cade

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.graphics.Rect
import android.content.Context
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.Handler
import android.os.Looper
import android.location.LocationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.Settings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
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
    private const val REQUEST_WRITE_CALENDAR = 7106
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
        put(tool("set_alarm", "Установить новый будильник в системном приложении Часы.",
            """{"type":"object","properties":{"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},"label":{"type":"string"}},"required":["hour","minute"]}"""))
        put(tool("show_alarms", "Открыть системное приложение Часы со списком будильников. Сторонние приложения не могут читать внутренний список будильников.",
            """{"type":"object","properties":{} }"""))
        put(tool("delete_alarm", "Отключить выбранный будильник Android по label либо hour+minute. Если точная цель не задана или совпадений несколько, используй выбор системных Часов.",
            """{"type":"object","properties":{"label":{"type":"string"},"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59}}}"""))
        put(tool("update_alarm", "Заменить существующий будильник: отключи старый по old_label либо old_hour+old_minute, затем создай новый на hour+minute. Не выдумывай старое время.",
            """{"type":"object","properties":{"old_label":{"type":"string"},"old_hour":{"type":"integer","minimum":0,"maximum":23},"old_minute":{"type":"integer","minimum":0,"maximum":59},"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},"label":{"type":"string"}},"required":["hour","minute"]}"""))
        put(tool("set_timer", "Запустить таймер через системное приложение Часы, попросив систему не показывать промежуточный экран.",
            """{"type":"object","properties":{"seconds":{"type":"integer","minimum":1,"maximum":86400},"label":{"type":"string"}},"required":["seconds"]}"""))
        put(tool("schedule_reminder", "Создать локальное уведомление Cade на указанное время Unix milliseconds. Требуется разрешение на уведомления.",
            """{"type":"object","properties":{"title":{"type":"string"},"message":{"type":"string"},"at_epoch_ms":{"type":"integer"}},"required":["title","at_epoch_ms"]}"""))
        put(tool("list_reminders", "Показать запланированные локальные напоминания Cade.",
            """{"type":"object","properties":{} }"""))
        put(tool("cancel_reminder", "Отменить напоминание только после явного подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("update_reminder", "Изменить напоминание Cade по ID. Сначала найди нужное через list_reminders.",
            """{"type":"object","properties":{"id":{"type":"string"},"title":{"type":"string"},"message":{"type":"string"},"at_epoch_ms":{"type":"integer"}},"required":["id"]}"""))
        put(tool("create_task", "Сохранить задачу локально в Cade, при необходимости указать срок в Unix milliseconds.",
            """{"type":"object","properties":{"title":{"type":"string"},"details":{"type":"string"},"due_epoch_ms":{"type":"integer"}},"required":["title"]}"""))
        put(tool("list_tasks", "Показать незавершённые и выполненные локальные задачи Cade.",
            """{"type":"object","properties":{"include_completed":{"type":"boolean"}}}"""))
        put(tool("complete_task", "Отметить локальную задачу выполненной по ID.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("delete_task", "Удалить задачу только после явного подтверждения пользователем.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}"""))
        put(tool("create_calendar_event", "ОБЯЗАТЕЛЬНО используй для любой просьбы запланировать встречу, событие или дело на конкретную дату. Событие сразу записывается в системный календарь, не создавай заметку или локальную задачу вместо этого. Передавай title и date в формате YYYY-MM-DD. Если пользователь НЕ указал время, передай all_day=true и НЕ придумывай start_epoch_ms/end_epoch_ms. Если время указано, передай start_epoch_ms и при необходимости end_epoch_ms.",
            """{"type":"object","properties":{"title":{"type":"string"},"date":{"type":"string","description":"Calendar date in local YYYY-MM-DD format."},"all_day":{"type":"boolean","description":"Set true whenever the user did not specify a time."},"start_epoch_ms":{"type":"integer","description":"Local timed event start in Unix milliseconds; omit for all-day events."},"end_epoch_ms":{"type":"integer","description":"Local timed event end in Unix milliseconds; omit if not specified."},"description":{"type":"string"},"location":{"type":"string"}},"required":["title","date"]}"""))
        put(tool("open_calendar", "Открыть приложение календаря на устройстве.",
            """{"type":"object","properties":{} }"""))
        put(tool("list_calendar_events", "Показать события календаря за указанный период; результат включает ID каждой записи.",
            """{"type":"object","properties":{"from_epoch_ms":{"type":"integer"},"to_epoch_ms":{"type":"integer"},"limit":{"type":"integer","minimum":1,"maximum":50}}}"""))
        put(tool("search_calendar_events", "Найти события системного календаря по словам в названии, описании или месте. Возвращает ID; используй перед изменением или удалением.",
            """{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer","minimum":1,"maximum":50}},"required":["query"]}"""))
        put(tool("update_calendar_event", "Изменить событие по ID. Для повторяющегося события передай instance_begin_epoch_ms и instance_end_epoch_ms из list_calendar_events, чтобы открыть нужное вхождение и выбрать изменение одного события или всей серии.",
            """{"type":"object","properties":{"id":{"type":"string"},"instance_begin_epoch_ms":{"type":"integer"},"instance_end_epoch_ms":{"type":"integer"},"title":{"type":"string"},"date":{"type":"string","description":"Local YYYY-MM-DD date."},"all_day":{"type":"boolean"},"start_epoch_ms":{"type":"integer"},"end_epoch_ms":{"type":"integer"},"description":{"type":"string"},"location":{"type":"string"}},"required":["id"]}"""))
        put(tool("delete_calendar_event", "Удалить событие по ID. Для повторяющегося события передай instance_begin_epoch_ms и instance_end_epoch_ms из list_calendar_events; Cade откроет календарь для выбора удаления одного вхождения или всей серии.",
            """{"type":"object","properties":{"id":{"type":"string"},"instance_begin_epoch_ms":{"type":"integer"},"instance_end_epoch_ms":{"type":"integer"}},"required":["id"]}"""))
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
        put(tool("open_settings", "Открыть соответствующий раздел системных настроек Android, в том числе разрешения Cade и специальный доступ для изменения яркости.",
            """{"type":"object","properties":{"section":{"type":"string","enum":["wifi","bluetooth","location","display","sound","date_time","apps","permissions","brightness_permission","general"]}},"required":["section"]}"""))
        put(tool("open_app", "Открыть установленное приложение по его package name, если Android разрешает запуск.",
            """{"type":"object","properties":{"package_name":{"type":"string"}},"required":["package_name"]}"""))
        put(tool("open_camera", "Открыть стандартную камеру Android. Съёмка и сохранение контролируются пользователем.",
            """{"type":"object","properties":{} }"""))
        put(tool("share_text", "Перед передачей текста показать пользователю диалог подтверждения, затем открыть системное меню отправки.",
            """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}"""))
        put(tool("torch_on", "Включить фонарик смартфона через системный CameraManager. Не открывает камеру.",
            """{"type":"object","properties":{} }"""))
        put(tool("torch_off", "Выключить фонарик смартфона.",
            """{"type":"object","properties":{} }"""))
        put(tool("torch_status", "Проверить фактическое состояние фонарика.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_volume", "Получить текущую и максимальную громкость выбранного аудиопотока. По умолчанию media.",
            """{"type":"object","properties":{"stream":{"type":"string","enum":["media","ring","alarm","notification","system","voice_call"]}}}"""))
        put(tool("set_volume", "Установить громкость выбранного аудиопотока в процентах от 0 до 100.",
            """{"type":"object","properties":{"stream":{"type":"string","enum":["media","ring","alarm","notification","system","voice_call"]},"percent":{"type":"integer","minimum":0,"maximum":100}},"required":["percent"]}"""))
        put(tool("adjust_volume", "Изменить громкость выбранного потока на несколько делений вверх или вниз.",
            """{"type":"object","properties":{"stream":{"type":"string","enum":["media","ring","alarm","notification","system","voice_call"]},"direction":{"type":"string","enum":["up","down"]},"steps":{"type":"integer","minimum":1,"maximum":10}},"required":["direction"]}"""))
        put(tool("get_brightness", "Получить текущую системную яркость экрана и режим автояркости.",
            """{"type":"object","properties":{} }"""))
        put(tool("set_brightness", "Установить системную яркость экрана в процентах. Для записи требуется специальный доступ «Изменение системных настроек».",
            """{"type":"object","properties":{"percent":{"type":"integer","minimum":1,"maximum":100}},"required":["percent"]}"""))
        put(tool("get_location", "Получить последнюю известную геопозицию телефона. Требуется разрешение на геолокацию; обязательно сообщай возраст и точность координат.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_wifi_status", "Проверить тип текущего сетевого подключения и состояние Wi-Fi без чтения SSID.",
            """{"type":"object","properties":{} }"""))
        put(tool("open_wifi_panel", "Открыть системную панель Wi-Fi для подключения или включения сети. Android оставляет решение пользователю.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_bluetooth_status", "Получить состояние Bluetooth-адаптера. На Android 12+ требуется разрешение «Устройства поблизости».",
            """{"type":"object","properties":{} }"""))
        put(tool("request_bluetooth_enable", "Попросить Android показать системное подтверждение включения Bluetooth. Не включает его скрытно.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_device_info", "Получить несекретные сведения об устройстве: производитель, модель и версия Android.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_storage_status", "Получить общий и свободный объём внутреннего хранилища устройства.",
            """{"type":"object","properties":{} }"""))
        put(tool("get_power_state", "Получить дополнительные характеристики батареи: температуру, напряжение, источник питания и режим энергосбережения.",
            """{"type":"object","properties":{} }"""))
        put(tool("open_map", "Открыть системное картографическое приложение или найти в нём место и координаты.",
            """{"type":"object","properties":{"query":{"type":"string","description":"Необязательное название места, адрес или координаты."}}}"""))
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
            "update_reminder" -> {
                val reminders = JSONArray(prefs.getString("reminders", "[]"))
                val reminder = (0 until reminders.length()).map { reminders.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?: return null
                "Изменить напоминание «${reminder.optString("title")}»?"
            }
            "delete_alarm", "update_alarm" -> {
                val label = args.optString("old_label").ifBlank { args.optString("label") }
                val time = if (args.has("old_hour") && args.has("old_minute")) "%02d:%02d".format(args.optInt("old_hour"), args.optInt("old_minute"))
                    else if (args.has("hour") && args.has("minute")) "%02d:%02d".format(args.optInt("hour"), args.optInt("minute")) else ""
                val identity = label.ifBlank { time }.ifBlank { "выбранный системными Часами будильник" }
                if (name == "delete_alarm") "Удалить будильник «$identity»?"
                else "Заменить будильник «$identity» на %02d:%02d?".format(args.optInt("hour"), args.optInt("minute"))
            }
            "update_calendar_event", "delete_calendar_event" -> {
                val event = loadCalendarEvent(context, id) ?: return null
                val title = event.optString("title").ifBlank { "Без названия" }
                val date = if (args.has("instance_begin_epoch_ms")) {
                    DateFormat.format("dd.MM.yyyy HH:mm", Date(args.getLong("instance_begin_epoch_ms"))).toString()
                } else formatCalendarEvent(event)
                if (name == "delete_calendar_event") "Удалить событие «$title» ($date)? Это действие нельзя отменить."
                else "Изменить событие «$title» ($date)?"
            }
            "share_text" -> "Передать текст в другое приложение?\\n\\n${args.optString("text").take(700)}"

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
                "show_alarms" -> showAlarms(context)
                "delete_alarm" -> deleteAlarm(context, args)
                "update_alarm" -> updateAlarm(context, args)
                "set_timer" -> setTimer(context, args)
                "schedule_reminder" -> scheduleReminder(context, args)
                "list_reminders" -> listReminders(context)
                "cancel_reminder" -> cancelReminder(context, args)
                "update_reminder" -> updateReminder(context, args)
                "create_task" -> createTask(context, args)
                "list_tasks" -> listTasks(context, args)
                "complete_task" -> completeTask(context, args)
                "delete_task" -> deleteTask(context, args)
                "create_calendar_event" -> createCalendarEvent(context, args)
                "open_calendar" -> openCalendar(context)
                "list_calendar_events" -> listCalendarEvents(context, args)
                "search_calendar_events" -> searchCalendarEvents(context, args)
                "update_calendar_event" -> updateCalendarEvent(context, args)
                "delete_calendar_event" -> deleteCalendarEvent(context, args)
                "search_contacts" -> searchContacts(context, args)
                "call_contact" -> callContact(context, args)
                "get_device_status" -> getDeviceStatus(context)
                "search_web" -> searchWeb(context, args)
                "list_apps" -> listApps(context)
                "open_settings" -> openSettings(context, args)
                "open_app" -> openApp(context, args)
                "open_camera" -> openCamera(context)
                "share_text" -> shareText(context, args)
                "torch_on" -> setTorch(context, true)
                "torch_off" -> setTorch(context, false)
                "torch_status" -> getTorchStatus(context)
                "get_volume" -> getVolume(context, args)
                "set_volume" -> setVolume(context, args)
                "adjust_volume" -> adjustVolume(context, args)
                "get_brightness" -> getBrightness(context)
                "set_brightness" -> setBrightness(context, args)
                "get_location" -> getLocation(context)
                "get_wifi_status" -> getWifiStatus(context)
                "open_wifi_panel" -> openWifiPanel(context)
                "get_bluetooth_status" -> getBluetoothStatus(context)
                "request_bluetooth_enable" -> requestBluetoothEnable(context)
                "get_device_info" -> getDeviceInfo()
                "get_storage_status" -> getStorageStatus(context)
                "get_power_state" -> getPowerState(context)
                "open_map" -> openMap(context, args)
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
    private fun showAlarms(context: Context): String {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        if (intent.resolveActivity(context.packageManager) == null) {
            return "Системное приложение Часы не поддерживает открытие списка будильников."
        }
        launchExternalActivity(context, intent)
        return "Открыл список будильников в системном приложении Часы. Android не разрешает Cade читать их внутренний список напрямую."
    }

    private fun dismissAlarmIntent(args: JSONObject): Intent {
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM)
        val label = args.optString("old_label").ifBlank { args.optString("label") }.trim()
        when {
            label.isNotBlank() -> {
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
                intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
            }
            args.has("old_hour") && args.has("old_minute") -> {
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                intent.putExtra(AlarmClock.EXTRA_HOUR, args.getInt("old_hour"))
                intent.putExtra(AlarmClock.EXTRA_MINUTES, args.getInt("old_minute"))
            }
            args.has("hour") && args.has("minute") -> {
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                intent.putExtra(AlarmClock.EXTRA_HOUR, args.getInt("hour"))
                intent.putExtra(AlarmClock.EXTRA_MINUTES, args.getInt("minute"))
            }
        }
        return intent
    }

    private fun deleteAlarm(context: Context, args: JSONObject): String {
        if (args.has("hour") || args.has("minute")) {
            require(args.has("hour") && args.has("minute") &&
                args.getInt("hour") in 0..23 && args.getInt("minute") in 0..59) {
                "Для выбора будильника по времени нужны корректные hour и minute."
            }
        }
        val intent = dismissAlarmIntent(args)
        require(intent.resolveActivity(context.packageManager) != null) {
            "Системное приложение Часы не поддерживает команду удаления будильника."
        }
        launchExternalActivity(context, intent)
        return "Передал системным Часам команду отключить выбранный будильник. Если совпадений несколько, Часы попросят выбрать нужный."
    }

    private fun updateAlarm(context: Context, args: JSONObject): String {
        val hasLabel = args.optString("old_label").isNotBlank()
        val hasOldTime = args.has("old_hour") && args.has("old_minute")
        require(hasLabel || hasOldTime) { "Укажи старое время будильника или его название, чтобы не заменить не тот будильник." }
        require(args.getInt("hour") in 0..23 && args.getInt("minute") in 0..59) { "Некорректное новое время будильника." }
        if (hasOldTime) require(args.getInt("old_hour") in 0..23 && args.getInt("old_minute") in 0..59) {
            "Некорректное старое время будильника."
        }
        val dismiss = dismissAlarmIntent(args)
        require(dismiss.resolveActivity(context.packageManager) != null) {
            "Системное приложение Часы не поддерживает удаление существующего будильника."
        }
        launchExternalActivity(context, dismiss)
        val label = args.optString("label").trim().ifBlank { args.optString("old_label").ifBlank { "Будильник Cade" } }
        val result = setAlarm(context, JSONObject().put("hour", args.getInt("hour"))
            .put("minute", args.getInt("minute")).put("label", label))
        return "Передал системным Часам команду отключить старый и установить новый будильник. $result"
    }

    fun detectWindowModeSupport(context: Context): Boolean {
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            context.packageManager.hasSystemFeature("android.software.freeform_window_management")
    }

    private fun launchExternalActivity(context: Context, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (detectWindowModeSupport(context)) {
            val metrics = context.resources.displayMetrics
            val width = (metrics.widthPixels * 0.78f).toInt().coerceAtLeast(480)
            val height = (metrics.heightPixels * 0.72f).toInt().coerceAtLeast(640)
            val left = ((metrics.widthPixels - width) / 2).coerceAtLeast(0)
            val top = ((metrics.heightPixels - height) / 3).coerceAtLeast(0)
            val bounds = Rect(left, top, left + width, top + height)
            val options = ActivityOptions.makeBasic().setLaunchBounds(bounds)
            context.startActivity(intent, options.toBundle())
            return true
        }
        context.startActivity(intent)
        return false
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
            launchExternalActivity(context, intent)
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
            launchExternalActivity(context, intent)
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

    private fun updateReminder(context: Context, args: JSONObject): String {
        val id = args.getString("id")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val reminders = JSONArray(prefs.getString("reminders", "[]"))
        for (i in 0 until reminders.length()) {
            val item = reminders.optJSONObject(i) ?: continue
            if (item.optString("id") != id) continue
            val at = if (args.has("at_epoch_ms")) args.getLong("at_epoch_ms") else item.optLong("at_epoch_ms")
            require(at > System.currentTimeMillis() + 1000L) { "Новое время напоминания должно быть в будущем." }
            val title = if (args.has("title")) args.getString("title").trim() else item.optString("title")
            val message = if (args.has("message")) args.getString("message").trim() else item.optString("message")
            require(title.isNotBlank()) { "Название напоминания не должно быть пустым." }
            item.put("title", title).put("message", message).put("at_epoch_ms", at)
            prefs.edit().putString("reminders", reminders.toString()).apply()
            ReminderScheduler.cancel(context, id)
            ReminderScheduler.schedule(context, id, title, message, at)
            return "Напоминание «$title» обновлено: ${DateFormat.format("dd.MM.yyyy HH:mm", Date(at))}."
        }
        return "Напоминание с ID $id не найдено."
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
        ensureCalendarPermissions(context)?.let { return it }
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
            put(CalendarContract.Events.EVENT_LOCATION, args.optString("location"))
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

    private fun ensureCalendarPermissions(context: Context): String? {
        val missing = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return null
        val activity = context as? Activity
            ?: return "Для изменения календаря нужны разрешения на чтение и запись. Открой Cade на экране и повтори запрос."
        activity.runOnUiThread {
            if (!activity.isFinishing) activity.requestPermissions(missing.toTypedArray(), REQUEST_WRITE_CALENDAR)
        }
        return "Android запросил разрешения на чтение и запись календаря. После выдачи разрешений повтори команду."
    }

    private fun loadCalendarEvent(context: Context, id: String): JSONObject? {
        val eventId = id.toLongOrNull() ?: return null
        val projection = arrayOf(
            CalendarContract.Events._ID, CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY, CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.RRULE, CalendarContract.Events.RDATE,
            CalendarContract.Events.EXRULE, CalendarContract.Events.EXDATE
        )
        return context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI, projection,
            "${CalendarContract.Events._ID}=? AND ${CalendarContract.Events.DELETED}=0",
            arrayOf(eventId.toString()), null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            JSONObject()
                .put("id", cursor.getLong(0))
                .put("title", cursor.getString(1).orEmpty())
                .put("start", cursor.getLong(2))
                .put("end", cursor.getLong(3))
                .put("all_day", cursor.getInt(4) != 0)
                .put("description", cursor.getString(5).orEmpty())
                .put("location", cursor.getString(6).orEmpty())
                .put("timezone", cursor.getString(7).orEmpty())
                .put("rrule", cursor.getString(8).orEmpty())
                .put("rdate", cursor.getString(9).orEmpty())
                .put("exrule", cursor.getString(10).orEmpty())
                .put("exdate", cursor.getString(11).orEmpty())
        }
    }

    private fun formatCalendarEvent(event: JSONObject): String {
        val start = event.optLong("start")
        return if (event.optBoolean("all_day")) {
            Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC).toLocalDate().toString() + ", весь день"
        } else DateFormat.format("dd.MM.yyyy HH:mm", Date(start)).toString()
    }

    private fun searchCalendarEvents(context: Context, args: JSONObject): String {
        ensurePermission(context, Manifest.permission.READ_CALENDAR, REQUEST_READ_CALENDAR, "чтение календаря")?.let { return it }
        val query = args.optString("query").trim()
        require(query.isNotBlank()) { "Укажи название или часть названия события." }
        val limit = args.optInt("limit", 30).coerceIn(1, 50)
        val projection = arrayOf(
            CalendarContract.Events._ID, CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY, CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.RRULE, CalendarContract.Events.RDATE
        )
        val rows = mutableListOf<String>()
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI, projection,
            "(${CalendarContract.Events.TITLE} LIKE ? OR ${CalendarContract.Events.DESCRIPTION} LIKE ? OR ${CalendarContract.Events.EVENT_LOCATION} LIKE ?) AND ${CalendarContract.Events.DELETED}=0",
            arrayOf("%$query%", "%$query%", "%$query%"),
            "${CalendarContract.Events.DTSTART} DESC"
        )?.use { cursor ->
            while (cursor.moveToNext() && rows.size < limit) {
                val event = JSONObject()
                    .put("id", cursor.getLong(0)).put("title", cursor.getString(1).orEmpty())
                    .put("start", cursor.getLong(2)).put("end", cursor.getLong(3))
                    .put("all_day", cursor.getInt(4) != 0).put("location", cursor.getString(5).orEmpty())
                val recurring = cursor.getString(6).orEmpty().isNotBlank() || cursor.getString(7).orEmpty().isNotBlank()
                rows += "ID: ${event.optString("id")}\n${event.optString("title")} — ${formatCalendarEvent(event)}" +
                    event.optString("location").takeIf { it.isNotBlank() }?.let { "\nМесто: $it" }.orEmpty() +
                    if (recurring) "\nПовторяется: выбери конкретную дату через список событий календаря." else ""
            }
        }
        return if (rows.isEmpty()) "События по запросу «$query» не найдены." else rows.joinToString("\n\n")
    }

    private fun isRecurringCalendarEvent(event: JSONObject): Boolean {
        return listOf("rrule", "rdate", "exrule", "exdate")
            .any { event.optString(it).isNotBlank() }
    }

    private fun openRecurringCalendarEvent(context: Context, id: String, event: JSONObject, args: JSONObject): String {
        val eventId = id.toLongOrNull() ?: return "Некорректный ID повторяющегося события."
        val begin = args.optLong("instance_begin_epoch_ms", event.optLong("start"))
        val end = args.optLong("instance_end_epoch_ms", event.optLong("end"))
        val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            putExtra(CalendarContract.EXTRA_EVENT_ID, eventId)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.optBoolean("all_day"))
        }
        return try {
            launchExternalActivity(context, intent)
            "Это повторяющееся событие. Открыл выбранное вхождение в системном календаре: там можно выбрать, изменить или удалить только это вхождение либо всю серию."
        } catch (_: android.content.ActivityNotFoundException) {
            openCalendar(context)
            "Это повторяющееся событие. Открыл календарь; найди запись и выбери, изменить или удалить одно вхождение либо всю серию."
        }
    }

    private fun updateCalendarEvent(context: Context, args: JSONObject): String {
        ensureCalendarPermissions(context)?.let { return it }
        val id = args.getString("id")
        val current = loadCalendarEvent(context, id) ?: return "Событие с ID $id не найдено."
        if (isRecurringCalendarEvent(current)) return openRecurringCalendarEvent(context, id, current, args)
        val values = ContentValues()
        if (args.has("title")) {
            val title = args.getString("title").trim()
            require(title.isNotBlank()) { "Название события не может быть пустым." }
            values.put(CalendarContract.Events.TITLE, title)
        }
        if (args.has("description")) values.put(CalendarContract.Events.DESCRIPTION, args.getString("description"))
        if (args.has("location")) values.put(CalendarContract.Events.EVENT_LOCATION, args.getString("location"))

        val changesTime = args.has("date") || args.has("start_epoch_ms") || args.has("end_epoch_ms") || args.has("all_day")
        if (changesTime) {
            val zone = ZoneId.systemDefault()
            val oldStart = current.optLong("start")
            val oldEnd = current.optLong("end")
            val oldAllDay = current.optBoolean("all_day")
            val date = if (args.has("date")) {
                try { LocalDate.parse(args.getString("date")) }
                catch (_: DateTimeParseException) { throw IllegalArgumentException("Дата должна быть в формате YYYY-MM-DD.") }
            } else if (oldAllDay) {
                Instant.ofEpochMilli(oldStart).atZone(ZoneOffset.UTC).toLocalDate()
            } else {
                Instant.ofEpochMilli(oldStart).atZone(zone).toLocalDate()
            }
            val allDay = args.optBoolean("all_day", oldAllDay)
            if (allDay) {
                values.put(CalendarContract.Events.DTSTART, date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                values.put(CalendarContract.Events.DTEND, date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                values.put(CalendarContract.Events.ALL_DAY, 1)
                values.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                val start = when {
                    args.has("start_epoch_ms") -> args.getLong("start_epoch_ms")
                    args.has("date") && !oldAllDay -> {
                        val localTime = Instant.ofEpochMilli(oldStart).atZone(zone).toLocalTime()
                        date.atTime(localTime).atZone(zone).toInstant().toEpochMilli()
                    }
                    args.has("date") -> date.atStartOfDay(zone).toInstant().toEpochMilli()
                    else -> oldStart
                }
                val duration = (oldEnd - oldStart).takeIf { it > 0L } ?: 3_600_000L
                val end = if (args.has("end_epoch_ms")) args.getLong("end_epoch_ms")
                    else if (args.has("start_epoch_ms") || args.has("date")) start + duration else oldEnd
                require(end > start) { "Время окончания должно быть позже начала." }
                values.put(CalendarContract.Events.DTSTART, start)
                values.put(CalendarContract.Events.DTEND, end)
                values.put(CalendarContract.Events.ALL_DAY, 0)
                values.put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
        }
        require(values.size() > 0) { "Не указано, что именно изменить." }
        val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id.toLong())
        val changed = context.contentResolver.update(uri, values, null, null)
        val newTitle = if (args.has("title")) args.optString("title") else current.optString("title")
        return if (changed > 0) "Событие «$newTitle» обновлено."
        else "Календарь не подтвердил изменение события с ID $id."
    }

    private fun deleteCalendarEvent(context: Context, args: JSONObject): String {
        ensureCalendarPermissions(context)?.let { return it }
        val id = args.getString("id")
        val event = loadCalendarEvent(context, id) ?: return "Событие с ID $id не найдено."
        if (isRecurringCalendarEvent(event)) return openRecurringCalendarEvent(context, id, event, args)
        val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id.toLong())
        val deleted = context.contentResolver.delete(uri, null, null)
        return if (deleted > 0) "Событие «${event.optString("title")}» удалено из календаря."
        else "Календарь не подтвердил удаление события с ID $id."
    }

    private fun openCalendar(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW).setData(CalendarContract.CONTENT_URI)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        require(intent.resolveActivity(context.packageManager) != null) { "На устройстве не найдено приложение календаря." }
        launchExternalActivity(context, intent)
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
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION
        )
        val instancesUri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(from.toString())
            .appendPath(to.toString())
            .build()
        val rows = mutableListOf<String>()
        context.contentResolver.query(
            instancesUri,
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
            val beginIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val endIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val titleIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val allDayIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
            val locationIndex = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
            while (cursor.moveToNext() && rows.size < limit) {
                val id = cursor.getLong(idIndex)
                val begin = cursor.getLong(beginIndex)
                val end = cursor.getLong(endIndex)
                val title = cursor.getString(titleIndex).orEmpty().ifBlank { "Без названия" }
                val allDay = cursor.getInt(allDayIndex) != 0
                val event = JSONObject().put("start", begin).put("all_day", allDay)
                val whenText = formatCalendarEvent(event)
                val location = cursor.getString(locationIndex).orEmpty()
                rows += "ID: $id\ninstance_begin_epoch_ms: $begin\ninstance_end_epoch_ms: $end\n$whenText: $title" +
                    location.takeIf { it.isNotBlank() }?.let { "\nМесто: $it" }.orEmpty()
            }
        }
        return if (rows.isEmpty()) "За выбранный период событий не найдено." else rows.joinToString("\n\n")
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

    private fun findFlashCameraId(manager: CameraManager): String? {
        val cameraIds = manager.cameraIdList
        return cameraIds.firstOrNull { id ->
            val characteristics = manager.getCameraCharacteristics(id)
            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cameraIds.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }

    private fun setTorch(context: Context, enabled: Boolean): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = findFlashCameraId(manager)
            ?: return "На этом смартфоне не найден управляемый светодиод вспышки."
        manager.setTorchMode(cameraId, enabled)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("torch_last_requested_state", enabled).apply()
        return if (enabled) "Фонарик включён." else "Фонарик выключен."
    }

    private fun getTorchStatus(context: Context): String {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = findFlashCameraId(manager)
            ?: return "На этом смартфоне не найден управляемый светодиод вспышки."
        var known = false
        var enabled = false
        val latch = CountDownLatch(1)
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, isEnabled: Boolean) {
                if (id == cameraId) {
                    enabled = isEnabled
                    known = true
                    latch.countDown()
                }
            }

            override fun onTorchModeUnavailable(id: String) {
                if (id == cameraId) latch.countDown()
            }
        }
        manager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
        try {
            latch.await(700, TimeUnit.MILLISECONDS)
        } finally {
            manager.unregisterTorchCallback(callback)
        }
        return if (known) {
            if (enabled) "Фонарик включён." else "Фонарик выключен."
        } else {
            "Состояние фонарика сейчас определить не удалось: вспышка может использоваться камерой."
        }
    }

    private fun audioStream(stream: String): Int = when (stream.lowercase()) {
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        "system" -> AudioManager.STREAM_SYSTEM
        "voice_call" -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    private fun audioStreamLabel(stream: String): String = when (stream.lowercase()) {
        "ring" -> "звонок"
        "alarm" -> "будильник"
        "notification" -> "уведомления"
        "system" -> "системные звуки"
        "voice_call" -> "голосовой вызов"
        else -> "мультимедиа"
    }

    private fun getVolume(context: Context, args: JSONObject): String {
        val streamName = args.optString("stream", "media")
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = audioStream(streamName)
        val current = audio.getStreamVolume(stream)
        val maximum = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        val percent = (current * 100f / maximum).roundToInt()
        return "Громкость «${audioStreamLabel(streamName)}»: $current из $maximum ($percent%)."
    }

    private fun setVolume(context: Context, args: JSONObject): String {
        val streamName = args.optString("stream", "media")
        val percent = args.getInt("percent")
        require(percent in 0..100) { "Громкость должна быть от 0 до 100 процентов." }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        require(!audio.isVolumeFixed) { "На устройстве установлена фиксированная громкость." }
        val stream = audioStream(streamName)
        val maximum = audio.getStreamMaxVolume(stream)
        val level = (maximum * percent / 100f).roundToInt().coerceIn(0, maximum)
        audio.setStreamVolume(stream, level, 0)
        return "Громкость «${audioStreamLabel(streamName)}» установлена на ${audio.getStreamVolume(stream)} из $maximum."
    }

    private fun adjustVolume(context: Context, args: JSONObject): String {
        val streamName = args.optString("stream", "media")
        val direction = args.getString("direction")
        require(direction == "up" || direction == "down") { "Направление должно быть up или down." }
        val steps = args.optInt("steps", 1).coerceIn(1, 10)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        require(!audio.isVolumeFixed) { "На устройстве установлена фиксированная громкость." }
        val stream = audioStream(streamName)
        repeat(steps) {
            audio.adjustStreamVolume(
                stream,
                if (direction == "up") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                0
            )
        }
        val maximum = audio.getStreamMaxVolume(stream)
        val current = audio.getStreamVolume(stream)
        return "Громкость «${audioStreamLabel(streamName)}»: $current из $maximum."
    }

    private fun getBrightness(context: Context): String {
        val resolver = context.contentResolver
        val value = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val mode = Settings.System.getInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        val modeText = if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) "автояркость включена" else "ручная яркость"
        val percent = if (value >= 0) (value * 100f / 255f).roundToInt() else -1
        return if (percent >= 0) "Яркость экрана: $percent% ($value/255); $modeText."
        else "Android не вернул текущее значение яркости."
    }

    private fun setBrightness(context: Context, args: JSONObject): String {
        val percent = args.getInt("percent")
        require(percent in 1..100) { "Яркость должна быть от 1 до 100 процентов." }
        if (!Settings.System.canWrite(context)) {
            return "Для изменения системной яркости нужен специальный доступ. Открой настройки Cade → «Разрешения и специальные доступы» → «Изменение системных настроек», разреши его и повтори команду. Можно открыть нужную страницу инструментом open_settings с section=brightness_permission."
        }
        val value = (percent * 255f / 100f).roundToInt().coerceIn(1, 255)
        val changed = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        require(changed) { "Android не подтвердил изменение яркости." }
        return "Яркость экрана установлена на $percent%."
    }

    private fun getLocation(context: Context): String {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            return "Нет разрешения на геолокацию. Разреши Cade доступ к местоположению в системных настройках приложения и повтори запрос."
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val lastKnown = manager.getProviders(true).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time } ?: return "Android пока не предоставил последнюю известную геопозицию. Включи геолокацию и попробуй снова."
        val ageMinutes = ((System.currentTimeMillis() - lastKnown.time).coerceAtLeast(0L) / 60_000L)
        val accuracy = if (lastKnown.hasAccuracy()) "точность около ${lastKnown.accuracy.roundToInt()} м" else "точность неизвестна"
        val permissionLabel = if (fine) "точная геопозиция" else "приблизительная геопозиция"
        return "Последняя известная геопозиция: ${lastKnown.latitude}, ${lastKnown.longitude}; $accuracy; возраст данных: $ageMinutes мин.; доступ: $permissionLabel. Это кэшированная позиция, не гарантированно текущая."
    }

    private fun getWifiStatus(context: Context): String {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivity.activeNetwork
        val caps = network?.let { connectivity.getNetworkCapabilities(it) }
        return when {
            caps == null -> "Активного сетевого подключения нет."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Сейчас телефон подключён через Wi-Fi."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Сейчас используется мобильная сеть."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Сейчас используется Ethernet."
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "Активно VPN-подключение; базовый транспорт не определён."
            else -> "Сетевое подключение активно."
        }
    }

    private fun openWifiPanel(context: Context): String {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return "Системная панель Wi-Fi недоступна на этом устройстве."
        }
        launchExternalActivity(context, intent)
        return "Открыл системную панель Wi-Fi. Подключение и переключение остаются под контролем пользователя."
    }

    private fun bluetoothAdapter(context: Context): BluetoothAdapter? {
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return null
        return manager.adapter
    }

    private fun bluetoothPermissionMissing(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED

    private fun getBluetoothStatus(context: Context): String {
        if (bluetoothPermissionMissing(context)) {
            return "Нет разрешения «Устройства поблизости» (BLUETOOTH_CONNECT). Разреши его в системных настройках Cade и повтори запрос."
        }
        val adapter = bluetoothAdapter(context) ?: return "На устройстве нет Bluetooth-адаптера."
        return when (adapter.state) {
            BluetoothAdapter.STATE_ON -> "Bluetooth включён."
            BluetoothAdapter.STATE_OFF -> "Bluetooth выключен."
            BluetoothAdapter.STATE_TURNING_ON -> "Bluetooth включается."
            BluetoothAdapter.STATE_TURNING_OFF -> "Bluetooth выключается."
            else -> "Состояние Bluetooth неизвестно."
        }
    }

    private fun requestBluetoothEnable(context: Context): String {
        if (bluetoothPermissionMissing(context)) {
            return "Для запроса включения Bluetooth нужно разрешение «Устройства поблизости» (BLUETOOTH_CONNECT). Разреши его в системных настройках Cade и повтори команду."
        }
        val adapter = bluetoothAdapter(context) ?: return "На устройстве нет Bluetooth-адаптера."
        if (adapter.isEnabled) return "Bluetooth уже включён."
        val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) return "Системный диалог включения Bluetooth недоступен."
        launchExternalActivity(context, intent)
        return "Передал Android запрос на включение Bluetooth. Подтверди его в системном диалоге."
    }

    private fun getDeviceInfo(): String =
        "Устройство: ${Build.MANUFACTURER} ${Build.MODEL}; бренд: ${Build.BRAND}; Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})."

    private fun getStorageStatus(context: Context): String {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        val total = stat.totalBytes
        val available = stat.availableBytes
        val used = (total - available).coerceAtLeast(0L)
        fun format(bytes: Long): String {
            val gib = bytes / (1024.0 * 1024.0 * 1024.0)
            return String.format(java.util.Locale.US, "%.1f ГБ", gib)
        }
        return "Внутреннее хранилище: свободно ${format(available)} из ${format(total)}; занято ${format(used)}."
    }

    private fun getPowerState(context: Context): String {
        val batteryIntent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return "Системные характеристики батареи сейчас недоступны."
        val temperature = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val voltage = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val powerSave = (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
        val plugText = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "сетевой адаптер"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "беспроводная зарядка"
            else -> "не подключён"
        }
        val parts = mutableListOf("питание: $plugText", "энергосбережение: ${if (powerSave) "включено" else "выключено"}")
        if (temperature >= 0) parts += "температура батареи: ${"%.1f".format(java.util.Locale.US, temperature / 10f)} °C"
        if (voltage > 0) parts += "напряжение: ${voltage} мВ"
        return parts.joinToString("; ") + "."
    }

    private fun openMap(context: Context, args: JSONObject): String {
        val query = args.optString("query").trim()
        val mapUri = if (query.isBlank()) {
            Uri.parse("geo:0,0")
        } else {
            Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        }
        val intent = Intent(Intent.ACTION_VIEW, mapUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) return "На устройстве не найдено картографическое приложение."
        launchExternalActivity(context, intent)
        return if (query.isBlank()) {
            "Открыл картографическое приложение."
        } else {
            "Открыл карту по запросу: $query."
        }
    }

    private fun searchWeb(context: Context, args: JSONObject): String {
        val query = args.getString("query").trim()
        require(query.isNotBlank()) { "Поисковый запрос пуст." }
        val intent = Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launchExternalActivity(context, intent)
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
            "permissions" -> android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            "brightness_permission" -> android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS
            "general" -> android.provider.Settings.ACTION_SETTINGS
            else -> throw IllegalArgumentException("Неизвестный раздел настроек.")
        }
        val settingsIntent = if (section == "permissions" || section == "brightness_permission") {
            Intent(action, Uri.parse("package:${context.packageName}"))
        } else Intent(action)
        launchExternalActivity(context, settingsIntent)
        return "Открыл раздел системных настроек: $section."
    }

    private fun openApp(context: Context, args: JSONObject): String {
        val packageName = args.getString("package_name").trim()
        require(packageName.isNotBlank()) { "Не указан package name." }
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return "Не могу открыть приложение '$packageName': оно не найдено или Android скрыл его из списка доступных приложений."
        val inWindow = launchExternalActivity(context, launch)
        return if (inWindow) "Передал Android запрос открыть приложение $packageName в отдельном окне; если само приложение не поддерживает изменение размера, система может развернуть его на весь экран." else "Запустил приложение $packageName."
    }

    private fun openCamera(context: Context): String {
        val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        require(intent.resolveActivity(context.packageManager) != null) { "На устройстве не найдено приложение камеры." }
        launchExternalActivity(context, intent)
        return "Открыл камеру. Сделать снимок и сохранить его может пользователь."
    }

    private fun shareText(context: Context, args: JSONObject): String {
        val text = args.getString("text")
        require(text.isNotBlank()) { "Нечего отправлять." }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        launchExternalActivity(context, Intent.createChooser(send, "Поделиться через Cade"))
        return "Открыл системное меню отправки текста."
    }
}
