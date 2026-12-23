package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

class HtmlMhtmlParser {
    data class FragmentResult(
        val title: String,
        val blocks: List<DocumentBlock>,
        val outline: List<OutlineItem>
    )

    fun parseHtml(file: File, displayName: String): ParsedDocument.RichFlow {
        val html = file.readText(StandardCharsets.UTF_8)
        val parsed = parseHtmlFragment(html)
        return ParsedDocument.RichFlow(
            title = parsed.title.ifBlank { displayName.substringBeforeLast('.') },
            format = DocumentFormat.HTML,
            outline = parsed.outline,
            metadata = emptyMap(),
            blocks = parsed.blocks,
            rawSource = html
        )
    }

    fun parseMhtml(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readText(StandardCharsets.UTF_8)
        val boundaryMatch = Regex("boundary=\"?([^\"\\r\\n;]+)\"?", RegexOption.IGNORE_CASE).find(raw)
        if (boundaryMatch == null) {
            return parseHtml(file, displayName).copy(format = DocumentFormat.MHTML)
        }
        val boundary = "--" + boundaryMatch.groupValues[1]
        val parts = raw.split(boundary).drop(1)

        var htmlBody = ""
        val embeddedImages = mutableMapOf<String, String>() // cid / location -> base64

        for (part in parts) {
            val trimmed = part.trimStart('\r', '\n')
            if (trimmed.startsWith("--") || trimmed.isBlank()) continue
            val sepIdx = trimmed.indexOf("\r\n\r\n").takeIf { it >= 0 }
                ?: trimmed.indexOf("\n\n").takeIf { it >= 0 }
                ?: continue
            val headerText = trimmed.substring(0, sepIdx)
            val bodyText = trimmed.substring(sepIdx).trimStart('\r', '\n')

            val contentType = extractHeader(headerText, "Content-Type").lowercase()
            val encoding = extractHeader(headerText, "Content-Transfer-Encoding").lowercase()
            val contentId = extractHeader(headerText, "Content-ID").trim('<', '>')
            val contentLocation = extractHeader(headerText, "Content-Location").trim()

            when {
                contentType.contains("text/html") && htmlBody.isEmpty() -> {
                    htmlBody = decodePartText(bodyText, encoding)
                }
                contentType.startsWith("image/") -> {
                    val b64 = if (encoding.contains("base64")) {
                        bodyText.replace("\\s+".toRegex(), "")
                    } else {
                        Base64.getEncoder().encodeToString(bodyText.toByteArray(StandardCharsets.ISO_8859_1))
                    }
                    if (contentId.isNotEmpty()) embeddedImages["cid:$contentId"] = b64
                    if (contentLocation.isNotEmpty()) embeddedImages[contentLocation] = b64
                }
            }
        }

        val parsed = parseHtmlFragment(htmlBody.ifBlank { raw }, embeddedImages = embeddedImages)
        return ParsedDocument.RichFlow(
            title = parsed.title.ifBlank { displayName.substringBeforeLast('.') },
            format = DocumentFormat.MHTML,
            outline = parsed.outline,
            metadata = mapOf("embeddedImages" to embeddedImages.size.toString()),
            blocks = parsed.blocks,
            rawSource = htmlBody.ifBlank { null }
        )
    }

    fun parseHtmlFragment(
        html: String,
        archivePath: String? = null,
        archiveBaseDir: String = "",
        embeddedImages: Map<String, String> = emptyMap()
    ): FragmentResult {
        val title = TITLE_REGEX.find(html)?.groupValues?.get(1)?.let {
            XmlStreamHelper.decodeHtmlEntities(it).trim()
        }.orEmpty()

        val cleaned = html
            .replace(SCRIPT_STYLE_REGEX, "")
            .replace(COMMENT_REGEX, "")

        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        var headingCount = 0

        val matches = BLOCK_TAG_REGEX.findAll(cleaned).toList()
        if (matches.isEmpty()) {
            val text = stripTags(cleaned).trim()
            if (text.isNotEmpty()) {
                blocks += DocumentBlock.Paragraph(listOf(TextSpan(text)))
            }
            return FragmentResult(title, blocks, outline)
        }

        for (match in matches) {
            val tag = match.groupValues[1].lowercase()
            val attrs = match.groupValues[2]
            val inner = match.groupValues[3]

            when {
                tag.matches(Regex("h[1-6]")) -> {
                    val level = tag[1].digitToInt()
                    val text = stripTags(inner).trim()
                    if (text.isNotEmpty()) {
                        val id = "html_h_${++headingCount}"
                        val target = blocks.size
                        blocks += DocumentBlock.Heading(level = level, spans = parseInlineSpans(inner), anchorId = id)
                        outline += OutlineItem(id = id, title = text, level = level, targetIndex = target)
                    }
                }
                tag == "p" || tag == "div" -> {
                    // Check for embedded images inside paragraph
                    extractImages(inner, archivePath, archiveBaseDir, embeddedImages).forEach { blocks += it }
                    val spans = parseInlineSpans(inner)
                    if (spans.any { it.text.isNotBlank() }) {
                        blocks += DocumentBlock.Paragraph(spans)
                    }
                }
                tag == "li" -> {
                    val spans = parseInlineSpans(inner)
                    if (spans.any { it.text.isNotBlank() }) {
                        blocks += DocumentBlock.BulletItem(depth = 0, spans = spans)
                    }
                }
                tag == "blockquote" -> {
                    val spans = parseInlineSpans(inner)
                    if (spans.any { it.text.isNotBlank() }) {
                        blocks += DocumentBlock.Quote(spans)
                    }
                }
                tag == "pre" -> {
                    val code = XmlStreamHelper.decodeHtmlEntities(inner.replace(ANY_TAG_REGEX, "")).trim('\n')
                    if (code.isNotEmpty()) {
                        blocks += DocumentBlock.CodeBlock(language = null, code = code)
                    }
                }
                tag == "table" -> {
                    val rows = parseHtmlTable(inner)
                    if (rows.isNotEmpty()) {
                        blocks += DocumentBlock.TableBlock(headers = rows.first(), rows = rows.drop(1))
                    }
                }
                tag == "hr" -> blocks += DocumentBlock.Divider
                tag == "img" -> {
                    val src = SRC_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
                    val alt = ALT_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
                    buildImageBlock(src, alt, archivePath, archiveBaseDir, embeddedImages)?.let { blocks += it }
                }
            }
        }

        return FragmentResult(title, blocks, outline)
    }

    private fun extractImages(
        html: String,
        archivePath: String?,
        archiveBaseDir: String,
        embeddedImages: Map<String, String>
    ): List<DocumentBlock.ImageBlock> {
        val result = mutableListOf<DocumentBlock.ImageBlock>()
        for (m in IMG_REGEX.findAll(html)) {
            val attrs = m.groupValues[1]
            val src = SRC_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
            val alt = ALT_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
            buildImageBlock(src, alt, archivePath, archiveBaseDir, embeddedImages)?.let { result += it }
        }
        return result
    }

    private fun buildImageBlock(
        src: String,
        alt: String,
        archivePath: String?,
        archiveBaseDir: String,
        embeddedImages: Map<String, String>
    ): DocumentBlock.ImageBlock? {
        if (src.isBlank()) return null
        if (src.startsWith("data:image/", ignoreCase = true) && src.contains("base64,")) {
            return DocumentBlock.ImageBlock(
                description = alt.ifBlank { "Image" },
                base64Data = src.substringAfter("base64,")
            )
        }
        embeddedImages[src]?.let { b64 ->
            return DocumentBlock.ImageBlock(description = alt.ifBlank { "Image" }, base64Data = b64)
        }
        if (archivePath != null && !src.startsWith("http")) {
            val entry = resolveRelative(archiveBaseDir, src)
            return DocumentBlock.ImageBlock(
                description = alt.ifBlank { entry.substringAfterLast('/') },
                archivePath = archivePath,
                archiveEntry = entry
            )
        }
        return null
    }

    private fun parseHtmlTable(tableHtml: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (tr in TR_REGEX.findAll(tableHtml)) {
            val cells = TD_TH_REGEX.findAll(tr.groupValues[1]).map {
                stripTags(it.groupValues[1]).trim()
            }.toList()
            if (cells.isNotEmpty()) rows += cells
        }
        return rows
    }

    private fun parseInlineSpans(html: String): List<TextSpan> {
        val spans = mutableListOf<TextSpan>()
        var bold = false
        var italic = false
        var code = false
        var underline = false
        var cursor = 0
        for (m in ANY_TAG_REGEX.findAll(html)) {
            if (m.range.first > cursor) {
                val chunk = normalizeSpaces(XmlStreamHelper.decodeHtmlEntities(html.substring(cursor, m.range.first)))
                if (chunk.isNotEmpty()) {
                    spans += TextSpan(text = chunk, bold = bold, italic = italic, underline = underline, code = code)
                }
            }
            val rawTag = m.value.lowercase()
            when {
                rawTag.startsWith("<b") || rawTag.startsWith("<strong") -> bold = true
                rawTag.startsWith("</b") || rawTag.startsWith("</strong") -> bold = false
                rawTag.startsWith("<i") || rawTag.startsWith("<em") -> italic = true
                rawTag.startsWith("</i") || rawTag.startsWith("</em") -> italic = false
                rawTag.startsWith("<u") -> underline = true
                rawTag.startsWith("</u") -> underline = false
                rawTag.startsWith("<code") || rawTag.startsWith("<kbd") -> code = true
                rawTag.startsWith("</code") || rawTag.startsWith("</kbd") -> code = false
                rawTag.startsWith("<br") -> spans += TextSpan("\n")
            }
            cursor = m.range.last + 1
        }
        if (cursor < html.length) {
            val chunk = normalizeSpaces(XmlStreamHelper.decodeHtmlEntities(html.substring(cursor)))
            if (chunk.isNotEmpty()) {
                spans += TextSpan(text = chunk, bold = bold, italic = italic, underline = underline, code = code)
            }
        }
        return spans
    }

    private fun stripTags(html: String): String =
        normalizeSpaces(XmlStreamHelper.decodeHtmlEntities(html.replace(ANY_TAG_REGEX, " ")))

    private fun normalizeSpaces(text: String): String =
        text.replace(Regex("[ \\t\\r\\n]+"), " ")

    private fun extractHeader(headers: String, name: String): String {
        val regex = Regex("^$name:\\s*(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        return regex.find(headers)?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun decodePartText(body: String, encoding: String): String {
        return when {
            encoding.contains("quoted-printable") -> decodeQuotedPrintable(body)
            encoding.contains("base64") -> runCatching {
                String(Base64.getDecoder().decode(body.replace("\\s+".toRegex(), "")), StandardCharsets.UTF_8)
            }.getOrDefault(body)
            else -> body
        }
    }

    private fun decodeQuotedPrintable(input: String): String {
        val cleaned = input.replace("=\r\n", "").replace("=\n", "")
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < cleaned.length) {
            if (cleaned[i] == '=' && i + 2 < cleaned.length) {
                val hex = cleaned.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.write(hex)
                    i += 3
                    continue
                }
            }
            out.write(cleaned[i].code and 0xFF)
            i++
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun resolveRelative(baseDir: String, target: String): String {
        val parts = (baseDir + target.removePrefix("/")).split('/')
        val deque = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "", "." -> Unit
                ".." -> if (deque.isNotEmpty()) deque.removeLast()
                else -> deque.addLast(p)
            }
        }
        return deque.joinToString("/")
    }

    companion object {
        private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SCRIPT_STYLE_REGEX = Regex("<(script|style|noscript)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val BLOCK_TAG_REGEX = Regex(
            "<(h[1-6]|p|li|blockquote|pre|table|hr|img)([^>]*?)(?:/>|>(.*?)</\\1>)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val IMG_REGEX = Regex("<img([^>]*)/?>", RegexOption.IGNORE_CASE)
        private val SRC_REGEX = Regex("src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val ALT_REGEX = Regex("alt=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val TR_REGEX = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val TD_TH_REGEX = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ANY_TAG_REGEX = Regex("<[^>]+>")
    }
}
