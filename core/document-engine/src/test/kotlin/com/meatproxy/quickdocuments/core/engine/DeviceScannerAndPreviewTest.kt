package com.meatproxy.quickdocuments.core.engine

import com.meatproxy.quickdocuments.core.model.DeviceFileSortOrder
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeviceScannerAndPreviewTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun boundedDirectoryScannerCapsAndSortsNewestWhileSkippingHiddenAndUnsupported() = runTest {
        val root = tempFolder.newFolder("storage")
        val downloads = File(root, "Download").apply { mkdirs() }
        val hiddenDir = File(root, ".git").apply { mkdirs() }
        val androidDir = File(root, "Android").apply { mkdirs() }

        // Create 60 supported files with monotonically increasing timestamps
        val baseTime = 1_700_000_000_000L
        for (i in 1..60) {
            val f = File(downloads, "doc_${i.toString().padStart(2, '0')}.md")
            f.writeText("# Document $i\nContent line $i")
            f.setLastModified(baseTime + i * 10_000L)
        }
        // Unsupported files & hidden files that must be skipped
        File(downloads, "video.mp4").writeText("binary")
        File(downloads, ".hidden_note.txt").writeText("hidden")
        File(hiddenDir, "config.txt").writeText("git config")
        File(androidDir, "system.xml").writeText("<sys/>")

        val newest = BoundedDirectoryScanner.scanDirectories(
            roots = listOf(downloads, root),
            baseDisplayRoot = root,
            maxFiles = 20,
            sortOrder = DeviceFileSortOrder.TIME
        )

        assertTrue(newest.wasCapped)
        assertEquals(60, newest.totalMatched)
        assertEquals(20, newest.items.size)
        assertEquals("doc_60.md", newest.items.first().displayName)
        assertEquals("doc_41.md", newest.items.last().displayName)
        assertEquals("Download", newest.items.first().relativeFolder)

        val byName = BoundedDirectoryScanner.scanDirectories(
            roots = listOf(root),
            baseDisplayRoot = root,
            maxFiles = 10,
            sortOrder = DeviceFileSortOrder.NAME
        )
        assertEquals("doc_01.md", byName.items.first().displayName)
        assertEquals("doc_10.md", byName.items.last().displayName)
        assertFalse(byName.items.any { it.displayName.contains("hidden") || it.displayName.endsWith(".mp4") })

        // Verify TYPE sorts by format shortBadge then displayName
        val typeDir = tempFolder.newFolder("types")
        File(typeDir, "zeta.txt").writeText("z")
        File(typeDir, "alpha.txt").writeText("a")
        File(typeDir, "beta.md").writeText("b")
        File(typeDir, "alpha.md").writeText("a")
        val byType = BoundedDirectoryScanner.scanDirectories(
            roots = listOf(typeDir),
            baseDisplayRoot = typeDir,
            maxFiles = 10,
            sortOrder = DeviceFileSortOrder.TYPE
        )
        assertEquals(
            listOf("alpha.md", "beta.md", "alpha.txt", "zeta.txt"),
            byType.items.map { it.displayName }
        )
    }

    @Test
    fun previewExtractorExtractsFastSnippetsForOfficeOdtAndMarkup() {
        val extractor = DevicePreviewExtractor(context = null)

        // Markdown snippet
        val mdFile = tempFolder.newFile("notes.md").apply {
            writeText("# QuickDocuments\nFast offline document reader.")
        }
        val mdPreview = extractor.extractSnippetFromFile(mdFile, DocumentFormat.MARKDOWN)
        assertTrue(mdPreview is DocumentPreview.TextSnippet)
        assertTrue((mdPreview as DocumentPreview.TextSnippet).text.contains("QuickDocuments"))

        // DOCX snippet (from zipped word/document.xml)
        val docx = tempFolder.newFile("report.docx")
        ZipOutputStream(FileOutputStream(docx)).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write("<w:document><w:body><w:p><w:r><w:t>Quarterly Report 2026</w:t></w:r></w:p></w:body></w:document>".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val docxPreview = extractor.extractSnippetFromFile(docx, DocumentFormat.DOCX)
        assertTrue(docxPreview is DocumentPreview.TextSnippet)
        assertTrue((docxPreview as DocumentPreview.TextSnippet).text.contains("Quarterly Report 2026"))

        // ODT snippet (from zipped content.xml)
        val odt = tempFolder.newFile("linux.odt")
        ZipOutputStream(FileOutputStream(odt)).use { zos ->
            zos.putNextEntry(ZipEntry("content.xml"))
            zos.write("<office:document-content><office:body><office:text><text:p>OpenDocument on Linux</text:p></office:text></office:body></office:document-content>".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val odtPreview = extractor.extractSnippetFromFile(odt, DocumentFormat.ODT)
        assertTrue(odtPreview is DocumentPreview.TextSnippet)
        assertTrue((odtPreview as DocumentPreview.TextSnippet).text.contains("OpenDocument on Linux"))
    }
}
