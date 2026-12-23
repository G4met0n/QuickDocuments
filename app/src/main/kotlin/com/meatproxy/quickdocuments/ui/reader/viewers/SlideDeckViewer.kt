package com.meatproxy.quickdocuments.ui.reader.viewers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.ui.theme.ReaderPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun SlideDeckViewer(
    document: ParsedDocument.SlideDeck,
    palette: ReaderPalette,
    fontScale: Float,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controlsVisible: Boolean,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    searchQuery: String,
    jumpTargetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit
) {
    val slides = document.slides
    if (slides.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .readerTapAndDoubleTap(onSingleTap = onToggleControls, onDoubleTap = {}),
            contentAlignment = Alignment.Center
        ) {
            Text("No slides found in presentation", color = palette.secondaryText)
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val decaySpec = rememberSplineBasedDecay<Float>()
    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)
    val effectiveScale = (fontScale * zoom).coerceIn(0.25f, 4.5f)

    LaunchedEffect(jumpTargetIndex, jumpNonce) {
        if (jumpTargetIndex != null && jumpTargetIndex in slides.indices) {
            pagerState.animateScrollToPage(jumpTargetIndex)
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        onPositionChanged(pagerState.currentPage)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        val viewportWidth = maxWidth
        val slideCardWidth = ((viewportWidth - 32.dp).coerceAtLeast(80.dp)) * zoom
        val contentWidth = maxOf(viewportWidth, slideCardWidth + 32.dp)

        HorizontalPager(
            state = pagerState,
            userScrollEnabled = zoom <= 1.01f,
            modifier = Modifier.fillMaxSize()
        ) { pageIdx ->
            val slide = slides[pageIdx]
            val hScroll = rememberScrollState()
            val vScroll = rememberScrollState()
            var flingJob by remember { mutableStateOf<Job?>(null) }

            LaunchedEffect(zoom) {
                if (zoom <= 1.01f && hScroll.value != 0) {
                    hScroll.scrollTo(0)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .readerTapAndDoubleTap(
                        onSingleTap = onToggleControls,
                        onDoubleTap = {
                            flingJob?.cancel()
                            latestOnZoom(if (latestZoom > 1.2f) 1.0f else 1.75f)
                        }
                    )
                    .readerFreePanAndZoom(
                        allowFree2DPan = zoom > 1.01f,
                        onZoomDelta = { zoomDelta ->
                            flingJob?.cancel()
                            latestOnZoom((latestZoom * zoomDelta).coerceIn(READER_MIN_ZOOM, READER_MAX_ZOOM))
                        },
                        onPanDelta = { pan ->
                            flingJob?.cancel()
                            if (latestZoom > 1.01f) {
                                hScroll.dispatchRawDelta(-pan.x)
                            }
                            vScroll.dispatchRawDelta(-pan.y)
                        },
                        onFling = { velocity ->
                            flingJob?.cancel()
                            flingJob = launchFree2DFling(scope, decaySpec, hScroll, vScroll, velocity)
                        }
                    )
                    .horizontalScroll(hScroll, enabled = false)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(contentWidth)
                        .verticalScroll(vScroll, enabled = zoom <= 1.01f)
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = topOverlayPadding + 16.dp,
                            bottom = if (controlsVisible) 112.dp else 36.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.width(slideCardWidth),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.divider),
                        shadowElevation = 3.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding((20f * zoom.coerceIn(0.4f, 1.3f)).dp),
                            verticalArrangement = Arrangement.spacedBy((10f * zoom.coerceIn(0.4f, 1.3f)).dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SLIDE ${pageIdx + 1} OF ${slides.size}",
                                    color = palette.accent,
                                    fontSize = (11f * effectiveScale.coerceAtLeast(0.5f)).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (slide.blocks.isEmpty()) {
                                Text(
                                    text = highlightPlainQuery(
                                        slide.title,
                                        searchQuery,
                                        palette.highlightBackground,
                                        palette.highlightText
                                    ),
                                    color = palette.text,
                                    fontSize = (20f * effectiveScale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                slide.blocks.forEach { block ->
                                    RenderDocumentBlock(
                                        block = block,
                                        palette = palette,
                                        fontScale = effectiveScale,
                                        searchQuery = searchQuery
                                    )
                                }
                            }
                        }
                    }

                    if (slide.speakerNotes.isNotBlank()) {
                        Surface(
                            modifier = Modifier.width(slideCardWidth),
                            shape = RoundedCornerShape(12.dp),
                            color = palette.codeBackground,
                            border = BorderStroke(1.dp, palette.divider)
                        ) {
                            Column(modifier = Modifier.padding((14f * zoom.coerceIn(0.4f, 1.3f)).dp)) {
                                Text(
                                    text = "SPEAKER NOTES",
                                    color = palette.accent,
                                    fontSize = (11f * effectiveScale.coerceAtLeast(0.5f)).sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = highlightPlainQuery(
                                        slide.speakerNotes,
                                        searchQuery,
                                        palette.highlightBackground,
                                        palette.highlightText
                                    ),
                                    color = palette.secondaryText,
                                    fontSize = (13.5f * effectiveScale).sp,
                                    lineHeight = (19f * effectiveScale).sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Slide filmstrip selector — smoothly toggles on single tap!
        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.copy(alpha = 0.96f))
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = palette.divider)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(slides) { idx, slide ->
                        val selected = idx == pagerState.currentPage
                        Surface(
                            modifier = Modifier
                                .width(120.dp)
                                .clickable { scope.launch { pagerState.animateScrollToPage(idx) } },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) palette.accent.copy(alpha = 0.2f) else palette.background,
                            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) palette.accent else palette.divider)
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = "#${idx + 1}",
                                    color = palette.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = slide.title,
                                    color = palette.text,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
