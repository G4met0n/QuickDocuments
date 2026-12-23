package com.meatproxy.quickdocuments.ui.library

import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentRecord
import com.meatproxy.quickdocuments.core.model.TagModel
import com.meatproxy.quickdocuments.core.model.UserPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class LibraryTab(val label: String) {
    ALL("All"),
    RECENTS("Recent"),
    FAVORITES("Favs"),
    SCANS("Scans")
}

data class PendingTagDelete(
    val tag: TagModel,
    val documentCount: Int
)

data class LibraryUiState(
    val selectedTab: LibraryTab = LibraryTab.ALL,
    val selectedTagId: Long? = null,
    val searchQuery: String = "",
    val sortOrder: DeviceFileSortOrder = DeviceFileSortOrder.TIME,
    val sortReversed: Boolean = false,
    val showPreviews: Boolean = true,
    val deleteFileOnRemove: Boolean = false,
    val documents: List<DocumentRecord> = emptyList(),
    val tags: List<TagModel> = emptyList(),
    val pendingTagDelete: PendingTagDelete? = null,
    val statusMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val container: AppContainer
) : ViewModel() {
    private val selectedTab = MutableStateFlow(LibraryTab.ALL)
    private val selectedTagId = MutableStateFlow<Long?>(null)
    private val searchQuery = MutableStateFlow("")
    private val sortReversed = MutableStateFlow(false)
    private val pendingTagDelete = MutableStateFlow<PendingTagDelete?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)

    private val filteredDocuments = combine(selectedTab, selectedTagId, searchQuery) { tab, tagId, query ->
        Triple(tab, tagId, query)
    }.flatMapLatest { (tab, tagId, query) ->
        when {
            query.isNotBlank() -> container.libraryRepository.search(query)
            tagId != null -> container.libraryRepository.observeByTag(tagId)
            tab == LibraryTab.RECENTS -> container.libraryRepository.observeRecents()
            tab == LibraryTab.FAVORITES -> container.libraryRepository.observeFavorites()
            tab == LibraryTab.SCANS -> container.libraryRepository.observeScans()
            else -> container.libraryRepository.observeAll()
        }
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        selectedTab,
        selectedTagId,
        searchQuery,
        filteredDocuments,
        container.libraryRepository.observeTags(),
        container.preferencesRepository.preferences,
        sortReversed,
        pendingTagDelete,
        statusMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val tab = values[0] as LibraryTab
        val tagId = values[1] as Long?
        val query = values[2] as String
        @Suppress("UNCHECKED_CAST")
        val rawDocs = values[3] as List<DocumentRecord>
        @Suppress("UNCHECKED_CAST")
        val tags = values[4] as List<TagModel>
        val prefs = values[5] as UserPreferences
        val reversed = values[6] as Boolean
        val pendingDelete = values[7] as PendingTagDelete?
        val status = values[8] as String?

        val sortedDocs = sortDocuments(rawDocs, prefs.librarySortOrder, reversed)

        LibraryUiState(
            selectedTab = tab,
            selectedTagId = tagId,
            searchQuery = query,
            sortOrder = prefs.librarySortOrder,
            sortReversed = reversed,
            showPreviews = prefs.deviceSearchShowPreviews,
            deleteFileOnRemove = prefs.deleteFileOnRemove,
            documents = sortedDocs,
            tags = tags,
            pendingTagDelete = pendingDelete,
            statusMessage = status
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun selectTab(tab: LibraryTab) {
        selectedTab.value = tab
        selectedTagId.value = null
    }

    fun selectTag(tagId: Long?) {
        selectedTagId.value = if (selectedTagId.value == tagId) null else tagId
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun selectSortOrder(order: DeviceFileSortOrder) {
        if (uiState.value.sortOrder == order) {
            sortReversed.value = !sortReversed.value
        } else {
            sortReversed.value = false
            viewModelScope.launch {
                container.preferencesRepository.setLibrarySortOrder(order)
            }
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    fun importDocument(uri: Uri, onImported: (Long) -> Unit) {
        viewModelScope.launch {
            container.importUri(uri)
                .onSuccess { docId -> onImported(docId) }
                .onFailure { err ->
                    statusMessage.value = err.message ?: "Failed to import document"
                }
        }
    }

    fun toggleFavorite(record: DocumentRecord) {
        viewModelScope.launch {
            container.libraryRepository.toggleFavorite(record.id, !record.isFavorite)
        }
    }

    fun renameDocument(record: DocumentRecord, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean == record.displayName) return
        viewModelScope.launch {
            container.libraryRepository.renameDocument(record.id, clean)
            statusMessage.value = "Renamed to $clean"
        }
    }

    fun removeOrDeleteDocument(record: DocumentRecord) {
        val deleteFromSystem = uiState.value.deleteFileOnRemove
        viewModelScope.launch {
            container.libraryRepository.deleteDocument(record.id)
            if (deleteFromSystem) {
                val deletedOnDisk = withContext(Dispatchers.IO) {
                    deleteFileFromSystem(record)
                }
                statusMessage.value = if (deletedOnDisk) {
                    "Deleted ${record.displayName} from device"
                } else {
                    "Removed ${record.displayName} (system prevented deleting original file)"
                }
            } else {
                // Remove from QDocs only: never delete the user's file from external storage.
                // Clean up only private cached copies inside app documentsDir if applicable.
                withContext(Dispatchers.IO) {
                    val localFile = File(record.localPath)
                    val privateDocsPath = runCatching { container.documentsDir.canonicalPath }.getOrNull()
                    val localCanonical = runCatching { localFile.canonicalPath }.getOrNull()
                    if (privateDocsPath != null && localCanonical != null &&
                        localCanonical.startsWith("$privateDocsPath${File.separator}")
                    ) {
                        runCatching { localFile.delete() }
                    }
                }
                statusMessage.value = "Removed ${record.displayName} from QDocs"
            }
        }
    }

    private fun deleteFileFromSystem(record: DocumentRecord): Boolean {
        var deletedAny = false
        val localFile = File(record.localPath)
        if (localFile.exists()) {
            if (runCatching { localFile.delete() }.getOrDefault(false)) {
                deletedAny = true
            }
        }

        val uri = runCatching { Uri.parse(record.uri) }.getOrNull()
        if (uri != null) {
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path
                    if (!path.isNullOrBlank() && path != record.localPath) {
                        val f = File(path)
                        if (f.exists() && runCatching { f.delete() }.getOrDefault(false)) {
                            deletedAny = true
                        }
                    }
                }
                "content" -> {
                    val resolver = container.appContext.contentResolver
                    val docDeleted = runCatching {
                        DocumentsContract.deleteDocument(resolver, uri)
                    }.getOrDefault(false)
                    if (docDeleted) {
                        deletedAny = true
                    } else {
                        val rows = runCatching { resolver.delete(uri, null, null) }.getOrDefault(0)
                        if (rows > 0) deletedAny = true
                    }
                }
            }
        }
        return deletedAny
    }

    fun createTag(name: String, colorHex: Long) {
        viewModelScope.launch {
            container.libraryRepository.createTag(name, colorHex)
        }
    }

    fun requestDeleteTag(tag: TagModel) {
        viewModelScope.launch {
            val count = container.libraryRepository.countDocumentsWithTag(tag.id)
            if (count > 5) {
                pendingTagDelete.value = PendingTagDelete(tag = tag, documentCount = count)
            } else {
                performDeleteTag(tag)
            }
        }
    }

    fun confirmDeletePendingTag() {
        val pending = pendingTagDelete.value ?: return
        pendingTagDelete.value = null
        viewModelScope.launch {
            performDeleteTag(pending.tag)
        }
    }

    fun dismissDeletePendingTag() {
        pendingTagDelete.value = null
    }

    private suspend fun performDeleteTag(tag: TagModel) {
        if (selectedTagId.value == tag.id) selectedTagId.value = null
        container.libraryRepository.deleteTag(tag.id)
        statusMessage.value = "Deleted tag \"${tag.name}\""
    }

    fun toggleDocumentTag(documentId: Long, tagId: Long, currentlyAssigned: Boolean) {
        viewModelScope.launch {
            container.libraryRepository.toggleDocumentTag(documentId, tagId, !currentlyAssigned)
        }
    }

    private fun sortDocuments(
        docs: List<DocumentRecord>,
        order: DeviceFileSortOrder,
        reversed: Boolean
    ): List<DocumentRecord> {
        val comparator: Comparator<DocumentRecord> = when (order) {
            DeviceFileSortOrder.NAME -> {
                if (reversed) {
                    compareByDescending<DocumentRecord> { it.displayName.lowercase() }
                        .thenByDescending { maxOf(it.lastOpenedAt, it.createdAt) }
                } else {
                    compareBy<DocumentRecord> { it.displayName.lowercase() }
                        .thenByDescending { maxOf(it.lastOpenedAt, it.createdAt) }
                }
            }
            DeviceFileSortOrder.TYPE -> {
                if (reversed) {
                    compareByDescending<DocumentRecord> { it.format.shortBadge.lowercase() }
                        .thenBy { it.displayName.lowercase() }
                } else {
                    compareBy<DocumentRecord> { it.format.shortBadge.lowercase() }
                        .thenBy { it.displayName.lowercase() }
                }
            }
            DeviceFileSortOrder.TIME -> {
                if (reversed) {
                    compareBy<DocumentRecord> { maxOf(it.lastOpenedAt, it.createdAt) }
                        .thenBy { it.displayName.lowercase() }
                } else {
                    compareByDescending<DocumentRecord> { maxOf(it.lastOpenedAt, it.createdAt) }
                        .thenBy { it.displayName.lowercase() }
                }
            }
            DeviceFileSortOrder.SIZE -> {
                if (reversed) {
                    compareBy<DocumentRecord> { it.fileSizeBytes }
                        .thenBy { it.displayName.lowercase() }
                } else {
                    compareByDescending<DocumentRecord> { it.fileSizeBytes }
                        .thenBy { it.displayName.lowercase() }
                }
            }
        }
        return docs.sortedWith(comparator)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LibraryViewModel(container) as T
            }
    }
}
