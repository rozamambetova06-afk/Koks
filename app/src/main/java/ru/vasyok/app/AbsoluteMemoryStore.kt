package ru.vasyok.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Small local memory store for user-approved facts, goals and project notes. */
class AbsoluteMemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("absolute_memory", Context.MODE_PRIVATE)

    @Synchronized
    fun add(category: String, text: String): String {
        require(category in setOf("fact", "goal", "preference", "project", "task")) { "Неизвестная категория памяти." }
        val value = text.trim()
        require(value.isNotBlank() && value.length <= 2000) { "Запись памяти должна содержать от 1 до 2000 символов." }
        val items = readAll()
        val id = UUID.randomUUID().toString()
        items.put(JSONObject().put("id", id).put("category", category)
            .put("text", value).put("created_at", System.currentTimeMillis()))
        while (items.length() > 200) items.remove(0)
        prefs.edit().putString("items", items.toString()).apply()
        return id
    }

    @Synchronized
    fun list(category: String? = null): JSONArray {
        val all = readAll()
        if (category.isNullOrBlank()) return all
        val filtered = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("category") == category) filtered.put(item)
        }
        return filtered
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val all = readAll()
        val kept = JSONArray()
        var removed = false
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optString("id") == id) removed = true else kept.put(item)
        }
        if (removed) prefs.edit().putString("items", kept.toString()).apply()
        return removed
    }

    @Synchronized
    fun clear() { prefs.edit().remove("items").apply() }

    private fun readAll(): JSONArray = try {
        JSONArray(prefs.getString("items", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }
}
