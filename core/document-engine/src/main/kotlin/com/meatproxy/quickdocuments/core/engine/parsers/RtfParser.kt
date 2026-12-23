package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import com.meatproxy.quickdocuments.core.model.plainText
import java.io.File
import java.nio.charset.Charset

class RtfParser {
    private data class GroupState(
        var bold: Boolean = false,
        var italic: Boolean = false,
        var underline: Boolean = false,
        var skip: Boolean = false,
        var unicodeSkipCount: Int = 1
    )

    private val skippedDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
        "header", "footer", "headerl", "headerr", "headerf", "footerl",
        "footerr", "footerf", "fldinst", "listtable", "listoverridetable",
        "revtbl", "rsidtbl", "generator", "themedata", "colorschememapping",
        "latentstyles", "datastore", "xmlnstbl"
    )

    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readBytes().toString(Charset.forName("Windows-1252"))
        val blocks = parseRtfContent(raw)
        return ParsedDocument.RichFlow(
            title = displayName.substringBeforeLast('.'),
            format = DocumentFormat.RTF,
            outline = emptyList(),
            metadata = emptyMap(),
            blocks = blocks
        )
    }

    fun parseRtfContent(rtf: String): List<DocumentBlock> {
        val blocks = mutableListOf<DocumentBlock>()
        val stack = ArrayDeque<GroupState>()
        var state = GroupState()

        val spans = mutableListOf<TextSpan>()
        val textBuf = StringBuilder()

        val currentRow = mutableListOf<String>()
        val tableRows = mutableListOf<List<String>>()

        fun flushBuf() {
            if (textBuf.isNotEmpty()) {
                spans += TextSpan(
                    text = textBuf.toString(),
                    bold = state.bold,
                    italic = state.italic,
                    underline = state.underline
                )
                textBuf.setLength(0)
            }
        }

        fun flushTableIfPending() {
            if (tableRows.isNotEmpty()) {
                blocks += DocumentBlock.TableBlock(
                    headers = tableRows.first(),
                    rows = tableRows.drop(1)
                )
                tableRows.clear()
            }
        }

        fun flushParagraph() {
            flushBuf()
            val text = spans.plainText().trim()
            if (text.isNotEmpty()) {
                flushTableIfPending()
                blocks += DocumentBlock.Paragraph(spans.toList())
            }
            spans.clear()
        }

        var i = 0
        val n = rtf.length
        while (i < n) {
            val c = rtf[i]
            when (c) {
                '{' -> {
                    flushBuf()
                    stack.addLast(state.copy())
                    i++
                }
                '}' -> {
                    flushBuf()
                    state = if (stack.isNotEmpty()) stack.removeLast() else GroupState()
                    i++
                }
                '\r', '\n' -> i++
                '\\' -> {
                    i++
                    if (i >= n) break
                    val next = rtf[i]
                    when {
                        next == '{' || next == '}' || next == '\\' -> {
                            if (!state.skip) textBuf.append(next)
                            i++
                        }
                        next == '~' -> {
                            if (!state.skip) textBuf.append(' ')
                            i++
                        }
                        next == '-' || next == '_' -> {
                            if (!state.skip) textBuf.append('-')
                            i++
                        }
                        next == '*' -> {
                            state.skip = true
                            i++
                        }
                        next == '\'' && i + 2 < n -> {
                            val hex = rtf.substring(i + 1, i + 3)
                            val byteVal = hex.toIntOrNull(16)
                            if (byteVal != null && !state.skip) {
                                val decoded = String(byteArrayOf(byteVal.toByte()), Charset.forName("Windows-1252"))
                                textBuf.append(decoded)
                            }
                            i += 3
                        }
                        next.isLetter() -> {
                            val wordStart = i
                            while (i < n && rtf[i].isLetter()) i++
                            val word = rtf.substring(wordStart, i)
                            val paramStart = i
                            if (i < n && (rtf[i] == '-' || rtf[i].isDigit())) {
                                if (rtf[i] == '-') i++
                                while (i < n && rtf[i].isDigit()) i++
                            }
                            val param = if (i > paramStart) rtf.substring(paramStart, i).toIntOrNull() else null
                            if (i < n && rtf[i] == ' ') i++

                            if (word in skippedDestinations) {
                                state.skip = true
                            } else if (!state.skip) {
                                when (word) {
                                    "b" -> {
                                        flushBuf()
                                        state.bold = param != 0
                                    }
                                    "i" -> {
                                        flushBuf()
                                        state.italic = param != 0
                                    }
                                    "ul" -> {
                                        flushBuf()
                                        state.underline = param != 0
                                    }
                                    "ulnone" -> {
                                        flushBuf()
                                        state.underline = false
                                    }
                                    "plain" -> {
                                        flushBuf()
                                        state.bold = false
                                        state.italic = false
                                        state.underline = false
                                    }
                                    "par" -> flushParagraph()
                                    "line" -> textBuf.append('\n')
                                    "tab" -> textBuf.append("    ")
                                    "emdash" -> textBuf.append('—')
                                    "endash" -> textBuf.append('–')
                                    "lquote" -> textBuf.append('‘')
                                    "rquote" -> textBuf.append('’')
                                    "ldblquote" -> textBuf.append('“')
                                    "rdblquote" -> textBuf.append('”')
                                    "bullet" -> textBuf.append("• ")
                                    "uc" -> if (param != null && param >= 0) state.unicodeSkipCount = param
                                    "u" -> if (param != null) {
                                        val code = if (param < 0) param + 65536 else param
                                        textBuf.append(code.toChar())
                                        // Skip fallback ASCII characters
                                        var toSkip = state.unicodeSkipCount
                                        while (toSkip > 0 && i < n) {
                                            if (rtf[i] == '\\' && i + 3 < n && rtf[i + 1] == '\'') {
                                                i += 4
                                            } else if (rtf[i] != '{' && rtf[i] != '}') {
                                                i++
                                            } else {
                                                break
                                            }
                                            toSkip--
                                        }
                                    }
                                    "cell" -> {
                                        flushBuf()
                                        currentRow += spans.plainText().trim()
                                        spans.clear()
                                    }
                                    "row" -> {
                                        if (currentRow.isNotEmpty()) {
                                            tableRows += currentRow.toList()
                                            currentRow.clear()
                                        }
                                    }
                                }
                            }
                        }
                        else -> i++
                    }
                }
                else -> {
                    if (!state.skip) textBuf.append(c)
                    i++
                }
            }
        }

        flushParagraph()
        flushTableIfPending()
        return blocks
    }
}
