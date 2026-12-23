package com.meatproxy.quickdocuments.ui.reader.viewers

import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.model.CodeLanguage
import com.meatproxy.quickdocuments.ui.theme.ReaderPalette
import kotlinx.coroutines.Job

@Composable
fun ChunkedCodeViewer(
    lines: List<String>,
    language: CodeLanguage,
    palette: ReaderPalette,
    fontScale: Float,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
    showLineNumbers: Boolean,
    searchQuery: String,
    jumpTargetIndex: Int?,
    jumpNonce: Int,
    onPositionChanged: (Int) -> Unit
) {
    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val decaySpec = rememberSplineBasedDecay<Float>()
    var flingJob by remember { mutableStateOf<Job?>(null) }

    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)

    LaunchedEffect(jumpTargetIndex, jumpNonce) {
        if (jumpTargetIndex != null && jumpTargetIndex in lines.indices) {
            listState.animateScrollToItem(jumpTargetIndex)
        }
    }

    LaunchedEffect(listState.firstVisibleItemIndex) {
        onPositionChanged(listState.firstVisibleItemIndex)
    }

    val effectiveScale = (fontScale * zoom).coerceIn(0.25f, 4.5f)
    val fontSize = (13f * effectiveScale).sp
    val lineHeight = (19f * effectiveScale).sp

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
                    listState.dispatchRawDelta(-pan.y)
                },
                onFling = { velocity ->
                    flingJob?.cancel()
                    flingJob = launchFree2DFling(scope, decaySpec, horizontalScroll, listState, velocity)
                }
            )
    ) {
        SelectionContainer {
            LazyColumn(
                state = listState,
                userScrollEnabled = zoom <= 1.01f,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topOverlayPadding + 12.dp, bottom = 48.dp)
            ) {
                itemsIndexed(lines) { index, line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 1.dp)
                    ) {
                        if (showLineNumbers) {
                            Text(
                                text = "${index + 1}",
                                color = palette.secondaryText.copy(alpha = 0.65f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                textAlign = TextAlign.End,
                                modifier = Modifier
                                    .width((44f * effectiveScale.coerceIn(0.45f, 1.8f)).dp)
                                    .padding(end = 10.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(horizontalScroll, enabled = zoom <= 1.01f)
                        ) {
                            Text(
                                text = syntaxHighlightLine(line, language, palette, searchQuery),
                                color = palette.text,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun syntaxHighlightLine(
    line: String,
    language: CodeLanguage,
    palette: ReaderPalette,
    searchQuery: String
): AnnotatedString = buildAnnotatedString {
    append(line)
    val keyColor = if (palette.isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
    val strColor = if (palette.isDark) Color(0xFF86EFAC) else Color(0xFF15803D)
    val numColor = if (palette.isDark) Color(0xFFFCD34D) else Color(0xFFB45309)
    val commentColor = palette.secondaryText.copy(alpha = 0.8f)

    when (language) {
        CodeLanguage.JSON -> {
            JSON_KEY_REGEX.findAll(line).forEach { m ->
                addStyle(SpanStyle(color = keyColor), m.range.first, m.range.last + 1)
            }
            JSON_STR_VAL_REGEX.findAll(line).forEach { m ->
                val g = m.groups[1] ?: return@forEach
                addStyle(SpanStyle(color = strColor), g.range.first, g.range.last + 1)
            }
            NUMBER_REGEX.findAll(line).forEach { m ->
                addStyle(SpanStyle(color = numColor), m.range.first, m.range.last + 1)
            }
        }
        CodeLanguage.XML -> {
            XML_TAG_REGEX.findAll(line).forEach { m ->
                addStyle(SpanStyle(color = keyColor), m.range.first, m.range.last + 1)
            }
            STRING_REGEX.findAll(line).forEach { m ->
                addStyle(SpanStyle(color = strColor), m.range.first, m.range.last + 1)
            }
        }
        CodeLanguage.YAML, CodeLanguage.TOML, CodeLanguage.INI -> {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#") || trimmed.startsWith(";")) {
                addStyle(SpanStyle(color = commentColor), 0, line.length)
            } else {
                val sep = line.indexOfAny(charArrayOf(':', '='))
                if (sep > 0) {
                    addStyle(SpanStyle(color = keyColor), 0, sep)
                }
            }
        }
        CodeLanguage.CODE, CodeLanguage.LATEX -> {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("%")) {
                addStyle(SpanStyle(color = commentColor), 0, line.length)
            } else {
                STRING_REGEX.findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = strColor), m.range.first, m.range.last + 1)
                }
            }
        }
        CodeLanguage.PLAIN -> Unit
    }

    val needle = searchQuery.trim().lowercase()
    if (needle.isNotEmpty()) {
        val lower = line.lowercase()
        var pos = 0
        while (true) {
            val hit = lower.indexOf(needle, pos)
            if (hit < 0) break
            addStyle(
                SpanStyle(
                    background = palette.highlightBackground,
                    color = palette.highlightText
                ),
                hit,
                hit + needle.length
            )
            pos = hit + needle.length
        }
    }
}

private val JSON_KEY_REGEX = Regex("\"[^\"]+\"(?=\\s*:)")
private val JSON_STR_VAL_REGEX = Regex(":\\s*(\"[^\"]*\")")
private val XML_TAG_REGEX = Regex("</?[A-Za-z0-9:_-]+|/?>")
private val STRING_REGEX = Regex("\"[^\"]*\"|'[^']*'")
private val NUMBER_REGEX = Regex("\\b-?\\d+(?:\\.\\d+)?\\b")
