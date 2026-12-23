package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

class EpubParser(
    private val htmlParser: HtmlMhtmlParser = HtmlMhtmlParser()
) {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()

        ZipFile(file).use { zip ->
            val opfPath = findOpfPath(zip)
            if (opfPath == null) {
                return ParsedDocument.RichFlow(
                    title = displayName.substringBeforeLast('.'),
                    format = DocumentFormat.EPUB,
                    outline = emptyList(),
                    metadata = emptyMap(),
                    blocks = listOf(DocumentBlock.Paragraph(listOf(TextSpan("Unable to locate EPUB package manifest."))))
                )
            }

            val baseDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val manifest = mutableMapOf<String, String>()
            val spineIds = mutableListOf<String>()

            zip.getEntry(opfPath)?.let { entry ->
                zip.getInputStream(entry).use { stream ->
                    XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
                        private var metaTag: String? = null
                        private val buf = StringBuilder()

                        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                            val tag = localName.ifEmpty { qName.substringAfter(':') }
                            when (tag) {
                                "title", "creator", "language", "publisher" -> {
                                    metaTag = tag
                                    buf.setLength(0)
                                }
                                "item" -> {
                                    val id = attributes.getValue("id")
                                    val href = attributes.getValue("href")
                                    if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                        manifest[id] = baseDir + href.removePrefix("/")
                                    }
                                }
                                "itemref" -> {
                                    val idref = attributes.getValue("idref")
                                    if (!idref.isNullOrBlank()) spineIds += idref
                                }
                            }
                        }

                        override fun characters(ch: CharArray, start: Int, length: Int) {
                            if (metaTag != null) buf.append(ch, start, length)
                        }

                        override fun endElement(uri: String?, localName: String, qName: String) {
                            val tag = localName.ifEmpty { qName.substringAfter(':') }
                            if (tag == metaTag) {
                                val v = buf.toString().trim()
                                if (v.isNotEmpty() && !metadata.containsKey(tag)) metadata[tag] = v
                                metaTag = null
                            }
                        }
                    })
                }
            }

            spineIds.forEachIndexed { chapterIndex, idRef ->
                val chapterPath = manifest[idRef] ?: return@forEachIndexed
                val entry = zip.getEntry(chapterPath) ?: return@forEachIndexed
                val xhtml = zip.getInputStream(entry).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val chapterBase = chapterPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                val startBlockIndex = blocks.size
                val parsed = htmlParser.parseHtmlFragment(
                    html = xhtml,
                    archivePath = file.absolutePath,
                    archiveBaseDir = chapterBase
                )
                if (parsed.blocks.isNotEmpty()) {
                    if (blocks.isNotEmpty()) blocks += DocumentBlock.Divider
                    val adjustedStart = blocks.size
                    blocks.addAll(parsed.blocks)
                    if (parsed.outline.isNotEmpty()) {
                        parsed.outline.forEach { item ->
                            outline += item.copy(
                                id = "ch${chapterIndex}_${item.id}",
                                targetIndex = adjustedStart + item.targetIndex
                            )
                        }
                    } else {
                        val fallbackTitle = parsed.title.ifBlank { "Chapter ${chapterIndex + 1}" }
                        outline += OutlineItem(
                            id = "ch_$chapterIndex",
                            title = fallbackTitle,
                            level = 1,
                            targetIndex = startBlockIndex
                        )
                    }
                }
            }
        }

        val title = metadata["title"]?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.EPUB,
            outline = outline,
            metadata = metadata,
            blocks = blocks
        )
    }

    private fun findOpfPath(zip: ZipFile): String? {
        zip.getEntry("META-INF/container.xml")?.let { entry ->
            var path: String? = null
            zip.getInputStream(entry).use { stream ->
                XmlStreamHelper.parseXml(stream, object : DefaultHandler() {
                    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
                        val tag = localName.ifEmpty { qName.substringAfter(':') }
                        if (tag == "rootfile" && path == null) {
                            path = attributes.getValue("full-path")
                        }
                    }
                })
            }
            if (!path.isNullOrBlank()) return path
        }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.endsWith(".opf", ignoreCase = true)) return name
        }
        return null
    }
}
