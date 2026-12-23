package com.meatproxy.quickdocuments.core.engine.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

class PdfPageRenderer(
    private val file: File
) : Closeable {
    private val mutex = Mutex()
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var cachedPageCount: Int = -1

    private val cacheSizeKb = (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceAtLeast(12 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    suspend fun getPageCount(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureOpenLocked()
            cachedPageCount
        }
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        invertForDarkMode: Boolean = false
    ): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidthPx.coerceIn(320, 2600)
        val cacheKey = "${pageIndex}_${clampedWidth}_$invertForDarkMode"
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

        mutex.withLock {
            bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return@withLock it }
            ensureOpenLocked()
            val pdfRenderer = renderer ?: return@withLock null
            if (pageIndex !in 0 until pdfRenderer.pageCount) return@withLock null

            pdfRenderer.openPage(pageIndex).use { page ->
                val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                val width = clampedWidth
                val height = (width * aspect).toInt().coerceIn(1, 4096)

                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                if (invertForDarkMode) {
                    applyNightInversion(bitmap)
                }

                bitmapCache.put(cacheKey, bitmap)
                bitmap
            }
        }
    }

    private fun applyNightInversion(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = 255 - ((c shr 16) and 0xFF)
            val g = 255 - ((c shr 8) and 0xFF)
            val b = 255 - (c and 0xFF)
            // Soft dark-paper ceiling to prevent harsh contrast
            val dr = (r * 0.90f).toInt().coerceIn(0, 255)
            val dg = (g * 0.90f).toInt().coerceIn(0, 255)
            val db = (b * 0.92f).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun ensureOpenLocked() {
        if (renderer != null) return
        if (!file.exists()) return
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd = descriptor
        renderer = PdfRenderer(descriptor).also {
            cachedPageCount = it.pageCount
        }
    }

    override fun close() {
        bitmapCache.evictAll()
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
    }
}
