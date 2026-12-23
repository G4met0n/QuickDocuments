package com.meatproxy.quickdocuments.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.quickdocuments.core.engine.parsers.DocxParser
import com.meatproxy.quickdocuments.core.engine.parsers.MarkdownParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdtParser
import com.meatproxy.quickdocuments.core.model.EnhancementFilter
import com.meatproxy.quickdocuments.core.model.OcrPageResult
import com.meatproxy.quickdocuments.core.model.OcrWordBox
import com.meatproxy.quickdocuments.core.model.ScanExportFormat
import com.meatproxy.quickdocuments.core.model.ScanPage
import com.meatproxy.quickdocuments.core.scanner.export.ScanExporter
import com.meatproxy.quickdocuments.core.scanner.vision.ImageEnhancer
import com.meatproxy.quickdocuments.core.scanner.vision.QuadDetector
import com.meatproxy.quickdocuments.core.scanner.vision.QuadSmoother
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScannerVisionAndExportRoundTripTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun initPdfBox() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PDFBoxResourceLoader.init(context)
    }

    @Test
    fun quadDetectorFindsDocumentRectangleAndSmootherStabilizes() {
        val w = 200
        val h = 240
        val luma = ByteArray(w * h) { 20.toByte() } // Dark desk background
        for (y in 40 until 200) {
            for (x in 30 until 170) {
                luma[y * w + x] = 240.toByte() // Bright white paper page
            }
        }

        val detector = QuadDetector()
        val quad = detector.detectFromLuma(luma, w, h)
        assertNotNull("Expected QuadDetector to locate the white page rectangle", quad)
        assertTrue(quad!!.isConvex())
        assertTrue("Area should be close to 0.466, got ${quad.area()}", quad.area() in 0.35f..0.60f)

        val smoother = QuadSmoother()
        repeat(5) { smoother.update(quad) }
        assertTrue(smoother.stableFrameCount >= 4)
    }

    @Test
    fun quadDetectorIgnoresDeskClutterAndHandlesWhiteOnWhite() {
        val detector = QuadDetector()

        // 1. Cluttered desk (like user's photo): wood desk (140), dark gadgets on left (20), bright bar at top (230),
        // and actual white paper in the middle: x in [75..155], y in [75..185] (area ~ 0.183)
        val w = 220
        val h = 260
        val cluttered = ByteArray(w * h) { 140.toByte() }
        // Bright object along top edge
        for (y in 0 until 24) for (x in 10 until 210) cluttered[y * w + x] = 230.toByte()
        // Dark clutter on left side
        for (y in 40 until 210) for (x in 0 until 35) cluttered[y * w + x] = 25.toByte()
        // Actual paper in center
        for (y in 75 until 185) for (x in 75 until 155) cluttered[y * w + x] = 235.toByte()

        val deskQuad = detector.detectFromLuma(cluttered, w, h)
        assertNotNull("Expected QuadDetector to find paper on cluttered desk", deskQuad)
        assertTrue(
            "Paper topLeft should be near (0.34, 0.29), got ${deskQuad!!.topLeft}",
            deskQuad.topLeft.x in 0.25f..0.42f && deskQuad.topLeft.y in 0.20f..0.38f
        )
        assertTrue(
            "Paper bottomRight should be near (0.70, 0.71), got ${deskQuad.bottomRight}",
            deskQuad.bottomRight.x in 0.62f..0.80f && deskQuad.bottomRight.y in 0.62f..0.80f
        )

        // 2. Low-contrast white paper (242) on white table (228) with subtle 1px edge shadow (198)
        val whiteOnWhite = ByteArray(w * h) { 228.toByte() }
        for (y in 55 until 205) {
            for (x in 45 until 175) {
                val isBorder = (y == 55 || y == 204 || x == 45 || x == 174)
                whiteOnWhite[y * w + x] = (if (isBorder) 198 else 242).toByte()
            }
        }
        val lowContrastQuad = detector.detectFromLuma(whiteOnWhite, w, h)
        assertNotNull("Expected QuadDetector to detect white paper on white table", lowContrastQuad)
        assertTrue(
            "White-on-white quad area should be near 0.34, got ${lowContrastQuad!!.area()}",
            lowContrastQuad.area() in 0.25f..0.45f
        )
    }

    @Test
    fun quadDetectorFindsRealPaperWhenSamplePresent() {
        val sampleDir = File("/home/antigravity/upload/f5bdb7ec-603b-41db-af25-ce17a7e2d0dc")
        if (!sampleDir.exists()) return
        val detector = QuadDetector()

        val samples = listOf(
            "Screenshot_2026-12-23-10-46-23-451_com.meatproxy.quickdocuments-i71uqr.jpg",
            "Screenshot_2026-12-23-10-46-19-152_com.meatproxy.quickdocuments-p6qbak.jpg",
            "Screenshot_2026-12-23-10-46-17-282_com.meatproxy.quickdocuments-9xsda9.jpg"
        )
        for (name in samples) {
            val sampleFile = File(sampleDir, name)
            if (!sampleFile.exists()) continue
            val full = android.graphics.BitmapFactory.decodeFile(sampleFile.absolutePath) ?: continue
            // Crop to the camera preview area above the bottom shutter bar (y in 8%..82%)
            val previewCrop = Bitmap.createBitmap(
                full,
                0,
                (full.height * 0.08f).toInt(),
                full.width,
                (full.height * 0.74f).toInt()
            )
            full.recycle()
            val detected = detector.detectFromBitmap(previewCrop)
            previewCrop.recycle()
            assertNotNull("Expected QuadDetector to detect paper in $name", detected)
            assertTrue(
                "Detected quad in $name should be valid document region, got $detected (area=${detected!!.area()})",
                detected.isConvex() && detected.area() in 0.12f..0.75f
            )
        }
    }

    @Test
    fun imageEnhancerProducesCleanOutputForAllFilters() {
        val w = 120
        val h = 120
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // Simulate shadowed warm paper with dark ink bar
        val srcPixels = IntArray(w * h) { Color.rgb(175, 165, 140) }
        for (y in 50 until 65) {
            for (x in 30 until 90) {
                srcPixels[y * w + x] = Color.rgb(25, 25, 25)
            }
        }
        bmp.setPixels(srcPixels, 0, w, 0, 0, w, h)

        val magic = ImageEnhancer.applyFilter(bmp, EnhancementFilter.MAGIC_CLEAN)
        val gray = ImageEnhancer.applyFilter(bmp, EnhancementFilter.GRAYSCALE)
        val bw = ImageEnhancer.applyFilter(bmp, EnhancementFilter.BLACK_AND_WHITE)

        // Verify paper corner became bright in Magic Clean
        val magicCorner = magic.getPixel(5, 5)
        assertTrue("Expected bright white paper corner, got red=${Color.red(magicCorner)}", Color.red(magicCorner) > 210)

        // Verify B&W binarization produces only pure black or pure white pixels
        val bwPixels = IntArray(bw.width * bw.height)
        bw.getPixels(bwPixels, 0, bw.width, 0, 0, bw.width, bw.height)
        assertTrue(bwPixels.all { it == Color.BLACK || it == Color.WHITE })
        assertTrue(bwPixels.any { it == Color.BLACK })
        assertTrue(bwPixels.any { it == Color.WHITE })

        // Verify Grayscale has equal RGB channels
        val grayPx = gray.getPixel(5, 5)
        assertEquals(Color.red(grayPx), Color.green(grayPx))
        assertEquals(Color.green(grayPx), Color.blue(grayPx))

        bmp.recycle()
        magic.recycle()
        gray.recycle()
        bw.recycle()
    }

    @Test
    fun exporterRoundTripsSearchablePdfOdtDocxMarkdownTxtAndImages() = runTest {
        val pageImg = File(tempFolder.root, "scan_p1.jpg")
        val bmp = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val whitePixels = IntArray(300 * 400) { Color.WHITE }
        bmp.setPixels(whitePixels, 0, 300, 0, 0, 300, 400)
        FileOutputStream(pageImg).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()

        val ocr = OcrPageResult(
            fullText = "QuickDocuments Offline Scanner\n\nSecond paragraph from paper.",
            words = listOf(
                OcrWordBox("QuickDocuments", 96f, 20, 40, 160, 68, 300, 400),
                OcrWordBox("Offline", 94f, 170, 40, 230, 68, 300, 400),
                OcrWordBox("Scanner", 95f, 235, 40, 290, 68, 300, 400)
            ),
            language = "eng"
        )
        val pages = listOf(
            ScanPage(
                id = "p1",
                rawImagePath = pageImg.absolutePath,
                enhancedImagePath = pageImg.absolutePath,
                ocrResult = ocr
            )
        )

        val exporter = ScanExporter()
        val outDir = tempFolder.newFolder("exports")

        // 1. Searchable PDF round-trip via PdfBox text extraction + search highlight coordinates
        val pdfRes = exporter.export(pages, "Invoice", ScanExportFormat.SEARCHABLE_PDF, outDir)
        assertTrue(pdfRes.primaryFile.exists() && pdfRes.primaryFile.length() > 100)
        PDDocument.load(pdfRes.primaryFile).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val extracted = PDFTextStripper().getText(doc)
            assertTrue("Expected OCR text inside PDF, got: $extracted", extracted.contains("QuickDocuments"))
            assertTrue(extracted.contains("Scanner"))
        }
        val pdfHits = com.meatproxy.quickdocuments.core.engine.pdf.PdfTextAndOutlineExtractor()
            .searchPdf(pdfRes.primaryFile, "QuickDocuments")
        assertTrue("Expected PDF search hit", pdfHits.isNotEmpty())
        assertTrue("Expected non-empty PDF highlight rects", pdfHits.first().highlightRects.isNotEmpty())
        val rect = pdfHits.first().highlightRects.first()
        assertTrue(rect.left in 0f..1f && rect.right in rect.left..1f && rect.top in 0f..1f && rect.bottom in rect.top..1f)

        // Verify QuadCorners 90-degree clockwise rotation returns to original after 4 rotations
        val origQuad = com.meatproxy.quickdocuments.core.model.QuadCorners(
            topLeft = com.meatproxy.quickdocuments.core.model.NormalizedPoint(0.1f, 0.2f),
            topRight = com.meatproxy.quickdocuments.core.model.NormalizedPoint(0.8f, 0.2f),
            bottomRight = com.meatproxy.quickdocuments.core.model.NormalizedPoint(0.85f, 0.9f),
            bottomLeft = com.meatproxy.quickdocuments.core.model.NormalizedPoint(0.15f, 0.85f)
        )
        val rot1 = origQuad.rotatedClockwise90()
        assertEquals(0.15f, rot1.topLeft.x, 1e-4f)
        assertEquals(0.15f, rot1.topLeft.y, 1e-4f)
        val rot4 = rot1.rotatedClockwise90().rotatedClockwise90().rotatedClockwise90()
        assertEquals(origQuad.topLeft.x, rot4.topLeft.x, 1e-4f)
        assertEquals(origQuad.topLeft.y, rot4.topLeft.y, 1e-4f)
        assertEquals(origQuad.bottomRight.x, rot4.bottomRight.x, 1e-4f)
        assertEquals(origQuad.bottomRight.y, rot4.bottomRight.y, 1e-4f)

        // 2. LibreOffice ODT round-trip (verify uncompressed mimetype + OdtParser readback)
        val odtRes = exporter.export(pages, "Invoice", ScanExportFormat.ODT, outDir)
        ZipFile(odtRes.primaryFile).use { zip ->
            val firstEntry = zip.entries().nextElement()
            assertEquals("mimetype", firstEntry.name)
            assertEquals(ZipEntry.STORED, firstEntry.method)
        }
        val parsedOdt = OdtParser().parse(odtRes.primaryFile, odtRes.primaryFile.name)
        assertTrue(parsedOdt.blocks.size >= 2)

        // 3. Word DOCX round-trip via DocxParser
        val docxRes = exporter.export(pages, "Invoice", ScanExportFormat.DOCX, outDir)
        val parsedDocx = DocxParser().parse(docxRes.primaryFile, docxRes.primaryFile.name)
        assertTrue(parsedDocx.blocks.size >= 2)

        // 4. Markdown & TXT round-trip
        val mdRes = exporter.export(pages, "Invoice", ScanExportFormat.MARKDOWN, outDir)
        val parsedMd = MarkdownParser().parse(mdRes.primaryFile, mdRes.primaryFile.name)
        assertEquals("Invoice", parsedMd.title)

        val txtRes = exporter.export(pages, "Invoice", ScanExportFormat.TXT, outDir)
        assertTrue(txtRes.primaryFile.readText().contains("QuickDocuments Offline Scanner"))

        // 5. PNG & JPEG image exports
        val pngRes = exporter.export(pages, "Invoice", ScanExportFormat.PNG_IMAGES, outDir)
        assertEquals(1, pngRes.files.size)
        assertTrue(pngRes.primaryFile.name.endsWith(".png") && pngRes.primaryFile.length() > 0)
    }
}
