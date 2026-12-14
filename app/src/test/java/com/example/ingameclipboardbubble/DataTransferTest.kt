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
            nickname = "Biệt danh",
            originalText = "Nguồn gốc: $value"
        )
        val folder = IcbGroup(id = "folder-1", name = "Ảnh")

        val rows = DataTransfer.importTxt(DataTransfer.exportTxtStructured(listOf(entry), listOf(folder)))

        assertEquals(1, rows.size)
        assertEquals(value, rows.single().value)
        assertEquals("Ảnh", rows.single().groupName)
        assertEquals("Biệt danh", rows.single().nickname)
        assertEquals(true, rows.single().pinned)
        assertEquals("Nguồn gốc: $value", rows.single().originalText)
    }

    @Test
    fun importsLegacyStructuredV3WithoutOriginalTextField() {
        val payload = "#ICB-TXT/3\n@Thư mục\n=Tên cũ\n^tag\n!1".toByteArray(Charsets.UTF_8)
        val row = DataTransfer.importTxt(payload).single()
        assertEquals("Tên cũ", row.value)
        assertEquals("Tên cũ", row.originalText)
        assertEquals("tag", row.nickname)
        assertEquals(true, row.pinned)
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
            val rows = DataTransfer.importTxt(values.joinToString("\n").toByteArray(Charsets.UTF_8))
            assertEquals("Số dòng nhập sai với bộ dữ liệu $size", size, rows.size)
            assertEquals(values.first(), rows.first().value)
            assertEquals(values.last(), rows.last().value)
        }
    }

    @Test
    fun xlsxRoundTripPreservesUnicodeSpecialCharactersAndMetadata() {
        val values = listOf(
            IcbName("id-1", "ŠﾐE•Heo & <Toufu> 🌸", "folder", 1L,
                favorite = true, note = "ghi chú & <tag>", pinned = true, nickname = "D5", originalText = "Clipboard thô: ŠﾐE•Heo 🌸"),
            IcbName("id-2", "Tên có dấu \"nháy\" và 'đơn'", "folder", 2L,
                originalText = "Tên có dấu \"nháy\" và 'đơn'")
        )
        val groups = listOf(IcbGroup("folder", "Thư mục & <đẹp>"))
        val exported = DataTransfer.exportXlsx(values, groups)

        val imported = DataTransfer.importXlsx(exported)

        assertEquals(2, imported.size)
        assertEquals(values[0].value, imported[0].value)
        assertEquals("Thư mục & <đẹp>", imported[0].groupName)
        assertEquals("ghi chú & <tag>", imported[0].note)
        assertEquals(true, imported[0].favorite)
        assertEquals("D5", imported[0].nickname)
        assertEquals(true, imported[0].pinned)
        assertEquals(values[0].originalText, imported[0].originalText)
        assertEquals(values[1].value, imported[1].value)
        assertEquals(values[1].originalText, imported[1].originalText)
    }

    @Test
    fun importsExternalXlsxUsingSharedStrings() {
        val sharedStrings = """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="6" uniqueCount="6"><si><t>ŠﾐE•Heo 🌸</t></si><si><t>Nhóm A</t></si><si><t>Ghi chú</t></si><si><t>Có</t></si><si><t>D5</t></si><si><t>Không</t></si></sst>"""
        val worksheet = """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="D1" t="s"><v>3</v></c><c r="E1" t="s"><v>4</v></c><c r="F1" t="s"><v>5</v></c></row></sheetData></worksheet>"""
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            listOf(
                "xl/sharedStrings.xml" to sharedStrings,
                "xl/worksheets/sheet1.xml" to worksheet
            ).forEach { (name, xml) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }

        val imported = DataTransfer.importXlsx(output.toByteArray())

        assertEquals(1, imported.size)
        assertEquals("ŠﾐE•Heo 🌸", imported.single().value)
        assertEquals("Nhóm A", imported.single().groupName)
        assertEquals("Ghi chú", imported.single().note)
        assertEquals(true, imported.single().favorite)
        assertEquals("D5", imported.single().nickname)
        assertEquals(false, imported.single().pinned)
    }

    @Test
    fun xlsxImportRejectsEmptyOrNonWorkbookZip() {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("readme.txt"))
            zip.write("not an Excel workbook".toByteArray())
            zip.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) {
            DataTransfer.importXlsx(output.toByteArray())
        }
    }

    @Test
    fun structuredTxtPreservesTrailingSpacesAndUnicodeExactly() {
        val exactValue = "  ŠﾐE•Heo  🌸  "
        val source = IcbName("exact", exactValue, "folder", 1L, nickname = "  D5  ", originalText = "Raw clipboard: $exactValue (  D5  )")
        val rows = DataTransfer.importTxt(
            DataTransfer.exportTxtStructured(listOf(source), listOf(IcbGroup("folder", "Nhóm")))
        )
        assertEquals(exactValue, rows.single().value)
        assertEquals("  D5  ", rows.single().nickname)
        assertEquals("Raw clipboard: $exactValue (  D5  )", rows.single().originalText)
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
