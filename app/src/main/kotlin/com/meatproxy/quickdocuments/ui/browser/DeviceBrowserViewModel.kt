package com.meatproxy.quickdocuments.ui.browser

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.engine.BoundedDirectoryScanner
import com.meatproxy.quickdocuments.core.model.DeviceAccessMode
import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.FormatCategory
import com.meatproxy.quickdocuments.core.model.UserPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeviceBrowserUiState(
    val isScanning: Boolean = false,
    val accessMode: DeviceAccessMode = DeviceAccessMode.ALL_FILES,
    val hasPermissionOrFolder: Boolean = false,
    val folderLabel: String = "",
    val maxFilesCap: Int = 150,
    val showPreviews: Boolean = true,
    val sortOrder: DeviceFileSortOrder = DeviceFileSortOrder.TIME,
    val sortReversed: Boolean = false,
    val searchQuery: String = "",
    val selectedCategory: FormatCategory? = null,
    val allItems: List<DeviceDocumentItem> = emptyList(),
    val filteredItems: List<DeviceDocumentItem> = emptyList(),
    val totalMatched: Int = 0,
    val wasCapped: Boolean = false,
    val isOpeningFile: Boolean = false,
    val errorMessage: String? = null
)

class DeviceBrowserViewModel(
    private val container: AppContainer
) : ViewModel() {
    private val _uiState = MutableStateFlow(DeviceBrowserUiState())
    val uiState: StateFlow<DeviceBrowserUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null
    private var latestPrefs: UserPreferences = UserPreferences()

    init {
        viewModelScope.launch {
            container.preferencesRepository.preferences.collect { prefs ->
                val needsRescan = prefs.deviceAccessMode != latestPrefs.deviceAccessMode ||
                    prefs.deviceSearchMaxFiles != latestPrefs.deviceSearchMaxFiles ||
                    prefs.deviceSearchSortOrder != latestPrefs.deviceSearchSortOrder ||
                    prefs.deviceSearchFolderUri != latestPrefs.deviceSearchFolderUri ||
                    _uiState.value.allItems.isEmpty()

                latestPrefs = prefs
                _uiState.update {
                    it.copy(
                        accessMode = prefs.deviceAccessMode,
                        maxFilesCap = prefs.deviceSearchMaxFiles,
                        showPreviews = prefs.deviceSearchShowPreviews,
                        sortOrder = prefs.deviceSearchSortOrder,
                        folderLabel = DeviceDocumentScanner.formatFolderLabel(prefs.deviceSearchFolderUri)
                    )
                }
                if (needsRescan) {
                    refreshScan()
                }
            }
        }
    }

    fun refreshScan() {
        val prefs = latestPrefs
        val hasAccess = when (prefs.deviceAccessMode) {
            DeviceAccessMode.ALL_FILES -> DeviceDocumentScanner.hasAllFilesAccess(container.appContext)
            DeviceAccessMode.FOLDER_BASED -> !prefs.deviceSearchFolderUri.isNullOrBlank()
        }

        _uiState.update { it.copy(hasPermissionOrFolder = hasAccess, errorMessage = null) }
        if (!hasAccess) {
            _uiState.update { it.copy(isScanning = false, allItems = emptyList(), filteredItems = emptyList()) }
            return
        }

        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, errorMessage = null) }
            runCatching {
                when (prefs.deviceAccessMode) {
                    DeviceAccessMode.ALL_FILES -> DeviceDocumentScanner.scanAllFiles(
                        maxFiles = prefs.deviceSearchMaxFiles,
                        sortOrder = prefs.deviceSearchSortOrder
                    )
                    DeviceAccessMode.FOLDER_BASED -> DeviceDocumentScanner.scanSafFolder(
                        context = container.appContext,
                        treeUriString = prefs.deviceSearchFolderUri!!,
                        maxFiles = prefs.deviceSearchMaxFiles,
                        sortOrder = prefs.deviceSearchSortOrder
                    )
                }
            }.onSuccess { result ->
                _uiState.update { state ->
                    state.copy(
                        isScanning = false,
                        allItems = result.items,
                        filteredItems = applyFiltersAndSort(
                            items = result.items,
                            query = state.searchQuery,
                            category = state.selectedCategory,
                            sortOrder = state.sortOrder,
                            reversed = state.sortReversed
                        ),
                        totalMatched = result.totalMatched,
                        wasCapped = result.wasCapped
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isScanning = false, errorMessage = err.message ?: "Unable to scan device files")
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredItems = applyFiltersAndSort(
                    state.allItems, query, state.selectedCategory, state.sortOrder, state.sortReversed
                )
            )
        }
    }

    fun selectCategory(category: FormatCategory?) {
        _uiState.update { state ->
            val next = if (state.selectedCategory == category) null else category
            state.copy(
                selectedCategory = next,
                filteredItems = applyFiltersAndSort(
                    state.allItems, state.searchQuery, next, state.sortOrder, state.sortReversed
                )
            )
        }
    }

    fun selectSortOrder(order: DeviceFileSortOrder) {
        if (_uiState.value.sortOrder == order) {
            _uiState.update { state ->
                val nextRev = !state.sortReversed
                state.copy(
                    sortReversed = nextRev,
                    filteredItems = applyFiltersAndSort(
                        state.allItems, state.searchQuery, state.selectedCategory, order, nextRev
                    )
                )
            }
        } else {
            _uiState.update { state ->
                state.copy(
                    sortOrder = order,
                    sortReversed = false,
                    filteredItems = applyFiltersAndSort(
                        state.allItems, state.searchQuery, state.selectedCategory, order, false
                    )
                )
            }
            viewModelScope.launch {
                container.preferencesRepository.setDeviceSearchSortOrder(order)
            }
        }
    }

    fun switchAccessMode(mode: DeviceAccessMode) {
        viewModelScope.launch {
            container.preferencesRepository.setDeviceAccessMode(mode)
        }
    }

    fun onFolderSelected(treeUri: Uri) {
        runCatching {
            container.appContext.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        viewModelScope.launch {
            container.preferencesRepository.setDeviceSearchFolderUri(treeUri.toString())
            container.preferencesRepository.setDeviceAccessMode(DeviceAccessMode.FOLDER_BASED)
        }
    }

    fun openDeviceItem(item: DeviceDocumentItem, onOpened: (Long) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isOpeningFile = true, errorMessage = null) }
            container.importDeviceItem(item)
                .onSuccess { docId ->
                    _uiState.update { it.copy(isOpeningFile = false) }
                    onOpened(docId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isOpeningFile = false,
                            errorMessage = err.message ?: "Unable to open ${item.displayName}"
                        )
                    }
                }
        }
    }

    fun importDirectUri(uri: Uri, onOpened: (Long) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isOpeningFile = true, errorMessage = null) }
            container.importUri(uri)
                .onSuccess { docId ->
                    _uiState.update { it.copy(isOpeningFile = false) }
                    onOpened(docId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isOpeningFile = false,
                            errorMessage = err.message ?: "Failed to import selected file"
                        )
                    }
                }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun applyFiltersAndSort(
        items: List<DeviceDocumentItem>,
        query: String,
        category: FormatCategory?,
        sortOrder: DeviceFileSortOrder,
        reversed: Boolean
    ): List<DeviceDocumentItem> {
        val needle = query.trim().lowercase()
        val filtered = items.filter { item ->
            val matchesCat = category == null || item.format.category == category
            val matchesQuery = needle.isEmpty() ||
                item.displayName.lowercase().contains(needle) ||
                item.relativeFolder.lowercase().contains(needle) ||
                item.format.shortBadge.lowercase().contains(needle) ||
                item.format.displayName.lowercase().contains(needle)
            matchesCat && matchesQuery
        }
        val comparator = when (sortOrder) {
            DeviceFileSortOrder.TYPE -> if (reversed) {
                compareByDescending<DeviceDocumentItem> { it.format.shortBadge.lowercase() }
                    .thenBy { it.displayName.lowercase() }
            } else {
                BoundedDirectoryScanner.comparatorFor(DeviceFileSortOrder.TYPE)
            }
            else -> {
                val base = BoundedDirectoryScanner.comparatorFor(sortOrder)
                if (reversed) base.reversed() else base
            }
        }
        return filtered.sortedWith(comparator)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DeviceBrowserViewModel(container) as T
            }
    }
}
