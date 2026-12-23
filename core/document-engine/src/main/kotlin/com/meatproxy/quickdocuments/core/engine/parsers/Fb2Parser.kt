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
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipFile

class Fb2Parser {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()
        val binaries = mutableMapOf<String, String>()

        if (OdtParser.isZipFile(file)) {
            ZipFile(file).use { zip ->
                val fb2Entry = zip.entries().asSequence().firstOrNull {
                    !it.isDirectory && it.name.endsWith(".fb2", ignoreCase = true)
                }
                if (fb2Entry != null) {
                    zip.getInputStream(fb2Entry).use { parseStream(it, blocks, outline, metadata, binaries) }
                }
            }
        } else {
            FileInputStream(file).use { parseStream(it, blocks, outline, metadata, binaries) }
        }

        // Resolve inline image references against parsed <binary> blocks
        val resolvedBlocks = blocks.map { block ->
            if (block is DocumentBlock.ImageBlock && block.base64Data == null && block.description.startsWith("#")) {
                val id = block.description.removePrefix("#")
                val b64 = binaries[id]
                if (b64 != null) block.copy(description = id, base64Data = b64) else block
            } else {
                block
            }
        }

        val title = metadata["book-title"]?.takeIf { it.isNotBlank() }
            ?: outline.firstOrNull()?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.FB2,
            outline = outline,
            metadata = metadata,
            blocks = resolvedBlocks
        )
    }

    private fun parseStream(
        stream: InputStream,
        blocks: MutableList<DocumentBlock>,
        outline: MutableList<OutlineItem>,
        metadata: MutableMap<String, String>,
        binaries: MutableMap<String, String>
    ) {
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var inBody = false
            private var inTitle = false
            private var inEpigraph = false
            private var inParagraph = false
            private var inSubtitle = false
            private var inPoemLine = false
            private var inBinary = false
            private var binaryId = ""
            private var sectionDepth = 0
            private var bold = false
            private var italic = false
            private var code = false
            private var metaTag: String? = null

            private val metaBuf = StringBuilder()
            private val binaryBuf = StringBuilder()
            private val currentSpans = mutableListOf<TextSpan>()
            private val titleSpans = mutableListOf<TextSpan>()
            private var headingCounter = 0

            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }.lowercase()
                when (tag) {
                    "book-title", "first-name", "last-name", "lang" -> if (!inBody) {
                        metaTag = tag
                        metaBuf.setLength(0)
                    }
                    "body" -> inBody = true
                    "section" -> if (inBody) sectionDepth++
                    "title" -> if (inBody) {
                        inTitle = true
                        titleSpans.clear()
                    }
                    "epigraph" -> if (inBody) inEpigraph = true
                    "subtitle" -> if (inBody) {
                        inSubtitle = true
                        currentSpans.clear()
                    }
                    "p" -> if (inBody) {
                        inParagraph = true
                        currentSpans.clear()
                    }
                    "v" -> if (inBody) {
                        inPoemLine = true
                        currentSpans.clear()
                    }
                    "strong" -> bold = true
                    "emphasis" -> italic = true
                    "code" -> code = true
                    "empty-line" -> if (inBody) blocks += DocumentBlock.Divider
                    "image" -> if (inBody) {
                        val href = OdtParser.attr(attributes, "href")
                        if (!href.isNullOrBlank()) {
                            blocks += DocumentBlock.ImageBlock(description = href)
                        }
                    }
                    "binary" -> {
                        inBinary = true
                        binaryId = attributes.getValue("id").orEmpty()
                        binaryBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inBinary) {
                    binaryBuf.append(ch, start, length)
                    return
                }
                if (metaTag != null) {
                    metaBuf.append(ch, start, length)
                    return
                }
                if (inParagraph || inSubtitle || inPoemLine) {
                    val t = String(ch, start, length)
                    if (t.isNotEmpty()) {
                        currentSpans += TextSpan(text = t, bold = bold, italic = italic, code = code)
                    }
                }
            }

            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }.lowercase()
                when (tag) {
                    "book-title", "first-name", "last-name", "lang" -> if (tag == metaTag) {
                        val value = metaBuf.toString().trim()
                        if (value.isNotEmpty()) metadata[tag] = value
                        metaTag = null
                    }
                    "strong" -> bold = false
                    "emphasis" -> italic = false
                    "code" -> code = false
                    "p" -> if (inParagraph) {
                        val text = currentSpans.plainText().trim()
                        if (text.isNotEmpty()) {
                            if (inTitle) {
                                if (titleSpans.isNotEmpty()) titleSpans += TextSpan(" ")
                                titleSpans.addAll(currentSpans)
                            } else if (inEpigraph) {
                                blocks += DocumentBlock.Quote(currentSpans.toList())
                            } else {
                                blocks += DocumentBlock.Paragraph(currentSpans.toList())
                            }
                        }
                        inParagraph = false
                    }
                    "v" -> if (inPoemLine) {
                        if (currentSpans.plainText().isNotBlank()) {
                            blocks += DocumentBlock.Quote(currentSpans.toList())
                        }
                        inPoemLine = false
                    }
                    "subtitle" -> if (inSubtitle) {
                        if (currentSpans.plainText().isNotBlank()) {
                            blocks += DocumentBlock.Heading(level = (sectionDepth + 1).coerceIn(2, 6), spans = currentSpans.toList())
                        }
                        inSubtitle = false
                    }
                    "title" -> if (inTitle) {
                        val text = titleSpans.plainText().trim()
                        if (text.isNotEmpty()) {
                            val level = sectionDepth.coerceIn(1, 6)
                            val id = "fb2_h_${++headingCounter}"
                            val idx = blocks.size
                            blocks += DocumentBlock.Heading(level = level, spans = titleSpans.toList(), anchorId = id)
                            outline += OutlineItem(id = id, title = text, level = level, targetIndex = idx)
                        }
                        inTitle = false
                    }
                    "epigraph" -> inEpigraph = false
                    "section" -> if (sectionDepth > 0) sectionDepth--
                    "body" -> inBody = false
                    "binary" -> if (inBinary) {
                        if (binaryId.isNotEmpty()) {
                            binaries[binaryId] = binaryBuf.toString().replace("\\s+".toRegex(), "")
                        }
                        inBinary = false
                    }
                }
            }
        })
    }
}
