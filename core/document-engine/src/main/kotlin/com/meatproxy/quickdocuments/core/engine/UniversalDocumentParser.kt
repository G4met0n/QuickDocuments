package com.meatproxy.quickdocuments.core.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import com.meatproxy.quickdocuments.core.engine.parsers.CbzParser
import com.meatproxy.quickdocuments.core.engine.parsers.CodeTextParser
import com.meatproxy.quickdocuments.core.engine.parsers.CsvParser
import com.meatproxy.quickdocuments.core.engine.parsers.DocxParser
import com.meatproxy.quickdocuments.core.engine.parsers.EpubParser
import com.meatproxy.quickdocuments.core.engine.parsers.Fb2Parser
import com.meatproxy.quickdocuments.core.engine.parsers.HtmlMhtmlParser
import com.meatproxy.quickdocuments.core.engine.parsers.LatexParser
import com.meatproxy.quickdocuments.core.engine.parsers.MarkdownParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdpParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdsParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdtParser
import com.meatproxy.quickdocuments.core.engine.parsers.OrgModeParser
import com.meatproxy.quickdocuments.core.engine.parsers.PptxParser
import com.meatproxy.quickdocuments.core.engine.parsers.RstParser
import com.meatproxy.quickdocuments.core.engine.parsers.RtfParser
import com.meatproxy.quickdocuments.core.engine.parsers.XlsxParser
import com.meatproxy.quickdocuments.core.engine.pdf.PdfTextAndOutlineExtractor
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

class UniversalDocumentParser(
    private val docxParser: DocxParser = DocxParser(),
    private val pptxParser: PptxParser = PptxParser(),
    private val xlsxParser: XlsxParser = XlsxParser(),
    private val rtfParser: RtfParser = RtfParser(),
    private val odtParser: OdtParser = OdtParser(),
    private val odpParser: OdpParser = OdpParser(),
    private val odsParser: OdsParser = OdsParser(),
    private val epubParser: EpubParser = EpubParser(),
    private val fb2Parser: Fb2Parser = Fb2Parser(),
    private val cbzParser: CbzParser = CbzParser(),
    private val htmlMhtmlParser: HtmlMhtmlParser = HtmlMhtmlParser(),
    private val markdownParser: MarkdownParser = MarkdownParser(),
    private val orgModeParser: OrgModeParser = OrgModeParser(),
    private val rstParser: RstParser = RstParser(),
    private val latexParser: LatexParser = LatexParser(),
    private val csvParser: CsvParser = CsvParser(),
    private val codeTextParser: CodeTextParser = CodeTextParser(),
    private val pdfExtractor: PdfTextAndOutlineExtractor = PdfTextAndOutlineExtractor()
) {
    suspend fun parse(
        file: File,
        displayName: String = file.name,
        formatHint: DocumentFormat? = null,
        mimeTypeHint: String? = null
    ): ParsedDocument = withContext(Dispatchers.Default) {
        val format = formatHint ?: FormatDetector.detect(file, mimeTypeHint, displayName)
        when (format) {
            DocumentFormat.PDF -> pdfExtractor.inspect(file, displayName)
            DocumentFormat.DOCX -> docxParser.parse(file, displayName)
            DocumentFormat.PPTX -> pptxParser.parse(file, displayName)
            DocumentFormat.XLSX -> xlsxParser.parse(file, displayName)
            DocumentFormat.RTF -> rtfParser.parse(file, displayName)
            DocumentFormat.ODT -> odtParser.parse(file, displayName)
            DocumentFormat.ODP -> odpParser.parse(file, displayName)
            DocumentFormat.ODS -> odsParser.parse(file, displayName)
            DocumentFormat.EPUB -> epubParser.parse(file, displayName)
            DocumentFormat.FB2 -> fb2Parser.parse(file, displayName)
            DocumentFormat.CBZ -> cbzParser.parse(file, displayName)
            DocumentFormat.HTML -> htmlMhtmlParser.parseHtml(file, displayName)
            DocumentFormat.MHTML -> htmlMhtmlParser.parseMhtml(file, displayName)
            DocumentFormat.MARKDOWN -> markdownParser.parse(file, displayName)
            DocumentFormat.ORG -> orgModeParser.parse(file, displayName)
            DocumentFormat.RST -> rstParser.parse(file, displayName)
            DocumentFormat.LATEX -> latexParser.parse(file, displayName)
            DocumentFormat.CSV -> csvParser.parse(file, displayName)
            DocumentFormat.JSON,
            DocumentFormat.XML,
            DocumentFormat.YAML,
            DocumentFormat.PLAIN_TEXT -> codeTextParser.parse(file, displayName, format)
        }
    }
}

object EmbeddedImageLoader {
    private val cacheSizeKb = (Runtime.getRuntime().maxMemory() / 1024L / 16L).toInt().coerceAtLeast(4 * 1024)
    private val cache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun decode(block: DocumentBlock.ImageBlock, maxWidthPx: Int = 1400): Bitmap? {
        val key = "${block.filePath}|${block.archivePath}|${block.archiveEntry}|${block.base64Data?.hashCode()}"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val bytes: ByteArray = when {
            !block.filePath.isNullOrBlank() -> runCatching { File(block.filePath!!).readBytes() }.getOrNull()
            !block.archivePath.isNullOrBlank() && !block.archiveEntry.isNullOrBlank() -> runCatching {
                ZipFile(File(block.archivePath!!)).use { zip ->
                    val entry = zip.getEntry(block.archiveEntry!!) ?: return null
                    zip.getInputStream(entry).use { it.readBytes() }
                }
            }.getOrNull()
            !block.base64Data.isNullOrBlank() -> runCatching {
                Base64.decode(block.base64Data, Base64.DEFAULT)
            }.getOrNull()
            else -> null
        } ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxWidthPx) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        cache.put(key, bmp)
        return bmp
    }
}
