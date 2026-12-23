package com.meatproxy.quickdocuments.core.scanner.vision

import android.graphics.Bitmap
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object ImageEnhancer {
    fun applyFilter(source: Bitmap, filter: EnhancementFilter): Bitmap {
        return when (filter) {
            EnhancementFilter.ORIGINAL -> source.copy(Bitmap.Config.ARGB_8888, false)
            EnhancementFilter.MAGIC_CLEAN -> applyMagicClean(source)
            EnhancementFilter.GRAYSCALE -> applyGrayscale(source)
            EnhancementFilter.BLACK_AND_WHITE -> applySauvolaBinarization(source)
        }
    }

    /**
     * Shadow & yellow-paper removal via integral-image local illumination normalization.
     * Estimates local background brightness with a large box window, divides each channel,
     * and applies a crisp document contrast curve while preserving ink color.
     */
    private fun applyMagicClean(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val intR = LongArray((w + 1) * (h + 1))
        val intG = LongArray((w + 1) * (h + 1))
        val intB = LongArray((w + 1) * (h + 1))
        val stride = w + 1

        for (y in 0 until h) {
            var rowR = 0L
            var rowG = 0L
            var rowB = 0L
            val srcRow = y * w
            val dstRow = (y + 1) * stride
            val prevRow = y * stride
            for (x in 0 until w) {
                val c = pixels[srcRow + x]
                rowR += (c shr 16) and 0xFF
                rowG += (c shr 8) and 0xFF
                rowB += c and 0xFF
                intR[dstRow + x + 1] = intR[prevRow + x + 1] + rowR
                intG[dstRow + x + 1] = intG[prevRow + x + 1] + rowG
                intB[dstRow + x + 1] = intB[prevRow + x + 1] + rowB
            }
        }

        val radius = (min(w, h) / 28).coerceIn(10, 48)
        val out = IntArray(w * h)

        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            val r1 = y1 * stride
            val r2 = (y2 + 1) * stride
            val rowOff = y * w
            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toFloat()

                val bgR = ((intR[r2 + x2 + 1] - intR[r1 + x2 + 1] - intR[r2 + x1] + intR[r1 + x1]) / count).coerceAtLeast(32f)
                val bgG = ((intG[r2 + x2 + 1] - intG[r1 + x2 + 1] - intG[r2 + x1] + intG[r1 + x1]) / count).coerceAtLeast(32f)
                val bgB = ((intB[r2 + x2 + 1] - intB[r1 + x2 + 1] - intB[r2 + x1] + intB[r1 + x1]) / count).coerceAtLeast(32f)

                val c = pixels[rowOff + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                val nr = enhanceChannel(r * 255f / bgR)
                val ng = enhanceChannel(g * 255f / bgG)
                val nb = enhanceChannel(b * 255f / bgB)
                out[rowOff + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }

    private fun enhanceChannel(normalized: Float): Int {
        // Gentle white-clip & dark-ink punch for paper clarity
        val stretched = (normalized - 18f) * (255f / 215f)
        return stretched.toInt().coerceIn(0, 255)
    }

    private fun applyGrayscale(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(w * h)
        val hist = IntArray(256)
        for (i in pixels.indices) {
            val c = pixels[i]
            val y = ((54 * ((c shr 16) and 0xFF) + 183 * ((c shr 8) and 0xFF) + 19 * (c and 0xFF)) shr 8).coerceIn(0, 255)
            luma[i] = y
            hist[y]++
        }

        val total = pixels.size
        val lowTarget = (total * 0.02f).toInt()
        val highTarget = (total * 0.98f).toInt()
        var acc = 0
        var low = 0
        var high = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= lowTarget) {
                low = v
                break
            }
        }
        acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= highTarget) {
                high = v
                break
            }
        }
        val span = (high - low).coerceAtLeast(1).toFloat()

        val out = IntArray(w * h)
        for (i in luma.indices) {
            val g = (((luma[i] - low) * 255f) / span).toInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Integral-image Sauvola local adaptive binarization:
     * T(x,y) = mean * (1 + k * (stdDev / R - 1))
     */
    private fun applySauvolaBinarization(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val stride = w + 1
        val sum = LongArray(stride * (h + 1))
        val sumSq = LongArray(stride * (h + 1))
        val gray = IntArray(w * h)

        for (y in 0 until h) {
            var rowSum = 0L
            var rowSq = 0L
            val srcRow = y * w
            val dstRow = (y + 1) * stride
            val prevRow = y * stride
            for (x in 0 until w) {
                val c = pixels[srcRow + x]
                val g = ((54 * ((c shr 16) and 0xFF) + 183 * ((c shr 8) and 0xFF) + 19 * (c and 0xFF)) shr 8).coerceIn(0, 255)
                gray[srcRow + x] = g
                rowSum += g
                rowSq += g.toLong() * g.toLong()
                sum[dstRow + x + 1] = sum[prevRow + x + 1] + rowSum
                sumSq[dstRow + x + 1] = sumSq[prevRow + x + 1] + rowSq
            }
        }

        val radius = (min(w, h) / 40).coerceIn(8, 28)
        val k = 0.28
        val rMax = 128.0
        val out = IntArray(w * h)

        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            val r1 = y1 * stride
            val r2 = (y2 + 1) * stride
            val rowOff = y * w
            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toDouble()

                val s = (sum[r2 + x2 + 1] - sum[r1 + x2 + 1] - sum[r2 + x1] + sum[r1 + x1]).toDouble()
                val sq = (sumSq[r2 + x2 + 1] - sumSq[r1 + x2 + 1] - sumSq[r2 + x1] + sumSq[r1 + x1]).toDouble()
                val mean = s / count
                val variance = max(0.0, sq / count - mean * mean)
                val stdDev = sqrt(variance)
                val threshold = mean * (1.0 + k * ((stdDev / rMax) - 1.0))

                val isInk = gray[rowOff + x] < threshold
                out[rowOff + x] = if (isInk) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }
}
