package com.meatproxy.quickdocuments.core.model

enum class ViewerKind {
    PAGED_PDF,
    PAGED_COMIC,
    RICH_FLOW,
    SLIDE_DECK,
    SPREADSHEET,
    CHUNKED_CODE
}

enum class FormatCategory(val label: String) {
    PDF("PDF"),
    OFFICE("Office"),
    OPEN_DOCUMENT("Open / Linux Office"),
    EBOOK_WEB("E-book & Web"),
    MARKUP_DATA("Markup & Data")
}

enum class DocumentFormat(
    val displayName: String,
    val shortBadge: String,
    val extensions: List<String>,
    val mimeTypes: List<String>,
    val viewerKind: ViewerKind,
    val category: FormatCategory,
    val badgeColorHex: Long
) {
    PDF(
        displayName = "PDF Document",
        shortBadge = "PDF",
        extensions = listOf("pdf"),
        mimeTypes = listOf("application/pdf"),
        viewerKind = ViewerKind.PAGED_PDF,
        category = FormatCategory.PDF,
        badgeColorHex = 0xFFEF4444
    ),
    DOCX(
        displayName = "Word Document",
        shortBadge = "DOCX",
        extensions = listOf("docx"),
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.OFFICE,
        badgeColorHex = 0xFF2563EB
    ),
    PPTX(
        displayName = "PowerPoint Presentation",
        shortBadge = "PPTX",
        extensions = listOf("pptx"),
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        viewerKind = ViewerKind.SLIDE_DECK,
        category = FormatCategory.OFFICE,
        badgeColorHex = 0xFFEA580C
    ),
    XLSX(
        displayName = "Excel Spreadsheet",
        shortBadge = "XLSX",
        extensions = listOf("xlsx"),
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        viewerKind = ViewerKind.SPREADSHEET,
        category = FormatCategory.OFFICE,
        badgeColorHex = 0xFF16A34A
    ),
    RTF(
        displayName = "Rich Text Format",
        shortBadge = "RTF",
        extensions = listOf("rtf"),
        mimeTypes = listOf("application/rtf", "text/rtf"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.OFFICE,
        badgeColorHex = 0xFF3B82F6
    ),
    ODT(
        displayName = "OpenDocument Text",
        shortBadge = "ODT",
        extensions = listOf("odt", "fodt"),
        mimeTypes = listOf(
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.text-flat-xml"
        ),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.OPEN_DOCUMENT,
        badgeColorHex = 0xFF0284C7
    ),
    ODP(
        displayName = "OpenDocument Presentation",
        shortBadge = "ODP",
        extensions = listOf("odp", "fodp"),
        mimeTypes = listOf(
            "application/vnd.oasis.opendocument.presentation",
            "application/vnd.oasis.opendocument.presentation-flat-xml"
        ),
        viewerKind = ViewerKind.SLIDE_DECK,
        category = FormatCategory.OPEN_DOCUMENT,
        badgeColorHex = 0xFFD97706
    ),
    ODS(
        displayName = "OpenDocument Spreadsheet",
        shortBadge = "ODS",
        extensions = listOf("ods", "fods"),
        mimeTypes = listOf(
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.spreadsheet-flat-xml"
        ),
        viewerKind = ViewerKind.SPREADSHEET,
        category = FormatCategory.OPEN_DOCUMENT,
        badgeColorHex = 0xFF059669
    ),
    EPUB(
        displayName = "EPUB E-book",
        shortBadge = "EPUB",
        extensions = listOf("epub"),
        mimeTypes = listOf("application/epub+zip"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.EBOOK_WEB,
        badgeColorHex = 0xFF9333EA
    ),
    FB2(
        displayName = "FictionBook 2",
        shortBadge = "FB2",
        extensions = listOf("fb2", "fb2.zip"),
        mimeTypes = listOf("application/x-fictionbook+xml", "text/xml"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.EBOOK_WEB,
        badgeColorHex = 0xFF7C3AED
    ),
    CBZ(
        displayName = "Comic Book Archive",
        shortBadge = "CBZ",
        extensions = listOf("cbz"),
        mimeTypes = listOf("application/vnd.comicbook+zip", "application/x-cbz"),
        viewerKind = ViewerKind.PAGED_COMIC,
        category = FormatCategory.EBOOK_WEB,
        badgeColorHex = 0xFFDB2777
    ),
    HTML(
        displayName = "HTML Document",
        shortBadge = "HTML",
        extensions = listOf("html", "htm", "xhtml"),
        mimeTypes = listOf("text/html", "application/xhtml+xml"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.EBOOK_WEB,
        badgeColorHex = 0xFFE11D48
    ),
    MHTML(
        displayName = "MHTML Web Archive",
        shortBadge = "MHTML",
        extensions = listOf("mhtml", "mht"),
        mimeTypes = listOf("multipart/related", "message/rfc822", "application/x-mimearchive"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.EBOOK_WEB,
        badgeColorHex = 0xFFBE123C
    ),
    MARKDOWN(
        displayName = "Markdown",
        shortBadge = "MD",
        extensions = listOf("md", "markdown", "mkd", "mdown"),
        mimeTypes = listOf("text/markdown", "text/x-markdown"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF0EA5E9
    ),
    ORG(
        displayName = "Emacs Org-mode",
        shortBadge = "ORG",
        extensions = listOf("org"),
        mimeTypes = listOf("text/org", "text/x-org"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF14B8A6
    ),
    RST(
        displayName = "reStructuredText",
        shortBadge = "RST",
        extensions = listOf("rst", "rest"),
        mimeTypes = listOf("text/x-rst", "text/prs.fallenstein.rst"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF06B6D4
    ),
    LATEX(
        displayName = "LaTeX Source",
        shortBadge = "TEX",
        extensions = listOf("tex", "latex", "sty"),
        mimeTypes = listOf("application/x-tex", "text/x-tex"),
        viewerKind = ViewerKind.RICH_FLOW,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF10B981
    ),
    CSV(
        displayName = "CSV / TSV Table",
        shortBadge = "CSV",
        extensions = listOf("csv", "tsv"),
        mimeTypes = listOf("text/csv", "text/tab-separated-values", "text/comma-separated-values"),
        viewerKind = ViewerKind.SPREADSHEET,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF22C55E
    ),
    JSON(
        displayName = "JSON Data",
        shortBadge = "JSON",
        extensions = listOf("json", "jsonl"),
        mimeTypes = listOf("application/json", "text/json"),
        viewerKind = ViewerKind.CHUNKED_CODE,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFFF59E0B
    ),
    XML(
        displayName = "XML Document",
        shortBadge = "XML",
        extensions = listOf("xml", "svg", "plist"),
        mimeTypes = listOf("application/xml", "text/xml"),
        viewerKind = ViewerKind.CHUNKED_CODE,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFFF97316
    ),
    YAML(
        displayName = "YAML / Config",
        shortBadge = "YAML",
        extensions = listOf("yaml", "yml", "toml", "ini", "conf", "cfg", "properties"),
        mimeTypes = listOf("application/x-yaml", "text/yaml", "application/toml"),
        viewerKind = ViewerKind.CHUNKED_CODE,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF8B5CF6
    ),
    PLAIN_TEXT(
        displayName = "Plain Text / Code",
        shortBadge = "TXT",
        extensions = listOf(
            "txt", "log", "sh", "bash", "zsh", "py", "kt", "kts", "java",
            "c", "h", "cpp", "hpp", "rs", "go", "js", "ts", "css", "sql"
        ),
        mimeTypes = listOf("text/plain"),
        viewerKind = ViewerKind.CHUNKED_CODE,
        category = FormatCategory.MARKUP_DATA,
        badgeColorHex = 0xFF64748B
    );

    companion object {
        fun fromFileName(fileName: String): DocumentFormat? {
            val lower = fileName.lowercase()
            if (lower.endsWith(".fb2.zip")) return FB2
            val ext = lower.substringAfterLast('.', "")
            if (ext.isEmpty()) return null
            return entries.firstOrNull { ext in it.extensions }
        }

        fun fromMimeType(mimeType: String?): DocumentFormat? {
            if (mimeType.isNullOrBlank()) return null
            val normalized = mimeType.substringBefore(';').trim().lowercase()
            return entries.firstOrNull { format ->
                format.mimeTypes.any { it.equals(normalized, ignoreCase = true) }
            }
        }
    }
}
