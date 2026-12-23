package com.meatproxy.quickdocuments.core.engine.search

import com.meatproxy.quickdocuments.core.engine.pdf.PdfTextAndOutlineExtractor
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SearchMatch
import com.meatproxy.quickdocuments.core.model.plainText
import java.io.File

class DocumentSearchEngine(
    private val pdfExtractor: PdfTextAndOutlineExtractor = PdfTextAndOutlineExtractor()
) {
    suspend fun search(document: ParsedDocument, query: String, maxMatches: Int = 250): List<SearchMatch> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val lowerNeedle = needle.lowercase()

        return when (document) {
            is ParsedDocument.RichFlow -> searchBlocks(document.blocks, lowerNeedle, maxMatches)
            is ParsedDocument.SlideDeck -> searchSlides(document, lowerNeedle, maxMatches)
            is ParsedDocument.Spreadsheet -> searchSpreadsheet(document, lowerNeedle, maxMatches)
            is ParsedDocument.CodeLines -> searchCodeLines(document, lowerNeedle, maxMatches)
            is ParsedDocument.PagedPdf -> pdfExtractor.searchPdf(File(document.sourcePath), needle, maxMatches)
            is ParsedDocument.PagedComic -> document.entryNames.mapIndexedNotNull { idx, name ->
                val hit = name.lowercase().indexOf(lowerNeedle)
                if (hit >= 0) SearchMatch(idx, name, hit, hit + lowerNeedle.length) else null
            }
        }
    }

    private fun searchBlocks(
        blocks: List<DocumentBlock>,
        lowerNeedle: String,
        maxMatches: Int
    ): List<SearchMatch> {
        val matches = mutableListOf<SearchMatch>()
        blocks.forEachIndexed { index, block ->
            if (matches.size >= maxMatches) return matches
            val text = blockToSearchableText(block)
            if (text.isEmpty()) return@forEachIndexed
            val lower = text.lowercase()
            var pos = 0
            while (matches.size < maxMatches) {
                val hit = lower.indexOf(lowerNeedle, pos)
                if (hit < 0) break
                val start = (hit - 30).coerceAtLeast(0)
                val end = (hit + lowerNeedle.length + 50).coerceAtMost(text.length)
                matches += SearchMatch(
                    targetIndex = index,
                    snippet = text.substring(start, end).replace('\n', ' ').trim(),
                    matchStart = hit,
                    matchEnd = hit + lowerNeedle.length
                )
                pos = hit + lowerNeedle.length
            }
        }
        return matches
    }

    private fun searchSlides(
        deck: ParsedDocument.SlideDeck,
        lowerNeedle: String,
        maxMatches: Int
    ): List<SearchMatch> {
        val matches = mutableListOf<SearchMatch>()
        deck.slides.forEachIndexed { slideIdx, slide ->
            if (matches.size >= maxMatches) return matches
            val combined = buildString {
                append(slide.title)
                slide.blocks.forEach { b ->
                    val t = blockToSearchableText(b)
                    if (t.isNotEmpty()) append(" ").append(t)
                }
                if (slide.speakerNotes.isNotBlank()) append(" [Notes] ").append(slide.speakerNotes)
            }
            val lower = combined.lowercase()
            var pos = 0
            while (matches.size < maxMatches) {
                val hit = lower.indexOf(lowerNeedle, pos)
                if (hit < 0) break
                val start = (hit - 25).coerceAtLeast(0)
                val end = (hit + lowerNeedle.length + 45).coerceAtMost(combined.length)
                matches += SearchMatch(
                    targetIndex = slideIdx,
                    snippet = "Slide ${slideIdx + 1}: ${combined.substring(start, end).trim()}",
                    matchStart = hit,
                    matchEnd = hit + lowerNeedle.length
                )
                pos = hit + lowerNeedle.length
            }
        }
        return matches
    }

    private fun searchSpreadsheet(
        sheetDoc: ParsedDocument.Spreadsheet,
        lowerNeedle: String,
        maxMatches: Int
    ): List<SearchMatch> {
        val matches = mutableListOf<SearchMatch>()
        sheetDoc.sheets.forEachIndexed { sheetIdx, sheet ->
            sheet.rows.forEachIndexed { rowIdx, row ->
                row.forEachIndexed { colIdx, cell ->
                    if (matches.size >= maxMatches) return matches
                    val hit = cell.lowercase().indexOf(lowerNeedle)
                    if (hit >= 0) {
                        val colLetter = sheet.headers.getOrNull(colIdx) ?: "C${colIdx + 1}"
                        matches += SearchMatch(
                            targetIndex = rowIdx,
                            snippet = "${sheet.name} [$colLetter${rowIdx + 1}]: $cell",
                            matchStart = hit,
                            matchEnd = hit + lowerNeedle.length,
                            secondaryIndex = sheetIdx
                        )
                    }
                }
            }
        }
        return matches
    }

    private fun searchCodeLines(
        codeDoc: ParsedDocument.CodeLines,
        lowerNeedle: String,
        maxMatches: Int
    ): List<SearchMatch> {
        val matches = mutableListOf<SearchMatch>()
        codeDoc.lines.forEachIndexed { lineIdx, line ->
            if (matches.size >= maxMatches) return matches
            val lower = line.lowercase()
            var pos = 0
            while (matches.size < maxMatches) {
                val hit = lower.indexOf(lowerNeedle, pos)
                if (hit < 0) break
                matches += SearchMatch(
                    targetIndex = lineIdx,
                    snippet = "Line ${lineIdx + 1}: ${line.trim().take(90)}",
                    matchStart = hit,
                    matchEnd = hit + lowerNeedle.length
                )
                pos = hit + lowerNeedle.length
            }
        }
        return matches
    }

    private fun blockToSearchableText(block: DocumentBlock): String = when (block) {
        is DocumentBlock.Heading -> block.spans.plainText()
        is DocumentBlock.Paragraph -> block.spans.plainText()
        is DocumentBlock.BulletItem -> block.spans.plainText()
        is DocumentBlock.NumberedItem -> block.spans.plainText()
        is DocumentBlock.Quote -> block.spans.plainText()
        is DocumentBlock.Callout -> "${block.title}: ${block.spans.plainText()}"
        is DocumentBlock.CodeBlock -> block.code
        is DocumentBlock.TableBlock -> (listOf(block.headers) + block.rows).flatten().joinToString(" ")
        is DocumentBlock.ImageBlock -> block.description
        DocumentBlock.Divider -> ""
    }
}
