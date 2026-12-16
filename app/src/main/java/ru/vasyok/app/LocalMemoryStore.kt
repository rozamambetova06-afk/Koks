package ru.vasyok.app

import android.content.Context

/** User-editable long-term notes stored locally on the device. */
object LocalMemoryStore {
    private const val PREFS = "absolute_local_memory"
    private const val KEY = "memory_notes"
    fun read(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
    fun save(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value.trim().take(20000)).apply()
    }
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
