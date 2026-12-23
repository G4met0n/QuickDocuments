package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SheetData
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile

class XlsxParser {
    fun parse(file: File, displayName: String): ParsedDocument.Spreadsheet {
        val sheets = mutableListOf<SheetData>()
        val outline = mutableListOf<OutlineItem>()

        ZipFile(file).use { zip ->
            val sharedStrings = zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseSharedStrings(it) }
            } ?: emptyList()

            val workbookRels = mutableMapOf<String, String>()
            zip.getEntry("xl/_rels/workbook.xml.rels")?.let { entry ->
                zip.getInputStream(entry).use { parseRels(it, workbookRels) }
            }

            val sheetSpecs = zip.getEntry("xl/workbook.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseWorkbookSheets(it, workbookRels) }
            } ?: emptyList()

            sheetSpecs.forEachIndexed { index, (sheetName, sheetPath) ->
                val entry = zip.getEntry(sheetPath) ?: return@forEachIndexed
                val rawRows = zip.getInputStream(entry).use { parseWorksheet(it, sharedStrings) }
                val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
                val headers = (0 until maxCols).map { colIndexToLetters(it) }
                val normalizedRows = rawRows.map { row ->
                    if (row.size == maxCols) row else row + List(maxCols - row.size) { "" }
                }
                sheets += SheetData(
                    name = sheetName,
                    headers = headers,
                    rows = normalizedRows,
                    columnCount = maxCols
                )
                outline += OutlineItem(
                    id = "sheet_$index",
                    title = sheetName,
                    level = 1,
                    targetIndex = index
                )
            }
        }

        return ParsedDocument.Spreadsheet(
            title = displayName.substringBeforeLast('.'),
            format = DocumentFormat.XLSX,
            outline = outline,
            metadata = mapOf("sheets" to sheets.size.toString()),
            sheets = sheets
        )
    }

    private fun parseSharedStrings(stream: java.io.InputStream): List<String> {
        val list = mutableListOf<String>()
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var inSi = false
            private var inT = false
            private val sb = StringBuilder()
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "si") {
                    inSi = true
                    sb.setLength(0)
                } else if (tag == "t" && inSi) {
                    inT = true
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) sb.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "t") inT = false
                if (tag == "si") {
                    list += sb.toString()
                    inSi = false
                }
            }
        })
        return list
    }

    private fun parseRels(stream: java.io.InputStream, rels: MutableMap<String, String>) {
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "Relationship") {
                    val id = attributes.getValue("Id")
                    val target = attributes.getValue("Target")
                    if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                        rels[id] = target
                    }
                }
            }
        })
    }

    private fun parseWorkbookSheets(
        stream: java.io.InputStream,
        rels: Map<String, String>
    ): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "sheet") {
                    val name = attributes.getValue("name") ?: "Sheet ${result.size + 1}"
                    var rId: String? = null
                    for (i in 0 until attributes.length) {
                        val aName = attributes.getLocalName(i).ifEmpty { attributes.getQName(i).substringAfter(':') }
                        if (aName == "id") rId = attributes.getValue(i)
                    }
                    val target = rId?.let { rels[it] } ?: "worksheets/sheet${result.size + 1}.xml"
                    val fullPath = if (target.startsWith("xl/")) target else "xl/${target.removePrefix("/")}"
                    result += name to fullPath
                }
            }
        })
        return result
    }

    private fun parseWorksheet(stream: java.io.InputStream, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var inRow = false
            private var inCell = false
            private var inValue = false
            private var inInlineText = false
            private var cellType = ""
            private var cellColIndex = 0
            private val cellBuf = StringBuilder()
            private val currentRow = mutableListOf<String>()

            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                when (tag) {
                    "row" -> {
                        inRow = true
                        currentRow.clear()
                    }
                    "c" -> if (inRow) {
                        inCell = true
                        cellType = attributes.getValue("t").orEmpty()
                        val ref = attributes.getValue("r").orEmpty()
                        cellColIndex = parseColumnIndex(ref).takeIf { it >= 0 } ?: currentRow.size
                        cellBuf.setLength(0)
                    }
                    "v" -> if (inCell) inValue = true
                    "t" -> if (inCell && cellType == "inlineStr") inInlineText = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inValue || inInlineText) cellBuf.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                when (tag) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> if (inCell) {
                        val raw = cellBuf.toString()
                        val value = when (cellType) {
                            "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: ""
                            "b" -> if (raw == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        val boundedCol = cellColIndex.coerceAtMost(MAX_COLUMNS - 1)
                        while (currentRow.size <= boundedCol) currentRow += ""
                        currentRow[boundedCol] = value
                        inCell = false
                    }
                    "row" -> if (inRow) {
                        if (rows.size < MAX_ROWS && currentRow.any { it.isNotEmpty() }) {
                            rows += currentRow.toList()
                        }
                        inRow = false
                    }
                }
            }
        })
        return rows
    }

    companion object {
        private const val MAX_ROWS = 5_000
        private const val MAX_COLUMNS = 200

        fun parseColumnIndex(cellRef: String): Int {
            var col = 0
            var found = false
            for (ch in cellRef) {
                if (ch in 'A'..'Z') {
                    col = col * 26 + (ch - 'A' + 1)
                    found = true
                } else if (ch in 'a'..'z') {
                    col = col * 26 + (ch - 'a' + 1)
                    found = true
                } else {
                    break
                }
            }
            return if (found) col - 1 else -1
        }

        fun colIndexToLetters(index: Int): String {
            var n = index
            val sb = StringBuilder()
            while (n >= 0) {
                sb.insert(0, ('A'.code + (n % 26)).toChar())
                n = (n / 26) - 1
            }
            return sb.toString()
        }
    }
}
