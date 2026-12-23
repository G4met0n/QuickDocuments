package com.meatproxy.quickdocuments.core.engine.parsers

import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import com.meatproxy.quickdocuments.core.model.plainText
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import java.io.File
import java.nio.charset.StandardCharsets

class MarkdownParser {
    private val parser: Parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                TaskListItemsExtension.create()
            )
        )
        .build()

    fun parse(file: File, displayName: String): ParsedDocument.RichFlow {
        val raw = file.readText(StandardCharsets.UTF_8)
        return parseText(raw, displayName)
    }

    fun parseText(markdown: String, displayName: String): ParsedDocument.RichFlow {
        val document = parser.parse(markdown)
        val blocks = mutableListOf<DocumentBlock>()
        val outline = mutableListOf<OutlineItem>()
        var headingCount = 0

        fun visitBlock(node: Node, listDepth: Int = 0) {
            var child = node.firstChild
            while (child != null) {
                when (child) {
                    is Heading -> {
                        val spans = collectInlineSpans(child)
                        val text = spans.plainText().trim()
                        if (text.isNotEmpty()) {
                            val id = "md_h_${++headingCount}"
                            val idx = blocks.size
                            blocks += DocumentBlock.Heading(level = child.level.coerceIn(1, 6), spans = spans, anchorId = id)
                            outline += OutlineItem(id = id, title = text, level = child.level.coerceIn(1, 6), targetIndex = idx)
                        }
                    }
                    is Paragraph -> {
                        val spans = collectInlineSpans(child)
                        if (spans.any { it.text.isNotBlank() }) {
                            blocks += DocumentBlock.Paragraph(spans)
                        }
                    }
                    is FencedCodeBlock -> {
                        blocks += DocumentBlock.CodeBlock(
                            language = child.info?.trim()?.ifEmpty { null },
                            code = child.literal.trimEnd('\n')
                        )
                    }
                    is IndentedCodeBlock -> {
                        blocks += DocumentBlock.CodeBlock(language = null, code = child.literal.trimEnd('\n'))
                    }
                    is BlockQuote -> {
                        val quoteSpans = mutableListOf<TextSpan>()
                        var qChild = child.firstChild
                        while (qChild != null) {
                            if (quoteSpans.isNotEmpty()) quoteSpans += TextSpan("\n")
                            quoteSpans.addAll(collectInlineSpans(qChild))
                            qChild = qChild.next
                        }
                        if (quoteSpans.any { it.text.isNotBlank() }) {
                            blocks += DocumentBlock.Quote(quoteSpans)
                        }
                    }
                    is BulletList -> {
                        var item = child.firstChild
                        while (item != null) {
                            if (item is ListItem) {
                                var checked: Boolean? = null
                                val spans = mutableListOf<TextSpan>()
                                var sub = item.firstChild
                                while (sub != null) {
                                    when (sub) {
                                        is TaskListItemMarker -> checked = sub.isChecked
                                        is BulletList, is OrderedList -> {
                                            if (spans.isNotEmpty()) {
                                                blocks += DocumentBlock.BulletItem(listDepth, spans.toList(), checked)
                                                spans.clear()
                                            }
                                            visitBlock(sub, listDepth + 1)
                                        }
                                        else -> {
                                            val firstInner = sub.firstChild
                                            if (firstInner is TaskListItemMarker) {
                                                checked = firstInner.isChecked
                                            }
                                            spans.addAll(collectInlineSpans(sub))
                                        }
                                    }
                                    sub = sub.next
                                }
                                if (spans.any { it.text.isNotBlank() }) {
                                    blocks += DocumentBlock.BulletItem(listDepth, spans.toList(), checked)
                                }
                            }
                            item = item.next
                        }
                    }
                    is OrderedList -> {
                        var num = child.markerStartNumber ?: 1
                        var item = child.firstChild
                        while (item != null) {
                            if (item is ListItem) {
                                val spans = mutableListOf<TextSpan>()
                                var sub = item.firstChild
                                while (sub != null) {
                                    when (sub) {
                                        is BulletList, is OrderedList -> {
                                            if (spans.isNotEmpty()) {
                                                blocks += DocumentBlock.NumberedItem(num++, listDepth, spans.toList())
                                                spans.clear()
                                            }
                                            visitBlock(sub, listDepth + 1)
                                        }
                                        else -> spans.addAll(collectInlineSpans(sub))
                                    }
                                    sub = sub.next
                                }
                                if (spans.any { it.text.isNotBlank() }) {
                                    blocks += DocumentBlock.NumberedItem(num++, listDepth, spans.toList())
                                }
                            }
                            item = item.next
                        }
                    }
                    is TableBlock -> {
                        val headers = mutableListOf<String>()
                        val rows = mutableListOf<List<String>>()
                        var part = child.firstChild
                        while (part != null) {
                            when (part) {
                                is TableHead -> {
                                    val rowNode = part.firstChild as? TableRow
                                    if (rowNode != null) headers.addAll(extractTableRow(rowNode))
                                }
                                is TableBody -> {
                                    var rowNode = part.firstChild
                                    while (rowNode != null) {
                                        if (rowNode is TableRow) rows += extractTableRow(rowNode)
                                        rowNode = rowNode.next
                                    }
                                }
                            }
                            part = part.next
                        }
                        if (headers.isNotEmpty() || rows.isNotEmpty()) {
                            blocks += DocumentBlock.TableBlock(headers = headers, rows = rows)
                        }
                    }
                    is ThematicBreak -> blocks += DocumentBlock.Divider
                }
                child = child.next
            }
        }

        visitBlock(document)
        val title = outline.firstOrNull { it.level == 1 }?.title
            ?: displayName.substringBeforeLast('.')

        return ParsedDocument.RichFlow(
            title = title,
            format = DocumentFormat.MARKDOWN,
            outline = outline,
            metadata = emptyMap(),
            blocks = blocks,
            rawSource = markdown
        )
    }

    private fun extractTableRow(row: TableRow): List<String> {
        val cells = mutableListOf<String>()
        var cell = row.firstChild
        while (cell != null) {
            if (cell is TableCell) {
                cells += collectInlineSpans(cell).plainText().trim()
            }
            cell = cell.next
        }
        return cells
    }

    private fun collectInlineSpans(
        node: Node,
        bold: Boolean = false,
        italic: Boolean = false,
        strike: Boolean = false,
        linkUrl: String? = null
    ): List<TextSpan> {
        val result = mutableListOf<TextSpan>()
        var child = node.firstChild
        while (child != null) {
            when (child) {
                is TaskListItemMarker -> Unit
                is Text -> result += TextSpan(
                    text = child.literal,
                    bold = bold,
                    italic = italic,
                    strikethrough = strike,
                    linkUrl = linkUrl
                )
                is Code -> result += TextSpan(text = child.literal, code = true, linkUrl = linkUrl)
                is SoftLineBreak -> result += TextSpan(" ")
                is HardLineBreak -> result += TextSpan("\n")
                is StrongEmphasis -> result.addAll(collectInlineSpans(child, bold = true, italic = italic, strike = strike, linkUrl = linkUrl))
                is Emphasis -> result.addAll(collectInlineSpans(child, bold = bold, italic = true, strike = strike, linkUrl = linkUrl))
                is Strikethrough -> result.addAll(collectInlineSpans(child, bold = bold, italic = italic, strike = true, linkUrl = linkUrl))
                is Link -> result.addAll(collectInlineSpans(child, bold = bold, italic = italic, strike = strike, linkUrl = child.destination))
                is Image -> result += TextSpan("[Image: ${child.title ?: child.destination}]", italic = true)
                else -> result.addAll(collectInlineSpans(child, bold = bold, italic = italic, strike = strike, linkUrl = linkUrl))
            }
            child = child.next
        }
        return result
    }
}
