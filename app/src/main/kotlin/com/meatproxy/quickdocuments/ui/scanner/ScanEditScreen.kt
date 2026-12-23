package com.meatproxy.quickdocuments.ui.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import com.meatproxy.quickdocuments.core.model.NormalizedPoint
import com.meatproxy.quickdocuments.core.model.QuadCorners
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanEditScreen(
    viewModel: ScannerViewModel,
    onAddMorePages: () -> Unit,
    onProceedToExport: () -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val activePage = state.pages.getOrNull(state.activePageIndex)

    var cropMode by remember { mutableStateOf(false) }
    var draftCorners by remember(activePage?.id, activePage?.rawImagePath, activePage?.corners) {
        mutableStateOf(activePage?.corners ?: QuadCorners.defaultInset())
    }

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(activePage?.rawImagePath, activePage?.enhancedImagePath, cropMode) {
        val path = if (cropMode) activePage?.rawImagePath else (activePage?.enhancedImagePath ?: activePage?.rawImagePath)
        previewBitmap = if (path != null) {
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }
        } else {
            null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (state.pages.isEmpty()) "Review Scan" else "Page ${state.activePageIndex + 1} of ${state.pages.size}"
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onAddMorePages) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = "Add another page")
                    }
                    if (activePage != null) {
                        IconButton(onClick = { viewModel.deletePage(state.activePageIndex) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete page")
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (activePage == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("No pages in scan session")
                    Button(onClick = onAddMorePages) { Text("Capture Page") }
                }
            }
            return@Scaffold
        }

        val isWideScreen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 680

        val previewPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Box(
                modifier = paneModifier
                    .background(Color.Black)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = previewBitmap
                if (bmp != null) {
                    if (cropMode) {
                        InteractiveCornerCropper(
                            bitmap = bmp,
                            corners = draftCorners,
                            onCornersChanged = { draftCorners = it }
                        )
                    } else {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Scanned page preview",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                if (state.isProcessingPage) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
            }
        }

        val controlsPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Surface(
                modifier = paneModifier,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = cropMode,
                            onClick = {
                                if (cropMode) {
                                    viewModel.updateActiveCorners(draftCorners)
                                    cropMode = false
                                } else {
                                    draftCorners = activePage.corners
                                    cropMode = true
                                }
                            },
                            label = { Text(if (cropMode) "Apply Crop" else "Adjust Corners", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )

                        FilterChip(
                            selected = false,
                            onClick = {
                                viewModel.rotateActivePage(
                                    deltaDegrees = 90,
                                    currentCornersOverride = if (cropMode) draftCorners else null
                                )
                            },
                            label = { Text("Rotate 90°", maxLines = 1) },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                    }

                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        EnhancementFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = activePage.filter == filter,
                                onClick = { viewModel.setActiveFilter(filter) },
                                label = { Text(filter.label, maxLines = 1) }
                            )
                        }
                    }

                    if (state.pages.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            itemsIndexed(state.pages) { idx, _ ->
                                val selected = idx == state.activePageIndex
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier.clickable { viewModel.selectPage(idx) }
                                ) {
                                    Text(
                                        text = "Page ${idx + 1}",
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (cropMode) {
                                viewModel.updateActiveCorners(draftCorners)
                                cropMode = false
                            }
                            onProceedToExport()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Next: OCR & Export")
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }
            }
        }

        if (isWideScreen) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                previewPane(Modifier.weight(1.4f).fillMaxSize())
                controlsPane(Modifier.width(340.dp).fillMaxSize())
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                previewPane(Modifier.weight(1f).fillMaxWidth())
                controlsPane(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun InteractiveCornerCropper(
    bitmap: Bitmap,
    corners: QuadCorners,
    onCornersChanged: (QuadCorners) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableIntStateOf(-1) }
    val latestCorners by androidx.compose.runtime.rememberUpdatedState(corners)
    val latestOnChange by androidx.compose.runtime.rememberUpdatedState(onCornersChanged)
    val latestBoxSize by androidx.compose.runtime.rememberUpdatedState(boxSize)
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    val imageAspect = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat())
        .coerceIn(0.25f, 4f)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(imageAspect, matchHeightConstraintsFirst = imageAspect < 1f)
                .onSizeChanged { boxSize = it }
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "Raw scan for corner cropping",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds
            )

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { start ->
                                val size = latestBoxSize
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val pts = latestCorners.asList().map { Offset(it.x * w, it.y * h) }
                                activeHandle = pts.indices.minByOrNull { idx ->
                                    hypot((pts[idx].x - start.x).toDouble(), (pts[idx].y - start.y).toDouble())
                                } ?: -1
                            },
                            onDragEnd = { activeHandle = -1 },
                            onDragCancel = { activeHandle = -1 },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val handle = activeHandle
                                if (handle !in 0..3) return@detectDragGestures
                                val size = latestBoxSize
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val dx = dragAmount.x / w
                                val dy = dragAmount.y / h
                                val cur = latestCorners
                                val updated = when (handle) {
                                    0 -> cur.copy(topLeft = NormalizedPoint(cur.topLeft.x + dx, cur.topLeft.y + dy).clamped())
                                    1 -> cur.copy(topRight = NormalizedPoint(cur.topRight.x + dx, cur.topRight.y + dy).clamped())
                                    2 -> cur.copy(bottomRight = NormalizedPoint(cur.bottomRight.x + dx, cur.bottomRight.y + dy).clamped())
                                    3 -> cur.copy(bottomLeft = NormalizedPoint(cur.bottomLeft.x + dx, cur.bottomLeft.y + dy).clamped())
                                    else -> cur
                                }
                                latestOnChange(updated)
                            }
                        )
                    }
            ) {
                val tl = Offset(corners.topLeft.x * size.width, corners.topLeft.y * size.height)
                val tr = Offset(corners.topRight.x * size.width, corners.topRight.y * size.height)
                val br = Offset(corners.bottomRight.x * size.width, corners.bottomRight.y * size.height)
                val bl = Offset(corners.bottomLeft.x * size.width, corners.bottomLeft.y * size.height)

                val path = Path().apply {
                    moveTo(tl.x, tl.y)
                    lineTo(tr.x, tr.y)
                    lineTo(br.x, br.y)
                    lineTo(bl.x, bl.y)
                    close()
                }
                drawPath(path, color = Color(0xFF38BDF8).copy(alpha = 0.2f))
                drawPath(path, color = Color(0xFF38BDF8), style = Stroke(width = 5f))

                val screenPts = listOf(tl, tr, br, bl)
                screenPts.forEachIndexed { idx, pt ->
                    val isDragging = idx == activeHandle
                    if (isDragging) {
                        // Hollow ring while dragging so the exact corner remains visible
                        drawCircle(color = Color(0xFF38BDF8).copy(alpha = 0.25f), radius = 44f, center = pt)
                        drawCircle(color = Color.White, radius = 26f, center = pt, style = Stroke(width = 4f))
                        drawCircle(color = Color(0xFF38BDF8), radius = 4f, center = pt)
                    } else {
                        drawCircle(color = Color.White, radius = 22f, center = pt)
                        drawCircle(color = Color(0xFF1D4ED8), radius = 17f, center = pt)
                    }
                }

                // Precision magnifier loupe next to the active handle while dragging
                if (activeHandle in 0..3 && size.width > 0f && size.height > 0f) {
                    val normPt = corners.asList()[activeHandle]
                    val activePt = screenPts[activeHandle]
                    val loupeRadius = 54.dp.toPx()
                    val loupeDiameter = (loupeRadius * 2f).toInt().coerceAtLeast(1)
                    val margin = 10.dp.toPx()
                    val fingerClearance = loupeRadius + 46.dp.toPx()

                    // Place loupe above the handle, flipping below if too close to the top edge
                    val preferY = if (activePt.y - fingerClearance - loupeRadius >= margin) {
                        activePt.y - fingerClearance
                    } else {
                        activePt.y + fingerClearance
                    }
                    // Shift slightly away from the horizontal side edge so it stays next to the point
                    val horizontalBias = if (normPt.x < 0.5f) 28.dp.toPx() else -28.dp.toPx()
                    val loupeCx = (activePt.x + horizontalBias)
                        .coerceIn(loupeRadius + margin, (size.width - loupeRadius - margin).coerceAtLeast(loupeRadius + margin))
                    val loupeCy = preferY
                        .coerceIn(loupeRadius + margin, (size.height - loupeRadius - margin).coerceAtLeast(loupeRadius + margin))
                    val loupeCenter = Offset(loupeCx, loupeCy)

                    val zoom = 2.6f
                    val srcW = (imageBitmap.width * (loupeDiameter / size.width) / zoom)
                        .toInt()
                        .coerceIn(24, imageBitmap.width)
                    val srcH = (imageBitmap.height * (loupeDiameter / size.height) / zoom)
                        .toInt()
                        .coerceIn(24, imageBitmap.height)
                    val bmpCenterX = normPt.x * imageBitmap.width
                    val bmpCenterY = normPt.y * imageBitmap.height
                    val srcLeft = (bmpCenterX - srcW / 2f).toInt().coerceIn(0, (imageBitmap.width - srcW).coerceAtLeast(0))
                    val srcTop = (bmpCenterY - srcH / 2f).toInt().coerceIn(0, (imageBitmap.height - srcH).coerceAtLeast(0))

                    val dstLeft = (loupeCx - loupeRadius).toInt()
                    val dstTop = (loupeCy - loupeRadius).toInt()

                    // Shadow
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.5f),
                        radius = loupeRadius + 4f,
                        center = Offset(loupeCx, loupeCy + 3f)
                    )

                    val clipCircle = Path().apply {
                        addOval(
                            androidx.compose.ui.geometry.Rect(
                                left = loupeCx - loupeRadius,
                                top = loupeCy - loupeRadius,
                                right = loupeCx + loupeRadius,
                                bottom = loupeCy + loupeRadius
                            )
                        )
                    }
                    clipPath(clipCircle) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(loupeCx - loupeRadius, loupeCy - loupeRadius),
                            size = androidx.compose.ui.geometry.Size(loupeRadius * 2f, loupeRadius * 2f)
                        )
                        drawImage(
                            image = imageBitmap,
                            srcOffset = androidx.compose.ui.unit.IntOffset(srcLeft, srcTop),
                            srcSize = IntSize(srcW, srcH),
                            dstOffset = androidx.compose.ui.unit.IntOffset(dstLeft, dstTop),
                            dstSize = IntSize(loupeDiameter, loupeDiameter)
                        )

                        // Exact pixel-accurate crosshair inside the loupe
                        val crossX = dstLeft + ((bmpCenterX - srcLeft) / srcW.toFloat()) * loupeDiameter
                        val crossY = dstTop + ((bmpCenterY - srcTop) / srcH.toFloat()) * loupeDiameter
                        val gap = 7f
                        val arm = 24f
                        // Horizontal crosshair
                        drawLine(Color.Black.copy(alpha = 0.65f), Offset(crossX - arm, crossY), Offset(crossX - gap, crossY), strokeWidth = 4f)
                        drawLine(Color.Black.copy(alpha = 0.65f), Offset(crossX + gap, crossY), Offset(crossX + arm, crossY), strokeWidth = 4f)
                        drawLine(Color(0xFF38BDF8), Offset(crossX - arm, crossY), Offset(crossX - gap, crossY), strokeWidth = 2f)
                        drawLine(Color(0xFF38BDF8), Offset(crossX + gap, crossY), Offset(crossX + arm, crossY), strokeWidth = 2f)
                        // Vertical crosshair
                        drawLine(Color.Black.copy(alpha = 0.65f), Offset(crossX, crossY - arm), Offset(crossX, crossY - gap), strokeWidth = 4f)
                        drawLine(Color.Black.copy(alpha = 0.65f), Offset(crossX, crossY + gap), Offset(crossX, crossY + arm), strokeWidth = 4f)
                        drawLine(Color(0xFF38BDF8), Offset(crossX, crossY - arm), Offset(crossX, crossY - gap), strokeWidth = 2f)
                        drawLine(Color(0xFF38BDF8), Offset(crossX, crossY + gap), Offset(crossX, crossY + arm), strokeWidth = 2f)
                    }

                    // Crisp outer bezel ring
                    drawCircle(color = Color.White, radius = loupeRadius, center = loupeCenter, style = Stroke(width = 5f))
                    drawCircle(color = Color(0xFF38BDF8), radius = loupeRadius - 2.5f, center = loupeCenter, style = Stroke(width = 2f))
                }
            }
        }
    }
}
