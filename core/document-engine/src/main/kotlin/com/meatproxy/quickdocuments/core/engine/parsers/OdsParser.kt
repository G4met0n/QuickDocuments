package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SheetData
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

class OdsParser {
    fun parse(file: File, displayName: String): ParsedDocument.Spreadsheet {
        val sheets = mutableListOf<SheetData>()
        val outline = mutableListOf<OutlineItem>()
        val handler = OdsContentHandler(sheets, outline)

        if (OdtParser.isZipFile(file)) {
            ZipFile(file).use { zip ->
                val contentEntry = zip.getEntry("content.xml")
                if (contentEntry != null) {
                    zip.getInputStream(contentEntry).use { XmlStreamHelper.parseXml(it, handler) }
                }
            }
        } else {
            FileInputStream(file).use { XmlStreamHelper.parseXml(it, handler) }
        }

        return ParsedDocument.Spreadsheet(
            title = displayName.substringBeforeLast('.'),
            format = DocumentFormat.ODS,
            outline = outline,
            metadata = mapOf("sheets" to sheets.size.toString()),
            sheets = sheets
        )
    }

    private class OdsContentHandler(
        private val sheets: MutableList<SheetData>,
        private val outline: MutableList<OutlineItem>
    ) : DefaultHandler() {
        private var inTable = false
        private var sheetName = ""
        private var inRow = false
        private var rowRepeat = 1
        private var inCell = false
        private var cellRepeat = 1
        private var inParagraph = false

        private val cellBuf = StringBuilder()
        private val currentRow = mutableListOf<String>()
        private val currentSheetRows = mutableListOf<List<String>>()

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "table" -> {
                    inTable = true
                    sheetName = OdtParser.attr(attributes, "name") ?: "Sheet ${sheets.size + 1}"
                    currentSheetRows.clear()
                }
                "table-row" -> if (inTable) {
                    inRow = true
                    rowRepeat = (OdtParser.attr(attributes, "number-rows-repeated")?.toIntOrNull() ?: 1)
                        .coerceIn(1, MAX_REPEAT_EXPAND)
                    currentRow.clear()
                }
                "table-cell", "covered-table-cell" -> if (inRow) {
                    inCell = true
                    cellRepeat = (OdtParser.attr(attributes, "number-columns-repeated")?.toIntOrNull() ?: 1)
                        .coerceIn(1, MAX_COLUMNS)
                    cellBuf.setLength(0)
                }
                "p" -> if (inCell) {
                    inParagraph = true
                    if (cellBuf.isNotEmpty()) cellBuf.append('\n')
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inParagraph) cellBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "p" -> inParagraph = false
                "table-cell", "covered-table-cell" -> if (inCell) {
                    val value = cellBuf.toString().trim()
                    if (value.isNotEmpty()) {
                        val copies = cellRepeat.coerceAtMost(MAX_COLUMNS - currentRow.size)
                        repeat(copies) { currentRow += value }
                    } else {
                        // Guard against LibreOffice trailing 1024+ empty columns
                        val copies = cellRepeat.coerceAtMost(MAX_COLUMNS - currentRow.size)
                        if (copies > 0) repeat(copies) { currentRow += "" }
                    }
                    inCell = false
                }
                "table-row" -> if (inRow) {
                    // Trim trailing empty cells
                    while (currentRow.isNotEmpty() && currentRow.last().isEmpty()) {
                        currentRow.removeAt(currentRow.lastIndex)
                    }
                    if (currentRow.isNotEmpty()) {
                        val repeatCount = rowRepeat.coerceAtMost(MAX_ROWS - currentSheetRows.size)
                        val rowCopy = currentRow.toList()
                        repeat(repeatCount) { currentSheetRows += rowCopy }
                    }
                    inRow = false
                }
                "table" -> if (inTable) {
                    val maxCols = currentSheetRows.maxOfOrNull { it.size } ?: 0
                    val headers = (0 until maxCols).map { XlsxParser.colIndexToLetters(it) }
                    val normalized = currentSheetRows.map { row ->
                        if (row.size == maxCols) row else row + List(maxCols - row.size) { "" }
                    }
                    val idx = sheets.size
                    sheets += SheetData(
                        name = sheetName,
                        headers = headers,
                        rows = normalized,
                        columnCount = maxCols
                    )
                    outline += OutlineItem(
                        id = "ods_sheet_$idx",
                        title = sheetName,
                        level = 1,
                        targetIndex = idx
                    )
                    inTable = false
                }
            }
        }
    }

    companion object {
        private const val MAX_ROWS = 5_000
        private const val MAX_COLUMNS = 200
        private const val MAX_REPEAT_EXPAND = 128
    }
}
