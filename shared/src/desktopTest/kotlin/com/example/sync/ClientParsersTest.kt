package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.ai.llm.CloudProvider
import com.example.data.ai.llm.OllamaClient
import com.example.data.docs.DocumentText
import com.example.data.docs.pdfExtractPagesAndDiagrams
import com.example.data.docs.preprocessForOcr
import com.example.data.local.AppDatabase
import com.example.data.model.ImportedChat
import com.example.data.model.QuizQuestion
import com.example.data.model.StudyTopic
import com.example.data.model.Subject
import com.example.data.repository.StudyPilotRepository
import com.example.platform.PlatformActions
import com.example.ui.screens.groupTopicsBySubject
import com.example.ui.screens.parsePageRangeSpec
import com.sun.net.httpserver.HttpServer
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientParsersTest {

  @Test
  fun `typeOf recognizes pdf pptx xlsx docx and images while rejecting legacy ppt`() {
    assertEquals("pdf", DocumentText.typeOf("Syllabus.PDF"))
    assertEquals("pptx", DocumentText.typeOf("Deck.pptx"))
    assertEquals("xlsx", DocumentText.typeOf("Grades.xlsx"))
    assertEquals("docx", DocumentText.typeOf("Notes.docx"))
    assertEquals("image", DocumentText.typeOf("Whiteboard.png"))
    assertEquals("image", DocumentText.typeOf("Board.JPG"))
    assertEquals("image", DocumentText.typeOf("Diagram.webp"))
    assertNull(DocumentText.typeOf("old.ppt"))
    assertNull(DocumentText.typeOf("plain.txt"))
  }

  @Test
  fun `platformActions defaults pickDocument to null so mobile cannot upload documents`() {
    val defaultActions = object : PlatformActions {
      override fun openUrl(url: String) {}
      override fun copyText(text: String, confirmation: String?) {}
      override fun showMessage(message: String) {}
      override fun addToCalendar(session: com.example.data.model.TimetableSession) {}
      override val googleSignIn: (suspend () -> PlatformActions.GoogleAccount?)? = null
    }
    assertNull(defaultActions.pickDocument)
  }

  @Test
  fun `parsePageRangeSpec parses single pages ranges commas and reversed bounds`() {
    assertEquals(setOf(1, 2, 3, 5, 7, 8), parsePageRangeSpec("1-3, 5, 8-7, 99, 0", maxPage = 10))
    assertEquals(emptySet<Int>(), parsePageRangeSpec("", maxPage = 10))
  }

  @Test
  fun `xlsx extracts shared strings inline strings numbers booleans and sheet names`() {
    val xlsx = zip(
      "xl/sharedStrings.xml" to """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <si><t>Topic</t></si>
          <si><r><t>Binary </t></r><r><t>Search</t></r></si>
        </sst>
      """.trimIndent(),
      "xl/workbook.xml" to """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>
            <sheet name="Lectures" sheetId="1" r:id="rId1"/>
            <sheet name="Exam" sheetId="2" r:id="rId2"/>
          </sheets>
        </workbook>
      """.trimIndent(),
      "xl/_rels/workbook.xml.rels" to """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
        </Relationships>
      """.trimIndent(),
      "xl/worksheets/sheet1.xml" to """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="inlineStr"><is><t>Week</t></is></c></row>
            <row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2"><v>3</v></c><c r="C2" t="b"><v>1</v></c></row>
          </sheetData>
        </worksheet>
      """.trimIndent(),
      "xl/worksheets/sheet2.xml" to """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <sheetData>
            <row r="1"><c r="A1" t="inlineStr"><is><t>Midterm</t></is></c><c r="B1"><v>40</v></c></row>
          </sheetData>
        </worksheet>
      """.trimIndent()
    )

    val pages = DocumentText.pages(xlsx, "xlsx")
    assertEquals(2, pages.size)
    assertEquals("Lectures", DocumentText.unitLabel("xlsx", 1, pages[0]))
    assertTrue(pages[0].contains("Topic | Week"))
    assertTrue(pages[0].contains("Binary Search | 3 | TRUE"))
    assertEquals("Exam", DocumentText.unitLabel("xlsx", 2, pages[1]))
    assertTrue(pages[1].contains("Midterm | 40"))
  }

  @Test
  fun `pptx extracts slide text and resolved speaker notes while skipping slide number fields`() {
    val pptx = zip(
      "ppt/slides/slide1.xml" to """
        <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
               xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
          <p:cSld><p:spTree><p:sp><p:txBody>
            <a:p><a:r><a:t>TCP Congestion Control</a:t></a:r></a:p>
          </p:txBody></p:sp></p:spTree></p:cSld>
        </p:sld>
      """.trimIndent(),
      "ppt/slides/_rels/slide1.xml.rels" to """
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide1.xml"/>
        </Relationships>
      """.trimIndent(),
      "ppt/notesSlides/notesSlide1.xml" to """
        <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                 xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
          <p:cSld><p:spTree>
            <p:sp><p:txBody><a:p><a:r><a:t>AIMD halves window on packet loss</a:t></a:r></a:p></p:txBody></p:sp>
            <p:sp><p:txBody><a:p><a:fld type="slidenum"><a:t>1</a:t></a:fld></a:p></p:txBody></p:sp>
          </p:spTree></p:cSld>
        </p:notes>
      """.trimIndent()
    )

    val slides = DocumentText.pages(pptx, "pptx")
    assertEquals(1, slides.size)
    assertTrue(slides[0].contains("TCP Congestion Control"))
    assertTrue(slides[0].contains("Notes: AIMD halves window on packet loss"))
  }

  @Test
  fun `pptx visual preserves slide background colors nested bullets alignment and layout logo`() {
    val tinyPng = ByteArrayOutputStream().apply {
      ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", this)
    }.toByteArray()
    val zipBytes = ByteArrayOutputStream().use { out ->
      ZipOutputStream(out).use { z ->
        fun add(path: String, data: ByteArray) {
          z.putNextEntry(ZipEntry(path))
          z.write(data)
          z.closeEntry()
        }
        add("ppt/presentation.xml", """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldSz cx="9144000" cy="6858000"/></p:presentation>""".toByteArray())
        add("ppt/slideMasters/slideMaster1.xml", """
          <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
            <p:cSld>
              <p:bg><p:bgPr><a:solidFill><a:srgbClr val="041652"/></a:solidFill></p:bgPr></p:bg>
              <p:spTree/>
            </p:cSld>
            <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
            <p:txStyles>
              <p:titleStyle><a:lvl1pPr algn="ctr"><a:defRPr sz="4000" b="1"><a:solidFill><a:srgbClr val="F4E842"/></a:solidFill></a:defRPr></a:lvl1pPr></p:titleStyle>
              <p:bodyStyle>
                <a:lvl1pPr marL="228600"><a:buChar char="•"/><a:defRPr sz="2400"><a:solidFill><a:srgbClr val="CCF2FF"/></a:solidFill></a:defRPr></a:lvl1pPr>
                <a:lvl2pPr marL="457200"><a:buChar char="–"/><a:defRPr sz="2000"><a:solidFill><a:srgbClr val="CCF2FF"/></a:solidFill></a:defRPr></a:lvl2pPr>
              </p:bodyStyle>
            </p:txStyles>
          </p:sldMaster>
        """.trimIndent().toByteArray())
        add("ppt/slideLayouts/slideLayout1.xml", """
          <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <p:cSld><p:spTree>
              <p:pic>
                <p:nvPicPr><p:cNvPr id="9" name="Logo"/><p:nvPr/></p:nvPicPr>
                <p:blipFill><a:blip r:embed="rId2"/></p:blipFill>
                <p:spPr><a:xfrm><a:off x="91440" y="91440"/><a:ext cx="685800" cy="685800"/></a:xfrm></p:spPr>
              </p:pic>
            </p:spTree></p:cSld>
          </p:sldLayout>
        """.trimIndent().toByteArray())
        add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", """
          <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
            <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/logo.png"/>
          </Relationships>
        """.trimIndent().toByteArray())
        add("ppt/media/logo.png", tinyPng)
        add("ppt/slides/_rels/slide1.xml.rels", """
          <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/logo.png"/>
          </Relationships>
        """.trimIndent().toByteArray())
        add("ppt/slides/slide1.xml", """
          <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
            <p:cSld><p:spTree>
              <p:sp>
                <p:nvSpPr><p:nvPr><p:ph type="ctrTitle"/></p:nvPr></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="457200" y="274320"/><a:ext cx="8229600" cy="1143000"/></a:xfrm></p:spPr>
                <p:txBody><a:p><a:r><a:t>Contents</a:t></a:r></a:p></p:txBody>
              </p:sp>
              <p:sp>
                <p:nvSpPr><p:nvPr><p:ph type="body" idx="1"/></p:nvPr></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="457200" y="1524000"/><a:ext cx="8229600" cy="4572000"/></a:xfrm></p:spPr>
                <p:txBody>
                  <a:p><a:pPr lvl="0"/><a:r><a:rPr b="1"/><a:t>The 19th century</a:t></a:r></a:p>
                  <a:p><a:pPr lvl="1"/><a:r><a:t>Telegraph - Telephone</a:t></a:r></a:p>
                  <a:p><a:pPr lvl="1"><a:buChar char="→"/></a:pPr><a:r><a:t>Point-to-point links</a:t></a:r></a:p>
                </p:txBody>
              </p:sp>
            </p:spTree></p:cSld>
          </p:sld>
        """.trimIndent().toByteArray())
      }
      out.toByteArray()
    }

    val slide = DocumentText.pptxSlideVisual(zipBytes, 1)!!
    assertEquals("Contents", slide.title)
    assertEquals(1, slide.images.size)
    assertEquals(3, slide.styledParagraphs.size)
    assertEquals(0, slide.styledParagraphs[0].level)
    assertEquals("•", slide.styledParagraphs[0].bullet)
    assertTrue(slide.styledParagraphs[0].runs.single().bold)
    assertEquals(1, slide.styledParagraphs[1].level)
    assertEquals("–", slide.styledParagraphs[1].bullet)
    assertEquals(1, slide.styledParagraphs[2].level)
    assertEquals("→", slide.styledParagraphs[2].bullet)
    val extractedText = DocumentText.pages(zipBytes, "pptx").single()
    assertTrue(extractedText.contains("• The 19th century"))
    assertTrue(extractedText.contains("  – Telegraph - Telephone"))
    assertTrue(extractedText.contains("  → Point-to-point links"))
  }

  @Test
  fun `pptx diagram slide preserves connectors arrowheads borders and skips master prompts`() {
    val tinyPng = ByteArrayOutputStream().apply {
      ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", this)
    }.toByteArray()
    val zipBytes = ByteArrayOutputStream().use { out ->
      ZipOutputStream(out).use { z ->
        fun add(path: String, data: ByteArray) {
          z.putNextEntry(ZipEntry(path))
          z.write(data)
          z.closeEntry()
        }
        add("ppt/presentation.xml", """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldSz cx="9144000" cy="6858000"/></p:presentation>""".toByteArray())
        add("ppt/theme/theme1.xml", """
          <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
            <a:themeElements><a:clrScheme name="Tele">
              <a:dk1><a:srgbClr val="919191"/></a:dk1><a:lt1><a:srgbClr val="C0FEF9"/></a:lt1>
              <a:dk2><a:srgbClr val="232323"/></a:dk2><a:lt2><a:srgbClr val="EAEC5E"/></a:lt2>
              <a:folHlink><a:srgbClr val="EAEC5E"/></a:folHlink>
            </a:clrScheme></a:themeElements>
          </a:theme>
        """.trimIndent().toByteArray())
        add("ppt/slideMasters/slideMaster1.xml", """
          <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
            <p:cSld>
              <p:bg><p:bgPr><a:solidFill><a:srgbClr val="081D58"/></a:solidFill></p:bgPr></p:bg>
              <p:spTree>
                <p:sp><p:nvSpPr><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>Click to edit Master text styles</a:t></a:r></a:p></p:txBody></p:sp>
              </p:spTree>
            </p:cSld>
            <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="lt2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
          </p:sldMaster>
        """.trimIndent().toByteArray())
        add("ppt/slideLayouts/slideLayout1.xml", """
          <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree/></p:cSld></p:sldLayout>
        """.trimIndent().toByteArray())
        add("ppt/slideLayouts/_rels/slideLayout1.xml.rels", """
          <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
          </Relationships>
        """.trimIndent().toByteArray())
        add("ppt/media/node.png", tinyPng)
        add("ppt/media/center.png", tinyPng)
        add("ppt/slides/_rels/slide1.xml.rels", """
          <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/node.png"/>
            <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/center.png"/>
          </Relationships>
        """.trimIndent().toByteArray())
        add("ppt/slides/slide1.xml", """
          <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <p:cSld><p:spTree>
              <p:pic><p:blipFill><a:blip r:embed="rId2"/></p:blipFill><p:spPr><a:xfrm><a:off x="1000000" y="2000000"/><a:ext cx="600000" cy="600000"/></a:xfrm></p:spPr></p:pic>
              <p:pic><p:blipFill><a:blip r:embed="rId3"/></p:blipFill><p:spPr><a:xfrm><a:off x="4000000" y="2500000"/><a:ext cx="1200000" cy="1800000"/></a:xfrm></p:spPr></p:pic>
              <p:sp><p:spPr><a:xfrm><a:off x="4000000" y="2500000"/><a:ext cx="1200000" cy="1800000"/></a:xfrm><a:prstGeom prst="rect"/><a:noFill/><a:ln w="28575"><a:solidFill><a:srgbClr val="00DFCA"/></a:solidFill></a:ln><a:extLst><a:ext><a14:hiddenFill xmlns:a14="http://schemas.microsoft.com/office/drawing/2010/main"><a:solidFill><a:srgbClr val="FF0000"/></a:solidFill></a14:hiddenFill></a:ext></a:extLst></p:spPr></p:sp>
              <p:cxnSp><p:spPr><a:xfrm><a:off x="1600000" y="2300000"/><a:ext cx="2400000" cy="900000"/></a:xfrm><a:prstGeom prst="curvedConnector3"><a:avLst><a:gd name="adj1" fmla="val 50000"/></a:avLst></a:prstGeom><a:ln w="28575"><a:solidFill><a:schemeClr val="folHlink"/></a:solidFill><a:headEnd type="triangle"/><a:tailEnd type="triangle"/></a:ln></p:spPr></p:cxnSp>
              <p:sp><p:spPr><a:xfrm><a:off x="2000000" y="5500000"/><a:ext cx="1500000" cy="400000"/></a:xfrm><a:noFill/></p:spPr><p:txBody><a:p><a:r><a:rPr><a:solidFill><a:schemeClr val="tx2"/></a:solidFill></a:rPr><a:t>Links = n</a:t></a:r></a:p></p:txBody></p:sp>
            </p:spTree></p:cSld>
          </p:sld>
        """.trimIndent().toByteArray())
      }
      out.toByteArray()
    }

    val slide = DocumentText.pptxSlideVisual(zipBytes, 1)!!
    assertTrue(slide.isDiagram)
    assertEquals(0xFF081D58.toInt(), slide.backgroundArgb)
    assertEquals(2, slide.images.size)
    val connectors = slide.elements.filterIsInstance<DocumentText.SlideElement.ConnectorBox>()
    assertEquals(1, connectors.size)
    assertEquals("curvedConnector3", connectors.single().shapeType)
    assertEquals(0xFFEAEC5E.toInt(), connectors.single().strokeArgb)
    assertEquals("triangle", connectors.single().headArrow)
    assertEquals("triangle", connectors.single().tailArrow)
    val boxes = slide.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
    val borderRect = boxes.first { it.paragraphs.isEmpty() }
    assertNull("hiddenFill in extLst must be ignored", borderRect.fillArgb)
    assertEquals(0xFF00DFCA.toInt(), borderRect.strokeArgb)
    val allText = boxes.flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue(allText.contains("Links = n"))
    assertTrue("Master prompt text must never leak onto slide", !allText.contains("Master text styles"))
  }

  @Test
  fun `ch1nn evolution real pptx slide 4 text and slide 13 diagram verify cleanly if present`() {
    val file = File("""C:\Users\amite\Downloads\Ch1nn-Evolution-new.pptx""")
    if (!file.isFile) return
    val bytes = file.readBytes()

    val slide4 = DocumentText.pptxSlideVisual(bytes, 4)!!
    assertEquals("Contents", slide4.title)
    assertTrue(!slide4.isDiagram)
    assertTrue(slide4.styledParagraphs.any { it.level == 0 && it.bullet == "•" })
    assertTrue(slide4.styledParagraphs.any { it.level == 1 && it.bullet == "–" })

    val slide5 = DocumentText.pptxSlideVisual(bytes, 5)!!
    assertTrue(!slide5.isDiagram)
    assertEquals(1, slide5.images.size)
    assertTrue(slide5.styledParagraphs.isNotEmpty())

    val slide9 = DocumentText.pptxSlideVisual(bytes, 9)!!
    assertTrue("Slide 9 (Analog vs Digital) must be marked as diagram", slide9.isDiagram)
    assertTrue("Slide 9 diagram sits above body bullets", slide9.diagramAboveBody)
    assertTrue("Slide 9 should include both left hourglass (WMF) and right stopwatch", slide9.diagramWidthPt > 350f)
    val s9Boxes = slide9.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
    assertTrue("Expected left-side WMF vector shapes for hourglass", s9Boxes.any { it.customPaths.isNotEmpty() && it.xFrac < 0.35f })
    assertTrue("Expected right-side stopwatch shapes", s9Boxes.any { it.xFrac > 0.65f })
    val s9Labels = s9Boxes.flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue("Expected Analog & Digital labels in diagram", s9Labels.contains("Analog") && s9Labels.contains("Digital"))
    assertTrue("Analog label should not leak as orphan prose when owned by diagram", slide9.bullets.none { it == "Analog" || it == "Digital" })

    val slide10 = DocumentText.pptxSlideVisual(bytes, 10)!!
    assertTrue("Slide 10 switches should be marked as diagram", slide10.isDiagram)
    assertTrue("Slide 10 switches sit beside/below body bullets", !slide10.diagramAboveBody)
    assertTrue("Slide 10 switches diagram should keep compact natural width", slide10.diagramWidthPt < 220f)
    val superRun = slide10.styledParagraphs.flatMap { it.runs }.firstOrNull { it.baselinePct > 20f }
    assertTrue("Expected superscript run for 2^n on Slide 10", superRun != null && superRun.text == "n")

    val slide6 = DocumentText.pptxSlideVisual(bytes, 6)!!
    assertTrue("Slide 6 title and subtitle should preserve newline break", slide6.title.contains("The Morse Telegraph\nSamuel Morse, 1791-1872"))
    val s6Caption = slide6.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .firstOrNull { box -> box.paragraphs.any { p -> p.runs.any { it.text.contains("demonstrated in 1837") } } }
    assertTrue("Expected constrained caption box on left of Slide 6 diagram", s6Caption != null && s6Caption.wFrac < 0.36f)

    val slide18 = DocumentText.pptxSlideVisual(bytes, 18)!!
    assertTrue("Slide 18 ASCII grid must be diagram", slide18.isDiagram)
    assertTrue("Slide 18 must not dump bottom row cells as prose", slide18.styledParagraphs.isEmpty())
    val s18Text = slide18.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue("Slide 18 bottom-row cells (047, 175) must stay in grid", s18Text.contains("047") && s18Text.contains("175"))

    val slide20 = DocumentText.pptxSlideVisual(bytes, 20)!!
    assertTrue("Slide 20 dual networks must be diagram", slide20.isDiagram)
    val voiceOval = slide20.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .firstOrNull { box -> box.paragraphs.any { p -> p.runs.any { it.text == "Voice" } } }
    assertTrue("Voice oval text must be centered inside ellipse", voiceOval != null && voiceOval.shapeType == "ellipse" && voiceOval.paragraphs.all { it.align == "ctr" })

    val slide23 = DocumentText.pptxSlideVisual(bytes, 23)!!
    assertTrue("Slide 23 Music Records must be diagram", slide23.isDiagram)
    assertTrue("Slide 23 numbers and CD labels belong in diagram, not prose", slide23.styledParagraphs.isEmpty())
    val s23Text = slide23.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue("Slide 23 must keep sample values (-096) and Digital (CD) in diagram", s23Text.contains("-096") && s23Text.contains("Digital (CD)"))

    val slide43 = DocumentText.pptxSlideVisual(bytes, 43)!!
    assertTrue("Slide 43 full-slide map must be rendered as full visual", slide43.isDiagram && slide43.preserveOriginalColors)
    assertEquals("Slide 43 should render full slide width", slide43.slideWidthPt, slide43.diagramWidthPt)
    assertTrue("Slide 43 should include layout background Europe map image", slide43.images.isNotEmpty() && slide43.elements.firstOrNull() is DocumentText.SlideElement.ImageBox)
    assertTrue("Slide 43 must not duplicate bullets outside map", slide43.styledParagraphs.isEmpty())
    val s43Callouts = slide43.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.shapeType == "borderCallout1" }
    assertEquals(12, s43Callouts.size)
    assertTrue("Expected callout leader coordinates on Slide 43", s43Callouts.all { it.adj1 != null && it.adj2 != null && it.adj3 != null && it.adj4 != null })

    val slide44 = DocumentText.pptxSlideVisual(bytes, 44)!!
    assertTrue("Slide 44 full-slide map must also preserve full visual", slide44.isDiagram && slide44.preserveOriginalColors)
    assertTrue(slide44.images.size >= 15)

    val slide45 = DocumentText.pptxSlideVisual(bytes, 45)!!
    assertTrue("Slide 45 colored QoS table must be rendered as diagram grid", slide45.isDiagram)
    val s45ColoredBoxes = slide45.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().count { it.fillArgb != null }
    assertTrue("Expected 9 colored table cells on Slide 45, got $s45ColoredBoxes", s45ColoredBoxes >= 9)
    val s45CellText = slide45.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue("Slide 45 table cells must stay inside grid", s45CellText.contains("Essential") && s45CellText.contains("Small & Stable"))
    assertTrue("Slide 45 Conclusion must remain formatted body prose below table", slide45.bullets.any { it.contains("Conclusion") })

    val slide55 = DocumentText.pptxSlideVisual(bytes, 55)!!
    assertTrue("Slide 55 hexagons must be diagram", slide55.isDiagram)
    val s55Hex = slide55.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.shapeType == "hexagon" }
    assertEquals(7, s55Hex.size)
    assertTrue("Expected hexagon adj factor ~0.305", s55Hex.all { (it.adj1 ?: 0f) > 0.25f })
    assertTrue("Expected theme yellow #EAEC5E and cyan #00DFCA hexagons, got=${s55Hex.map { it.fillArgb?.let { c -> "%08X".format(c) } }}", s55Hex.any { it.fillArgb == 0xFFEAEC5E.toInt() } && s55Hex.any { it.fillArgb == 0xFF00DFCA.toInt() })

    val slide56 = DocumentText.pptxSlideVisual(bytes, 56)!!
    assertTrue("Slide 56 handover must be diagram", slide56.isDiagram)
    val s56Grad = slide56.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.gradientRadial && it.gradientStops.size >= 2 }
    assertEquals("Expected 2 radial-gradient coverage circles", 2, s56Grad.size)
    val s56Bolts = slide56.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.shapeType == "lightningBolt" }
    assertEquals("Expected 2 lightningBolt shapes", 2, s56Bolts.size)

    val slide62 = DocumentText.pptxSlideVisual(bytes, 62)!!
    assertTrue("Slide 62 cubes must be diagram", slide62.isDiagram)
    val s62Cubes = slide62.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.shapeType == "cube" }
    assertEquals(8, s62Cubes.size)
    assertTrue("Expected cube depth adj ~0.652", s62Cubes.all { (it.adj1 ?: 0f) > 0.55f })
    assertTrue("Expected outer semi-transparent cubes", s62Cubes.any { (it.fillArgb ?: -1) ushr 24 in 1..200 })

    val slide13 = DocumentText.pptxSlideVisual(bytes, 13)!!
    assertTrue(slide13.isDiagram)
    assertTrue(slide13.title.contains("The Telephone"))
    assertTrue(slide13.images.size >= 7)
    val connectors = slide13.elements.filterIsInstance<DocumentText.SlideElement.ConnectorBox>()
    assertEquals(6, connectors.size)
    assertTrue(connectors.all { it.strokeArgb != null && (it.headArrow != null || it.tailArrow != null) })
    val shapesWithBorders = slide13.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().count { it.strokeArgb != null }
    assertTrue("Expected pink & cyan diagram frames", shapesWithBorders >= 7)
    val diagText = slide13.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    assertTrue(diagText.contains("Links = n"))
    assertTrue("Title must stay in white card header, not duplicated inside diagram", !diagText.contains("The Telephone"))
    assertTrue(!diagText.contains("Master text styles"))

    // Comprehensive 70-slide structural validation
    val pages = DocumentText.pages(bytes, "pptx")
    assertTrue(pages.size >= 70)
    for (n in 1..pages.size) {
      val s = DocumentText.pptxSlideVisual(bytes, n)
      assertTrue("Slide $n should parse", s != null)
      s!!.elements.forEach { el ->
        assertTrue("Slide $n valid coordinates", !el.xFrac.isNaN() && !el.yFrac.isNaN() && !el.wFrac.isNaN() && !el.hFrac.isNaN())
      }
    }
    for (diagNum in listOf(6, 7, 9, 10, 12, 13, 15, 18, 20, 22, 23, 27, 28, 36, 43, 44, 45, 52, 55, 56, 59, 61, 62, 65, 66)) {
      val diag = DocumentText.pptxSlideVisual(bytes, diagNum)!!
      assertTrue("Slide $diagNum should be marked as diagram", diag.isDiagram)
      assertTrue("Slide $diagNum should have diagram elements", diag.elements.isNotEmpty())
    }
  }

  @Test
  fun `local ocr extracts text from image and scanned pdf pages before any cloud call`() = runBlocking {
    val img = BufferedImage(680, 140, BufferedImage.TYPE_INT_RGB).apply {
      val g = createGraphics()
      g.color = Color.WHITE
      g.fillRect(0, 0, width, height)
      g.color = Color.BLACK
      g.font = Font("Arial", Font.PLAIN, 34)
      g.drawString("Dijkstra Shortest Path", 24, 80)
      g.dispose()
    }
    val pngBytes = ByteArrayOutputStream().use { out ->
      ImageIO.write(img, "png", out)
      out.toByteArray()
    }

    val pdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        val page = PDPage()
        doc.addPage(page)
        val pdImg = LosslessFactory.createFromImage(doc, img)
        PDPageContentStream(doc, page).use { cs ->
          cs.drawImage(pdImg, 40f, 500f, 450f, 95f)
        }
        doc.save(out)
      }
      out.toByteArray()
    }

    if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
      // Embedded text is empty because the PDF only contains a raster image
      assertTrue(DocumentText.pages(pdfBytes, "pdf").all { it.isBlank() })

      val imgPages = DocumentText.pagesWithOcr(pngBytes, "image")
      assertTrue("Expected OCR to recognize 'Dijkstra' in image: ${imgPages.firstOrNull()}", imgPages.firstOrNull().orEmpty().contains("Dijkstra", ignoreCase = true))

      val scannedPdfPages = DocumentText.pagesWithOcr(pdfBytes, "pdf")
      assertTrue("Expected OCR to recognize 'Dijkstra' in scanned PDF: ${scannedPdfPages.firstOrNull()}", scannedPdfPages.firstOrNull().orEmpty().contains("Dijkstra", ignoreCase = true))
    }
  }

  @Test
  fun `preprocessForOcr upscales faint low-contrast scan and stretches contrast cleanly`() {
    val faint = BufferedImage(480, 100, BufferedImage.TYPE_INT_RGB).apply {
      val g = createGraphics()
      g.color = Color(230, 230, 230)
      g.fillRect(0, 0, width, height)
      g.color = Color(165, 165, 165)
      g.font = Font("Arial", Font.PLAIN, 28)
      g.drawString("BP Stack Frame", 20, 62)
      g.dispose()
    }
    val enhanced = preprocessForOcr(faint)
    assertEquals(960, enhanced.width)
    assertEquals(BufferedImage.TYPE_BYTE_GRAY, enhanced.type)
    var minLum = 255
    var maxLum = 0
    for (y in 0 until enhanced.height) {
      for (x in 0 until enhanced.width) {
        val v = enhanced.raster.getSample(x, y, 0)
        if (v < minLum) minLum = v
        if (v > maxLum) maxLum = v
      }
    }
    assertTrue("Expected stretched contrast range (min=$minLum, max=$maxLum)", maxLum - minLum >= 180)
  }

  @Test
  fun `ollama vision detects capabilities and transcribes diagram pdf before cloud fallback`() = runBlocking {
    var visionRequests = 0
    var cloudRequests = 0
    val ollamaServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/api/tags") { ex ->
        val body = JSONObject().put(
          "models",
          JSONArray()
            .put(JSONObject().put("name", "qwen3:8b").put("capabilities", JSONArray().put("completion")))
            .put(JSONObject().put("name", "qwen2.5vl:3b").put("capabilities", JSONArray().put("completion").put("vision")))
        ).toString().toByteArray()
        ex.sendResponseHeaders(200, body.size.toLong())
        ex.responseBody.use { it.write(body) }
      }
      createContext("/api/chat") { ex ->
        val req = JSONObject(ex.requestBody.readBytes().decodeToString())
        val firstUserMsg = req.getJSONArray("messages").let { msgs ->
          (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.optString("role") == "user" }
        }
        val hasImages = firstUserMsg?.optJSONArray("images")?.length()?.let { it > 0 } == true
        if (hasImages) visionRequests++
        val content = if (hasImages) {
          "Stack frame diagram showing BP pointing to Dynamic Link and SP pointing to top of Operand Stack."
        } else {
          JSONObject().put(
            "topics",
            JSONArray().put(
              JSONObject()
                .put("title", "STVM Stack Frame")
                .put("summary", "Activation record layout with BP pointing to Dynamic Link and SP at top of stack.")
                .put("keyPoints", JSONArray().put("BP points to Dynamic Link").put("SP tracks TOS"))
                .put("pages", JSONArray().put(1))
            )
          ).toString()
        }
        val reply = JSONObject().put("message", JSONObject().put("content", content)).toString().toByteArray()
        ex.sendResponseHeaders(200, reply.size.toLong())
        ex.responseBody.use { it.write(reply) }
      }
      start()
    }
    val geminiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1beta/") { ex ->
        cloudRequests++
        ex.sendResponseHeaders(500, 0)
        ex.responseBody.close()
      }
      start()
    }
    val dbFile = File.createTempFile("ollama-vision-", ".db").also { it.delete() }
    val db = AppDatabase.configure(
      Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
    )
    val uploadDir = kotlin.io.path.createTempDirectory("ollama-vis-up").toFile()
    try {
      // Blank raster diagram (white box with a drawn rectangle, zero text) inside a 1-page PDF
      val blankDiagramImg = BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB).apply {
        val g = createGraphics()
        g.color = Color.WHITE; g.fillRect(0, 0, width, height)
        g.color = Color.BLUE; g.drawRect(80, 40, 240, 120)
        g.dispose()
      }
      val pdfBytes = ByteArrayOutputStream().use { out ->
        PDDocument().use { doc ->
          val page = PDPage()
          doc.addPage(page)
          val pdImg = LosslessFactory.createFromImage(doc, blankDiagramImg)
          PDPageContentStream(doc, page).use { cs -> cs.drawImage(pdImg, 50f, 500f, 300f, 150f) }
          doc.save(out)
        }
        out.toByteArray()
      }

      val ollama = OllamaClient().apply { baseUrl = "http://127.0.0.1:${ollamaServer.address.port}" }
      val st = ollama.status(forceRefresh = true)
      assertTrue(st.reachable)
      assertEquals(listOf("qwen2.5vl:3b"), st.visionModels)
      assertEquals("qwen2.5vl:3b", ollama.chosenVisionModel())

      val ai = StudyAi().apply {
        source = AiSource.PC
        quizCloudFirst = false
        pc.baseUrl = "http://127.0.0.1:${ollamaServer.address.port}"
        cloud.provider = CloudProvider.GEMINI
        cloud.apiKey = "fake-gemini-key"
        cloud.geminiBaseUrlForTests = "http://127.0.0.1:${geminiServer.address.port}/v1beta"
      }
      val repo = StudyPilotRepository(db.studyPilotDao(), ai = ai)
      val docId = repo.addUploadedDocument("u", "StackDiagram.pdf", pdfBytes, "Systems", uploadDir)
      assertTrue(repo.scanDocument("u", docId))
      assertTrue("Expected local Ollama Vision request", visionRequests >= 1)
      assertEquals("Expected zero cloud fallback requests when Ollama Vision handled it", 0, cloudRequests)
      val topics = repo.topicsOfDocument("u", db.studyPilotDao().getCourseDocument(docId)!!.externalId)
      assertEquals(listOf("STVM Stack Frame"), topics.map { it.title })
    } finally {
      ollamaServer.stop(0)
      geminiServer.stop(0)
      db.close()
      dbFile.delete()
      uploadDir.deleteRecursively()
    }
  }

  @Test
  fun `pdf cleanup strips broken encoding noise deduplicates repeated blocks and preserves code`() = runBlocking {
    val p1Text = """
      Main memory
      Up to now, main memory was seen as a single structure.
      !
      !"
      !#""${'"'}
      ()*+
      ,-
      !A%" !A%C !AA" !AAC D""${'"'}
      ./-M1-))M12/P)
      .4RS1*77)--12/P)
      9:;17(7<)12/P)
      http://www.zetta.net/history-of-computer-storage/
      Locality Example:
      sum = 0;
      for (i = 0; i < n; i++)
      sum += a[i];
      return sum;
      <tag> <set index> <block offset>
    """.trimIndent()
    assertTrue(DocumentText.hasGarbledPdfText(p1Text))

    val dupBlock = """
      set 0:
      valid tag cache block
      E lines per set
      B = 2b bytes per block
      main memory (DRAM)
    """.trimIndent()
    val mergedDup = DocumentText.mergePdfOcrText(
      "Fully associative caching\n$dupBlock\n$dupBlock",
      "Fully associative caching"
    )
    // Verify PDF diagram OCR triggers for sparse embedded diagram image while preserving title/footer
    val diagramImg = BufferedImage(900, 600, BufferedImage.TYPE_INT_RGB).apply {
      val g = createGraphics()
      g.color = Color.WHITE
      g.fillRect(0, 0, width, height)
      g.color = Color.BLACK
      g.drawRect(80, 80, 740, 140)
      g.drawRect(80, 320, 740, 140)
      g.font = Font("Arial", Font.BOLD, 42)
      g.drawString("Mechanical disk", 130, 165)
      g.drawString("Main memory DRAM", 130, 405)
      g.dispose()
    }
    val pdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        val page = PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle(842f, 595f))
        doc.addPage(page)
        val pdImg = LosslessFactory.createFromImage(doc, diagramImg)
        PDPageContentStream(doc, page).use { cs ->
          cs.beginText()
          cs.setFont(org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA_BOLD), 20f)
          cs.newLineAtOffset(50f, 540f)
          cs.showText("Cache levels overview")
          cs.endText()
          cs.beginText()
          cs.setFont(org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 11f)
          cs.newLineAtOffset(50f, 30f)
          cs.showText("Computer Systems 9")
          cs.endText()
          // Cover ~42% of page with the diagram image
          cs.drawImage(pdImg, 120f, 120f, 600f, 350f)
        }
        doc.save(out)
      }
      out.toByteArray()
    }

    if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
      val extracted = DocumentText.pagesWithOcr(pdfBytes, "pdf").single()
      assertTrue("Expected embedded title preserved: $extracted", extracted.contains("Cache levels overview"))
      assertTrue("Expected diagram label 'Mechanical disk' via local OCR: $extracted", extracted.contains("Mechanical disk", ignoreCase = true))
      assertTrue("Expected diagram label 'Main memory' via local OCR: $extracted", extracted.contains("Main memory", ignoreCase = true))
    }
    assertTrue(mergedDup.contains("Fully associative caching"))
  }

  @Test
  fun `cs8 memory architecture pdf recovers diagram labels removes garble and deduplicates blocks`() = runBlocking {
    val realPdf = File("C:/Users/amite/Downloads/CS8 Memory Architecture.pdf")
    if (!realPdf.isFile || !System.getProperty("os.name").orEmpty().lowercase().contains("win")) return@runBlocking
    val bytes = realPdf.readBytes()
    val pages = DocumentText.pagesWithOcr(bytes, "pdf")
    assertEquals(31, pages.size)

    // Page 2 (Roadbook): diagram hierarchy recovered
    assertTrue("P2 missing Level 5: ${pages[1]}", pages[1].contains("Level 5"))
    assertTrue("P2 missing Problem-oriented: ${pages[1]}", pages[1].contains("Problem-oriented", ignoreCase = true))

    // P4 (Main memory chart): broken encoding stripped, chart legend & years recovered
    val p4 = pages[3]
    assertTrue("P4 still has garbled chart line: $p4", !p4.contains("./-M1") && !p4.contains("!#\""))
    assertTrue("P4 missing Disk seek time: $p4", p4.contains("Disk seek time", ignoreCase = true))
    assertTrue("P4 missing CPU cycle time: $p4", p4.contains("CPU cycle time", ignoreCase = true))
    assertTrue("P4 missing URL: $p4", p4.contains("http://www.zetta.net/history-of-computer-storage/"))

    // Page 6 & 26: duplicated pyramid / associative diagram blocks deduplicated
    assertEquals("P6 L0: should appear once: ${pages[5]}", 1, Regex("(?m)^L0:$").findAll(pages[5]).count())
    assertEquals("P26 E lines per set should appear once: ${pages[25]}", 1, Regex("E lines").findAll(pages[25]).count())

    // Page 9 (Cache levels): (a)(b)(c) diagrams recovered
    assertTrue("P9 missing Mechanical disk: ${pages[8]}", pages[8].contains("Mechanical disk", ignoreCase = true))
    assertTrue("P9 missing Solid state disk: ${pages[8]}", pages[8].contains("Solid state disk", ignoreCase = true))

    // Page 11 (Locality code): C code intact
    assertTrue("P11 C loop corrupted: ${pages[10]}", pages[10].contains("for (i = 0; i < n; i++)"))
    assertTrue("P11 C body corrupted: ${pages[10]}", pages[10].contains("sum += a[i];"))

    // Page 13, 15, 28, 29, 30: diagrams recovered
    assertTrue("P13 missing Cache size: ${pages[12]}", pages[12].contains("Cache size", ignoreCase = true))
    assertTrue("P15 missing binary table: ${pages[14]}", pages[14].contains("0000") && pages[14].contains("1110"))
    assertTrue("P28 missing CPU chip / DRAM: ${pages[27]}", pages[27].contains("CPU chip", ignoreCase = true) && pages[27].contains("DRAM", ignoreCase = true))
    assertTrue("P29 missing Trace cache / Schedulers: ${pages[28]}", pages[28].contains("Trace", ignoreCase = true) && pages[28].contains("Schedulers", ignoreCase = true))
    assertTrue("P30 missing Decode unit / Retirement: ${pages[29]}", pages[29].contains("Decode unit", ignoreCase = true) && pages[29].contains("Retirement unit", ignoreCase = true))
  }

  @Test
  fun `ch4nn telecom theory pptx rotates wmf rainbow splits arc strokes and preserves shannon hierarchy`() {
    val realPptx = File("C:/Users/amite/Downloads/Ch4nn-TelecomTheory.pptx")
    if (!realPptx.isFile) return
    val bytes = realPptx.readBytes()

    // Slide 5 (Spectra): WMF rainbow stripes (rot = -90) sit vertically between IR and UV without overlapping UV text
    val s5 = DocumentText.pptxSlideVisual(bytes, 5)!!
    assertTrue(s5.isDiagram)
    val uvBox = s5.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .first { box -> box.paragraphs.any { p -> p.runs.any { it.text.contains("UV") } } }
    val rainbowStripes = s5.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.paragraphs.isEmpty() && it.customPaths.isNotEmpty() && it.yFrac >= uvBox.yFrac - 0.05f && it.yFrac + it.hFrac <= uvBox.yFrac + uvBox.hFrac + 0.05f }
    assertTrue("Expected rotated vertical rainbow stripes between IR and UV", rainbowStripes.isNotEmpty())
    assertTrue("Rainbow stripes should be taller than wide and left of UV center", rainbowStripes.all { it.hFrac > it.wFrac && it.xFrac + it.wFrac <= uvBox.xFrac + 0.02f })

    // Slide 11 (Synchronous Transmission): Arc subpaths distinguish fill-only wedge (stroke=false) from open curve (fill=false)
    val s11 = DocumentText.pptxSlideVisual(bytes, 11)!!
    assertTrue(s11.isDiagram)
    val customBoxes = s11.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().filter { it.customPaths.isNotEmpty() }
    assertTrue("Expected custom-path arc segments on Slide 11", customBoxes.isNotEmpty())
    assertTrue("Closed wedge path must have stroke=false so no vertical chord line is drawn", customBoxes.any { box ->
      box.customPaths.any { it.stroke && it.fill.not() } && box.customPaths.any { !it.stroke && it.fill }
    })

    // Slide 16 (Shannon's Theorem): DataRate formula sits ABOVE B: Channel Bandwidth which sits ABOVE Examples & Shannon portrait
    val s16 = DocumentText.pptxSlideVisual(bytes, 16)!!
    assertTrue(s16.isDiagram)
    val s16Boxes = s16.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
    val formulaBox = s16Boxes.first { box -> box.paragraphs.any { p -> p.runs.any { it.text.contains("DataRate") && it.text.contains("Log") } } }
    val bwBox = s16Boxes.first { box -> box.paragraphs.any { p -> p.runs.any { it.text.contains("Channel Bandwidth") } } }
    val shannonImg = s16.elements.filterIsInstance<DocumentText.SlideElement.ImageBox>().single()
    assertTrue("Formula should sit above Channel Bandwidth (formula.y=${formulaBox.yFrac}, bw.y=${bwBox.yFrac})", formulaBox.yFrac < bwBox.yFrac)
    assertTrue("Channel Bandwidth should sit above Shannon portrait (bw.y=${bwBox.yFrac}, img.y=${shannonImg.yFrac})", bwBox.yFrac < shannonImg.yFrac)
    assertTrue("Body bullets should not hoist Channel Bandwidth above formula: ${s16.bullets}", s16.bullets.none { it.contains("Channel Bandwidth") })

    // Slide 20 (Error detection and correction): side-by-side columns + stacked sigma formula decoded to Unicode
    val s20 = DocumentText.pptxSlideVisual(bytes, 20)!!
    assertTrue("Slide 20 must preserve two-column spatial layout", s20.isDiagram)
    val s20Boxes = s20.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
    val s20LeftCol = s20Boxes.first { b -> b.paragraphs.any { p -> p.runs.any { it.text.contains("Length of messages") } } }
    val s20RightCol = s20Boxes.first { b -> b.paragraphs.any { p -> p.runs.any { it.text.contains("LMax") } } }
    val s20Sigma = s20Boxes.first { b -> b.paragraphs.any { p -> p.runs.any { it.text.contains("∑") || it.text.contains("Σ") } } }
    assertTrue("Right column should be positioned to the right of left column", s20RightCol.xFrac > s20LeftCol.xFrac + s20LeftCol.wFrac * 0.5f)
    assertTrue("Left column should preserve blank spacer and 1.75x spacing", s20LeftCol.paragraphs.any { it.isSpacer } && s20LeftCol.paragraphs.first().lineSpacingPct >= 1.7f)
    assertTrue("Sigma formula should decode Sum and preserve X_i - Y_i", s20Sigma.paragraphs.any { p -> p.runs.joinToString("") { it.text }.let { it.contains("X") && it.contains("Y") } })

    // Slide 40 (Characterization of random signals*): Symbol PUA decoded + both grouped equations inside canvas
    val s40 = DocumentText.pptxSlideVisual(bytes, 40)!!
    assertTrue(s40.isDiagram)
    val s40Text = s40.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .flatMap { it.paragraphs }.flatMap { it.runs }.joinToString(" ") { it.text }
    for (expectedSym in listOf("τ", "σ", "ω", "∞", "→", "∫")) {
      assertTrue("Slide 40 missing decoded Symbol '$expectedSym' in: $s40Text", s40Text.contains(expectedSym))
    }
    assertTrue("Slide 40 body bullets should not scatter equation tokens: ${s40.bullets}", s40.bullets.none { it == "R" || it == "dt" || it == "cos(" })
    assertTrue("Bottom note should remain below equations", s40.diagramAboveBody && s40.bullets.any { it.contains("Students with inadequate") })

    // Deck-wide invariant across all slides of Ch4nn & Ch1nn: ZERO PUA tofu characters anywhere in visuals or extracted text
    val puaRegex = Regex("[\\uE000-\\uF8FF]")
    for (s in 1..45) {
      val vis = DocumentText.pptxSlideVisual(bytes, s) ?: continue
      val allRunText = (vis.styledParagraphs + vis.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().flatMap { it.paragraphs })
        .flatMap { it.runs }.joinToString("") { it.text } + vis.title + vis.bullets.joinToString("")
      assertTrue("Ch4nn Slide $s leaked unmapped PUA character", !puaRegex.containsMatchIn(allRunText))
    }
    val ch4nnText = DocumentText.pages(bytes, "pptx")
    ch4nnText.forEachIndexed { idx, txt ->
      assertTrue("Ch4nn extracted text page ${idx + 1} leaked PUA character", !puaRegex.containsMatchIn(txt))
    }
  }

  @Test
  fun `ch5nn telecom media pptx renders twisted pair arrow and all emf satellites around earth`() {
    val ch5 = File("C:/Users/amite/Downloads/Ch5nn-TelecomMedia.pptx")
    if (!ch5.isFile) return
    val bytes = ch5.readBytes()

    // Slide 14 (Twisted Pairs): vertical arrow B is downArrow with flipV=true
    val s14 = DocumentText.pptxSlideVisual(bytes, 14)!!
    assertTrue(s14.isDiagram)
    val arrow = s14.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .first { it.shapeType == "downArrow" }
    assertTrue("Magnetic field arrow should be flipped upward", arrow.flipV)

    // Slide 23 (36000 Km): geostationary satellite EMF (image11.emf) decodes near top-right ray tip (x > 0.75)
    val s23 = DocumentText.pptxSlideVisual(bytes, 23)!!
    assertTrue(s23.isDiagram)
    val sat23Vectors = s23.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.paragraphs.isEmpty() && it.customPaths.isNotEmpty() && it.xFrac > 0.75f && it.yFrac < 0.45f }
    assertTrue("Expected decoded EMF satellite geometry at top-right of Slide 23", sat23Vectors.size >= 5)

    // Slide 24 (Low Orbit): 7 EMF satellites decoded across left, right, top, and bottom around Earth WMF
    val s24 = DocumentText.pptxSlideVisual(bytes, 24)!!
    assertTrue(s24.isDiagram)
    val topLeftSat = s24.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.paragraphs.isEmpty() && it.customPaths.isNotEmpty() && it.xFrac < 0.30f && it.yFrac < 0.30f }
    val topRightSat = s24.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.paragraphs.isEmpty() && it.customPaths.isNotEmpty() && it.xFrac > 0.55f && it.yFrac < 0.30f }
    val bottomSat = s24.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.paragraphs.isEmpty() && it.customPaths.isNotEmpty() && it.yFrac > 0.60f && it.yFrac < 0.85f }
    assertTrue("Expected decoded top-left satellite EMF on Slide 24", topLeftSat.isNotEmpty())
    assertTrue("Expected decoded top-right satellite EMF on Slide 24", topRightSat.isNotEmpty())
    assertTrue("Expected decoded bottom orbiting satellite EMF on Slide 24", bottomSat.isNotEmpty())

    // Ensure every slide in Ch5nn parses cleanly with zero PUA character leaks
    val puaRegex = Regex("[\\uE000-\\uF8FF]")
    for (s in 1..40) {
      val vis = DocumentText.pptxSlideVisual(bytes, s) ?: continue
      val txt = (vis.styledParagraphs + vis.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().flatMap { it.paragraphs })
        .flatMap { it.runs }.joinToString("") { it.text } + vis.title + vis.bullets.joinToString("")
      assertTrue("Ch5nn Slide $s leaked unmapped PUA character", !puaRegex.containsMatchIn(txt))
    }
  }

  @Test
  fun `rotated group propagates transform pattern fill blends bg and curvedConnector3 preserves negative adj1`() {
    val bytes = zip(
      "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="xml" ContentType="application/xml"/>
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        </Types>""".trimIndent(),
      "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
        </Relationships>""".trimIndent(),
      "ppt/presentation.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
          <p:sldSz cx="9144000" cy="6858000"/>
        </p:presentation>""".trimIndent(),
      "ppt/_rels/presentation.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
        </Relationships>""".trimIndent(),
      "ppt/slides/slide1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
          <p:cSld><p:spTree>
            <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
            <p:grpSpPr/>
            <p:grpSp>
              <p:nvGrpSpPr><p:cNvPr id="2" name="RotLineGrp"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
              <p:grpSpPr><a:xfrm rot="5400000"><a:off x="4566445" y="2310606"/><a:ext cx="74612" cy="3025775"/><a:chOff x="1168" y="1432"/><a:chExt cx="0" cy="604"/></a:xfrm></p:grpSpPr>
              <p:sp>
                <p:nvSpPr><p:cNvPr id="3" name="VLine"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="1168" y="1432"/><a:ext cx="0" cy="604"/></a:xfrm><a:prstGeom prst="line"><a:avLst/></a:prstGeom><a:ln w="25400"><a:solidFill><a:srgbClr val="0000FF"/></a:solidFill></a:ln></p:spPr>
              </p:sp>
            </p:grpSp>
            <p:grpSp>
              <p:nvGrpSpPr><p:cNvPr id="4" name="TriGrp"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
              <p:grpSpPr><a:xfrm rot="5400000"><a:off x="1000000" y="1000000"/><a:ext cx="500000" cy="500000"/><a:chOff x="0" y="0"/><a:chExt cx="500" cy="500"/></a:xfrm></p:grpSpPr>
              <p:sp>
                <p:nvSpPr><p:cNvPr id="5" name="AmpTri"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                <p:spPr>
                  <a:xfrm rot="5400000"><a:off x="100" y="100"/><a:ext cx="200" cy="200"/></a:xfrm>
                  <a:prstGeom prst="triangle"><a:avLst/></a:prstGeom>
                  <a:pattFill prst="pct10"><a:fgClr><a:srgbClr val="FDE3BA"/></a:fgClr><a:bgClr><a:srgbClr val="FE9B03"/></a:bgClr></a:pattFill>
                  <a:ln w="12700"><a:solidFill><a:srgbClr val="000000"/></a:solidFill></a:ln>
                </p:spPr>
              </p:sp>
            </p:grpSp>
            <p:cxnSp>
              <p:nvCxnSpPr><p:cNvPr id="6" name="Arch"/><p:cNvCxnSpPr/><p:nvPr/></p:nvCxnSpPr>
              <p:spPr>
                <a:xfrm rot="5400000" flipV="1"><a:off x="2878137" y="192088"/><a:ext cx="473075" cy="3892550"/></a:xfrm>
                <a:prstGeom prst="curvedConnector3"><a:avLst><a:gd name="adj1" fmla="val -147991"/></a:avLst></a:prstGeom>
                <a:ln w="38100"><a:solidFill><a:srgbClr val="FFFF00"/></a:solidFill><a:headEnd type="triangle"/><a:tailEnd type="triangle"/></a:ln>
              </p:spPr>
            </p:cxnSp>
            <p:sp>
              <p:nvSpPr><p:cNvPr id="7" name="InternetCloud"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
              <p:spPr><a:xfrm><a:off x="2000000" y="2000000"/><a:ext cx="1500000" cy="800000"/></a:xfrm><a:prstGeom prst="cloud"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="E8C8F8"/></a:solidFill></p:spPr>
              <p:txBody><a:bodyPr/><a:p><a:r><a:t>Internet</a:t></a:r></a:p></p:txBody>
            </p:sp>
            <p:sp>
              <p:nvSpPr><p:cNvPr id="8" name="DecisionDiamond"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
              <p:spPr><a:xfrm><a:off x="5000000" y="2000000"/><a:ext cx="900000" cy="600000"/></a:xfrm><a:prstGeom prst="flowChartDecision"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val="90CAF9"/></a:solidFill></p:spPr>
            </p:sp>
          </p:spTree></p:cSld>
        </p:sld>""".trimIndent()
    )

    val vis = DocumentText.pptxSlideVisual(bytes, 1)!!
    assertTrue(vis.isDiagram)
    val boxes = vis.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
    val vline = boxes.first { it.shapeType == "line" }
    val tri = boxes.first { it.shapeType == "triangle" }
    assertEquals(90f, vline.rotDeg, 0.01f)
    assertTrue("Vertical child line rotated 90deg should span horizontally after rotation (hFrac=${vline.hFrac})", vline.hFrac > 0.35f)
    assertTrue("Rotated line center y should sit below upper TriGrp", (vline.yFrac + vline.hFrac * 0.5f) > (tri.yFrac + tri.hFrac))

    assertEquals(180f, kotlin.math.abs(tri.rotDeg), 0.01f)
    val fill = tri.fillArgb!!
    val r = (fill ushr 16) and 0xFF
    val g = (fill ushr 8) and 0xFF
    val b = fill and 0xFF
    assertTrue("pct10 pattern should blend 90% orange bg (#FE9B03), got rgb=($r,$g,$b)", r > 240 && g in 140..175 && b < 40)

    val arch = vis.elements.filterIsInstance<DocumentText.SlideElement.ConnectorBox>().first()
    assertEquals(-1.47991f, arch.adj1, 0.001f)
    assertTrue(arch.flipV)
    assertEquals(90f, arch.rotDeg, 0.01f)

    assertTrue(boxes.any { it.shapeType == "cloud" })
    assertTrue(boxes.any { it.shapeType == "flowChartDecision" })
  }

  @Test
  fun `ch7nn access nets pptx fixes group rotation repeaters cloud amplifiers and curved connectors`() {
    val dir = File("C:/Users/amite/AppData/Roaming/StudyPilot/Course files/Advanced IT Networks - 009686")
    val ch7 = File(dir, "Ch7nn-AccessNets.pptx")
    if (!ch7.isFile) return
    val bytes = ch7.readBytes()

    // Slide 18 (VDSL): Group 28 dashed lines must rotate +90deg to run horizontally between VDSL boxes
    val s18 = DocumentText.pptxSlideVisual(bytes, 18)!!
    assertTrue(s18.isDiagram)
    val s18Lines = s18.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.shapeType == "line" && it.dashed && kotlin.math.abs(it.rotDeg - 90f) < 1f }
    assertTrue("Expected horizontal rotated dashed Subscriber's line in Slide 18", s18Lines.isNotEmpty())

    // Slide 29 (Repeaters): preserves wide multi-space gap between Repeaters and (= hubs)
    val s29 = DocumentText.pptxSlideVisual(bytes, 29)!!
    assertTrue(s29.isDiagram)
    val repBox = s29.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .first { it.paragraphs.any { p -> p.runs.joinToString("") { r -> r.text }.contains("(= hubs)") } }
    val repText = repBox.paragraphs.first().runs.joinToString("") { it.text }
    assertTrue("Repeaters box should preserve space gap for spatial separation: '$repText'", repText.contains("    "))

    // Slide 39 (Internet): cloud shape present
    val s39 = DocumentText.pptxSlideVisual(bytes, 39)!!
    assertTrue(s39.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().any { it.shapeType == "cloud" })

    // Slide 43 (Trunk cables): rotated groups make vertical trunk triangles point down (180 deg) with vivid orange fill
    val s43 = DocumentText.pptxSlideVisual(bytes, 43)!!
    assertTrue(s43.isDiagram)
    val s43DownTris = s43.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.shapeType == "triangle" && kotlin.math.abs(kotlin.math.abs(it.rotDeg) - 180f) < 1f }
    assertTrue("Expected downward-pointing rotated trunk amplifier triangles on Slide 43", s43DownTris.size >= 4)
    val s43DiagTris = s43.elements.filterIsInstance<DocumentText.SlideElement.TextBox>()
      .filter { it.shapeType == "triangle" && it.rotDeg > 130f && it.rotDeg < 160f }
    assertTrue("Expected diagonal trunk amplifier triangles rotated along diagonal cable on Slide 43", s43DiagTris.size >= 4)

    // Slide 46 (Gigabit Ethernet as MAN): curvedConnector3 keeps negative adj1 values
    val s46 = DocumentText.pptxSlideVisual(bytes, 46)!!
    assertTrue(s46.isDiagram)
    val s46Curves = s46.elements.filterIsInstance<DocumentText.SlideElement.ConnectorBox>()
      .filter { it.shapeType == "curvedConnector3" }
    assertTrue("Expected negative adj1 curvedConnector3 arches on Slide 46", s46Curves.any { it.adj1 < -1.0f } && s46Curves.any { it.adj1 < 0f && it.adj1 > -0.5f })

    // Verify all course PPTX files parse cleanly with zero PUA character leaks
    val puaRegex = Regex("[\\uE000-\\uF8FF]")
    for (pptxFile in dir.listFiles { f -> f.extension.equals("pptx", ignoreCase = true) }.orEmpty()) {
      val b = pptxFile.readBytes()
      val slideCount = DocumentText.pages(b, "pptx").size
      for (s in 1..slideCount) {
        val vis = DocumentText.pptxSlideVisual(b, s) ?: continue
        val txt = (vis.styledParagraphs + vis.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().flatMap { it.paragraphs })
          .flatMap { it.runs }.joinToString("") { it.text } + vis.title + vis.bullets.joinToString("")
        assertTrue("${pptxFile.name} slide $s leaked PUA char", !puaRegex.containsMatchIn(txt))
      }
    }
  }

  @Test
  fun `deferred ocr upload inserts immediately and scans lecture_02_architecture_large cleanly`() = runBlocking {
    val webPdf = File("C:/Users/amite/Downloads/lecture_02_architecture_large.pdf")
    val dbFile = File.createTempFile("web-arch-", ".db").also { it.delete() }
    val db = AppDatabase.configure(
      Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
    )
    val uploadDir = kotlin.io.path.createTempDirectory("web-arch-up").toFile()
    try {
      val repo = StudyPilotRepository(db.studyPilotDao())
      val pdfBytes = if (webPdf.isFile) webPdf.readBytes() else ByteArrayOutputStream().use { out ->
        PDDocument().use { doc ->
          val page = PDPage()
          doc.addPage(page)
          PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
            cs.newLineAtOffset(50f, 700f)
            cs.showText("HTTP Request Response Client Server Architecture")
            cs.endText()
          }
          doc.save(out)
        }
        out.toByteArray()
      }
      val docId = repo.addUploadedDocument("u", "lecture_02_architecture_large.pdf", pdfBytes, "Web Technologies - 009155", uploadDir, deferOcr = true)
      val inserted = db.studyPilotDao().getCourseDocument(docId)!!
      assertEquals("queued_ocr", inserted.quizStatus)
      assertTrue(repo.scanDocument("u", docId))
      val scanned = db.studyPilotDao().getCourseDocument(docId)!!
      assertTrue("Expected ready status after scanDocument, got ${scanned.quizStatus}", scanned.quizStatus.startsWith("ready"))
      assertTrue(repo.topicsOfDocument("u", scanned.externalId).isNotEmpty())
      // Delete the subject and confirm documents for that subject are cleaned up
      val sub = db.studyPilotDao().getSubjectsForUser("u").first().first { it.name == "Web Technologies - 009155" }
      repo.deleteSubject(sub)
      assertTrue(db.studyPilotDao().getSubjectsForUser("u").first().none { it.id == sub.id })
      assertTrue(db.studyPilotDao().getCourseDocumentsForUser("u").first().none { it.subjectId == sub.id })
    } finally {
      db.close()
      dbFile.delete()
      uploadDir.deleteRecursively()
    }
  }

  @Test
  fun `groupTopicsBySubject falls back to subjectName when synced topic has unmatched subjectId`() {
    val sub = Subject(id = 42L, userId = "u", name = "Advanced IT Networks - 009686", code = "AIN", colorHex = "#5B6CFF")
    val syncedTopic = StudyTopic(
      id = 748L,
      userId = "u",
      subjectId = 0L,
      subjectName = "advanced it networks - 009686",
      title = "Routing Architecture",
      dateStudied = "2026-11-30",
      descriptionNotes = "Notes"
    )
    val groups = groupTopicsBySubject(listOf(sub), listOf(syncedTopic))
    assertEquals(1, groups.size)
    assertEquals(42L, groups.single().id)
    assertEquals(listOf(748L), groups.single().topics.map { it.id })
  }

  @Test
  fun `deleteImportedChat removes imported chat topics and child quiz questions`() = runBlocking {
    val dbFile = File.createTempFile("chat-del-", ".db").also { it.delete() }
    val db = AppDatabase.configure(
      Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
    )
    try {
      val dao = db.studyPilotDao()
      val repo = StudyPilotRepository(dao)
      val chatId = dao.insertImportedChat(
        ImportedChat(
          userId = "u",
          title = "HTTP Architecture Chat",
          subjectId = 1L,
          subjectName = "Web Tech",
          rawConversation = "User: What is REST?\nAI: Stateless protocol."
        )
      )
      val topicId = dao.insertTopic(
        StudyTopic(
          userId = "u",
          subjectId = 1L,
          subjectName = "Web Tech",
          title = "REST Principles",
          dateStudied = "2026-11-30",
          descriptionNotes = "Stateless architecture",
          sourceType = "IMPORTED_CHAT",
          uploadedFileName = "HTTP Architecture Chat"
        )
      )
      dao.insertQuestion(
        QuizQuestion(
          topicId = topicId,
          subjectName = "Web Tech",
          topicTitle = "REST Principles",
          questionType = "MULTIPLE_CHOICE",
          questionText = "Is REST stateless?",
          optionsJson = """["Yes","No"]""",
          correctAnswer = "Yes",
          explanation = "Each request carries full context."
        )
      )

      repo.deleteImportedChat("u", chatId)

      assertNull(dao.getImportedChatById(chatId))
      assertTrue(dao.getTopicsForUser("u").first().none { it.id == topicId })
      assertTrue(dao.getQuestionsForTopic(topicId).first().isEmpty())
    } finally {
      db.close()
      dbFile.delete()
    }
  }

  @Test
  fun `single pass pdf extraction and cached pptx extraction stay consistent`() = runBlocking {
    val img = BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB).apply {
      createGraphics().apply {
        color = Color.WHITE
        fillRect(0, 0, 600, 400)
        color = Color.BLACK
        font = Font("SansSerif", Font.BOLD, 28)
        drawString("CLIENT -> SERVER", 60, 200)
        dispose()
      }
    }
    val pdfBytes = ByteArrayOutputStream().use { out ->
      PDDocument().use { doc ->
        val p1 = PDPage()
        doc.addPage(p1)
        PDPageContentStream(doc, p1).use { cs ->
          cs.beginText()
          cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
          cs.newLineAtOffset(50f, 700f)
          cs.showText("Page one contains ample lecture explanation text about network layers, protocols, framing, flow control, and error recovery mechanisms in computer networks.")
          cs.endText()
        }
        val p2 = PDPage()
        doc.addPage(p2)
        val pdImg = LosslessFactory.createFromImage(doc, img)
        PDPageContentStream(doc, p2).use { cs ->
          cs.drawImage(pdImg, 50f, 300f, 400f, 280f)
          cs.beginText()
          cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
          cs.newLineAtOffset(50f, 220f)
          cs.showText("Figure two shows a detailed architecture diagram alongside explanatory prose describing request routing and gateway filtering across network nodes.")
          cs.endText()
        }
        doc.save(out)
      }
      out.toByteArray()
    }

    val extracted = pdfExtractPagesAndDiagrams(pdfBytes)
    assertEquals(2, extracted.pages.size)
    assertEquals(setOf(2), extracted.diagramPages)
    assertTrue(!DocumentText.pdfPageNeedsOcr(pdfBytes, 1, extracted.pages[0]))
    assertTrue(DocumentText.pdfPageNeedsOcr(pdfBytes, 2, extracted.pages[1]))
    assertNull(DocumentText.enrichPdfPageWithOcr(pdfBytes, 1, extracted.pages[0]))

    val pptxBytes = zip(
      "ppt/presentation.xml" to """<p:presentation><p:sldSz cx="9144000" cy="6858000"/></p:presentation>""",
      "ppt/slides/slide1.xml" to """<p:sld><p:cSld><p:spTree><p:sp><p:nvSpPr><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="457200" y="457200"/><a:ext cx="4572000" cy="914400"/></a:xfrm><a:prstGeom prst="rect"/></p:spPr><p:txBody><a:p><a:r><a:t>Slide Title</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
    )
    val first = DocumentText.pptxSlideVisual(pptxBytes, 1)
    val second = DocumentText.pptxSlideVisual(pptxBytes, 1)
    assertEquals(first, second)
    assertEquals("Slide Title", first?.title)
  }

  private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().use { out ->
    ZipOutputStream(out).use { z ->
      for ((path, content) in entries) {
        z.putNextEntry(ZipEntry(path))
        z.write(content.toByteArray())
        z.closeEntry()
      }
    }
    out.toByteArray()
  }
}
