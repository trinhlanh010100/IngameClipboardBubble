package com.example.ingameclipboardbubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class IcbName(
    val id: String,
    val value: String,
    val groupId: String,
    val createdAt: Long,
    val favorite: Boolean = false,
    val note: String = "",
    val pinned: Boolean = false,
    val nickname: String = "",
    val originalText: String = value
)

data class IcbGroup(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
    val icon: String = "📁",
    val color: String = "#356AE6",
    val logoUri: String = "",
    val parentId: String? = null
)

data class IcbImportPreview(
    val groups: List<IcbGroup>,
    val entries: List<IcbName>,
    val recent: List<IcbRecent> = emptyList(),
    val trash: List<IcbName> = emptyList()
)

data class IcbImportResult(
    val selectedCount: Int,
    val addedCount: Int,
    val duplicateCount: Int,
    val persisted: Boolean
)

data class IcbRecent(
    val value: String,
    val time: Long,
    val result: String,
    val id: String = UUID.randomUUID().toString(),
    val detail: String = ""
)

object Store {
    private const val PREFS = "ingame_clipboard_store"
    private const val KEY_NAMES = "names_json" // V1 compatibility
    private const val KEY_STATE = "state_json"
    private const val KEY_UNDO = "undo_json"
    private const val KEY_REDO = "redo_json"
    private const val KEY_AUTO_BACKUPS = "automatic_backups_json"
    private const val KEY_DEFAULT_CAPTURE_GROUP = "default_capture_group_id"
    private const val UNDO_LIMIT = 80
    private const val RECENT_LIMIT = 100
    const val UNCATEGORIZED_ID = "uncategorized"
    private const val UNCATEGORIZED = UNCATEGORIZED_ID

    internal fun gameNameDuplicateIndex(
        entries: List<IcbName>, exactValue: String, allowDuplicate: Boolean
    ): Int = if (allowDuplicate) -1 else entries.indexOfFirst { it.value == exactValue }

    internal fun groupSubtreeIds(groups: List<IcbGroup>, rootId: String): Set<String> {
        val childrenByParent = groups.groupBy { it.parentId }
        val result = linkedSetOf<String>()
        val pending = java.util.ArrayDeque<String>()
        pending.add(rootId)
        while (pending.isNotEmpty()) {
            val id = pending.removeFirst()
            if (result.add(id)) childrenByParent[id].orEmpty().forEach { pending.addLast(it.id) }
        }
        return result
    }

    internal fun isGroupSelectionComplete(
        groups: List<IcbGroup>,
        entries: List<IcbName>,
        selectedGroupIds: Set<String>,
        selectedEntryIds: Set<String>,
        rootId: String
    ): Boolean {
        val subtree = groupSubtreeIds(groups, rootId)
        return subtree.all { it in selectedGroupIds } &&
            entries.filter { it.groupId in subtree }.all { it.id in selectedEntryIds }
    }

    internal fun selectedGroupsWithAncestors(groups: List<IcbGroup>, selectedIds: Set<String>): Set<String> {
        val byId = groups.associateBy { it.id }
        val result = linkedSetOf<String>()
        selectedIds.forEach { id ->
            var current = byId[id]
            while (current != null && result.add(current.id)) current = current.parentId?.let { byId[it] }
        }
        return result
    }

    private fun groupKey(parentId: String?, name: String): String =
        (parentId ?: "") + "\u0000" + name.lowercase(java.util.Locale.ROOT)

    internal fun mergeTrashEntries(existing: List<IcbName>, incoming: List<IcbName>): List<IcbName> {
        val knownIds = existing.mapTo(HashSet()) { it.id }
        val knownContent = existing.mapTo(HashSet()) { it.copy(id = "") }
        val additions = mutableListOf<IcbName>()
        incoming.forEach { item ->
            // Ignore a previously imported copy even if an earlier ID collision
            // required assigning it a new local ID.
            if (!knownContent.add(item.copy(id = ""))) return@forEach
            val safeId = if (knownIds.add(item.id)) item.id else {
                var generated: String
                do { generated = UUID.randomUUID().toString() } while (!knownIds.add(generated))
                generated
            }
            additions.add(item.copy(id = safeId))
        }
        return additions
    }

    private data class State(
        val names: MutableList<IcbName> = mutableListOf(),
        val groups: MutableList<IcbGroup> = mutableListOf(),
        val recent: MutableList<IcbRecent> = mutableListOf(),
        val trash: MutableList<IcbName> = mutableListOf()
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val KEY_CAPTURE_REVISION = "capture_visibility_revision"

    /**
     * Persist a successful clipboard capture so UI surfaces can recover even
     * when Android stops an Activity and its transient broadcast receiver.
     */
    @Synchronized fun markCaptureForVisibility(context: Context) {
        val p = prefs(context)
        val next = p.getLong(KEY_CAPTURE_REVISION, 0L) + 1L
        p.edit().putLong(KEY_CAPTURE_REVISION, next).commit()
    }

    /**
     * Each surface tracks its own last-seen revision. Returns true exactly
     * when that surface has missed one or more successful capture events.
     */
    @Synchronized fun consumeCaptureVisibilityChange(context: Context, surface: String): Boolean {
        require(surface == "main" || surface == "quick") { "Unknown ICB UI surface." }
        val p = prefs(context)
        val revision = p.getLong(KEY_CAPTURE_REVISION, 0L)
        val seenKey = "capture_visibility_seen_$surface"
        val previous = p.getLong(seenKey, 0L)
        if (revision == previous) return false
        return p.edit().putLong(seenKey, revision).commit()
    }

    private fun encode(state: State): String {
        val root = JSONObject()
        root.put("schemaVersion", 6)
        root.put("names", JSONArray().apply {
            state.names.forEach { put(JSONObject().apply {
                put("id", it.id); put("value", it.value)
                put("groupId", it.groupId); put("createdAt", it.createdAt)
                put("favorite", it.favorite); put("note", it.note); put("pinned", it.pinned); put("nickname", it.nickname); put("originalText", it.originalText)
            }) }
        })
        root.put("groups", JSONArray().apply {
            state.groups.forEach { put(JSONObject().apply {
                put("id", it.id); put("name", it.name); put("isDefault", false)
                put("icon", it.icon); put("color", it.color); put("logoUri", it.logoUri); put("parentId", it.parentId ?: JSONObject.NULL)
            }) }
        })
        root.put("recent", JSONArray().apply {
            state.recent.forEach { put(JSONObject().apply {
                put("id", it.id); put("value", it.value); put("time", it.time); put("result", it.result); put("detail", it.detail)
            }) }
        })
        root.put("trash", JSONArray().apply {
            state.trash.forEach { put(JSONObject().apply {
                put("id", it.id); put("value", it.value)
                put("groupId", it.groupId); put("createdAt", it.createdAt)
                put("favorite", it.favorite); put("note", it.note); put("pinned", it.pinned); put("nickname", it.nickname); put("originalText", it.originalText)
            }) }
        })
        return root.toString()
    }

    private fun decode(raw: String): State {
        // Never turn malformed input into an empty backup: that can make a broken
        // import look valid and can silently replace or merge zero records.
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("Tệp JSON rỗng.")
        val legacyArray: JSONArray?
        val root: JSONObject
        when {
            trimmed.startsWith("[") -> {
                legacyArray = JSONArray(trimmed)
                root = JSONObject()
            }
            trimmed.startsWith("{") -> {
                root = JSONObject(trimmed)
                legacyArray = null
                val hasSupportedPayload =
                    root.has("names") || root.has("names_json") ||
                    root.has("groups") || root.has("recent") || root.has("trash")
                if (!hasSupportedPayload) {
                    throw IllegalArgumentException("JSON không có cấu trúc dữ liệu ICB được hỗ trợ.")
                }
            }
            else -> throw IllegalArgumentException("Tệp không phải JSON hợp lệ.")
        }
        val state = State()
        state.names.clear()
        state.groups.clear()
        state.recent.clear()
        state.trash.clear()
        fun arrayField(key: String): JSONArray? {
            if (!root.has(key)) return null
            if (root.isNull(key)) throw IllegalArgumentException("Trường $key không được để null.")
            val value = root.opt(key)
            if (value is JSONArray) return value
            // Older backups stored names_json as a JSON-encoded string.
            if (key == "names_json" && value is String) {
                return try { JSONArray(value) } catch (_: Exception) {
                    throw IllegalArgumentException("Trường names_json không chứa mảng JSON hợp lệ.")
                }
            }
            throw IllegalArgumentException("Trường $key không đúng định dạng mảng.")
        }
        val names = arrayField("names") ?: arrayField("names_json") ?: legacyArray ?: JSONArray()
        if (names.length() > 50_000) throw IllegalArgumentException("JSON vượt quá giới hạn 50.000 nội dung.")
        for (i in 0 until names.length()) {
            val o = names.optJSONObject(i)
            if (o != null) {
                val rawValue = o.opt("value")
                if (rawValue !is String || rawValue.isEmpty()) {
                    throw IllegalArgumentException("Mục names[$i] thiếu nội dung chuỗi hợp lệ.")
                }
                state.names.add(IcbName(
                    o.optString("id", UUID.randomUUID().toString()),
                    rawValue,
                    o.optString("groupId", UNCATEGORIZED),
                    o.optLong("createdAt", 0L),
                    o.optBoolean("favorite", false),
                    o.optString("note", ""),
                    o.optBoolean("pinned", false),
                    o.optString("nickname", ""),
                    o.optString("originalText", o.optString("value", ""))
                ))
            } else {
                val legacyValue = names.opt(i)
                if (legacyValue is String) {
                    state.names.add(IcbName(
                        UUID.randomUUID().toString(), legacyValue, UNCATEGORIZED, System.currentTimeMillis() + i
                    ))
                } else {
                    throw IllegalArgumentException("Mục names[$i] không phải chuỗi hoặc đối tượng hợp lệ.")
                }
            }
        }
        val groups = arrayField("groups") ?: JSONArray()
        if (groups.length() > 10_000) throw IllegalArgumentException("JSON vượt quá giới hạn 10.000 thư mục.")
        for (i in 0 until groups.length()) {
            val o = groups.optJSONObject(i)
                ?: throw IllegalArgumentException("Mục groups[$i] không phải đối tượng JSON hợp lệ.")
            val id = o.optString("id")
            if (id.isBlank() || id == UNCATEGORIZED) continue
            // Do not discard user folders merely because an older backup marked them
            // isDefault=true. Only known legacy built-in category IDs are migrated away.
            val legacySystemGroup =
                id == "friends" || id == "acc_cham" || id == "acc_trong"
            // Never keep built-in platform-specific categories in the universal library.
            // Their entries are preserved and safely reassigned to the ungrouped inbox below.
            if (legacySystemGroup) continue
            val legacyIcon = when (id) {
                "friends" -> "👥"
                "acc_cham", "acc_trong" -> "🎮"
                else -> "📁"
            }
            state.groups.add(IcbGroup(
                id = id,
                name = o.optString("name", "Thư mục"),
                isDefault = false,
                icon = o.optString("icon", legacyIcon).ifBlank { legacyIcon },
                color = o.optString("color", "#356AE6").ifBlank { "#356AE6" },
                logoUri = o.optString("logoUri", ""),
                parentId = o.optString("parentId").takeIf { it.isNotBlank() && it != "null" }
            ))
        }
        val validGroupIds = state.groups.map { it.id }.toSet()
        // Schema v5: sanitize missing parents and break malformed cycles without losing folders.
        state.groups.replaceAll { group ->
            if (group.parentId == null || group.parentId in validGroupIds && group.parentId != group.id) group
            else group.copy(parentId = null)
        }
        val groupById = state.groups.associateBy { it.id }
        state.groups.replaceAll { group ->
            var cursor = group.parentId
            val visited = mutableSetOf(group.id)
            var safeParent = group.parentId
            while (cursor != null) {
                if (!visited.add(cursor)) { safeParent = null; break }
                cursor = groupById[cursor]?.parentId
            }
            if (safeParent == group.parentId) group else group.copy(parentId = safeParent)
        }
        state.names.replaceAll { item ->
            if (item.groupId == UNCATEGORIZED || item.groupId !in validGroupIds)
                item.copy(groupId = UNCATEGORIZED) else item
        }
        val recent = arrayField("recent") ?: JSONArray()
        if (recent.length() > 1_000) throw IllegalArgumentException("JSON có quá nhiều bản ghi lịch sử.")
        for (i in 0 until recent.length()) {
            val o = recent.optJSONObject(i)
                ?: throw IllegalArgumentException("Mục recent[$i] không phải đối tượng JSON hợp lệ.")
            val recentValue = o.optString("value")
            val recentTime = o.optLong("time")
            val recentResult = o.optString("result")
            // V2 history records had no ID. Derive a repeatable ID so selection remains
            // stable across reads until the next normal save writes the upgraded schema.
            val stableLegacyId = UUID.nameUUIDFromBytes(
                "icb-recent:$i:$recentValue:$recentTime:$recentResult".toByteArray(Charsets.UTF_8)
            ).toString()
            val recentId = o.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: stableLegacyId
            state.recent.add(IcbRecent(
                recentValue, recentTime, recentResult, recentId, o.optString("detail", "")
            ))
        }
        val trash = arrayField("trash") ?: JSONArray()
        if (trash.length() > 50_000) throw IllegalArgumentException("JSON có quá nhiều mục trong thùng rác.")
        for (i in 0 until trash.length()) {
            val o = trash.optJSONObject(i)
                ?: throw IllegalArgumentException("Mục trash[$i] không phải đối tượng JSON hợp lệ.")
            state.trash.add(IcbName(
                o.optString("id", UUID.randomUUID().toString()),
                o.optString("value", ""), o.optString("groupId", UNCATEGORIZED),
                o.optLong("createdAt", 0L), o.optBoolean("favorite", false), o.optString("note", ""),
                o.optBoolean("pinned", false), o.optString("nickname", ""), o.optString("originalText", o.optString("value", ""))
            ))
        }
        return state
    }

    private fun read(context: Context): State {
        val p = prefs(context)
        val raw = p.getString(KEY_STATE, null)
        if (raw != null) {
            try {
                val root = JSONObject(raw)
                val hasNames = root.optJSONArray("names") != null ||
                    root.optJSONArray("names_json") != null ||
                    root.optString("names_json", "").isNotEmpty()
                if (hasNames) {
                    val decoded = decode(raw)
                    if (root.optInt("schemaVersion", 0) < 6) {
                        // Persist the folder migration once and reset legacy category capture targets.
                        write(context, decoded)
                        val previousTarget = prefs(context).getString(KEY_DEFAULT_CAPTURE_GROUP, UNCATEGORIZED)
                        if (previousTarget == "friends" || previousTarget == "acc_cham" || previousTarget == "acc_trong") {
                            prefs(context).edit().putString(KEY_DEFAULT_CAPTURE_GROUP, UNCATEGORIZED).commit()
                        }
                    }
                    return decoded
                }
            } catch (_: Exception) { }
        }
        // One-time migration from the V1 string-array format. Original values/order are retained.
        val migrated = State()
        val legacy = p.getString(KEY_NAMES, "[]") ?: "[]"
        try {
            val array = JSONArray(legacy)
            for (i in 0 until array.length()) {
                val value = array.getString(i)
                migrated.names.add(IcbName(
                    UUID.randomUUID().toString(), value, UNCATEGORIZED,
                    System.currentTimeMillis() + i
                ))
            }
        } catch (_: Exception) { }
        p.edit().putString(KEY_STATE, encode(migrated)).commit()
        return migrated
    }

    private fun write(context: Context, state: State): Boolean {
        val legacyNames = JSONArray().apply { state.names.forEach { put(it.value) } }
        val saved = prefs(context).edit()
            .putString(KEY_STATE, encode(state))
            .putString(KEY_NAMES, legacyNames.toString())
            .commit()
        if (saved) {
            // Both the main app and Quick read this same store. Notify both
            // surfaces after every committed store mutation so neither keeps
            // displaying a stale folder/content snapshot.
            context.sendBroadcast(
                android.content.Intent(BubbleService.ACTION_SETTINGS_CHANGED)
                    .setPackage(context.packageName)
            )
        }
        return saved
    }

    private fun saveUndo(context: Context, before: String) {
        val p = prefs(context)
        val stack = try { JSONArray(p.getString(KEY_UNDO, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        stack.put(before)
        val trimmed = JSONArray()
        val start = (stack.length() - UNDO_LIMIT).coerceAtLeast(0)
        for (i in start until stack.length()) trimmed.put(stack.getString(i))
        p.edit().putString(KEY_UNDO, trimmed.toString()).putString(KEY_REDO, "[]").commit()
    }

    private fun addAutomaticBackup(context: Context, snapshot: String) {
        val p = prefs(context)
        val stack = try { JSONArray(p.getString(KEY_AUTO_BACKUPS, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        stack.put(JSONObject().put("time", System.currentTimeMillis()).put("data", snapshot))
        val trimmed = JSONArray()
        val start = (stack.length() - 10).coerceAtLeast(0)
        for (i in start until stack.length()) trimmed.put(stack.getJSONObject(i))
        p.edit().putString(KEY_AUTO_BACKUPS, trimmed.toString()).commit()
    }

    @Synchronized fun getAutomaticBackupCount(context: Context): Int {
        return try { JSONArray(prefs(context).getString(KEY_AUTO_BACKUPS, "[]") ?: "[]").length() }
            catch (_: Exception) { 0 }
    }

    @Synchronized fun getAutomaticBackupLabels(context: Context): List<String> {
        val backups = try { JSONArray(prefs(context).getString(KEY_AUTO_BACKUPS, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        return List(backups.length()) { displayIndex ->
            val storedIndex = backups.length() - 1 - displayIndex
            val time = backups.getJSONObject(storedIndex).optLong("time")
            "Bản sao ${displayIndex + 1} • " +
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time))
        }
    }

    @Synchronized fun restoreAutomaticBackup(context: Context, index: Int): Boolean {
        val p = prefs(context)
        val backups = try { JSONArray(p.getString(KEY_AUTO_BACKUPS, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        if (index !in 0 until backups.length()) return false
        val storedIndex = backups.length() - 1 - index
        val target = backups.getJSONObject(storedIndex).optString("data")
        val restored = try { decode(target) } catch (_: Exception) { return false }
        val current = encode(read(context))
        addAutomaticBackup(context, current)
        if (!write(context, restored)) return false
        saveUndo(context, current)
        return true
    }

    private fun mutate(context: Context, change: (State) -> Boolean): Boolean {
        val state = read(context)
        val before = encode(state)
        if (!change(state)) return false
        addAutomaticBackup(context, before)
        if (!write(context, state)) return false
        saveUndo(context, before)
        return true
    }

    @Synchronized fun getDefaultCaptureGroupId(context: Context): String {
        val groups = read(context).groups
        val saved = prefs(context).getString(KEY_DEFAULT_CAPTURE_GROUP, UNCATEGORIZED) ?: UNCATEGORIZED
        return if (groups.any { it.id == saved }) saved else UNCATEGORIZED
    }

    @Synchronized fun setDefaultCaptureGroupId(context: Context, groupId: String): Boolean {
        if (groupId != UNCATEGORIZED && read(context).groups.none { it.id == groupId }) return false
        val saved = prefs(context).edit().putString(KEY_DEFAULT_CAPTURE_GROUP, groupId).commit()
        if (saved) {
            context.sendBroadcast(
                android.content.Intent(BubbleService.ACTION_SETTINGS_CHANGED)
                    .setPackage(context.packageName)
            )
        }
        return saved
    }

    @Synchronized fun getDefaultCaptureGroupName(context: Context): String {
        val id = getDefaultCaptureGroupId(context)
        return read(context).groups.firstOrNull { it.id == id }?.name ?: "Chưa phân nhóm"
    }

    @Synchronized fun getNames(context: Context): List<String> =
        read(context).names.map { it.value }

    @Synchronized fun getEntries(context: Context): List<IcbName> =
        read(context).names.toList()

    @Synchronized fun getGroups(context: Context): List<IcbGroup> =
        read(context).groups.toList()

    @Synchronized fun getRecent(context: Context): List<IcbRecent> =
        read(context).recent.toList()

    @Synchronized fun getTrash(context: Context): List<IcbName> =
        read(context).trash.toList()

    @Synchronized fun addName(
        context: Context,
        value: String,
        targetGroupId: String = getDefaultCaptureGroupId(context),
        allowDuplicate: Boolean = false
    ): Boolean {
        if (value.isEmpty()) {
            recordRecent(context, value, "failed", "Không có nội dung văn bản để lưu.")
            return false
        }
        val state = read(context)
        val safeGroupId = state.groups.firstOrNull { it.id == targetGroupId }?.id ?: UNCATEGORIZED
        if (!allowDuplicate) {
            val existingIndex = state.names.indexOfFirst { it.value == value }
            if (existingIndex >= 0) {
                val existing = state.names[existingIndex]
                if (existing.groupId == safeGroupId) {
                    recordRecent(context, value, "duplicate")
                    return false
                }
                // A duplicate must never silently move the existing record to another folder.
                // Keep its original folder and report the duplicate in Recent.
                recordRecent(context, value, "duplicate",
                    "Nội dung đã tồn tại; giữ nguyên thư mục ban đầu.")
                return false
            }
        }
        val before = encode(state)
        state.names.add(0, IcbName(UUID.randomUUID().toString(), value, safeGroupId, System.currentTimeMillis()))
        state.recent.add(IcbRecent(value, System.currentTimeMillis(), "saved"))
        while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
        addAutomaticBackup(context, before)
        if (!write(context, state)) return false
        saveUndo(context, before)
        return true
    }

    @Synchronized fun addNames(context: Context, values: List<String>, targetGroupId: String = getDefaultCaptureGroupId(context)): Int {
        var added = 0
        mutate(context) { state ->
            val safeGroupId = state.groups.firstOrNull { it.id == targetGroupId }?.id ?: UNCATEGORIZED
            values.asReversed().forEach { value ->
                if (value.isNotEmpty()) {
                    val existingIndex = state.names.indexOfFirst { it.value == value }
                    if (existingIndex < 0) {
                        state.names.add(0, IcbName(UUID.randomUUID().toString(), value, safeGroupId, System.currentTimeMillis()))
                        state.recent.add(IcbRecent(value, System.currentTimeMillis(), "saved"))
                        added++
                    } else {
                        // Batch save follows the same no-silent-move duplicate rule as addName().
                        state.recent.add(IcbRecent(value, System.currentTimeMillis(), "duplicate",
                            detail = "Đã tồn tại; giữ nguyên thư mục hiện tại."))
                    }
                }
            }
            while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
            values.any { it.isNotEmpty() }
        }
        return added
    }

    @Synchronized fun recordRecent(context: Context, value: String, result: String, detail: String = "") {
        val state = read(context)
        state.recent.add(IcbRecent(value, System.currentTimeMillis(), result, detail = detail))
        while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
        write(context, state)
    }

    @Synchronized fun deleteRecent(context: Context, ids: Set<String>): Int {
        val state = read(context)
        val before = state.recent.size
        state.recent.removeAll { it.id in ids }
        val removed = before - state.recent.size
        if (removed > 0) write(context, state)
        return removed
    }

    @Synchronized fun clearRecent(context: Context): Int {
        val state = read(context)
        val removed = state.recent.size
        if (removed > 0) {
            state.recent.clear()
            write(context, state)
        }
        return removed
    }

    @Synchronized fun deleteName(context: Context, index: Int) {
        mutate(context) { s ->
            if (index !in s.names.indices) false
            else {
                val removed = s.names.removeAt(index)
                s.trash.add(removed)
                s.recent.add(IcbRecent(removed.value, System.currentTimeMillis(), "deleted"))
                while (s.recent.size > RECENT_LIMIT) s.recent.removeAt(0)
                true
            }
        }
    }

    @Synchronized fun deleteNames(context: Context, ids: Set<String>): Int {
        var count = 0
        mutate(context) { s ->
            val selected = s.names.filter { it.id in ids }
            if (selected.isEmpty()) false else {
                s.trash.addAll(selected)
                s.names.removeAll { it.id in ids }
                selected.forEach { s.recent.add(IcbRecent(it.value, System.currentTimeMillis(), "deleted")) }
                while (s.recent.size > RECENT_LIMIT) s.recent.removeAt(0)
                count = selected.size
                true
            }
        }
        return count
    }

    @Synchronized fun restoreTrash(context: Context, ids: Set<String>): Int {
        var count = 0
        mutate(context) { s ->
            val selected = s.trash.filter { it.id in ids }
            if (selected.isEmpty()) false else {
                val restoredIds = mutableSetOf<String>()
                selected.forEach { item ->
                    if (s.names.none { it.value == item.value }) {
                        val safeGroupId = if (s.groups.any { it.id == item.groupId }) item.groupId else UNCATEGORIZED
                        s.names.add(item.copy(groupId = safeGroupId))
                        s.recent.add(IcbRecent(item.value, System.currentTimeMillis(), "restored"))
                        restoredIds.add(item.id)
                        count++
                    }
                }
                if (restoredIds.isEmpty()) return@mutate false
                while (s.recent.size > RECENT_LIMIT) s.recent.removeAt(0)
                // Keep duplicate entries in Trash so a restore conflict never destroys data.
                s.trash.removeAll { it.id in restoredIds }
                true
            }
        }
        return count
    }

    @Synchronized fun permanentlyDeleteTrash(context: Context, ids: Set<String>): Int {
        var count = 0
        mutate(context) { s ->
            val before = s.trash.size
            s.trash.removeAll { it.id in ids }
            count = before - s.trash.size
            count > 0
        }
        return count
    }

    @Synchronized fun createGroup(context: Context, name: String, parentId: String? = null): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return false
        return mutate(context) { s ->
            if (parentId != null && s.groups.none { it.id == parentId }) false
            else if (s.groups.any { it.parentId == parentId && it.name.equals(cleanName, true) }) false
            else {
                s.groups.add(IcbGroup(UUID.randomUUID().toString(), cleanName, false, parentId = parentId))
                true
            }
        }
    }

    @Synchronized fun renameGroup(context: Context, id: String, name: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return false
        return mutate(context) { s ->
            val group = s.groups.firstOrNull { it.id == id && !it.isDefault } ?: return@mutate false
            if (s.groups.any { it.id != id && it.parentId == group.parentId && it.name.equals(cleanName, true) }) false
            else {
                val index = s.groups.indexOfFirst { it.id == id }
                s.groups[index] = group.copy(name = cleanName)
                true
            }
        }
    }

    @Synchronized fun moveGroup(context: Context, id: String, newParentId: String?): Boolean =
        mutate(context) { s ->
            val group = s.groups.firstOrNull { it.id == id && !it.isDefault } ?: return@mutate false
            if (newParentId == id || (newParentId != null && s.groups.none { it.id == newParentId })) return@mutate false
            var ancestor = newParentId
            while (ancestor != null) {
                if (ancestor == id) return@mutate false
                ancestor = s.groups.firstOrNull { it.id == ancestor }?.parentId
            }
            if (s.groups.any { it.id != id && it.parentId == newParentId && it.name.equals(group.name, true) }) return@mutate false
            val index = s.groups.indexOfFirst { it.id == id }
            s.groups[index] = group.copy(parentId = newParentId)
            true
        }

    @Synchronized fun getChildGroups(context: Context, parentId: String?): List<IcbGroup> =
        read(context).groups.filter { it.parentId == parentId }

    @Synchronized fun getGroupPath(context: Context, id: String): List<IcbGroup> {
        val groups = read(context).groups.associateBy { it.id }
        val path = mutableListOf<IcbGroup>()
        var current = groups[id]
        val seen = mutableSetOf<String>()
        while (current != null && seen.add(current.id)) {
            path.add(current)
            current = current.parentId?.let { groups[it] }
        }
        return path.asReversed()
    }

    @Synchronized fun deleteGroup(context: Context, id: String): Boolean {
        val deletedIds = mutableSetOf<String>()
        val deleted = mutate(context) { s ->
            if (s.groups.none { it.id == id && !it.isDefault }) return@mutate false
            var changed = true
            deletedIds.add(id)
            while (changed) {
                changed = false
                s.groups.filter { it.parentId in deletedIds }.forEach { if (deletedIds.add(it.id)) changed = true }
            }
            s.names.replaceAll { if (it.groupId in deletedIds) it.copy(groupId = UNCATEGORIZED) else it }
            s.trash.replaceAll { if (it.groupId in deletedIds) it.copy(groupId = UNCATEGORIZED) else it }
            s.groups.removeAll { it.id in deletedIds }
            true
        }
        if (deleted && prefs(context).getString(KEY_DEFAULT_CAPTURE_GROUP, UNCATEGORIZED) in deletedIds) {
            prefs(context).edit().putString(KEY_DEFAULT_CAPTURE_GROUP, UNCATEGORIZED).commit()
        }
        return deleted
    }

    @Synchronized fun updateGroupAppearance(
        context: Context,
        id: String,
        icon: String? = null,
        color: String? = null,
        logoUri: String? = null
    ): Boolean = mutate(context) { state ->
        val index = state.groups.indexOfFirst { it.id == id && !it.isDefault }
        if (index < 0) false else {
            val current = state.groups[index]
            state.groups[index] = current.copy(
                icon = icon ?: current.icon,
                color = color ?: current.color,
                logoUri = logoUri ?: current.logoUri
            )
            true
        }
    }

    @Synchronized fun toggleFavorite(context: Context, id: String): Boolean =
        mutate(context) { state ->
            val index = state.names.indexOfFirst { it.id == id }
            if (index < 0) false else {
                state.names[index] = state.names[index].copy(favorite = !state.names[index].favorite)
                val item = state.names[index]
                state.recent.add(IcbRecent(item.value, System.currentTimeMillis(), if (item.favorite) "favorited" else "unfavorited"))
                while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
                true
            }
        }

    @Synchronized fun setFavorites(context: Context, ids: Set<String>, favorite: Boolean): Int {
        var changedCount = 0
        mutate(context) { state ->
            state.names.replaceAll { item ->
                if (item.id in ids && item.favorite != favorite) {
                    changedCount++
                    state.recent.add(IcbRecent(
                        item.value, System.currentTimeMillis(),
                        if (favorite) "favorited" else "unfavorited"
                    ))
                    item.copy(favorite = favorite)
                } else item
            }
            while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
            changedCount > 0
        }
        return changedCount
    }

    @Synchronized fun togglePinned(context: Context, id: String): Boolean =
        mutate(context) { state ->
            val index = state.names.indexOfFirst { it.id == id }
            if (index < 0) false else {
                state.names[index] = state.names[index].copy(pinned = !state.names[index].pinned)
                true
            }
        }

    @Synchronized fun setPinned(context: Context, ids: Set<String>, pinned: Boolean): Int {
        var changedCount = 0
        mutate(context) { state ->
            state.names.replaceAll { item ->
                if (item.id in ids && item.pinned != pinned) {
                    changedCount++
                    item.copy(pinned = pinned)
                } else item
            }
            changedCount > 0
        }
        return changedCount
    }

    @Synchronized fun updateNickname(context: Context, id: String, nickname: String): Boolean {
        val clean = nickname.trim()
        return mutate(context) { state ->
            val index = state.names.indexOfFirst { it.id == id }
            if (index < 0 || (clean.isNotEmpty() && clean.length > 80)) false
            else {
                state.names[index] = state.names[index].copy(nickname = clean)
                true
            }
        }
    }

    @Synchronized fun addGameName(
        context: Context, gameName: String, nickname: String = "",
        originalText: String = gameName, targetGroupId: String = getDefaultCaptureGroupId(context),
        allowDuplicate: Boolean = false
    ): Boolean {
        val cleanName = gameName
        val cleanNickname = nickname.trim()
        if (cleanName.isEmpty()) return false
        val state = read(context)
        val safeGroupId = state.groups.firstOrNull { it.id == targetGroupId }?.id ?: UNCATEGORIZED
        // Duplicate detection must use the exact stored text. Trimming here would
        // silently collapse distinct clipboard strings that differ by whitespace.
        val existingIndex = gameNameDuplicateIndex(state.names, cleanName, allowDuplicate)
        if (existingIndex >= 0) {
            val existing = state.names[existingIndex]
            val shouldApplyNickname = existing.nickname.isBlank() && cleanNickname.isNotBlank()
            if (!shouldApplyNickname) {
                recordRecent(context, cleanName, "duplicate",
                    "Nội dung đã tồn tại; giữ nguyên thư mục ban đầu.")
                return false
            }
            val before = encode(state)
            // Nickname updates must not change the existing record's folder.
            state.names[existingIndex] = existing.copy(
                nickname = cleanNickname,
                originalText = originalText
            )
            state.recent.add(IcbRecent(cleanName, System.currentTimeMillis(), "nickname_updated"))
            while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
            addAutomaticBackup(context, before)
            if (!write(context, state)) return false
            saveUndo(context, before)
            return true
        }
        val before = encode(state)
        state.names.add(0, IcbName(UUID.randomUUID().toString(), cleanName, safeGroupId,
            System.currentTimeMillis(), nickname = cleanNickname, originalText = originalText))
        state.recent.add(IcbRecent(cleanName, System.currentTimeMillis(), "saved"))
        addAutomaticBackup(context, before)
        if (!write(context, state)) return false
        saveUndo(context, before)
        return true
    }

    @Synchronized fun updateNote(context: Context, id: String, note: String): Boolean =
        mutate(context) { state ->
            val index = state.names.indexOfFirst { it.id == id }
            if (index < 0) false else {
                state.names[index] = state.names[index].copy(note = note)
                state.recent.add(IcbRecent(state.names[index].value, System.currentTimeMillis(), "note_updated"))
                while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
                true
            }
        }

    @Synchronized fun moveNames(context: Context, ids: Set<String>, groupId: String): Boolean =
        mutate(context) { s ->
            if (s.groups.none { it.id == groupId }) false
            else {
                var changed = false
                s.names.replaceAll { item ->
                    if (item.id in ids && item.groupId != groupId) {
                        changed = true
                        s.recent.add(IcbRecent(item.value, System.currentTimeMillis(), "moved", detail = s.groups.first { it.id == groupId }.name))
                        item.copy(groupId = groupId)
                    } else item
                }
                while (s.recent.size > RECENT_LIMIT) s.recent.removeAt(0)
                changed
            }
        }

    @Synchronized fun reorder(context: Context, orderedIds: List<String>): Boolean =
        mutate(context) { s ->
            if (orderedIds.size != s.names.size || orderedIds.toSet() != s.names.map { it.id }.toSet() ||
                orderedIds == s.names.map { it.id }) false
            else {
                val map = s.names.associateBy { it.id }
                s.names.clear()
                orderedIds.forEach { map[it]?.let(s.names::add) }
                true
            }
        }

    @Synchronized fun undo(context: Context): Boolean = moveHistory(context, KEY_UNDO, KEY_REDO)
    @Synchronized fun redo(context: Context): Boolean = moveHistory(context, KEY_REDO, KEY_UNDO)

    private fun moveHistory(context: Context, fromKey: String, toKey: String): Boolean {
        val p = prefs(context)
        val from = try { JSONArray(p.getString(fromKey, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        if (from.length() == 0) return false
        val current = p.getString(KEY_STATE, null) ?: encode(read(context))
        val target = from.getString(from.length() - 1)
        from.remove(from.length() - 1)
        val to = try { JSONArray(p.getString(toKey, "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        to.put(current)
        val ok = try {
            val restored = decode(target)
            val legacyNames = JSONArray().apply { restored.names.forEach { put(it.value) } }
            p.edit()
                .putString(KEY_STATE, target)
                .putString(KEY_NAMES, legacyNames.toString())
                .putString(fromKey, from.toString())
                .putString(toKey, to.toString()).commit()
        } catch (_: Exception) { false }
        if (ok) {
            context.sendBroadcast(
                android.content.Intent(BubbleService.ACTION_SETTINGS_CHANGED)
                    .setPackage(context.packageName)
            )
        }
        return ok
    }

    @Synchronized fun exportJson(context: Context): String = encode(read(context))

    /** Share selected folders (and descendants) or individual entries only. */
    @Synchronized fun exportSelectedJson(
        context: Context,
        selectedGroupIds: Set<String>,
        selectedEntryIds: Set<String>
    ): String {
        val source = read(context)
        val contentGroupIds = selectedGroupIds.toMutableSet()
        var changed = true
        while (changed) {
            changed = false
            source.groups.filter { it.parentId in contentGroupIds }.forEach {
                if (contentGroupIds.add(it.id)) changed = true
            }
        }
        val includedGroups = contentGroupIds.toMutableSet()
        val byId = source.groups.associateBy { it.id }
        selectedEntryIds.forEach { entryId ->
            var parent = source.names.firstOrNull { it.id == entryId }?.groupId
            while (parent != null && parent != UNCATEGORIZED && includedGroups.add(parent)) {
                parent = byId[parent]?.parentId
            }
        }
        val selectedEntries = source.names.filter { it.id in selectedEntryIds || it.groupId in contentGroupIds }
        val shareState = State(
            names = selectedEntries.toMutableList(),
            groups = source.groups.filter { it.id in includedGroups }.toMutableList()
        )
        return JSONObject(encode(shareState)).put("exportType", "library_share")
            .put("exportedAt", System.currentTimeMillis()).toString()
    }

    @Synchronized fun previewImport(raw: String): IcbImportPreview? {
        return try {
            val trimmed = raw.trimStart()
            if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
            val state = decode(raw)
            if (state.names.isEmpty() && state.groups.isEmpty() && state.recent.isEmpty() && state.trash.isEmpty()) return null
            IcbImportPreview(state.groups.toList(), state.names.toList(), state.recent.toList(), state.trash.toList())
        } catch (_: Exception) { null }
    }

    /** Import selected folders and/or entries with optional per-folder destination mapping.
     * Null mapping means preserve/create the source path; a non-null ID maps into an existing folder. */
    @Synchronized fun importJsonSelective(
        context: Context,
        raw: String,
        selectedGroupIds: Set<String>,
        selectedEntryIds: Set<String>,
        targetFolderIds: Map<String, String?> = emptyMap(),
        renamedFolders: Map<String, String> = emptyMap()
    ): Boolean {
        val incoming = try { decode(raw) } catch (_: Exception) { return false }
        val explicitGroups = selectedGroupIds.toSet()
        // Folder checkboxes expand their subtree in the preview. Import only explicit
        // entry IDs here so unchecking one entry inside a selected folder is respected.
        val includedGroups = selectedGroupsWithAncestors(incoming.groups, explicitGroups)
        val selectedEntries = incoming.names.filter { it.id in selectedEntryIds }
        if (selectedEntries.isEmpty() && explicitGroups.isEmpty()) return false

        return mutate(context) { current ->
            val mapped = mutableMapOf<String, String>()
            var createdGroups = 0
            var updatedGroups = 0
            val groupsById = current.groups.associateBy { it.id }.toMutableMap()
            val groupIds = groupsById.keys.toMutableSet()
            val groupsByParentAndName = current.groups.associateBy { groupKey(it.parentId, it.name) }.toMutableMap()
            val nameValues = current.names.mapTo(HashSet()) { it.value }
            val nameIds = current.names.mapTo(HashSet()) { it.id }
            val pending = incoming.groups.filter { it.id in includedGroups }.toMutableList()
            var passes = 0
            while (pending.isNotEmpty() && passes++ <= incoming.groups.size) {
                val iterator = pending.iterator()
                var progressed = false
                while (iterator.hasNext()) {
                    val source = iterator.next()
                    if (source.parentId != null && source.parentId !in mapped && source.parentId in includedGroups) continue
                    val requestedTarget = targetFolderIds[source.id]
                    val target = requestedTarget?.takeUnless { it == UNCATEGORIZED }?.let { id -> groupsById[id] }
                    if (requestedTarget != null && requestedTarget != UNCATEGORIZED && target == null) continue
                    if (requestedTarget == UNCATEGORIZED) {
                        mapped[source.id] = UNCATEGORIZED
                    } else if (target != null) {
                        mapped[source.id] = target.id
                    } else {
                        val parentId = source.parentId?.let { mapped[it] }?.takeUnless { it == UNCATEGORIZED }
                        val name = renamedFolders[source.id]?.trim().takeUnless { it.isNullOrEmpty() } ?: source.name
                        val existing = groupsByParentAndName[groupKey(parentId, name)]
                        if (existing != null) {
                            if (!existing.isDefault) {
                                val accessibleLogo = source.logoUri.takeIf { rawUri ->
                                    if (rawUri.isBlank()) false else try {
                                        context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { }
                                            ?: return@takeIf false
                                        true
                                    } catch (_: Exception) { false }
                                } ?: ""
                                val updated = existing.copy(
                                    icon = source.icon.ifBlank { existing.icon },
                                    color = source.color.ifBlank { existing.color },
                                    logoUri = accessibleLogo
                                )
                                if (updated != existing) {
                                    val existingIndex = current.groups.indexOfFirst { it.id == existing.id }
                                    if (existingIndex >= 0) {
                                        current.groups[existingIndex] = updated
                                        groupsById[updated.id] = updated
                                        groupsByParentAndName[groupKey(updated.parentId, updated.name)] = updated
                                        updatedGroups++
                                    }
                                }
                            }
                            mapped[source.id] = existing.id
                        } else {
                            val newId = if (groupIds.add(source.id)) source.id else UUID.randomUUID().toString()
                            groupIds.add(newId)
                            val accessibleLogo = source.logoUri.takeIf { rawUri ->
                                if (rawUri.isBlank()) false else try {
                                    context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { }
                                        ?: return@takeIf false
                                    true
                                } catch (_: Exception) { false }
                            } ?: ""
                            val created = source.copy(id = newId, name = name, parentId = parentId, logoUri = accessibleLogo)
                            current.groups.add(created)
                            groupsById[newId] = created
                            groupsByParentAndName[groupKey(parentId, name)] = created
                            createdGroups++
                            mapped[source.id] = newId
                        }
                    }
                    iterator.remove()
                    progressed = true
                }
                if (!progressed) break
            }
            if (pending.isNotEmpty()) return@mutate false

            var added = 0
            selectedEntries.forEach { sourceEntry ->
                if (nameValues.add(sourceEntry.value)) {
                    val destination = mapped[sourceEntry.groupId]
                        ?: targetFolderIds[sourceEntry.groupId]?.takeIf { id -> groupsById.containsKey(id) }
                        ?: UNCATEGORIZED
                    val safeId = if (nameIds.add(sourceEntry.id)) sourceEntry.id else UUID.randomUUID().toString()
                    current.names.add(sourceEntry.copy(
                        id = safeId,
                        groupId = destination,
                        createdAt = System.currentTimeMillis()
                    ))
                    current.recent.add(IcbRecent(sourceEntry.value, System.currentTimeMillis(), "imported"))
                    added++
                }
            }
            while (current.recent.size > RECENT_LIMIT) current.recent.removeAt(0)
            added > 0 || createdGroups > 0 || updatedGroups > 0
        }
    }

    @Synchronized fun previewImportNames(raw: String): List<String>? {
        return try {
            val trimmed = raw.trimStart()
            if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
            val root = if (trimmed.startsWith("{")) JSONObject(raw) else null
            if (root != null && root.optJSONArray("names") == null &&
                root.optJSONArray("names_json") == null && root.optString("names_json", "").isEmpty()
            ) return null
            decode(raw).names.map { it.value }
        } catch (_: Exception) { null }
    }

    @Synchronized fun importJson(context: Context, raw: String, replace: Boolean): Boolean =
        importJsonSelected(context, raw, replace, null)

    @Synchronized fun importJsonSelected(
        context: Context, raw: String, replace: Boolean, selectedIndexes: Set<Int>?
    ): Boolean {
        val incoming = try { decode(raw) } catch (_: Exception) { return false }
        val chosenNames = incoming.names.filterIndexed { index, item ->
            (selectedIndexes == null || index in selectedIndexes) && item.value.isNotEmpty()
        }
        if (chosenNames.isEmpty() && incoming.groups.isEmpty() && incoming.recent.isEmpty() && incoming.trash.isEmpty()) return false
        return mutate(context) { current ->
            var changed = false
            if (replace) {
                val replacementNames = chosenNames.distinctBy { it.value }
                current.names.clear()
                // Exact-name duplicates in the incoming backup must not create duplicate rows.
                current.names.addAll(replacementNames)
                current.groups.clear(); current.groups.addAll(incoming.groups)
                current.recent.clear(); current.recent.addAll(incoming.recent.distinctBy { it.id })
                current.trash.clear(); current.trash.addAll(incoming.trash)
                replacementNames.forEach { item ->
                    current.recent.add(IcbRecent(item.value, System.currentTimeMillis(), "imported"))
                }
                changed = true
            } else {
                val groupIdMap = mutableMapOf<String, String>()
                val groupsById = current.groups.associateBy { it.id }.toMutableMap()
                val groupIds = groupsById.keys.toMutableSet()
                val groupsByParentAndName = current.groups.associateBy { groupKey(it.parentId, it.name) }.toMutableMap()
                val nameValues = current.names.mapTo(HashSet()) { it.value }
                val nameIds = current.names.mapTo(HashSet()) { it.id }
                // Resolve parents before children. Names are unique only within one parent.
                val pendingGroups = incoming.groups.toMutableList()
                var passes = 0
                while (pendingGroups.isNotEmpty() && passes++ <= incoming.groups.size) {
                    val iterator = pendingGroups.iterator()
                    var progressed = false
                    while (iterator.hasNext()) {
                        val sourceGroup = iterator.next()
                        val sourceParent = sourceGroup.parentId
                        if (sourceParent != null && sourceParent !in groupIdMap) continue
                        val mappedParent = sourceParent?.let { groupIdMap[it] }
                        val existing = groupsByParentAndName[groupKey(mappedParent, sourceGroup.name)]
                        if (existing != null) {
                            groupIdMap[sourceGroup.id] = existing.id
                            if (!existing.isDefault) {
                                val accessibleLogo = sourceGroup.logoUri.takeIf { rawUri ->
                                    if (rawUri.isBlank()) false else try {
                                        context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { }
                                            ?: return@takeIf false
                                        true
                                    } catch (_: Exception) { false }
                                } ?: existing.logoUri
                                val updated = existing.copy(
                                    icon = sourceGroup.icon.ifBlank { existing.icon },
                                    color = sourceGroup.color.ifBlank { existing.color },
                                    logoUri = accessibleLogo
                                )
                                if (updated != existing) {
                                    val existingIndex = current.groups.indexOfFirst { it.id == existing.id }
                                    if (existingIndex >= 0) current.groups[existingIndex] = updated
                                    groupsById[updated.id] = updated
                                    groupsByParentAndName[groupKey(updated.parentId, updated.name)] = updated
                                    changed = true
                                }
                            }
                        } else {
                            val safeId = if (groupIds.add(sourceGroup.id)) sourceGroup.id else UUID.randomUUID().toString()
                            groupIds.add(safeId)
                            val safeLogoUri = sourceGroup.logoUri.takeIf { rawUri ->
                                if (rawUri.isBlank()) false else try {
                                    context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { }
                                        ?: return@takeIf false
                                    true
                                } catch (_: Exception) { false }
                            } ?: ""
                            val created = sourceGroup.copy(id = safeId, parentId = mappedParent, logoUri = safeLogoUri)
                            current.groups.add(created)
                            changed = true
                            groupsById[safeId] = created
                            groupsByParentAndName[groupKey(mappedParent, created.name)] = created
                            groupIdMap[sourceGroup.id] = safeId
                        }
                        iterator.remove()
                        progressed = true
                    }
                    if (!progressed) break
                }
                pendingGroups.forEach { sourceGroup ->
                    val existing = groupsByParentAndName[groupKey(null, sourceGroup.name)]
                    val safeId = existing?.id ?: if (groupIds.add(sourceGroup.id)) sourceGroup.id else UUID.randomUUID().toString()
                    if (existing == null) {
                        val safeLogoUri = sourceGroup.logoUri.takeIf { rawUri ->
                            if (rawUri.isBlank()) false else try {
                                context.contentResolver.openInputStream(android.net.Uri.parse(rawUri))?.use { }
                                    ?: return@takeIf false
                                true
                            } catch (_: Exception) { false }
                        } ?: ""
                        val created = sourceGroup.copy(id = safeId, parentId = null, logoUri = safeLogoUri)
                        current.groups.add(created)
                        changed = true
                        groupsById[safeId] = created
                        groupsByParentAndName[groupKey(null, created.name)] = created
                    }
                    groupIdMap[sourceGroup.id] = safeId
                }
                val newlyAdded = mutableListOf<IcbName>()
                chosenNames.forEach { item ->
                    if (nameValues.add(item.value)) {
                        val safeId = if (nameIds.add(item.id)) item.id else UUID.randomUUID().toString()
                        val added = item.copy(id = safeId, groupId = groupIdMap[item.groupId] ?: UNCATEGORIZED)
                        current.names.add(added)
                        newlyAdded.add(added)
                    }
                }
                val newRecent = incoming.recent.filter { incomingItem -> current.recent.none { it.id == incomingItem.id } }
                if (newRecent.isNotEmpty()) {
                    current.recent.addAll(newRecent)
                    changed = true
                }
                val newTrashEntries = mergeTrashEntries(current.trash, incoming.trash)
                if (newTrashEntries.isNotEmpty()) {
                    current.trash.addAll(newTrashEntries)
                    changed = true
                }
                newlyAdded.forEach { item ->
                    current.recent.add(IcbRecent(item.value, System.currentTimeMillis(), "imported"))
                }
                if (newlyAdded.isNotEmpty()) changed = true
            }
            while (current.recent.size > RECENT_LIMIT) current.recent.removeAt(0)
            changed
        }
    }

    @Synchronized fun importRows(
        context: Context,
        rows: List<IcbImportRow>,
        replace: Boolean,
        selectedIndexes: Set<Int>? = null
    ): IcbImportResult {
        val chosen = rows.filterIndexed { index, row ->
            (selectedIndexes == null || index in selectedIndexes) && row.value.isNotEmpty()
        }
        if (chosen.isEmpty()) return IcbImportResult(0, 0, 0, false)

        var addedCount = 0
        var duplicateCount = 0
        val persisted = mutate(context) { state ->
            if (replace) state.names.clear()
            val nameValues = state.names.mapTo(HashSet()) { it.value }
            val groupsByParentAndName = state.groups.associateBy { groupKey(it.parentId, it.name) }.toMutableMap()
            chosen.forEach { row ->
                if (nameValues.add(row.value)) {
                    var parentId: String? = null
                    var targetGroup: IcbGroup? = null
                    val pathParts = row.groupName.split("/").map { it.trim() }.filter { it.isNotEmpty() }
                    if (pathParts.isNotEmpty() && row.groupName != "Chưa phân nhóm") {
                        pathParts.forEach { part ->
                            val key = groupKey(parentId, part)
                            targetGroup = groupsByParentAndName[key] ?: IcbGroup(
                                UUID.randomUUID().toString(), part, false, parentId = parentId
                            ).also {
                                state.groups.add(it)
                                groupsByParentAndName[key] = it
                            }
                            parentId = targetGroup?.id
                        }
                    }
                    state.names.add(IcbName(
                        UUID.randomUUID().toString(), row.value, targetGroup?.id ?: UNCATEGORIZED,
                        System.currentTimeMillis(), row.favorite, row.note,
                        row.pinned, row.nickname, row.originalText
                    ))
                    state.recent.add(IcbRecent(row.value, System.currentTimeMillis(), "imported"))
                    addedCount++
                } else {
                    duplicateCount++
                }
            }
            while (state.recent.size > RECENT_LIMIT) state.recent.removeAt(0)
            addedCount > 0
        }
        return IcbImportResult(chosen.size, addedCount, duplicateCount, persisted)
    }
}
