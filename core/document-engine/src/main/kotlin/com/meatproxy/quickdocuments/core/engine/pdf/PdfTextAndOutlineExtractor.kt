package com.meatproxy.quickdocuments.core.engine.pdf

import android.content.Context
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SearchMatch
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object PdfBoxInitializer {
    private val initialized = AtomicBoolean(false)

    fun ensureInitialized(context: Context) {
        if (initialized.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }
}

class PdfTextAndOutlineExtractor {
    fun inspect(file: File, displayName: String): ParsedDocument.PagedPdf {
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()
        var pageCount = 0
        var docTitle = displayName.substringBeforeLast('.')

        runCatching {
            PDDocument.load(file).use { doc ->
                pageCount = doc.numberOfPages
                val info = doc.documentInformation
                if (!info?.title.isNullOrBlank()) {
                    docTitle = info.title.trim()
                    metadata["title"] = docTitle
                }
                if (!info?.author.isNullOrBlank()) metadata["author"] = info.author.trim()
                metadata["pages"] = pageCount.toString()

                val rootOutline = doc.documentCatalog?.documentOutline
                if (rootOutline != null) {
                    collectOutline(doc, rootOutline.firstChild, level = 1, out = outline)
                }
            }
        }

        return ParsedDocument.PagedPdf(
            title = docTitle,
            outline = outline,
            metadata = metadata,
            pageCount = pageCount,
            sourcePath = file.absolutePath
        )
    }

    suspend fun searchPdf(file: File, query: String, maxMatches: Int = 200): List<SearchMatch> =
        withContext(Dispatchers.Default) {
            val needle = query.trim()
            if (needle.isEmpty() || !file.exists()) return@withContext emptyList()
            val matches = mutableListOf<SearchMatch>()
            val lowerNeedle = needle.lowercase()

            runCatching {
                PDDocument.load(file).use { doc ->
                    val total = doc.numberOfPages
                    for (pageNum in 1..total) {
                        if (matches.size >= maxMatches) break
                        val pageText = StringBuilder()
                        val charPositions = ArrayList<com.tom_roush.pdfbox.text.TextPosition?>()

                        val stripper = object : PDFTextStripper() {
                            override fun writeString(
                                text: String?,
                                textPositions: MutableList<com.tom_roush.pdfbox.text.TextPosition>?
                            ) {
                                if (textPositions.isNullOrEmpty()) {
                                    if (!text.isNullOrEmpty()) {
                                        pageText.append(text)
                                        repeat(text.length) { charPositions.add(null) }
                                    }
                                    return
                                }
                                for (tp in textPositions) {
                                    val u = tp.unicode
                                    if (!u.isNullOrEmpty()) {
                                        pageText.append(u)
                                        repeat(u.length) { charPositions.add(tp) }
                                    }
                                }
                            }

                            override fun writeWordSeparator() {
                                pageText.append(' ')
                                charPositions.add(null)
                            }

                            override fun writeLineSeparator() {
                                pageText.append('\n')
                                charPositions.add(null)
                            }
                        }.apply {
                            startPage = pageNum
                            endPage = pageNum
                            sortByPosition = true
                        }

                        stripper.getText(doc)
                        val text = pageText.toString()
                        if (text.isEmpty()) continue

                        val lower = text.lowercase()
                        var searchFrom = 0
                        while (matches.size < maxMatches) {
                            val idx = lower.indexOf(lowerNeedle, searchFrom)
                            if (idx < 0) break
                            val endIdx = (idx + lowerNeedle.length).coerceAtMost(text.length)
                            val snippetStart = (idx - 35).coerceAtLeast(0)
                            val snippetEnd = (endIdx + 55).coerceAtMost(text.length)
                            val snippet = text.substring(snippetStart, snippetEnd)
                                .replace('\n', ' ')
                                .replace('\r', ' ')
                                .trim()

                            val rects = buildHighlightRects(charPositions, idx, endIdx)
                            matches += SearchMatch(
                                targetIndex = pageNum - 1,
                                snippet = "Page $pageNum: $snippet",
                                matchStart = idx,
                                matchEnd = endIdx,
                                highlightRects = rects
                            )
                            searchFrom = endIdx
                        }
                    }
                }
            }
            matches
        }

    private fun buildHighlightRects(
        charPositions: List<com.tom_roush.pdfbox.text.TextPosition?>,
        start: Int,
        end: Int
    ): List<com.meatproxy.quickdocuments.core.model.NormalizedRect> {
        val safeStart = start.coerceIn(0, charPositions.size)
        val safeEnd = end.coerceIn(safeStart, charPositions.size)
        val positions = ArrayList<com.tom_roush.pdfbox.text.TextPosition>()
        for (i in safeStart until safeEnd) {
            charPositions[i]?.let { positions.add(it) }
        }
        if (positions.isEmpty()) return emptyList()

        // Group glyphs by visual line so multi-line matches produce clean per-line boxes
        val lines = mutableListOf<MutableList<com.tom_roush.pdfbox.text.TextPosition>>()
        for (tp in positions) {
            val lastLine = lines.lastOrNull()
            if (lastLine == null) {
                lines.add(mutableListOf(tp))
            } else {
                val ref = lastLine.first()
                val tol = maxOf(ref.heightDir, ref.fontSizeInPt, 6f) * 1.15f
                if (kotlin.math.abs(tp.yDirAdj - ref.yDirAdj) <= tol) {
                    lastLine.add(tp)
                } else {
                    lines.add(mutableListOf(tp))
                }
            }
        }

        return lines.mapNotNull { line ->
            val first = line.firstOrNull() ?: return@mapNotNull null
            val pw = first.pageWidth.takeIf { it > 1f } ?: return@mapNotNull null
            val ph = first.pageHeight.takeIf { it > 1f } ?: return@mapNotNull null

            var minX = Float.MAX_VALUE
            var maxX = Float.MIN_VALUE
            var minTop = Float.MAX_VALUE
            var maxBottom = Float.MIN_VALUE
            for (tp in line) {
                val h = maxOf(tp.heightDir, tp.fontSizeInPt * 0.85f, 4f)
                val x0 = tp.xDirAdj
                val x1 = tp.xDirAdj + tp.widthDirAdj.coerceAtLeast(1f)
                val yTop = tp.yDirAdj - h * 1.18f
                val yBot = tp.yDirAdj + h * 0.28f
                if (x0 < minX) minX = x0
                if (x1 > maxX) maxX = x1
                if (yTop < minTop) minTop = yTop
                if (yBot > maxBottom) maxBottom = yBot
            }
            if (maxX <= minX || maxBottom <= minTop) return@mapNotNull null
            com.meatproxy.quickdocuments.core.model.NormalizedRect(
                left = (minX / pw).coerceIn(0f, 1f),
                top = (minTop / ph).coerceIn(0f, 1f),
                right = (maxX / pw).coerceIn(0f, 1f),
                bottom = (maxBottom / ph).coerceIn(0f, 1f)
            )
        }
    }

    fun extractAllText(file: File, maxPages: Int = 20): String {
        return runCatching {
            PDDocument.load(file).use { doc ->
                val stripper = PDFTextStripper().apply {
                    startPage = 1
                    endPage = doc.numberOfPages.coerceAtMost(maxPages)
                }
                stripper.getText(doc).orEmpty()
            }
        }.getOrDefault("")
    }

    private fun collectOutline(
        doc: PDDocument,
        first: PDOutlineItem?,
        level: Int,
        out: MutableList<OutlineItem>
    ) {
        var current = first
        while (current != null && out.size < 300) {
            val title = current.title?.trim().orEmpty()
            val pageIndex = resolvePageIndex(doc, current)
            if (title.isNotEmpty() && pageIndex >= 0) {
                out += OutlineItem(
                    id = "pdf_toc_${out.size}",
                    title = title,
                    level = level.coerceIn(1, 5),
                    targetIndex = pageIndex
                )
            }
            if (current.firstChild != null && level < 4) {
                collectOutline(doc, current.firstChild, level + 1, out)
            }
            current = current.nextSibling
        }
    }

    private fun resolvePageIndex(doc: PDDocument, item: PDOutlineItem): Int {
        return runCatching {
            val page = item.findDestinationPage(doc)
            if (page != null) {
                doc.pages.indexOf(page)
            } else {
                val dest = item.destination
                if (dest is PDPageDestination) dest.retrievePageNumber() else 0
            }
        }.getOrDefault(0).coerceAtLeast(0)
    }
}
