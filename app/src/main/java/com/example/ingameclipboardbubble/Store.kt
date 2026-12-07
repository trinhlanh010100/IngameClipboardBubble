package com.example.ingameclipboardbubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CollectionBatch(
    val id: Long,
    val target: Int,
    val names: List<String>,
    val status: String,
    val createdAt: Long
)

data class CollectionResult(
    val received: Int,
    val added: Int,
    val duplicates: Int,
    val count: Int,
    val target: Int,
    val completed: Boolean,
    val hasActiveBatch: Boolean
)

object Store {
    private const val PREFS = "ingame_clipboard_store"
    private const val KEY_NAMES = "names_json"
    private const val KEY_BATCHES = "batches_json"
    private const val KEY_ACTIVE_ID = "active_batch_id"

    const val BATCH_COLLECTING = "collecting"
    const val BATCH_PAUSED = "paused"
    const val BATCH_COMPLETED = "completed"
    const val BATCH_IMPORTED = "imported"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun getNames(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_NAMES, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            List(array.length()) { index -> array.getString(index) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Exact string comparison only. No trimming, case folding or Unicode normalization. */
    @Synchronized
    fun addName(context: Context, value: String): Boolean {
        if (value.isEmpty()) return false
        val names = getNames(context)
        if (names.any { it == value }) return false
        val updated = JSONArray()
        names.forEach { updated.put(it) }
        updated.put(value)
        return prefs(context).edit().putString(KEY_NAMES, updated.toString()).commit()
    }

    @Synchronized
    fun deleteName(context: Context, index: Int) {
        val names = getNames(context).toMutableList()
        if (index !in names.indices) return
        names.removeAt(index)
        val array = JSONArray()
        names.forEach { array.put(it) }
        prefs(context).edit().putString(KEY_NAMES, array.toString()).commit()
    }

    @Synchronized
    fun getBatches(context: Context): List<CollectionBatch> {
        val raw = prefs(context).getString(KEY_BATCHES, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                val namesJson = item.optJSONArray("names") ?: JSONArray()
                CollectionBatch(
                    id = item.optLong("id"),
                    target = item.optInt("target", 5),
                    names = List(namesJson.length()) { n -> namesJson.getString(n) },
                    status = item.optString("status", BATCH_PAUSED),
                    createdAt = item.optLong("createdAt")
                )
            }.sortedBy { it.createdAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun getActiveBatch(context: Context): CollectionBatch? =
        getBatches(context).lastOrNull { it.status == BATCH_COLLECTING }

    @Synchronized
    fun getDisplayBatch(context: Context): CollectionBatch? =
        getBatches(context).lastOrNull { it.status != BATCH_IMPORTED }

    @Synchronized
    fun createBatch(context: Context, target: Int): Boolean {
        if (target !in 1..500 || getActiveBatch(context) != null) return false
        val batches = getBatches(context).toMutableList()
        val batch = CollectionBatch(
            id = System.currentTimeMillis(),
            target = target,
            names = emptyList(),
            status = BATCH_COLLECTING,
            createdAt = System.currentTimeMillis()
        )
        batches.add(batch)
        return saveBatches(context, batches)
    }

    @Synchronized
    fun collectText(context: Context, rawText: String): CollectionResult {
        val active = getActiveBatch(context)
            ?: return CollectionResult(0, 0, 0, 0, 0, false, false)

        // Android clipboard may contain several copied names separated by line breaks.
        // Keep each line exactly as received; only discard truly empty lines.
        val values = rawText.split(Regex("\\r\\n|\\n|\\r")).filter { it.isNotEmpty() }
        val mainNames = getNames(context)
        val batches = getBatches(context).toMutableList()
        val index = batches.indexOfFirst { it.id == active.id }
        if (index < 0) return CollectionResult(0, 0, 0, active.names.size, active.target, false, false)

        val current = batches[index].names.toMutableList()
        var added = 0
        var duplicates = 0
        for (value in values) {
            if (current.any { it == value } || mainNames.any { it == value }) {
                duplicates++
            } else if (current.size < active.target) {
                current.add(value)
                added++
            }
        }

        val completed = current.size >= active.target
        batches[index] = active.copy(
            names = current,
            status = if (completed) BATCH_COMPLETED else BATCH_COLLECTING
        )
        if (!saveBatches(context, batches)) {
            return CollectionResult(values.size, 0, 0, active.names.size, active.target, false, false)
        }
        return CollectionResult(
            received = values.size,
            added = added,
            duplicates = duplicates,
            count = current.size,
            target = active.target,
            completed = completed,
            hasActiveBatch = true
        )
    }

    @Synchronized
    fun pauseBatch(context: Context, id: Long): Boolean =
        updateBatch(context, id) { it.copy(status = BATCH_PAUSED) }

    @Synchronized
    fun resumeBatch(context: Context, id: Long): Boolean {
        if (getActiveBatch(context) != null) return false
        return updateBatch(context, id) { it.copy(status = BATCH_COLLECTING) }
    }

    @Synchronized
    fun completeBatchEarly(context: Context, id: Long): Boolean =
        updateBatch(context, id) { it.copy(status = BATCH_COMPLETED) }

    @Synchronized
    fun importBatch(context: Context, id: Long): Int {
        val batch = getBatches(context).firstOrNull { it.id == id } ?: return 0
        if (batch.status == BATCH_IMPORTED || batch.names.isEmpty()) return 0
        val names = getNames(context).toMutableList()
        var added = 0
        batch.names.forEach { value ->
            if (names.none { it == value }) {
                names.add(value)
                added++
            }
        }
        val array = JSONArray()
        names.forEach { array.put(it) }
        if (!prefs(context).edit().putString(KEY_NAMES, array.toString()).commit()) return 0
        updateBatch(context, id) { it.copy(status = BATCH_IMPORTED) }
        return added
    }

    @Synchronized
    fun deleteBatch(context: Context, id: Long): Boolean {
        val batches = getBatches(context).filterNot { it.id == id }
        return saveBatches(context, batches)
    }

    private fun updateBatch(
        context: Context,
        id: Long,
        transform: (CollectionBatch) -> CollectionBatch
    ): Boolean {
        val batches = getBatches(context).toMutableList()
        val index = batches.indexOfFirst { it.id == id }
        if (index < 0) return false
        batches[index] = transform(batches[index])
        return saveBatches(context, batches)
    }

    private fun saveBatches(context: Context, batches: List<CollectionBatch>): Boolean {
        val array = JSONArray()
        batches.forEach { batch ->
            val names = JSONArray()
            batch.names.forEach { names.put(it) }
            array.put(JSONObject().apply {
                put("id", batch.id)
                put("target", batch.target)
                put("names", names)
                put("status", batch.status)
                put("createdAt", batch.createdAt)
            })
        }
        return prefs(context).edit().putString(KEY_BATCHES, array.toString()).commit()
    }
}
