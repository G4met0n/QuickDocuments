package com.meatproxy.quickdocuments.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.model.DocumentRecord
import com.meatproxy.quickdocuments.core.model.ParsedDocument
import com.meatproxy.quickdocuments.core.model.SearchMatch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class ReaderUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val record: DocumentRecord? = null,
    val document: ParsedDocument? = null,
    val searchActive: Boolean = false,
    val searchQuery: String = "",
    val searchMatches: List<SearchMatch> = emptyList(),
    val activeMatchIndex: Int = 0,
    val jumpTargetIndex: Int? = null,
    val jumpSecondaryIndex: Int? = null,
    val jumpNonce: Int = 0,
    val showRawSource: Boolean = false
)

class ReaderViewModel(
    private val container: AppContainer,
    private val documentId: Long
) : ViewModel() {
    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadDocument()
    }

    private fun loadDocument() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val record = container.libraryRepository.getById(documentId)
            if (record == null) {
                _uiState.update { it.copy(isLoading = false, error = "Document record not found") }
                return@launch
            }
            val file = File(record.localPath)
            if (!file.exists()) {
                _uiState.update { it.copy(isLoading = false, record = record, error = "File no longer exists on device") }
                return@launch
            }

            runCatching {
                container.documentParser.parse(
                    file = file,
                    displayName = record.displayName,
                    formatHint = record.format
                )
            }.onSuccess { parsed ->
                val totalCount = when (parsed) {
                    is ParsedDocument.PagedPdf -> parsed.pageCount
                    is ParsedDocument.PagedComic -> parsed.entryNames.size
                    is ParsedDocument.SlideDeck -> parsed.slides.size
                    is ParsedDocument.Spreadsheet -> parsed.sheets.size
                    else -> 0
                }
                container.libraryRepository.updateProgress(
                    id = record.id,
                    index = record.lastPositionIndex,
                    offset = record.lastPositionOffset,
                    pageCount = totalCount
                )
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        record = record,
                        document = parsed,
                        jumpTargetIndex = record.lastPositionIndex.takeIf { idx -> idx > 0 },
                        jumpNonce = it.jumpNonce + 1
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isLoading = false, record = record, error = err.message ?: "Unable to parse document")
                }
            }
        }
    }

    fun toggleSearch() {
        _uiState.update { state ->
            if (state.searchActive) {
                state.copy(searchActive = false, searchQuery = "", searchMatches = emptyList(), activeMatchIndex = 0)
            } else {
                state.copy(searchActive = true)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        val doc = _uiState.value.document ?: return
        if (query.isBlank()) {
            _uiState.update { it.copy(searchMatches = emptyList(), activeMatchIndex = 0) }
            return
        }
        searchJob = viewModelScope.launch {
            val hits = container.searchEngine.search(doc, query)
            val first = hits.firstOrNull()
            _uiState.update { state ->
                state.copy(
                    searchMatches = hits,
                    activeMatchIndex = 0,
                    jumpTargetIndex = first?.targetIndex,
                    jumpSecondaryIndex = first?.secondaryIndex,
                    jumpNonce = if (first != null) state.jumpNonce + 1 else state.jumpNonce
                )
            }
        }
    }

    fun stepSearchMatch(delta: Int) {
        val state = _uiState.value
        if (state.searchMatches.isEmpty()) return
        val nextIdx = (state.activeMatchIndex + delta + state.searchMatches.size) % state.searchMatches.size
        val match = state.searchMatches[nextIdx]
        _uiState.update {
            it.copy(
                activeMatchIndex = nextIdx,
                jumpTargetIndex = match.targetIndex,
                jumpSecondaryIndex = match.secondaryIndex,
                jumpNonce = it.jumpNonce + 1
            )
        }
    }

    fun jumpToOutlineTarget(targetIndex: Int) {
        _uiState.update {
            it.copy(
                jumpTargetIndex = targetIndex,
                jumpSecondaryIndex = targetIndex,
                jumpNonce = it.jumpNonce + 1
            )
        }
    }

    fun toggleRawSource() {
        _uiState.update { it.copy(showRawSource = !it.showRawSource) }
    }

    fun savePosition(index: Int, offset: Int = 0) {
        val rec = _uiState.value.record ?: return
        viewModelScope.launch {
            container.libraryRepository.updateProgress(rec.id, index, offset)
        }
    }

    companion object {
        fun factory(container: AppContainer, documentId: Long): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ReaderViewModel(container, documentId) as T
            }
    }
}
