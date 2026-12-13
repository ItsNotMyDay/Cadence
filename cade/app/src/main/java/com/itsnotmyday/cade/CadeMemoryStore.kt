package com.itsnotmyday.cade

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CadeConversationSummary(
    val id: String,
    val title: String,
    val preview: String,
    val updatedAt: Long
)

/**
 * Private, on-device conversation memory. Images are intentionally excluded.
 * Network transfer is performed by MainActivity only after separate sync consent.
 */
object CadeMemoryStore {
    private const val PREFS = "cade_memory"
    private const val KEY_CONVERSATIONS = "conversations"
    private const val MAX_CONVERSATIONS = 60
    private const val MAX_MESSAGES = 80

    fun loadConversation(context: Context, id: String): List<Pair<String, String>> {
        val chats = readChats(context)
        val chat = (0 until chats.length()).map { chats.optJSONObject(it) }
            .firstOrNull { it?.optString("id") == id } ?: return emptyList()
        val messages = chat.optJSONArray("messages") ?: return emptyList()
        return (0 until messages.length()).mapNotNull { index ->
            val item = messages.optJSONObject(index) ?: return@mapNotNull null
            val role = item.optString("role")
            val text = item.optString("text")
            if ((role == "user" || role == "assistant") && text.isNotBlank()) role to text else null
        }
    }

    fun listConversations(context: Context): List<CadeConversationSummary> {
        val chats = readChats(context)
        return (0 until chats.length()).mapNotNull { index ->
            val chat = chats.optJSONObject(index) ?: return@mapNotNull null
            val id = chat.optString("id")
            if (id.isBlank()) return@mapNotNull null
            val messages = chat.optJSONArray("messages") ?: JSONArray()
            val validMessages = (0 until messages.length()).mapNotNull { messageIndex ->
                val message = messages.optJSONObject(messageIndex) ?: return@mapNotNull null
                val role = message.optString("role")
                val text = message.optString("text").trim()
                if ((role == "user" || role == "assistant") && text.isNotBlank()) role to text else null
            }
            val firstUserMessage = validMessages.firstOrNull { it.first == "user" }?.second
            val explicitTitle = chat.optString("title").trim()
            val title = explicitTitle.takeIf { it.isNotBlank() }
                ?: firstUserMessage?.lineSequence()?.firstOrNull()?.take(64)
                ?: "Новый чат"
            val preview = validMessages.lastOrNull()?.second?.take(110).orEmpty()
            CadeConversationSummary(
                id = id,
                title = title,
                preview = preview,
                updatedAt = chat.optLong("updated_at")
            )
        }.sortedByDescending { it.updatedAt }
    }

    fun renameConversation(context: Context, id: String, title: String) {
        val chats = readChats(context)
        val output = JSONArray()
        for (i in 0 until chats.length()) {
            val item = chats.optJSONObject(i) ?: continue
            if (item.optString("id") == id) {
                item.put("title", title.trim().take(80))
                item.put("updated_at", System.currentTimeMillis())
            }
            output.put(item)
        }
        writeChats(context, output)
    }

    fun saveConversation(context: Context, id: String, messages: List<Pair<String, String>>) {
        if (messages.isEmpty()) return
        val chats = readChats(context)
        val output = JSONArray()
        var existingTitle = ""
        for (i in 0 until chats.length()) {
            val item = chats.optJSONObject(i) ?: continue
            if (item.optString("id") == id) {
                existingTitle = item.optString("title")
            } else {
                output.put(item)
            }
        }
        val stored = JSONArray()
        messages.takeLast(MAX_MESSAGES).forEach { (role, text) ->
            if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                stored.put(JSONObject().put("role", role).put("text", text.take(12000)))
            }
        }
        val saved = JSONObject()
            .put("id", id)
            .put("updated_at", System.currentTimeMillis())
            .put("messages", stored)
        if (existingTitle.isNotBlank()) saved.put("title", existingTitle)
        output.put(saved)
        writeChats(context, trim(output))
    }

    /** Snapshot contains text only; photos and active/incognito chats are never included. */
    fun exportSnapshot(context: Context): JSONObject =
        JSONObject().put("conversations", readChats(context))

    /** Merge remote records by id and updated_at; newer copy wins. */
    fun mergeSnapshot(context: Context, snapshot: JSONObject) {
        val incoming = snapshot.optJSONArray("conversations") ?: return
        val merged = LinkedHashMap<String, JSONObject>()
        val local = readChats(context)
        for (i in 0 until local.length()) {
            val item = local.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isNotBlank()) merged[id] = JSONObject(item.toString())
        }
        for (i in 0 until incoming.length()) {
            val item = incoming.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            val current = merged[id]
            if (current == null || item.optLong("updated_at") >= current.optLong("updated_at")) {
                val safeMessages = JSONArray()
                val source = item.optJSONArray("messages") ?: JSONArray()
                for (j in 0 until minOf(source.length(), MAX_MESSAGES)) {
                    val message = source.optJSONObject(j) ?: continue
                    val role = message.optString("role")
                    val text = message.optString("text")
                    if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                        safeMessages.put(JSONObject().put("role", role).put("text", text.take(12000)))
                    }
                }
                merged[id] = JSONObject()
                    .put("id", id)
                    .put("updated_at", item.optLong("updated_at", System.currentTimeMillis()))
                    .put("messages", safeMessages)
            }
        }
        val output = JSONArray()
        merged.values.sortedBy { it.optLong("updated_at") }.takeLast(MAX_CONVERSATIONS).forEach(output::put)
        writeChats(context, output)
    }

    fun deleteConversation(context: Context, id: String) {
        val chats = readChats(context)
        val output = JSONArray()
        for (i in 0 until chats.length()) {
            val item = chats.optJSONObject(i) ?: continue
            if (item.optString("id") != id) output.put(item)
        }
        writeChats(context, output)
    }

    fun findRelevant(context: Context, query: String, currentId: String, limit: Int = 5): String {
        val terms = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }.toSet()
        if (terms.isEmpty()) return ""
        val matches = mutableListOf<Pair<Int, String>>()
        val chats = readChats(context)
        for (i in 0 until chats.length()) {
            val chat = chats.optJSONObject(i) ?: continue
            if (chat.optString("id") == currentId) continue
            val messages = chat.optJSONArray("messages") ?: continue
            for (j in 0 until messages.length()) {
                val item = messages.optJSONObject(j) ?: continue
                val text = item.optString("text")
                val words = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).toSet()
                val score = terms.count { it in words }
                if (score > 0) matches.add(score to "${item.optString("role")}: ${text.take(900)}")
            }
        }
        return matches.sortedByDescending { it.first }.take(limit).joinToString("\n")
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_CONVERSATIONS).apply()
    }

    fun conversationCount(context: Context): Int = readChats(context).length()

    private fun trim(chats: JSONArray): JSONArray {
        val result = JSONArray()
        val start = (chats.length() - MAX_CONVERSATIONS).coerceAtLeast(0)
        for (i in start until chats.length()) result.put(chats.getJSONObject(i))
        return result
    }

    private fun writeChats(context: Context, chats: JSONArray) {
        prefs(context).edit().putString(KEY_CONVERSATIONS, chats.toString()).apply()
    }

    private fun readChats(context: Context): JSONArray =
        runCatching { JSONArray(prefs(context).getString(KEY_CONVERSATIONS, "[]")) }.getOrElse { JSONArray() }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
