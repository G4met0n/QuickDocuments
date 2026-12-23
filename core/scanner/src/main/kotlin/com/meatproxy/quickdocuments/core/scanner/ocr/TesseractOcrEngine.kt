package com.meatproxy.quickdocuments.core.scanner.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.meatproxy.quickdocuments.core.model.OcrPageResult
import com.meatproxy.quickdocuments.core.model.OcrWordBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.InputStream

interface OcrEngine {
    suspend fun recognize(bitmap: Bitmap, languages: String = "eng"): OcrPageResult
    fun cancel()
}

data class InstalledOcrLanguage(
    val code: String,
    val fileName: String,
    val sizeBytes: Long,
    val isBundled: Boolean
)

class TessdataManager(
    private val context: Context
) {
    val rootDir: File = File(context.filesDir, "tesseract")
    val tessdataDir: File = File(rootDir, "tessdata")

    fun ensureDefaultLanguageInstalled(): File {
        if (!tessdataDir.exists()) tessdataDir.mkdirs()
        val engFile = File(tessdataDir, "eng.traineddata")
        if (!engFile.exists() || engFile.length() == 0L) {
            val tmpFile = File(tessdataDir, "eng.traineddata.tmp")
            runCatching {
                context.assets.open("tessdata/eng.traineddata").use { input ->
                    tmpFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (tmpFile.exists() && tmpFile.length() > 0L) {
                    tmpFile.renameTo(engFile)
                }
            }
        }
        return engFile
    }

    fun listInstalledLanguages(): List<InstalledOcrLanguage> {
        ensureDefaultLanguageInstalled()
        val files = tessdataDir.listFiles { f -> f.isFile && f.name.endsWith(".traineddata") }
            ?: return emptyList()
        return files.map { file ->
            val code = file.name.removeSuffix(".traineddata")
            InstalledOcrLanguage(
                code = code,
                fileName = file.name,
                sizeBytes = file.length(),
                isBundled = code == "eng"
            )
        }.sortedBy { it.code }
    }

    fun importLanguagePack(fileName: String, inputStream: InputStream): Result<InstalledOcrLanguage> = runCatching {
        if (!tessdataDir.exists()) tessdataDir.mkdirs()
        val cleanName = fileName.substringAfterLast('/').trim()
        require(cleanName.endsWith(".traineddata", ignoreCase = true)) {
            "File must have a .traineddata extension"
        }
        val code = cleanName.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9_-]"), "")
        require(code.isNotEmpty()) { "Invalid Tesseract language code" }

        val target = File(tessdataDir, "$code.traineddata")
        val tmp = File(tessdataDir, "$code.traineddata.tmp")
        inputStream.use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        require(tmp.length() > 10_000L) { "Imported .traineddata file appears empty or corrupt" }
        if (target.exists()) target.delete()
        tmp.renameTo(target)
        InstalledOcrLanguage(
            code = code,
            fileName = target.name,
            sizeBytes = target.length(),
            isBundled = code == "eng"
        )
    }

    fun removeLanguagePack(code: String): Boolean {
        if (code == "eng") return false
        return File(tessdataDir, "$code.traineddata").delete()
    }
}

class TesseractOcrEngine(
    private val tessdataManager: TessdataManager
) : OcrEngine, Closeable {
    private val mutex = Mutex()
    private var api: TessBaseAPI? = null
    private var initializedLang: String? = null

    override suspend fun recognize(bitmap: Bitmap, languages: String): OcrPageResult =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                tessdataManager.ensureDefaultLanguageInstalled()
                val installedCodes = tessdataManager.listInstalledLanguages().map { it.code }.toSet()
                val effectiveLang = languages.split('+')
                    .map { it.trim() }
                    .filter { it in installedCodes }
                    .joinToString("+")
                    .ifEmpty { "eng" }

                val engine = ensureEngine(effectiveLang)
                val ocrBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                    bitmap
                } else {
                    bitmap.copy(Bitmap.Config.ARGB_8888, false)
                }

                try {
                    engine.setImage(ocrBitmap)
                    val fullText = engine.utF8Text?.trim().orEmpty()
                    val words = mutableListOf<OcrWordBox>()

                    val iterator = engine.resultIterator
                    if (iterator != null) {
                        iterator.begin()
                        do {
                            val wordText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                            val rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                            val conf = iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                            if (!wordText.isNullOrEmpty() && rect != null) {
                                words += OcrWordBox(
                                    text = wordText,
                                    confidence = conf,
                                    left = rect.left,
                                    top = rect.top,
                                    right = rect.right,
                                    bottom = rect.bottom,
                                    imageWidth = ocrBitmap.width,
                                    imageHeight = ocrBitmap.height
                                )
                            }
                        } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                        iterator.delete()
                    }
                    engine.clear()

                    OcrPageResult(
                        fullText = fullText,
                        words = words,
                        language = effectiveLang
                    )
                } finally {
                    if (ocrBitmap !== bitmap) ocrBitmap.recycle()
                }
            }
        }

    override fun cancel() {
        runCatching { api?.stop() }
    }

    private fun ensureEngine(languages: String): TessBaseAPI {
        val existing = api
        if (existing != null && initializedLang == languages) return existing

        runCatching { existing?.recycle() }
        val fresh = TessBaseAPI()
        val ok = fresh.init(tessdataManager.rootDir.absolutePath, languages, TessBaseAPI.OEM_LSTM_ONLY)
        check(ok) { "Failed to initialize Tesseract OCR for language(s): $languages" }
        fresh.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        api = fresh
        initializedLang = languages
        return fresh
    }

    override fun close() {
        runCatching { api?.recycle() }
        api = null
        initializedLang = null
    }
}
