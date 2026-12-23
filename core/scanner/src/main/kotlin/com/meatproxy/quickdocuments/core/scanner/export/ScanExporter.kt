package com.meatproxy.quickdocuments.core.scanner.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.meatproxy.quickdocuments.core.model.OcrPageResult
import com.meatproxy.quickdocuments.core.model.ScanExportFormat
import com.meatproxy.quickdocuments.core.model.ScanPage
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.time.Instant
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportedScanResult(
    val files: List<File>,
    val primaryFile: File,
    val format: ScanExportFormat,
    val ocrSnippet: String
)

class ScanExporter {
    suspend fun export(
        pages: List<ScanPage>,
        baseName: String,
        format: ScanExportFormat,
        outputDir: File,
        jpegQuality: Int = 88
    ): ExportedScanResult = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "Cannot export an empty scan session" }
        if (!outputDir.exists()) outputDir.mkdirs()

        val safeName = sanitizeFileName(baseName).ifBlank { "Scan_${System.currentTimeMillis()}" }
        val combinedOcr = pages.mapNotNull { it.ocrResult?.fullText?.takeIf(String::isNotBlank) }
            .joinToString("\n\n")

        val exportedFiles: List<File> = when (format) {
            ScanExportFormat.SEARCHABLE_PDF -> {
                val out = uniqueFile(outputDir, safeName, "pdf")
                exportPdf(pages, out, includeOcrTextLayer = true, jpegQuality = jpegQuality)
                listOf(out)
            }
            ScanExportFormat.IMAGE_PDF -> {
                val out = uniqueFile(outputDir, safeName, "pdf")
                exportPdf(pages, out, includeOcrTextLayer = false, jpegQuality = jpegQuality)
                listOf(out)
            }
            ScanExportFormat.ODT -> {
                val out = uniqueFile(outputDir, safeName, "odt")
                exportOdt(pages, safeName, out)
                listOf(out)
            }
            ScanExportFormat.DOCX -> {
                val out = uniqueFile(outputDir, safeName, "docx")
                exportDocx(pages, safeName, out)
                listOf(out)
            }
            ScanExportFormat.MARKDOWN -> {
                val out = uniqueFile(outputDir, safeName, "md")
                exportMarkdown(pages, safeName, out)
                listOf(out)
            }
            ScanExportFormat.TXT -> {
                val out = uniqueFile(outputDir, safeName, "txt")
                exportTxt(pages, out)
                listOf(out)
            }
            ScanExportFormat.PNG_IMAGES -> {
                exportImages(pages, safeName, outputDir, Bitmap.CompressFormat.PNG, 100, "png")
            }
            ScanExportFormat.JPEG_IMAGES -> {
                exportImages(pages, safeName, outputDir, Bitmap.CompressFormat.JPEG, jpegQuality, "jpg")
            }
        }

        ExportedScanResult(
            files = exportedFiles,
            primaryFile = exportedFiles.first(),
            format = format,
            ocrSnippet = combinedOcr.take(1500)
        )
    }

    fun exportPdf(
        pages: List<ScanPage>,
        outFile: File,
        includeOcrTextLayer: Boolean,
        jpegQuality: Int = 88
    ) {
        val quality = (jpegQuality.coerceIn(50, 100)) / 100f
        PDDocument().use { document ->
            for (page in pages) {
                val imgPath = page.enhancedImagePath ?: page.rawImagePath
                val bitmap = BitmapFactory.decodeFile(imgPath) ?: continue
                try {
                    // Scale page to A4 width (595 pt) preserving scanned aspect ratio
                    val pageWidthPt = 595f
                    val pageHeightPt = (pageWidthPt * (bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1).toFloat()))
                        .coerceIn(200f, 1684f)
                    val pdPage = PDPage(PDRectangle(pageWidthPt, pageHeightPt))
                    document.addPage(pdPage)

                    val pdImage = JPEGFactory.createFromImage(document, bitmap, quality)
                    PDPageContentStream(document, pdPage).use { cs ->
                        cs.drawImage(pdImage, 0f, 0f, pageWidthPt, pageHeightPt)

                        if (includeOcrTextLayer && page.ocrResult != null) {
                            drawInvisibleOcrLayer(
                                cs = cs,
                                ocr = page.ocrResult!!,
                                pageWidthPt = pageWidthPt,
                                pageHeightPt = pageHeightPt,
                                bitmapWidth = bitmap.width,
                                bitmapHeight = bitmap.height
                            )
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            document.save(outFile)
        }
    }

    private fun drawInvisibleOcrLayer(
        cs: PDPageContentStream,
        ocr: OcrPageResult,
        pageWidthPt: Float,
        pageHeightPt: Float,
        bitmapWidth: Int,
        bitmapHeight: Int
    ) {
        val font = PDType1Font.HELVETICA
        if (ocr.words.isNotEmpty()) {
            for (word in ocr.words) {
                val safe = toWinAnsiSafe(word.text)
                if (safe.isBlank()) continue
                val imgW = word.imageWidth.takeIf { it > 0 } ?: bitmapWidth
                val imgH = word.imageHeight.takeIf { it > 0 } ?: bitmapHeight
                val scaleX = pageWidthPt / imgW.coerceAtLeast(1).toFloat()
                val scaleY = pageHeightPt / imgH.coerceAtLeast(1).toFloat()

                val boxW = ((word.right - word.left).coerceAtLeast(4) * scaleX)
                val boxH = ((word.bottom - word.top).coerceAtLeast(6) * scaleY)
                val pdfX = (word.left * scaleX).coerceIn(0f, pageWidthPt - 2f)
                val pdfY = (pageHeightPt - (word.bottom * scaleY)).coerceIn(2f, pageHeightPt - 2f)
                val fontSize = (boxH * 0.88f).coerceIn(4f, 72f)

                runCatching {
                    val naturalWidth = (font.getStringWidth(safe) / 1000f) * fontSize
                    val hScale = if (naturalWidth > 0.1f) ((boxW / naturalWidth) * 100f).coerceIn(25f, 300f) else 100f
                    cs.beginText()
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    cs.setFont(font, fontSize)
                    cs.setHorizontalScaling(hScale)
                    cs.newLineAtOffset(pdfX, pdfY)
                    cs.showText(safe)
                    cs.endText()
                }
            }
        } else if (ocr.fullText.isNotBlank()) {
            // Fallback invisible text block if word boxes were unavailable
            val lines = ocr.fullText.lines().filter { it.isNotBlank() }
            var y = pageHeightPt - 24f
            for (line in lines) {
                if (y < 12f) break
                val safe = toWinAnsiSafe(line)
                if (safe.isBlank()) continue
                runCatching {
                    cs.beginText()
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    cs.setFont(font, 10f)
                    cs.newLineAtOffset(24f, y)
                    cs.showText(safe)
                    cs.endText()
                }
                y -= 14f
            }
        }
    }

    fun exportOdt(pages: List<ScanPage>, title: String, outFile: File) {
        val mimetypeBytes = "application/vnd.oasis.opendocument.text".toByteArray(StandardCharsets.US_ASCII)
        val manifestXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.2">
              <manifest:file-entry manifest:full-path="/" manifest:version="1.2" manifest:media-type="application/vnd.oasis.opendocument.text"/>
              <manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/>
              <manifest:file-entry manifest:full-path="styles.xml" manifest:media-type="text/xml"/>
              <manifest:file-entry manifest:full-path="meta.xml" manifest:media-type="text/xml"/>
            </manifest:manifest>
        """.trimIndent()

        val metaXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-meta xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:dc="http://purl.org/dc/elements/1.1/"
                xmlns:meta="urn:oasis:names:tc:opendocument:xmlns:meta:1.0" office:version="1.2">
              <office:meta>
                <dc:title>${escapeXml(title)}</dc:title>
                <meta:generator>QuickDocuments Android</meta:generator>
                <meta:creation-date>${Instant.now()}</meta:creation-date>
              </office:meta>
            </office:document-meta>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0" office:version="1.2">
              <office:styles>
                <style:style style:name="Heading_1" style:family="paragraph">
                  <style:text-properties fo:font-weight="bold" fo:font-size="16pt"/>
                </style:style>
                <style:style style:name="Standard" style:family="paragraph">
                  <style:text-properties fo:font-size="11pt"/>
                </style:style>
              </office:styles>
            </office:document-styles>
        """.trimIndent()

        val bodyXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append('\n')
            append("""<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" """)
            append("""xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" office:version="1.2">""")
            append("<office:body><office:text>")
            append("""<text:h text:style-name="Heading_1" text:outline-level="1">${escapeXml(title)}</text:h>""")
            pages.forEachIndexed { idx, page ->
                if (pages.size > 1) {
                    append("""<text:h text:style-name="Heading_1" text:outline-level="2">Page ${idx + 1}</text:h>""")
                }
                val text = page.ocrResult?.fullText?.trim().orEmpty()
                if (text.isEmpty()) {
                    append("""<text:p text:style-name="Standard">[No OCR text extracted for page ${idx + 1}]</text:p>""")
                } else {
                    text.split(Regex("\\n\\s*\\n")).forEach { para ->
                        val clean = para.trim()
                        if (clean.isNotEmpty()) {
                            append("""<text:p text:style-name="Standard">${escapeXml(clean)}</text:p>""")
                        }
                    }
                }
            }
            append("</office:text></office:body></office:document-content>")
        }

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            // OASIS ODF spec requires uncompressed "mimetype" as the very first ZIP entry
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetypeBytes.size.toLong()
                compressedSize = mimetypeBytes.size.toLong()
                crc = CRC32().apply { update(mimetypeBytes) }.value
            }
            zos.putNextEntry(mimeEntry)
            zos.write(mimetypeBytes)
            zos.closeEntry()

            writeZipText(zos, "META-INF/manifest.xml", manifestXml)
            writeZipText(zos, "meta.xml", metaXml)
            writeZipText(zos, "styles.xml", stylesXml)
            writeZipText(zos, "content.xml", bodyXml)
        }
    }

    fun exportDocx(pages: List<ScanPage>, title: String, outFile: File) {
        val contentTypesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
              <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
            </Types>
        """.trimIndent()

        val rootRelsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
            </Relationships>
        """.trimIndent()

        val docRelsXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()

        val coreXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                xmlns:dc="http://purl.org/dc/elements/1.1/">
              <dc:title>${escapeXml(title)}</dc:title>
              <dc:creator>QuickDocuments</dc:creator>
            </cp:coreProperties>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
                <w:name w:val="Normal"/>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading1">
                <w:name w:val="heading 1"/>
                <w:rPr><w:b/><w:sz w:val="32"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading2">
                <w:name w:val="heading 2"/>
                <w:rPr><w:b/><w:sz w:val="26"/></w:rPr>
              </w:style>
            </w:styles>
        """.trimIndent()

        val documentXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append('\n')
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            append("""<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>${escapeXml(title)}</w:t></w:r></w:p>""")
            pages.forEachIndexed { idx, page ->
                if (idx > 0) {
                    append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
                }
                if (pages.size > 1) {
                    append("""<w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>Page ${idx + 1}</w:t></w:r></w:p>""")
                }
                val text = page.ocrResult?.fullText?.trim().orEmpty()
                if (text.isEmpty()) {
                    append("""<w:p><w:r><w:t>[No OCR text extracted for page ${idx + 1}]</w:t></w:r></w:p>""")
                } else {
                    text.split(Regex("\\n\\s*\\n")).forEach { para ->
                        val clean = para.trim()
                        if (clean.isNotEmpty()) {
                            append("""<w:p><w:r><w:t xml:space="preserve">${escapeXml(clean)}</w:t></w:r></w:p>""")
                        }
                    }
                }
            }
            append("</w:body></w:document>")
        }

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            writeZipText(zos, "[Content_Types].xml", contentTypesXml)
            writeZipText(zos, "_rels/.rels", rootRelsXml)
            writeZipText(zos, "docProps/core.xml", coreXml)
            writeZipText(zos, "word/_rels/document.xml.rels", docRelsXml)
            writeZipText(zos, "word/styles.xml", stylesXml)
            writeZipText(zos, "word/document.xml", documentXml)
        }
    }

    fun exportMarkdown(pages: List<ScanPage>, title: String, outFile: File) {
        val md = buildString {
            append("# ").append(title).append("\n\n")
            pages.forEachIndexed { idx, page ->
                if (pages.size > 1) {
                    append("## Page ").append(idx + 1).append("\n\n")
                }
                val text = page.ocrResult?.fullText?.trim().orEmpty()
                if (text.isEmpty()) {
                    append("*No OCR text extracted for page ${idx + 1}.*\n\n")
                } else {
                    append(text).append("\n\n")
                }
                if (idx < pages.lastIndex) append("---\n\n")
            }
        }
        outFile.writeText(md, StandardCharsets.UTF_8)
    }

    fun exportTxt(pages: List<ScanPage>, outFile: File) {
        val txt = pages.mapIndexed { idx, page ->
            val header = if (pages.size > 1) "=== Page ${idx + 1} ===\n" else ""
            header + page.ocrResult?.fullText?.trim().orEmpty()
        }.joinToString("\n\n")
        outFile.writeText(txt, StandardCharsets.UTF_8)
    }

    private fun exportImages(
        pages: List<ScanPage>,
        safeName: String,
        outputDir: File,
        compressFormat: Bitmap.CompressFormat,
        quality: Int,
        ext: String
    ): List<File> {
        val outFiles = mutableListOf<File>()
        pages.forEachIndexed { idx, page ->
            val srcPath = page.enhancedImagePath ?: page.rawImagePath
            val bmp = BitmapFactory.decodeFile(srcPath) ?: return@forEachIndexed
            try {
                val suffix = if (pages.size > 1) "_p${idx + 1}" else ""
                val outFile = uniqueFile(outputDir, "$safeName$suffix", ext)
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(compressFormat, quality, fos)
                }
                outFiles += outFile
            } finally {
                bmp.recycle()
            }
        }
        return outFiles
    }

    private fun writeZipText(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()
    }

    private fun escapeXml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun toWinAnsiSafe(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (ch.code in 0x20..0x7E) {
                sb.append(ch)
            } else if (ch.code in 0xA0..0xFF) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun sanitizeFileName(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9._ -]"), "_").trim('_').take(80)

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var candidate = File(dir, "$base.$ext")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_${counter++}.$ext")
        }
        return candidate
    }
}
