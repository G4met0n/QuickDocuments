package com.meatproxy.quickdocuments.core.model

enum class AppThemeMode(val label: String, val subtitle: String) {
    WHITE("White", "Clean light surfaces for bright environments"),
    BLACK("Black", "Default dark charcoal theme"),
    AMOLED("AMOLED", "Pure #000000 true black for OLED battery savings")
}

enum class ReaderThemeMode(val label: String) {
    FOLLOW_APP("Match App"),
    WHITE("White"),
    BLACK("Black"),
    AMOLED("AMOLED"),
    SEPIA("Sepia")
}

enum class DeviceAccessMode(val label: String, val subtitle: String) {
    ALL_FILES("All Files", "Scan Downloads, Documents & internal storage"),
    FOLDER_BASED("Folder Only", "Scan only a folder you pick (no All Files permission)")
}

enum class DeviceFileSortOrder(val label: String) {
    NAME("Name"),
    TYPE("Type"),
    TIME("Time"),
    SIZE("Size")
}

data class DeviceDocumentItem(
    val id: String,
    val uriString: String,
    val filePath: String?,
    val displayName: String,
    val relativeFolder: String,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val dateAddedOrModifiedMs: Long
)

data class UserPreferences(
    val appTheme: AppThemeMode = AppThemeMode.BLACK,
    val readerTheme: ReaderThemeMode = ReaderThemeMode.FOLLOW_APP,
    val readerFontScale: Float = 1.0f,
    val showLineNumbers: Boolean = true,
    val defaultScanFilter: EnhancementFilter = EnhancementFilter.MAGIC_CLEAN,
    val jpegQuality: Int = 88,
    val autoOcrOnExport: Boolean = true,
    val ocrLanguages: String = "eng",
    val deviceAccessMode: DeviceAccessMode = DeviceAccessMode.ALL_FILES,
    val deviceSearchMaxFiles: Int = 150,
    val deviceSearchShowPreviews: Boolean = true,
    val deviceSearchSortOrder: DeviceFileSortOrder = DeviceFileSortOrder.TIME,
    val librarySortOrder: DeviceFileSortOrder = DeviceFileSortOrder.TIME,
    val deleteFileOnRemove: Boolean = false,
    val deviceSearchFolderUri: String? = null
)

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class SearchMatch(
    val targetIndex: Int,
    val snippet: String,
    val matchStart: Int,
    val matchEnd: Int,
    val secondaryIndex: Int = 0,
    val highlightRects: List<NormalizedRect> = emptyList()
)

data class TagModel(
    val id: Long,
    val name: String,
    val colorHex: Long
)

data class DocumentRecord(
    val id: Long,
    val uri: String,
    val localPath: String,
    val displayName: String,
    val format: DocumentFormat,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val isScanned: Boolean,
    val isFavorite: Boolean,
    val lastOpenedAt: Long,
    val createdAt: Long,
    val lastPositionIndex: Int,
    val lastPositionOffset: Int,
    val ocrSnippet: String,
    val tags: List<TagModel> = emptyList()
)
