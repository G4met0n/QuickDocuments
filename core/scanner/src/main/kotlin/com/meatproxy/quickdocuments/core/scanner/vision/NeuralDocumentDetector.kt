package com.meatproxy.quickdocuments.core.scanner.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.meatproxy.quickdocuments.core.model.NormalizedPoint
import com.meatproxy.quickdocuments.core.model.QuadCorners
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * On-device neural document corner detector powered by DocAligner (LCNet-100 + BiFPN, Apache-2.0)
 * running offline on ONNX Runtime CPU.
 *
 * Architecture mirrors modern commercial document scanners (Adobe Scan, Apple VisionKit,
 * Google ML Kit, MakeACopy):
 *   1. Resize full-color upright frame to 256x256 BGR [0..1] NCHW tensor.
 *   2. Run lightweight mobile CNN + BiFPN to predict 4 per-corner Gaussian heatmaps [1, 4, H, W].
 *   3. Extract intensity-weighted sub-pixel centroids of the dominant heatmap peak per corner,
 *      with 3-corner geometric recovery if one corner is slightly occluded.
 *   4. Validate convexity, area, and corner angles before returning normalized [0..1] QuadCorners.
 */
class NeuralDocumentDetector private constructor(
    private val modelBytesLoader: () -> ByteArray?
) : Closeable {

    companion object {
        const val ASSET_MODEL_PATH = "models/docaligner_lcnet100.onnx"
        private const val INPUT_SIZE = 256
        private const val PLANE_SIZE = INPUT_SIZE * INPUT_SIZE
        private const val CORNER_CONFIDENCE_THRESHOLD = 0.30f
        private const val STRONG_CORNER_THRESHOLD = 0.45f
        private const val WEAK_CORNER_THRESHOLD = 0.14f

        fun fromContext(context: Context): NeuralDocumentDetector {
            val appCtx = context.applicationContext
            return NeuralDocumentDetector {
                runCatching {
                    appCtx.assets.open(ASSET_MODEL_PATH).use { it.readBytes() }
                }.getOrNull()
            }
        }

        fun fromModelFile(file: File): NeuralDocumentDetector {
            return NeuralDocumentDetector {
                if (file.exists() && file.canRead()) {
                    runCatching { file.readBytes() }.getOrNull()
                } else {
                    null
                }
            }
        }
    }

    data class DetectionResult(
        val corners: QuadCorners,
        val meanConfidence: Float,
        val minConfidence: Float
    )

    private val lock = Any()
    @Volatile
    private var initialized = false
    @Volatile
    private var unavailable = false
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputName: String = "img"
    private var outputName: String = "heatmap"

    // Pre-allocated input tensor backing array (reused under lock to avoid GC churn at 20+ FPS)
    private val inputBuffer = FloatArray(3 * PLANE_SIZE)

    private fun ensureSessionLocked(): OrtSession? {
        if (unavailable) return null
        if (initialized) return session
        initialized = true
        return try {
            val bytes = modelBytesLoader() ?: run {
                unavailable = true
                return null
            }
            val ortEnv = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val ortSession = ortEnv.createSession(bytes, opts)
            opts.close()
            env = ortEnv
            session = ortSession
            inputName = ortSession.inputNames.firstOrNull() ?: "img"
            outputName = ortSession.outputNames.firstOrNull() ?: "heatmap"
            ortSession
        } catch (_: Throwable) {
            unavailable = true
            null
        }
    }

    fun isAvailable(): Boolean = synchronized(lock) {
        ensureSessionLocked() != null
    }

    fun detectFromBitmap(bitmap: Bitmap, allowMultiView: Boolean = true): QuadCorners? =
        detectDetailedFromBitmap(bitmap, allowMultiView)?.corners

    fun detectDetailedFromBitmap(
        bitmap: Bitmap,
        allowMultiView: Boolean = true
    ): DetectionResult? = synchronized(lock) {
        val ortSession = ensureSessionLocked() ?: return null
        val ortEnv = env ?: return null
        if (bitmap.width < 16 || bitmap.height < 16) return null

        // Downscale once if very large so pixel extraction is fast and memory-light
        val maxWorkDim = 640
        val scale = min(1f, maxWorkDim.toFloat() / max(bitmap.width, bitmap.height).toFloat())
        val sw = (bitmap.width * scale).toInt().coerceAtLeast(32)
        val sh = (bitmap.height * scale).toInt().coerceAtLeast(32)
        val workBmp = if (sw == bitmap.width && sh == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        }
        val srcPixels = IntArray(sw * sh)
        try {
            workBmp.getPixels(srcPixels, 0, sw, 0, 0, sw, sh)
        } finally {
            if (workBmp !== bitmap) workBmp.recycle()
        }

        // Pass 1: Direct full-frame 256x256 BGR [0..1] (DocAligner primary contract)
        val fullRes = runPixelRegionLocked(
            ortEnv = ortEnv,
            ortSession = ortSession,
            srcPixels = srcPixels,
            srcW = sw,
            srcH = sh,
            cropX = 0,
            cropY = 0,
            cropW = sw,
            cropH = sh,
            padToSquare = false,
            rotate90Cw = false
        )
        if (fullRes != null && fullRes.minConfidence >= STRONG_CORNER_THRESHOLD) {
            return fullRes
        }
        if (!allowMultiView) return fullRes

        var best = fullRes

        // Pass 2: DocAligner official square center-crop (excels on tall 16:9 / 20:9 frames with clutter)
        if (sw != sh) {
            val side = min(sw, sh)
            val cx = (sw - side) / 2
            val cy = (sh - side) / 2
            val centerRes = runPixelRegionLocked(
                ortEnv = ortEnv,
                ortSession = ortSession,
                srcPixels = srcPixels,
                srcW = sw,
                srcH = sh,
                cropX = cx,
                cropY = cy,
                cropW = side,
                cropH = side,
                padToSquare = false,
                rotate90Cw = false
            )
            best = pickBetter(best, centerRes)
            if (best != null && best.minConfidence >= STRONG_CORNER_THRESHOLD) return best

            // Pass 3: Aspect-preserving black-padded letterbox (preserves aspect ratio without cropping edges)
            val letterboxRes = runPixelRegionLocked(
                ortEnv = ortEnv,
                ortSession = ortSession,
                srcPixels = srcPixels,
                srcW = sw,
                srcH = sh,
                cropX = 0,
                cropY = 0,
                cropW = sw,
                cropH = sh,
                padToSquare = true,
                rotate90Cw = false
            )
            best = pickBetter(best, letterboxRes)
            if (best != null && best.minConfidence >= STRONG_CORNER_THRESHOLD) return best
        }

        // Pass 4: Test-time 90-degree CW rotation (handles landscape documents photographed in portrait)
        val rot90Res = runPixelRegionLocked(
            ortEnv = ortEnv,
            ortSession = ortSession,
            srcPixels = srcPixels,
            srcW = sw,
            srcH = sh,
            cropX = 0,
            cropY = 0,
            cropW = sw,
            cropH = sh,
            padToSquare = false,
            rotate90Cw = true
        )
        best = pickBetter(best, rot90Res)
        if (best != null && best.minConfidence >= STRONG_CORNER_THRESHOLD) return best

        // Pass 5: Square center-crop + 90-degree CW rotation (landscape document amid tall frame clutter)
        if (sw != sh) {
            val side = min(sw, sh)
            val cx = (sw - side) / 2
            val cy = (sh - side) / 2
            val centerRotRes = runPixelRegionLocked(
                ortEnv = ortEnv,
                ortSession = ortSession,
                srcPixels = srcPixels,
                srcW = sw,
                srcH = sh,
                cropX = cx,
                cropY = cy,
                cropW = side,
                cropH = side,
                padToSquare = false,
                rotate90Cw = true
            )
            best = pickBetter(best, centerRotRes)
        }

        best
    }

    private fun pickBetter(a: DetectionResult?, b: DetectionResult?): DetectionResult? {
        if (a == null) return b
        if (b == null) return a
        val scoreA = a.meanConfidence * 0.65f + a.minConfidence * 0.35f
        val scoreB = b.meanConfidence * 0.65f + b.minConfidence * 0.35f
        return if (scoreB > scoreA) b else a
    }

    private fun runPixelRegionLocked(
        ortEnv: OrtEnvironment,
        ortSession: OrtSession,
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        padToSquare: Boolean,
        rotate90Cw: Boolean
    ): DetectionResult? {
        if (cropW < 16 || cropH < 16) return null

        val ow = if (rotate90Cw) cropH else cropW
        val oh = if (rotate90Cw) cropW else cropH
        val padLeft: Int
        val padTop: Int
        val drawnW: Int
        val drawnH: Int

        if (padToSquare && ow != oh) {
            val maxSide = max(ow, oh).toFloat()
            drawnW = ((ow / maxSide) * INPUT_SIZE).toInt().coerceIn(1, INPUT_SIZE)
            drawnH = ((oh / maxSide) * INPUT_SIZE).toInt().coerceIn(1, INPUT_SIZE)
            padLeft = (INPUT_SIZE - drawnW) / 2
            padTop = (INPUT_SIZE - drawnH) / 2
        } else {
            padLeft = 0
            padTop = 0
            drawnW = INPUT_SIZE
            drawnH = INPUT_SIZE
        }

        val inv255 = 1f / 255f
        val gOffset = PLANE_SIZE
        val rOffset = 2 * PLANE_SIZE
        val maxSrcX = srcW - 1
        val maxSrcY = srcH - 1

        // Pure-Kotlin bilinear resampling directly into NCHW BGR float32 [0..1]
        for (dy in 0 until INPUT_SIZE) {
            val dstRow = dy * INPUT_SIZE
            val inY = dy >= padTop && dy < padTop + drawnH
            val uy = if (inY) (dy - padTop + 0.5f) / drawnH.toFloat() else 0f
            for (dx in 0 until INPUT_SIZE) {
                val dst = dstRow + dx
                if (!inY || dx < padLeft || dx >= padLeft + drawnW) {
                    inputBuffer[dst] = 0f
                    inputBuffer[gOffset + dst] = 0f
                    inputBuffer[rOffset + dst] = 0f
                    continue
                }
                val ux = (dx - padLeft + 0.5f) / drawnW.toFloat()

                // Map from view normalized (ux, uy) back to unrotated crop normalized (rx, ry)
                val rx = if (rotate90Cw) uy else ux
                val ry = if (rotate90Cw) (1f - ux) else uy

                val fx = (cropX + rx * cropW - 0.5f).coerceIn(0f, maxSrcX.toFloat())
                val fy = (cropY + ry * cropH - 0.5f).coerceIn(0f, maxSrcY.toFloat())
                val x0 = fx.toInt()
                val y0 = fy.toInt()
                val x1 = min(x0 + 1, maxSrcX)
                val y1 = min(y0 + 1, maxSrcY)
                val tx = fx - x0
                val ty = fy - y0
                val w00 = (1f - tx) * (1f - ty)
                val w10 = tx * (1f - ty)
                val w01 = (1f - tx) * ty
                val w11 = tx * ty

                val p00 = srcPixels[y0 * srcW + x0]
                val p10 = srcPixels[y0 * srcW + x1]
                val p01 = srcPixels[y1 * srcW + x0]
                val p11 = srcPixels[y1 * srcW + x1]

                val r = (((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 +
                    ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11) * inv255
                val g = (((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 +
                    ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11) * inv255
                val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11) * inv255

                inputBuffer[dst] = b
                inputBuffer[gOffset + dst] = g
                inputBuffer[rOffset + dst] = r
            }
        }

        val raw = runInferenceLocked(ortEnv, ortSession) ?: return null

        // Map normalized coords back through letterbox -> rotation -> crop -> original [0..1]
        fun unmapPoint(p: NormalizedPoint): NormalizedPoint {
            var x = if (padToSquare && (drawnW < INPUT_SIZE || drawnH < INPUT_SIZE)) {
                ((p.x * INPUT_SIZE - padLeft) / drawnW.toFloat()).coerceIn(0f, 1f)
            } else {
                p.x
            }
            var y = if (padToSquare && (drawnW < INPUT_SIZE || drawnH < INPUT_SIZE)) {
                ((p.y * INPUT_SIZE - padTop) / drawnH.toFloat()).coerceIn(0f, 1f)
            } else {
                p.y
            }
            if (rotate90Cw) {
                val origX = y
                val origY = 1f - x
                x = origX
                y = origY
            }
            val fullX = ((cropX + x * cropW) / srcW.toFloat()).coerceIn(0f, 1f)
            val fullY = ((cropY + y * cropH) / srcH.toFloat()).coerceIn(0f, 1f)
            return NormalizedPoint(fullX, fullY)
        }

        val mappedPts = raw.corners.asList().map(::unmapPoint)
        val ordered = orderClockwise(mappedPts)
        val area = ordered.area()
        if (!ordered.isConvex() || area < 0.03f || area > 0.98f) return null
        if (!hasReasonableAngles(ordered)) return null

        return DetectionResult(ordered, raw.meanConfidence, raw.minConfidence)
    }

    /**
     * Zero-Bitmap live camera inference directly from CameraX YUV_420_888 planes.
     * Samples upright 256x256 BGR pixels according to [rotationDegrees] so the returned
     * [QuadCorners] are already in upright PreviewView normalized [0..1] coordinates.
     * Falls back automatically to square center-crop if full-frame inference misses (e.g.,
     * landscape paper or small page inside a tall portrait camera preview).
     */
    fun detectFromYuv420(
        yBytes: ByteArray,
        yRowStride: Int,
        uBytes: ByteArray,
        uRowStride: Int,
        uPixelStride: Int,
        vBytes: ByteArray,
        vRowStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): QuadCorners? = synchronized(lock) {
        if (width < 16 || height < 16) return null
        val ortSession = ensureSessionLocked() ?: return null
        val ortEnv = env ?: return null

        val rot = ((rotationDegrees % 360) + 360) % 360
        val uprightW = if (rot == 90 || rot == 270) height else width
        val uprightH = if (rot == 90 || rot == 270) width else height

        // Pass 1 (fast): Full upright frame
        val fullRes = runYuvRegionLocked(
            ortEnv = ortEnv,
            ortSession = ortSession,
            yBytes = yBytes,
            yRowStride = yRowStride,
            uBytes = uBytes,
            uRowStride = uRowStride,
            uPixelStride = uPixelStride,
            vBytes = vBytes,
            vRowStride = vRowStride,
            vPixelStride = vPixelStride,
            width = width,
            height = height,
            uprightW = uprightW,
            uprightH = uprightH,
            rot = rot,
            cropU0 = 0f,
            cropV0 = 0f,
            cropUSpan = 1f,
            cropVSpan = 1f,
            padToSquare = false
        )
        if (fullRes != null) return fullRes.corners

        // Pass 2 (on miss): DocAligner square center-crop directly on YUV planes (zero Bitmap)
        if (uprightW != uprightH) {
            val side = min(uprightW, uprightH).toFloat()
            val uSpan = side / uprightW.toFloat()
            val vSpan = side / uprightH.toFloat()
            val u0 = (1f - uSpan) * 0.5f
            val v0 = (1f - vSpan) * 0.5f
            val centerRes = runYuvRegionLocked(
                ortEnv = ortEnv,
                ortSession = ortSession,
                yBytes = yBytes,
                yRowStride = yRowStride,
                uBytes = uBytes,
                uRowStride = uRowStride,
                uPixelStride = uPixelStride,
                vBytes = vBytes,
                vRowStride = vRowStride,
                vPixelStride = vPixelStride,
                width = width,
                height = height,
                uprightW = uprightW,
                uprightH = uprightH,
                rot = rot,
                cropU0 = u0,
                cropV0 = v0,
                cropUSpan = uSpan,
                cropVSpan = vSpan,
                padToSquare = false
            )
            if (centerRes != null) return centerRes.corners

            // Pass 3 (on miss): Aspect-preserving black-padded letterbox (catches wide landscape sheets in portrait preview)
            val letterboxRes = runYuvRegionLocked(
                ortEnv = ortEnv,
                ortSession = ortSession,
                yBytes = yBytes,
                yRowStride = yRowStride,
                uBytes = uBytes,
                uRowStride = uRowStride,
                uPixelStride = uPixelStride,
                vBytes = vBytes,
                vRowStride = vRowStride,
                vPixelStride = vPixelStride,
                width = width,
                height = height,
                uprightW = uprightW,
                uprightH = uprightH,
                rot = rot,
                cropU0 = 0f,
                cropV0 = 0f,
                cropUSpan = 1f,
                cropVSpan = 1f,
                padToSquare = true
            )
            if (letterboxRes != null) return letterboxRes.corners
        }

        null
    }

    private fun runYuvRegionLocked(
        ortEnv: OrtEnvironment,
        ortSession: OrtSession,
        yBytes: ByteArray,
        yRowStride: Int,
        uBytes: ByteArray,
        uRowStride: Int,
        uPixelStride: Int,
        vBytes: ByteArray,
        vRowStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        uprightW: Int,
        uprightH: Int,
        rot: Int,
        cropU0: Float,
        cropV0: Float,
        cropUSpan: Float,
        cropVSpan: Float,
        padToSquare: Boolean
    ): DetectionResult? {
        val padLeft: Int
        val padTop: Int
        val drawnW: Int
        val drawnH: Int
        if (padToSquare && uprightW != uprightH) {
            val maxSide = max(uprightW, uprightH).toFloat()
            drawnW = ((uprightW / maxSide) * INPUT_SIZE).toInt().coerceIn(1, INPUT_SIZE)
            drawnH = ((uprightH / maxSide) * INPUT_SIZE).toInt().coerceIn(1, INPUT_SIZE)
            padLeft = (INPUT_SIZE - drawnW) / 2
            padTop = (INPUT_SIZE - drawnH) / 2
        } else {
            padLeft = 0
            padTop = 0
            drawnW = INPUT_SIZE
            drawnH = INPUT_SIZE
        }

        val inv255 = 1f / 255f
        val gOffset = PLANE_SIZE
        val rOffset = 2 * PLANE_SIZE
        val maxX = width - 1
        val maxY = height - 1
        val maxChromaX = (width / 2 - 1).coerceAtLeast(0)
        val maxChromaY = (height / 2 - 1).coerceAtLeast(0)

        for (dy in 0 until INPUT_SIZE) {
            val dstRow = dy * INPUT_SIZE
            val inY = dy >= padTop && dy < padTop + drawnH
            val uy = if (inY) cropV0 + ((dy - padTop + 0.5f) / drawnH.toFloat()) * cropVSpan else 0f
            for (dx in 0 until INPUT_SIZE) {
                val dst = dstRow + dx
                if (!inY || dx < padLeft || dx >= padLeft + drawnW) {
                    inputBuffer[dst] = 0f
                    inputBuffer[gOffset + dst] = 0f
                    inputBuffer[rOffset + dst] = 0f
                    continue
                }
                val ux = cropU0 + ((dx - padLeft + 0.5f) / drawnW.toFloat()) * cropUSpan
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = (uy * width).toInt().coerceIn(0, maxX)
                        sy = ((1f - ux) * height).toInt().coerceIn(0, maxY)
                    }
                    180 -> {
                        sx = ((1f - ux) * width).toInt().coerceIn(0, maxX)
                        sy = ((1f - uy) * height).toInt().coerceIn(0, maxY)
                    }
                    270 -> {
                        sx = ((1f - uy) * width).toInt().coerceIn(0, maxX)
                        sy = (ux * height).toInt().coerceIn(0, maxY)
                    }
                    else -> {
                        sx = (ux * width).toInt().coerceIn(0, maxX)
                        sy = (uy * height).toInt().coerceIn(0, maxY)
                    }
                }

                val yIdx = sy * yRowStride + sx
                val yVal = if (yIdx in yBytes.indices) (yBytes[yIdx].toInt() and 0xFF).toFloat() else 0f

                val cx = (sx shr 1).coerceIn(0, maxChromaX)
                val cy = (sy shr 1).coerceIn(0, maxChromaY)
                val uIdx = cy * uRowStride + cx * uPixelStride
                val vIdx = cy * vRowStride + cx * vPixelStride
                val uVal = if (uIdx in uBytes.indices) (uBytes[uIdx].toInt() and 0xFF) - 128f else 0f
                val vVal = if (vIdx in vBytes.indices) (vBytes[vIdx].toInt() and 0xFF) - 128f else 0f

                val r = (yVal + 1.402f * vVal).coerceIn(0f, 255f) * inv255
                val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).coerceIn(0f, 255f) * inv255
                val b = (yVal + 1.772f * uVal).coerceIn(0f, 255f) * inv255

                inputBuffer[dst] = b
                inputBuffer[gOffset + dst] = g
                inputBuffer[rOffset + dst] = r
            }
        }

        val raw = runInferenceLocked(ortEnv, ortSession) ?: return null
        if (!padToSquare && cropUSpan == 1f && cropVSpan == 1f) return raw

        val mappedPts = raw.corners.asList().map { p ->
            val unpaddedX = if (padToSquare && (drawnW < INPUT_SIZE || drawnH < INPUT_SIZE)) {
                ((p.x * INPUT_SIZE - padLeft) / drawnW.toFloat()).coerceIn(0f, 1f)
            } else {
                p.x
            }
            val unpaddedY = if (padToSquare && (drawnW < INPUT_SIZE || drawnH < INPUT_SIZE)) {
                ((p.y * INPUT_SIZE - padTop) / drawnH.toFloat()).coerceIn(0f, 1f)
            } else {
                p.y
            }
            NormalizedPoint(
                (cropU0 + unpaddedX * cropUSpan).coerceIn(0f, 1f),
                (cropV0 + unpaddedY * cropVSpan).coerceIn(0f, 1f)
            )
        }
        val ordered = orderClockwise(mappedPts)
        val area = ordered.area()
        if (!ordered.isConvex() || area < 0.03f || area > 0.98f) return null
        if (!hasReasonableAngles(ordered)) return null
        return DetectionResult(ordered, raw.meanConfidence, raw.minConfidence)
    }

    private fun runInferenceLocked(
        ortEnv: OrtEnvironment,
        ortSession: OrtSession
    ): DetectionResult? {
        val shape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        val tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(inputBuffer), shape)
        return try {
            ortSession.run(mapOf(inputName to tensor)).use { result ->
                val outVal = result.get(outputName).orElse(result[0]) as? OnnxTensor ?: return null
                val outShape = outVal.info.shape
                if (outShape.size != 4 || outShape[1] < 4L) return null
                val hmH = outShape[2].toInt()
                val hmW = outShape[3].toInt()
                if (hmH < 8 || hmW < 8) return null

                val fb = outVal.floatBuffer ?: return null
                val total = 4 * hmH * hmW
                val heatmaps = FloatArray(total)
                fb.rewind()
                fb.get(heatmaps, 0, min(total, fb.remaining()))

                decodeHeatmaps(heatmaps, hmW, hmH)
            }
        } catch (_: Throwable) {
            null
        } finally {
            tensor.close()
        }
    }

    private data class CornerPeak(
        val point: NormalizedPoint,
        val confidence: Float
    )

    private fun decodeHeatmaps(heatmaps: FloatArray, hmW: Int, hmH: Int): DetectionResult? {
        val channelSize = hmW * hmH
        val peaks = arrayOfNulls<CornerPeak>(4)

        for (c in 0 until 4) {
            val offset = c * channelSize
            peaks[c] = extractWeightedPeak(heatmaps, offset, hmW, hmH)
        }

        val strongCount = peaks.count { it != null && it.confidence >= CORNER_CONFIDENCE_THRESHOLD }
        if (strongCount < 3) return null

        val points = arrayOfNulls<NormalizedPoint>(4)
        val confs = FloatArray(4)

        if (strongCount == 4) {
            for (i in 0 until 4) {
                points[i] = peaks[i]!!.point
                confs[i] = peaks[i]!!.confidence
            }
        } else {
            // 3-corner geometric recovery when one corner is slightly occluded by a finger or shadow
            val missingIdx = (0 until 4).first { peaks[it] == null || peaks[it]!!.confidence < CORNER_CONFIDENCE_THRESHOLD }
            val otherStrong = (0 until 4).filter { it != missingIdx }.all {
                (peaks[it]?.confidence ?: 0f) >= STRONG_CORNER_THRESHOLD
            }
            if (!otherStrong) return null

            for (i in 0 until 4) {
                if (i != missingIdx) {
                    points[i] = peaks[i]!!.point
                    confs[i] = peaks[i]!!.confidence
                }
            }
            val adj1 = points[(missingIdx + 1) % 4]!!
            val opp = points[(missingIdx + 2) % 4]!!
            val adj2 = points[(missingIdx + 3) % 4]!!
            val estX = adj1.x + adj2.x - opp.x
            val estY = adj1.y + adj2.y - opp.y
            if (estX !in -0.05f..1.05f || estY !in -0.05f..1.05f) return null
            val estimated = NormalizedPoint(estX.coerceIn(0f, 1f), estY.coerceIn(0f, 1f))

            val weakPeak = peaks[missingIdx]
            points[missingIdx] = if (weakPeak != null &&
                weakPeak.confidence >= WEAK_CORNER_THRESHOLD &&
                hypot((weakPeak.point.x - estimated.x).toDouble(), (weakPeak.point.y - estimated.y).toDouble()) < 0.16
            ) {
                weakPeak.point
            } else {
                estimated
            }
            confs[missingIdx] = weakPeak?.confidence ?: 0.30f
        }

        val ordered = orderClockwise(points.map { it!! })
        val area = ordered.area()
        if (!ordered.isConvex() || area < 0.03f || area > 0.98f) return null
        if (!hasReasonableAngles(ordered)) return null

        val meanConf = confs.average().toFloat()
        val minConf = confs.minOrNull() ?: 0f
        return DetectionResult(ordered, meanConf, minConf)
    }

    /**
     * Finds the dominant connected blob above threshold in a single corner heatmap
     * and returns its intensity-weighted sub-pixel centroid in normalized [0..1] coordinates.
     */
    private fun extractWeightedPeak(
        heatmaps: FloatArray,
        offset: Int,
        hmW: Int,
        hmH: Int
    ): CornerPeak? {
        val channelSize = hmW * hmH
        var maxVal = 0f
        var maxIdx = -1
        for (i in 0 until channelSize) {
            val v = heatmaps[offset + i]
            if (v > maxVal) {
                maxVal = v
                maxIdx = i
            }
        }
        if (maxIdx < 0 || maxVal < WEAK_CORNER_THRESHOLD) return null

        // Threshold around the dominant peak (matches DocAligner's 0.30 floor + adaptive half-max)
        val thresh = max(min(CORNER_CONFIDENCE_THRESHOLD, maxVal * 0.6f), maxVal * 0.50f)

        // BFS flood-fill from peak pixel to compute intensity-weighted centroid of the peak lobe
        val visited = BooleanArray(channelSize)
        val queue = IntArray(channelSize)
        var head = 0
        var tail = 0
        visited[maxIdx] = true
        queue[tail++] = maxIdx

        var sumW = 0.0
        var sumX = 0.0
        var sumY = 0.0

        while (head < tail) {
            val cur = queue[head++]
            val v = heatmaps[offset + cur].toDouble()
            val cx = cur % hmW
            val cy = cur / hmW
            // Use squared weight so the true Gaussian peak center dominates over wide tails
            val weight = v * v
            sumW += weight
            sumX += weight * (cx + 0.5)
            sumY += weight * (cy + 0.5)

            if (cx > 0) {
                val n = cur - 1
                if (!visited[n] && heatmaps[offset + n] >= thresh) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (cx + 1 < hmW) {
                val n = cur + 1
                if (!visited[n] && heatmaps[offset + n] >= thresh) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (cy > 0) {
                val n = cur - hmW
                if (!visited[n] && heatmaps[offset + n] >= thresh) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (cy + 1 < hmH) {
                val n = cur + hmW
                if (!visited[n] && heatmaps[offset + n] >= thresh) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
        }

        if (sumW <= 1e-9) return null
        val nx = (sumX / sumW / hmW.toDouble()).toFloat().coerceIn(0f, 1f)
        val ny = (sumY / sumW / hmH.toDouble()).toFloat().coerceIn(0f, 1f)
        return CornerPeak(NormalizedPoint(nx, ny), maxVal)
    }

    private fun orderClockwise(pts: List<NormalizedPoint>): QuadCorners {
        val cx = pts.map { it.x }.average().toFloat()
        val cy = pts.map { it.y }.average().toFloat()
        val sorted = pts.sortedBy { atan2((it.y - cy).toDouble(), (it.x - cx).toDouble()) }
        var tlIdx = 0
        var bestSum = Float.MAX_VALUE
        for (i in sorted.indices) {
            val s = sorted[i].x + sorted[i].y
            if (s < bestSum) {
                bestSum = s
                tlIdx = i
            }
        }
        return QuadCorners(
            topLeft = sorted[tlIdx],
            topRight = sorted[(tlIdx + 1) % 4],
            bottomRight = sorted[(tlIdx + 2) % 4],
            bottomLeft = sorted[(tlIdx + 3) % 4]
        )
    }

    private fun hasReasonableAngles(quad: QuadCorners): Boolean {
        val pts = quad.asList()
        for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val cur = pts[i]
            val next = pts[(i + 1) % 4]
            val v1x = prev.x - cur.x
            val v1y = prev.y - cur.y
            val v2x = next.x - cur.x
            val v2y = next.y - cur.y
            val len1 = hypot(v1x, v1y)
            val len2 = hypot(v2x, v2y)
            if (len1 < 0.04f || len2 < 0.04f) return false
            val cosA = ((v1x * v2x + v1y * v2y) / (len1 * len2)).coerceIn(-1f, 1f)
            val deg = Math.toDegrees(acos(cosA.toDouble()))
            if (deg < 22.0 || deg > 165.0) return false
        }
        return true
    }

    override fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            initialized = false
        }
    }
}
