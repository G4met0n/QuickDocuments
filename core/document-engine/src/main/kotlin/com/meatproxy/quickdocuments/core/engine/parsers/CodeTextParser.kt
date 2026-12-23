package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.CodeLanguage
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

class CodeTextParser {
    fun parse(file: File, displayName: String, format: DocumentFormat): ParsedDocument.CodeLines {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val language = when {
            format == DocumentFormat.JSON || ext == "json" || ext == "jsonl" -> CodeLanguage.JSON
            format == DocumentFormat.XML || ext == "xml" || ext == "svg" -> CodeLanguage.XML
            ext == "yaml" || ext == "yml" -> CodeLanguage.YAML
            ext == "toml" -> CodeLanguage.TOML
            ext == "ini" || ext == "conf" || ext == "cfg" || ext == "properties" -> CodeLanguage.INI
            format == DocumentFormat.LATEX || ext == "tex" -> CodeLanguage.LATEX
            ext in CODE_EXTENSIONS -> CodeLanguage.CODE
            else -> CodeLanguage.PLAIN
        }

        val lines = mutableListOf<String>()
        var truncated = false

        // For reasonably sized minified JSON (<512KB), pretty-print for readable viewing
        if (language == CodeLanguage.JSON && file.length() in 2..512_000) {
            val raw = file.readText(StandardCharsets.UTF_8)
            val pretty = prettyPrintJsonIfMinified(raw)
            lines.addAll(pretty.lines().take(MAX_LINES))
        } else {
            BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
                while (lines.size < MAX_LINES) {
                    val line = reader.readLine() ?: break
                    lines += line
                }
                if (reader.readLine() != null) truncated = true
            }
        }

        val outline = extractOutline(lines, language)
        val metadata = buildMap {
            put("lines", lines.size.toString())
            put("language", language.name)
            if (truncated) put("truncated", "Showing first $MAX_LINES lines")
        }

        return ParsedDocument.CodeLines(
            title = displayName,
            format = format,
            outline = outline,
            metadata = metadata,
            language = language,
            lines = lines
        )
    }

    private fun extractOutline(lines: List<String>, language: CodeLanguage): List<OutlineItem> {
        val outline = mutableListOf<OutlineItem>()
        lines.forEachIndexed { idx, line ->
            if (outline.size >= 120) return@forEachIndexed
            val trimmed = line.trim()
            when (language) {
                CodeLanguage.JSON -> {
                    val m = JSON_TOP_KEY_REGEX.matchEntire(line)
                    if (m != null) outline += OutlineItem("l_$idx", m.groupValues[1], 1, idx)
                }
                CodeLanguage.YAML -> {
                    if (line.isNotEmpty() && !line[0].isWhitespace() && !trimmed.startsWith('#') && trimmed.contains(':')) {
                        val key = trimmed.substringBefore(':').trim()
                        if (key.isNotEmpty()) outline += OutlineItem("l_$idx", key, 1, idx)
                    }
                }
                CodeLanguage.TOML, CodeLanguage.INI -> {
                    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                        outline += OutlineItem("l_$idx", trimmed.trim('[', ']'), 1, idx)
                    }
                }
                CodeLanguage.CODE -> {
                    val m = CODE_SYMBOL_REGEX.find(trimmed)
                    if (m != null) outline += OutlineItem("l_$idx", m.groupValues[2], 1, idx)
                }
                else -> Unit
            }
        }
        return outline
    }

    private fun prettyPrintJsonIfMinified(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.lines().size > 3 || (!trimmed.startsWith("{") && !trimmed.startsWith("["))) {
            return raw
        }
        val out = StringBuilder(trimmed.length * 2)
        var indent = 0
        var inString = false
        var escaped = false
        for (ch in trimmed) {
            if (inString) {
                out.append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> {
                        inString = true
                        out.append(ch)
                    }
                    '{', '[' -> {
                        out.append(ch).append('\n')
                        indent++
                        out.append("  ".repeat(indent))
                    }
                    '}', ']' -> {
                        out.append('\n')
                        indent = (indent - 1).coerceAtLeast(0)
                        out.append("  ".repeat(indent)).append(ch)
                    }
                    ',' -> {
                        out.append(ch).append('\n').append("  ".repeat(indent))
                    }
                    ':' -> out.append(": ")
                    ' ', '\t', '\r', '\n' -> Unit
                    else -> out.append(ch)
                }
            }
        }
        return out.toString()
    }

    companion object {
        private const val MAX_LINES = 25_000
        private val CODE_EXTENSIONS = setOf("kt", "kts", "java", "py", "sh", "bash", "zsh", "c", "h", "cpp", "hpp", "rs", "go", "js", "ts", "css", "sql")
        private val JSON_TOP_KEY_REGEX = Regex("^  \"([^\"]+)\"\\s*:.*$")
        private val CODE_SYMBOL_REGEX = Regex("^(?:public |private |protected |suspend |async |export )?(fun|def|class|interface|object|struct|fn|func)\\s+([A-Za-z0-9_]+)")
    }
}
