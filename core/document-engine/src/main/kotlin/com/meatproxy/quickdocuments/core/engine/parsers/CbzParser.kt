package com.meatproxy.quickdocuments.core.engine.parsers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.meatproxy.quickdocuments.core.engine.XmlStreamHelper
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.OutlineItem
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import java.io.File
import java.util.zip.ZipFile

class CbzParser {
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    fun parse(file: File, displayName: String): ParsedDocument.PagedComic {
        val entries = mutableListOf<String>()
        ZipFile(file).use { zip ->
            val iter = zip.entries()
            while (iter.hasMoreElements()) {
                val entry = iter.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith('.')) continue
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in imageExtensions) entries += name
            }
        }
        val sorted = entries.sortedWith(XmlStreamHelper::naturalCompare)
        val outline = sorted.mapIndexed { idx, entryName ->
            OutlineItem(
                id = "cbz_p_$idx",
                title = "Page ${idx + 1} (${entryName.substringAfterLast('/')})",
                level = 1,
                targetIndex = idx
            )
        }
        return ParsedDocument.PagedComic(
            title = displayName.substringBeforeLast('.'),
            format = DocumentFormat.CBZ,
            outline = outline,
            metadata = mapOf("pages" to sorted.size.toString()),
            entryNames = sorted,
            archivePath = file.absolutePath
        )
    }
}

class CbzPageLoader(
    private val archivePath: String
) {
    private val cacheSizeKb = (Runtime.getRuntime().maxMemory() / 1024L / 10L).toInt().coerceAtLeast(8 * 1024)
    private val cache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun loadPage(entryName: String, maxDimensionPx: Int = 1800): Bitmap? {
        val cacheKey = "$entryName@$maxDimensionPx"
        cache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val bytes = runCatching {
            ZipFile(File(archivePath)).use { zip ->
                val entry = zip.getEntry(entryName) ?: return null
                zip.getInputStream(entry).use { it.readBytes() }
            }
        }.getOrNull() ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimensionPx || bounds.outHeight / sampleSize > maxDimensionPx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        cache.put(cacheKey, bitmap)
        return bitmap
    }

    fun clear() {
        cache.evictAll()
    }
}
