package com.itsnotmyday.cade

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ModelTransferProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long?
) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0L }?.let {
            (bytesDownloaded.toFloat() / it.toFloat()).coerceIn(0f, 1f)
        }
}

object LocalModelStore {
    private const val DIRECTORY_NAME = "local-models"
    private const val MODEL_FILE_NAME = "functiongemma.litertlm"
    private const val MAX_MODEL_BYTES = 2L * 1024L * 1024L * 1024L
    private const val MIN_MODEL_BYTES = 1024L * 1024L
    const val PREFS_NAME = "cade_local_router"
    const val KEY_ENABLED = "enabled"
    private const val KEY_MODEL_INSTALLED_AT = "model_installed_at"
    private const val KEY_MODEL_SOURCE = "model_source"

    fun modelFile(context: Context): File =
        File(File(context.filesDir, DIRECTORY_NAME), MODEL_FILE_NAME)

    fun modelPath(context: Context): String? =
        modelFile(context).takeIf { it.isFile && it.length() >= MIN_MODEL_BYTES }?.absolutePath

    fun isInstalled(context: Context): Boolean = modelPath(context) != null

    fun modelSizeBytes(context: Context): Long =
        modelFile(context).takeIf { it.isFile }?.length() ?: 0L

    fun modelStatus(context: Context): String {
        val file = modelFile(context)
        if (!file.isFile || file.length() < MIN_MODEL_BYTES) return "Модель не установлена"
        val mb = file.length() / (1024.0 * 1024.0)
        val installedAt = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_MODEL_INSTALLED_AT, 0L)
        val date = if (installedAt > 0L) {
            java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(installedAt))
        } else "дата неизвестна"
        return "FunctionGemma установлена · %.0f МБ · %s".format(java.util.Locale.getDefault(), mb, date)
    }

    suspend fun importModel(
        context: Context,
        uri: Uri,
        onProgress: (ModelTransferProgress) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri)
        require(displayName.substringBefore('?').endsWith(".litertlm", ignoreCase = true)) {
            "Нужен готовый файл модели с расширением .litertlm. Исходный .safetensors нельзя открыть напрямую."
        }
        val directory = modelDirectory(context)
        val target = modelFile(context)
        val temp = File(directory, "$MODEL_FILE_NAME.importing")
        temp.delete()

        val available = StatFs(context.filesDir.absolutePath).availableBytes
        require(available > MIN_MODEL_BYTES) { "Недостаточно свободного места для импорта модели." }

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Android не смог открыть выбранный файл.")
            input.use { source ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                    var copied = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        copied += read
                        require(copied <= MAX_MODEL_BYTES) { "Размер модели превышает допустимые 2 ГБ." }
                        output.write(buffer, 0, read)
                        onProgress(ModelTransferProgress(copied, null))
                    }
                    output.fd.sync()
                    require(copied >= MIN_MODEL_BYTES) { "Выбранный файл слишком маленький или пустой." }
                }
            }
            commitModel(context, temp, target, "import:$displayName")
            target
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    suspend fun downloadModel(
        context: Context,
        httpsUrl: String,
        accessToken: String = "",
        onProgress: (ModelTransferProgress) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val url = httpsUrl.trim()
        val parsed = Uri.parse(url)
        require(parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) {
            "Для загрузки модели используй полный HTTPS URL."
        }
        require(parsed.path.orEmpty().endsWith(".litertlm", ignoreCase = true)) {
            "URL должен указывать непосредственно на файл .litertlm. Ссылки на .safetensors не поддерживаются."
        }

        val directory = modelDirectory(context)
        val target = modelFile(context)
        val temp = File(directory, "$MODEL_FILE_NAME.downloading")
        temp.delete()

        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val request = Request.Builder().url(url).apply {
            if (accessToken.isNotBlank()) header("Authorization", "Bearer ${accessToken.trim()}")
        }.get().build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val detail = response.body?.string().orEmpty().take(300)
                    error("Сервер загрузки вернул HTTP ${response.code}. ${detail}")
                }
                val body = response.body ?: error("Сервер вернул пустой файл.")
                val total = body.contentLength().takeIf { it > 0L }
                if (total != null) {
                    require(total <= MAX_MODEL_BYTES) { "Размер модели превышает допустимые 2 ГБ." }
                    val free = StatFs(context.filesDir.absolutePath).availableBytes
                    require(total + 64L * 1024L * 1024L < free) {
                        "Недостаточно свободного места. Нужно примерно ${total / (1024 * 1024)} МБ плюс запас."
                    }
                }
                body.byteStream().use { source ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                        var copied = 0L
                        while (true) {
                            val read = source.read(buffer)
                            if (read < 0) break
                            copied += read
                            require(copied <= MAX_MODEL_BYTES) { "Размер модели превышает допустимые 2 ГБ." }
                            output.write(buffer, 0, read)
                            onProgress(ModelTransferProgress(copied, total))
                        }
                        output.fd.sync()
                        require(copied >= MIN_MODEL_BYTES) {
                            "Загруженный файл слишком маленький. Проверь ссылку и доступ к модели."
                        }
                        if (total != null) require(copied == total) {
                            "Загрузка прервалась: получено ${copied / (1024 * 1024)} из ${total / (1024 * 1024)} МБ."
                        }
                    }
                }
            }
            commitModel(context, temp, target, "download:${parsed.host}")
            target
        } catch (error: Throwable) {
            temp.delete()
            throw error
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    suspend fun removeModel(context: Context) = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, DIRECTORY_NAME)
        directory.listFiles()?.forEach { it.deleteRecursively() }
        File(context.cacheDir, "litertlm-cache").deleteRecursively()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_MODEL_INSTALLED_AT)
            .remove(KEY_MODEL_SOURCE)
            .apply()
    }

    private fun modelDirectory(context: Context): File =
        File(context.filesDir, DIRECTORY_NAME).apply {
            if (!exists() && !mkdirs()) error("Не удалось создать каталог локальной модели.")
        }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index)
            }
        }
        return name ?: uri.lastPathSegment.orEmpty()
    }

    private fun commitModel(context: Context, temp: File, target: File, source: String) {
        require(temp.isFile && temp.length() >= MIN_MODEL_BYTES) { "Файл модели не прошёл базовую проверку размера." }
        File(context.cacheDir, "litertlm-cache").deleteRecursively()
        if (target.exists() && !target.delete()) error("Не удалось заменить предыдущую модель.")
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_MODEL_INSTALLED_AT, System.currentTimeMillis())
            .putString(KEY_MODEL_SOURCE, source)
            .apply()
    }
}
