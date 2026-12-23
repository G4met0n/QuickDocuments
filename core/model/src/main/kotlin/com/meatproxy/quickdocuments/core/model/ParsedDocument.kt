package com.meatproxy.quickdocuments.core.model

data class TextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val code: Boolean = false,
    val linkUrl: String? = null,
    val colorArgb: Long? = null
)

enum class CalloutKind {
    NOTE,
    TIP,
    WARNING,
    IMPORTANT
}

sealed interface DocumentBlock {
    data class Heading(
        val level: Int,
        val spans: List<TextSpan>,
        val anchorId: String = "",
        val badge: String? = null,
        val tags: List<String> = emptyList()
    ) : DocumentBlock

    data class Paragraph(
        val spans: List<TextSpan>
    ) : DocumentBlock

    data class BulletItem(
        val depth: Int,
        val spans: List<TextSpan>,
        val checked: Boolean? = null
    ) : DocumentBlock

    data class NumberedItem(
        val number: Int,
        val depth: Int,
        val spans: List<TextSpan>
    ) : DocumentBlock

    data class Quote(
        val spans: List<TextSpan>
    ) : DocumentBlock

    data class Callout(
        val kind: CalloutKind,
        val title: String,
        val spans: List<TextSpan>
    ) : DocumentBlock

    data class CodeBlock(
        val language: String?,
        val code: String
    ) : DocumentBlock

    data class TableBlock(
        val headers: List<String>,
        val rows: List<List<String>>
    ) : DocumentBlock

    data class ImageBlock(
        val description: String = "",
        val filePath: String? = null,
        val archivePath: String? = null,
        val archiveEntry: String? = null,
        val base64Data: String? = null
    ) : DocumentBlock

    data object Divider : DocumentBlock
}

data class OutlineItem(
    val id: String,
    val title: String,
    val level: Int,
    val targetIndex: Int
)

data class SlideContent(
    val index: Int,
    val title: String,
    val blocks: List<DocumentBlock>,
    val speakerNotes: String = ""
)

data class SheetData(
    val name: String,
    val headers: List<String>,
    val rows: List<List<String>>,
    val columnCount: Int
)

enum class CodeLanguage {
    JSON,
    XML,
    YAML,
    TOML,
    INI,
    LATEX,
    CODE,
    PLAIN
}

sealed interface ParsedDocument {
    val title: String
    val format: DocumentFormat
    val outline: List<OutlineItem>
    val metadata: Map<String, String>

    data class RichFlow(
        override val title: String,
        override val format: DocumentFormat,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val blocks: List<DocumentBlock>,
        val rawSource: String? = null
    ) : ParsedDocument

    data class SlideDeck(
        override val title: String,
        override val format: DocumentFormat,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val slides: List<SlideContent>
    ) : ParsedDocument

    data class Spreadsheet(
        override val title: String,
        override val format: DocumentFormat,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val sheets: List<SheetData>
    ) : ParsedDocument

    data class PagedPdf(
        override val title: String,
        override val format: DocumentFormat = DocumentFormat.PDF,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val pageCount: Int,
        val sourcePath: String
    ) : ParsedDocument

    data class PagedComic(
        override val title: String,
        override val format: DocumentFormat = DocumentFormat.CBZ,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val entryNames: List<String>,
        val archivePath: String
    ) : ParsedDocument

    data class CodeLines(
        override val title: String,
        override val format: DocumentFormat,
        override val outline: List<OutlineItem>,
        override val metadata: Map<String, String>,
        val language: CodeLanguage,
        val lines: List<String>
    ) : ParsedDocument
}

fun List<TextSpan>.plainText(): String = joinToString(separator = "") { it.text }
