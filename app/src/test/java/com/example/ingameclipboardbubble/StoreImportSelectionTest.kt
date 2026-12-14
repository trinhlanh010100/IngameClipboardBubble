package com.example.ingameclipboardbubble

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreImportSelectionTest {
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
}
