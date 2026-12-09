package com.example.data.docs

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Extracts text from Office Open XML packages (.pptx, .xlsx, .docx) using ZipInputStream and the
 * platform's streaming XML parser ([streamXml]: XmlPullParser on Android, StAX on Desktop).
 */
internal object OoxmlExtractor {

  data class PptxSlideVisual(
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
    val elements: List<DocumentText.SlideElement> = emptyList(),
    val styledParagraphs: List<DocumentText.SlideParagraph> = emptyList()
  )

  fun extract(bytes: ByteArray, type: String): List<String> {
    val entries = unzip(bytes)
    return when (type) {
      "pptx" -> extractPptx(entries)
      "xlsx" -> extractXlsx(entries)
      "docx" -> extractDocx(entries)
      else -> emptyList()
    }
  }

  private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
    val map = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        if (!entry.isDirectory) {
          map[entry.name] = zip.readBytes()
        }
        zip.closeEntry()
        entry = zip.nextEntry
      }
    }
    return map
  }

  private fun extractPptx(entries: Map<String, ByteArray>): List<String> {
    val slideRegex = Regex("""^ppt/slides/slide(\d+)\.xml$""")
    val slides = entries.keys
      .mapNotNull { path -> slideRegex.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()?.let { it to path } }
      .sortedBy { it.first }

    return slides.map { (num, slidePath) ->
      val visual = PptxVisualParser.extractSlideVisualFromEntries(entries, num)
      val visualText = if (visual != null && (visual.title.isNotBlank() || visual.bullets.isNotEmpty() || visual.elements.isNotEmpty())) {
        buildString {
          val seen = LinkedHashSet<String>()
          fun appendUniqueLine(line: String) {
            val clean = line.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty() || !seen.add(clean)) return
            if (isNotEmpty()) append('\n')
            append(line.trimEnd())
          }
          if (visual.title.isNotBlank()) appendUniqueLine(visual.title)
          visual.bullets.forEach { appendUniqueLine(it) }
          visual.elements.filterIsInstance<DocumentText.SlideElement.TextBox>().forEach { box ->
            box.paragraphs.filter { !it.isSpacer }.forEach { para ->
              val txt = para.runs.joinToString("") { it.text }.trim()
              if (txt.isNotEmpty()) appendUniqueLine(txt)
            }
          }
        }
      } else ""
      val slideText = visualText.ifBlank {
        val slideBytes = entries[slidePath] ?: ByteArray(0)
        extractDrawingParagraphs(slideBytes, skipFields = false)
      }

      val relsPath = "ppt/slides/_rels/slide$num.xml.rels"
      val notesPath = entries[relsPath]?.let { rels ->
        findRelsTargets(rels) { type, _ -> type.endsWith("/notesSlide") || type == "notesSlide" }
          .firstOrNull()
          ?.let { resolveZipTarget("ppt/slides/", it) }
      } ?: "ppt/notesSlides/notesSlide$num.xml"

      val notesText = entries[notesPath]?.let { extractDrawingParagraphs(it, skipFields = true) }.orEmpty()
      when {
        slideText.isBlank() && notesText.isBlank() -> ""
        notesText.isBlank() -> slideText
        slideText.isBlank() -> "Notes: $notesText"
        else -> "$slideText\nNotes: $notesText"
      }
    }
  }

  fun extractPptxSlideVisual(bytes: ByteArray, slideNumber: Int): PptxSlideVisual? =
    PptxVisualParser.extractSlideVisual(bytes, slideNumber)

  fun extractText(xmlBytes: ByteArray, skipFields: Boolean): String =
    extractDrawingParagraphs(xmlBytes, skipFields)

  private fun extractDrawingParagraphs(xmlBytes: ByteArray, skipFields: Boolean): String {
    val paragraphs = mutableListOf<String>()
    var current: StringBuilder? = null
    var inText = false
    var fieldDepth = 0

    streamXml(ensureXmlRoot(xmlBytes)) { token, localName, text, _ ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "fld" -> if (skipFields) fieldDepth++
          "p" -> current = StringBuilder()
          "t" -> if (fieldDepth == 0) inText = true
          "br" -> if (fieldDepth == 0) current?.append('\n')
          "tab" -> if (fieldDepth == 0) current?.append('\t')
        }
        XmlToken.TEXT -> if (inText && fieldDepth == 0 && text != null) {
          current?.append(PptxVisualParser.decodeSymbolText(text, typeface = null))
        }
        XmlToken.END_TAG -> when (localName) {
          "fld" -> if (skipFields && fieldDepth > 0) fieldDepth--
          "t" -> inText = false
          "p" -> {
            val line = current?.toString()?.trim().orEmpty()
            if (line.isNotEmpty()) paragraphs += line
            current = null
            inText = false
          }
        }
      }
    }
    return paragraphs.joinToString("\n")
  }

  private enum class ExcelFormatKind { NONE, DATE, TIME, DATETIME }

  private fun extractXlsx(entries: Map<String, ByteArray>): List<String> {
    val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
    val rels = entries["xl/_rels/workbook.xml.rels"]?.let(::parseRelsById).orEmpty()
    val styleKinds = entries["xl/styles.xml"]?.let(::parseStyleFormats).orEmpty()
    var date1904 = false

    val orderedSheets = mutableListOf<Pair<String, String>>()
    entries["xl/workbook.xml"]?.let { wbBytes ->
      streamXml(wbBytes) { token, localName, _, attr ->
        if (token == XmlToken.START_TAG) {
          when (localName) {
            "workbookPr" -> if (attr("date1904") == "1" || attr("date1904").equals("true", true)) date1904 = true
            "sheet" -> {
              val name = attr("name")?.trim().orEmpty().ifBlank { "Sheet ${orderedSheets.size + 1}" }
              val relId = attr("id")
              val target = relId?.let { rels[it] }?.let { resolveZipTarget("xl/", it) }
              if (target != null && entries.containsKey(target)) {
                orderedSheets += name to target
              }
            }
          }
        }
      }
    }

    if (orderedSheets.isEmpty()) {
      val sheetRegex = Regex("""^xl/worksheets/sheet(\d+)\.xml$""")
      entries.keys
        .mapNotNull { path -> sheetRegex.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()?.let { it to path } }
        .sortedBy { it.first }
        .forEach { (num, path) -> orderedSheets += "Sheet $num" to path }
    }

    return orderedSheets.mapNotNull { (name, path) ->
      val sheetBytes = entries[path] ?: return@mapNotNull null
      val rows = parseWorksheetRows(sheetBytes, sharedStrings, styleKinds, date1904)
      val body = if (rows.isEmpty()) "(empty sheet)" else rows.joinToString("\n")
      "[Sheet: $name]\n$body"
    }
  }

  private fun parseStyleFormats(xmlBytes: ByteArray): List<ExcelFormatKind> {
    val customFmts = HashMap<Int, String>()
    val cellXfs = mutableListOf<ExcelFormatKind>()
    var inCellXfs = false

    streamXml(ensureXmlRoot(xmlBytes)) { token, localName, _, attr ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "numFmt" -> {
            val id = attr("numFmtId")?.toIntOrNull()
            val code = attr("formatCode").orEmpty()
            if (id != null && code.isNotBlank()) customFmts[id] = code
          }
          "cellXfs" -> inCellXfs = true
          "xf" -> if (inCellXfs) {
            val fmtId = attr("numFmtId")?.toIntOrNull() ?: 0
            cellXfs += classifyExcelNumFmt(fmtId, customFmts[fmtId])
          }
        }
        XmlToken.END_TAG -> if (localName == "cellXfs") inCellXfs = false
        XmlToken.TEXT -> Unit
      }
    }
    return cellXfs
  }

  private fun classifyExcelNumFmt(fmtId: Int, formatCode: String?): ExcelFormatKind {
    when (fmtId) {
      14, 15, 16, 17, 27, 28, 29, 30, 31, 34, 35, 36, 50, 51, 52, 53, 54, 55, 56, 57, 58 -> return ExcelFormatKind.DATE
      18, 19, 20, 21, 45, 46, 47 -> return ExcelFormatKind.TIME
      22 -> return ExcelFormatKind.DATETIME
    }
    val rawCode = formatCode ?: return ExcelFormatKind.NONE
    val clean = rawCode.lowercase()
      .replace(Regex(""""[^"]*""""), "")
      .replace(Regex("""\[[^\]]*]"""), "")
    if ('@' in clean) return ExcelFormatKind.NONE
    val hasDate = 'y' in clean || 'd' in clean
    val hasTime = 'h' in clean || "am/pm" in clean
    return when {
      hasDate && hasTime -> ExcelFormatKind.DATETIME
      hasDate -> ExcelFormatKind.DATE
      hasTime -> ExcelFormatKind.TIME
      else -> ExcelFormatKind.NONE
    }
  }

  internal fun formatExcelSerial(serial: Double, kindDate: Boolean, kindTime: Boolean, date1904: Boolean): String {
    if (serial.isNaN() || serial.isInfinite()) return ""
    val frac = serial - kotlin.math.floor(serial)
    val timeStr = if (kindTime || (kindDate && frac > 0.0005)) {
      val mins = kotlin.math.round(frac * 1440.0).toInt().coerceIn(0, 1439)
      "%02d:%02d".format(java.util.Locale.US, mins / 60, mins % 60)
    } else ""

    if (!kindDate || serial < 1.0 || serial >= 2958466.0) {
      return timeStr
    }
    val days = serial.toInt()
    val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
      clear()
      if (date1904) {
        set(1904, java.util.Calendar.JANUARY, 1)
        add(java.util.Calendar.DAY_OF_MONTH, days)
      } else {
        set(1899, java.util.Calendar.DECEMBER, 30)
        add(java.util.Calendar.DAY_OF_MONTH, if (days <= 59) days + 1 else days)
      }
    }
    val dateStr = "%04d-%02d-%02d".format(
      java.util.Locale.US,
      cal.get(java.util.Calendar.YEAR),
      cal.get(java.util.Calendar.MONTH) + 1,
      cal.get(java.util.Calendar.DAY_OF_MONTH)
    )
    return if (timeStr.isNotEmpty()) "$dateStr $timeStr" else dateStr
  }

  private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
    val strings = mutableListOf<String>()
    var current: StringBuilder? = null
    var inT = false
    var phoneticDepth = 0

    streamXml(ensureXmlRoot(xmlBytes)) { token, localName, text, _ ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "si" -> current = StringBuilder()
          "rPh" -> phoneticDepth++
          "t" -> if (phoneticDepth == 0) inT = true
        }
        XmlToken.TEXT -> if (inT && phoneticDepth == 0 && text != null) current?.append(text)
        XmlToken.END_TAG -> when (localName) {
          "rPh" -> if (phoneticDepth > 0) phoneticDepth--
          "t" -> inT = false
          "si" -> {
            strings += current?.toString().orEmpty()
            current = null
            inT = false
          }
        }
      }
    }
    return strings
  }

  private fun colIndexFromRef(ref: String?): Int {
    if (ref.isNullOrBlank()) return -1
    var col = 0
    var seen = false
    for (ch in ref) {
      if (ch in 'A'..'Z') {
        col = col * 26 + (ch - 'A' + 1)
        seen = true
      } else if (ch in 'a'..'z') {
        col = col * 26 + (ch - 'a' + 1)
        seen = true
      } else break
    }
    return if (seen) col - 1 else -1
  }

  private fun parseWorksheetRows(
    xmlBytes: ByteArray,
    sharedStrings: List<String>,
    styleKinds: List<ExcelFormatKind>,
    date1904: Boolean
  ): List<String> {
    val rows = mutableListOf<String>()
    val rowCells = mutableListOf<String>()
    var inCell = false
    var cellType = ""
    var cellStyleIdx = -1
    var cellColIdx = -1
    var inV = false
    var inT = false
    val cellValue = StringBuilder()
    val inlineText = StringBuilder()

    streamXml(xmlBytes) { token, localName, text, attr ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "row" -> rowCells.clear()
          "c" -> {
            inCell = true
            cellType = attr("t").orEmpty()
            cellStyleIdx = attr("s")?.toIntOrNull() ?: -1
            cellColIdx = colIndexFromRef(attr("r"))
            cellValue.clear()
            inlineText.clear()
            inV = false
            inT = false
          }
          "v" -> if (inCell) inV = true
          "t" -> if (inCell && cellType == "inlineStr") inT = true
        }
        XmlToken.TEXT -> if (text != null) {
          if (inV) cellValue.append(text)
          if (inT) inlineText.append(text)
        }
        XmlToken.END_TAG -> when (localName) {
          "v" -> inV = false
          "t" -> inT = false
          "c" -> {
            val rawText = when (cellType) {
              "s" -> cellValue.toString().trim().toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
              "inlineStr" -> inlineText.toString()
              "b" -> when (cellValue.toString().trim()) {
                "1" -> "TRUE"
                "0" -> "FALSE"
                else -> cellValue.toString().trim()
              }
              else -> {
                val numText = cellValue.toString().trim()
                val fmtKind = styleKinds.getOrNull(cellStyleIdx) ?: ExcelFormatKind.NONE
                val numVal = numText.toDoubleOrNull()
                if (numVal != null && fmtKind != ExcelFormatKind.NONE && (cellType.isEmpty() || cellType == "n")) {
                  formatExcelSerial(
                    serial = numVal,
                    kindDate = fmtKind == ExcelFormatKind.DATE || fmtKind == ExcelFormatKind.DATETIME,
                    kindTime = fmtKind == ExcelFormatKind.TIME || fmtKind == ExcelFormatKind.DATETIME,
                    date1904 = date1904
                  ).ifBlank { numText }
                } else {
                  numText
                }
              }
            }.replace('\n', ' ').replace('\r', ' ').trim()

            if (cellColIdx >= 0 && cellColIdx <= 64) {
              while (rowCells.size < cellColIdx) rowCells += ""
              if (cellColIdx == rowCells.size) rowCells += rawText else rowCells[cellColIdx] = rawText
            } else if (rawText.isNotEmpty()) {
              rowCells += rawText
            }
            inCell = false
          }
          "row" -> {
            while (rowCells.isNotEmpty() && rowCells.last().isEmpty()) {
              rowCells.removeAt(rowCells.lastIndex)
            }
            if (rowCells.any { it.isNotEmpty() }) {
              rows += rowCells.joinToString(" | ")
            }
          }
        }
      }
    }
    return rows
  }

  private val HEADING_STYLE = Regex("""^(Heading[123]|Title|Kop[123]|Titel)$""", RegexOption.IGNORE_CASE)

  private fun extractDocx(entries: Map<String, ByteArray>): List<String> {
    val docBytes = entries["word/document.xml"] ?: return emptyList()
    data class DocParagraph(val text: String, val isHeading: Boolean, val listLevel: Int = -1)
    val paragraphs = mutableListOf<DocParagraph>()
    val paraStack = ArrayDeque<StringBuilder>()
    val headingStack = ArrayDeque<Boolean>()
    val listLevelStack = ArrayDeque<Int>()
    var inNumPr = false
    var inT = false
    var tableRowDepth = 0
    var inCell = false
    val rowCells = mutableListOf<String>()
    val cellParts = mutableListOf<String>()

    streamXml(ensureXmlRoot(docBytes)) { token, localName, text, attr ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "tr" -> {
            tableRowDepth++
            if (tableRowDepth == 1) rowCells.clear()
          }
          "tc" -> if (tableRowDepth == 1) {
            inCell = true
            cellParts.clear()
          }
          "p" -> {
            paraStack.addLast(StringBuilder())
            headingStack.addLast(false)
            listLevelStack.addLast(-1)
          }
          "pStyle" -> {
            val styleVal = attr("val").orEmpty()
            if (HEADING_STYLE.matches(styleVal) && headingStack.isNotEmpty()) {
              headingStack.removeLast()
              headingStack.addLast(true)
            }
          }
          "numPr" -> inNumPr = true
          "ilvl" -> if (inNumPr && listLevelStack.isNotEmpty()) {
            val lvl = attr("val")?.toIntOrNull()?.coerceIn(0, 6) ?: 0
            listLevelStack.removeLast()
            listLevelStack.addLast(lvl)
          }
          "numId" -> if (inNumPr && listLevelStack.isNotEmpty()) {
            val numId = attr("val").orEmpty()
            if (numId != "0" && listLevelStack.last() < 0) {
              listLevelStack.removeLast()
              listLevelStack.addLast(0)
            }
          }
          "t" -> inT = true
          "tab" -> paraStack.lastOrNull()?.append(' ')
          "br" -> paraStack.lastOrNull()?.append(if (inCell) ' ' else '\n')
        }
        XmlToken.TEXT -> if (inT && text != null) paraStack.lastOrNull()?.append(text)
        XmlToken.END_TAG -> when (localName) {
          "numPr" -> inNumPr = false
          "t" -> inT = false
          "p" -> {
            val rawOut = paraStack.removeLastOrNull()?.toString()?.trim().orEmpty()
            val isHeading = headingStack.removeLastOrNull() ?: false
            val listLvl = listLevelStack.removeLastOrNull() ?: -1
            if (inCell && tableRowDepth == 1) {
              if (rawOut.isNotEmpty()) cellParts += rawOut.replace('\n', ' ').trim()
            } else {
              val textOut = if (rawOut.isNotEmpty() && listLvl >= 0 && !isHeading &&
                rawOut.firstOrNull() !in setOf('•', '–', '-', '*', '→', '➢', '▸') &&
                !rawOut.matches(Regex("""^\d+[.)]\s.*"""))
              ) {
                val pad = if (listLvl > 0) "  ".repeat(listLvl) else ""
                val bullet = if (listLvl == 0) "•" else "–"
                "$pad$bullet $rawOut"
              } else rawOut
              if (textOut.isNotEmpty()) paragraphs += DocParagraph(textOut, isHeading, listLvl)
            }
            inT = false
            inNumPr = false
          }
          "tc" -> if (tableRowDepth == 1) {
            inCell = false
            val cellText = cellParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            if (cellText.isNotEmpty()) rowCells += cellText
          }
          "tr" -> {
            if (tableRowDepth == 1 && rowCells.isNotEmpty()) {
              paragraphs += DocParagraph(rowCells.joinToString(" | "), isHeading = false, listLevel = -1)
            }
            if (tableRowDepth > 0) tableRowDepth--
          }
        }
      }
    }

    if (paragraphs.isEmpty()) return emptyList()
    val headed = paragraphs.any { it.isHeading }
    val pages = mutableListOf<String>()
    val chunk = StringBuilder()
    for (p in paragraphs) {
      val startsNew = if (headed) p.isHeading else chunk.length > 2500
      if (startsNew && chunk.isNotBlank()) {
        pages += chunk.toString().trim()
        chunk.clear()
      }
      if (chunk.isNotEmpty()) chunk.append('\n')
      chunk.append(p.text)
    }
    if (chunk.isNotBlank()) pages += chunk.toString().trim()
    return pages
  }

  internal fun ensureXmlRoot(bytes: ByteArray): ByteArray {
    val head = bytes.decodeToString(0, minOf(bytes.size, 128)).trimStart()
    if (head.startsWith("<?xml")) return bytes
    return "<sp_root>${bytes.decodeToString()}</sp_root>".encodeToByteArray()
  }

  private fun parseRelsById(xmlBytes: ByteArray): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    streamXml(xmlBytes) { token, localName, _, attr ->
      if (token == XmlToken.START_TAG && localName == "Relationship") {
        val id = attr("Id")
        val target = attr("Target")
        if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
          map[id] = target
        }
      }
    }
    return map
  }

  private fun findRelsTargets(xmlBytes: ByteArray, match: (type: String, target: String) -> Boolean): List<String> {
    val targets = mutableListOf<String>()
    streamXml(xmlBytes) { token, localName, _, attr ->
      if (token == XmlToken.START_TAG && localName == "Relationship") {
        val type = attr("Type").orEmpty()
        val target = attr("Target").orEmpty()
        if (target.isNotBlank() && match(type, target)) {
          targets += target
        }
      }
    }
    return targets
  }

  private fun resolveZipTarget(baseDir: String, target: String): String {
    if (target.startsWith("/")) return target.removePrefix("/")
    val parts = (baseDir + target).split('/')
    val stack = ArrayDeque<String>()
    for (part in parts) {
      when (part) {
        "", "." -> {}
        ".." -> stack.removeLastOrNull()
        else -> stack.addLast(part)
      }
    }
    return stack.joinToString("/")
  }
}
