package com.meatproxy.quickdocuments.ui.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meatproxy.quickdocuments.AppContainer
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import com.meatproxy.quickdocuments.core.model.OcrPageResult
import com.meatproxy.quickdocuments.core.model.QuadCorners
import com.meatproxy.quickdocuments.core.model.ScanExportFormat
import com.meatproxy.quickdocuments.core.model.ScanPage
import com.meatproxy.quickdocuments.core.scanner.vision.ImageEnhancer
import com.meatproxy.quickdocuments.core.scanner.vision.PerspectiveWarper
import com.meatproxy.quickdocuments.core.scanner.vision.QuadDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ExportOutcome(
    val documentId: Long?,
    val primaryFile: File,
    val format: ScanExportFormat,
    val pageFilesCount: Int
)

data class ScannerUiState(
    val pages: List<ScanPage> = emptyList(),
    val activePageIndex: Int = 0,
    val documentTitle: String = defaultScanName(),
    val isProcessingPage: Boolean = false,
    val isRunningOcr: Boolean = false,
    val ocrProgressText: String = "",
    val isExporting: Boolean = false,
    val exportOutcome: ExportOutcome? = null,
    val errorMessage: String? = null
)

private fun defaultScanName(): String {
    val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
    return "Scan_$stamp"
}

class ScannerViewModel(
    private val container: AppContainer
) : ViewModel() {
    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    val quadDetector: QuadDetector
        get() = container.quadDetector
    private val sessionDir: File = File(container.appContext.cacheDir, "scan_session_${System.currentTimeMillis()}").apply {
        mkdirs()
    }

    fun addCapturedPhoto(rawFile: File, autoCrop: Boolean = true, liveDetectedQuad: QuadCorners? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessingPage = true, errorMessage = null) }
            val prefs = container.preferencesRepository.preferences.first()
            val page = withContext(Dispatchers.Default) {
                val uprightFile = normalizeExifOrientation(rawFile)
                val corners = if (!autoCrop) {
                    QuadCorners.fullFrame()
                } else {
                    val bmp = BitmapFactory.decodeFile(uprightFile.absolutePath)
                    val detected = liveDetectedQuad
                        ?: bmp?.let { quadDetector.detectFromBitmap(it) }
                        ?: QuadCorners.defaultInset()
                    bmp?.recycle()
                    detected
                }

                val pageId = UUID.randomUUID().toString()
                val initial = ScanPage(
                    id = pageId,
                    rawImagePath = uprightFile.absolutePath,
                    corners = corners,
                    rotationDegrees = 0,
                    filter = prefs.defaultScanFilter
                )
                val enhancedFile = renderEnhancedPage(initial)
                initial.copy(enhancedImagePath = enhancedFile?.absolutePath)
            }
            _uiState.update { state ->
                val updated = state.pages + page
                state.copy(
                    pages = updated,
                    activePageIndex = updated.lastIndex,
                    isProcessingPage = false
                )
            }
        }
    }

    private fun normalizeExifOrientation(file: File): File {
        val orientation = runCatching {
            android.media.ExifInterface(file.absolutePath).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

        val degrees = when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return file
        }

        val src = BitmapFactory.decodeFile(file.absolutePath) ?: return file
        val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src) src.recycle()

        val uprightFile = File(sessionDir, "upright_${System.currentTimeMillis()}.jpg")
        return try {
            FileOutputStream(uprightFile).use { fos ->
                rotated.compress(Bitmap.CompressFormat.JPEG, 94, fos)
            }
            uprightFile
        } finally {
            rotated.recycle()
        }
    }

    fun importPhotoUri(uri: Uri, autoCrop: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessingPage = true, errorMessage = null) }
            val rawFile = withContext(Dispatchers.IO) {
                val target = File(sessionDir, "import_${System.currentTimeMillis()}.jpg")
                container.appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                target
            }
            if (rawFile.exists() && rawFile.length() > 0L) {
                addCapturedPhoto(rawFile, autoCrop = autoCrop, liveDetectedQuad = null)
            } else {
                _uiState.update { it.copy(isProcessingPage = false, errorMessage = "Unable to import selected image") }
            }
        }
    }

    fun selectPage(index: Int) {
        _uiState.update { state ->
            if (index in state.pages.indices) state.copy(activePageIndex = index) else state
        }
    }

    fun updateActiveCorners(corners: QuadCorners) {
        updateActivePage { it.copy(corners = corners) }
    }

    fun rotateActivePage(deltaDegrees: Int = 90, currentCornersOverride: QuadCorners? = null) {
        val steps = (((deltaDegrees % 360) + 360) % 360) / 90
        if (steps == 0) return
        viewModelScope.launch {
            val state = _uiState.value
            val idx = state.activePageIndex
            val page = state.pages.getOrNull(idx) ?: return@launch
            _uiState.update { it.copy(isProcessingPage = true) }

            val rotatedPage = withContext(Dispatchers.Default) {
                val rotatedRawPath = rotateImageFileOnDisk(page.rawImagePath, (steps * 90).toFloat())
                    ?: page.rawImagePath
                var rotatedCorners = currentCornersOverride ?: page.corners
                repeat(steps) { rotatedCorners = rotatedCorners.rotatedClockwise90() }
                val updated = page.copy(
                    rawImagePath = rotatedRawPath,
                    corners = rotatedCorners,
                    rotationDegrees = 0,
                    ocrResult = null
                )
                val enhanced = renderEnhancedPage(updated)
                updated.copy(enhancedImagePath = enhanced?.absolutePath)
            }

            _uiState.update { latest ->
                if (idx !in latest.pages.indices) return@update latest.copy(isProcessingPage = false)
                val copy = latest.pages.toMutableList()
                copy[idx] = rotatedPage
                latest.copy(pages = copy, isProcessingPage = false)
            }
        }
    }

    private fun rotateImageFileOnDisk(path: String, degrees: Float): String? {
        val src = BitmapFactory.decodeFile(path) ?: return null
        val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src) src.recycle()
        val outFile = File(sessionDir, "raw_rot_${System.currentTimeMillis()}.jpg")
        return try {
            FileOutputStream(outFile).use { fos ->
                rotated.compress(Bitmap.CompressFormat.JPEG, 94, fos)
            }
            outFile.absolutePath
        } finally {
            rotated.recycle()
        }
    }

    fun setActiveFilter(filter: EnhancementFilter) {
        updateActivePage { it.copy(filter = filter) }
    }

    fun deletePage(index: Int) {
        _uiState.update { state ->
            if (index !in state.pages.indices) return@update state
            val updated = state.pages.toMutableList().also { it.removeAt(index) }
            state.copy(
                pages = updated,
                activePageIndex = updated.lastIndex.coerceAtLeast(0)
            )
        }
    }

    fun movePage(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            if (fromIndex !in state.pages.indices || toIndex !in state.pages.indices) return@update state
            val list = state.pages.toMutableList()
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            state.copy(pages = list, activePageIndex = toIndex)
        }
    }

    fun updateDocumentTitle(title: String) {
        _uiState.update { it.copy(documentTitle = title) }
    }

    fun updatePageOcrText(pageIndex: Int, editedText: String) {
        _uiState.update { state ->
            val page = state.pages.getOrNull(pageIndex) ?: return@update state
            val existing = page.ocrResult
            val updatedOcr = existing?.copy(fullText = editedText)
                ?: OcrPageResult(fullText = editedText, words = emptyList(), language = "eng")
            val list = state.pages.toMutableList()
            list[pageIndex] = page.copy(ocrResult = updatedOcr)
            state.copy(pages = list)
        }
    }

    fun runOcrAllPages() {
        viewModelScope.launch {
            val pagesSnapshot = _uiState.value.pages
            if (pagesSnapshot.isEmpty()) return@launch
            val prefs = container.preferencesRepository.preferences.first()
            _uiState.update { it.copy(isRunningOcr = true, ocrProgressText = "Preparing OCR...", errorMessage = null) }

            val updatedPages = pagesSnapshot.toMutableList()
            for (i in updatedPages.indices) {
                val page = updatedPages[i]
                _uiState.update { it.copy(ocrProgressText = "Recognizing text on page ${i + 1} of ${updatedPages.size}...") }
                val path = page.enhancedImagePath ?: page.rawImagePath
                val result = runCatching {
                    val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }
                        ?: error("Failed to decode scan page ${i + 1}")
                    try {
                        container.ocrEngine.recognize(bmp, prefs.ocrLanguages)
                    } finally {
                        bmp.recycle()
                    }
                }
                result.onSuccess { ocr ->
                    updatedPages[i] = page.copy(ocrResult = ocr)
                    _uiState.update { it.copy(pages = updatedPages.toList()) }
                }.onFailure { err ->
                    _uiState.update { it.copy(errorMessage = "OCR failed on page ${i + 1}: ${err.message}") }
                }
            }

            _uiState.update { it.copy(isRunningOcr = false, ocrProgressText = "") }
        }
    }

    fun exportScan(format: ScanExportFormat) {
        viewModelScope.launch {
            val current = _uiState.value
            if (current.pages.isEmpty()) return@launch

            _uiState.update { it.copy(isExporting = true, errorMessage = null, exportOutcome = null) }
            val prefs = container.preferencesRepository.preferences.first()

            // Auto-run OCR if format needs text and any page lacks OCR yet
            var pagesForExport = current.pages
            if (format.requiresOcr && pagesForExport.any { it.ocrResult == null }) {
                _uiState.update { it.copy(isRunningOcr = true, ocrProgressText = "Running offline OCR before export...") }
                val mutable = pagesForExport.toMutableList()
                for (i in mutable.indices) {
                    if (mutable[i].ocrResult != null) continue
                    val path = mutable[i].enhancedImagePath ?: mutable[i].rawImagePath
                    runCatching {
                        val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }
                        if (bmp != null) {
                            try {
                                val ocr = container.ocrEngine.recognize(bmp, prefs.ocrLanguages)
                                mutable[i] = mutable[i].copy(ocrResult = ocr)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
                pagesForExport = mutable.toList()
                _uiState.update { it.copy(pages = pagesForExport, isRunningOcr = false, ocrProgressText = "") }
            }

            runCatching {
                val exported = container.scanExporter.export(
                    pages = pagesForExport,
                    baseName = current.documentTitle,
                    format = format,
                    outputDir = container.scansDir,
                    jpegQuality = prefs.jpegQuality
                )

                val docFormat: DocumentFormat? = when (format) {
                    ScanExportFormat.SEARCHABLE_PDF, ScanExportFormat.IMAGE_PDF -> DocumentFormat.PDF
                    ScanExportFormat.ODT -> DocumentFormat.ODT
                    ScanExportFormat.DOCX -> DocumentFormat.DOCX
                    ScanExportFormat.MARKDOWN -> DocumentFormat.MARKDOWN
                    ScanExportFormat.TXT -> DocumentFormat.PLAIN_TEXT
                    ScanExportFormat.PNG_IMAGES, ScanExportFormat.JPEG_IMAGES -> null
                }

                val registeredId = if (docFormat != null) {
                    container.libraryRepository.registerDocument(
                        uri = Uri.fromFile(exported.primaryFile).toString(),
                        localPath = exported.primaryFile.absolutePath,
                        displayName = exported.primaryFile.name,
                        format = docFormat,
                        fileSizeBytes = exported.primaryFile.length(),
                        pageCount = pagesForExport.size,
                        isScanned = true,
                        ocrSnippet = exported.ocrSnippet
                    )
                } else {
                    null
                }

                ExportOutcome(
                    documentId = registeredId,
                    primaryFile = exported.primaryFile,
                    format = format,
                    pageFilesCount = exported.files.size
                )
            }.onSuccess { outcome ->
                _uiState.update { it.copy(isExporting = false, exportOutcome = outcome) }
            }.onFailure { err ->
                _uiState.update { it.copy(isExporting = false, errorMessage = err.message ?: "Export failed") }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun createCaptureTempFile(): File = File(sessionDir, "raw_${System.currentTimeMillis()}.jpg")

    private fun updateActivePage(transform: (ScanPage) -> ScanPage) {
        viewModelScope.launch {
            val state = _uiState.value
            val idx = state.activePageIndex
            val page = state.pages.getOrNull(idx) ?: return@launch
            val mutated = transform(page).copy(ocrResult = null)
            _uiState.update { it.copy(isProcessingPage = true) }

            val enhanced = withContext(Dispatchers.Default) {
                renderEnhancedPage(mutated)
            }
            _uiState.update { latest ->
                if (idx !in latest.pages.indices) return@update latest.copy(isProcessingPage = false)
                val copy = latest.pages.toMutableList()
                copy[idx] = mutated.copy(enhancedImagePath = enhanced?.absolutePath)
                latest.copy(pages = copy, isProcessingPage = false)
            }
        }
    }

    private fun renderEnhancedPage(page: ScanPage): File? {
        val rawBitmap = BitmapFactory.decodeFile(page.rawImagePath) ?: return null
        val warped = try {
            PerspectiveWarper.warp(
                source = rawBitmap,
                corners = page.corners,
                rotationDegrees = page.rotationDegrees
            )
        } finally {
            rawBitmap.recycle()
        }

        val enhanced = try {
            ImageEnhancer.applyFilter(warped, page.filter)
        } finally {
            warped.recycle()
        }

        val outFile = File(sessionDir, "enh_${page.id}_${System.currentTimeMillis()}.jpg")
        return try {
            FileOutputStream(outFile).use { fos ->
                enhanced.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            outFile
        } finally {
            enhanced.recycle()
        }
    }

    override fun onCleared() {
        super.onCleared()
        container.ocrEngine.cancel()
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ScannerViewModel(container) as T
            }
    }
}
