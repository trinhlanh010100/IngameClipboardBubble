package com.example.ingameclipboardbubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TestFixtureCoverageTest {
    private fun fixture(name: String): ByteArray =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
            "Missing test fixture: $name"
        }.use { it.readBytes() }

    @Test
    fun comprehensiveJsonFixtureCoversExactTextMetadataFoldersRecentAndTrash() {
        val raw = fixture("valid_comprehensive.json").toString(Charsets.UTF_8)
        val preview = Store.previewImport(raw)

        assertNotNull(preview)
        val data = requireNotNull(preview)
        assertEquals(10, data.entries.size)
        assertEquals(5, data.groups.size)
        assertEquals(1, data.recent.size)
        assertEquals(1, data.trash.size)

        val whitespace = data.entries.single { it.id == "fx-002" }
        assertEquals("  Giữ nguyên khoảng trắng đầu và cuối  ", whitespace.value)
        assertEquals("  D5  ", whitespace.nickname)

        val multiline = data.entries.single { it.id == "fx-006" }
        assertEquals("Dòng 1\nDòng 2\r\nDòng 3\tTab", multiline.value)

        val special = data.entries.single { it.id == "fx-007" }
        assertEquals("Ký tự JSON: \"quote\" \\ slash / <tag> & apostrophe '", special.value)
        assertEquals("Q&<T>", special.nickname)

        val exactDuplicates = data.entries.filter { it.value == "Duplicate exact value - sample" }
        assertEquals(2, exactDuplicates.size)
        assertEquals("fx-friends", exactDuplicates[0].groupId)
        assertEquals("fx-links", exactDuplicates[1].groupId)

        assertEquals("Mục đã xóa để thử khôi phục", data.trash.single().value)
    }

    @Test
    fun structuredTxtFixturePreservesEscapedTextAndMetadata() {
        val rows = DataTransfer.importTxt(fixture("structured_v3.txt"))

        assertEquals(3, rows.size)
        assertEquals("  Giữ nguyên khoảng trắng đầu và cuối  ", rows[0].value)
        assertEquals("Bộ dữ liệu thử/Bạn bè", rows[0].groupName)
        assertEquals("  Nickname có khoảng trắng  ", rows[0].nickname)
        assertEquals(true, rows[0].pinned)
        assertEquals("Clipboard gốc có khoảng trắng:   Alpha  ", rows[0].originalText)

        assertEquals("Giá trị có dấu \\ và xuống dòng\nDòng tiếp theo\tTab 🌸", rows[1].value)
        assertEquals("Dòng(e4)", rows[1].nickname)
        assertEquals("https://example.com/path?q=a%20b&lang=vi#top", rows[2].value)
    }

    @Test
    fun plainUtf8TxtFixtureKeepsUnicodeAndLeadingTrailingSpaces() {
        val rows = DataTransfer.importTxt(fixture("plain_utf8.txt"))

        assertEquals(5, rows.size)
        assertEquals("Tên tiếng Việt: Đặng Thị Ánh", rows[0].value)
        assertEquals("ŠﾐE•Heo 🌸 🐉 🎮", rows[1].value)
        assertEquals("  Giữ khoảng trắng ở dòng này  ", rows.last().value)
    }

    @Test
    fun malformedJsonFixtureIsRejectedWithoutAnEmptyPreview() {
        assertNull(Store.previewImport(fixture("invalid_malformed.json").toString(Charsets.UTF_8)))
    }

    @Test
    fun unknownTxtVersionFixtureIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            DataTransfer.importTxt(fixture("invalid_unknown_version.txt"))
        }
    }

    @Test
    fun generatedStressCasesCoverTenToTenThousandRowsAndPreserveEndpoints() {
        listOf(10, 100, 500, 1_000, 5_000, 10_000).forEach { count ->
            val values = (1..count).map { index ->
                "fixture-$index | tiếng Việt | 🌸 |  ${index}  "
            }
            val bytes = values.joinToString("\n").toByteArray(Charsets.UTF_8)
            val imported = DataTransfer.importTxt(bytes)

            assertEquals("Wrong row count for generated fixture size $count", count, imported.size)
            assertEquals(values.first(), imported.first().value)
            assertEquals(values.last(), imported.last().value)
        }
    }

    @Test
    fun generatedBoundaryCasesEnforceTxtFiftyThousandRowLimit() {
        val exactlyAtLimit = (1..50_000).joinToString("\n") { "limit-$it" }
            .toByteArray(Charsets.UTF_8)
        val aboveLimit = (1..50_001).joinToString("\n") { "limit-$it" }
            .toByteArray(Charsets.UTF_8)

        assertEquals(50_000, DataTransfer.importTxt(exactlyAtLimit).size)
        assertThrows(IllegalArgumentException::class.java) {
            DataTransfer.importTxt(aboveLimit)
        }
    }
}
