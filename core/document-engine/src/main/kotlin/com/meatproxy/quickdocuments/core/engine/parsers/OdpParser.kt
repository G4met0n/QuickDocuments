package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SlideContent
import com.meatproxy.quickdocuments.core.model.TextSpan
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

class OdpParser {
    fun parse(file: File, displayName: String): ParsedDocument.SlideDeck {
        val slides = mutableListOf<SlideContent>()
        val outline = mutableListOf<OutlineItem>()
        val isZip = OdtParser.isZipFile(file)

        val handler = OdpContentHandler(
            archivePath = if (isZip) file.absolutePath else null,
            slides = slides,
            outline = outline
        )

        if (isZip) {
            ZipFile(file).use { zip ->
                val contentEntry = zip.getEntry("content.xml")
                if (contentEntry != null) {
                    zip.getInputStream(contentEntry).use { XmlStreamHelper.parseXml(it, handler) }
                }
            }
        } else {
            FileInputStream(file).use { XmlStreamHelper.parseXml(it, handler) }
        }

        val title = slides.firstOrNull()?.title?.takeIf { !it.startsWith("Slide ") }
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.SlideDeck(
            title = title,
            format = DocumentFormat.ODP,
            outline = outline,
            metadata = mapOf("slides" to slides.size.toString()),
            slides = slides
        )
    }

    private class OdpContentHandler(
        private val archivePath: String?,
        private val slides: MutableList<SlideContent>,
        private val outline: MutableList<OutlineItem>
    ) : DefaultHandler() {
        private var inPage = false
        private var inNotes = false
        private var isTitleFrame = false
        private var inParagraph = false
        private var listDepth = 0
        private var inTable = false
        private var inTableRow = false
        private var inTableCell = false

        private var pageName = ""
        private var slideTitle = ""
        private val slideBlocks = mutableListOf<DocumentBlock>()
        private val notesBuf = StringBuilder()
        private val textBuf = StringBuilder()
        private val cellBuf = StringBuilder()
        private val rowCells = mutableListOf<String>()
        private val tableRows = mutableListOf<List<String>>()

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "page" -> {
                    inPage = true
                    inNotes = false
                    pageName = OdtParser.attr(attributes, "name").orEmpty()
                    slideTitle = ""
                    slideBlocks.clear()
                    notesBuf.setLength(0)
                }
                "notes" -> if (inPage) inNotes = true
                "frame" -> if (inPage && !inNotes) {
                    val pClass = OdtParser.attr(attributes, "class").orEmpty()
                    isTitleFrame = pClass.equals("title", ignoreCase = true)
                }
                "list" -> if (inPage && !inNotes) listDepth++
                "table" -> if (inPage && !inNotes) {
                    inTable = true
                    tableRows.clear()
                }
                "table-row" -> if (inTable) {
                    inTableRow = true
                    rowCells.clear()
                }
                "table-cell" -> if (inTableRow) {
                    inTableCell = true
                    cellBuf.setLength(0)
                }
                "p" -> if (inPage) {
                    inParagraph = true
                    textBuf.setLength(0)
                }
                "image" -> if (inPage && !inNotes && archivePath != null) {
                    val href = OdtParser.attr(attributes, "href")
                    if (!href.isNullOrBlank()) {
                        slideBlocks += DocumentBlock.ImageBlock(
                            description = href.substringAfterLast('/'),
                            archivePath = archivePath,
                            archiveEntry = href.removePrefix("/")
                        )
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inParagraph) textBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "p" -> if (inParagraph) {
                    val line = textBuf.toString().trim()
                    if (line.isNotEmpty()) {
                        when {
                            inNotes -> {
                                if (notesBuf.isNotEmpty()) notesBuf.append('\n')
                                notesBuf.append(line)
                            }
                            inTableCell -> {
                                if (cellBuf.isNotEmpty()) cellBuf.append('\n')
                                cellBuf.append(line)
                            }
                            isTitleFrame && slideTitle.isEmpty() -> {
                                slideTitle = line
                                slideBlocks += DocumentBlock.Heading(level = 1, spans = listOf(TextSpan(line, bold = true)))
                            }
                            listDepth > 0 -> {
                                slideBlocks += DocumentBlock.BulletItem(
                                    depth = (listDepth - 1).coerceAtLeast(0),
                                    spans = listOf(TextSpan(line))
                                )
                            }
                            else -> slideBlocks += DocumentBlock.Paragraph(listOf(TextSpan(line)))
                        }
                    }
                    inParagraph = false
                }
                "list" -> if (listDepth > 0) listDepth--
                "table-cell" -> if (inTableCell) {
                    rowCells += cellBuf.toString().trim()
                    inTableCell = false
                }
                "table-row" -> if (inTableRow) {
                    if (rowCells.any { it.isNotEmpty() }) tableRows += rowCells.toList()
                    inTableRow = false
                }
                "table" -> if (inTable) {
                    if (tableRows.isNotEmpty()) {
                        slideBlocks += DocumentBlock.TableBlock(headers = tableRows.first(), rows = tableRows.drop(1))
                    }
                    inTable = false
                }
                "frame" -> isTitleFrame = false
                "notes" -> inNotes = false
                "page" -> if (inPage) {
                    val idx = slides.size
                    val finalTitle = slideTitle.ifBlank { pageName.ifBlank { "Slide ${idx + 1}" } }
                    slides += SlideContent(
                        index = idx,
                        title = finalTitle,
                        blocks = slideBlocks.toList(),
                        speakerNotes = notesBuf.toString().trim()
                    )
                    outline += OutlineItem(
                        id = "odp_slide_$idx",
                        title = "${idx + 1}. $finalTitle",
                        level = 1,
                        targetIndex = idx
                    )
                    inPage = false
                }
            }
        }
    }
}
