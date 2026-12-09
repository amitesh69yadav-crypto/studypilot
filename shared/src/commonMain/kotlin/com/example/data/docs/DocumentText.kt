package com.example.data.docs

import androidx.compose.ui.graphics.ImageBitmap
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

internal data class PdfExtractResult(
  val pages: List<String>,
  val diagramPages: Set<Int>
)

/** Text of a PDF, one string per page; empty when the file can't be read (or is only scanned images). */
expect fun pdfPages(bytes: ByteArray): List<String>

/** Fast embedded-text read of at most the first [maxPages] PDF pages (zero OCR). */
internal expect fun pdfFirstPages(bytes: ByteArray, maxPages: Int = 2): List<String>

/** Single-pass extraction of per-page PDF text and 1-based diagram-heavy page numbers. */
internal expect fun pdfExtractPagesAndDiagrams(bytes: ByteArray): PdfExtractResult

/** True if 1-based [pageNumber] embeds a large diagram raster image. */
internal expect fun pdfPageHasDiagramImage(bytes: ByteArray, pageNumber: Int): Boolean

/** Returns 1-based page numbers of a PDF that contain significant raster diagram/figure images. */
internal expect fun pdfDiagramPages(bytes: ByteArray): Set<Int>

internal enum class XmlToken { START_TAG, END_TAG, TEXT }

internal fun interface XmlVisitor {
  fun onToken(token: XmlToken, localName: String, text: String?, attr: (String) -> String?)
}

internal expect fun streamXml(bytes: ByteArray, visitor: XmlVisitor)

/** Runs on-device OCR on an image (.png, .jpg, .jpeg, .webp). Returns recognized text or empty string if unavailable. */
expect suspend fun ocrImage(bytes: ByteArray): String

/** Runs on-device OCR on the requested 1-based page numbers of a scanned PDF. */
expect suspend fun ocrScannedPdfPages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, String>

/** Renders requested 1-based PDF pages into full-color PNG byte arrays for local/cloud vision models. */
internal expect suspend fun renderPdfPagesAsImages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, ByteArray>

/** Decodes encoded image bytes (PNG/JPEG/WebP) into a Compose [ImageBitmap] for in-app preview. */
expect fun decodeImageBitmap(bytes: ByteArray): ImageBitmap?

/**
 * Text from course files, page by page (slide by slide for presentations), so answers can cite where
 * something came from. PDF, PowerPoint (.pptx) and Word (.docx); older .ppt/.doc aren't supported.
 */
object DocumentText {
  /** "pdf", "pptx", "xlsx", "docx", or "image" for a file name or content type; null for anything else. */
  fun typeOf(fileName: String, contentType: String = ""): String? {
    val name = fileName.lowercase()
    val ct = contentType.lowercase()
    return when {
      name.endsWith(".pdf") || ct == "application/pdf" -> "pdf"
      name.endsWith(".pptx") || ct.contains("presentationml") -> "pptx"
      name.endsWith(".xlsx") || ct.contains("spreadsheetml") -> "xlsx"
      name.endsWith(".docx") || ct.contains("wordprocessingml") -> "docx"
      name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp") || ct.startsWith("image/") -> "image"
      else -> null
    }
  }

  fun pages(bytes: ByteArray, type: String): List<String> = runCatching {
    when (type) {
      "pdf" -> pdfPages(bytes).map { cleanPdfPage(it).text }
      "pptx", "xlsx", "docx" -> OoxmlExtractor.extract(bytes, type).map { tidy(it) }
      else -> emptyList()
    }
  }.getOrDefault(emptyList())

  /**
   * Lightweight header/first-pages text peek used for fast relevance filtering and subject matching
   * without running full-document extraction or OCR.
   */
  fun quickPeek(bytes: ByteArray, type: String, maxPages: Int = 2): String = runCatching {
    when (type) {
      "pdf" -> pdfFirstPages(bytes, maxPages).joinToString("\n") { cleanPdfPage(it).text }
      "pptx", "xlsx", "docx" -> OoxmlExtractor.extract(bytes, type).take(maxPages).joinToString("\n") { tidy(it) }
      else -> ""
    }
  }.getOrDefault("")

  /** True if [raw] contains broken-font/symbol-garbled PDF lines (e.g. broken ToUnicode CMap). */
  fun hasGarbledPdfText(raw: String): Boolean = analyzeGarbledPdfLines(raw).hasGarble

  /** True if [pageNum] (1-based) in PDF [bytes] likely missed diagram or chart text and needs OCR. */
  fun pdfPageNeedsOcr(bytes: ByteArray, pageNum: Int, existingText: String): Boolean {
    if (existingText.contains("[Diagram / Visual Text]")) return false
    if (existingText.isBlank() || hasGarbledPdfText(existingText)) return true
    if (existingText.trim().length < 100) return true
    return pdfPageHasDiagramImage(bytes, pageNum)
  }

  /** True if 1-based [pageNum] in PDF [bytes] embeds a large raster diagram image. */
  fun pdfPageHasDiagram(bytes: ByteArray, pageNum: Int): Boolean = pdfPageHasDiagramImage(bytes, pageNum)

  /**
   * Runs on-device OCR for a single 1-based [pageNum] without re-extracting text across the entire PDF.
   * Returns merged page text when OCR added content, or null if no update was needed or produced.
   */
  suspend fun enrichPdfPageWithOcr(bytes: ByteArray, pageNum: Int, existingText: String): String? {
    if (pageNum <= 0 || !pdfPageNeedsOcr(bytes, pageNum, existingText)) return null
    val ocrText = runCatching { ocrScannedPdfPages(bytes, listOf(pageNum))[pageNum] }.getOrNull().orEmpty()
    if (ocrText.isBlank()) return null
    return mergePdfOcrText(existingText, ocrText)
  }

  /**
   * Extracts text client-side first and runs on-device OCR on images, blank/scanned PDF pages,
   * garbled-font chart pages, sparse-text pages, and pages containing large diagram images before
   * any cloud AI call is made.
   */
  suspend fun pagesWithOcr(
    bytes: ByteArray,
    type: String,
    selectedPages: Set<Int>? = null
  ): List<String> {
    if (type == "image") {
      val text = tidy(runCatching { ocrImage(bytes) }.getOrDefault(""))
      return listOf(text)
    }
    if (type != "pdf") return pages(bytes, type)

    val extracted = runCatching { pdfExtractPagesAndDiagrams(bytes) }
      .getOrDefault(PdfExtractResult(emptyList(), emptySet()))
    val rawPages = extracted.pages
    if (rawPages.isEmpty()) return emptyList()
    val cleaned = rawPages.map { cleanPdfPage(it) }
    val base = cleaned.map { it.text }.toMutableList()
    val diagramPages = extracted.diagramPages

    val ocrCandidates = base.mapIndexedNotNull { idx, text ->
      val pageNum = idx + 1
      val isSelected = selectedPages == null || pageNum in selectedPages
      val needsOcr = isSelected && (
        text.isBlank() ||
          cleaned[idx].hadGarble ||
          pageNum in diagramPages ||
          text.length < 100
        )
      if (needsOcr) pageNum else null
    }
    if (ocrCandidates.isNotEmpty()) {
      val ocrResults = runCatching { ocrScannedPdfPages(bytes, ocrCandidates) }.getOrDefault(emptyMap())
      ocrResults.forEach { (pageNum, ocrText) ->
        val idx = pageNum - 1
        if (idx in base.indices && ocrText.isNotBlank()) {
          base[idx] = mergePdfOcrText(base[idx], ocrText)
        }
      }
    }
    return base
  }

  data class SlideRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val fontSizePt: Float = 18f,
    val colorArgb: Int? = null,
    val baselinePct: Float = 0f
  )

  data class SlideParagraph(
    val level: Int = 0,
    val align: String = "l",
    val bullet: String? = null,
    val bulletColorArgb: Int? = null,
    val marginLeftPt: Float? = null,
    val indentPt: Float? = null,
    val lineSpacingPct: Float = 1.06f,
    val isSpacer: Boolean = false,
    val runs: List<SlideRun> = emptyList()
  )

  sealed interface SlidePathOp {
    data class MoveTo(val x: Float, val y: Float) : SlidePathOp
    data class LineTo(val x: Float, val y: Float) : SlidePathOp
    data class QuadTo(val cx: Float, val cy: Float, val x: Float, val y: Float) : SlidePathOp
    data class CubicTo(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float) : SlidePathOp
    data object Close : SlidePathOp
  }

  data class SlideGradientStop(
    val posFrac: Float,
    val colorArgb: Int
  )

  data class CustomShapePath(
    val width: Float,
    val height: Float,
    val ops: List<SlidePathOp>,
    val stroke: Boolean = true,
    val fill: Boolean = true
  )

  sealed interface SlideElement {
    val xFrac: Float
    val yFrac: Float
    val wFrac: Float
    val hFrac: Float

    data class TextBox(
      override val xFrac: Float,
      override val yFrac: Float,
      override val wFrac: Float,
      override val hFrac: Float,
      val fillArgb: Int? = null,
      val gradientStops: List<SlideGradientStop> = emptyList(),
      val gradientRadial: Boolean = false,
      val gradientAngleDeg: Float = 90f,
      val strokeArgb: Int? = null,
      val strokeWidthPt: Float = 0f,
      val dashed: Boolean = false,
      val shapeType: String = "rect",
      val rotDeg: Float = 0f,
      val flipH: Boolean = false,
      val flipV: Boolean = false,
      val adj1: Float? = null,
      val adj2: Float? = null,
      val adj3: Float? = null,
      val adj4: Float? = null,
      val customPaths: List<CustomShapePath> = emptyList(),
      val headArrow: String? = null,
      val tailArrow: String? = null,
      val verticalAlign: String = "t",
      val paragraphs: List<SlideParagraph> = emptyList()
    ) : SlideElement

    data class ConnectorBox(
      override val xFrac: Float,
      override val yFrac: Float,
      override val wFrac: Float,
      override val hFrac: Float,
      val shapeType: String = "straightConnector1",
      val adj1: Float = 0.5f,
      val rotDeg: Float = 0f,
      val flipH: Boolean = false,
      val flipV: Boolean = false,
      val strokeArgb: Int? = null,
      val strokeWidthPt: Float = 1.5f,
      val dashed: Boolean = false,
      val headArrow: String? = null,
      val tailArrow: String? = null
    ) : SlideElement

    data class ImageBox(
      override val xFrac: Float,
      override val yFrac: Float,
      override val wFrac: Float,
      override val hFrac: Float,
      val imageIndex: Int,
      val strokeArgb: Int? = null,
      val strokeWidthPt: Float = 0f,
      val rotDeg: Float = 0f,
      val flipH: Boolean = false,
      val flipV: Boolean = false
    ) : SlideElement
  }

  data class SlideVisual(
    val slideNumber: Int,
    val title: String,
    val bullets: List<String>,
    val notes: String,
    val images: List<ByteArray>,
    val slideWidthPt: Float = 720f,
    val slideHeightPt: Float = 540f,
    val diagramWidthPt: Float = 720f,
    val diagramHeightPt: Float = 540f,
    val backgroundArgb: Int? = null,
    val isDiagram: Boolean = false,
    val diagramAboveBody: Boolean = false,
    val preserveOriginalColors: Boolean = false,
    val imageWidthFracs: List<Float> = emptyList(),
    val elements: List<SlideElement> = emptyList(),
    val styledParagraphs: List<SlideParagraph> = emptyList()
  )

  /** Extracts structured slide content (title, bullets, notes, embedded images, diagrams) for in-app PPTX slide cards. */
  fun pptxSlideVisual(bytes: ByteArray, slideNumber: Int): SlideVisual? =
    OoxmlExtractor.extractPptxSlideVisual(bytes, slideNumber)?.let {
      SlideVisual(
        slideNumber = it.slideNumber,
        title = it.title,
        bullets = it.bullets,
        notes = it.notes,
        images = it.images,
        slideWidthPt = it.slideWidthPt,
        slideHeightPt = it.slideHeightPt,
        diagramWidthPt = it.diagramWidthPt,
        diagramHeightPt = it.diagramHeightPt,
        backgroundArgb = it.backgroundArgb,
        isDiagram = it.isDiagram,
        diagramAboveBody = it.diagramAboveBody,
        preserveOriginalColors = it.preserveOriginalColors,
        imageWidthFracs = it.imageWidthFracs,
        elements = it.elements,
        styledParagraphs = it.styledParagraphs
      )
    }

  /** Renders requested 1-based PDF pages into full-color PNG byte arrays for local/cloud vision reading. */
  suspend fun renderPagesAsImages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, ByteArray> =
    runCatching { renderPdfPagesAsImages(bytes, pageIndices) }.getOrDefault(emptyMap())

  /** Human-readable unit label for split-pane selection (slide, sheet name, section, or page). */
  fun unitLabel(type: String, oneBasedIndex: Int, text: String): String = when (type) {
    "pptx" -> "Slide $oneBasedIndex"
    "xlsx" -> {
      val firstLine = text.lineSequence().firstOrNull()?.trim().orEmpty()
      if (firstLine.startsWith("[Sheet: ") && firstLine.endsWith("]")) {
        firstLine.removePrefix("[Sheet: ").removeSuffix("]").trim().ifBlank { "Sheet $oneBasedIndex" }
      } else {
        "Sheet $oneBasedIndex"
      }
    }
    "docx" -> "Section $oneBasedIndex"
    "image" -> "Image $oneBasedIndex"
    else -> "Page $oneBasedIndex"
  }

  private fun tidy(text: String) = text
    .replace(Regex("[ \t]+\n"), "\n")
    .replace(Regex("(?<=\\S)[ \t]+"), " ")
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()

  private data class CleanedPdfPage(val text: String, val hadGarble: Boolean)
  private data class GarbleAnalysis(val hasGarble: Boolean, val cleanText: String)

  private fun cleanPdfPage(raw: String): CleanedPdfPage {
    val deduped = deduplicatePdfBlocks(tidy(raw))
    val garble = analyzeGarbledPdfLines(deduped)
    return CleanedPdfPage(tidy(garble.cleanText), garble.hasGarble)
  }

  /**
   * Removes verbatim repeated multi-line blocks caused by duplicated Form XObjects or shadow layers
   * in exported slide PDFs while keeping single repeated table cells or short diagram tokens intact.
   */
  private fun deduplicatePdfBlocks(text: String): String {
    if (text.isBlank()) return text
    val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.size < 8) return text
    val norm = lines.map { it.lowercase().replace(Regex("\\s+"), " ") }
    val skip = BooleanArray(lines.size)
    var i = 0
    while (i < lines.size) {
      if (skip[i]) {
        i++
        continue
      }
      var bestLen = 0
      for (j in 0 until i) {
        if (skip[j]) continue
        var k = 0
        while (j + k < i && i + k < lines.size && !skip[j + k] && !skip[i + k] && norm[j + k] == norm[i + k]) {
          k++
        }
        if (k > bestLen) bestLen = k
      }
      if (bestLen >= 4) {
        val slice = norm.subList(i, i + bestLen)
        val totalChars = lines.subList(i, i + bestLen).sumOf { it.length }
        if (slice.toSet().size >= 3 && totalChars >= 40) {
          for (m in 0 until bestLen) skip[i + m] = true
          i += bestLen
          continue
        }
      }
      i++
    }
    if (skip.none { it }) return text
    return lines.filterIndexed { idx, _ -> !skip[idx] }.joinToString("\n")
  }

  private fun isAllowedPunctuationLine(t: String): Boolean {
    if (t.isEmpty()) return true
    if (t in setOf("•", "-", "–", "—", "*", "+", "=", "...", ". . .", "• • •", "---", "===", "{", "}", "(", ")", "|")) {
      return true
    }
    return t.all { it == '•' || it == '·' || it == '.' || it == '-' || it == '_' || it == ' ' } && t.length <= 16
  }

  private fun isCorruptEncodingToken(rawTok: String): Boolean {
    if (rawTok.isEmpty()) return false
    if (rawTok.contains('\uFFFD')) return true
    val low = rawTok.lowercase()
    if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("www.")) return false
    if (!rawTok.any { it.isLetterOrDigit() }) {
      return rawTok.length >= 2 && !isAllowedPunctuationLine(rawTok)
    }
    if (rawTok.length < 2) return false
    if (rawTok.startsWith("<") && rawTok.endsWith(">")) return false
    if ((rawTok.endsWith("++") || rawTok.endsWith("++)") || rawTok.endsWith("--") || rawTok.endsWith("--)"))) return false
    val unbalancedClose = (rawTok.count { it == ')' } - rawTok.count { it == '(' }).coerceAtLeast(0)
    // Allow normal single list markers like "1)" or "(a)" or "w)" without inner symbol soup.
    val extraClose = if (unbalancedClose == 1 && rawTok.endsWith(")") && rawTok.dropLast(1).all { it.isLetterOrDigit() }) 0 else unbalancedClose
    val weirdSyms = rawTok.count { it in "!\"#$%&*;<=>?\\^`~" } + extraClose
    if (weirdSyms >= 2) return true
    if (rawTok.count { it == '"' } >= 2 && rawTok.any { it.isUpperCase() || it.isDigit() }) return true
    return false
  }

  private fun isGarbledPdfLine(line: String, pageHasOtherGarble: Boolean): Boolean {
    val trimmed = line.trim()
    if (trimmed.isEmpty() || isAllowedPunctuationLine(trimmed)) return false
    if (!trimmed.any { it.isLetterOrDigit() }) {
      return pageHasOtherGarble || trimmed.length >= 2
    }
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val corruptCount = tokens.count { isCorruptEncodingToken(it) }
    if (corruptCount == 0) return false
    // Strip lines dominated by corrupt tokens, or single long corrupt chart-legend strings (e.g. "./-M1-))M12/P)").
    return corruptCount * 2 >= tokens.size || (tokens.size == 1 && tokens[0].length >= 6)
  }

  private fun analyzeGarbledPdfLines(text: String): GarbleAnalysis {
    val lines = text.split('\n')
    val strongFlags = lines.map { line ->
      val t = line.trim()
      t.isNotEmpty() && !isAllowedPunctuationLine(t) && (
        (!t.any { it.isLetterOrDigit() } && t.length >= 2) ||
          isGarbledPdfLine(t, pageHasOtherGarble = false)
        )
    }
    val hasStrongGarble = strongFlags.count { it } >= 2 || lines.any { t ->
      t.trim().split(Regex("\\s+")).count { isCorruptEncodingToken(it) } >= 2
    }
    if (!hasStrongGarble && strongFlags.none { it }) return GarbleAnalysis(false, text)
    val kept = lines.filterIndexed { idx, line -> !strongFlags[idx] && !isGarbledPdfLine(line, hasStrongGarble) }
    return GarbleAnalysis(hasGarble = true, cleanText = kept.joinToString("\n"))
  }

  private fun isCleanOcrLine(line: String): Boolean {
    val t = line.trim()
    if (t.length < 2) return false
    if (isGarbledPdfLine(t, pageHasOtherGarble = true)) return false
    val tokens = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
    var meaningfulTokens = 0
    for (tok in tokens) {
      val core = tok.trim(',', '.', ';', ':', '(', ')', '[', ']', '"', '\'', '!', '?')
      if (core.isEmpty()) continue
      val letters = core.count { it.isLetter() }
      val digits = core.count { it.isDigit() }
      val maxRun = Regex("(.)\\1{2,}").containsMatchIn(core.lowercase())
      val ilCount = core.count { it == 'i' || it == 'l' || it == 'I' }
      val isAllCapsAcronym = core.length in 2..8 && core.all { it.isUpperCase() || it.isDigit() || it == '-' || it == '/' } && letters >= 1
      val isNumberLike = digits >= 2 && core.all { it.isDigit() || it == ',' || it == '.' || it == '-' || it == '+' || it == '/' }
      val isWord = letters >= 2 && !maxRun && (core.length < 4 || ilCount * 100 / core.length < 65) &&
        core.any { it.lowercaseChar() in "aeiouy" }
      if (isAllCapsAcronym || isNumberLike || isWord) meaningfulTokens++
    }
    return meaningfulTokens >= 1
  }

  /**
   * Appends clean diagram/chart lines recovered by on-device OCR without clobbering existing
   * clean embedded PDF text or re-emitting already extracted headings/footers/bullets.
   */
  internal fun mergePdfOcrText(cleanBase: String, ocrRaw: String): String {
    val ocrLines = ocrRaw
      .split('\n')
      .map { tidy(it) }
      .filter { it.isNotBlank() && isCleanOcrLine(it) }
    if (cleanBase.isBlank()) {
      val fallback = ocrLines.ifEmpty { ocrRaw.split('\n').map { tidy(it) }.filter { it.isNotBlank() } }
      return tidy(fallback.joinToString("\n"))
    }
    if (ocrLines.isEmpty()) return cleanBase

    val existingLines = cleanBase.lines().map { it.lowercase().replace(Regex("\\s+"), " ").trim() }.toSet()
    val existingTokens = Regex("[a-z0-9]{2,}").findAll(cleanBase.lowercase()).map { it.value }.toSet()
    val novelLines = ArrayList<String>()
    val seenNovel = LinkedHashSet<String>()
    for (line in ocrLines) {
      val norm = line.lowercase().replace(Regex("\\s+"), " ").trim()
      if (norm in existingLines || !seenNovel.add(norm)) continue
      if (line.matches(Regex("\\d{1,3}"))) continue
      val toks = Regex("[a-z0-9]{2,}").findAll(norm).map { it.value }.toList()
      if (toks.isEmpty()) continue
      val novelToks = toks.count { it !in existingTokens }
      // Keep lines introducing substantial new diagram/chart vocabulary or binary/numeric sequences.
      if (novelToks >= 1 && (novelToks * 4 >= toks.size || toks.any { it.length >= 4 && it.all { ch -> ch == '0' || ch == '1' } })) {
        novelLines += line
      }
    }
    if (novelLines.isEmpty()) return cleanBase
    return tidy(cleanBase + "\n\n[Diagram / Visual Text]\n" + novelLines.joinToString("\n"))
  }

  private fun zipEntries(bytes: ByteArray, keep: (String) -> Boolean): Map<String, String> {
    val out = HashMap<String, String>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      while (true) {
        val e = zip.nextEntry ?: break
        if (!e.isDirectory && keep(e.name)) out[e.name] = zip.readBytes().toString(Charsets.UTF_8)
      }
    }
    return out
  }

  private val textRun = Regex("<a:t>([^<]*)</a:t>|<w:t(?: [^>]*)?>([^<]*)</w:t>|<a:br/>|</a:p>|</w:p>|<w:tab/>|<w:br/>")

  /** Visible text of an Office XML part: runs joined, paragraphs on their own lines. */
  private fun xmlText(xml: String): String = buildString {
    textRun.findAll(xml).forEach { m ->
      val run = m.groupValues[1].ifEmpty { m.groupValues[2] }
      when {
        run.isNotEmpty() -> append(unescape(run))
        m.value == "<w:tab/>" -> append(' ')
        else -> append('\n')
      }
    }
  }

  private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

  /** Each slide's text followed by its speaker notes, in slide order. */
  private fun slides(bytes: ByteArray): List<String> {
    val parts = zipEntries(bytes) { it.startsWith("ppt/slides/slide") || it.startsWith("ppt/notesSlides/notesSlide") }
    fun number(name: String) = Regex("""(\d+)\.xml$""").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val slides = parts.filterKeys { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }.toSortedMap(compareBy(::number))
    return slides.map { (name, xml) ->
      val notes = parts["ppt/notesSlides/notesSlide${number(name)}.xml"]?.let(::xmlText)?.trim()
        // Notes slides repeat the slide number; keep only real notes.
        ?.takeIf { it.length > 3 && !it.matches(Regex("""\d+""")) }
      xmlText(xml) + if (notes != null) "\n\nNotes: $notes" else ""
    }
  }

  private val PARAGRAPH = Regex("<w:p[ >].*?</w:p>|<w:p/>", RegexOption.DOT_MATCHES_ALL)
  private val HEADING_STYLE = Regex("""<w:pStyle w:val="(Heading[123]|Title|Kop[123]|Titel)"""", RegexOption.IGNORE_CASE)

  /**
   * A Word document as sections: a new one at each heading (Heading 1-3 or Title), or, when it has no
   * headings, every ~2,500 characters at a paragraph break. Each section is read like a slide.
   */
  private fun docxSections(bytes: ByteArray): List<String> {
    val xml = zipEntries(bytes) { it == "word/document.xml" }["word/document.xml"] ?: return emptyList()
    val paragraphs = PARAGRAPH.findAll(xml).map { it.value }.toList()
    val headed = paragraphs.any { HEADING_STYLE.containsMatchIn(it) }
    val sections = mutableListOf<StringBuilder>()
    var current = StringBuilder()
    for (p in paragraphs) {
      val text = xmlText(p).trim()
      val startsNew = if (headed) HEADING_STYLE.containsMatchIn(p) else current.length > 2500
      if (startsNew && current.isNotBlank()) {
        sections += current
        current = StringBuilder()
      }
      if (text.isNotEmpty()) current.append(text).append('\n')
    }
    if (current.isNotBlank()) sections += current
    return sections.map { it.toString() }
  }
}
