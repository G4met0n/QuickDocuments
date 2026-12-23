package com.meatproxy.quickdocuments.ui.reader

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.model.CodeLanguage
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.ReaderThemeMode
import com.meatproxy.quickdocuments.core.model.UserPreferences
import com.meatproxy.quickdocuments.ui.reader.viewers.ChunkedCodeViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.PagedComicViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.PagedPdfViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.RichFlowViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.SlideDeckViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.SpreadsheetViewer
import com.meatproxy.quickdocuments.ui.reader.viewers.ZoomOverlayPill
import com.meatproxy.quickdocuments.ui.theme.LocalAppThemeMode
import com.meatproxy.quickdocuments.ui.theme.resolveReaderPalette
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    container: AppContainer,
    viewModel: ReaderViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())
    val appTheme = LocalAppThemeMode.current
    val palette = remember(appTheme, prefs.readerTheme) {
        resolveReaderPalette(appTheme, prefs.readerTheme)
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var showOutlineSheet by remember { mutableStateOf(false) }
    var showAppearanceSheet by remember { mutableStateOf(false) }
    var invertPdfInDark by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1.0f) }
    var topBarHeightDp by remember { mutableStateOf(64.dp) }

    // Keep top bar visible whenever in-document search is opened
    LaunchedEffect(state.searchActive) {
        if (state.searchActive) controlsVisible = true
    }

    val doc = state.document
    val hasRawSource = (doc as? ParsedDocument.RichFlow)?.rawSource != null
    val effectiveTopPadding = if (controlsVisible) topBarHeightDp else 0.dp
    val maxZoom = com.meatproxy.quickdocuments.ui.reader.viewers.READER_MAX_ZOOM
    val minZoom = com.meatproxy.quickdocuments.ui.reader.viewers.READER_MIN_ZOOM

    val toggleControls: () -> Unit = {
        if (!state.searchActive) {
            controlsVisible = !controlsVisible
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // 1. Full-bleed Document Viewer Area
        when {
            state.isLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Parsing document...", color = palette.secondaryText)
                }
            }
            state.error != null -> {
                Text(
                    text = state.error ?: "Unable to open document",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
            doc != null -> {
                when (doc) {
                    is ParsedDocument.RichFlow -> {
                        if (state.showRawSource && doc.rawSource != null) {
                            ChunkedCodeViewer(
                                lines = doc.rawSource!!.lines(),
                                language = CodeLanguage.LATEX,
                                palette = palette,
                                fontScale = prefs.readerFontScale,
                                zoom = zoom,
                                onZoomChange = { zoom = it },
                                topOverlayPadding = effectiveTopPadding,
                                onToggleControls = toggleControls,
                                showLineNumbers = prefs.showLineNumbers,
                                searchQuery = state.searchQuery,
                                jumpTargetIndex = state.jumpTargetIndex,
                                jumpNonce = state.jumpNonce,
                                onPositionChanged = { viewModel.savePosition(it) }
                            )
                        } else {
                            RichFlowViewer(
                                document = doc,
                                palette = palette,
                                fontScale = prefs.readerFontScale,
                                zoom = zoom,
                                onZoomChange = { zoom = it },
                                topOverlayPadding = effectiveTopPadding,
                                onToggleControls = toggleControls,
                                searchQuery = state.searchQuery,
                                jumpTargetIndex = state.jumpTargetIndex,
                                jumpNonce = state.jumpNonce,
                                onPositionChanged = { viewModel.savePosition(it) }
                            )
                        }
                    }
                    is ParsedDocument.PagedPdf -> {
                        PagedPdfViewer(
                            document = doc,
                            palette = palette,
                            invertDarkPdf = invertPdfInDark && palette.isDark,
                            zoom = zoom,
                            onZoomChange = { zoom = it },
                            controlsVisible = controlsVisible,
                            topOverlayPadding = effectiveTopPadding,
                            onToggleControls = toggleControls,
                            searchMatches = state.searchMatches,
                            activeMatchIndex = state.activeMatchIndex,
                            jumpTargetIndex = state.jumpTargetIndex,
                            jumpNonce = state.jumpNonce,
                            onPositionChanged = { viewModel.savePosition(it) }
                        )
                    }
                    is ParsedDocument.PagedComic -> {
                        PagedComicViewer(
                            document = doc,
                            palette = palette,
                            zoom = zoom,
                            onZoomChange = { zoom = it },
                            controlsVisible = controlsVisible,
                            topOverlayPadding = effectiveTopPadding,
                            onToggleControls = toggleControls,
                            jumpTargetIndex = state.jumpTargetIndex,
                            jumpNonce = state.jumpNonce,
                            onPositionChanged = { viewModel.savePosition(it) }
                        )
                    }
                    is ParsedDocument.SlideDeck -> {
                        SlideDeckViewer(
                            document = doc,
                            palette = palette,
                            fontScale = prefs.readerFontScale,
                            zoom = zoom,
                            onZoomChange = { zoom = it },
                            controlsVisible = controlsVisible,
                            topOverlayPadding = effectiveTopPadding,
                            onToggleControls = toggleControls,
                            searchQuery = state.searchQuery,
                            jumpTargetIndex = state.jumpTargetIndex,
                            jumpNonce = state.jumpNonce,
                            onPositionChanged = { viewModel.savePosition(it) }
                        )
                    }
                    is ParsedDocument.Spreadsheet -> {
                        SpreadsheetViewer(
                            document = doc,
                            palette = palette,
                            fontScale = prefs.readerFontScale,
                            zoom = zoom,
                            onZoomChange = { zoom = it },
                            controlsVisible = controlsVisible,
                            topOverlayPadding = effectiveTopPadding,
                            onToggleControls = toggleControls,
                            searchQuery = state.searchQuery,
                            jumpTargetIndex = state.jumpTargetIndex,
                            jumpSheetIndex = state.jumpSecondaryIndex,
                            jumpNonce = state.jumpNonce,
                            onPositionChanged = { viewModel.savePosition(it) }
                        )
                    }
                    is ParsedDocument.CodeLines -> {
                        ChunkedCodeViewer(
                            lines = doc.lines,
                            language = doc.language,
                            palette = palette,
                            fontScale = prefs.readerFontScale,
                            zoom = zoom,
                            onZoomChange = { zoom = it },
                            topOverlayPadding = effectiveTopPadding,
                            onToggleControls = toggleControls,
                            showLineNumbers = prefs.showLineNumbers,
                            searchQuery = state.searchQuery,
                            jumpTargetIndex = state.jumpTargetIndex,
                            jumpNonce = state.jumpNonce,
                            onPositionChanged = { viewModel.savePosition(it) }
                        )
                    }
                }
            }
        }

        // 2. Floating Top App Bar + Search Bar — toggled smoothly on single tap!
        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                    .onSizeChanged { size ->
                        topBarHeightDp = with(density) { size.height.toDp() }
                    }
            ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = doc?.title ?: state.record?.displayName ?: "Document",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            state.record?.let { rec ->
                                Text(
                                    text = rec.format.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                    ),
                    actions = {
                        IconButton(onClick = viewModel::toggleSearch) {
                            Icon(Icons.Default.Search, contentDescription = "Search inside document")
                        }
                        if (doc != null && doc.outline.isNotEmpty()) {
                            IconButton(onClick = { showOutlineSheet = true }) {
                                Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Table of Contents")
                            }
                        }
                        if (hasRawSource) {
                            IconButton(onClick = viewModel::toggleRawSource) {
                                Icon(
                                    imageVector = Icons.Default.Code,
                                    contentDescription = "Toggle raw source",
                                    tint = if (state.showRawSource) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        IconButton(onClick = { showAppearanceSheet = true }) {
                            Icon(Icons.Default.Palette, contentDescription = "Reader Appearance")
                        }
                        IconButton(onClick = {
                            val rec = state.record ?: return@IconButton
                            val file = File(rec.localPath)
                            if (file.exists()) {
                                val mime = rec.format.mimeTypes.firstOrNull() ?: "*/*"
                                val share = container.shareFile(file, mime)
                                context.startActivity(Intent.createChooser(share, "Share ${rec.displayName}"))
                            }
                        }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }
                    }
                )

                if (state.searchActive) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = viewModel::updateSearchQuery,
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Find in document...") },
                                singleLine = true
                            )
                            if (state.searchMatches.isNotEmpty()) {
                                Text(
                                    text = "${state.activeMatchIndex + 1}/${state.searchMatches.size}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                IconButton(onClick = { viewModel.stepSearchMatch(-1) }) {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
                                }
                                IconButton(onClick = { viewModel.stepSearchMatch(1) }) {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
                                }
                            }
                            IconButton(onClick = viewModel::toggleSearch) {
                                Icon(Icons.Default.Close, contentDescription = "Close search")
                            }
                        }
                    }
                }
            }
        }

        // 3. Floating Zoom Pill (shown when controls are visible OR when actively zoomed)
        if (doc != null) {
            val showZoomPill = controlsVisible || abs(zoom - 1.0f) > 0.04f
            ZoomOverlayPill(
                zoom = zoom,
                visible = showZoomPill,
                onZoomOut = { zoom = (zoom - 0.25f).coerceIn(minZoom, maxZoom) },
                onReset = { zoom = 1.0f },
                onZoomIn = { zoom = (zoom + 0.25f).coerceIn(minZoom, maxZoom) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = if (controlsVisible) topBarHeightDp + 6.dp else 10.dp, end = 12.dp)
            )
        }
    }

    if (showOutlineSheet && doc != null) {
        ModalBottomSheet(onDismissRequest = { showOutlineSheet = false }) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    text = "Table of Contents",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(doc.outline, key = { it.id }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.jumpToOutlineTarget(item.targetIndex)
                                    showOutlineSheet = false
                                }
                                .padding(
                                    start = ((item.level - 1).coerceAtLeast(0) * 16).dp,
                                    top = 10.dp,
                                    bottom = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (item.level == 1) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showAppearanceSheet) {
        ModalBottomSheet(onDismissRequest = { showAppearanceSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Reader Appearance",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ReaderThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.readerTheme == mode,
                            onClick = { scope.launch { container.preferencesRepository.setReaderTheme(mode) } },
                            label = { Text(mode.label, maxLines = 1) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Zoom Level", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "${(zoom * 100).roundToInt()}%",
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = zoom,
                    onValueChange = { zoom = it },
                    valueRange = minZoom..maxZoom
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Base Font Size", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "${(prefs.readerFontScale * 100).roundToInt()}%",
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = prefs.readerFontScale,
                    onValueChange = { s -> scope.launch { container.preferencesRepository.setReaderFontScale(s) } },
                    valueRange = 0.75f..2.0f,
                    steps = 9
                )

                if (doc is ParsedDocument.PagedPdf && palette.isDark) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Invert PDF Colors for Dark Reading")
                        Switch(checked = invertPdfInDark, onCheckedChange = { invertPdfInDark = it })
                    }
                }

                if (doc is ParsedDocument.CodeLines || state.showRawSource) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Show Line Numbers")
                        Switch(
                            checked = prefs.showLineNumbers,
                            onCheckedChange = { scope.launch { container.preferencesRepository.setShowLineNumbers(it) } }
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}
