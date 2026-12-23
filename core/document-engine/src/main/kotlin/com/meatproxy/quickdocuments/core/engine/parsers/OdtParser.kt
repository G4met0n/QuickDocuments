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
import java.util.zip.ZipFile

class OdtParser {
    private data class StyleFlags(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val code: Boolean = false
    )

    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()
        val styles = mutableMapOf<String, StyleFlags>()

        val isZip = isZipFile(file)
        if (isZip) {
            ZipFile(file).use { zip ->
                zip.getEntry("meta.xml")?.let { entry ->
                    zip.getInputStream(entry).use { parseMeta(it, metadata) }
                }
                zip.getEntry("styles.xml")?.let { entry ->
                    zip.getInputStream(entry).use { parseStyles(it, styles) }
                }
                val contentEntry = zip.getEntry("content.xml")
                if (contentEntry != null) {
                    zip.getInputStream(contentEntry).use { parseStyles(it, styles) }
                    zip.getInputStream(contentEntry).use {
                        XmlStreamHelper.parseXml(
                            it,
                            OdtContentHandler(
                                archivePath = file.absolutePath,
                                styles = styles,
                                blocks = blocks,
                                outline = outline
                            )
                        )
                    }
                }
            }
        } else {
            // Flat OpenDocument (.fodt)
            FileInputStream(file).use { parseStyles(it, styles) }
            FileInputStream(file).use { parseMeta(it, metadata) }
            FileInputStream(file).use {
                XmlStreamHelper.parseXml(
                    it,
                    OdtContentHandler(
                        archivePath = null,
                        styles = styles,
                        blocks = blocks,
                        outline = outline
                    )
                )
            }
        }

        val title = metadata["title"]?.takeIf { it.isNotBlank() }
            ?: outline.firstOrNull()?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.ODT,
            outline = outline,
            metadata = metadata,
            blocks = blocks
        )
    }

    private fun parseMeta(stream: java.io.InputStream, metadata: MutableMap<String, String>) {
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var tagName: String? = null
            private val buf = StringBuilder()
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "title" || tag == "creator" || tag == "subject" || tag == "description") {
                    tagName = tag
                    buf.setLength(0)
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (tagName != null) buf.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == tagName) {
                    val v = buf.toString().trim()
                    if (v.isNotEmpty()) metadata[tag] = v
                    tagName = null
                }
            }
        })
    }

    private fun parseStyles(stream: java.io.InputStream, styles: MutableMap<String, StyleFlags>) {
        XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
            private var currentStyleName: String? = null
            override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "style") {
                    currentStyleName = attr(attributes, "name")
                } else if (tag == "text-properties" && currentStyleName != null) {
                    val weight = attr(attributes, "font-weight").orEmpty()
                    val slant = attr(attributes, "font-style").orEmpty()
                    val underline = attr(attributes, "text-underline-style").orEmpty()
                    val fontName = (attr(attributes, "font-name") ?: attr(attributes, "font-family")).orEmpty()
                    styles[currentStyleName!!] = StyleFlags(
                        bold = weight.equals("bold", true) || (weight.toIntOrNull() ?: 0) >= 600,
                        italic = slant.equals("italic", true) || slant.equals("oblique", true),
                        underline = underline.isNotEmpty() && !underline.equals("none", true),
                        code = fontName.contains("Mono", true) || fontName.contains("Courier", true)
                    )
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                val tag = localName.ifEmpty { qName.substringAfter(':') }
                if (tag == "style") currentStyleName = null
            }
        })
    }

    private class OdtContentHandler(
        private val archivePath: String?,
        private val styles: Map<String, StyleFlags>,
        private val blocks: MutableList<DocumentBlock>,
        private val outline: MutableList<OutlineItem>
    ) : DefaultHandler() {
        private var inBody = false
        private var inHeading = false
        private var headingLevel = 1
        private var inParagraph = false
        private var listDepth = 0
        private var inTable = false
        private var inTableRow = false
        private var inTableCell = false
        private var inBinaryData = false

        private val styleStack = ArrayDeque<StyleFlags>()
        private var currentLink: String? = null
        private val currentSpans = mutableListOf<TextSpan>()
        private val currentCellText = StringBuilder()
        private val currentRow = mutableListOf<String>()
        private val tableRows = mutableListOf<List<String>>()
        private val base64Buf = StringBuilder()
        private var headingCount = 0

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "text" -> if (qName.startsWith("office:") || uri?.contains("office") == true) inBody = true
                "list" -> if (inBody) listDepth++
                "table" -> if (inBody) {
                    inTable = true
                    tableRows.clear()
                }
                "table-row" -> if (inTable) {
                    inTableRow = true
                    currentRow.clear()
                }
                "table-cell" -> if (inTableRow) {
                    inTableCell = true
                    currentCellText.setLength(0)
                }
                "h" -> if (inBody) {
                    inHeading = true
                    headingLevel = (attr(attributes, "outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 6)
                    currentSpans.clear()
                    pushStyle(attr(attributes, "style-name"))
                }
                "p" -> if (inBody) {
                    inParagraph = true
                    currentSpans.clear()
                    pushStyle(attr(attributes, "style-name"))
                }
                "span" -> if (inHeading || inParagraph) {
                    pushStyle(attr(attributes, "style-name"))
                }
                "a" -> if (inHeading || inParagraph) {
                    currentLink = attr(attributes, "href")
                }
                "s" -> if (inHeading || inParagraph) {
                    val count = (attr(attributes, "c")?.toIntOrNull() ?: 1).coerceIn(1, 32)
                    appendSpan(" ".repeat(count))
                }
                "tab" -> if (inHeading || inParagraph) appendSpan("    ")
                "line-break" -> if (inHeading || inParagraph) appendSpan("\n")
                "image" -> if (inBody) {
                    val href = attr(attributes, "href")
                    if (!href.isNullOrBlank() && archivePath != null) {
                        blocks += DocumentBlock.ImageBlock(
                            description = href.substringAfterLast('/'),
                            archivePath = archivePath,
                            archiveEntry = href.removePrefix("/")
                        )
                    }
                }
                "binary-data" -> if (inBody) {
                    inBinaryData = true
                    base64Buf.setLength(0)
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inBinaryData) {
                base64Buf.append(ch, start, length)
                return
            }
            if (inHeading || inParagraph) {
                val text = String(ch, start, length)
                if (text.isNotEmpty()) appendSpan(text)
            }
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            val tag = localName.ifEmpty { qName.substringAfter(':') }
            when (tag) {
                "text" -> if (qName.startsWith("office:") || uri?.contains("office") == true) inBody = false
                "list" -> if (listDepth > 0) listDepth--
                "span" -> if (styleStack.isNotEmpty()) styleStack.removeLast()
                "a" -> currentLink = null
                "h" -> {
                    if (styleStack.isNotEmpty()) styleStack.removeLast()
                    val plain = currentSpans.plainText().trim()
                    if (plain.isNotEmpty()) {
                        val id = "odt_h_${++headingCount}"
                        val target = blocks.size
                        blocks += DocumentBlock.Heading(level = headingLevel, spans = currentSpans.toList(), anchorId = id)
                        outline += OutlineItem(id = id, title = plain, level = headingLevel, targetIndex = target)
                    }
                    inHeading = false
                }
                "p" -> {
                    if (styleStack.isNotEmpty()) styleStack.removeLast()
                    val plain = currentSpans.plainText().trim()
                    if (plain.isNotEmpty()) {
                        when {
                            inTableCell -> {
                                if (currentCellText.isNotEmpty()) currentCellText.append('\n')
                                currentCellText.append(plain)
                            }
                            listDepth > 0 -> blocks += DocumentBlock.BulletItem(
                                depth = (listDepth - 1).coerceAtLeast(0),
                                spans = currentSpans.toList()
                            )
                            else -> blocks += DocumentBlock.Paragraph(spans = currentSpans.toList())
                        }
                    }
                    inParagraph = false
                }
                "table-cell" -> if (inTableCell) {
                    currentRow += currentCellText.toString().trim()
                    inTableCell = false
                }
                "table-row" -> if (inTableRow) {
                    if (currentRow.any { it.isNotEmpty() }) tableRows += currentRow.toList()
                    inTableRow = false
                }
                "table" -> if (inTable) {
                    if (tableRows.isNotEmpty()) {
                        blocks += DocumentBlock.TableBlock(headers = tableRows.first(), rows = tableRows.drop(1))
                    }
                    inTable = false
                }
                "binary-data" -> if (inBinaryData) {
                    val b64 = base64Buf.toString().replace("\\s+".toRegex(), "")
                    if (b64.isNotEmpty()) {
                        blocks += DocumentBlock.ImageBlock(description = "Embedded image", base64Data = b64)
                    }
                    inBinaryData = false
                }
            }
        }

        private fun pushStyle(styleName: String?) {
            val base = styleStack.lastOrNull() ?: StyleFlags()
            val extra = styleName?.let { styles[it] } ?: StyleFlags()
            styleStack.addLast(
                StyleFlags(
                    bold = base.bold || extra.bold,
                    italic = base.italic || extra.italic,
                    underline = base.underline || extra.underline,
                    code = base.code || extra.code
                )
            )
        }

        private fun appendSpan(text: String) {
            val flags = styleStack.lastOrNull() ?: StyleFlags()
            currentSpans += TextSpan(
                text = text,
                bold = flags.bold,
                italic = flags.italic,
                underline = flags.underline,
                code = flags.code,
                linkUrl = currentLink
            )
        }
    }

    companion object {
        fun isZipFile(file: File): Boolean {
            if (!file.exists() || file.length() < 4) return false
            val header = ByteArray(4)
            FileInputStream(file).use { it.read(header) }
            return header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        }

        fun attr(attributes: Attributes, localName: String): String? {
            for (i in 0 until attributes.length) {
                val name = attributes.getLocalName(i).ifEmpty { attributes.getQName(i).substringAfter(':') }
                if (name == localName) return attributes.getValue(i)
            }
            return null
        }
    }
}
