package com.example.ingameclipboardbubble

import android.content.Context
import org.json.JSONArray

object Store {
    private const val PREFS = "ingame_clipboard_store"
    private const val KEY_NAMES = "names_json"

    @Synchronized
    fun getNames(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_NAMES, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            List(array.length()) { index -> array.getString(index) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Compares exact Kotlin strings. No trim(), case folding or Unicode normalization.
     * Returns true only when a new, non-empty clipboard value was stored.
     */
    @Synchronized
    fun addName(context: Context, value: String): Boolean {
        if (value.isEmpty()) return false
        val names = getNames(context)
        if (names.any { it == value }) return false
        val updated = JSONArray()
        names.forEach { updated.put(it) }
        updated.put(value)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NAMES, updated.toString())
            .commit()
    }

    @Synchronized
    fun deleteName(context: Context, index: Int) {
        val names = getNames(context).toMutableList()
        if (index !in names.indices) return
        names.removeAt(index)
        val array = JSONArray()
        names.forEach { array.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_NAMES, array.toString()).commit()
    }
}
