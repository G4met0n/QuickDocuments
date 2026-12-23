package com.meatproxy.quickdocuments.core.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

sealed interface DocumentPreview {
    data class Thumbnail(val bitmap: Bitmap) : DocumentPreview
    data class TextSnippet(val text: String) : DocumentPreview
    data object Unavailable : DocumentPreview
}

class DevicePreviewExtractor(
    private val context: Context? = null
) {
    private val concurrencyGate = Semaphore(2)
    private val cache = object : LruCache<String, DocumentPreview>(160) {}

    fun getCached(itemId: String): DocumentPreview? = cache.get(itemId)

    fun clear() {
        cache.evictAll()
    }

    suspend fun loadPreview(item: DeviceDocumentItem): DocumentPreview {
        cache.get(item.id)?.let { return it }

        return concurrencyGate.withPermit {
            cache.get(item.id)?.let { return@withPermit it }
            val result = withContext(Dispatchers.IO) {
                runCatching { extractUncached(item) }.getOrDefault(DocumentPreview.Unavailable)
            }
            cache.put(item.id, result)
            result
        }
    }

    suspend fun loadPreviewForFile(
        cacheKey: String,
        filePath: String,
        displayName: String,
        format: DocumentFormat,
        sizeBytes: Long = 0L,
        modifiedMs: Long = 0L
    ): DocumentPreview {
        cache.get(cacheKey)?.let { return it }
        val file = File(filePath)
        if (!file.exists()) {
            cache.put(cacheKey, DocumentPreview.Unavailable)
            return DocumentPreview.Unavailable
        }
        val item = DeviceDocumentItem(
            id = cacheKey,
            uriString = "file://${file.absolutePath}",
            filePath = file.absolutePath,
            displayName = displayName,
            relativeFolder = file.parentFile?.name.orEmpty(),
            format = format,
            sizeBytes = sizeBytes,
            dateAddedOrModifiedMs = modifiedMs
        )
        return loadPreview(item)
    }

    fun extractSnippetFromFile(file: File, format: DocumentFormat): DocumentPreview {
        val item = DeviceDocumentItem(
            id = file.absolutePath,
            uriString = "file://${file.absolutePath}",
            filePath = file.absolutePath,
            displayName = file.name,
            relativeFolder = file.parentFile?.name.orEmpty(),
            format = format,
            sizeBytes = file.length(),
            dateAddedOrModifiedMs = file.lastModified()
        )
        return runCatching { extractUncached(item) }.getOrDefault(DocumentPreview.Unavailable)
    }

    private fun extractUncached(item: DeviceDocumentItem): DocumentPreview {
        return when (item.format) {
            DocumentFormat.PDF -> renderPdfThumbnail(item)
            DocumentFormat.CBZ -> renderCbzThumbnail(item)
            DocumentFormat.DOCX -> extractZipXmlSnippet(item, listOf("word/document.xml"))
            DocumentFormat.PPTX -> extractZipXmlSnippet(item, listOf("ppt/slides/slide1.xml", "ppt/slides/slide2.xml"))
            DocumentFormat.XLSX -> extractZipXmlSnippet(item, listOf("xl/sharedStrings.xml", "xl/worksheets/sheet1.xml"))
            DocumentFormat.ODT,
            DocumentFormat.ODP,
            DocumentFormat.ODS -> {
                if (item.displayName.lowercase().let { it.endsWith(".fodt") || it.endsWith(".fodp") || it.endsWith(".fods") }) {
                    extractXmlTextSnippet(item)
                } else {
                    extractZipXmlSnippet(item, listOf("content.xml"))
                }
            }
            DocumentFormat.EPUB -> extractEpubSnippet(item)
            DocumentFormat.FB2 -> {
                if (item.displayName.lowercase().endsWith(".zip")) {
                    extractZipXmlSnippet(item, emptyList(), suffixMatch = ".fb2")
                } else {
                    extractXmlTextSnippet(item)
                }
            }
            DocumentFormat.HTML,
            DocumentFormat.MHTML -> extractHtmlSnippet(item)
            DocumentFormat.RTF -> extractRtfSnippet(item)
            DocumentFormat.MARKDOWN,
            DocumentFormat.ORG,
            DocumentFormat.RST,
            DocumentFormat.LATEX,
            DocumentFormat.CSV,
            DocumentFormat.JSON,
            DocumentFormat.XML,
            DocumentFormat.YAML,
            DocumentFormat.PLAIN_TEXT -> extractPlainTextSnippet(item)
        }
    }

    private fun renderPdfThumbnail(item: DeviceDocumentItem): DocumentPreview {
        val pfd = openPfd(item) ?: return DocumentPreview.Unavailable
        return pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount <= 0) return DocumentPreview.Unavailable
                renderer.openPage(0).use { page ->
                    val targetW = 160
                    val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                    val targetH = (targetW * aspect).toInt().coerceIn(80, 240)
                    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    DocumentPreview.Thumbnail(bitmap)
                }
            }
        }
    }

    private fun renderCbzThumbnail(item: DeviceDocumentItem): DocumentPreview {
        val stream = openStream(item) ?: return DocumentPreview.Unavailable
        return stream.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val lower = entry.name.lowercase()
                    if (!entry.isDirectory &&
                        !lower.startsWith("__macosx/") &&
                        (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp"))
                    ) {
                        val bytes = zis.readNBytesBounded(2 * 1024 * 1024)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            var sample = 1
                            while (bounds.outWidth / sample > 200 || bounds.outHeight / sample > 260) {
                                sample *= 2
                            }
                            val opts = BitmapFactory.Options().apply {
                                inSampleSize = sample
                                inPreferredConfig = Bitmap.Config.RGB_565
                            }
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                            if (bmp != null) return DocumentPreview.Thumbnail(bmp)
                        }
                    }
                    entry = zis.nextEntry
                }
                DocumentPreview.Unavailable
            }
        }
    }

    private fun extractZipXmlSnippet(
        item: DeviceDocumentItem,
        preferredEntries: List<String>,
        suffixMatch: String? = null
    ): DocumentPreview {
        val stream = openStream(item) ?: return DocumentPreview.Unavailable
        return stream.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val matched = if (suffixMatch != null) {
                        entry.name.endsWith(suffixMatch, ignoreCase = true)
                    } else {
                        entry.name in preferredEntries
                    }
                    if (!entry.isDirectory && matched) {
                        val chunk = zis.readNBytesBounded(16_384)
                        val text = stripXmlToSnippet(String(chunk, StandardCharsets.UTF_8))
                        if (text.isNotEmpty()) return DocumentPreview.TextSnippet(text)
                    }
                    entry = zis.nextEntry
                }
                DocumentPreview.Unavailable
            }
        }
    }

    private fun extractEpubSnippet(item: DeviceDocumentItem): DocumentPreview {
        val stream = openStream(item) ?: return DocumentPreview.Unavailable
        return stream.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val lower = entry.name.lowercase()
                    if (!entry.isDirectory && (lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) && !lower.contains("toc") && !lower.contains("nav")) {
                        val chunk = zis.readNBytesBounded(12_288)
                        val text = stripXmlToSnippet(String(chunk, StandardCharsets.UTF_8))
                        if (text.length >= 12) return DocumentPreview.TextSnippet(text)
                    }
                    entry = zis.nextEntry
                }
                DocumentPreview.Unavailable
            }
        }
    }

    private fun extractXmlTextSnippet(item: DeviceDocumentItem): DocumentPreview {
        val head = readHeadText(item, 12_288) ?: return DocumentPreview.Unavailable
        val snippet = stripXmlToSnippet(head)
        return if (snippet.isNotEmpty()) DocumentPreview.TextSnippet(snippet) else DocumentPreview.Unavailable
    }

    private fun extractHtmlSnippet(item: DeviceDocumentItem): DocumentPreview {
        val head = readHeadText(item, 12_288) ?: return DocumentPreview.Unavailable
        val body = head.substringAfter("<body", head).substringAfter(">", head)
        val snippet = stripXmlToSnippet(body)
        return if (snippet.isNotEmpty()) DocumentPreview.TextSnippet(snippet) else DocumentPreview.Unavailable
    }

    private fun extractRtfSnippet(item: DeviceDocumentItem): DocumentPreview {
        val head = readHeadText(item, 6_144) ?: return DocumentPreview.Unavailable
        val stripped = head
            .replace(Regex("\\{\\\\fonttbl[^}]*\\}"), " ")
            .replace(Regex("\\{\\\\colortbl[^}]*\\}"), " ")
            .replace(Regex("\\\\[a-zA-Z]+-?\\d*\\s?"), " ")
            .replace("{", " ")
            .replace("}", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(180)
        return if (stripped.isNotEmpty()) DocumentPreview.TextSnippet(stripped) else DocumentPreview.Unavailable
    }

    private fun extractPlainTextSnippet(item: DeviceDocumentItem): DocumentPreview {
        val head = readHeadText(item, 4_096) ?: return DocumentPreview.Unavailable
        val cleaned = head
            .trimStart('\uFEFF')
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(4)
            .joinToString("\n")
            .take(180)
        return if (cleaned.isNotEmpty()) DocumentPreview.TextSnippet(cleaned) else DocumentPreview.Unavailable
    }

    private fun stripXmlToSnippet(xml: String): String {
        val sb = StringBuilder(220)
        var inTag = false
        var lastWasSpace = true
        for (ch in xml) {
            if (sb.length >= 180) break
            when {
                ch == '<' -> {
                    inTag = true
                    if (!lastWasSpace && sb.isNotEmpty()) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
                ch == '>' -> inTag = false
                !inTag -> {
                    if (ch.isWhitespace()) {
                        if (!lastWasSpace && sb.isNotEmpty()) {
                            sb.append(' ')
                            lastWasSpace = true
                        }
                    } else {
                        sb.append(ch)
                        lastWasSpace = false
                    }
                }
            }
        }
        return XmlStreamHelper.decodeHtmlEntities(sb.toString()).trim()
    }

    private fun readHeadText(item: DeviceDocumentItem, maxBytes: Int): String? {
        val stream = openStream(item) ?: return null
        return stream.use { s ->
            val bytes = s.readNBytesBounded(maxBytes)
            if (bytes.isEmpty()) null else String(bytes, StandardCharsets.UTF_8)
        }
    }

    private fun openStream(item: DeviceDocumentItem): InputStream? {
        val path = item.filePath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists() && file.canRead()) return FileInputStream(file)
        }
        val ctx = context ?: return null
        return runCatching { ctx.contentResolver.openInputStream(Uri.parse(item.uriString)) }.getOrNull()
    }

    private fun openPfd(item: DeviceDocumentItem): ParcelFileDescriptor? {
        val path = item.filePath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists() && file.canRead()) {
                return runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
            }
        }
        val ctx = context ?: return null
        return runCatching { ctx.contentResolver.openFileDescriptor(Uri.parse(item.uriString), "r") }.getOrNull()
    }

    private fun InputStream.readNBytesBounded(maxBytes: Int): ByteArray {
        val buf = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val read = read(buf, offset, maxBytes - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == maxBytes) buf else buf.copyOf(offset)
    }
}
