package com.meatproxy.quickdocuments.core.engine

import com.meatproxy.quickdocuments.core.engine.parsers.CbzParser
import com.meatproxy.quickdocuments.core.engine.parsers.CodeTextParser
import com.meatproxy.quickdocuments.core.engine.parsers.CsvParser
import com.meatproxy.quickdocuments.core.engine.parsers.DocxParser
import com.meatproxy.quickdocuments.core.engine.parsers.EpubParser
import com.meatproxy.quickdocuments.core.engine.parsers.Fb2Parser
import com.meatproxy.quickdocuments.core.engine.parsers.HtmlMhtmlParser
import com.meatproxy.quickdocuments.core.engine.parsers.LatexParser
import com.meatproxy.quickdocuments.core.engine.parsers.MarkdownParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdpParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdsParser
import com.meatproxy.quickdocuments.core.engine.parsers.OdtParser
import com.meatproxy.quickdocuments.core.engine.parsers.OrgModeParser
import com.meatproxy.quickdocuments.core.engine.parsers.PptxParser
import com.meatproxy.quickdocuments.core.engine.parsers.RstParser
import com.meatproxy.quickdocuments.core.engine.parsers.RtfParser
import com.meatproxy.quickdocuments.core.engine.parsers.XlsxParser
import com.meatproxy.quickdocuments.core.engine.search.DocumentSearchEngine
import com.meatproxy.quickdocuments.core.model.CalloutKind
import com.meatproxy.quickdocuments.core.model.DocumentBlock
import com.meatproxy.quickdocuments.core.model.DocumentFormat
import com.meatproxy.quickdocuments.core.model.plainText
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UniversalParsersAndSearchTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun formatDetectorIdentifiesMagicAndZipRegardlessOfExtension() {
        val fakePdf = tempFolder.newFile("mystery.bin").apply { writeText("%PDF-1.7\n...") }
        assertEquals(DocumentFormat.PDF, FormatDetector.detect(fakePdf))

        val fakeRtf = tempFolder.newFile("mystery2.dat").apply { writeText("{\\rtf1\\ansi Hello}") }
        assertEquals(DocumentFormat.RTF, FormatDetector.detect(fakeRtf))

        val fakeOdt = tempFolder.newFile("misnamed.zip")
        writeZip(
            fakeOdt,
            mapOf(
                "mimetype" to "application/vnd.oasis.opendocument.text",
                "content.xml" to "<office:document-content/>"
            )
        )
        assertEquals(DocumentFormat.ODT, FormatDetector.detect(fakeOdt))

        val fakeCbz = tempFolder.newFile("comic.dat")
        writeZip(fakeCbz, mapOf("page1.jpg" to "img", "page2.png" to "img"))
        assertEquals(DocumentFormat.CBZ, FormatDetector.detect(fakeCbz))
    }

    @Test
    fun docxParserExtractsHeadingsStylesListsAndTables() {
        val docx = tempFolder.newFile("sample.docx")
        val docXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Architecture</w:t></w:r></w:p>
                <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Fast</w:t></w:r><w:r><w:t> offline reader.</w:t></w:r></w:p>
                <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>Bullet one</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr><w:tc><w:p><w:r><w:t>Format</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Engine</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>DOCX</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>SAX</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        writeZip(docx, mapOf("word/document.xml" to docXml))

        val parsed = DocxParser().parse(docx, "sample.docx")
        assertEquals("Architecture", parsed.title)
        assertEquals(1, parsed.outline.size)
        assertTrue(parsed.blocks.any { it is DocumentBlock.BulletItem && it.spans.plainText() == "Bullet one" })
        val table = parsed.blocks.filterIsInstance<DocumentBlock.TableBlock>().single()
        assertEquals(listOf("Format", "Engine"), table.headers)
        assertEquals(listOf(listOf("DOCX", "SAX")), table.rows)
    }

    @Test
    fun pptxParserExtractsSlidesAndSpeakerNotes() {
        val pptx = tempFolder.newFile("deck.pptx")
        val presXml = """
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slide1 = """
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:txBody><a:p><a:r><a:t>QDocs Overview</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:sp>
                  <p:txBody><a:p><a:r><a:t>100% offline scanning</a:t></a:r></a:p></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val slide1Rels = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId9" Target="../notesSlides/notesSlide1.xml"/>
            </Relationships>
        """.trimIndent()
        val notes1 = """
            <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                     xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Mention AMOLED theme!</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
            </p:notes>
        """.trimIndent()
        writeZip(
            pptx,
            mapOf(
                "ppt/presentation.xml" to presXml,
                "ppt/_rels/presentation.xml.rels" to presRels,
                "ppt/slides/slide1.xml" to slide1,
                "ppt/slides/_rels/slide1.xml.rels" to slide1Rels,
                "ppt/notesSlides/notesSlide1.xml" to notes1
            )
        )

        val parsed = PptxParser().parse(pptx, "deck.pptx")
        assertEquals(1, parsed.slides.size)
        assertEquals("QDocs Overview", parsed.slides[0].title)
        assertEquals("Mention AMOLED theme!", parsed.slides[0].speakerNotes)
    }

    @Test
    fun xlsxAndOdsParsersHandleSheetsAndHugeRepeatedEmptyCellsSafely() {
        val xlsx = tempFolder.newFile("budget.xlsx")
        writeZip(
            xlsx,
            mapOf(
                "xl/sharedStrings.xml" to """<sst><si><t>Item</t></si><si><t>Coffee</t></si></sst>""",
                "xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Expenses" sheetId="1" r:id="rId1"/></sheets></workbook>""",
                "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
                "xl/worksheets/sheet1.xml" to """
                    <worksheet><sheetData>
                      <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>Price</t></is></c></row>
                      <row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2"><v>4.50</v></c></row>
                    </sheetData></worksheet>
                """.trimIndent()
            )
        )
        val parsedXlsx = XlsxParser().parse(xlsx, "budget.xlsx")
        assertEquals("Expenses", parsedXlsx.sheets.single().name)
        assertEquals(listOf("Coffee", "4.50"), parsedXlsx.sheets.single().rows[1])

        // ODS with LibreOffice 1024 repeated empty cols & 1,000,000 repeated empty rows
        val ods = tempFolder.newFile("libre.ods")
        val odsXml = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:spreadsheet>
                <table:table table:name="LinuxSheet">
                  <table:table-row>
                    <table:table-cell><text:p>Distro</text:p></table:table-cell>
                    <table:table-cell><text:p>License</text:p></table:table-cell>
                    <table:table-cell table:number-columns-repeated="1024"/>
                  </table:table-row>
                  <table:table-row>
                    <table:table-cell><text:p>Fedora</text:p></table:table-cell>
                    <table:table-cell><text:p>FOSS</text:p></table:table-cell>
                  </table:table-row>
                  <table:table-row table:number-rows-repeated="1000000">
                    <table:table-cell table:number-columns-repeated="1024"/>
                  </table:table-row>
                </table:table>
              </office:spreadsheet></office:body>
            </office:document-content>
        """.trimIndent()
        writeZip(ods, mapOf("mimetype" to "application/vnd.oasis.opendocument.spreadsheet", "content.xml" to odsXml))
        val parsedOds = OdsParser().parse(ods, "libre.ods")
        assertEquals(1, parsedOds.sheets.size)
        assertEquals(2, parsedOds.sheets[0].rows.size)
        assertEquals(2, parsedOds.sheets[0].columnCount)
        assertEquals(listOf("Fedora", "FOSS"), parsedOds.sheets[0].rows[1])
    }

    @Test
    fun odtFodtOdpAndRtfParsersExtractStructure() {
        val fodt = tempFolder.newFile("notes.fodt").apply {
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                    xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                    office:mimetype="application/vnd.oasis.opendocument.text">
                  <office:body><office:text>
                    <text:h text:outline-level="1">Flat OpenDocument</text:h>
                    <text:p>Works natively on Linux and Android.</text:p>
                  </office:text></office:body>
                </office:document>
                """.trimIndent()
            )
        }
        assertEquals(DocumentFormat.ODT, FormatDetector.detect(fodt))
        val parsedOdt = OdtParser().parse(fodt, "notes.fodt")
        assertEquals("Flat OpenDocument", parsedOdt.title)
        assertEquals(2, parsedOdt.blocks.size)

        val fodp = tempFolder.newFile("talk.fodp").apply {
            writeText(
                """
                <office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                    xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                    xmlns:presentation="urn:oasis:names:tc:opendocument:xmlns:presentation:1.0"
                    xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                    office:mimetype="application/vnd.oasis.opendocument.presentation">
                  <office:body><office:presentation>
                    <draw:page draw:name="Slide 1">
                      <draw:frame presentation:class="title"><draw:text-box><text:p>Impress Title</text:p></draw:text-box></draw:frame>
                      <presentation:notes><draw:frame><draw:text-box><text:p>Speaker cue</text:p></draw:text-box></draw:frame></presentation:notes>
                    </draw:page>
                  </office:presentation></office:body>
                </office:document>
                """.trimIndent()
            )
        }
        val parsedOdp = OdpParser().parse(fodp, "talk.fodp")
        assertEquals("Impress Title", parsedOdp.slides.single().title)
        assertEquals("Speaker cue", parsedOdp.slides.single().speakerNotes)

        val rtfFile = tempFolder.newFile("memo.rtf").apply {
            writeText("""{\rtf1\ansi{\fonttbl\f0 Arial;}Hello \b World\b0\par Second line}""")
        }
        val parsedRtf = RtfParser().parse(rtfFile, "memo.rtf")
        assertEquals(2, parsedRtf.blocks.size)
        val firstPara = parsedRtf.blocks[0] as DocumentBlock.Paragraph
        assertTrue(firstPara.spans.any { it.bold && it.text == "World" })
    }

    @Test
    fun ebookComicAndWebParsersWorkCorrectly() {
        // EPUB
        val epub = tempFolder.newFile("book.epub")
        writeZip(
            epub,
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
                "OEBPS/content.opf" to """
                    <package><metadata><dc:title xmlns:dc="http://purl.org/dc/elements/1.1/">Pocket Guide</dc:title></metadata>
                    <manifest><item id="c1" href="ch1.xhtml"/></manifest>
                    <spine><itemref idref="c1"/></spine></package>
                """.trimIndent(),
                "OEBPS/ch1.xhtml" to "<html><body><h1>Chapter One</h1><p>Read <b>anywhere</b> offline.</p></body></html>"
            )
        )
        val parsedEpub = EpubParser().parse(epub, "book.epub")
        assertEquals("Pocket Guide", parsedEpub.title)
        assertEquals(1, parsedEpub.outline.size)

        // FB2
        val fb2 = tempFolder.newFile("story.fb2").apply {
            writeText(
                """
                <FictionBook><description><title-info><book-title>SciFi Tale</book-title></title-info></description>
                <body><section><title><p>Prologue</p></title><p>Stars shone brightly.</p></section></body></FictionBook>
                """.trimIndent()
            )
        }
        val parsedFb2 = Fb2Parser().parse(fb2, "story.fb2")
        assertEquals("SciFi Tale", parsedFb2.title)
        assertEquals("Prologue", parsedFb2.outline.single().title)

        // CBZ natural sorting
        val cbz = tempFolder.newFile("issue.cbz")
        writeZip(cbz, mapOf("page10.jpg" to "a", "page2.jpg" to "b", "page1.jpg" to "c"))
        val parsedCbz = CbzParser().parse(cbz, "issue.cbz")
        assertEquals(listOf("page1.jpg", "page2.jpg", "page10.jpg"), parsedCbz.entryNames)

        // MHTML quoted-printable
        val mhtml = tempFolder.newFile("archive.mhtml").apply {
            writeText(
                """
                MIME-Version: 1.0
                Content-Type: multipart/related; boundary="B123"

                --B123
                Content-Type: text/html; charset=utf-8
                Content-Transfer-Encoding: quoted-printable

                <html><head><title>Saved Web</title></head><body><h1>Headline</h1><p>Hello=20World</p></body></html>
                --B123--
                """.trimIndent()
            )
        }
        val parsedMhtml = HtmlMhtmlParser().parseMhtml(mhtml, "archive.mhtml")
        assertEquals("Saved Web", parsedMhtml.title)
        assertTrue(parsedMhtml.blocks.any { it is DocumentBlock.Paragraph && it.spans.plainText().contains("Hello World") })
    }

    @Test
    fun markupCsvCodeParsersAndUnifiedSearchWork() = runTest {
        // Markdown
        val md = MarkdownParser().parseText(
            """
            # Guide
            - [x] Done task

            | Col1 | Col2 |
            | --- | --- |
            | A | B |
            """.trimIndent(),
            "guide.md"
        )
        assertEquals("Guide", md.title)
        assertTrue(md.blocks.any { it is DocumentBlock.BulletItem && it.checked == true })
        assertTrue(md.blocks.any { it is DocumentBlock.TableBlock })

        // Org-mode
        val org = OrgModeParser().parseText(
            """
            #+TITLE: Linux Notes
            * TODO Kernel Build :linux:dev:
            | Arch | Status |
            | arm64 | OK |
            #+BEGIN_SRC bash
            echo hello
            #+END_SRC
            """.trimIndent(),
            "notes.org"
        )
        assertEquals("Linux Notes", org.title)
        val heading = org.blocks.filterIsInstance<DocumentBlock.Heading>().single()
        assertEquals("TODO", heading.badge)
        assertEquals(listOf("linux", "dev"), heading.tags)

        // reStructuredText
        val rst = RstParser().parseText(
            """
            Installation
            ============

            .. warning::
               Backup your files first.
            """.trimIndent(),
            "install.rst"
        )
        assertEquals("Installation", rst.title)
        val callout = rst.blocks.filterIsInstance<DocumentBlock.Callout>().single()
        assertEquals(CalloutKind.WARNING, callout.kind)

        // LaTeX
        val tex = LatexParser().parseText(
            """
            \title{Quantum Paper}
            \begin{document}
            \section{Introduction}
            This is \textbf{important} work.
            \end{document}
            """.trimIndent(),
            "paper.tex"
        )
        assertEquals("Quantum Paper", tex.title)
        assertTrue(tex.outline.any { it.title == "Introduction" })

        // CSV with quoted comma
        val csvFile = tempFolder.newFile("data.csv").apply {
            writeText("Name,City\n\"Doe, Jane\",Prague\n")
        }
        val parsedCsv = CsvParser().parse(csvFile, "data.csv")
        assertEquals(listOf("Doe, Jane", "Prague"), parsedCsv.sheets.single().rows.single())

        // Minified JSON pretty-print
        val jsonFile = tempFolder.newFile("config.json").apply {
            writeText("""{"app":"QuickDocuments","theme":"BLACK"}""")
        }
        val parsedJson = CodeTextParser().parse(jsonFile, "config.json", DocumentFormat.JSON)
        assertTrue(parsedJson.lines.size >= 4)

        // Unified Search
        val searchEngine = DocumentSearchEngine()
        val orgHits = searchEngine.search(org, "arm64")
        assertEquals(1, orgHits.size)
        val csvHits = searchEngine.search(parsedCsv, "prague")
        assertEquals(1, csvHits.size)
        val jsonHits = searchEngine.search(parsedJson, "QuickDocuments")
        assertEquals(1, jsonHits.size)
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
    }
}
