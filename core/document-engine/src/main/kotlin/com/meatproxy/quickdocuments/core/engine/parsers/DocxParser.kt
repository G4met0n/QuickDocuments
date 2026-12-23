package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import com.meatproxy.quickdocuments.core.model.plainText
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile

class DocxParser {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()
        val relationships = mutableMapOf<String, String>()

        ZipFile(file).use { zip ->
            zip.getEntry("docProps/core.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseCoreProps(it, metadata) }
            }
            zip.getEntry("word/_rels/document.xml.rels")?.let { entry ->
                zip.getInputStream(entry).use { parseRelationships(it, relationships) }
            }
            val docEntry = zip.getEntry("word/document.xml")
                ?: return ParsedDocument.RichFlow(
                    title = displayName,
                    format = DocumentFormat.DOCX,
                    outline = emptyList(),
                    metadata = metadata,
                    blocks = listOf(DocumentBlock.Paragraph(listOf(TextSpan("Empty DOCX document."))))
                )

            zip.getInputStream(docEntry).use { stream ->
                val handler = DocxDocumentHandler(
                    archivePath = file.absolutePath,
                    relationships = relationships,
                    blocks = blocks,
                    outline = outline
                )
                XmlStreamHelper.parseXml(stream, handler)
            }
        }

        val title = metadata["title"]?.takeIf { it.isNotBlank() }
            ?: outline.firstOrNull()?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.DOCX,
            outline = outline,
            metadata = metadata,
            blocks = blocks
        )
    }

    private fun parseCoreProps(stream: java.io.InputStream, metadata: MutableMap<String, String>) {
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var currentTag: String? = null
            private val buf = StringBuilder()
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "title" || tag == "creator" || tag == "subject") {
                    currentTag = tag
                    buf.setLength(0)
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (currentTag != null) buf.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == currentTag) {
                    val value = buf.toString().trim()
                    if (value.isNotEmpty()) metadata[tag] = value
                    currentTag = null
                }
            }
        })
    }

    private fun parseRelationships(stream: java.io.InputStream, rels: MutableMap<String, String>) {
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

    private class DocxDocumentHandler(
        private val archivePath: String,
        private val relationships: Map<String, String>,
        private val blocks: MutableList<DocumentBlock>,
        private val outline: MutableList<OutlineItem>
    ) : DefaultHandler() {
        private var inParagraph = false
        private var inRun = false
        private var inText = false
        private var inTable = false
        private var inTableRow = false
        private var inTableCell = false

        private var pStyle: String? = null
        private var isListItem = false
        private var listDepth = 0

        private var runBold = false
        private var runItalic = false
        private var runUnderline = false
        private var runStrike = false
        private var runCode = false
        private var currentLink: String? = null

        private val textBuf = StringBuilder()
        private val currentSpans = mutableListOf<TextSpan>()
        private val currentCellText = StringBuilder()
        private val currentTableRow = mutableListOf<String>()
        private val currentTableRows = mutableListOf<List<String>>()
        private var headingCounter = 0

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "tbl" -> {
                    inTable = true
                    currentTableRows.clear()
                }
                "tr" -> if (inTable) {
                    inTableRow = true
                    currentTableRow.clear()
                }
                "tc" -> if (inTableRow) {
                    inTableCell = true
                    currentCellText.setLength(0)
                }
                "p" -> {
                    inParagraph = true
                    pStyle = null
                    isListItem = false
                    listDepth = 0
                    currentSpans.clear()
                }
                "pStyle" -> if (inParagraph) {
                    pStyle = attrValue(attributes, "val")
                }
                "numPr" -> if (inParagraph) {
                    isListItem = true
                }
                "ilvl" -> if (inParagraph) {
                    listDepth = attrValue(attributes, "val")?.toIntOrNull() ?: 0
                }
                "hyperlink" -> {
                    val rId = attrValue(attributes, "id")
                    if (rId != null) currentLink = relationships[rId]
                }
                "r" -> {
                    inRun = true
                    runBold = false
                    runItalic = false
                    runUnderline = false
                    runStrike = false
                    runCode = false
                }
                "b" -> if (inRun) {
                    val v = attrValue(attributes, "val")
                    runBold = v == null || (v != "0" && !v.equals("false", ignoreCase = true))
                }
                "i" -> if (inRun) {
                    val v = attrValue(attributes, "val")
                    runItalic = v == null || (v != "0" && !v.equals("false", ignoreCase = true))
                }
                "u" -> if (inRun) {
                    val v = attrValue(attributes, "val")
                    runUnderline = v == null || !v.equals("none", ignoreCase = true)
                }
                "strike" -> if (inRun) {
                    val v = attrValue(attributes, "val")
                    runStrike = v == null || (v != "0" && !v.equals("false", ignoreCase = true))
                }
                "rFonts" -> if (inRun) {
                    val font = attrValue(attributes, "ascii") ?: attrValue(attributes, "hAnsi") ?: ""
                    if (font.contains("Courier", true) || font.contains("Consolas", true) || font.contains("Mono", true)) {
                        runCode = true
                    }
                }
                "t" -> if (inRun) {
                    inText = true
                    textBuf.setLength(0)
                }
                "tab" -> if (inRun) appendRunText("    ")
                "br" -> if (inRun) appendRunText("\n")
                "blip" -> {
                    val embedId = attrValue(attributes, "embed")
                    val target = embedId?.let { relationships[it] }
                    if (!target.isNullOrBlank()) {
                        val normalized = if (target.startsWith("word/")) target else "word/${target.removePrefix("/")}"
                        blocks += DocumentBlock.ImageBlock(
                            description = target.substringAfterLast('/'),
                            archivePath = archivePath,
                            archiveEntry = normalized
                        )
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) textBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "t" -> {
                    if (inText) {
                        appendRunText(textBuf.toString())
                        inText = false
                    }
                }
                "r" -> inRun = false
                "hyperlink" -> currentLink = null
                "p" -> {
                    if (inTableCell) {
                        val line = currentSpans.plainText().trim()
                        if (line.isNotEmpty()) {
                            if (currentCellText.isNotEmpty()) currentCellText.append('\n')
                            currentCellText.append(line)
                        }
                    } else if (currentSpans.isNotEmpty() && currentSpans.plainText().isNotBlank()) {
                        emitParagraph()
                    }
                    inParagraph = false
                }
                "tc" -> if (inTableCell) {
                    currentTableRow += currentCellText.toString().trim()
                    inTableCell = false
                }
                "tr" -> if (inTableRow) {
                    if (currentTableRow.any { it.isNotEmpty() }) {
                        currentTableRows += currentTableRow.toList()
                    }
                    inTableRow = false
                }
                "tbl" -> if (inTable) {
                    if (currentTableRows.isNotEmpty()) {
                        val headers = currentTableRows.first()
                        val body = if (currentTableRows.size > 1) currentTableRows.drop(1) else emptyList()
                        blocks += DocumentBlock.TableBlock(headers = headers, rows = body)
                    }
                    inTable = false
                }
            }
        }

        private fun appendRunText(text: String) {
            if (text.isEmpty()) return
            currentSpans += TextSpan(
                text = text,
                bold = runBold,
                italic = runItalic,
                underline = runUnderline,
                strikethrough = runStrike,
                code = runCode,
                linkUrl = currentLink
            )
        }

        private fun emitParagraph() {
            val style = pStyle.orEmpty()
            val headingLevel = when {
                style.equals("Title", ignoreCase = true) -> 1
                style.equals("Subtitle", ignoreCase = true) -> 2
                style.startsWith("Heading", ignoreCase = true) ->
                    style.removePrefix("Heading").removePrefix("heading").trim().toIntOrNull()?.coerceIn(1, 6)
                style.matches(Regex("^H[1-6]$", RegexOption.IGNORE_CASE)) ->
                    style.substring(1).toIntOrNull()
                else -> null
            }

            if (headingLevel != null) {
                val anchorId = "h_${++headingCounter}"
                val targetIndex = blocks.size
                blocks += DocumentBlock.Heading(
                    level = headingLevel,
                    spans = currentSpans.toList(),
                    anchorId = anchorId
                )
                outline += OutlineItem(
                    id = anchorId,
                    title = currentSpans.plainText().trim(),
                    level = headingLevel,
                    targetIndex = targetIndex
                )
            } else if (isListItem) {
                blocks += DocumentBlock.BulletItem(
                    depth = listDepth,
                    spans = currentSpans.toList()
                )
            } else if (style.contains("Quote", ignoreCase = true)) {
                blocks += DocumentBlock.Quote(spans = currentSpans.toList())
            } else {
                blocks += DocumentBlock.Paragraph(spans = currentSpans.toList())
            }
        }

        private fun attrValue(attributes: Attributes, localName: String): String? {
            for (i in 0 until attributes.length) {
                val attrLocal = attributes.getLocalName(i).ifEmpty { attributes.getQName(i).substringAfter(':') }
                if (attrLocal == localName) return attributes.getValue(i)
            }
            return null
        }
    }
}
