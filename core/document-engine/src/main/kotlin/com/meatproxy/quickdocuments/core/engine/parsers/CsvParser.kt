package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SheetData
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

class CsvParser {
    fun parse(file: File, displayName: String): ParsedDocument.Spreadsheet {
        val sampleLines = mutableListOf<String>()
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            repeat(10) {
                val line = reader.readLine() ?: return@repeat
                if (line.isNotBlank()) sampleLines += line
            }
        }
        val delimiter = detectDelimiter(displayName, sampleLines)
        val rows = mutableListOf<List<String>>()
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            parseStream(reader, delimiter, rows, MAX_ROWS)
        }

        val maxCols = rows.maxOfOrNull { it.size } ?: 0
        val headers = if (rows.isNotEmpty()) {
            rows.first().let { first ->
                if (first.size == maxCols) first else first + List(maxCols - first.size) { "" }
            }
        } else {
            emptyList()
        }
        val dataRows = if (rows.size > 1) {
            rows.drop(1).map { row ->
                if (row.size == maxCols) row else row + List(maxCols - row.size) { "" }
            }
        } else {
            emptyList()
        }

        val sheetName = displayName.substringBeforeLast('.')
        return ParsedDocument.Spreadsheet(
            title = sheetName,
            format = DocumentFormat.CSV,
            outline = listOf(OutlineItem("csv_0", sheetName, 1, 0)),
            metadata = mapOf("delimiter" to delimiterLabel(delimiter), "rows" to dataRows.size.toString()),
            sheets = listOf(
                SheetData(
                    name = sheetName,
                    headers = headers,
                    rows = dataRows,
                    columnCount = maxCols
                )
            )
        )
    }

    private fun detectDelimiter(displayName: String, sample: List<String>): Char {
        if (displayName.lowercase().endsWith(".tsv")) return '\t'
        if (sample.isEmpty()) return ','
        val candidates = listOf(',', '\t', ';', '|')
        return candidates.maxByOrNull { delim ->
            sample.sumOf { line -> line.count { it == delim } }
        }?.takeIf { delim -> sample.any { it.contains(delim) } } ?: ','
    }

    private fun delimiterLabel(delimiter: Char): String = when (delimiter) {
        '\t' -> "Tab (TSV)"
        ';' -> "Semicolon"
        '|' -> "Pipe"
        else -> "Comma (CSV)"
    }

    private fun parseStream(reader: BufferedReader, delimiter: Char, outRows: MutableList<List<String>>, maxRows: Int) {
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var cInt = reader.read()
        var isFirstChar = true

        while (cInt != -1 && outRows.size < maxRows) {
            val ch = cInt.toChar()
            if (isFirstChar && ch == '\uFEFF') {
                isFirstChar = false
                cInt = reader.read()
                continue
            }
            isFirstChar = false

            if (inQuotes) {
                if (ch == '"') {
                    val next = reader.read()
                    if (next == '"'.code) {
                        field.append('"')
                        cInt = reader.read()
                        continue
                    } else {
                        inQuotes = false
                        cInt = next
                        continue
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> if (field.isEmpty()) inQuotes = true else field.append(ch)
                    delimiter -> {
                        currentRow += field.toString().trim()
                        field.setLength(0)
                    }
                    '\r' -> Unit
                    '\n' -> {
                        currentRow += field.toString().trim()
                        field.setLength(0)
                        if (currentRow.any { it.isNotEmpty() }) {
                            outRows += currentRow.toList()
                        }
                        currentRow.clear()
                    }
                    else -> field.append(ch)
                }
            }
            cInt = reader.read()
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += field.toString().trim()
            if (currentRow.any { it.isNotEmpty() } && outRows.size < maxRows) {
                outRows += currentRow.toList()
            }
        }
    }

    companion object {
        private const val MAX_ROWS = 10_000
    }
}
