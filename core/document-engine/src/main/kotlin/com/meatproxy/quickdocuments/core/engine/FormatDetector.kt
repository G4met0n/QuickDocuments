package com.meatproxy.quickdocuments.core.engine

import com.meatproxy.quickdocuments.core.model.DocumentFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

object FormatDetector {
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    fun detect(file: File, mimeTypeHint: String? = null, displayNameHint: String? = null): DocumentFormat {
        val name = displayNameHint?.ifBlank { file.name } ?: file.name
        if (file.exists() && file.length() > 0L) {
            val header = readHeader(file, 2048)
            // 1. PDF magic bytes: %PDF-
            if (header.size >= 5 &&
                header[0] == 0x25.toByte() &&
                header[1] == 0x50.toByte() &&
                header[2] == 0x44.toByte() &&
                header[3] == 0x46.toByte() &&
                header[4] == 0x2D.toByte()
            ) {
                return DocumentFormat.PDF
            }

            // 2. RTF magic bytes: {\rtf
            if (header.size >= 5 &&
                header[0] == 0x7B.toByte() &&
                header[1] == 0x5C.toByte() &&
                header[2] == 0x72.toByte() &&
                header[3] == 0x74.toByte() &&
                header[4] == 0x66.toByte()
            ) {
                return DocumentFormat.RTF
            }

            // 3. ZIP container inspection (DOCX, PPTX, XLSX, ODT, ODP, ODS, EPUB, FB2.ZIP, CBZ)
            if (header.size >= 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                (header[2] == 0x03.toByte() || header[2] == 0x05.toByte() || header[2] == 0x07.toByte())
            ) {
                detectZipFormat(file)?.let { return it }
            }

            // 4. Text / XML header sniffing (FODT, FODP, FODS, FB2, MHTML, HTML)
            val textHead = String(header, StandardCharsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            val lowerHead = textHead.lowercase()
            when {
                lowerHead.contains("office:document") && lowerHead.contains("opendocument.text") ->
                    return DocumentFormat.ODT
                lowerHead.contains("office:document") && lowerHead.contains("opendocument.presentation") ->
                    return DocumentFormat.ODP
                lowerHead.contains("office:document") && lowerHead.contains("opendocument.spreadsheet") ->
                    return DocumentFormat.ODS
                lowerHead.contains("<fictionbook") ->
                    return DocumentFormat.FB2
                (lowerHead.contains("mime-version:") && lowerHead.contains("multipart/related")) ||
                    lowerHead.contains("snapshot-content-location:") ->
                    return DocumentFormat.MHTML
                lowerHead.startsWith("<!doctype html") || lowerHead.startsWith("<html") ->
                    return DocumentFormat.HTML
            }
        }

        // 5. File extension fallback
        DocumentFormat.fromFileName(name)?.let { return it }

        // 6. MIME type fallback
        DocumentFormat.fromMimeType(mimeTypeHint)?.let { return it }

        return DocumentFormat.PLAIN_TEXT
    }

    private fun detectZipFormat(file: File): DocumentFormat? {
        return runCatching {
            ZipFile(file).use { zip ->
                // Check ODF / EPUB uncompressed mimetype entry first
                val mimetypeEntry = zip.getEntry("mimetype")
                if (mimetypeEntry != null) {
                    val mime = zip.getInputStream(mimetypeEntry)
                        .bufferedReader(StandardCharsets.UTF_8)
                        .use { it.readText().trim().lowercase() }
                    when {
                        mime.contains("opendocument.text") -> return DocumentFormat.ODT
                        mime.contains("opendocument.presentation") -> return DocumentFormat.ODP
                        mime.contains("opendocument.spreadsheet") -> return DocumentFormat.ODS
                        mime.contains("epub") -> return DocumentFormat.EPUB
                    }
                }

                // Inspect ZIP entry names
                var hasWord = false
                var hasPpt = false
                var hasExcel = false
                var hasContainerXml = false
                var hasContentXml = false
                var hasFb2 = false
                var imageCount = 0
                var nonDirCount = 0

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    nonDirCount++
                    val entryName = entry.name.lowercase()
                    when {
                        entryName == "word/document.xml" -> hasWord = true
                        entryName == "ppt/presentation.xml" -> hasPpt = true
                        entryName == "xl/workbook.xml" -> hasExcel = true
                        entryName == "meta-inf/container.xml" -> hasContainerXml = true
                        entryName == "content.xml" -> hasContentXml = true
                        entryName.endsWith(".fb2") -> hasFb2 = true
                    }
                    val ext = entryName.substringAfterLast('.', "")
                    if (ext in IMAGE_EXTENSIONS) imageCount++
                }

                when {
                    hasWord -> DocumentFormat.DOCX
                    hasPpt -> DocumentFormat.PPTX
                    hasExcel -> DocumentFormat.XLSX
                    hasContainerXml -> DocumentFormat.EPUB
                    hasFb2 -> DocumentFormat.FB2
                    hasContentXml -> {
                        val contentEntry = zip.getEntry("content.xml")
                        val snippet = contentEntry?.let {
                            zip.getInputStream(it).use { stream ->
                                val buf = ByteArray(1024)
                                val read = stream.read(buf).coerceAtLeast(0)
                                String(buf, 0, read, StandardCharsets.UTF_8)
                            }
                        }.orEmpty()
                        when {
                            snippet.contains("office:spreadsheet") -> DocumentFormat.ODS
                            snippet.contains("office:presentation") -> DocumentFormat.ODP
                            else -> DocumentFormat.ODT
                        }
                    }
                    nonDirCount > 0 && imageCount > 0 && imageCount >= (nonDirCount / 2).coerceAtLeast(1) ->
                        DocumentFormat.CBZ
                    else -> null
                }
            }
        }.getOrNull()
    }

    private fun readHeader(file: File, maxBytes: Int): ByteArray {
        val len = file.length().coerceAtMost(maxBytes.toLong()).toInt()
        if (len <= 0) return ByteArray(0)
        val buffer = ByteArray(len)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(buffer)
        }
        return buffer
    }
}
