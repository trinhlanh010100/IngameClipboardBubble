package com.example.ingameclipboardbubble

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreImportSelectionTest {
    @Test
    fun malformedJsonIsRejectedInsteadOfBecomingAnEmptyBackup() {
        assertEquals(null, Store.previewImport("{not-valid-json"))
        assertEquals(null, Store.previewImport(""))
        assertEquals(null, Store.previewImport("   "))
    }

    @Test
    fun unsupportedJsonObjectIsRejected() {
        assertEquals(null, Store.previewImport("""{"unrelated":"payload"}"""))
    }

    @Test
    fun malformedKnownFieldsAreRejectedInsteadOfSilentlyIgnored() {
        assertEquals(null, Store.previewImport("""{"names":{}}"""))
        assertEquals(null, Store.previewImport("""{"groups":"not-an-array"}"""))
        assertEquals(null, Store.previewImport("""{"names":[{"value":"Valid"},42]}"""))
        assertEquals(null, Store.previewImport("""{"recent":[null]}"""))
    }

    @Test
    fun nullArraysAndNameObjectsWithoutTextAreRejected() {
        assertEquals(null, Store.previewImport("""{"names":null}"""))
        assertEquals(null, Store.previewImport("""{"names":[{"id":"empty"}]}"""))
        assertEquals(null, Store.previewImport("""{"names":[{"value":""}]}"""))
    }

    @Test
    fun legacyNamesJsonStringRemainsImportable() {
        val preview = Store.previewImport("""{"names_json":"[\"Legacy A\",\"Legacy B\"]"}""")
        assertEquals(listOf("Legacy A", "Legacy B"), preview?.entries?.map { it.value })
    }

    @Test
    fun legacyStringArrayJsonRemainsImportable() {
        val preview = Store.previewImport("""["Player A","Player B"]""")
        assertEquals(listOf("Player A", "Player B"), preview?.entries?.map { it.value })
    }

    @Test
    fun validStructuredJsonRemainsImportable() {
        val preview = Store.previewImport("""{"schemaVersion":6,"names":[{"id":"one","value":"Player","groupId":"uncategorized"}],"groups":[]}""")
        assertEquals(listOf("Player"), preview?.entries?.map { it.value })
    }

    @Test
    fun userFoldersMarkedDefaultInLegacyJsonArePreserved() {
        val preview = Store.previewImport(
            """{"schemaVersion":5,"groups":[{"id":"user-folder","name":"My folder","isDefault":true}],"names":[{"id":"one","value":"Player","groupId":"user-folder"}]}"""
        )
        assertEquals(listOf("user-folder"), preview?.groups?.map { it.id })
        assertEquals("user-folder", preview?.entries?.single()?.groupId)
    }

    private val groups = listOf(
        IcbGroup(id = "root", name = "Gốc"),
        IcbGroup(id = "child", name = "Con", parentId = "root"),
        IcbGroup(id = "grandchild", name = "Cháu", parentId = "child"),
        IcbGroup(id = "sibling", name = "Nhánh khác", parentId = "root"),
        IcbGroup(id = "other", name = "Độc lập")
    )

    @Test
    fun checkingFolderSelectsItsWholeSubtree() {
        assertEquals(setOf("root", "child", "grandchild", "sibling"),
            Store.groupSubtreeIds(groups, "root"))
        assertEquals(setOf("child", "grandchild"),
            Store.groupSubtreeIds(groups, "child"))
    }

    @Test
    fun folderCheckboxReflectsPartiallyDeselectedDescendantEntries() {
        val entries = listOf(
            IcbName("one", "A", "child", 1L),
            IcbName("two", "B", "grandchild", 2L)
        )
        val allGroups = setOf("root", "child", "grandchild", "sibling")
        assertEquals(true, Store.isGroupSelectionComplete(
            groups, entries, allGroups, setOf("one", "two"), "root"
        ))
        assertEquals(false, Store.isGroupSelectionComplete(
            groups, entries, allGroups, setOf("one"), "root"
        ))
        assertEquals(false, Store.isGroupSelectionComplete(
            groups, entries, allGroups - "sibling", setOf("one", "two"), "root"
        ))
    }

    @Test
    fun selectedFolderIncludesAncestorsButNotUnselectedDescendants() {
        assertEquals(setOf("root", "child"),
            Store.selectedGroupsWithAncestors(groups, setOf("child")))
        assertEquals(setOf("root", "other"),
            Store.selectedGroupsWithAncestors(groups, setOf("root", "other")))
    }

    @Test
    fun nicknameDuplicateDetectionRequiresExactTextMatch() {
        val entries = listOf(
            IcbName(id = "one", value = "Player", groupId = "folder", createdAt = 1L)
        )

        assertEquals(0, Store.gameNameDuplicateIndex(entries, "Player", allowDuplicate = false))
        assertEquals(-1, Store.gameNameDuplicateIndex(entries, " Player", allowDuplicate = false))
        assertEquals(-1, Store.gameNameDuplicateIndex(entries, "Player ", allowDuplicate = false))
    }

    @Test
    fun nicknameDuplicateSettingAllowsAnAdditionalExactMatch() {
        val entries = listOf(
            IcbName(id = "one", value = "Player", groupId = "folder", createdAt = 1L)
        )

        assertEquals(-1, Store.gameNameDuplicateIndex(entries, "Player", allowDuplicate = true))
    }

    @Test
    fun stationaryLongPressOpensManager() {
        assertEquals(true, BubbleGestureClassifier.shouldOpenManager(600L, false, 500))
    }

    @Test
    fun movingBubbleNeverCountsAsStationaryLongPress() {
        assertEquals(false, BubbleGestureClassifier.shouldOpenManager(900L, true, 500))
    }

    @Test
    fun shortStationaryTapDoesNotOpenManager() {
        assertEquals(false, BubbleGestureClassifier.shouldOpenManager(180L, false, 500))
    }

    @Test
    fun quickActionConfigAppendsEnabledActionsMissingFromSavedOrder() {
        val config = QuickActionConfig.parse("0,1,2,3", "2,0")
        assertEquals(setOf(0, 1, 2, 3), config.enabled)
        assertEquals(listOf(2, 0, 1, 3), config.order)
    }

    @Test
    fun quickActionConfigFiltersDisabledAndInvalidIndexes() {
        val config = QuickActionConfig.parse("3,1,99", "0,3,3,88,1")
        assertEquals(setOf(1, 3), config.enabled)
        assertEquals(listOf(3, 1), config.order)
    }

    @Test
    fun quickActionConfigAllowsAllActionsToBeDisabled() {
        val config = QuickActionConfig.parse("", "0,1,2,3")
        assertEquals(emptySet<Int>(), config.enabled)
        assertEquals(emptyList<Int>(), config.order)
    }

    @Test
    fun quickActionConfigRecoversFromCorruptNonEmptyPreferences() {
        val config = QuickActionConfig.parse("invalid", "also-invalid")
        assertEquals(setOf(0, 1, 2, 3), config.enabled)
        assertEquals(listOf(0, 1, 2, 3), config.order)
    }

    @Test
    fun mergingSameJsonTrashBackupTwiceDoesNotDuplicateEntries() {
        val trash = IcbName(
            id = "trash-1", value = "Deleted player", groupId = "folder",
            createdAt = 10L, note = "old", originalText = "Deleted player (D5)"
        )

        val firstImport = Store.mergeTrashEntries(emptyList(), listOf(trash))
        val secondImport = Store.mergeTrashEntries(firstImport, listOf(trash))

        assertEquals(listOf(trash), firstImport)
        assertEquals(emptyList<IcbName>(), secondImport)
    }

    @Test
    fun trashIdCollisionKeepsDifferentRecordAndRemainsIdempotent() {
        val existing = IcbName(
            id = "shared-id", value = "Old player", groupId = "folder", createdAt = 10L
        )
        val incoming = IcbName(
            id = "shared-id", value = "New player", groupId = "folder", createdAt = 20L
        )

        val additions = Store.mergeTrashEntries(listOf(existing), listOf(incoming))
        val combined = listOf(existing) + additions

        assertEquals(1, additions.size)
        assertEquals("New player", additions.single().value)
        assertEquals(false, additions.single().id == existing.id)
        assertEquals(emptyList<IcbName>(), Store.mergeTrashEntries(combined, listOf(incoming)))
    }
}
