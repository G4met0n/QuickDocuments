package com.meatproxy.quickdocuments.ui.reader.viewers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.ui.theme.ReaderPalette
import kotlinx.coroutines.Job

@Composable
fun SpreadsheetViewer(
    document: ParsedDocument.Spreadsheet,
    palette: ReaderPalette,
    fontScale: Float,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controlsVisible: Boolean,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    searchQuery: String,
    jumpTargetIndex: Int?,
    jumpSheetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit
) {
    if (document.sheets.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .readerTapAndDoubleTap(onSingleTap = onToggleControls, onDoubleTap = {}),
            contentAlignment = Alignment.Center
        ) {
            Text("Empty spreadsheet", color = palette.secondaryText)
        }
        return
    }

    var activeSheetIndex by remember(document) { mutableIntStateOf(0) }
    val activeSheet = document.sheets[activeSheetIndex.coerceIn(0, document.sheets.lastIndex)]
    val rowListState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val decaySpec = rememberSplineBasedDecay<Float>()
    var flingJob by remember { mutableStateOf<Job?>(null) }

    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)

    LaunchedEffect(jumpTargetIndex, jumpSheetIndex, jumpNonce) {
        if (jumpSheetIndex != null && jumpSheetIndex in document.sheets.indices) {
            activeSheetIndex = jumpSheetIndex
        }
        if (jumpTargetIndex != null && jumpTargetIndex in activeSheet.rows.indices) {
            rowListState.animateScrollToItem(jumpTargetIndex)
        }
    }

    LaunchedEffect(rowListState.firstVisibleItemIndex) {
        onPositionChanged(rowListState.firstVisibleItemIndex)
    }

    val effectiveScale = (fontScale * zoom).coerceIn(0.25f, 4.0f)
    val cellWidth = (128f * effectiveScale).dp
    val rowNumWidth = (46f * effectiveScale.coerceIn(0.45f, 1.6f)).dp
    val fontSize = (13f * effectiveScale).sp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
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
                    horizontalScroll.dispatchRawDelta(-pan.x)
                    rowListState.dispatchRawDelta(-pan.y)
                },
                onFling = { velocity ->
                    flingJob?.cancel()
                    flingJob = launchFree2DFling(scope, decaySpec, horizontalScroll, rowListState, velocity)
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topOverlayPadding)
        ) {
            // Sticky column header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.codeBackground)
            ) {
                Box(
                    modifier = Modifier
                        .width(rowNumWidth)
                        .border(0.5.dp, palette.divider)
                        .padding(vertical = (8f * effectiveScale.coerceIn(0.4f, 1.3f)).dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("#", color = palette.secondaryText, fontWeight = FontWeight.Bold, fontSize = fontSize)
                }
                Row(modifier = Modifier.horizontalScroll(horizontalScroll, enabled = zoom <= 1.01f)) {
                    activeSheet.headers.forEach { header ->
                        Box(
                            modifier = Modifier
                                .width(cellWidth)
                                .border(0.5.dp, palette.divider)
                                .padding(
                                    horizontal = (8f * effectiveScale.coerceIn(0.4f, 1.3f)).dp,
                                    vertical = (8f * effectiveScale.coerceIn(0.4f, 1.3f)).dp
                                )
                        ) {
                            Text(
                                text = highlightPlainQuery(
                                    header,
                                    searchQuery,
                                    palette.highlightBackground,
                                    palette.highlightText
                                ),
                                color = palette.accent,
                                fontWeight = FontWeight.Bold,
                                fontSize = fontSize,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Data rows
            LazyColumn(
                state = rowListState,
                userScrollEnabled = zoom <= 1.01f,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = if (controlsVisible && document.sheets.size > 1) 76.dp else 32.dp)
            ) {
                itemsIndexed(activeSheet.rows) { rowIdx, row ->
                    val rowBg = if (rowIdx % 2 == 0) palette.background else palette.surface
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(rowBg)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(rowNumWidth)
                                .border(0.5.dp, palette.divider)
                                .padding(vertical = (7f * effectiveScale.coerceIn(0.4f, 1.3f)).dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${rowIdx + 1}",
                                color = palette.secondaryText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = (11.5f * effectiveScale).sp
                            )
                        }
                        Row(modifier = Modifier.horizontalScroll(horizontalScroll, enabled = zoom <= 1.01f)) {
                            row.forEach { cell ->
                                Box(
                                    modifier = Modifier
                                        .width(cellWidth)
                                        .border(0.5.dp, palette.divider)
                                        .padding(
                                            horizontal = (8f * effectiveScale.coerceIn(0.4f, 1.3f)).dp,
                                            vertical = (7f * effectiveScale.coerceIn(0.4f, 1.3f)).dp
                                        )
                                ) {
                                    Text(
                                        text = highlightPlainQuery(
                                            cell,
                                            searchQuery,
                                            palette.highlightBackground,
                                            palette.highlightText
                                        ),
                                        color = palette.text,
                                        fontSize = fontSize,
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

        // Sheet switcher tabs — toggled smoothly on single tap!
        AnimatedVisibility(
            visible = controlsVisible && document.sheets.size > 1,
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(document.sheets) { idx, sheet ->
                        FilterChip(
                            selected = idx == activeSheetIndex,
                            onClick = { activeSheetIndex = idx },
                            label = { Text(sheet.name) }
                        )
                    }
                }
            }
        }
    }
}
