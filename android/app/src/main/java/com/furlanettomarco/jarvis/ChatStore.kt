package com.furlanettomarco.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(
    val id: Long,
    val author: Author,
    val text: String,
) {
    enum class Author { USER, JARVIS }
}

class ChatStore(context: Context) {
    private val preferences = context.getSharedPreferences("jarvis_chat", Context.MODE_PRIVATE)
    private val key = "messages"

    fun load(): List<ChatMessage> = runCatching {
        val array = JSONArray(preferences.getString(key, "[]"))
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    ChatMessage(
                        id = item.getLong("id"),
                        author = ChatMessage.Author.valueOf(item.getString("author")),
                        text = item.getString("text"),
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun save(messages: List<ChatMessage>) {
        val array = JSONArray()
        messages.forEach { message ->
            array.put(
                JSONObject()
                    .put("id", message.id)
                    .put("author", message.author.name)
                    .put("text", message.text)
            )
        }
        preferences.edit().putString(key, array.toString()).apply()
    }
}
