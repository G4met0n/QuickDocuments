package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import java.io.File
import java.nio.charset.StandardCharsets

class OrgModeParser {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readText(StandardCharsets.UTF_8)
        return parseText(raw, displayName)
    }

    fun parseText(raw: String, displayName: String): ParsedDocument.RichFlow {
        val lines = raw.lines()
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        val metadata = mutableMapOf<String, String>()

        var i = 0
        var headingCount = 0
        val paraBuf = StringBuilder()

        fun flushParagraph() {
            val text = paraBuf.toString().trim()
            if (text.isNotEmpty()) {
                blocks += DocumentBlock.Paragraph(parseOrgInline(text))
            }
            paraBuf.setLength(0)
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Metadata directives: #+TITLE:, #+AUTHOR:, etc.
            if (trimmed.startsWith("#+")) {
                val lower = trimmed.lowercase()
                when {
                    lower.startsWith("#+begin_src") -> {
                        flushParagraph()
                        val lang = trimmed.substring(11).trim().substringBefore(' ').ifEmpty { null }
                        val codeLines = mutableListOf<String>()
                        i++
                        while (i < lines.size && !lines[i].trim().equals("#+end_src", ignoreCase = true)) {
                            codeLines += lines[i]
                            i++
                        }
                        blocks += DocumentBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n"))
                        i++
                        continue
                    }
                    lower.startsWith("#+begin_quote") -> {
                        flushParagraph()
                        val quoteLines = mutableListOf<String>()
                        i++
                        while (i < lines.size && !lines[i].trim().equals("#+end_quote", ignoreCase = true)) {
                            quoteLines += lines[i].trim()
                            i++
                        }
                        blocks += DocumentBlock.Quote(parseOrgInline(quoteLines.joinToString("\n")))
                        i++
                        continue
                    }
                    lower.startsWith("#+title:") -> metadata["title"] = trimmed.substringAfter(':').trim()
                    lower.startsWith("#+author:") -> metadata["author"] = trimmed.substringAfter(':').trim()
                    lower.startsWith("#+date:") -> metadata["date"] = trimmed.substringAfter(':').trim()
                }
                i++
                continue
            }

            // Comment lines
            if (trimmed.startsWith("# ") || trimmed == "#") {
                i++
                continue
            }

            // Horizontal rule
            if (trimmed.length >= 5 && trimmed.all { it == '-' }) {
                flushParagraph()
                blocks += DocumentBlock.Divider
                i++
                continue
            }

            // Headlines: * TODO Headline :tag1:tag2:
            val headingMatch = HEADING_REGEX.matchEntire(line)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
                var rest = headingMatch.groupValues[2].trim()

                var badge: String? = null
                for (kw in TODO_KEYWORDS) {
                    if (rest.startsWith("$kw ")) {
                        badge = kw
                        rest = rest.removePrefix("$kw ").trim()
                        break
                    }
                }

                val tags = mutableListOf<String>()
                val tagMatch = TAGS_REGEX.find(rest)
                if (tagMatch != null) {
                    tags.addAll(tagMatch.groupValues[1].split(':').filter { it.isNotBlank() })
                    rest = rest.substring(0, tagMatch.range.first).trim()
                }

                val id = "org_h_${++headingCount}"
                val idx = blocks.size
                blocks += DocumentBlock.Heading(
                    level = level,
                    spans = parseOrgInline(rest),
                    anchorId = id,
                    badge = badge,
                    tags = tags
                )
                outline += OutlineItem(id = id, title = rest, level = level, targetIndex = idx)
                i++
                continue
            }

            // Org pipe tables: | col1 | col2 |
            if (trimmed.startsWith("|")) {
                flushParagraph()
                val tableRows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val rowLine = lines[i].trim()
                    if (!rowLine.matches(Regex("^\\|[-+| ]+\\|?$"))) {
                        val cells = rowLine.trim('|').split('|').map { it.trim() }
                        tableRows += cells
                    }
                    i++
                }
                if (tableRows.isNotEmpty()) {
                    blocks += DocumentBlock.TableBlock(headers = tableRows.first(), rows = tableRows.drop(1))
                }
                continue
            }

            // Bullet & checkbox lists
            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                val depth = (bulletMatch.groupValues[1].length / 2).coerceIn(0, 5)
                val itemText = bulletMatch.groupValues[2].trim()
                val (checked, cleaned) = when {
                    itemText.startsWith("[X] ") || itemText.startsWith("[x] ") -> true to itemText.substring(4)
                    itemText.startsWith("[ ] ") -> false to itemText.substring(4)
                    else -> null to itemText
                }
                blocks += DocumentBlock.BulletItem(depth = depth, spans = parseOrgInline(cleaned), checked = checked)
                i++
                continue
            }

            // Blank line separates paragraphs
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            if (paraBuf.isNotEmpty()) paraBuf.append(' ')
            paraBuf.append(trimmed)
            i++
        }

        flushParagraph()

        val title = metadata["title"]?.takeIf { it.isNotBlank() }
            ?: outline.firstOrNull()?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.ORG,
            outline = outline,
            metadata = metadata,
            blocks = blocks,
            rawSource = raw
        )
    }

    private fun parseOrgInline(text: String): List<TextSpan> {
        val spans = mutableListOf<TextSpan>()
        var cursor = 0
        for (m in INLINE_REGEX.findAll(text)) {
            if (m.range.first > cursor) {
                spans += TextSpan(text.substring(cursor, m.range.first))
            }
            val full = m.value
            when {
                full.startsWith("[[") -> {
                    val url = m.groupValues[1]
                    val label = m.groupValues[2].ifEmpty { url }
                    spans += TextSpan(text = label, underline = true, linkUrl = url)
                }
                full.startsWith("*") -> spans += TextSpan(text = full.trim('*'), bold = true)
                full.startsWith("/") -> spans += TextSpan(text = full.trim('/'), italic = true)
                full.startsWith("=") || full.startsWith("~") -> spans += TextSpan(text = full.substring(1, full.length - 1), code = true)
                full.startsWith("+") -> spans += TextSpan(text = full.trim('+'), strikethrough = true)
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            spans += TextSpan(text.substring(cursor))
        }
        return if (spans.isEmpty()) listOf(TextSpan(text)) else spans
    }

    companion object {
        private val TODO_KEYWORDS = listOf("TODO", "DONE", "NEXT", "WAITING", "IN-PROGRESS", "CANCELLED")
        private val HEADING_REGEX = Regex("^(\\*+)\\s+(.*)$")
        private val TAGS_REGEX = Regex("\\s+:([A-Za-z0-9_@#:]+):\\s*$")
        private val BULLET_REGEX = Regex("^(\\s*)[-+*]\\s+(.*)$")
        private val INLINE_REGEX = Regex(
            "\\[\\[([^\\]]+)\\](?:\\[([^\\]]+)\\])?\\]|\\*[^*\\n]+\\*|/[^/\\n]+/|=[^=\\n]+=|~[^~\\n]+~|\\+[^+\\n]+\\+"
        )
    }
}
