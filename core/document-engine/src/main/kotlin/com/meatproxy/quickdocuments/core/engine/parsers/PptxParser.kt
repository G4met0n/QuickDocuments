package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SlideContent
import com.meatproxy.quickdocuments.core.model.TextSpan
import com.meatproxy.quickdocuments.core.model.plainText
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile

class PptxParser {
    fun parse(file: File, displayName: String): ParsedDocument.SlideDeck {
        val slides = mutableListOf<SlideContent>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()

        ZipFile(file).use { zip ->
            val slideEntries = resolveSlideOrder(zip)
            slideEntries.forEachIndexed { idx, slidePath ->
                val relsPath = slidePath.replace("ppt/slides/", "ppt/slides/_rels/") + ".rels"
                val rels = mutableMapOf<String, String>()
                zip.getEntry(relsPath)?.let { relEntry ->
                    zip.getInputStream(relEntry).use { parseRels(it, rels) }
                }

                val notesTarget = rels.values.firstOrNull { it.contains("notesSlide", ignoreCase = true) }
                val notesPath = notesTarget?.let { resolveRelative("ppt/slides/", it) }
                val speakerNotes = notesPath?.let { path ->
                    zip.getEntry(path)?.let { entry ->
                        zip.getInputStream(entry).use { extractPlainSlideText(it) }
                    }
                }.orEmpty()

                val slideEntry = zip.getEntry(slidePath) ?: return@forEachIndexed
                val parsed = zip.getInputStream(slideEntry).use {
                    parseSlideXml(it, file.absolutePath, rels)
                }

                val slideTitle = parsed.title.ifBlank { "Slide ${idx + 1}" }
                slides += SlideContent(
                    index = idx,
                    title = slideTitle,
                    blocks = parsed.blocks,
                    speakerNotes = speakerNotes
                )
                outline += OutlineItem(
                    id = "slide_$idx",
                    title = "${idx + 1}. $slideTitle",
                    level = 1,
                    targetIndex = idx
                )
            }
        }

        metadata["slides"] = slides.size.toString()
        val title = slides.firstOrNull()?.title?.takeIf { !it.startsWith("Slide ") }
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.SlideDeck(
            title = title,
            format = DocumentFormat.PPTX,
            outline = outline,
            metadata = metadata,
            slides = slides
        )
    }

    private fun resolveSlideOrder(zip: ZipFile): List<String> {
        val presRels = mutableMapOf<String, String>()
        zip.getEntry("ppt/_rels/presentation.xml.rels")?.let { entry ->
            zip.getInputStream(entry).use { parseRels(it, presRels) }
        }
        val orderedRIds = mutableListOf<String>()
        zip.getEntry("ppt/presentation.xml")?.let { entry ->
            zip.getInputStream(entry).use { stream ->
                XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
                    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                        val tag = localName.ifEmpty { qName.substringAfter(':') }
                        if (tag == "sldId") {
                            for (i in 0 until attributes.length) {
                                val attrName = attributes.getLocalName(i).ifEmpty { attributes.getQName(i).substringAfter(':') }
                                if (attrName == "id") {
                                    val v = attributes.getValue(i)
                                    if (v.startsWith("rId")) orderedRIds += v
                                }
                            }
                        }
                    }
                })
            }
        }

        val resolved = orderedRIds.mapNotNull { rId ->
            presRels[rId]?.let { resolveRelative("ppt/", it) }
        }.filter { zip.getEntry(it) != null }

        if (resolved.isNotEmpty()) return resolved

        // Fallback: natural sort ppt/slides/slide*.xml
        val fallback = mutableListOf<String>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) {
                fallback += name
            }
        }
        return fallback.sortedWith(XmlStreamHelper::naturalCompare)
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

    private data class ParsedSlide(val title: String, val blocks: List<DocumentBlock>)

    private fun parseSlideXml(
        stream: java.io.InputStream,
        archivePath: String,
        rels: Map<String, String>
    ): ParsedSlide {
        val blocks = mutableListOf<DocumentBlock>()
        var detectedTitle = ""

        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var inShape = false
            private var isTitleShape = false
            private var inParagraph = false
            private var inText = false
            private var inTable = false
            private var inTableRow = false
            private var inTableCell = false
            private var bulletDepth = 0
            private var runBold = false
            private var runItalic = false

            private val textBuf = StringBuilder()
            private val spans = mutableListOf<TextSpan>()
            private val cellText = StringBuilder()
            private val rowCells = mutableListOf<String>()
            private val tableRows = mutableListOf<List<String>>()

            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                when (tag) {
                    "sp" -> {
                        inShape = true
                        isTitleShape = false
                    }
                    "ph" -> if (inShape) {
                        val type = attributes.getValue("type").orEmpty()
                        if (type == "title" || type == "ctrTitle") isTitleShape = true
                    }
                    "tbl" -> {
                        inTable = true
                        tableRows.clear()
                    }
                    "tr" -> if (inTable) {
                        inTableRow = true
                        rowCells.clear()
                    }
                    "tc" -> if (inTableRow) {
                        inTableCell = true
                        cellText.setLength(0)
                    }
                    "p" -> {
                        inParagraph = true
                        bulletDepth = 0
                        spans.clear()
                    }
                    "pPr" -> if (inParagraph) {
                        bulletDepth = attributes.getValue("lvl")?.toIntOrNull() ?: 0
                    }
                    "rPr" -> {
                        runBold = attributes.getValue("b") == "1"
                        runItalic = attributes.getValue("i") == "1"
                    }
                    "t" -> {
                        inText = true
                        textBuf.setLength(0)
                    }
                    "blip" -> {
                        for (i in 0 until attributes.length) {
                            val aName = attributes.getLocalName(i).ifEmpty { attributes.getQName(i).substringAfter(':') }
                            if (aName == "embed") {
                                val target = rels[attributes.getValue(i)]
                                if (!target.isNullOrBlank()) {
                                    val entryPath = resolveRelative("ppt/slides/", target)
                                    blocks += DocumentBlock.ImageBlock(
                                        description = entryPath.substringAfterLast('/'),
                                        archivePath = archivePath,
                                        archiveEntry = entryPath
                                    )
                                }
                            }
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
                        val t = textBuf.toString()
                        if (t.isNotEmpty()) {
                            spans += TextSpan(text = t, bold = runBold, italic = runItalic)
                        }
                        inText = false
                    }
                    "p" -> {
                        val plain = spans.plainText().trim()
                        if (plain.isNotEmpty()) {
                            when {
                                inTableCell -> {
                                    if (cellText.isNotEmpty()) cellText.append('\n')
                                    cellText.append(plain)
                                }
                                isTitleShape && detectedTitle.isEmpty() -> {
                                    detectedTitle = plain
                                    blocks += DocumentBlock.Heading(level = 1, spans = spans.toList())
                                }
                                bulletDepth > 0 || !isTitleShape -> {
                                    blocks += DocumentBlock.BulletItem(depth = bulletDepth, spans = spans.toList())
                                }
                                else -> blocks += DocumentBlock.Paragraph(spans = spans.toList())
                            }
                        }
                        inParagraph = false
                    }
                    "tc" -> if (inTableCell) {
                        rowCells += cellText.toString().trim()
                        inTableCell = false
                    }
                    "tr" -> if (inTableRow) {
                        if (rowCells.any { it.isNotEmpty() }) tableRows += rowCells.toList()
                        inTableRow = false
                    }
                    "tbl" -> if (inTable) {
                        if (tableRows.isNotEmpty()) {
                            blocks += DocumentBlock.TableBlock(
                                headers = tableRows.first(),
                                rows = tableRows.drop(1)
                            )
                        }
                        inTable = false
                    }
                    "sp" -> {
                        inShape = false
                        isTitleShape = false
                    }
                }
            }
        })

        return ParsedSlide(title = detectedTitle, blocks = blocks)
    }

    private fun extractPlainSlideText(stream: java.io.InputStream): String {
        val sb = StringBuilder()
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var inText = false
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "t") inText = true
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) sb.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "t") inText = false
                if (tag == "p" && sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
            }
        })
        return sb.toString().trim()
    }

    private fun resolveRelative(baseDir: String, target: String): String {
        val cleaned = target.removePrefix("/")
        if (cleaned.startsWith("ppt/")) return cleaned
        val parts = (baseDir + cleaned).split('/').toMutableList()
        val resolved = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "", "." -> Unit
                ".." -> if (resolved.isNotEmpty()) resolved.removeLast()
                else -> resolved.addLast(p)
            }
        }
        return resolved.joinToString("/")
    }
}
