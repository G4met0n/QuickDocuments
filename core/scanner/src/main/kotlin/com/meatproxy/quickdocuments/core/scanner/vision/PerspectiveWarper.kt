package com.meatproxy.quickdocuments.core.scanner.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.meatproxy.quickdocuments.core.model.QuadCorners
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PerspectiveWarper {
    fun warp(
        source: Bitmap,
        corners: QuadCorners,
        rotationDegrees: Int = 0,
        maxEdgePx: Int = 2400
    ): Bitmap {
        val sw = source.width.toFloat()
        val sh = source.height.toFloat()

        val tlX = corners.topLeft.x * sw
        val tlY = corners.topLeft.y * sh
        val trX = corners.topRight.x * sw
        val trY = corners.topRight.y * sh
        val brX = corners.bottomRight.x * sw
        val brY = corners.bottomRight.y * sh
        val blX = corners.bottomLeft.x * sw
        val blY = corners.bottomLeft.y * sh

        val widthTop = hypot((trX - tlX).toDouble(), (trY - tlY).toDouble())
        val widthBottom = hypot((brX - blX).toDouble(), (brY - blY).toDouble())
        val heightLeft = hypot((blX - tlX).toDouble(), (blY - tlY).toDouble())
        val heightRight = hypot((brX - trX).toDouble(), (brY - trY).toDouble())

        var outW = max(widthTop, widthBottom).roundToInt().coerceAtLeast(64)
        var outH = max(heightLeft, heightRight).roundToInt().coerceAtLeast(64)

        val scale = min(1f, maxEdgePx.toFloat() / max(outW, outH).toFloat())
        outW = (outW * scale).roundToInt().coerceAtLeast(64)
        outH = (outH * scale).roundToInt().coerceAtLeast(64)

        val srcPts = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPts = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat()
        )

        val matrix = Matrix()
        matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)

        val warped = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(warped)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)

        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        if (normalizedRot == 0) return warped

        val rotMatrix = Matrix().apply { postRotate(normalizedRot.toFloat()) }
        val rotated = Bitmap.createBitmap(warped, 0, 0, warped.width, warped.height, rotMatrix, true)
        if (rotated !== warped) warped.recycle()
        return rotated
    }
}
