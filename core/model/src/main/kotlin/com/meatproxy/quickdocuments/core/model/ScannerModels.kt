package com.meatproxy.quickdocuments.core.model

import kotlin.math.abs

data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f)
    )
}

data class QuadCorners(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint
) {
    fun asList(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun area(): Float {
        val pts = asList()
        var sum = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sum += (a.x * b.y) - (b.x * a.y)
        }
        return abs(sum) * 0.5f
    }

    fun isConvex(): Boolean {
        val pts = asList()
        var sign = 0
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            val currentSign = when {
                cross > 1e-5f -> 1
                cross < -1e-5f -> -1
                else -> 0
            }
            if (currentSign != 0) {
                if (sign == 0) sign = currentSign
                else if (sign != currentSign) return false
            }
        }
        return sign != 0
    }

    fun rotatedClockwise90(): QuadCorners {
        fun rot(p: NormalizedPoint) = NormalizedPoint(x = (1f - p.y).coerceIn(0f, 1f), y = p.x.coerceIn(0f, 1f))
        return QuadCorners(
            topLeft = rot(bottomLeft),
            topRight = rot(topLeft),
            bottomRight = rot(topRight),
            bottomLeft = rot(bottomRight)
        )
    }

    companion object {
        fun fullFrame(): QuadCorners = QuadCorners(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )

        fun defaultInset(margin: Float = 0.08f): QuadCorners = QuadCorners(
            topLeft = NormalizedPoint(margin, margin),
            topRight = NormalizedPoint(1f - margin, margin),
            bottomRight = NormalizedPoint(1f - margin, 1f - margin),
            bottomLeft = NormalizedPoint(margin, 1f - margin)
        )
    }
}

enum class EnhancementFilter(val label: String) {
    ORIGINAL("Original"),
    MAGIC_CLEAN("Magic Clean"),
    GRAYSCALE("Grayscale"),
    BLACK_AND_WHITE("B&W Ink")
}

data class OcrWordBox(
    val text: String,
    val confidence: Float,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val imageWidth: Int,
    val imageHeight: Int
)

data class OcrPageResult(
    val fullText: String,
    val words: List<OcrWordBox>,
    val language: String
)

data class ScanPage(
    val id: String,
    val rawImagePath: String,
    val enhancedImagePath: String? = null,
    val corners: QuadCorners = QuadCorners.defaultInset(),
    val rotationDegrees: Int = 0,
    val filter: EnhancementFilter = EnhancementFilter.MAGIC_CLEAN,
    val ocrResult: OcrPageResult? = null
)

enum class ScanExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val requiresOcr: Boolean,
    val description: String
) {
    SEARCHABLE_PDF(
        label = "Searchable PDF",
        extension = "pdf",
        mimeType = "application/pdf",
        requiresOcr = true,
        description = "Multi-page PDF with invisible selectable OCR text layer"
    ),
    IMAGE_PDF(
        label = "Image PDF",
        extension = "pdf",
        mimeType = "application/pdf",
        requiresOcr = false,
        description = "Compact multi-page PDF of cleaned scanned pages"
    ),
    ODT(
        label = "LibreOffice ODT",
        extension = "odt",
        mimeType = "application/vnd.oasis.opendocument.text",
        requiresOcr = true,
        description = "Editable OpenDocument Text (.odt) with OCR text"
    ),
    DOCX(
        label = "Word DOCX",
        extension = "docx",
        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        requiresOcr = true,
        description = "Editable Microsoft Word (.docx) with OCR text"
    ),
    MARKDOWN(
        label = "Markdown",
        extension = "md",
        mimeType = "text/markdown",
        requiresOcr = true,
        description = "Clean Markdown (.md) formatted by scanned page"
    ),
    TXT(
        label = "Plain Text",
        extension = "txt",
        mimeType = "text/plain",
        requiresOcr = true,
        description = "UTF-8 plain text (.txt) extracted via OCR"
    ),
    PNG_IMAGES(
        label = "PNG Images",
        extension = "png",
        mimeType = "image/png",
        requiresOcr = false,
        description = "Lossless PNG images for every scanned page"
    ),
    JPEG_IMAGES(
        label = "JPEG Images",
        extension = "jpg",
        mimeType = "image/jpeg",
        requiresOcr = false,
        description = "High-efficiency JPEG images for every scanned page"
    )
}
