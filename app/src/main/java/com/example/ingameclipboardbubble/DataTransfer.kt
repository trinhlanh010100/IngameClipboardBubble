package com.example.ingameclipboardbubble

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class IcbImportRow(
    val value: String,
    val groupName: String = "Chưa phân nhóm",
    val note: String = "",
    val favorite: Boolean = false,
    val nickname: String = "",
    val pinned: Boolean = false,
    val originalText: String = value
)

object DataTransfer {
    fun exportTxt(entries: List<IcbName>): ByteArray =
        entries.joinToString("\n") { it.value }.toByteArray(Charsets.UTF_8)

    fun exportTxtStructured(entries: List<IcbName>, groups: List<IcbGroup>): ByteArray {
        val byId = groups.associateBy { it.id }
        fun path(id: String): String {
            val parts = mutableListOf<String>()
            var current = byId[id]
            val seen = mutableSetOf<String>()
            while (current != null && seen.add(current.id)) {
                parts.add(current.name)
                current = current.parentId?.let { byId[it] }
            }
            return parts.asReversed().joinToString("/")
        }
        fun escape(value: String) = value.replace("\\", "\\\\")
            .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")
        val body = entries.joinToString("\n") { item ->
            "@${escape(path(item.groupId))}\n=${escape(item.value)}\n^${escape(item.nickname)}\n!${if (item.pinned) "1" else "0"}\n~${escape(item.originalText)}"
        }
        return ("#ICB-TXT/3\n" + body).toByteArray(Charsets.UTF_8)
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return bytes.copyOfRange(3, bytes.size).toString(Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16BE)
        }
        // Some Windows text editors save UTF-16 without a BOM.
        if (bytes.size >= 4 && bytes[1] == 0.toByte() && bytes[3] == 0.toByte()) {
            return bytes.toString(Charsets.UTF_16LE)
        }
        if (bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[2] == 0.toByte()) {
            return bytes.toString(Charsets.UTF_16BE)
        }
        return bytes.toString(Charsets.UTF_8)
    }

    fun importTxt(bytes: ByteArray): List<IcbImportRow> {
        if (bytes.isEmpty()) return emptyList()
        val text = decodeText(bytes).removePrefix("\uFEFF")
            .replace("\r\n", "\n").replace('\r', '\n')
        val lines = text.split('\n')
        val headerIndex = lines.indexOfFirst { it.isNotBlank() }
        val header = lines.getOrNull(headerIndex)?.trim().orEmpty()
        val structured = header == "#ICB-TXT/2" || header == "#ICB-TXT/3"
        if (!structured) {
            if (header.startsWith("#ICB-TXT/")) {
                throw IllegalArgumentException("Phiên bản TXT này chưa được hỗ trợ.")
            }
            val plainRows = lines.filter { it.isNotEmpty() }
            if (plainRows.size > 50_000) throw IllegalArgumentException("TXT vượt quá giới hạn 50.000 dòng.")
            return plainRows.map { IcbImportRow(it) }
        }

        fun unescape(value: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < value.length) {
                if (value[i] == '\\' && i + 1 < value.length) {
                    i++
                    out.append(when (value[i]) { 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; else -> value[i] })
                } else out.append(value[i])
                i++
            }
            return out.toString()
        }
        var groupPath = ""
        var value = ""
        var nickname = ""
        var pinned = false
        var originalText: String? = null
        val rows = mutableListOf<IcbImportRow>()
        fun flush() {
            if (value.isNotEmpty()) {
                if (rows.size >= 50_000) throw IllegalArgumentException("TXT vượt quá giới hạn 50.000 nội dung.")
                rows.add(IcbImportRow(value, groupPath.ifBlank { "Chưa phân nhóm" }, nickname = nickname, pinned = pinned, originalText = originalText ?: value))
            }
            value = ""; nickname = ""; pinned = false; originalText = null
        }
        lines.drop(headerIndex + 1).forEach { line ->
            when {
                line.startsWith("@") -> { flush(); groupPath = unescape(line.drop(1)) }
                line.startsWith("=") -> { flush(); value = unescape(line.drop(1)) }
                line.startsWith("^") -> nickname = unescape(line.drop(1))
                line.startsWith("!") -> pinned = line.drop(1) == "1"
                line.startsWith("~") -> originalText = unescape(line.drop(1))
            }
        }
        flush()
        return rows
    }

    private fun xml(value: String): String = buildString {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private fun cell(ref: String, value: String): String =
        "<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value)}</t></is></c>"

    fun exportXlsx(entries: List<IcbName>, groups: List<IcbGroup>): ByteArray {
        val byId = groups.associateBy { it.id }
        fun groupPath(id: String): String {
            val parts = mutableListOf<String>()
            var current = byId[id]
            val seen = mutableSetOf<String>()
            while (current != null && seen.add(current.id)) {
                parts.add(current.name)
                current = current.parentId?.let { byId[it] }
            }
            return parts.asReversed().joinToString("/")
        }
        val rows = mutableListOf<List<String>>()
        rows.add(listOf("Nội dung", "Thư mục", "Ghi chú", "Yêu thích", "Biệt danh", "Ghim", "Nội dung gốc"))
        entries.forEach { item ->
            rows.add(listOf(
                item.value,
                groupPath(item.groupId).ifBlank { "Chưa phân nhóm" },
                item.note,
                if (item.favorite) "Có" else "Không",
                item.nickname,
                if (item.pinned) "Có" else "Không",
                item.originalText
            ))
        }
        val sheet = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            rows.forEachIndexed { rowIndex, values ->
                val rowNumber = rowIndex + 1
                append("""<row r="$rowNumber">""")
                values.forEachIndexed { colIndex, value ->
                    val col = ('A'.code + colIndex).toChar()
                    append(cell("$col$rowNumber", value))
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }
        val files = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="ICB" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to sheet
        )
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            files.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    fun importXlsx(bytes: ByteArray): List<IcbImportRow> {
        val files = linkedMapOf<String, ByteArray>()
        var totalExpandedBytes = 0
        var zipEntryCount = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                zipEntryCount++
                if (zipEntryCount > 2000) throw IllegalArgumentException("Tệp Excel có quá nhiều thành phần.")
                val requiredXml = entry.name == "xl/sharedStrings.xml" ||
                    (entry.name.startsWith("xl/worksheets/") && entry.name.endsWith(".xml"))
                val output = if (!entry.isDirectory && requiredXml) ByteArrayOutputStream() else null
                val buffer = ByteArray(8192)
                var entryBytes = 0
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    entryBytes += count
                    totalExpandedBytes += count
                    if ((requiredXml && entryBytes > 20 * 1024 * 1024) || totalExpandedBytes > 50 * 1024 * 1024) {
                        throw IllegalArgumentException("Nội dung Excel sau giải nén vượt quá giới hạn an toàn.")
                    }
                    output?.write(buffer, 0, count)
                }
                if (output != null) files[entry.name] = output.toByteArray()
                zip.closeEntry()
            }
        }
        val sheetBytes = files["xl/worksheets/sheet1.xml"]
            ?: files.filterKeys { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
                .values.firstOrNull()
            ?: throw IllegalArgumentException("Không tìm thấy trang tính trong tệp Excel.")
        val shared = files["xl/sharedStrings.xml"]?.let { parseSharedStrings(it.toString(Charsets.UTF_8)) } ?: emptyList()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(sheetBytes.toString(Charsets.UTF_8)))
        val rows = mutableListOf<IcbImportRow>()
        var row = mutableMapOf<Int, String>()
        var cellRef = ""
        var cellType = ""
        var cellValue = ""
        var inCell = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> row = mutableMapOf()
                    "c" -> {
                        inCell = true
                        cellRef = parser.getAttributeValue(null, "r") ?: ""
                        cellType = parser.getAttributeValue(null, "t") ?: ""
                        cellValue = ""
                    }
                    "t", "v" -> if (inCell) cellValue += parser.nextText()
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "c" -> {
                        val col = cellRef.takeWhile { it.isLetter() }
                        val index = col.fold(0) { acc, ch -> acc * 26 + (ch.uppercaseChar().code - 'A'.code + 1) } - 1
                        val value = if (cellType == "s") shared.getOrNull(cellValue.toIntOrNull() ?: -1) ?: "" else cellValue
                        if (index >= 0) row[index] = value
                        inCell = false
                    }
                    "row" -> {
                        if (row.isNotEmpty()) {
                            val name = row[0] ?: ""
                            if (!name.equals("Tên ingame", true) && !name.equals("Nội dung", true) && !name.equals("Content", true) && name.isNotEmpty()) {
                                if (rows.size >= 50_000) throw IllegalArgumentException("Excel vượt quá giới hạn 50.000 nội dung.")
                                rows.add(IcbImportRow(
                                name,
                                row[1]?.ifEmpty { "Chưa phân nhóm" } ?: "Chưa phân nhóm",
                                row[2] ?: "",
                                (row[3] ?: "").equals("Có", true) || (row[3] ?: "") == "1",
                                row[4] ?: "",
                                (row[5] ?: "").equals("Có", true) || (row[5] ?: "") == "1",
                                row[6] ?: name
                                ))
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        if (rows.isEmpty()) throw IllegalArgumentException("Excel không có nội dung hợp lệ.")
        return rows
    }

    private fun parseSharedStrings(xmlText: String): List<String> {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(xmlText))
        val values = mutableListOf<String>()
        var inItem = false
        var value = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inItem = true; value = StringBuilder() }
                    "t" -> if (inItem) value.append(parser.nextText())
                }
                XmlPullParser.END_TAG -> if (parser.name == "si") {
                    values.add(value.toString())
                    inItem = false
                }
            }
            event = parser.next()
        }
        return values
    }
}
