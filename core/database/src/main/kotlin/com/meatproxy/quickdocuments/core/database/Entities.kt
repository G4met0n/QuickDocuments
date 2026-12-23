package com.meatproxy.quickdocuments.core.database

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.DocumentRecord
import com.meatproxy.quickdocuments.core.model.TagModel

@Entity(
    tableName = "documents",
    indices = [
        Index(value = ["uri"], unique = true),
        Index(value = ["last_opened_at"]),
        Index(value = ["is_favorite"]),
        Index(value = ["is_scanned"])
    ]
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val uri: String,
    @ColumnInfo(name = "local_path")
    val localPath: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    val format: String,
    @ColumnInfo(name = "file_size_bytes")
    val fileSizeBytes: Long,
    @ColumnInfo(name = "page_count")
    val pageCount: Int = 0,
    @ColumnInfo(name = "is_scanned")
    val isScanned: Boolean = false,
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "last_opened_at")
    val lastOpenedAt: Long = 0L,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "last_position_index")
    val lastPositionIndex: Int = 0,
    @ColumnInfo(name = "last_position_offset")
    val lastPositionOffset: Int = 0,
    @ColumnInfo(name = "ocr_snippet")
    val ocrSnippet: String = ""
)

@Entity(
    tableName = "tags",
    indices = [Index(value = ["name"], unique = true)]
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    @ColumnInfo(name = "color_hex")
    val colorHex: Long = 0xFF3B82F6
)

@Entity(
    tableName = "document_tag_cross_ref",
    primaryKeys = ["document_id", "tag_id"],
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tag_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["tag_id"])]
)
data class DocumentTagCrossRef(
    @ColumnInfo(name = "document_id")
    val documentId: Long,
    @ColumnInfo(name = "tag_id")
    val tagId: Long
)

data class DocumentWithTags(
    @Embedded val document: DocumentEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = DocumentTagCrossRef::class,
            parentColumn = "document_id",
            entityColumn = "tag_id"
        )
    )
    val tags: List<TagEntity>
)

fun DocumentWithTags.toDomain(): DocumentRecord {
    val parsedFormat = runCatching { DocumentFormat.valueOf(document.format) }
        .getOrElse { DocumentFormat.PLAIN_TEXT }
    return DocumentRecord(
        id = document.id,
        uri = document.uri,
        localPath = document.localPath,
        displayName = document.displayName,
        format = parsedFormat,
        fileSizeBytes = document.fileSizeBytes,
        pageCount = document.pageCount,
        isScanned = document.isScanned,
        isFavorite = document.isFavorite,
        lastOpenedAt = document.lastOpenedAt,
        createdAt = document.createdAt,
        lastPositionIndex = document.lastPositionIndex,
        lastPositionOffset = document.lastPositionOffset,
        ocrSnippet = document.ocrSnippet,
        tags = tags.map { TagModel(id = it.id, name = it.name, colorHex = it.colorHex) }
    )
}
