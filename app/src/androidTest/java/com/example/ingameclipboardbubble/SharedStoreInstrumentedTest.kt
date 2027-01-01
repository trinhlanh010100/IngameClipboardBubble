package com.example.ingameclipboardbubble

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs against the real Android SharedPreferences-backed Store on an emulator/device.
 * These tests verify the shared data contract used by both MainActivity and QuickPanelOverlay.
 */
@RunWith(AndroidJUnit4::class)
class SharedStoreInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun resetStore() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteSharedPreferences("ingame_clipboard_store")
    }

    @After
    fun cleanStore() {
        context.deleteSharedPreferences("ingame_clipboard_store")
    }

    @Test
    fun savedClipboardTextIsExactAndAvailableFromBothSharedStoreReads() {
        val exactText = "  Tên tiếng Việt / ŠﾐE•Heo 🌸  "

        assertTrue(Store.addName(context, exactText))

        val mainAppEntries = Store.getEntries(context)
        val quickPanelEntries = Store.getEntries(context)

        assertEquals(1, mainAppEntries.size)
        assertEquals(exactText, mainAppEntries.single().value)
        assertEquals(mainAppEntries, quickPanelEntries)
        assertEquals(mainAppEntries.single().id, quickPanelEntries.single().id)
    }

    @Test
    fun duplicateInAnotherFolderDoesNotMoveExistingRecord() {
        Store.importRows(
            context,
            listOf(
                IcbImportRow(value = "Nội dung gốc", groupName = "Folder A"),
                IcbImportRow(value = "Mục mồi", groupName = "Folder B")
            ),
            replace = false
        )
        val groups = Store.getGroups(context)
        val folderA = groups.single { it.name == "Folder A" }
        val folderB = groups.single { it.name == "Folder B" }

        assertFalse(Store.addName(context, "Nội dung gốc", targetGroupId = folderB.id))

        val saved = Store.getEntries(context).single { it.value == "Nội dung gốc" }
        assertEquals(folderA.id, saved.groupId)
        assertEquals("duplicate", Store.getRecent(context).last().result)
    }

    @Test
    fun mainAndQuickVisibilityRevisionsAreIndependentAndConsumedOnce() {
        assertFalse(Store.consumeCaptureVisibilityChange(context, "main"))
        assertFalse(Store.consumeCaptureVisibilityChange(context, "quick"))

        Store.markCaptureForVisibility(context)

        assertTrue(Store.consumeCaptureVisibilityChange(context, "main"))
        assertFalse(Store.consumeCaptureVisibilityChange(context, "main"))
        assertTrue(Store.consumeCaptureVisibilityChange(context, "quick"))
        assertFalse(Store.consumeCaptureVisibilityChange(context, "quick"))

        Store.markCaptureForVisibility(context)
        assertTrue(Store.consumeCaptureVisibilityChange(context, "main"))
        assertTrue(Store.consumeCaptureVisibilityChange(context, "quick"))
    }

    @Test
    fun batchSaveHandlesTenThousandEntriesWithoutDroppingRows() {
        val values = (1..10_000).map { "Clipboard item $it" }

        assertEquals(10_000, Store.addNames(context, values))
        val entries = Store.getEntries(context)

        assertEquals(10_000, entries.size)
        assertTrue(entries.any { it.value == values.first() })
        assertTrue(entries.any { it.value == values.last() })
        assertEquals(10_000, entries.map { it.value }.toSet().size)
    }

    @Test
    fun emptyClipboardValueIsRejectedAndRecordedAsFailure() {
        assertFalse(Store.addName(context, ""))

        assertTrue(Store.getEntries(context).isEmpty())
        assertEquals("failed", Store.getRecent(context).last().result)
    }
}
