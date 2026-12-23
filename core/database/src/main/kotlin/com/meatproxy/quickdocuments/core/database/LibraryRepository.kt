package com.meatproxy.quickdocuments.core.database

import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.DocumentRecord
import com.meatproxy.quickdocuments.core.model.TagModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LibraryRepository(
    private val dao: DocumentDao
) {
    fun observeAll(): Flow<List<DocumentRecord>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observeRecents(): Flow<List<DocumentRecord>> =
        dao.observeRecents().map { list -> list.map { it.toDomain() } }

    fun observeFavorites(): Flow<List<DocumentRecord>> =
        dao.observeFavorites().map { list -> list.map { it.toDomain() } }

    fun observeScans(): Flow<List<DocumentRecord>> =
        dao.observeScans().map { list -> list.map { it.toDomain() } }

    fun observeByTag(tagId: Long): Flow<List<DocumentRecord>> =
        dao.observeByTag(tagId).map { list -> list.map { it.toDomain() } }

    fun search(query: String): Flow<List<DocumentRecord>> =
        dao.search(query.trim()).map { list -> list.map { it.toDomain() } }

    fun observeTags(): Flow<List<TagModel>> =
        dao.observeTags().map { list -> list.map { TagModel(it.id, it.name, it.colorHex) } }

    suspend fun getById(id: Long): DocumentRecord? = dao.getById(id)?.toDomain()

    suspend fun registerDocument(
        uri: String,
        localPath: String,
        displayName: String,
        format: DocumentFormat,
        fileSizeBytes: Long,
        pageCount: Int = 0,
        isScanned: Boolean = false,
        ocrSnippet: String = ""
    ): Long {
        val existing = dao.getByUri(uri)
        val now = System.currentTimeMillis()
        if (existing != null) {
            val updated = existing.document.copy(
                localPath = localPath,
                displayName = displayName,
                format = format.name,
                fileSizeBytes = fileSizeBytes,
                pageCount = if (pageCount > 0) pageCount else existing.document.pageCount,
                lastOpenedAt = now,
                ocrSnippet = if (ocrSnippet.isNotBlank()) ocrSnippet.take(1500) else existing.document.ocrSnippet
            )
            dao.upsertDocument(updated)
            return existing.document.id
        }
        return dao.upsertDocument(
            DocumentEntity(
                uri = uri,
                localPath = localPath,
                displayName = displayName,
                format = format.name,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                isScanned = isScanned,
                lastOpenedAt = now,
                createdAt = now,
                ocrSnippet = ocrSnippet.take(1500)
            )
        )
    }

    suspend fun toggleFavorite(id: Long, isFavorite: Boolean) {
        dao.setFavorite(id, isFavorite)
    }

    suspend fun updateProgress(id: Long, index: Int, offset: Int, pageCount: Int = 0) {
        dao.updateReadingProgress(
            id = id,
            index = index,
            offset = offset,
            pageCount = pageCount,
            timestamp = System.currentTimeMillis()
        )
    }

    suspend fun markOpened(id: Long) {
        dao.markOpened(id, System.currentTimeMillis())
    }

    suspend fun renameDocument(id: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isNotEmpty()) {
            dao.renameDocument(id, clean)
        }
    }

    suspend fun deleteDocument(id: Long) {
        dao.deleteDocument(id)
    }

    suspend fun createTag(name: String, colorHex: Long): Long {
        val clean = name.trim()
        if (clean.isEmpty()) return -1L
        return dao.insertTag(TagEntity(name = clean, colorHex = colorHex))
    }

    suspend fun deleteTag(tagId: Long) {
        dao.deleteTag(tagId)
    }

    suspend fun countDocumentsWithTag(tagId: Long): Int =
        dao.countDocumentsWithTag(tagId)

    suspend fun toggleDocumentTag(documentId: Long, tagId: Long, assign: Boolean) {
        if (assign) {
            dao.addTagToDocument(DocumentTagCrossRef(documentId, tagId))
        } else {
            dao.removeTagFromDocument(documentId, tagId)
        }
    }
}
