package com.meatproxy.quickdocuments.core.scanner.vision

import android.graphics.Bitmap
import com.meatproxy.quickdocuments.core.model.NormalizedPoint
import com.meatproxy.quickdocuments.core.model.QuadCorners
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class QuadDetector(
    private val neuralDetector: NeuralDocumentDetector? = null
) {
    constructor(context: android.content.Context) : this(NeuralDocumentDetector.fromContext(context))

    private data class Pt(val x: Float, val y: Float)

    private data class HoughLine(
        val thetaDeg: Int,
        val cosT: Float,
        val sinT: Float,
        val rho: Float,
        val votes: Float
    )

    fun detectFromBitmap(bitmap: Bitmap): QuadCorners? {
        // Primary path (industry standard): On-device neural corner heatmap detection (DocAligner LCNet-100)
        neuralDetector?.detectFromBitmap(bitmap)?.let { return it }

        // Fallback path: Classical dual-path Hough + Otsu region contour detector
        val maxDim = 240
        val scale = min(1f, maxDim.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1))
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(32)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(32)
        val scaled = if (w == bitmap.width && h == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        val luma = ByteArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = ((77 * r + 150 * g + 29 * b) shr 8).toByte()
        }
        return detectFromLuma(luma, w, h)
    }

    /**
     * Full-color live CameraX YUV_420_888 detection: runs the on-device neural model directly on
     * upright downsampled BGR pixels, with automatic fallback to classical Y-plane detection.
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
        rotationDegrees: Int = 0
    ): QuadCorners? {
        if (neuralDetector != null && neuralDetector.isAvailable()) {
            return neuralDetector.detectFromYuv420(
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
                rotationDegrees = rotationDegrees
            )
        }

        return detectFromLuma(
            luma = yBytes,
            width = width,
            height = height,
            rowStride = yRowStride,
            rotationDegrees = rotationDegrees
        )
    }

    /**
     * Detects a rectangular paper document from a Y-plane luma buffer.
     * Supports [rowStride] (for CameraX YUV planes) and [rotationDegrees] (0/90/180/270).
     */
    fun detectFromLuma(
        luma: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        rotationDegrees: Int = 0
    ): QuadCorners? {
        if (width < 32 || height < 32 || rowStride < width) return null
        if (luma.size < (height - 1) * rowStride + width) return null

        val maxDim = 220
        val scale = min(1f, maxDim.toFloat() / max(width, height).toFloat())
        val w = (width * scale).roundToInt().coerceAtLeast(32)
        val h = (height * scale).roundToInt().coerceAtLeast(32)

        val gray = FloatArray(w * h)
        val invScaleX = width.toFloat() / w.toFloat()
        val invScaleY = height.toFloat() / h.toFloat()
        for (y in 0 until h) {
            val sy = (y * invScaleY).toInt().coerceIn(0, height - 1)
            val srcRow = sy * rowStride
            val dstRow = y * w
            for (x in 0 until w) {
                val sx = (x * invScaleX).toInt().coerceIn(0, width - 1)
                gray[dstRow + x] = (luma[srcRow + sx].toInt() and 0xFF).toFloat()
            }
        }

        val rawQuad = detectFromDownscaledGray(gray, w, h) ?: return null
        return rotateQuad(rawQuad, rotationDegrees)
    }

    private fun detectFromDownscaledGray(gray: FloatArray, w: Int, h: Int): QuadCorners? {
        // 1. Separable 5-tap Gaussian blur [1, 4, 6, 4, 1] / 16 to suppress table grain & sensor noise
        val blurred = gaussianBlur5(gray, w, h)

        // 2. Sobel gradients + magnitude
        val gxArr = FloatArray(w * h)
        val gyArr = FloatArray(w * h)
        val magArr = FloatArray(w * h)
        var maxMag = 0f

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val gx = -blurred[row - w + x - 1] + blurred[row - w + x + 1] -
                    2f * blurred[row + x - 1] + 2f * blurred[row + x + 1] -
                    blurred[row + w + x - 1] + blurred[row + w + x + 1]
                val gy = -blurred[row - w + x - 1] - 2f * blurred[row - w + x] - blurred[row - w + x + 1] +
                    blurred[row + w + x - 1] + 2f * blurred[row + w + x] + blurred[row + w + x + 1]
                val mag = hypot(gx, gy)
                val idx = row + x
                gxArr[idx] = gx
                gyArr[idx] = gy
                magArr[idx] = mag
                if (mag > maxMag) maxMag = mag
            }
        }
        if (maxMag < 16f) return null

        // 3. Non-Maximum Suppression (1px crisp edge ridges)
        val nms = FloatArray(w * h)
        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val m = magArr[idx]
                if (m < 8f) continue
                val angle = Math.toDegrees(atan2(gyArr[idx].toDouble(), gxArr[idx].toDouble())).let {
                    if (it < 0) it + 180.0 else it
                }
                val (m1, m2) = when {
                    angle < 22.5 || angle >= 157.5 -> magArr[idx - 1] to magArr[idx + 1]
                    angle < 67.5 -> magArr[idx - w - 1] to magArr[idx + w + 1]
                    angle < 112.5 -> magArr[idx - w] to magArr[idx + w]
                    else -> magArr[idx - w + 1] to magArr[idx + w - 1]
                }
                if (m >= m1 && m >= m2) nms[idx] = m
            }
        }

        // Capped adaptive hysteresis thresholds (so clutter never suppresses paper or white-on-white edges)
        val lowThreshold = 15f
        val highThreshold = min(52f, max(26f, maxMag * 0.13f))

        val edgeMap = ByteArray(w * h)
        val stack = IntArray(w * h)
        var stackTop = 0
        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val m = nms[idx]
                if (m >= highThreshold) {
                    edgeMap[idx] = 2
                    stack[stackTop++] = idx
                } else if (m >= lowThreshold) {
                    edgeMap[idx] = 1
                }
            }
        }
        while (stackTop > 0) {
            val cur = stack[--stackTop]
            val cy = cur / w
            val cx = cur % w
            for (dy in -1..1) {
                val ny = cy + dy
                if (ny !in 2 until h - 2) continue
                val nRow = ny * w
                for (dx in -1..1) {
                    val nx = cx + dx
                    if (nx !in 2 until w - 2) continue
                    val nIdx = nRow + nx
                    if (edgeMap[nIdx] == 1.toByte()) {
                        edgeMap[nIdx] = 2
                        stack[stackTop++] = nIdx
                    }
                }
            }
        }

        val candidates = ArrayList<QuadCorners>(64)

        // PATH A: Gradient-guided Hough straight-line quads (excels on white-on-white & perspective edges)
        collectHoughCandidates(w, h, edgeMap, gxArr, gyArr, candidates)

        // PATH B: Connected bright/uniform region contour quads (excels on cluttered desks with remotes/foliage)
        collectRegionContourCandidates(w, h, blurred, candidates)

        var bestQuad: QuadCorners? = null
        var bestScore = 0.30f

        for (quad in candidates) {
            val area = quad.area()
            if (!quad.isConvex() || area < 0.06f || area > 0.88f) continue
            if (!hasValidAngles(quad)) continue

            val score = scoreCandidateQuad(
                quad = quad,
                w = w,
                h = h,
                blurred = blurred,
                edgeMap = edgeMap,
                gxArr = gxArr,
                gyArr = gyArr
            )
            if (score > bestScore) {
                bestScore = score
                bestQuad = quad
            }
        }

        return bestQuad
    }

    private fun collectHoughCandidates(
        w: Int,
        h: Int,
        edgeMap: ByteArray,
        gxArr: FloatArray,
        gyArr: FloatArray,
        out: MutableList<QuadCorners>
    ) {
        val diag = hypot(w.toFloat(), h.toFloat())
        val rhoStep = 1.5f
        val rhoBins = ((2f * diag) / rhoStep).toInt() + 2
        val rhoOffset = diag
        val thetaBins = 180
        val acc = FloatArray(thetaBins * rhoBins)

        val cosTable = FloatArray(thetaBins) { d -> cos(Math.toRadians(d.toDouble())).toFloat() }
        val sinTable = FloatArray(thetaBins) { d -> sin(Math.toRadians(d.toDouble())).toFloat() }

        for (y in 3 until h - 3) {
            val row = y * w
            for (x in 3 until w - 3) {
                val idx = row + x
                if (edgeMap[idx] != 2.toByte()) continue
                var deg = Math.toDegrees(atan2(gyArr[idx].toDouble(), gxArr[idx].toDouble())).roundToInt()
                deg = ((deg % 180) + 180) % 180
                for (delta in -2..2) {
                    val t = (deg + delta + 180) % 180
                    val rho = x * cosTable[t] + y * sinTable[t]
                    val rIdx = ((rho + rhoOffset) / rhoStep).roundToInt().coerceIn(0, rhoBins - 1)
                    val wFactor = if (delta == 0) 1.0f else if (abs(delta) == 1) 0.7f else 0.35f
                    acc[t * rhoBins + rIdx] += wFactor
                }
            }
        }

        val rawPeaks = ArrayList<HoughLine>(96)
        val minVotes = min(w, h) * 0.12f
        for (t in 0 until thetaBins) {
            val base = t * rhoBins
            for (r in 1 until rhoBins - 1) {
                val v = acc[base + r]
                if (v < minVotes) continue
                val tPrev = ((t - 1 + thetaBins) % thetaBins) * rhoBins
                val tNext = ((t + 1) % thetaBins) * rhoBins
                if (v >= acc[base + r - 1] && v >= acc[base + r + 1] &&
                    v >= acc[tPrev + r] && v >= acc[tNext + r]
                ) {
                    rawPeaks.add(
                        HoughLine(
                            thetaDeg = t,
                            cosT = cosTable[t],
                            sinT = sinTable[t],
                            rho = r * rhoStep - rhoOffset,
                            votes = v
                        )
                    )
                }
            }
        }

        rawPeaks.sortByDescending { it.votes }
        val lines = ArrayList<HoughLine>(28)
        val minRhoSep = min(w, h) * 0.05f
        for (cand in rawPeaks) {
            if (lines.size >= 28) break
            val tooClose = lines.any { existing ->
                if (angularDiffDeg(cand.thetaDeg, existing.thetaDeg) <= 9) {
                    val flipped = abs(cand.thetaDeg - existing.thetaDeg) > 90
                    val effRho = if (flipped) -cand.rho else cand.rho
                    abs(effRho - existing.rho) < minRhoSep
                } else {
                    false
                }
            }
            if (!tooClose) lines.add(cand)
        }
        if (lines.size < 4) return

        val parallelPairs = ArrayList<Pair<HoughLine, HoughLine>>(64)
        val minSideGap = min(w, h) * 0.14f
        for (i in 0 until lines.size) {
            for (j in i + 1 until lines.size) {
                val l1 = lines[i]
                val l2 = lines[j]
                if (angularDiffDeg(l1.thetaDeg, l2.thetaDeg) <= 22) {
                    val flipped = abs(l1.thetaDeg - l2.thetaDeg) > 90
                    val sep = abs(l1.rho - (if (flipped) -l2.rho else l2.rho))
                    if (sep >= minSideGap) parallelPairs.add(l1 to l2)
                }
            }
        }

        val marginX = w * 0.04f
        val marginY = h * 0.04f
        for (i in 0 until parallelPairs.size) {
            val (a1, a2) = parallelPairs[i]
            for (j in i + 1 until parallelPairs.size) {
                val (b1, b2) = parallelPairs[j]
                if (angularDiffDeg(a1.thetaDeg, b1.thetaDeg) !in 62..118) continue

                val p1 = intersect(a1, b1) ?: continue
                val p2 = intersect(a1, b2) ?: continue
                val p3 = intersect(a2, b2) ?: continue
                val p4 = intersect(a2, b1) ?: continue

                val pts = listOf(p1, p2, p3, p4)
                if (pts.any { it.x < -marginX || it.x > w + marginX || it.y < -marginY || it.y > h + marginY }) {
                    continue
                }
                val ordered = orderCorners(pts)
                out.add(
                    QuadCorners(
                        topLeft = NormalizedPoint(ordered[0].x / w, ordered[0].y / h).clamped(),
                        topRight = NormalizedPoint(ordered[1].x / w, ordered[1].y / h).clamped(),
                        bottomRight = NormalizedPoint(ordered[2].x / w, ordered[2].y / h).clamped(),
                        bottomLeft = NormalizedPoint(ordered[3].x / w, ordered[3].y / h).clamped()
                    )
                )
            }
        }
    }

    /**
     * Finds bright/paper-like connected components at multiple Otsu-relative thresholds
     * and fits a 4-corner quadrilateral to each valid interior blob's convex hull.
     */
    private fun collectRegionContourCandidates(
        w: Int,
        h: Int,
        blurred: FloatArray,
        out: MutableList<QuadCorners>
    ) {
        val hist = IntArray(256)
        for (v in blurred) hist[v.toInt().coerceIn(0, 255)]++
        val otsu = computeOtsuThreshold(hist, blurred.size)

        // Try 3 thresholds around Otsu to handle warm wood desks, shadows, and bright rooms
        val thresholds = floatArrayOf(
            otsu.toFloat(),
            (otsu + 20).coerceAtMost(230).toFloat(),
            (otsu - 18).coerceAtLeast(60).toFloat()
        )
        val totalPixels = w * h
        val minAreaPx = (totalPixels * 0.06f).toInt()
        val maxAreaPx = (totalPixels * 0.85f).toInt()

        val visited = IntArray(totalPixels)
        val bfsQueue = IntArray(totalPixels)
        var visitToken = 0

        for (thresh in thresholds) {
            visitToken++
            for (y in 2 until h - 2 step 2) {
                val row = y * w
                for (x in 2 until w - 2 step 2) {
                    val startIdx = row + x
                    if (visited[startIdx] == visitToken || blurred[startIdx] < thresh) continue

                    // BFS connected component
                    var qHead = 0
                    var qTail = 0
                    bfsQueue[qTail++] = startIdx
                    visited[startIdx] = visitToken

                    var count = 0
                    var touchesLeft = false
                    var touchesRight = false
                    var touchesTop = false
                    var touchesBottom = false
                    val boundaryPts = ArrayList<Pt>(256)

                    while (qHead < qTail) {
                        val cur = bfsQueue[qHead++]
                        val cx = cur % w
                        val cy = cur / w
                        count++

                        if (cx <= 1) touchesLeft = true
                        if (cx >= w - 2) touchesRight = true
                        if (cy <= 1) touchesTop = true
                        if (cy >= h - 2) touchesBottom = true

                        var isBoundary = false
                        // 4-connected neighbors
                        if (cx > 0) {
                            val n = cur - 1
                            if (blurred[n] >= thresh) {
                                if (visited[n] != visitToken) {
                                    visited[n] = visitToken
                                    bfsQueue[qTail++] = n
                                }
                            } else isBoundary = true
                        }
                        if (cx < w - 1) {
                            val n = cur + 1
                            if (blurred[n] >= thresh) {
                                if (visited[n] != visitToken) {
                                    visited[n] = visitToken
                                    bfsQueue[qTail++] = n
                                }
                            } else isBoundary = true
                        }
                        if (cy > 0) {
                            val n = cur - w
                            if (blurred[n] >= thresh) {
                                if (visited[n] != visitToken) {
                                    visited[n] = visitToken
                                    bfsQueue[qTail++] = n
                                }
                            } else isBoundary = true
                        }
                        if (cy < h - 1) {
                            val n = cur + w
                            if (blurred[n] >= thresh) {
                                if (visited[n] != visitToken) {
                                    visited[n] = visitToken
                                    bfsQueue[qTail++] = n
                                }
                            } else isBoundary = true
                        }

                        if (isBoundary) {
                            boundaryPts.add(Pt(cx.toFloat(), cy.toFloat()))
                        }
                    }

                    val borderTouches = (if (touchesLeft) 1 else 0) + (if (touchesRight) 1 else 0) +
                        (if (touchesTop) 1 else 0) + (if (touchesBottom) 1 else 0)
                    if (count in minAreaPx..maxAreaPx && borderTouches <= 2 && boundaryPts.size >= 24) {
                        val hull = convexHull(boundaryPts)
                        val quadPts = findBestQuadFromHull(hull)
                        if (quadPts != null) {
                            // Verify component fills most of its fitted quad (rejects L-shapes/curved bowls)
                            val ordered = orderCorners(quadPts)
                            val quadAreaPx = quadArea(ordered[0], ordered[1], ordered[2], ordered[3])
                            val solidity = if (quadAreaPx > 1f) count.toFloat() / quadAreaPx else 0f
                            if (solidity >= 0.72f) {
                                out.add(
                                    QuadCorners(
                                        topLeft = NormalizedPoint(ordered[0].x / w, ordered[0].y / h).clamped(),
                                        topRight = NormalizedPoint(ordered[1].x / w, ordered[1].y / h).clamped(),
                                        bottomRight = NormalizedPoint(ordered[2].x / w, ordered[2].y / h).clamped(),
                                        bottomLeft = NormalizedPoint(ordered[3].x / w, ordered[3].y / h).clamped()
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Evaluates how well a candidate quadrilateral matches a real sheet of paper:
     * - Primary (60%): Directional edge alignment along ALL 4 sides (works on white-on-white!).
     * - Secondary (22%): Gentle border contrast & brightness consistency.
     * - Tertiary (13%): Interior brightness uniformity (paper interior vs cluttered desk).
     * - Geometry prior (5%): Penalizes quads hugging the outer frame edges.
     */
    private fun scoreCandidateQuad(
        quad: QuadCorners,
        w: Int,
        h: Int,
        blurred: FloatArray,
        edgeMap: ByteArray,
        gxArr: FloatArray,
        gyArr: FloatArray
    ): Float {
        val pts = quad.asList().map { Pt(it.x * w, it.y * h) }
        val cx = (pts[0].x + pts[1].x + pts[2].x + pts[3].x) * 0.25f
        val cy = (pts[0].y + pts[1].y + pts[2].y + pts[3].y) * 0.25f

        val sideSupports = FloatArray(4)
        var contrastVotes = 0f
        var contrastSamples = 0
        var borderHugCount = 0

        for (s in 0 until 4) {
            val a = pts[s]
            val b = pts[(s + 1) % 4]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < min(w, h) * 0.14f) return 0f

            var nx = -dy / len
            var ny = dx / len
            val midX = (a.x + b.x) * 0.5f
            val midY = (a.y + b.y) * 0.5f
            if (nx * (cx - midX) + ny * (cy - midY) < 0f) {
                nx = -nx
                ny = -ny
            }

            if ((a.x < w * 0.025f && b.x < w * 0.025f) ||
                (a.x > w * 0.975f && b.x > w * 0.975f) ||
                (a.y < h * 0.025f && b.y < h * 0.025f) ||
                (a.y > h * 0.975f && b.y > h * 0.975f)
            ) {
                borderHugCount++
            }

            val samples = 24
            var hits = 0f
            for (k in 1 until samples) {
                val t = k.toFloat() / samples.toFloat()
                val px = a.x + dx * t
                val py = a.y + dy * t

                var bestAlign = 0f
                for (off in -2..2) {
                    val sx = (px + nx * off).roundToInt()
                    val sy = (py + ny * off).roundToInt()
                    if (sx !in 2 until w - 2 || sy !in 2 until h - 2) continue
                    val idx = sy * w + sx
                    if (edgeMap[idx] == 2.toByte()) {
                        val gx = gxArr[idx]
                        val gy = gyArr[idx]
                        val gm = hypot(gx, gy)
                        if (gm > 1f) {
                            val cosAlign = abs((gx * nx + gy * ny) / gm)
                            if (cosAlign > 0.86f && cosAlign > bestAlign) {
                                bestAlign = cosAlign
                            }
                        }
                    }
                }
                if (bestAlign > 0f) hits += bestAlign

                val inX = (px + nx * 4f).roundToInt().coerceIn(0, w - 1)
                val inY = (py + ny * 4f).roundToInt().coerceIn(0, h - 1)
                val outX = (px - nx * 4f).roundToInt().coerceIn(0, w - 1)
                val outY = (py - ny * 4f).roundToInt().coerceIn(0, h - 1)
                val diff = blurred[inY * w + inX] - blurred[outY * w + outX]
                contrastVotes += min(1f, abs(diff) / 40f) * (if (diff >= -5f) 1f else 0.45f)
                contrastSamples++
            }
            sideSupports[s] = hits / (samples - 1).toFloat()
        }

        val minSide = sideSupports.minOrNull() ?: 0f
        val meanSide = sideSupports.average().toFloat()
        if (minSide < 0.22f || meanSide < 0.40f) return 0f
        val edgeScore = 0.55f * minSide + 0.45f * meanSide

        val contrastScore = if (contrastSamples > 0) (contrastVotes / contrastSamples) else 0f

        // Interior uniformity: sample 5x5 bilinear points inside the quad
        val interiorVals = FloatArray(25)
        var nInt = 0
        for (iy in 1..5) {
            val v = iy / 6f
            for (ix in 1..5) {
                val u = ix / 6f
                val topX = pts[0].x + (pts[1].x - pts[0].x) * u
                val topY = pts[0].y + (pts[1].y - pts[0].y) * u
                val botX = pts[3].x + (pts[2].x - pts[3].x) * u
                val botY = pts[3].y + (pts[2].y - pts[3].y) * u
                val sx = (topX + (botX - topX) * v).roundToInt().coerceIn(0, w - 1)
                val sy = (topY + (botY - topY) * v).roundToInt().coerceIn(0, h - 1)
                interiorVals[nInt++] = blurred[sy * w + sx]
            }
        }
        val meanInt = interiorVals.average().toFloat()
        var varSum = 0f
        for (v in interiorVals) {
            val d = v - meanInt
            varSum += d * d
        }
        val stdDev = sqrt(varSum / 25f)
        val uniformityScore = (1f - (stdDev / 75f)).coerceIn(0f, 1f)

        val centerDist = hypot((cx / w) - 0.5f, (cy / h) - 0.5f)
        val centerScore = (1f - centerDist * 1.2f).coerceIn(0f, 1f)
        val borderPenalty = borderHugCount * 0.09f

        return (0.60f * edgeScore + 0.22f * contrastScore + 0.13f * uniformityScore + 0.05f * centerScore) - borderPenalty
    }

    private fun computeOtsuThreshold(hist: IntArray, total: Int): Int {
        var sum = 0.0
        for (t in 0..255) sum += t * hist[t]
        var sumB = 0.0
        var wB = 0
        var maxVar = -1.0
        var bestT = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * hist[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val diff = mB - mF
            val between = wB.toDouble() * wF.toDouble() * diff * diff
            if (between > maxVar) {
                maxVar = between
                bestT = t
            }
        }
        return bestT
    }

    private fun convexHull(points: List<Pt>): List<Pt> {
        val sorted = points.sortedWith(compareBy<Pt> { it.x }.thenBy { it.y })
        val lower = ArrayList<Pt>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0f) {
                lower.removeAt(lower.lastIndex)
            }
            lower.add(p)
        }
        val upper = ArrayList<Pt>()
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0f) {
                upper.removeAt(upper.lastIndex)
            }
            upper.add(p)
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        lower.addAll(upper)
        return lower
    }

    private fun findBestQuadFromHull(hull: List<Pt>): List<Pt>? {
        val pts = hull.toMutableList()
        while (pts.size > 14) {
            var minArea = Float.MAX_VALUE
            var removeIdx = -1
            for (i in pts.indices) {
                val prev = pts[(i - 1 + pts.size) % pts.size]
                val curr = pts[i]
                val next = pts[(i + 1) % pts.size]
                val triArea = abs(cross(prev, curr, next)) * 0.5f
                if (triArea < minArea) {
                    minArea = triArea
                    removeIdx = i
                }
            }
            if (removeIdx >= 0) pts.removeAt(removeIdx) else break
        }
        if (pts.size < 4) return null
        if (pts.size == 4) return pts

        val n = pts.size
        var bestArea = 0f
        var bestQuad: List<Pt>? = null
        for (a in 0 until n - 3) {
            for (b in a + 1 until n - 2) {
                for (c in b + 1 until n - 1) {
                    for (d in c + 1 until n) {
                        val area = quadArea(pts[a], pts[b], pts[c], pts[d])
                        if (area > bestArea) {
                            bestArea = area
                            bestQuad = listOf(pts[a], pts[b], pts[c], pts[d])
                        }
                    }
                }
            }
        }
        return bestQuad
    }

    private fun gaussianBlur5(src: FloatArray, w: Int, h: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val dst = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = (x - 2).coerceAtLeast(0)
                val x1 = (x - 1).coerceAtLeast(0)
                val x3 = (x + 1).coerceAtMost(w - 1)
                val x4 = (x + 2).coerceAtMost(w - 1)
                tmp[row + x] = (src[row + x0] + 4f * src[row + x1] + 6f * src[row + x] +
                    4f * src[row + x3] + src[row + x4]) * 0.0625f
            }
        }
        for (y in 0 until h) {
            val y0 = (y - 2).coerceAtLeast(0) * w
            val y1 = (y - 1).coerceAtLeast(0) * w
            val y2 = y * w
            val y3 = (y + 1).coerceAtMost(h - 1) * w
            val y4 = (y + 2).coerceAtMost(h - 1) * w
            for (x in 0 until w) {
                dst[y2 + x] = (tmp[y0 + x] + 4f * tmp[y1 + x] + 6f * tmp[y2 + x] +
                    4f * tmp[y3 + x] + tmp[y4 + x]) * 0.0625f
            }
        }
        return dst
    }

    private fun angularDiffDeg(a: Int, b: Int): Int {
        val diff = abs(a - b) % 180
        return min(diff, 180 - diff)
    }

    private fun intersect(l1: HoughLine, l2: HoughLine): Pt? {
        val det = l1.cosT * l2.sinT - l2.cosT * l1.sinT
        if (abs(det) < 0.25f) return null
        val x = (l2.sinT * l1.rho - l1.sinT * l2.rho) / det
        val y = (-l2.cosT * l1.rho + l1.cosT * l2.rho) / det
        return Pt(x, y)
    }

    private fun orderCorners(pts: List<Pt>): List<Pt> {
        val cx = pts.map { it.x }.average().toFloat()
        val cy = pts.map { it.y }.average().toFloat()
        val ccw = pts.sortedBy { atan2((it.y - cy).toDouble(), (it.x - cx).toDouble()) }
        val tlIndex = ccw.indices.minByOrNull { ccw[it].x + ccw[it].y } ?: 0
        return List(4) { i -> ccw[(tlIndex + i) % 4] }
    }

    private fun hasValidAngles(quad: QuadCorners): Boolean {
        val pts = quad.asList()
        for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val curr = pts[i]
            val next = pts[(i + 1) % 4]
            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val len1 = hypot(v1x.toDouble(), v1y.toDouble())
            val len2 = hypot(v2x.toDouble(), v2y.toDouble())
            if (len1 < 0.08 || len2 < 0.08) return false
            val cosAngle = ((v1x * v2x + v1y * v2y) / (len1 * len2)).coerceIn(-1.0, 1.0)
            val angleDeg = Math.toDegrees(acos(cosAngle))
            if (angleDeg < 50.0 || angleDeg > 130.0) return false
        }
        return true
    }

    private fun cross(o: Pt, a: Pt, b: Pt): Float =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun quadArea(a: Pt, b: Pt, c: Pt, d: Pt): Float =
        (abs(cross(a, b, c)) + abs(cross(a, c, d))) * 0.5f

    private fun rotateQuad(quad: QuadCorners, rotationDegrees: Int): QuadCorners {
        val rot = ((rotationDegrees % 360) + 360) % 360
        if (rot == 0) return quad
        fun rotPt(p: NormalizedPoint): NormalizedPoint = when (rot) {
            90 -> NormalizedPoint(1f - p.y, p.x).clamped()
            180 -> NormalizedPoint(1f - p.x, 1f - p.y).clamped()
            270 -> NormalizedPoint(p.y, 1f - p.x).clamped()
            else -> p
        }
        val rotatedPts = quad.asList().map { Pt(rotPt(it).x, rotPt(it).y) }
        val ordered = orderCorners(rotatedPts)
        return QuadCorners(
            topLeft = NormalizedPoint(ordered[0].x, ordered[0].y).clamped(),
            topRight = NormalizedPoint(ordered[1].x, ordered[1].y).clamped(),
            bottomRight = NormalizedPoint(ordered[2].x, ordered[2].y).clamped(),
            bottomLeft = NormalizedPoint(ordered[3].x, ordered[3].y).clamped()
        )
    }
}

class QuadSmoother(
    private val alpha: Float = 0.35f,
    private val stabilityThreshold: Float = 0.025f
) {
    private var current: QuadCorners? = null
    private var missedFrames: Int = 0
    var stableFrameCount: Int = 0
        private set

    fun update(detected: QuadCorners?): QuadCorners? {
        if (detected == null) {
            stableFrameCount = 0
            missedFrames++
            if (missedFrames >= 6) {
                current = null
            }
            return current
        }
        missedFrames = 0
        val prev = current
        if (prev == null) {
            current = detected
            stableFrameCount = 1
            return detected
        }

        val maxDelta = maxOf(
            dist(prev.topLeft, detected.topLeft),
            dist(prev.topRight, detected.topRight),
            dist(prev.bottomRight, detected.bottomRight),
            dist(prev.bottomLeft, detected.bottomLeft)
        )

        // Adaptive One-Euro-style velocity smoothing: strong damping when still, fast tracking when moving
        val effectiveAlpha = when {
            maxDelta < 0.012f -> (alpha * 0.60f).coerceIn(0.15f, 0.35f)
            maxDelta < 0.045f -> alpha
            else -> (alpha + (maxDelta - 0.045f) * 2.2f).coerceIn(alpha, 0.72f)
        }

        val smoothed = if (maxDelta > 0.25f) {
            detected
        } else {
            QuadCorners(
                topLeft = lerp(prev.topLeft, detected.topLeft, effectiveAlpha),
                topRight = lerp(prev.topRight, detected.topRight, effectiveAlpha),
                bottomRight = lerp(prev.bottomRight, detected.bottomRight, effectiveAlpha),
                bottomLeft = lerp(prev.bottomLeft, detected.bottomLeft, effectiveAlpha)
            )
        }
        current = smoothed
        stableFrameCount = if (maxDelta <= stabilityThreshold) stableFrameCount + 1 else 0
        return smoothed
    }

    fun reset() {
        current = null
        missedFrames = 0
        stableFrameCount = 0
    }

    private fun lerp(a: NormalizedPoint, b: NormalizedPoint, t: Float) =
        NormalizedPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t).clamped()

    private fun dist(a: NormalizedPoint, b: NormalizedPoint): Float =
        hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
}
