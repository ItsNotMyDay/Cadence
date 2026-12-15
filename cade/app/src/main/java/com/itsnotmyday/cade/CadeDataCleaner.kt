package com.itsnotmyday.cade

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.json.JSONArray

/**
 * Removes data owned by Cade without touching Android system data or user content.
 */
object CadeDataCleaner {
    fun clearLocal(context: Context) {
        context.stopService(Intent(context, WakeWordService::class.java))
        ReminderScheduler.cancelAll(context)
        context.getSystemService(NotificationManager::class.java).apply {
            cancelAll()
            deleteNotificationChannel("cade_reminders")
            deleteNotificationChannel("cade_voice")
        }

        listOf("cade", "cade_local_tools", "cade_local_router", "cade_memory").forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }

        context.databaseList().forEach(context::deleteDatabase)
        clearDirectory(context.filesDir)
        clearDirectory(context.cacheDir)
        context.noBackupFilesDir?.let(::clearDirectory)
        context.externalCacheDir?.let(::clearDirectory)
        context.getExternalFilesDir(null)?.let(::clearDirectory)
    }

    private fun clearDirectory(directory: java.io.File) {
        directory.listFiles()?.forEach { it.deleteRecursively() }
    }
}
