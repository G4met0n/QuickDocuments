package com.meatproxy.quickdocuments.ui.library

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.engine.DocumentPreview
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.DocumentRecord
import com.meatproxy.quickdocuments.core.model.TagModel
import com.meatproxy.quickdocuments.ui.components.DocumentPreviewTile
import com.meatproxy.quickdocuments.ui.components.DocumentSortBar
import com.meatproxy.quickdocuments.ui.components.formatCompactDate
import com.meatproxy.quickdocuments.ui.theme.LocalAppThemeMode
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    viewModel: LibraryViewModel,
    onOpenDocument: (Long) -> Unit,
    onBrowseDevice: () -> Unit,
    onStartScan: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val appTheme = LocalAppThemeMode.current

    var showCreateTagDialog by remember { mutableStateOf(false) }
    var tagAssignDocument by remember { mutableStateOf<DocumentRecord?>(null) }
    var renameTargetDocument by remember { mutableStateOf<DocumentRecord?>(null) }
    var deleteConfirmDocument by remember { mutableStateOf<DocumentRecord?>(null) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "QuickDocuments",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Primary Action Row: Add (opens Add/Device Search screen) & Scan
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PrimaryActionTile(
                    modifier = Modifier.weight(1f),
                    label = "Add",
                    icon = Icons.AutoMirrored.Filled.NoteAdd,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    isAmoled = appTheme == AppThemeMode.AMOLED,
                    onClick = onBrowseDevice
                )
                PrimaryActionTile(
                    modifier = Modifier.weight(1f),
                    label = "Scan",
                    icon = Icons.Default.DocumentScanner,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    isAmoled = appTheme == AppThemeMode.AMOLED,
                    onClick = onStartScan
                )
            }

            // Single Horizontally Scrollable Tags & Tabs Row (All, Recent, Favs, Scans, custom tags, +)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(LibraryTab.entries) { tab ->
                    FilterChip(
                        selected = state.selectedTab == tab && state.selectedTagId == null,
                        onClick = { viewModel.selectTab(tab) },
                        label = { Text(tab.label) }
                    )
                }
                items(state.tags, key = { it.id }) { tag ->
                    var tagMenuExpanded by remember(tag.id) { mutableStateOf(false) }
                    val selected = state.selectedTagId == tag.id
                    Box {
                        Surface(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(
                                    onClick = { viewModel.selectTag(tag.id) },
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        tagMenuExpanded = true
                                    }
                                ),
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            border = if (selected) {
                                null
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(tag.colorHex))
                                )
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = tagMenuExpanded,
                            onDismissRequest = { tagMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Delete tag", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    tagMenuExpanded = false
                                    viewModel.requestDeleteTag(tag)
                                }
                            )
                        }
                    }
                }
                item {
                    FilterChip(
                        selected = false,
                        onClick = { showCreateTagDialog = true },
                        label = {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "New Tag",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }

            // Search bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Search") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // Sort Row: Name | Type | Time | Size (with ↓ / ↑ on active sort)
            DocumentSortBar(
                activeSort = state.sortOrder,
                reversed = state.sortReversed,
                onSelectSort = viewModel::selectSortOrder,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )

            // Document Grid or Empty State
            if (state.documents.isEmpty()) {
                EmptyLibraryState(
                    hasQuery = state.searchQuery.isNotBlank(),
                    onBrowseDevice = onBrowseDevice,
                    onScan = onStartScan
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 340.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.documents, key = { it.id }) { record ->
                        DocumentCard(
                            record = record,
                            showPreview = state.showPreviews,
                            deleteFileOnRemove = state.deleteFileOnRemove,
                            isAmoled = appTheme == AppThemeMode.AMOLED,
                            container = container,
                            onClick = { onOpenDocument(record.id) },
                            onToggleFavorite = { viewModel.toggleFavorite(record) },
                            onRename = { renameTargetDocument = record },
                            onManageTags = { tagAssignDocument = record },
                            onShare = {
                                val file = File(record.localPath)
                                if (file.exists()) {
                                    val mime = record.format.mimeTypes.firstOrNull() ?: "*/*"
                                    val intent = container.shareFile(file, mime)
                                    context.startActivity(Intent.createChooser(intent, "Share ${record.displayName}"))
                                }
                            },
                            onRemoveOrDelete = {
                                if (state.deleteFileOnRemove) {
                                    deleteConfirmDocument = record
                                } else {
                                    viewModel.removeOrDeleteDocument(record)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showCreateTagDialog) {
        CreateTagDialog(
            onDismiss = { showCreateTagDialog = false },
            onCreate = { name, color ->
                viewModel.createTag(name, color)
                showCreateTagDialog = false
            }
        )
    }

    // Confirmation dialog when deleting a tag assigned to more than 5 files
    state.pendingTagDelete?.let { pending ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDeletePendingTag,
            title = { Text("Delete tag \"${pending.tag.name}\"?") },
            text = {
                Text(
                    "This tag is currently applied to ${pending.documentCount} documents. " +
                        "Deleting the tag will remove it from those documents, but your files will not be deleted."
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeletePendingTag) {
                    Text("Delete Tag", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeletePendingTag) {
                    Text("Cancel")
                }
            }
        )
    }

    // Rename document dialog
    renameTargetDocument?.let { doc ->
        RenameDocumentDialog(
            currentName = doc.displayName,
            onDismiss = { renameTargetDocument = null },
            onRename = { newName ->
                viewModel.renameDocument(doc, newName)
                renameTargetDocument = null
            }
        )
    }

    // Confirmation dialog when Delete-from-Device mode is active
    deleteConfirmDocument?.let { doc ->
        AlertDialog(
            onDismissRequest = { deleteConfirmDocument = null },
            title = { Text("Delete from device?") },
            text = {
                Text(
                    "\"${doc.displayName}\" will be removed from QuickDocuments and permanently deleted from your device storage."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeOrDeleteDocument(doc)
                        deleteConfirmDocument = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmDocument = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    tagAssignDocument?.let { doc ->
        val freshDoc = state.documents.firstOrNull { it.id == doc.id } ?: doc
        AssignTagsDialog(
            document = freshDoc,
            allTags = state.tags,
            onToggleTag = { tag, assigned ->
                viewModel.toggleDocumentTag(freshDoc.id, tag.id, assigned)
            },
            onCreateTagRequested = {
                tagAssignDocument = null
                showCreateTagDialog = true
            },
            onDismiss = { tagAssignDocument = null }
        )
    }
}

@Composable
private fun PrimaryActionTile(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    isAmoled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        contentColor = contentColor,
        border = if (isAmoled) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DocumentCard(
    record: DocumentRecord,
    showPreview: Boolean,
    deleteFileOnRemove: Boolean,
    isAmoled: Boolean,
    container: AppContainer,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onManageTags: () -> Unit,
    onShare: () -> Unit,
    onRemoveOrDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val previewKey = "lib_${record.id}_${record.localPath}"
    var preview by remember(previewKey, showPreview) {
        mutableStateOf(if (showPreview) container.previewExtractor.getCached(previewKey) else null)
    }

    LaunchedEffect(previewKey, showPreview) {
        if (showPreview && preview == null) {
            preview = container.previewExtractor.loadPreviewForFile(
                cacheKey = previewKey,
                filePath = record.localPath,
                displayName = record.displayName,
                format = record.format,
                sizeBytes = record.fileSizeBytes,
                modifiedMs = maxOf(record.lastOpenedAt, record.createdAt)
            )
        }
    }

    val badgeColor = Color(record.format.badgeColorHex)
    val dateLabel = remember(record.lastOpenedAt, record.createdAt) {
        formatCompactDate(maxOf(record.lastOpenedAt, record.createdAt))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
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
                    displayName = record.displayName,
                    format = record.format,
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
                            text = record.format.shortBadge,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = record.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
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
                            text = record.format.shortBadge,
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
                        append(formatFileSize(record.fileSizeBytes))
                        if (record.isScanned) append(" • Scan")
                    }
                    Text(
                        text = detailText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (record.tags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        record.tags.take(3).forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(tag.colorHex).copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = tag.name,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(tag.colorHex)
                                )
                            }
                        }
                    }
                }
            }

            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (record.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "Favorite",
                    tint = if (record.isFavorite) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More actions", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Manage Tags") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onManageTags()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (deleteFileOnRemove) "Delete" else "Remove",
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (deleteFileOnRemove) Icons.Default.Delete else Icons.Default.RemoveCircleOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemoveOrDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameDocumentDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit
) {
    var draft by remember(currentName) { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Document") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Document name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = draft.isNotBlank() && draft.trim() != currentName,
                onClick = { onRename(draft.trim()) }
            ) { Text("Rename") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun EmptyLibraryState(
    hasQuery: Boolean,
    onBrowseDevice: () -> Unit,
    onScan: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.Description,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (hasQuery) "No matching documents" else "No documents yet",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasQuery) {
                "Try a different filename, format badge, or OCR keyword."
            } else {
                "Tap Add above to browse or import device files, or tap Scan to capture a paper document."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!hasQuery) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onBrowseDevice) {
                    Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
                TextButton(onClick = onScan) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Scan")
                }
            }
        }
    }
}

@Composable
private fun CreateTagDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Long) -> Unit
) {
    val palette = listOf(0xFF3B82F6, 0xFF10B981, 0xFFF59E0B, 0xFFEF4444, 0xFF8B5CF6, 0xFFEC4899, 0xFF06B6D4)
    var name by remember { mutableStateOf("") }
    var selectedColor by remember { mutableLongStateOf(palette.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Tag / Collection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tag name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    palette.forEach { hex ->
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .clickable { selectedColor = hex }
                                .padding(3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selectedColor == hex) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onCreate(name.trim(), selectedColor) }
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AssignTagsDialog(
    document: DocumentRecord,
    allTags: List<TagModel>,
    onToggleTag: (TagModel, Boolean) -> Unit,
    onCreateTagRequested: () -> Unit,
    onDismiss: () -> Unit
) {
    val assignedIds = remember(document.tags) { document.tags.map { it.id }.toSet() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags for ${document.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            if (allTags.isEmpty()) {
                Text("No tags yet. Create a tag to organize documents into collections.")
            } else {
                Column {
                    allTags.forEach { tag ->
                        val checked = tag.id in assignedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleTag(tag, checked) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { onToggleTag(tag, checked) })
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(tag.colorHex))
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(tag.name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onCreateTagRequested) { Text("New Tag") }
        }
    )
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format("%.2f MB", mb)
}
