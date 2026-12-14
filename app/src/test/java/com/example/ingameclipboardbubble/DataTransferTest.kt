package com.example.ingameclipboardbubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DataTransferTest {
    @Test
    fun importsPlainUtf8TxtWithLfAndCrLf() {
        val lf = DataTransfer.importTxt("Alpha\nBeta\n".toByteArray(Charsets.UTF_8))
        val crlf = DataTransfer.importTxt("Alpha\r\nBeta\r\n".toByteArray(Charsets.UTF_8))

        assertEquals(listOf("Alpha", "Beta"), lf.map { it.value })
        assertEquals(listOf("Alpha", "Beta"), crlf.map { it.value })
    }

    @Test
    fun importsUtf8WithBom() {
        val payload = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Tên tiếng Việt\nNội dung 🌸".toByteArray(Charsets.UTF_8)

        val rows = DataTransfer.importTxt(payload)

        assertEquals(listOf("Tên tiếng Việt", "Nội dung 🌸"), rows.map { it.value })
    }

    @Test
    fun importsUtf16LittleEndianAndBigEndianWithBom() {
        val text = "Tên A\r\nTên B"
        val littleEndian = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            text.toByteArray(Charsets.UTF_16LE)
        val bigEndian = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            text.toByteArray(Charsets.UTF_16BE)

        assertEquals(listOf("Tên A", "Tên B"), DataTransfer.importTxt(littleEndian).map { it.value })
        assertEquals(listOf("Tên A", "Tên B"), DataTransfer.importTxt(bigEndian).map { it.value })
    }

    @Test
    fun importsUtf16WithoutBomWhenBytePatternIsUnambiguous() {
        val payload = "Alpha\nBeta".toByteArray(Charsets.UTF_16LE)

        assertEquals(listOf("Alpha", "Beta"), DataTransfer.importTxt(payload).map { it.value })
    }

    @Test
    fun importsUtf16BigEndianWithoutBomWhenBytePatternIsUnambiguous() {
        val payload = "Alpha\nBeta".toByteArray(Charsets.UTF_16BE)

        assertEquals(listOf("Alpha", "Beta"), DataTransfer.importTxt(payload).map { it.value })
    }

    @Test
    fun emptyTxtProducesNoRows() {
        assertEquals(emptyList<IcbImportRow>(), DataTransfer.importTxt(byteArrayOf()))
    }

    @Test
    fun importsStructuredV2WithWindowsLineEndingsAndLeadingBlankLines() {
        val payload = "\r\n#ICB-TXT/2\r\n@Thư mục\r\n=Tên A\r\n".toByteArray(Charsets.UTF_8)

        val rows = DataTransfer.importTxt(payload)

        assertEquals(1, rows.size)
        assertEquals("Tên A", rows.single().value)
        assertEquals("Thư mục", rows.single().groupName)
    }

    @Test
    fun structuredV3RoundTripPreservesUnicodeNicknamePinAndEscapedText() {
        val value = "Tên\\A\nDòng hai\t🌸"
        val entry = IcbName(
            id = "entry-1",
            value = value,
            groupId = "folder-1",
            createdAt = 1L,
            pinned = true,
            nickname = "Biệt danh"
        )
        val folder = IcbGroup(id = "folder-1", name = "Ảnh")

        val rows = DataTransfer.importTxt(DataTransfer.exportTxtStructured(listOf(entry), listOf(folder)))

        assertEquals(1, rows.size)
        assertEquals(value, rows.single().value)
        assertEquals("Ảnh", rows.single().groupName)
        assertEquals("Biệt danh", rows.single().nickname)
        assertEquals(true, rows.single().pinned)
    }

    @Test
    fun importsFiveThousandRowsWithoutDroppingContent() {
        val values = (1..5_000).map { "Nội dung $it" }
        val payload = values.joinToString("\n").toByteArray(Charsets.UTF_8)

        val rows = DataTransfer.importTxt(payload)

        assertEquals(5_000, rows.size)
        assertEquals(values.first(), rows.first().value)
        assertEquals(values.last(), rows.last().value)
    }

    @Test
    fun importsCommonListSizesWithoutDroppingRows() {
        listOf(10, 100, 500, 1_000, 5_000).forEach { size ->
            val values = (1..size).map { "Mục $it" }
            val rows = DataTransfer.importTxt(values.joinToString("\\n").toByteArray(Charsets.UTF_8))
            assertEquals("Số dòng nhập sai với bộ dữ liệu $size", size, rows.size)
            assertEquals(values.first(), rows.first().value)
            assertEquals(values.last(), rows.last().value)
        }
    }

    @Test
    fun rejectsTxtFilesAboveTheSafeRowLimit() {
        val payload = (1..50_001).joinToString("\n") { "Item $it" }.toByteArray(Charsets.UTF_8)

        assertThrows(IllegalArgumentException::class.java) {
            DataTransfer.importTxt(payload)
        }
    }

    @Test
    fun rejectsUnknownStructuredTxtVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            DataTransfer.importTxt("#ICB-TXT/99\n=value".toByteArray(Charsets.UTF_8))
        }
    }
}
