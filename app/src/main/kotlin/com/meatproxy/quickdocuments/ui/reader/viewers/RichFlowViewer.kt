package com.meatproxy.quickdocuments.ui.reader.viewers

import android.graphics.Bitmap
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.engine.EmbeddedImageLoader
import com.meatproxy.quickdocuments.core.model.CalloutKind
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.TextSpan
import com.meatproxy.quickdocuments.ui.theme.ReaderPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

@Composable
fun RichFlowViewer(
    document: ParsedDocument.RichFlow,
    palette: ReaderPalette,
    fontScale: Float,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    topOverlayPadding: Dp,
    onToggleControls: () -> Unit,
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
    val effectiveScale = (fontScale * zoom).coerceIn(0.25f, 4.5f)

    LaunchedEffect(zoom) {
        if (zoom <= 1.01f && horizontalScroll.value != 0) {
            horizontalScroll.scrollTo(0)
        }
    }

    LaunchedEffect(jumpTargetIndex, jumpNonce) {
        if (jumpTargetIndex != null && jumpTargetIndex in document.blocks.indices) {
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
        val documentWidth = (viewportWidth * zoom).coerceAtLeast(viewportWidth * READER_MIN_ZOOM)
        val containerWidth = maxOf(viewportWidth, documentWidth)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(horizontalScroll, enabled = false)
        ) {
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    userScrollEnabled = zoom <= 1.01f,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(containerWidth)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(
                        top = topOverlayPadding + 14.dp,
                        bottom = 48.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy((10f * zoom.coerceIn(0.4f, 1.4f)).dp)
                ) {
                    itemsIndexed(document.blocks) { _, block ->
                        Box(
                            modifier = Modifier
                                .width(documentWidth)
                                .padding(horizontal = (18f * zoom.coerceIn(0.4f, 1.3f)).dp)
                        ) {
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
        }
    }
}

@Composable
fun RenderDocumentBlock(
    block: DocumentBlock,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String
) {
    val baseSize = 15.5f * fontScale
    when (block) {
        is DocumentBlock.Heading -> {
            val headingSize = when (block.level) {
                1 -> baseSize * 1.55f
                2 -> baseSize * 1.32f
                3 -> baseSize * 1.18f
                else -> baseSize * 1.08f
            }
            Column(modifier = Modifier.padding(top = (8f * fontScale.coerceAtMost(1.2f)).dp, bottom = 2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!block.badge.isNullOrBlank()) {
                        Surface(
                            color = palette.accent.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = block.badge!!,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                color = palette.accent,
                                fontSize = (11f * fontScale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Text(
                        text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                        color = palette.text,
                        fontSize = headingSize.sp,
                        lineHeight = (headingSize * 1.3f).sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (block.tags.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        block.tags.forEach { tag ->
                            Surface(
                                color = palette.codeBackground,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = ":$tag:",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = palette.secondaryText,
                                    fontSize = (11f * fontScale).sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        }

        is DocumentBlock.Paragraph -> {
            Text(
                text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                color = palette.text,
                fontSize = baseSize.sp,
                lineHeight = (baseSize * 1.55f).sp
            )
        }

        is DocumentBlock.BulletItem -> {
            val indent = (block.depth * 16f * fontScale.coerceIn(0.4f, 1.3f)).dp
            val marker = when (block.checked) {
                true -> "☑"
                false -> "☐"
                null -> "•"
            }
            Row(modifier = Modifier.padding(start = indent)) {
                Text(
                    text = marker,
                    color = palette.accent,
                    fontSize = baseSize.sp,
                    modifier = Modifier.width((20f * fontScale.coerceIn(0.4f, 1.5f)).dp)
                )
                Text(
                    text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                    color = palette.text,
                    fontSize = baseSize.sp,
                    lineHeight = (baseSize * 1.5f).sp
                )
            }
        }

        is DocumentBlock.NumberedItem -> {
            val indent = (block.depth * 16f * fontScale.coerceIn(0.4f, 1.3f)).dp
            Row(modifier = Modifier.padding(start = indent)) {
                Text(
                    text = "${block.number}.",
                    color = palette.accent,
                    fontSize = baseSize.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width((28f * fontScale.coerceIn(0.4f, 1.5f)).dp)
                )
                Text(
                    text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                    color = palette.text,
                    fontSize = baseSize.sp,
                    lineHeight = (baseSize * 1.5f).sp
                )
            }
        }

        is DocumentBlock.Quote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surface)
                    .padding((12f * fontScale.coerceIn(0.4f, 1.3f)).dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((24f * fontScale.coerceIn(0.4f, 1.5f)).dp)
                        .background(palette.accent)
                )
                Spacer(Modifier.width((10f * fontScale.coerceIn(0.4f, 1.3f)).dp))
                Text(
                    text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                    color = palette.secondaryText,
                    fontStyle = FontStyle.Italic,
                    fontSize = baseSize.sp,
                    lineHeight = (baseSize * 1.5f).sp
                )
            }
        }

        is DocumentBlock.Callout -> {
            val calloutColor = when (block.kind) {
                CalloutKind.NOTE -> Color(0xFF3B82F6)
                CalloutKind.TIP -> Color(0xFF10B981)
                CalloutKind.WARNING -> Color(0xFFF59E0B)
                CalloutKind.IMPORTANT -> Color(0xFFEF4444)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = calloutColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, calloutColor.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding((12f * fontScale.coerceIn(0.4f, 1.3f)).dp)) {
                    Text(
                        text = highlightPlainQuery(
                            block.title.uppercase(),
                            searchQuery,
                            palette.highlightBackground,
                            palette.highlightText
                        ),
                        color = calloutColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = (12f * fontScale).sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildRichAnnotatedString(block.spans, palette, searchQuery),
                        color = palette.text,
                        fontSize = baseSize.sp,
                        lineHeight = (baseSize * 1.45f).sp
                    )
                }
            }
        }

        is DocumentBlock.CodeBlock -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = palette.codeBackground,
                border = BorderStroke(1.dp, palette.divider)
            ) {
                Column(modifier = Modifier.padding((12f * fontScale.coerceIn(0.4f, 1.3f)).dp)) {
                    if (!block.language.isNullOrBlank()) {
                        Text(
                            text = block.language!!,
                            color = palette.accent,
                            fontSize = (11f * fontScale).sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Text(
                            text = highlightPlainQuery(
                                block.code,
                                searchQuery,
                                palette.highlightBackground,
                                palette.highlightText
                            ),
                            color = palette.text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = (13f * fontScale).sp,
                            lineHeight = (18.5f * fontScale).sp
                        )
                    }
                }
            }
        }

        is DocumentBlock.TableBlock -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.divider)
                ) {
                    Column {
                        if (block.headers.isNotEmpty()) {
                            Row(modifier = Modifier.background(palette.codeBackground)) {
                                block.headers.forEach { cell ->
                                    Text(
                                        text = highlightPlainQuery(
                                            cell,
                                            searchQuery,
                                            palette.highlightBackground,
                                            palette.highlightText
                                        ),
                                        color = palette.text,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = (13.5f * fontScale).sp,
                                        modifier = Modifier
                                            .widthIn(min = (100f * fontScale.coerceIn(0.35f, 1.6f)).dp, max = (220f * fontScale.coerceIn(0.35f, 1.8f)).dp)
                                            .padding(horizontal = (10f * fontScale.coerceIn(0.4f, 1.3f)).dp, vertical = (8f * fontScale.coerceIn(0.4f, 1.3f)).dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = palette.divider)
                        }
                        block.rows.forEachIndexed { idx, row ->
                            Row {
                                row.forEach { cell ->
                                    Text(
                                        text = highlightPlainQuery(
                                            cell,
                                            searchQuery,
                                            palette.highlightBackground,
                                            palette.highlightText
                                        ),
                                        color = palette.text,
                                        fontSize = (13f * fontScale).sp,
                                        modifier = Modifier
                                            .widthIn(min = (100f * fontScale.coerceIn(0.35f, 1.6f)).dp, max = (220f * fontScale.coerceIn(0.35f, 1.8f)).dp)
                                            .padding(horizontal = (10f * fontScale.coerceIn(0.4f, 1.3f)).dp, vertical = (7f * fontScale.coerceIn(0.4f, 1.3f)).dp)
                                    )
                                }
                            }
                            if (idx < block.rows.lastIndex) {
                                HorizontalDivider(color = palette.divider.copy(alpha = 0.5f))
                            }
                        }
                    }
                }
            }
        }

        is DocumentBlock.ImageBlock -> {
            var bitmap by remember(block) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(block) {
                bitmap = withContext(Dispatchers.IO) { EmbeddedImageLoader.decode(block) }
            }
            val bmp = bitmap
            if (bmp != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = block.description,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.FillWidth
                    )
                    if (block.description.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = highlightPlainQuery(
                                block.description,
                                searchQuery,
                                palette.highlightBackground,
                                palette.highlightText
                            ),
                            color = palette.secondaryText,
                            fontSize = (12f * fontScale).sp
                        )
                    }
                }
            }
        }

        DocumentBlock.Divider -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = palette.divider
            )
        }
    }
}

fun buildRichAnnotatedString(
    spans: List<TextSpan>,
    palette: ReaderPalette,
    searchQuery: String
): AnnotatedString = buildAnnotatedString {
    val fullText = StringBuilder()
    for (span in spans) {
        val startOffset = length
        append(span.text)
        fullText.append(span.text)
        val endOffset = length
        val decorations = buildList {
            if (span.underline || span.linkUrl != null) add(TextDecoration.Underline)
            if (span.strikethrough) add(TextDecoration.LineThrough)
        }
        addStyle(
            SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                fontFamily = if (span.code) FontFamily.Monospace else null,
                background = if (span.code) palette.codeBackground else Color.Unspecified,
                color = if (span.linkUrl != null) palette.accent else Color.Unspecified,
                textDecoration = if (decorations.isNotEmpty()) TextDecoration.combine(decorations) else null
            ),
            startOffset,
            endOffset
        )
    }
    // Highlight matches across the full concatenated string so cross-span matches highlight cleanly too
    val needle = searchQuery.trim().lowercase()
    if (needle.isNotEmpty()) {
        val lower = fullText.toString().lowercase()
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

fun highlightPlainQuery(
    text: String,
    query: String,
    highlightColor: Color,
    highlightTextColor: Color = Color(0xFF111827)
): AnnotatedString = buildAnnotatedString {
    append(text)
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return@buildAnnotatedString
    val lower = text.lowercase()
    var pos = 0
    while (true) {
        val hit = lower.indexOf(needle, pos)
        if (hit < 0) break
        addStyle(
            SpanStyle(
                background = highlightColor,
                color = highlightTextColor
            ),
            hit,
            hit + needle.length
        )
        pos = hit + needle.length
    }
}
