package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import java.io.File
import java.nio.charset.StandardCharsets

class LatexParser {
    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readText(StandardCharsets.UTF_8)
        return parseText(raw, displayName)
    }

    fun parseText(raw: String, displayName: String): ParsedDocument.RichFlow {
        val metadata = mutableMapOf<String, String>()
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        var headingCount = 0

        TITLE_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.let { metadata["title"] = cleanInline(it) }
        AUTHOR_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.let { metadata["author"] = cleanInline(it) }
        DATE_REGEX.find(raw)?.groupValues?.get(1)?.trim()?.let { metadata["date"] = cleanInline(it) }

        val body = raw.substringAfter("\\begin{document}", raw)
            .substringBefore("\\end{document}")

        val lines = body.lines()
        val paraBuf = StringBuilder()
        var inEnumerate = false
        var enumCounter = 0

        fun flushPara() {
            val text = paraBuf.toString().trim()
            if (text.isNotEmpty()) {
                blocks += DocumentBlock.Paragraph(parseLatexInline(text))
            }
            paraBuf.setLength(0)
        }

        metadata["title"]?.let { docTitle ->
            val id = "tex_title"
            blocks += DocumentBlock.Heading(level = 1, spans = listOf(TextSpan(docTitle, bold = true)), anchorId = id)
            outline += OutlineItem(id = id, title = docTitle, level = 1, targetIndex = 0)
        }

        var i = 0
        while (i < lines.size) {
            val lineWithoutComment = stripLatexComment(lines[i])
            val trimmed = lineWithoutComment.trim()

            // Verbatim / lstlisting / equation environments
            val envStart = BEGIN_ENV_REGEX.find(trimmed)
            if (envStart != null) {
                val envName = envStart.groupValues[1]
                when (envName) {
                    "verbatim", "lstlisting", "minted", "equation", "equation*", "align", "align*" -> {
                        flushPara()
                        val envLines = mutableListOf<String>()
                        i++
                        while (i < lines.size && !lines[i].contains("\\end{$envName}")) {
                            envLines += lines[i]
                            i++
                        }
                        blocks += DocumentBlock.CodeBlock(
                            language = if (envName.startsWith("eq") || envName.startsWith("align")) "math" else "latex",
                            code = envLines.joinToString("\n").trim('\n')
                        )
                        i++
                        continue
                    }
                    "enumerate" -> {
                        flushPara()
                        inEnumerate = true
                        enumCounter = 0
                        i++
                        continue
                    }
                    "itemize" -> {
                        flushPara()
                        inEnumerate = false
                        i++
                        continue
                    }
                    "quote", "quotation" -> {
                        flushPara()
                        val quoteLines = mutableListOf<String>()
                        i++
                        while (i < lines.size && !lines[i].contains("\\end{$envName}")) {
                            quoteLines += stripLatexComment(lines[i]).trim()
                            i++
                        }
                        blocks += DocumentBlock.Quote(parseLatexInline(quoteLines.joinToString(" ").trim()))
                        i++
                        continue
                    }
                }
            }

            if (trimmed.startsWith("\\end{enumerate}") || trimmed.startsWith("\\end{itemize}")) {
                flushPara()
                inEnumerate = false
                i++
                continue
            }

            // Section headings
            val sectionMatch = SECTION_REGEX.find(trimmed)
            if (sectionMatch != null) {
                flushPara()
                val cmd = sectionMatch.groupValues[1]
                val titleText = cleanInline(sectionMatch.groupValues[2].trim())
                val level = when (cmd) {
                    "part", "chapter" -> 1
                    "section" -> 2
                    "subsection" -> 3
                    "subsubsection" -> 4
                    else -> 5
                }
                val id = "tex_h_${++headingCount}"
                val idx = blocks.size
                blocks += DocumentBlock.Heading(level = level, spans = listOf(TextSpan(titleText, bold = true)), anchorId = id)
                outline += OutlineItem(id = id, title = titleText, level = level, targetIndex = idx)
                i++
                continue
            }

            // List items
            if (trimmed.startsWith("\\item")) {
                flushPara()
                val itemText = trimmed.removePrefix("\\item").trim()
                if (inEnumerate) {
                    blocks += DocumentBlock.NumberedItem(++enumCounter, 0, parseLatexInline(itemText))
                } else {
                    blocks += DocumentBlock.BulletItem(0, parseLatexInline(itemText))
                }
                i++
                continue
            }

            // Skip standalone structural macros like \maketitle, \tableofcontents, \newpage
            if (trimmed in IGNORED_COMMANDS) {
                if (trimmed == "\\newpage" || trimmed == "\\clearpage") {
                    flushPara()
                    blocks += DocumentBlock.Divider
                }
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

        val title = metadata["title"]?.takeIf { it.isNotBlank() }
            ?: outline.firstOrNull()?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.LATEX,
            outline = outline,
            metadata = metadata,
            blocks = blocks,
            rawSource = raw
        )
    }

    private fun stripLatexComment(line: String): String {
        for (i in line.indices) {
            if (line[i] == '%' && (i == 0 || line[i - 1] != '\\')) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun parseLatexInline(text: String): List<TextSpan> {
        val spans = mutableListOf<TextSpan>()
        var cursor = 0
        for (m in INLINE_CMD_REGEX.findAll(text)) {
            if (m.range.first > cursor) {
                spans += TextSpan(cleanPlainEscapes(text.substring(cursor, m.range.first)))
            }
            val cmd = m.groupValues[1]
            val arg = cleanPlainEscapes(m.groupValues[2])
            when (cmd) {
                "textbf", "bf" -> spans += TextSpan(arg, bold = true)
                "textit", "emph", "it" -> spans += TextSpan(arg, italic = true)
                "underline" -> spans += TextSpan(arg, underline = true)
                "texttt", "verb" -> spans += TextSpan(arg, code = true)
                "url" -> spans += TextSpan(arg, underline = true, linkUrl = arg)
                else -> spans += TextSpan(arg)
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            spans += TextSpan(cleanPlainEscapes(text.substring(cursor)))
        }
        return if (spans.isEmpty()) listOf(TextSpan(cleanPlainEscapes(text))) else spans
    }

    private fun cleanInline(s: String): String =
        cleanPlainEscapes(INLINE_CMD_REGEX.replace(s) { it.groupValues[2] })

    private fun cleanPlainEscapes(s: String): String =
        s.replace("\\%", "%")
            .replace("\\&", "&")
            .replace("\\_", "_")
            .replace("\\$", "$")
            .replace("\\#", "#")
            .replace("``", "“")
            .replace("''", "”")
            .replace("~", " ")

    companion object {
        private val TITLE_REGEX = Regex("\\\\title\\{([^}]+)\\}")
        private val AUTHOR_REGEX = Regex("\\\\author\\{([^}]+)\\}")
        private val DATE_REGEX = Regex("\\\\date\\{([^}]+)\\}")
        private val BEGIN_ENV_REGEX = Regex("\\\\begin\\{([^}]+)\\}")
        private val SECTION_REGEX = Regex("\\\\(part|chapter|section|subsection|subsubsection)\\*?\\{([^}]+)\\}")
        private val INLINE_CMD_REGEX = Regex("\\\\(textbf|textit|emph|underline|texttt|url)\\{([^}]+)\\}")
        private val IGNORED_COMMANDS = setOf("\\maketitle", "\\tableofcontents", "\\newpage", "\\clearpage", "\\medskip", "\\bigskip")
    }
}
