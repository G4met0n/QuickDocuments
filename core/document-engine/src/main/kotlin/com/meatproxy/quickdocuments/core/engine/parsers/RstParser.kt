package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.CalloutKind
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import java.io.File
import java.nio.charset.StandardCharsets

class RstParser {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readText(StandardCharsets.UTF_8)
        return parseText(raw, displayName)
    }

    fun parseText(raw: String, displayName: String): ParsedDocument.RichFlow {
        val lines = raw.lines()
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val headingChars = mutableListOf<Char>()
        var headingCount = 0

        val paraBuf = StringBuilder()
        fun flushPara() {
            val text = paraBuf.toString().trim()
            if (text.isNotEmpty()) {
                blocks += DocumentBlock.Paragraph(parseRstInline(text))
            }
            paraBuf.setLength(0)
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Overline + title + underline heading
            if (isUnderline(trimmed) && i + 2 < lines.size && lines[i + 1].isNotBlank() && isUnderline(lines[i + 2].trim())) {
                flushPara()
                val titleText = lines[i + 1].trim()
                val ch = trimmed[0]
                val level = levelForChar(headingChars, ch)
                val id = "rst_h_${++headingCount}"
                val idx = blocks.size
                blocks += DocumentBlock.Heading(level = level, spans = parseRstInline(titleText), anchorId = id)
                outline += OutlineItem(id = id, title = titleText, level = level, targetIndex = idx)
                i += 3
                continue
            }

            // Title + underline heading
            if (trimmed.isNotEmpty() && i + 1 < lines.size && isUnderline(lines[i + 1].trim()) && lines[i + 1].trim().length >= trimmed.length.coerceAtMost(3)) {
                flushPara()
                val ch = lines[i + 1].trim()[0]
                val level = levelForChar(headingChars, ch)
                val id = "rst_h_${++headingCount}"
                val idx = blocks.size
                blocks += DocumentBlock.Heading(level = level, spans = parseRstInline(trimmed), anchorId = id)
                outline += OutlineItem(id = id, title = trimmed, level = level, targetIndex = idx)
                i += 2
                continue
            }

            // Directives: .. code-block:: lang, .. note::, .. warning::, .. tip::
            val directive = DIRECTIVE_REGEX.matchEntire(trimmed)
            if (directive != null) {
                flushPara()
                val name = directive.groupValues[1].lowercase()
                val arg = directive.groupValues[2].trim()
                i++
                // Collect indented directive body
                val bodyLines = mutableListOf<String>()
                while (i < lines.size) {
                    val l = lines[i]
                    if (l.isBlank()) {
                        if (bodyLines.isNotEmpty()) bodyLines += ""
                        i++
                    } else if (l.startsWith(" ") || l.startsWith("\t")) {
                        bodyLines += l.trimStart()
                        i++
                    } else {
                        break
                    }
                }
                val body = bodyLines.joinToString("\n").trim()
                when (name) {
                    "code-block", "code", "sourcecode" -> {
                        blocks += DocumentBlock.CodeBlock(language = arg.ifEmpty { null }, code = body)
                    }
                    "note" -> blocks += DocumentBlock.Callout(CalloutKind.NOTE, "Note", parseRstInline(body.ifEmpty { arg }))
                    "tip" -> blocks += DocumentBlock.Callout(CalloutKind.TIP, "Tip", parseRstInline(body.ifEmpty { arg }))
                    "warning", "caution" -> blocks += DocumentBlock.Callout(CalloutKind.WARNING, "Warning", parseRstInline(body.ifEmpty { arg }))
                    "important" -> blocks += DocumentBlock.Callout(CalloutKind.IMPORTANT, "Important", parseRstInline(body.ifEmpty { arg }))
                    else -> if (body.isNotEmpty()) blocks += DocumentBlock.Paragraph(parseRstInline(body))
                }
                continue
            }

            // Bullet list items
            val bullet = BULLET_REGEX.matchEntire(line)
            if (bullet != null) {
                flushPara()
                val depth = (bullet.groupValues[1].length / 2).coerceIn(0, 5)
                blocks += DocumentBlock.BulletItem(depth = depth, spans = parseRstInline(bullet.groupValues[2].trim()))
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                flushPara()
                i++
                continue
            }

            if (paraBuf.isNotEmpty()) paraBuf.append(' ')
            paraBuf.append(trimmed)
            i++
        }

        flushPara()

        val title = outline.firstOrNull()?.title ?: displayName.substringBeforeLast('.')
        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.RST,
            outline = outline,
            metadata = emptyMap(),
            blocks = blocks,
            rawSource = raw
        )
    }

    private fun isUnderline(line: String): Boolean =
        line.length >= 3 && line[0] in ADORNMENT_CHARS && line.all { it == line[0] }

    private fun levelForChar(seen: MutableList<Char>, ch: Char): Int {
        val existing = seen.indexOf(ch)
        if (existing >= 0) return (existing + 1).coerceIn(1, 6)
        seen += ch
        return seen.size.coerceIn(1, 6)
    }

    private fun parseRstInline(text: String): List<TextSpan> {
        val spans = mutableListOf<TextSpan>()
        var cursor = 0
        for (m in INLINE_REGEX.findAll(text)) {
            if (m.range.first > cursor) spans += TextSpan(text.substring(cursor, m.range.first))
            val token = m.value
            when {
                token.startsWith("``") -> spans += TextSpan(token.removeSurrounding("``"), code = true)
                token.startsWith("**") -> spans += TextSpan(token.removeSurrounding("**"), bold = true)
                token.startsWith("*") -> spans += TextSpan(token.removeSurrounding("*"), italic = true)
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) spans += TextSpan(text.substring(cursor))
        return if (spans.isEmpty()) listOf(TextSpan(text)) else spans
    }

    companion object {
        private val ADORNMENT_CHARS = setOf('=', '-', '~', '^', '"', '#', '+', '*', '`', ':', '.')
        private val DIRECTIVE_REGEX = Regex("^\\.\\.\\s+([a-zA-Z0-9_-]+)::\\s*(.*)$")
        private val BULLET_REGEX = Regex("^(\\s*)[-*+]\\s+(.*)$")
        private val INLINE_REGEX = Regex("``[^`]+``|\\*\\*[^*]+\\*\\*|\\*[^*]+\\*")
    }
}
