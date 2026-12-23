package com.meatproxy.quickdocuments.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.BuildConfig
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.DeviceAccessMode
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import com.meatproxy.quickdocuments.core.model.ReaderThemeMode
import com.meatproxy.quickdocuments.core.model.UserPreferences
import com.meatproxy.quickdocuments.ui.browser.DeviceDocumentScanner
import com.meatproxy.quickdocuments.ui.library.formatFileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val TESSDATA_DOWNLOAD_URL = "https://github.com/tesseract-ocr/tessdata_fast"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit
) {
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var installedLanguages by remember {
        mutableStateOf(container.tessdataManager.listInstalledLanguages())
    }
    var hasAllFilesPermission by remember {
        mutableStateOf(DeviceDocumentScanner.hasAllFilesAccess(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesPermission = DeviceDocumentScanner.hasAllFilesAccess(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAllFilesPermission = granted
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                container.preferencesRepository.setDeviceSearchFolderUri(treeUri.toString())
                container.preferencesRepository.setDeviceAccessMode(DeviceAccessMode.FOLDER_BASED)
                snackbarHostState.showSnackbar("Selected folder: ${DeviceDocumentScanner.formatFolderLabel(treeUri.toString())}")
            }
        }
    }

    val tessdataPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    val fileName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment ?: "custom.traineddata"

                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure(IllegalStateException("Unable to read selected file"))
                    container.tessdataManager.importLanguagePack(fileName, stream)
                }
                result.onSuccess { lang ->
                    installedLanguages = container.tessdataManager.listInstalledLanguages()
                    snackbarHostState.showSnackbar("Imported OCR language pack: ${lang.code}")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Failed to import .traineddata pack")
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 1. App Theme: White / Black (Default) / AMOLED
                SectionHeader("Appearance")
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "App Theme",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ThemeOptionCard(
                            modifier = Modifier.weight(1f),
                            mode = AppThemeMode.WHITE,
                            swatchBg = Color(0xFFFFFFFF),
                            swatchCard = Color(0xFFE2E8F0),
                            swatchAccent = Color(0xFF1D4ED8),
                            selected = prefs.appTheme == AppThemeMode.WHITE,
                            onClick = { scope.launch { container.preferencesRepository.setAppTheme(AppThemeMode.WHITE) } }
                        )
                        ThemeOptionCard(
                            modifier = Modifier.weight(1f),
                            mode = AppThemeMode.BLACK,
                            swatchBg = Color(0xFF121216),
                            swatchCard = Color(0xFF262632),
                            swatchAccent = Color(0xFF60A5FA),
                            selected = prefs.appTheme == AppThemeMode.BLACK,
                            onClick = { scope.launch { container.preferencesRepository.setAppTheme(AppThemeMode.BLACK) } }
                        )
                        ThemeOptionCard(
                            modifier = Modifier.weight(1f),
                            mode = AppThemeMode.AMOLED,
                            swatchBg = Color(0xFF000000),
                            swatchCard = Color(0xFF0E0E12),
                            swatchAccent = Color(0xFF38BDF8),
                            selected = prefs.appTheme == AppThemeMode.AMOLED,
                            onClick = { scope.launch { container.preferencesRepository.setAppTheme(AppThemeMode.AMOLED) } }
                        )
                    }
                }

                // 2. Device File Search (All Files vs Folder-Based + Performance Limits)
                SectionHeader("Device File Search")
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Storage Access Mode", style = MaterialTheme.typography.titleMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DeviceAccessMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = prefs.deviceAccessMode == mode,
                                    onClick = { scope.launch { container.preferencesRepository.setDeviceAccessMode(mode) } },
                                    label = { Text(mode.label, maxLines = 1) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (mode == DeviceAccessMode.ALL_FILES) Icons.Default.Storage else Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }

                        Text(
                            text = prefs.deviceAccessMode.subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (prefs.deviceAccessMode == DeviceAccessMode.ALL_FILES) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (hasAllFilesPermission) "All Files Access: Granted" else "All Files Access: Not granted",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (hasAllFilesPermission) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        context.startActivity(DeviceDocumentScanner.buildAllFilesSettingsIntent(context))
                                    } else {
                                        legacyStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                                    }
                                }) {
                                    Text(if (hasAllFilesPermission) "Manage" else "Grant")
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Search Folder", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = DeviceDocumentScanner.formatFolderLabel(prefs.deviceSearchFolderUri),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                TextButton(onClick = { folderPickerLauncher.launch(null) }) {
                                    Text("Choose Folder")
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Max Files Loaded (Anti-Lag Cap)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Limits how many files are kept in memory when searching device storage.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(50, 100, 150, 300, 500).forEach { limit ->
                                    FilterChip(
                                        selected = prefs.deviceSearchMaxFiles == limit,
                                        onClick = { scope.launch { container.preferencesRepository.setDeviceSearchMaxFiles(limit) } },
                                        label = { Text("$limit", maxLines = 1) }
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Show File Previews", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = "Lazily load page thumbnails and text snippets on Main Screen & Add Screen",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.deviceSearchShowPreviews,
                                onCheckedChange = {
                                    scope.launch { container.preferencesRepository.setDeviceSearchShowPreviews(it) }
                                }
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Delete File From Device", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = if (prefs.deleteFileOnRemove) {
                                        "3-dot menu shows \"Delete\" — permanently deletes the file from your device storage."
                                    } else {
                                        "3-dot menu shows \"Remove\" — removes from QDocs only without deleting the file from storage."
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (prefs.deleteFileOnRemove) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Switch(
                                checked = prefs.deleteFileOnRemove,
                                onCheckedChange = {
                                    scope.launch { container.preferencesRepository.setDeleteFileOnRemove(it) }
                                }
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Default Sort Order", style = MaterialTheme.typography.titleMedium)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                DeviceFileSortOrder.entries.forEach { order ->
                                    FilterChip(
                                        selected = prefs.deviceSearchSortOrder == order,
                                        onClick = { scope.launch { container.preferencesRepository.setDeviceSearchSortOrder(order) } },
                                        label = { Text(order.label, maxLines = 1) }
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Reader Preferences
                SectionHeader("Reader Defaults")
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Reader Theme", style = MaterialTheme.typography.titleMedium)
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

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Default Font Scale", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "${(prefs.readerFontScale * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = prefs.readerFontScale,
                            onValueChange = { scale ->
                                scope.launch { container.preferencesRepository.setReaderFontScale(scale) }
                            },
                            valueRange = 0.75f..2.0f,
                            steps = 9
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Line Numbers in Code / Text", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = "Show gutter line numbers for JSON, XML, YAML, logs, and code",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.showLineNumbers,
                                onCheckedChange = { scope.launch { container.preferencesRepository.setShowLineNumbers(it) } }
                            )
                        }
                    }
                }

                // 4. Scanner & Offline OCR
                SectionHeader("Scanner & Offline OCR")
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Default Scan Filter", style = MaterialTheme.typography.titleMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            EnhancementFilter.entries.forEach { filter ->
                                FilterChip(
                                    selected = prefs.defaultScanFilter == filter,
                                    onClick = { scope.launch { container.preferencesRepository.setDefaultScanFilter(filter) } },
                                    label = { Text(filter.label, maxLines = 1) }
                                )
                            }
                        }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("PDF / JPEG Scan Quality", style = MaterialTheme.typography.bodyLarge)
                        Text("${prefs.jpegQuality}%", color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = prefs.jpegQuality.toFloat(),
                        onValueChange = { q ->
                            scope.launch { container.preferencesRepository.setJpegQuality(q.roundToInt()) }
                        },
                        valueRange = 60f..100f
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Offline OCR Language Packs", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Active: ${prefs.ocrLanguages} • Download .traineddata language models (e.g. ces, deu, fra) from Tesseract's official site, then tap Import.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(TESSDATA_DOWNLOAD_URL))
                                        context.startActivity(intent)
                                    }.onFailure {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("No browser app found to open download page")
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download OCR")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { tessdataPicker.launch(arrayOf("*/*")) }
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import File")
                            }
                        }
                    }

                    val activeSet = prefs.ocrLanguages.split('+').filter { it.isNotBlank() }.toSet()
                    installedLanguages.forEach { lang ->
                        val isActive = lang.code in activeSet
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val updated = if (isActive && activeSet.size > 1) {
                                        activeSet - lang.code
                                    } else {
                                        activeSet + lang.code
                                    }
                                    scope.launch {
                                        container.preferencesRepository.setOcrLanguages(updated.joinToString("+"))
                                    }
                                }
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${lang.code.uppercase()} (${lang.fileName})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    text = "${formatFileSize(lang.sizeBytes)}${if (lang.isBundled) " • Bundled" else " • Imported"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!lang.isBundled) {
                                IconButton(onClick = {
                                    container.tessdataManager.removeLanguagePack(lang.code)
                                    installedLanguages = container.tessdataManager.listInstalledLanguages()
                                    val remaining = (activeSet - lang.code).ifEmpty { setOf("eng") }
                                    scope.launch {
                                        container.preferencesRepository.setOcrLanguages(remaining.joinToString("+"))
                                    }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete language pack")
                                }
                            }
                        }
                    }
                }
            }

            // 5. About & App Version
            SectionHeader("About")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "QuickDocuments (QDocs)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "100% Offline • No Internet Permission • No Play Services",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = "Package: ${BuildConfig.APPLICATION_ID} • ${DocumentFormat.entries.size} format engines built in",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun ThemeOptionCard(
    modifier: Modifier = Modifier,
    mode: AppThemeMode,
    swatchBg: Color,
    swatchCard: Color,
    swatchAccent: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(swatchBg)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(swatchCard)
                        .align(Alignment.TopStart)
                )
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(swatchAccent)
                        .align(Alignment.BottomEnd)
                )
            }
            Text(
                text = mode.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            if (mode == AppThemeMode.BLACK) {
                Text(
                    text = "Default",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
