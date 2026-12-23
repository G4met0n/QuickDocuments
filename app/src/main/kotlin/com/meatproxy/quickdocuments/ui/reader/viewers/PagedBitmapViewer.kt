package com.meatproxy.quickdocuments.ui.reader.viewers

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.engine.parsers.CbzPageLoader
import com.meatproxy.quickdocuments.core.engine.pdf.PdfPageRenderer
import com.meatproxy.quickdocuments.core.model.NormalizedRect
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SearchMatch
import com.meatproxy.quickdocuments.ui.theme.ReaderPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class PageHighlightRect(
    val rect: NormalizedRect,
    val isActive: Boolean
)

@Composable
fun PagedPdfViewer(
    document: ParsedDocument.PagedPdf,
    palette: ReaderPalette,
    invertDarkPdf: Boolean,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controlsVisible: Boolean,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    searchMatches: List<SearchMatch> = emptyList(),
    activeMatchIndex: Int = 0,
    jumpTargetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit
) {
    val renderer = remember(document.sourcePath) { PdfPageRenderer(File(document.sourcePath)) }
    var pageCount by remember(document.sourcePath) { mutableIntStateOf(document.pageCount) }

    DisposableEffect(renderer) {
        onDispose { renderer.close() }
    }

    LaunchedEffect(renderer) {
        if (pageCount <= 0) {
            pageCount = renderer.getPageCount()
        }
    }

    // Debounce high-resolution PDF re-render when zoomed in so text stays razor sharp
    var settledZoomBucket by remember { mutableIntStateOf(1) }
    LaunchedEffect(zoom) {
        delay(220)
        settledZoomBucket = when {
            zoom >= 2.2f -> 3
            zoom >= 1.45f -> 2
            else -> 1
        }
    }

    val screenWidthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx().toInt() }
    val renderWidthPx = when (settledZoomBucket) {
        3 -> (screenWidthPx * 2.4f).toInt().coerceIn(1400, 2600)
        2 -> (screenWidthPx * 1.85f).toInt().coerceIn(1100, 2200)
        else -> (screenWidthPx * 1.35f).toInt().coerceIn(720, 1800)
    }

    val highlightsByPage = remember(searchMatches, activeMatchIndex) {
        if (searchMatches.isEmpty()) {
            emptyMap()
        } else {
            val map = HashMap<Int, MutableList<PageHighlightRect>>()
            searchMatches.forEachIndexed { idx, match ->
                val isActive = idx == activeMatchIndex
                val list = map.getOrPut(match.targetIndex) { mutableListOf() }
                for (r in match.highlightRects) {
                    list.add(PageHighlightRect(r, isActive))
                }
            }
            map
        }
    }

    PagedBitmapList(
        pageCount = pageCount,
        palette = palette,
        zoom = zoom,
        onZoomChange = onZoomChange,
        controlsVisible = controlsVisible,
        topOverlayPadding = topOverlayPadding,
        onToggleControls = onToggleControls,
        highlightsByPage = highlightsByPage,
        jumpTargetIndex = jumpTargetIndex,
        jumpNonce = jumpNonce,
        onPositionChanged = onPositionChanged,
        loadPage = { idx ->
            renderer.renderPage(idx, targetWidthPx = renderWidthPx, invertForDarkMode = invertDarkPdf)
        },
        cacheKeySalt = "${invertDarkPdf}_$settledZoomBucket"
    )
}

@Composable
fun PagedComicViewer(
    document: ParsedDocument.PagedComic,
    palette: ReaderPalette,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controlsVisible: Boolean,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    jumpTargetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit
) {
    val loader = remember(document.archivePath) { CbzPageLoader(document.archivePath) }
    DisposableEffect(loader) {
        onDispose { loader.clear() }
    }

    PagedBitmapList(
        pageCount = document.entryNames.size,
        palette = palette,
        zoom = zoom,
        onZoomChange = onZoomChange,
        controlsVisible = controlsVisible,
        topOverlayPadding = topOverlayPadding,
        onToggleControls = onToggleControls,
        highlightsByPage = emptyMap(),
        jumpTargetIndex = jumpTargetIndex,
        jumpNonce = jumpNonce,
        onPositionChanged = onPositionChanged,
        loadPage = { idx ->
            withContext(Dispatchers.IO) {
                val entry = document.entryNames.getOrNull(idx) ?: return@withContext null
                loader.loadPage(entry, maxDimensionPx = 2000)
            }
        },
        cacheKeySalt = document.archivePath
    )
}

@Composable
private fun PagedBitmapList(
    pageCount: Int,
    palette: ReaderPalette,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controlsVisible: Boolean,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    highlightsByPage: Map<Int, List<PageHighlightRect>>,
    jumpTargetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit,
    loadPage: suspend (Int) -> Bitmap?,
    cacheKeySalt: Any
) {
    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val decaySpec = rememberSplineBasedDecay<Float>()
    var flingJob by remember { mutableStateOf<Job?>(null) }

    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)

    LaunchedEffect(zoom) {
        if (zoom <= 1.01f && horizontalScroll.value != 0) {
            horizontalScroll.scrollTo(0)
        }
    }

    LaunchedEffect(jumpTargetIndex, jumpNonce) {
        if (jumpTargetIndex != null && jumpTargetIndex in 0 until pageCount) {
            listState.animateScrollToItem(jumpTargetIndex)
        }
    }

    LaunchedEffect(listState.firstVisibleItemIndex) {
        onPositionChanged(listState.firstVisibleItemIndex)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .readerTapAndDoubleTap(
                onSingleTap = onToggleControls,
                onDoubleTap = {
                    flingJob?.cancel()
                    val target = if (latestZoom > 1.25f) 1f else 2.2f
                    latestOnZoom(target)
                }
            )
            .readerFreePanAndZoom(
                allowFree2DPan = zoom > 1.01f,
                onZoomDelta = { zoomDelta ->
                    flingJob?.cancel()
                    val nextZoom = (latestZoom * zoomDelta).coerceIn(READER_MIN_ZOOM, READER_MAX_ZOOM)
                    latestOnZoom(nextZoom)
                },
                onPanDelta = { pan ->
                    flingJob?.cancel()
                    if (latestZoom > 1.01f) {
                        horizontalScroll.dispatchRawDelta(-pan.x)
                    }
                    listState.dispatchRawDelta(-pan.y)
                },
                onFling = { velocity ->
                    flingJob?.cancel()
                    flingJob = launchFree2DFling(scope, decaySpec, horizontalScroll, listState, velocity)
                }
            )
    ) {
        val viewportWidth = maxWidth
        val basePageWidth = (viewportWidth - 16.dp).coerceAtLeast(80.dp)
        val scaledPageWidth = basePageWidth * zoom
        val contentWidth = maxOf(viewportWidth, scaledPageWidth + 16.dp)

        if (pageCount <= 0) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No pages to display", color = palette.secondaryText)
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(horizontalScroll, enabled = false)
            ) {
                LazyColumn(
                    state = listState,
                    userScrollEnabled = zoom <= 1.01f,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(contentWidth)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(
                        top = topOverlayPadding + 12.dp,
                        bottom = if (controlsVisible && pageCount > 1) 96.dp else 32.dp,
                        start = 8.dp,
                        end = 8.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy((12.dp * zoom.coerceIn(0.45f, 1.4f)))
                ) {
                    items(pageCount, key = { it }) { pageIndex ->
                        PageTile(
                            pageIndex = pageIndex,
                            pageWidth = scaledPageWidth,
                            palette = palette,
                            highlights = highlightsByPage[pageIndex].orEmpty(),
                            cacheKeySalt = cacheKeySalt,
                            loadPage = loadPage
                        )
                    }
                }
            }
        }

        // Bottom page indicator + scrubber — toggled cleanly on single tap!
        AnimatedVisibility(
            visible = controlsVisible && pageCount > 1,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = palette.surface.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 6.dp
            ) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "${listState.firstVisibleItemIndex + 1} / $pageCount",
                            color = palette.text,
                            fontSize = 13.sp
                        )
                        Slider(
                            modifier = Modifier.weight(1f),
                            value = listState.firstVisibleItemIndex.toFloat(),
                            onValueChange = { target ->
                                scope.launch { listState.scrollToItem(target.toInt().coerceIn(0, pageCount - 1)) }
                            },
                            valueRange = 0f..(pageCount - 1).toFloat()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageTile(
    pageIndex: Int,
    pageWidth: Dp,
    palette: ReaderPalette,
    highlights: List<PageHighlightRect>,
    cacheKeySalt: Any,
    loadPage: suspend (Int) -> Bitmap?
) {
    var bitmap by remember(pageIndex, cacheKeySalt) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(pageIndex, cacheKeySalt) {
        bitmap = loadPage(pageIndex)
    }

    val bmp = bitmap
    Surface(
        modifier = Modifier.width(pageWidth),
        shape = RoundedCornerShape(6.dp),
        color = palette.surface,
        shadowElevation = 2.dp
    ) {
        if (bmp != null && !bmp.isRecycled) {
            val aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Page ${pageIndex + 1}",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds
                )
                if (highlights.isNotEmpty()) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        for (hl in highlights) {
                            val left = hl.rect.left * size.width
                            val top = hl.rect.top * size.height
                            val w = ((hl.rect.right - hl.rect.left) * size.width).coerceAtLeast(4f)
                            val h = ((hl.rect.bottom - hl.rect.top) * size.height).coerceAtLeast(4f)
                            val fill = if (hl.isActive) Color(0xCCFFEB3B) else Color(0x88FFEB3B)
                            drawRoundRect(
                                color = fill,
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                            if (hl.isActive) {
                                drawRoundRect(
                                    color = Color(0xFFD97706),
                                    topLeft = Offset(left, top),
                                    size = Size(w, h),
                                    cornerRadius = CornerRadius(4f, 4f),
                                    style = Stroke(width = 2.5f)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((pageWidth * 1.414f).coerceIn(120.dp, 900.dp)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = palette.accent)
            }
        }
    }
}
