package com.meatproxy.quickdocuments.ui.browser

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.engine.DocumentPreview
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.DeviceAccessMode
import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.model.FormatCategory
import com.meatproxy.quickdocuments.ui.components.DocumentPreviewTile
import com.meatproxy.quickdocuments.ui.components.DocumentSortBar
import com.meatproxy.quickdocuments.ui.components.formatCompactDate
import com.meatproxy.quickdocuments.ui.library.formatFileSize
import com.meatproxy.quickdocuments.ui.theme.LocalAppThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceBrowserScreen(
    container: AppContainer,
    viewModel: DeviceBrowserViewModel,
    onOpenDocument: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val appTheme = LocalAppThemeMode.current

    // Re-check permissions when returning from Android's All Files Access settings screen
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshScan()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.refreshScan()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onFolderSelected(treeUri)
        }
    }

    // Bottom-right "+" FAB: import a specific file via Android's system file picker
    val specificFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importDirectUri(uri, onOpenDocument)
        }
    }

    LaunchedEffect(state.errorMessage) {
        val msg = state.errorMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearError()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Add Document", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val subtitle = when (state.accessMode) {
                            DeviceAccessMode.ALL_FILES -> "All Files • Cap ${state.maxFilesCap}"
                            DeviceAccessMode.FOLDER_BASED -> "Folder: ${state.folderLabel} • Cap ${state.maxFilesCap}"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.accessMode == DeviceAccessMode.FOLDER_BASED) {
                        IconButton(onClick = { folderPickerLauncher.launch(null) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Change folder")
                        }
                    }
                    IconButton(onClick = viewModel::refreshScan) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan device files")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Device search settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { specificFilePicker.launch(arrayOf("*/*")) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Default.Add, contentDescription = "Import specific file via Device files")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.isScanning || state.isOpeningFile) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (!state.hasPermissionOrFolder) {
                AccessSetupCard(
                    accessMode = state.accessMode,
                    onGrantAllFiles = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            context.startActivity(DeviceDocumentScanner.buildAllFilesSettingsIntent(context))
                        } else {
                            legacyPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                    },
                    onPickFolder = { folderPickerLauncher.launch(null) },
                    onSwitchMode = viewModel::switchAccessMode
                )
                return@Column
            }

            // Instant filename / folder / format search box
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                placeholder = { Text("Filter by filename, folder, or type...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // Format category filter chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = state.selectedCategory == null,
                        onClick = { viewModel.selectCategory(null) },
                        label = { Text("All (${state.allItems.size})") }
                    )
                }
                items(FormatCategory.entries) { category ->
                    FilterChip(
                        selected = state.selectedCategory == category,
                        onClick = { viewModel.selectCategory(category) },
                        label = { Text(category.label) }
                    )
                }
            }

            // Shared Sort Bar: Name | Type | Time | Size (with ↓ / ↑ on active sort)
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                DocumentSortBar(
                    activeSort = state.sortOrder,
                    reversed = state.sortReversed,
                    onSelectSort = viewModel::selectSortOrder
                )
                if (state.wasCapped) {
                    Text(
                        text = "Showing top ${state.maxFilesCap} of ${state.totalMatched} • Tap to adjust limit",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clickable(onClick = onOpenSettings)
                    )
                }
            }

            if (state.filteredItems.isEmpty() && !state.isScanning) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.searchQuery.isNotBlank()) {
                            "No matching files found."
                        } else {
                            "No supported documents found in this location. Tap + to pick a specific file, or change folder in Settings."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 340.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.filteredItems, key = { it.id }) { item ->
                        DeviceDocumentCard(
                            item = item,
                            showPreview = state.showPreviews,
                            isAmoled = appTheme == AppThemeMode.AMOLED,
                            container = container,
                            onClick = { viewModel.openDeviceItem(item, onOpenDocument) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceDocumentCard(
    item: DeviceDocumentItem,
    showPreview: Boolean,
    isAmoled: Boolean,
    container: AppContainer,
    onClick: () -> Unit
) {
    var preview by remember(item.id, showPreview) {
        mutableStateOf(if (showPreview) container.previewExtractor.getCached(item.id) else null)
    }

    LaunchedEffect(item.id, showPreview) {
        if (showPreview && preview == null) {
            preview = container.previewExtractor.loadPreview(item)
        }
    }

    val badgeColor = Color(item.format.badgeColorHex)
    val dateLabel = remember(item.dateAddedOrModifiedMs) {
        formatCompactDate(item.dateAddedOrModifiedMs)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = if (isAmoled) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showPreview) {
                DocumentPreviewTile(
                    displayName = item.displayName,
                    format = item.format,
                    preview = preview
                )
            } else {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = item.format.shortBadge,
                            color = badgeColor,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (showPreview && preview is DocumentPreview.TextSnippet) {
                    Text(
                        text = (preview as DocumentPreview.TextSnippet).text.replace('\n', ' '),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Compact metadata row matching sketch: Type · Date · Size
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = badgeColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = item.format.shortBadge,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            color = badgeColor,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    val detailText = buildString {
                        if (dateLabel.isNotEmpty()) {
                            append(dateLabel)
                            append(" • ")
                        }
                        append(formatFileSize(item.sizeBytes))
                    }
                    Text(
                        text = detailText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.relativeFolder.isNotBlank()) {
                    Text(
                        text = item.relativeFolder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AccessSetupCard(
    accessMode: DeviceAccessMode,
    onGrantAllFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onSwitchMode: (DeviceAccessMode) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (accessMode == DeviceAccessMode.ALL_FILES) Icons.Default.Storage else Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (accessMode == DeviceAccessMode.ALL_FILES) {
                        "Enable All Files Access"
                    } else {
                        "Choose a Document Folder"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (accessMode == DeviceAccessMode.ALL_FILES) {
                        "Grant All Files Access so QuickDocuments can instantly search Downloads, Documents, and internal storage—or tap + below to pick a single file."
                    } else {
                        "Pick any folder (such as Downloads or Documents) to search without granting All Files Access, or tap + below to pick a single file."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (accessMode == DeviceAccessMode.ALL_FILES) {
                    Button(onClick = onGrantAllFiles, modifier = Modifier.fillMaxWidth()) {
                        Text("Grant All Files Access")
                    }
                    OutlinedButton(
                        onClick = {
                            onSwitchMode(DeviceAccessMode.FOLDER_BASED)
                            onPickFolder()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Use Folder-Only Mode Instead")
                    }
                } else {
                    Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                        Text("Pick Folder (Downloads / Documents)")
                    }
                    OutlinedButton(
                        onClick = { onSwitchMode(DeviceAccessMode.ALL_FILES) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Switch to All Files Access")
                    }
                }
            }
        }
    }
}
