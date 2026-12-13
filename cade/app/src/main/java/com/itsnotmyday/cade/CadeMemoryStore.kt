package com.itsnotmyday.cade

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Private, on-device conversation memory. Nothing is uploaded by this class.
 * Images are intentionally excluded from persistent storage.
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

    fun saveConversation(context: Context, id: String, messages: List<Pair<String, String>>) {
        if (messages.isEmpty()) return
        val chats = readChats(context)
        val output = JSONArray()
        for (i in 0 until chats.length()) {
            val item = chats.optJSONObject(i) ?: continue
            if (item.optString("id") != id) output.put(item)
        }
        val stored = JSONArray()
        messages.takeLast(MAX_MESSAGES).forEach { (role, text) ->
            if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                stored.put(JSONObject().put("role", role).put("text", text.take(12000)))
            }
        }
        output.put(JSONObject().put("id", id).put("updated_at", System.currentTimeMillis()).put("messages", stored))
        val trimmed = JSONArray()
        val start = (output.length() - MAX_CONVERSATIONS).coerceAtLeast(0)
        for (i in start until output.length()) trimmed.put(output.getJSONObject(i))
        prefs(context).edit().putString(KEY_CONVERSATIONS, trimmed.toString()).apply()
    }

    fun deleteConversation(context: Context, id: String) {
        val chats = readChats(context)
        val output = JSONArray()
        for (i in 0 until chats.length()) {
            val item = chats.optJSONObject(i) ?: continue
            if (item.optString("id") != id) output.put(item)
        }
        prefs(context).edit().putString(KEY_CONVERSATIONS, output.toString()).apply()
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
        return matches.sortedByDescending { it.first }.take(limit).joinToString("\\n")
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_CONVERSATIONS).apply()
    }

    fun conversationCount(context: Context): Int = readChats(context).length()

    private fun readChats(context: Context): JSONArray =
        runCatching { JSONArray(prefs(context).getString(KEY_CONVERSATIONS, "[]")) }.getOrElse { JSONArray() }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
