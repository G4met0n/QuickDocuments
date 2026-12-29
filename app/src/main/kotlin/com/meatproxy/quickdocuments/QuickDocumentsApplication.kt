package com.meatproxy.quickdocuments

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.meatproxy.quickdocuments.core.database.LibraryRepository
import com.meatproxy.quickdocuments.core.database.PreferencesRepository
import com.meatproxy.quickdocuments.core.database.QuickDocumentsDatabase
import com.meatproxy.quickdocuments.core.engine.DevicePreviewExtractor
import com.meatproxy.quickdocuments.core.engine.FormatDetector
import com.meatproxy.quickdocuments.core.engine.UniversalDocumentParser
import com.meatproxy.quickdocuments.core.engine.pdf.PdfBoxInitializer
import com.meatproxy.quickdocuments.core.engine.search.DocumentSearchEngine
import com.meatproxy.quickdocuments.core.model.DeviceDocumentItem
import com.meatproxy.quickdocuments.core.scanner.export.ScanExporter
import com.meatproxy.quickdocuments.core.scanner.ocr.TessdataManager
import com.meatproxy.quickdocuments.core.scanner.ocr.TesseractOcrEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val database: QuickDocumentsDatabase = QuickDocumentsDatabase.create(appContext)
    val libraryRepository: LibraryRepository = LibraryRepository(database.documentDao())
    val preferencesRepository: PreferencesRepository = PreferencesRepository(appContext)
    val documentParser: UniversalDocumentParser = UniversalDocumentParser()
    val previewExtractor: DevicePreviewExtractor = DevicePreviewExtractor(appContext)
    val searchEngine: DocumentSearchEngine = DocumentSearchEngine()
    val tessdataManager: TessdataManager = TessdataManager(appContext)
    val ocrEngine: TesseractOcrEngine = TesseractOcrEngine(tessdataManager)
    val quadDetector: com.meatproxy.quickdocuments.core.scanner.vision.QuadDetector =
        com.meatproxy.quickdocuments.core.scanner.vision.QuadDetector(appContext)
    val scanExporter: ScanExporter = ScanExporter()

    val documentsDir: File = File(appContext.filesDir, "documents").apply { mkdirs() }
    val scansDir: File = File(appContext.filesDir, "scans").apply { mkdirs() }

    suspend fun importDeviceItem(item: DeviceDocumentItem): Result<Long> =
        withContext(Dispatchers.IO) {
            val directPath = item.filePath
            if (!directPath.isNullOrBlank()) {
                val directFile = File(directPath)
                if (directFile.exists() && directFile.canRead()) {
                    return@withContext runCatching {
                        val format = FormatDetector.detect(directFile, null, item.displayName)
                        libraryRepository.registerDocument(
                            uri = item.uriString,
                            localPath = directFile.absolutePath,
                            displayName = item.displayName,
                            format = format,
                            fileSizeBytes = directFile.length(),
                            isScanned = false
                        )
                    }
                }
            }
            importUri(Uri.parse(item.uriString))
        }

    suspend fun importUri(uri: Uri, mimeTypeHint: String? = null): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }

                val displayName = resolveDisplayName(uri) ?: "Document_${System.currentTimeMillis()}"
                val safeFileName = "${System.currentTimeMillis()}_${displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                val localCopy = File(documentsDir, safeFileName)

                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(localCopy).use { output ->
                        input.copyTo(output)
                    }
                } ?: error("Cannot read selected file")

                val detectedMime = mimeTypeHint ?: appContext.contentResolver.getType(uri)
                val format = FormatDetector.detect(localCopy, detectedMime, displayName)
                libraryRepository.registerDocument(
                    uri = uri.toString(),
                    localPath = localCopy.absolutePath,
                    displayName = displayName,
                    format = format,
                    fileSizeBytes = localCopy.length(),
                    isScanned = false
                )
            }
        }

    fun shareFile(file: File, mimeType: String): Intent {
        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}

class QuickDocumentsApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PdfBoxInitializer.ensureInitialized(this)
        container = AppContainer(this)
    }
}
