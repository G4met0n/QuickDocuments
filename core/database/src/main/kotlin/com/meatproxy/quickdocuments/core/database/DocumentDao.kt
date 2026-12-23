package com.meatproxy.quickdocuments.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Transaction
    @Query("SELECT * FROM documents ORDER BY created_at DESC")
    fun observeAll(): Flow<List<DocumentWithTags>>

    @Transaction
    @Query("SELECT * FROM documents WHERE last_opened_at > 0 ORDER BY last_opened_at DESC LIMIT 50")
    fun observeRecents(): Flow<List<DocumentWithTags>>

    @Transaction
    @Query("SELECT * FROM documents WHERE is_favorite = 1 ORDER BY last_opened_at DESC, created_at DESC")
    fun observeFavorites(): Flow<List<DocumentWithTags>>

    @Transaction
    @Query("SELECT * FROM documents WHERE is_scanned = 1 ORDER BY created_at DESC")
    fun observeScans(): Flow<List<DocumentWithTags>>

    @Transaction
    @Query(
        """
        SELECT d.* FROM documents d
        INNER JOIN document_tag_cross_ref ref ON d.id = ref.document_id
        WHERE ref.tag_id = :tagId
        ORDER BY d.created_at DESC
        """
    )
    fun observeByTag(tagId: Long): Flow<List<DocumentWithTags>>

    @Transaction
    @Query(
        """
        SELECT * FROM documents
        WHERE display_name LIKE '%' || :query || '%'
           OR format LIKE '%' || :query || '%'
           OR ocr_snippet LIKE '%' || :query || '%'
        ORDER BY last_opened_at DESC, created_at DESC
        """
    )
    fun search(query: String): Flow<List<DocumentWithTags>>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getById(id: Long): DocumentWithTags?

    @Transaction
    @Query("SELECT * FROM documents WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): DocumentWithTags?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(document: DocumentEntity): Long

    @Query("UPDATE documents SET is_favorite = :isFavorite WHERE id = :id")
    suspend fun setFavorite(id: Long, isFavorite: Boolean)

    @Query("UPDATE documents SET last_opened_at = :timestamp WHERE id = :id")
    suspend fun markOpened(id: Long, timestamp: Long)

    @Query(
        """
        UPDATE documents
        SET last_position_index = :index,
            last_position_offset = :offset,
            page_count = CASE WHEN :pageCount > 0 THEN :pageCount ELSE page_count END,
            last_opened_at = :timestamp
        WHERE id = :id
        """
    )
    suspend fun updateReadingProgress(
        id: Long,
        index: Int,
        offset: Int,
        pageCount: Int,
        timestamp: Long
    )

    @Query("UPDATE documents SET display_name = :newName WHERE id = :id")
    suspend fun renameDocument(id: Long, newName: String)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteDocument(id: Long)

    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeTags(): Flow<List<TagEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTag(tag: TagEntity): Long

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteTag(tagId: Long)

    @Query("SELECT COUNT(*) FROM document_tag_cross_ref WHERE tag_id = :tagId")
    suspend fun countDocumentsWithTag(tagId: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTagToDocument(crossRef: DocumentTagCrossRef)

    @Query("DELETE FROM document_tag_cross_ref WHERE document_id = :documentId AND tag_id = :tagId")
    suspend fun removeTagFromDocument(documentId: Long, tagId: Long)
}
