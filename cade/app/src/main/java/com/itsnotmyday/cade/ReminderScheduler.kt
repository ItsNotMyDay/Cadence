package com.itsnotmyday.cade

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray

private const val REMINDER_PREFS = "cade_local_tools"
private const val REMINDER_CHANNEL = "cade_reminders"
private const val ALARM_CHANNEL = "cade_alarms"

object ReminderScheduler {
    fun schedule(context: Context, id: String, title: String, message: String, atMillis: Long) {
        scheduleInternal(context, id, title, message, atMillis, "reminder", exact = false)
    }

    fun scheduleExact(context: Context, id: String, title: String, message: String, atMillis: Long, kind: String) {
        scheduleInternal(context, id, title, message, atMillis, kind, exact = true)
    }

    private fun scheduleInternal(
        context: Context, id: String, title: String, message: String,
        atMillis: Long, kind: String, exact: Boolean
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (exact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            throw SecurityException("Для точного фонового срабатывания включи для Cade доступ «Будильники и напоминания».")
        }
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_FIRE
            putExtra(ReminderReceiver.EXTRA_ID, id)
            putExtra(ReminderReceiver.EXTRA_TITLE, title)
            putExtra(ReminderReceiver.EXTRA_MESSAGE, message)
            putExtra(ReminderReceiver.EXTRA_KIND, kind)
        }
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (exact) alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
        else alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
    }

    fun cancel(context: Context, id: String) {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_FIRE
            putExtra(ReminderReceiver.EXTRA_ID, id)
        }
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pending != null) {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
            pending.cancel()
        }
    }

    fun cancelAll(context: Context) {
        val reminders = JSONArray(context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
            .getString("reminders", "[]"))
        for (i in 0 until reminders.length()) {
            val item = reminders.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isNotBlank()) cancel(context, id)
        }
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    fun rescheduleAll(context: Context) {
        val reminders = JSONArray(context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
            .getString("reminders", "[]"))
        val now = System.currentTimeMillis()
        for (i in 0 until reminders.length()) {
            val item = reminders.optJSONObject(i) ?: continue
            val at = item.optLong("at_epoch_ms")
            if (at > now) {
                val id = item.optString("id")
                val title = item.optString("title")
                val message = item.optString("message")
                if (item.optBoolean("exact", false)) {
                    runCatching { scheduleExact(context, id, title, message, at, item.optString("kind", "alarm")) }
                        .onFailure { schedule(context, id, title, message, at) }
                } else schedule(context, id, title, message, at)
            }
        }
    }

    fun remove(context: Context, id: String) {
        val prefs = context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
        val old = JSONArray(prefs.getString("reminders", "[]"))
        val updated = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("id") != id) updated.put(item)
        }
        prefs.edit().putString("reminders", updated.toString()).apply()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Напоминание Cade" }
        val message = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val kind = intent.getStringExtra(EXTRA_KIND).orEmpty()
        val isAlarm = kind == "alarm" || kind == "timer"
        val channelId = if (isAlarm) ALARM_CHANNEL else REMINDER_CHANNEL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                REMINDER_CHANNEL, "Напоминания Cade", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Локальные напоминания и сроки задач" })
            if (isAlarm) {
                manager.createNotificationChannel(NotificationChannel(
                    ALARM_CHANNEL, "Будильники и таймеры Cade", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Фоновые будильники и таймеры"
                    enableVibration(true)
                    setSound(
                        android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM),
                        android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build()
                    )
                })
            }
        }
        val openApp = PendingIntent.getActivity(
            context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(if (isAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (isAlarm) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setDefaults(if (isAlarm) NotificationCompat.DEFAULT_VIBRATE else NotificationCompat.DEFAULT_ALL)
            .setContentTitle(title)
            .setContentText(message.ifBlank { "Пора вернуться к запланированному делу." })
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        if (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            manager.notify(id.hashCode(), notification)
        }
        ReminderScheduler.remove(context, id)
    }

    companion object {
        const val ACTION_FIRE = "com.itsnotmyday.cade.ACTION_REMINDER"
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_TITLE = "reminder_title"
        const val EXTRA_MESSAGE = "reminder_message"
        const val EXTRA_KIND = "reminder_kind"
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            ReminderScheduler.rescheduleAll(context)
        }
    }
}
