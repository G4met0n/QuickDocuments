package com.meatproxy.quickdocuments.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.DeviceAccessMode
import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import com.meatproxy.quickdocuments.core.model.ReaderThemeMode
import com.meatproxy.quickdocuments.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.quickDocsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quickdocuments_preferences"
)

class PreferencesRepository(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.quickDocsDataStore)

    val preferences: Flow<UserPreferences> = dataStore.data.map { prefs ->
        UserPreferences(
            appTheme = prefs[KEY_APP_THEME]?.let { name ->
                runCatching { AppThemeMode.valueOf(name) }.getOrNull()
            } ?: AppThemeMode.BLACK,
            readerTheme = prefs[KEY_READER_THEME]?.let { name ->
                runCatching { ReaderThemeMode.valueOf(name) }.getOrNull()
            } ?: ReaderThemeMode.FOLLOW_APP,
            readerFontScale = (prefs[KEY_FONT_SCALE] ?: 1.0f).coerceIn(0.75f, 2.0f),
            showLineNumbers = prefs[KEY_LINE_NUMBERS] ?: true,
            defaultScanFilter = prefs[KEY_SCAN_FILTER]?.let { name ->
                runCatching { EnhancementFilter.valueOf(name) }.getOrNull()
            } ?: EnhancementFilter.MAGIC_CLEAN,
            jpegQuality = (prefs[KEY_JPEG_QUALITY] ?: 88).coerceIn(50, 100),
            autoOcrOnExport = prefs[KEY_AUTO_OCR] ?: true,
            ocrLanguages = prefs[KEY_OCR_LANGUAGES]?.ifBlank { "eng" } ?: "eng",
            deviceAccessMode = prefs[KEY_DEVICE_ACCESS_MODE]?.let { name ->
                runCatching { DeviceAccessMode.valueOf(name) }.getOrNull()
            } ?: DeviceAccessMode.ALL_FILES,
            deviceSearchMaxFiles = (prefs[KEY_DEVICE_MAX_FILES] ?: 150).coerceIn(25, 1000),
            deviceSearchShowPreviews = prefs[KEY_DEVICE_SHOW_PREVIEWS] ?: true,
            deviceSearchSortOrder = parseSortOrder(prefs[KEY_DEVICE_SORT_ORDER]),
            librarySortOrder = parseSortOrder(prefs[KEY_LIBRARY_SORT_ORDER]),
            deleteFileOnRemove = prefs[KEY_DELETE_FILE_ON_REMOVE] ?: false,
            deviceSearchFolderUri = prefs[KEY_DEVICE_FOLDER_URI]?.ifBlank { null }
        )
    }

    private fun parseSortOrder(raw: String?): DeviceFileSortOrder {
        if (raw.isNullOrBlank()) return DeviceFileSortOrder.TIME
        if (raw == "NEWEST") return DeviceFileSortOrder.TIME
        return runCatching { DeviceFileSortOrder.valueOf(raw) }.getOrDefault(DeviceFileSortOrder.TIME)
    }

    suspend fun setAppTheme(mode: AppThemeMode) {
        dataStore.edit { it[KEY_APP_THEME] = mode.name }
    }

    suspend fun setReaderTheme(mode: ReaderThemeMode) {
        dataStore.edit { it[KEY_READER_THEME] = mode.name }
    }

    suspend fun setReaderFontScale(scale: Float) {
        dataStore.edit { it[KEY_FONT_SCALE] = scale.coerceIn(0.75f, 2.0f) }
    }

    suspend fun setShowLineNumbers(show: Boolean) {
        dataStore.edit { it[KEY_LINE_NUMBERS] = show }
    }

    suspend fun setDefaultScanFilter(filter: EnhancementFilter) {
        dataStore.edit { it[KEY_SCAN_FILTER] = filter.name }
    }

    suspend fun setJpegQuality(quality: Int) {
        dataStore.edit { it[KEY_JPEG_QUALITY] = quality.coerceIn(50, 100) }
    }

    suspend fun setAutoOcrOnExport(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_OCR] = enabled }
    }

    suspend fun setOcrLanguages(languages: String) {
        dataStore.edit { it[KEY_OCR_LANGUAGES] = languages.ifBlank { "eng" } }
    }

    suspend fun setDeviceAccessMode(mode: DeviceAccessMode) {
        dataStore.edit { it[KEY_DEVICE_ACCESS_MODE] = mode.name }
    }

    suspend fun setDeviceSearchMaxFiles(maxFiles: Int) {
        dataStore.edit { it[KEY_DEVICE_MAX_FILES] = maxFiles.coerceIn(25, 1000) }
    }

    suspend fun setDeviceSearchShowPreviews(show: Boolean) {
        dataStore.edit { it[KEY_DEVICE_SHOW_PREVIEWS] = show }
    }

    suspend fun setDeviceSearchSortOrder(order: DeviceFileSortOrder) {
        dataStore.edit { it[KEY_DEVICE_SORT_ORDER] = order.name }
    }

    suspend fun setLibrarySortOrder(order: DeviceFileSortOrder) {
        dataStore.edit { it[KEY_LIBRARY_SORT_ORDER] = order.name }
    }

    suspend fun setDeleteFileOnRemove(deleteFromSystem: Boolean) {
        dataStore.edit { it[KEY_DELETE_FILE_ON_REMOVE] = deleteFromSystem }
    }

    suspend fun setDeviceSearchFolderUri(uri: String?) {
        dataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(KEY_DEVICE_FOLDER_URI)
            else prefs[KEY_DEVICE_FOLDER_URI] = uri
        }
    }

    companion object {
        private val KEY_APP_THEME = stringPreferencesKey("app_theme")
        private val KEY_READER_THEME = stringPreferencesKey("reader_theme")
        private val KEY_FONT_SCALE = floatPreferencesKey("reader_font_scale")
        private val KEY_LINE_NUMBERS = booleanPreferencesKey("show_line_numbers")
        private val KEY_SCAN_FILTER = stringPreferencesKey("default_scan_filter")
        private val KEY_JPEG_QUALITY = intPreferencesKey("jpeg_quality")
        private val KEY_AUTO_OCR = booleanPreferencesKey("auto_ocr_on_export")
        private val KEY_OCR_LANGUAGES = stringPreferencesKey("ocr_languages")
        private val KEY_DEVICE_ACCESS_MODE = stringPreferencesKey("device_access_mode")
        private val KEY_DEVICE_MAX_FILES = intPreferencesKey("device_search_max_files")
        private val KEY_DEVICE_SHOW_PREVIEWS = booleanPreferencesKey("device_search_show_previews")
        private val KEY_DEVICE_SORT_ORDER = stringPreferencesKey("device_search_sort_order")
        private val KEY_LIBRARY_SORT_ORDER = stringPreferencesKey("library_sort_order")
        private val KEY_DELETE_FILE_ON_REMOVE = booleanPreferencesKey("delete_file_on_remove")
        private val KEY_DEVICE_FOLDER_URI = stringPreferencesKey("device_search_folder_uri")
    }
}
