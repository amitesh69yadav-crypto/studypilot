package com.example.data.docs

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/**
 * Extracts rich PPTX slide content using slide, layout, master, and theme XML:
 * - For text/bullet slides: accurate list levels, arrows, bullets, numbering, bold/italic, alignment.
 * - For diagram/chart slides: positioned pictures, bordered rectangles, shapes, custom paths, and
 *   straight/curved connectors with arrowheads and theme colors.
 */
internal object PptxVisualParser {

  private const val EMU_PER_PT = 12_700f
  private val SUPPORTED_IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
  internal val DIAGRAM_PRSTS = setOf(
    // Lines & connectors
    "line", "straightConnector1",
    "curvedConnector2", "curvedConnector3", "curvedConnector4", "curvedConnector5",
    "bentConnector2", "bentConnector3", "bentConnector4", "bentConnector5",
    // Basic & polygon shapes
    "ellipse", "roundRect", "round1Rect", "round2SameRect", "round2DiagRect",
    "snip1Rect", "snip2SameRect", "snip2DiagRect", "snipRoundRect",
    "triangle", "rtTriangle", "diamond", "parallelogram", "trapezoid",
    "pentagon", "homePlate", "hexagon", "heptagon", "octagon", "decagon", "dodecagon",
    "plus", "mathPlus", "mathMinus", "mathMultiply", "mathDivide", "mathEqual", "mathNotEqual",
    "donut", "frame", "halfFrame", "corner", "diagStripe", "noSmoking",
    "arc", "blockArc", "chord", "pie", "pieWedge",
    "moon", "teardrop", "heart", "lightningBolt", "sun", "cloud", "smileyFace",
    "cube", "can", "bevel", "foldedCorner", "plaque",
    "leftBracket", "rightBracket", "bracketPair", "leftBrace", "rightBrace", "bracePair",
    // Block & curved arrows
    "rightArrow", "leftArrow", "upArrow", "downArrow",
    "leftRightArrow", "upDownArrow", "leftRightUpArrow", "quadArrow", "leftUpArrow",
    "bentArrow", "bentUpArrow", "uturnArrow", "chevron", "notchedRightArrow", "stripedRightArrow",
    "circularArrow", "curvedRightArrow", "curvedLeftArrow", "curvedUpArrow", "curvedDownArrow", "swooshArrow",
    // Stars & banners
    "star4", "star5", "star6", "star7", "star8", "star10", "star12", "star16", "star24", "star32",
    "irregularSeal1", "irregularSeal2", "ribbon", "ribbon2", "wave", "doubleWave",
    "horizontalScroll", "verticalScroll",
    // Callouts
    "wedgeRectCallout", "wedgeRoundRectCallout", "wedgeEllipseCallout", "cloudCallout",
    "borderCallout1", "borderCallout2", "borderCallout3",
    "accentCallout1", "accentCallout2", "accentCallout3",
    "callout1", "callout2", "callout3",
    // Flowchart shapes
    "flowChartProcess", "flowChartAlternateProcess", "flowChartDecision", "flowChartInputOutput",
    "flowChartPredefinedProcess", "flowChartInternalStorage", "flowChartDocument",
    "flowChartMultidocument", "flowChartTerminator", "flowChartPreparation",
    "flowChartManualInput", "flowChartManualOperation", "flowChartConnector",
    "flowChartPunchedCard", "flowChartPunchedTape", "flowChartSummingJunction", "flowChartOr",
    "flowChartCollate", "flowChartSort", "flowChartExtract", "flowChartMerge",
    "flowChartOfflineStorage", "flowChartOnlineStorage", "flowChartMagneticTape",
    "flowChartMagneticDisk", "flowChartMagneticDrum", "flowChartDisplay",
    "flowChartDelay", "flowChartOffpageConnector"
  )
  private val GEOM_LINE_PRSTS = setOf(
    "line", "straightConnector1",
    "curvedConnector2", "curvedConnector3", "curvedConnector4", "curvedConnector5",
    "bentConnector2", "bentConnector3", "bentConnector4", "bentConnector5"
  )
  private val NAMED_COLORS = mapOf(
    "black" to 0xFF000000.toInt(),
    "white" to 0xFFFFFFFF.toInt(),
    "red" to 0xFFFF0000.toInt(),
    "green" to 0xFF008000.toInt(),
    "blue" to 0xFF0000FF.toInt(),
    "yellow" to 0xFFFFFF00.toInt(),
    "cyan" to 0xFF00FFFF.toInt(),
    "magenta" to 0xFFFF00FF.toInt(),
    "gray" to 0xFF808080.toInt(),
    "grey" to 0xFF808080.toInt(),
    "navy" to 0xFF000080.toInt(),
    "dkblue" to 0xFF00008B.toInt()
  )

  private data class BoxBounds(
    val x: Long,
    val y: Long,
    val cx: Long,
    val cy: Long
  )

  private data class LevelStyle(
    val algn: String? = null,
    val marLPt: Float? = null,
    val indentPt: Float? = null,
    val buNone: Boolean? = null,
    val buChar: String? = null,
    val buFont: String? = null,
    val buAutoNum: Boolean? = null,
    val buColorArgb: Int? = null,
    val lnSpcPct: Float? = null,
    val fontSizePt: Float? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val colorArgb: Int? = null
  ) {
    fun overlay(child: LevelStyle?): LevelStyle {
      if (child == null) return this
      val hasExplicitBullet = child.buNone != null || child.buChar != null || child.buAutoNum != null
      return LevelStyle(
        algn = child.algn ?: algn,
        marLPt = child.marLPt ?: marLPt,
        indentPt = child.indentPt ?: indentPt,
        buNone = if (hasExplicitBullet) child.buNone else buNone,
        buChar = if (hasExplicitBullet) child.buChar else buChar,
        buFont = if (hasExplicitBullet) (child.buFont ?: buFont) else buFont,
        buAutoNum = if (hasExplicitBullet) child.buAutoNum else buAutoNum,
        buColorArgb = child.buColorArgb ?: buColorArgb,
        lnSpcPct = child.lnSpcPct ?: lnSpcPct,
        fontSizePt = child.fontSizePt ?: fontSizePt,
        bold = child.bold ?: bold,
        italic = child.italic ?: italic,
        colorArgb = child.colorArgb ?: colorArgb
      )
    }
  }

  private data class TextStyleList(
    val defPPr: LevelStyle = LevelStyle(),
    val levels: Map<Int, LevelStyle> = emptyMap()
  )

  private data class RawRun(
    val text: String,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val fontSizePt: Float? = null,
    val colorArgb: Int? = null,
    val baselinePct: Float = 0f
  )

  private data class RawParagraph(
    val level: Int,
    val pPr: LevelStyle,
    val runs: List<RawRun>,
    val isSpacer: Boolean = false
  )

  private data class RawShape(
    val phType: String?,
    val phIdx: String?,
    val bounds: BoxBounds?,
    val inGroup: Boolean = false,
    val rotDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val prstGeom: String = "rect",
    val adj1: Float? = null,
    val adj2: Float? = null,
    val adj3: Float? = null,
    val adj4: Float? = null,
    val customPaths: List<DocumentText.CustomShapePath> = emptyList(),
    val fillArgb: Int?,
    val gradientStops: List<DocumentText.SlideGradientStop> = emptyList(),
    val gradientRadial: Boolean = false,
    val gradientAngleDeg: Float = 90f,
    val strokeArgb: Int? = null,
    val strokeWidthPt: Float = 0f,
    val dashed: Boolean = false,
    val headArrow: String? = null,
    val tailArrow: String? = null,
    val verticalAlign: String,
    val lstStyle: TextStyleList,
    val paragraphs: List<RawParagraph>
  ) {
    fun isDiagramShape(): Boolean =
      phType == null && (prstGeom in DIAGRAM_PRSTS || customPaths.isNotEmpty() || strokeArgb != null || fillArgb != null)
  }

  private data class RawPicture(
    val bounds: BoxBounds?,
    val embedId: String,
    val rotDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val strokeArgb: Int? = null,
    val strokeWidthPt: Float = 0f
  )

  private data class RawConnector(
    val bounds: BoxBounds?,
    val shapeType: String,
    val adj1: Float,
    val rotDeg: Float,
    val flipH: Boolean,
    val flipV: Boolean,
    val strokeArgb: Int?,
    val strokeWidthPt: Float,
    val dashed: Boolean,
    val headArrow: String?,
    val tailArrow: String?
  )

  private sealed interface RawDrawItem {
    data class Shape(val shape: RawShape) : RawDrawItem
    data class Picture(val picture: RawPicture) : RawDrawItem
    data class Connector(val connector: RawConnector) : RawDrawItem
  }

  private data class ParsedPart(
    val showMasterSp: Boolean = true,
    val bgArgb: Int? = null,
    val bgImageEmbed: String? = null,
    val titleStyle: TextStyleList = TextStyleList(),
    val bodyStyle: TextStyleList = TextStyleList(),
    val otherStyle: TextStyleList = TextStyleList(),
    val shapes: List<RawShape> = emptyList(),
    val pictures: List<RawPicture> = emptyList(),
    val connectors: List<RawConnector> = emptyList(),
    val drawItems: List<RawDrawItem> = emptyList()
  )

  private data class SlideSize(val cx: Long, val cy: Long)

  private data class PackageKey(val size: Int, val crc: Long)
  private data class PartCacheKey(val path: String, val themeColors: Map<String, Int>, val clrMap: Map<String, String>)
  private class CachedPackage(
    val entries: Map<String, ByteArray>,
    val slideSize: SlideSize
  ) {
    private val rels = HashMap<String, RelsInfo>()
    private val themes = HashMap<String, Map<String, Int>>()
    private val clrMaps = HashMap<String, Map<String, String>>()
    private val clrMapOverrides = HashMap<String, Map<String, String>>()
    private val parts = HashMap<PartCacheKey, ParsedPart>()

    @Synchronized fun getRels(path: String?): RelsInfo? {
      if (path == null) return null
      return rels.getOrPut(path) { parseRelationships(entries[path]) }
    }

    @Synchronized fun getTheme(path: String?): Map<String, Int> {
      if (path == null) return emptyMap()
      return themes.getOrPut(path) { entries[path]?.let(::parseThemeColors).orEmpty() }
    }

    @Synchronized fun getClrMap(path: String?): Map<String, String> {
      if (path == null) return defaultClrMap()
      return clrMaps.getOrPut(path) { entries[path]?.let(::parseClrMap) ?: defaultClrMap() }
    }

    @Synchronized fun getClrMapOverride(path: String?): Map<String, String> {
      if (path == null) return emptyMap()
      return clrMapOverrides.getOrPut(path) { entries[path]?.let(::parseClrMapOverride).orEmpty() }
    }

    @Synchronized fun getPart(path: String?, themeColors: Map<String, Int>, clrMap: Map<String, String>, resolveColor: (ColorSpec?) -> Int?): ParsedPart? {
      if (path == null) return null
      val xml = entries[path] ?: return null
      val key = PartCacheKey(path, themeColors, clrMap)
      return parts.getOrPut(key) { parsePart(xml, resolveColor) }
    }
  }

  private val packageCacheLock = Any()
  private val packageCache = object : LinkedHashMap<PackageKey, CachedPackage>(4, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PackageKey, CachedPackage>?): Boolean = size > 2
  }

  private fun cachedPackageFor(bytes: ByteArray): CachedPackage {
    val crc = java.util.zip.CRC32().apply { update(bytes) }.value
    val key = PackageKey(bytes.size, crc)
    synchronized(packageCacheLock) {
      packageCache[key]?.let { return it }
    }
    val entries = unzip(bytes)
    val created = CachedPackage(entries, parseSlideSize(entries["ppt/presentation.xml"]))
    synchronized(packageCacheLock) {
      packageCache[key]?.let { return it }
      packageCache[key] = created
      return created
    }
  }

  fun extractSlideVisual(bytes: ByteArray, slideNumber: Int): OoxmlExtractor.PptxSlideVisual? {
    if (slideNumber <= 0) return null
    return extractSlideVisualFromPackage(cachedPackageFor(bytes), slideNumber)
  }

  fun extractSlideVisualFromEntries(entries: Map<String, ByteArray>, slideNumber: Int): OoxmlExtractor.PptxSlideVisual? {
    if (slideNumber <= 0) return null
    return extractSlideVisualFromPackage(CachedPackage(entries, parseSlideSize(entries["ppt/presentation.xml"])), slideNumber)
  }

  private fun extractSlideVisualFromPackage(pkg: CachedPackage, slideNumber: Int): OoxmlExtractor.PptxSlideVisual? {
    val entries = pkg.entries
    val slidePath = "ppt/slides/slide$slideNumber.xml"
    val slideBytes = entries[slidePath] ?: return null

    val slideSize = pkg.slideSize
    val slideW = slideSize.cx.toFloat()
    val slideH = slideSize.cy.toFloat()

    val slideRels = pkg.getRels("ppt/slides/_rels/slide$slideNumber.xml.rels") ?: RelsInfo(emptyMap(), emptyList())
    val layoutTarget = slideRels.firstByTypeSuffix("/slideLayout")?.let { resolveZipTarget("ppt/slides/", it) }
    val layoutRels = layoutTarget?.let { path ->
      pkg.getRels(path.substringBeforeLast('/') + "/_rels/" + path.substringAfterLast('/') + ".rels")
    }
    val masterTarget = layoutRels?.firstByTypeSuffix("/slideMaster")?.let {
      resolveZipTarget(layoutTarget.substringBeforeLast('/') + "/", it)
    } ?: entries.keys.firstOrNull { it.startsWith("ppt/slideMasters/slideMaster") && it.endsWith(".xml") }
    val masterRels = masterTarget?.let { path ->
      pkg.getRels(path.substringBeforeLast('/') + "/_rels/" + path.substringAfterLast('/') + ".rels")
    }
    val themeTarget = masterRels?.firstByTypeSuffix("/theme")?.let {
      resolveZipTarget(masterTarget.substringBeforeLast('/') + "/", it)
    } ?: entries.keys.firstOrNull { it.startsWith("ppt/theme/theme") && it.endsWith(".xml") }

    val themeColors = pkg.getTheme(themeTarget)
    val baseClrMap = pkg.getClrMap(masterTarget)

    val slideClrMapOvr = parseClrMapOverride(slideBytes)
    val layoutClrMapOvr = pkg.getClrMapOverride(layoutTarget)
    val effectiveClrMap = baseClrMap + layoutClrMapOvr + slideClrMapOvr

    val resolveColor: (ColorSpec?) -> Int? = { spec -> spec?.resolve(themeColors, effectiveClrMap) }

    val masterPart = pkg.getPart(masterTarget, themeColors, effectiveClrMap, resolveColor)
    val layoutPart = pkg.getPart(layoutTarget, themeColors, effectiveClrMap, resolveColor)
    val slidePart = parsePart(slideBytes, resolveColor)

    fun hasAnyText(shape: RawShape): Boolean = shape.paragraphs.any { p -> p.runs.any { it.text.isNotBlank() } }

    fun picZipPath(pic: RawPicture, dir: String, rels: RelsInfo?): String? =
      rels?.byId?.get(pic.embedId)?.let { resolveZipTarget(dir, it) }

    val fullLayoutPics = layoutPart?.pictures.orEmpty().filter { p ->
      p.bounds != null && (p.bounds.cx / slideW) >= 0.72f && (p.bounds.cy / slideH) >= 0.72f
    }
    val fullSlidePics = slidePart.pictures.filter { p ->
      p.bounds != null && (p.bounds.cx / slideW) >= 0.72f && (p.bounds.cy / slideH) >= 0.72f
    }
    val hasFullSlideBg = !slidePart.bgImageEmbed.isNullOrBlank() ||
      !layoutPart?.bgImageEmbed.isNullOrBlank() ||
      fullLayoutPics.isNotEmpty() ||
      fullSlidePics.isNotEmpty()

    val wmfCount = slidePart.pictures.count { p ->
      val path = picZipPath(p, "ppt/slides/", slideRels)?.lowercase()
      path?.endsWith(".wmf") == true || path?.endsWith(".emf") == true
    }
    val nonPicShapes = slidePart.shapes.filter { it.phType == null }
    val vectorDiagramCount = nonPicShapes.count { s ->
      s.prstGeom in GEOM_LINE_PRSTS || s.customPaths.isNotEmpty() ||
        (s.prstGeom != "rect" && (s.fillArgb != null || s.strokeArgb != null))
    }
    val filledOrBorderedRectCount = nonPicShapes.count { s ->
      s.prstGeom == "rect" && (s.fillArgb != null || s.strokeArgb != null)
    }
    val groupShapeCount = nonPicShapes.count { it.inGroup }
    val spatialCandidates = nonPicShapes.filter {
      !it.inGroup && hasAnyText(it) && it.bounds != null && (it.bounds.y / slideH) < 0.90f
    }
    val hasMultiColumnText = spatialCandidates.indices.any { i ->
      val a = spatialCandidates[i].bounds!!
      (i + 1 until spatialCandidates.size).any { j ->
        val b = spatialCandidates[j].bounds!!
        val ovY = minOf(a.y + a.cy, b.y + b.cy) - maxOf(a.y, b.y)
        val minH = minOf(a.cy, b.cy).coerceAtLeast(1L)
        val ovX = minOf(a.x + a.cx, b.x + b.cx) - maxOf(a.x, b.x)
        ovY > (minH * 0.35f) && ovX < (minOf(a.cx, b.cx) * 0.25f)
      }
    }
    val isDiagram = hasFullSlideBg ||
      slidePart.connectors.isNotEmpty() ||
      slidePart.pictures.size >= 2 ||
      wmfCount >= 1 ||
      vectorDiagramCount >= 1 ||
      filledOrBorderedRectCount >= 2 ||
      groupShapeCount >= 2 ||
      hasMultiColumnText

    val images = mutableListOf<ByteArray>()
    val imageWidthFracs = mutableListOf<Float>()
    val imageIndexByZipPath = LinkedHashMap<String, Int>()
    fun addImageByZipPath(zipPath: String?, wFrac: Float = 0.55f): Int? {
      if (zipPath.isNullOrBlank()) return null
      val ext = zipPath.substringAfterLast('.', "").lowercase()
      if (ext !in SUPPORTED_IMAGES) return null
      val data = entries[zipPath] ?: return null
      val clampedW = wFrac.coerceIn(0.18f, 0.96f)
      return imageIndexByZipPath.getOrPut(zipPath) {
        images += data
        imageWidthFracs += clampedW
        images.size - 1
      }
    }

    fun findPlaceholder(part: ParsedPart?, phType: String?, phIdx: String?): RawShape? {
      if (part == null) return null
      if (!phIdx.isNullOrBlank()) {
        part.shapes.firstOrNull { it.phIdx == phIdx }?.let { return it }
      }
      if (!phType.isNullOrBlank()) {
        val canonical = when (phType) {
          "ctrTitle" -> "title"
          "subTitle", "obj" -> "body"
          else -> phType
        }
        part.shapes.firstOrNull { it.phType == phType }?.let { return it }
        part.shapes.firstOrNull { it.phType == canonical }?.let { return it }
      }
      return null
    }

    fun convertShape(shape: RawShape, allowEmptyGeometry: Boolean): DocumentText.SlideElement.TextBox? {
      val hasText = hasAnyText(shape)
      val hasGeom = shape.fillArgb != null || shape.gradientStops.isNotEmpty() || shape.strokeArgb != null ||
        shape.prstGeom in GEOM_LINE_PRSTS || shape.customPaths.isNotEmpty()
      if (!hasText && !(allowEmptyGeometry && hasGeom)) return null

      val layoutPh = findPlaceholder(layoutPart, shape.phType, shape.phIdx)
      val masterPh = findPlaceholder(masterPart, shape.phType, shape.phIdx)
      val bounds = shape.bounds ?: layoutPh?.bounds ?: masterPh?.bounds ?: BoxBounds(0L, 0L, slideSize.cx, slideSize.cy)
      val safeCx = bounds.cx.coerceAtLeast(1L)
      val safeCy = bounds.cy.coerceAtLeast(1L)

      val txStyle = when (shape.phType) {
        "title", "ctrTitle" -> masterPart?.titleStyle
        "body", "subTitle", "obj" -> masterPart?.bodyStyle
        else -> masterPart?.otherStyle
      }
      val phKind = shape.phType
      val isTitle = phKind == "title" || phKind == "ctrTitle"
      val isBody = phKind == "body" || phKind == "subTitle" || phKind == "obj"
      val isFooter = phKind == "ftr" || phKind == "dt" || phKind == "sldNum"

      val levelCounters = HashMap<Int, Int>()
      val rawNonTrailing = shape.paragraphs.dropLastWhile { it.isSpacer }
      val styledParagraphs = if (!hasText) emptyList() else rawNonTrailing.mapNotNull { para ->
        val lvl = para.level.coerceIn(0, 8)
        levelCounters.keys.filter { it > lvl }.forEach { levelCounters.remove(it) }
        val merged = LevelStyle()
          .overlay(txStyle?.defPPr)
          .overlay(txStyle?.levels?.get(lvl))
          .overlay(masterPh?.lstStyle?.defPPr)
          .overlay(masterPh?.lstStyle?.levels?.get(lvl))
          .overlay(layoutPh?.lstStyle?.defPPr)
          .overlay(layoutPh?.lstStyle?.levels?.get(lvl))
          .overlay(shape.lstStyle.defPPr)
          .overlay(shape.lstStyle.levels[lvl])
          .overlay(para.pPr)

        val align = merged.algn ?: if (phKind == "ctrTitle" || (phKind == "title" && isDiagram)) "ctr" else "l"
        val bullet: String? = when {
          para.isSpacer -> null
          merged.buNone == true -> null
          merged.buChar != null -> normalizeBulletChar(merged.buChar, merged.buFont)
          merged.buAutoNum == true -> {
            val n = (levelCounters[lvl] ?: 0) + 1
            levelCounters[lvl] = n
            "$n."
          }
          isBody && align != "ctr" && align != "r" -> if (lvl == 0) "•" else "–"
          else -> null
        }
        val defaultSizePt = merged.fontSizePt ?: when {
          isTitle -> 36f
          phKind == "subTitle" -> 22f
          isFooter -> 11f
          else -> (20f - lvl * 2f).coerceAtLeast(12f)
        }
        val lnSpc = (merged.lnSpcPct ?: 1.06f).coerceIn(0.85f, 3.0f)
        if (para.isSpacer) {
          return@mapNotNull DocumentText.SlideParagraph(
            level = lvl,
            align = align,
            lineSpacingPct = lnSpc,
            isSpacer = true,
            runs = listOf(DocumentText.SlideRun(" ", fontSizePt = defaultSizePt))
          )
        }
        val defaultColor = merged.colorArgb
        val runs = para.runs.mapNotNull { r ->
          if (r.text.isEmpty()) return@mapNotNull null
          DocumentText.SlideRun(
            text = r.text,
            bold = r.bold ?: merged.bold ?: isTitle,
            italic = r.italic ?: merged.italic ?: false,
            fontSizePt = r.fontSizePt ?: defaultSizePt,
            colorArgb = r.colorArgb ?: defaultColor,
            baselinePct = r.baselinePct
          )
        }
        if (runs.isEmpty() || runs.all { it.text.isBlank() }) return@mapNotNull null
        DocumentText.SlideParagraph(
          level = lvl,
          align = align,
          bullet = bullet,
          bulletColorArgb = merged.buColorArgb ?: runs.firstOrNull()?.colorArgb,
          marginLeftPt = merged.marLPt,
          indentPt = merged.indentPt,
          lineSpacingPct = lnSpc,
          runs = runs
        )
      }
      if (styledParagraphs.isEmpty() && !(allowEmptyGeometry && hasGeom)) return null

      return DocumentText.SlideElement.TextBox(
        xFrac = (bounds.x / slideW).coerceIn(-0.1f, 1.1f),
        yFrac = (bounds.y / slideH).coerceIn(-0.1f, 1.1f),
        wFrac = (safeCx / slideW).coerceIn(0.0005f, 1.2f),
        hFrac = (safeCy / slideH).coerceIn(0.0005f, 1.2f),
        fillArgb = shape.fillArgb,
        gradientStops = shape.gradientStops,
        gradientRadial = shape.gradientRadial,
        gradientAngleDeg = shape.gradientAngleDeg,
        strokeArgb = shape.strokeArgb,
        strokeWidthPt = shape.strokeWidthPt,
        dashed = shape.dashed,
        shapeType = shape.prstGeom,
        rotDeg = shape.rotDeg,
        flipH = shape.flipH,
        flipV = shape.flipV,
        adj1 = shape.adj1,
        adj2 = shape.adj2,
        adj3 = shape.adj3,
        adj4 = shape.adj4,
        customPaths = shape.customPaths,
        headArrow = shape.headArrow,
        tailArrow = shape.tailArrow,
        verticalAlign = shape.verticalAlign,
        paragraphs = styledParagraphs
      )
    }

    fun convertPicture(pic: RawPicture, dir: String, rels: RelsInfo?): List<DocumentText.SlideElement> {
      val zipPath = rels?.byId?.get(pic.embedId)?.let { resolveZipTarget(dir, it) } ?: return emptyList()
      val b = pic.bounds ?: return emptyList()
      if (b.cx <= 0 || b.cy <= 0) return emptyList()
      val xFrac = (b.x / slideW).coerceIn(0f, 1f)
      val yFrac = (b.y / slideH).coerceIn(0f, 1f)
      val wFrac = (b.cx / slideW).coerceIn(0.005f, 1f)
      val hFrac = (b.cy / slideH).coerceIn(0.005f, 1f)
      val lowerPath = zipPath.lowercase()
      if (lowerPath.endsWith(".wmf") || lowerPath.endsWith(".emf")) {
        val metaBytes = entries[zipPath] ?: return emptyList()
        val parsed = if (lowerPath.endsWith(".emf")) {
          WmfParser.parseEmfToElements(
            bytes = metaBytes,
            picXFrac = xFrac,
            picYFrac = yFrac,
            picWFrac = wFrac,
            picHFrac = hFrac,
            picWidthPt = b.cx / EMU_PER_PT,
            picHeightPt = b.cy / EMU_PER_PT,
            slideWidthPt = slideW / EMU_PER_PT,
            slideHeightPt = slideH / EMU_PER_PT,
            rotDeg = pic.rotDeg,
            flipH = pic.flipH,
            flipV = pic.flipV
          ).toMutableList()
        } else {
          WmfParser.parseToElements(
            bytes = metaBytes,
            picXFrac = xFrac,
            picYFrac = yFrac,
            picWFrac = wFrac,
            picHFrac = hFrac,
            picWidthPt = b.cx / EMU_PER_PT,
            picHeightPt = b.cy / EMU_PER_PT,
            slideWidthPt = slideW / EMU_PER_PT,
            slideHeightPt = slideH / EMU_PER_PT,
            rotDeg = pic.rotDeg,
            flipH = pic.flipH,
            flipV = pic.flipV
          ).toMutableList()
        }
        if (pic.strokeArgb != null && parsed.isNotEmpty()) {
          parsed += DocumentText.SlideElement.TextBox(
            xFrac = xFrac, yFrac = yFrac, wFrac = wFrac, hFrac = hFrac,
            fillArgb = null, strokeArgb = pic.strokeArgb, strokeWidthPt = pic.strokeWidthPt,
            rotDeg = pic.rotDeg, flipH = pic.flipH, flipV = pic.flipV
          )
        }
        return parsed
      }
      val idx = addImageByZipPath(zipPath, wFrac) ?: return emptyList()
      return listOf(
        DocumentText.SlideElement.ImageBox(
          xFrac = xFrac,
          yFrac = yFrac,
          wFrac = wFrac,
          hFrac = hFrac,
          imageIndex = idx,
          strokeArgb = pic.strokeArgb,
          strokeWidthPt = pic.strokeWidthPt,
          rotDeg = pic.rotDeg,
          flipH = pic.flipH,
          flipV = pic.flipV
        )
      )
    }

    fun convertConnector(cxn: RawConnector): DocumentText.SlideElement.ConnectorBox? {
      val b = cxn.bounds ?: return null
      val stroke = cxn.strokeArgb ?: return null
      return DocumentText.SlideElement.ConnectorBox(
        xFrac = (b.x / slideW).coerceIn(-0.1f, 1.1f),
        yFrac = (b.y / slideH).coerceIn(-0.1f, 1.1f),
        wFrac = (b.cx / slideW),
        hFrac = (b.cy / slideH),
        shapeType = cxn.shapeType,
        adj1 = cxn.adj1,
        rotDeg = cxn.rotDeg,
        flipH = cxn.flipH,
        flipV = cxn.flipV,
        strokeArgb = stroke,
        strokeWidthPt = cxn.strokeWidthPt.coerceAtLeast(0.75f),
        dashed = cxn.dashed,
        headArrow = cxn.headArrow,
        tailArrow = cxn.tailArrow
      )
    }

    val elements = mutableListOf<DocumentText.SlideElement>()
    val bgArgb = slidePart.bgArgb ?: layoutPart?.bgArgb ?: masterPart?.bgArgb
    var diagWidthPt = slideW / EMU_PER_PT
    var diagHeightPt = slideH / EMU_PER_PT

    val titleBox = slidePart.shapes.firstOrNull { (it.phType == "title" || it.phType == "ctrTitle") && hasAnyText(it) }
    val titleTextFromPh = titleBox?.paragraphs
      ?.flatMap { p -> p.runs.joinToString("") { it.text }.split('\n') }
      ?.map { it.replace(Regex("\\s+"), " ").trim() }
      ?.filter { it.isNotEmpty() }
      ?.joinToString("\n")
      .orEmpty()
    val titleNormKey = titleTextFromPh.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()

    val flatLines = mutableListOf<String>()
    val allParagraphs = mutableListOf<DocumentText.SlideParagraph>()
    val diagramOwnedParagraphKeys = HashSet<String>()
    var diagRawMaxY = 0f

    if (hasFullSlideBg) {
      val bgEmbeds = buildList {
        slidePart.bgImageEmbed?.let { add(it to ("ppt/slides/" to slideRels)) }
        if (slidePart.bgImageEmbed.isNullOrBlank()) {
          layoutPart?.bgImageEmbed?.let { add(it to ((layoutTarget?.substringBeforeLast('/')?.plus("/") ?: "ppt/slideLayouts/") to layoutRels)) }
        }
      }
      bgEmbeds.forEach { (embedId, dirRels) ->
        val (dir, rels) = dirRels
        val zipPath = rels?.byId?.get(embedId)?.let { resolveZipTarget(dir, it) }
        val idx = addImageByZipPath(zipPath, 1f)
        if (idx != null) {
          elements += DocumentText.SlideElement.ImageBox(0f, 0f, 1f, 1f, idx)
        }
      }
      val layoutDir = layoutTarget?.substringBeforeLast('/')?.plus("/") ?: "ppt/slideLayouts/"
      fullLayoutPics.forEach { pic ->
        convertPicture(pic, layoutDir, layoutRels).forEach { el ->
          elements += if (el is DocumentText.SlideElement.ImageBox) {
            el.copy(xFrac = 0f, yFrac = 0f, wFrac = 1f, hFrac = 1f)
          } else el
        }
      }
      slidePart.drawItems.forEach { item ->
        when (item) {
          is RawDrawItem.Picture -> convertPicture(item.picture, "ppt/slides/", slideRels).forEach { elements += it }
          is RawDrawItem.Connector -> convertConnector(item.connector)?.let { elements += it }
          is RawDrawItem.Shape -> {
            val s = item.shape
            val isHeaderOrFooter = s.phType in setOf("title", "ctrTitle", "sldNum", "ftr", "dt")
            if (!isHeaderOrFooter) {
              convertShape(s, allowEmptyGeometry = true)?.let { tb ->
                elements += tb
                tb.paragraphs.forEach { p ->
                  diagramOwnedParagraphKeys += p.runs.joinToString("") { it.text }.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                }
              }
            }
          }
        }
      }
    } else if (isDiagram) {
      // 1. Collect pure diagram graphics (pictures, WMF vectors, connectors, geometric shapes) from the slide itself.
      val rawDiagElements = mutableListOf<Pair<DocumentText.SlideElement, RawShape?>>()
      slidePart.drawItems.forEach { item ->
        when (item) {
          is RawDrawItem.Picture -> convertPicture(item.picture, "ppt/slides/", slideRels).forEach { rawDiagElements += it to null }
          is RawDrawItem.Connector -> convertConnector(item.connector)?.let { rawDiagElements += it to null }
          is RawDrawItem.Shape -> {
            val s = item.shape
            val isProsePh = s.phType in setOf("title", "ctrTitle", "body", "subTitle", "obj", "sldNum", "ftr", "dt")
            if (!isProsePh) {
              convertShape(s, allowEmptyGeometry = true)?.let { tb -> rawDiagElements += tb to s }
            }
          }
        }
      }

      // Compute bounds of geometric items (pictures, connectors, vector/bordered shapes) to distinguish
      // in-diagram labels from standalone prose paragraphs.
      fun elementAabb(el: DocumentText.SlideElement): FloatArray {
        val x0 = el.xFrac
        val y0 = el.yFrac
        val w = el.wFrac
        val h = el.hFrac
        val rotDeg = when (el) {
          is DocumentText.SlideElement.ConnectorBox -> el.rotDeg
          is DocumentText.SlideElement.TextBox -> el.rotDeg
          is DocumentText.SlideElement.ImageBox -> el.rotDeg
        }
        if (rotDeg == 0f) return floatArrayOf(x0, y0, x0 + w, y0 + h)
        val cx = x0 + w * 0.5f
        val cy = y0 + h * 0.5f
        val rad = rotDeg * Math.PI / 180.0
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()
        val aspect = slideW / slideH
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (px in floatArrayOf(-w * 0.5f, w * 0.5f)) {
          for (py in floatArrayOf(-h * 0.5f, h * 0.5f)) {
            val sx = px * aspect
            val rx = (sx * c - py * s) / aspect
            val ry = sx * s + py * c
            minX = minOf(minX, cx + rx); maxX = maxOf(maxX, cx + rx)
            minY = minOf(minY, cy + ry); maxY = maxOf(maxY, cy + ry)
          }
        }
        return floatArrayOf(minX, minY, maxX, maxY)
      }

      var gMinX = Float.MAX_VALUE; var gMinY = Float.MAX_VALUE
      var gMaxX = -Float.MAX_VALUE; var gMaxY = -Float.MAX_VALUE
      rawDiagElements.forEach { (el, shape) ->
        val isSpatialMultiCol = hasMultiColumnText && el is DocumentText.SlideElement.TextBox &&
          el.yFrac < 0.90f && el.paragraphs.isNotEmpty()
        val isPureGeom = el is DocumentText.SlideElement.ImageBox ||
          el is DocumentText.SlideElement.ConnectorBox ||
          (el is DocumentText.SlideElement.TextBox && (
            shape?.fillArgb != null || shape?.strokeArgb != null || el.paragraphs.isEmpty() ||
              el.shapeType in DIAGRAM_PRSTS || shape?.inGroup == true || isSpatialMultiCol
            ))
        if (isPureGeom) {
          val b = elementAabb(el)
          gMinX = minOf(gMinX, b[0]); gMinY = minOf(gMinY, b[1])
          gMaxX = maxOf(gMaxX, b[2]); gMaxY = maxOf(gMaxY, b[3])
        }
      }

      val kept = rawDiagElements.filter { (el, shape) ->
        if (el !is DocumentText.SlideElement.TextBox || el.paragraphs.isEmpty()) return@filter true
        val hasBoxStyle = shape?.fillArgb != null || shape?.strokeArgb != null ||
          el.shapeType in DIAGRAM_PRSTS || shape?.inGroup == true
        if (hasBoxStyle) return@filter true
        val b = elementAabb(el)
        if (hasMultiColumnText && b[1] < 0.90f) return@filter true
        val plain = el.paragraphs.joinToString(" ") { p -> p.runs.joinToString("") { it.text } }.trim()
        if (gMinX == Float.MAX_VALUE) return@filter false
        val boxW = b[2] - b[0]
        val isSandwichedInDiagram = gMinY < Float.MAX_VALUE && b[1] >= gMinY + 0.01f && b[3] <= gMaxY - 0.01f && plain.length <= 220
        val fitsLabelProfile = plain.length <= 48 || (boxW <= 0.45f && plain.length <= 220) || isSandwichedInDiagram
        if (!fitsLabelProfile) return@filter false
        // Exclude wide top-of-slide prose headings, while keeping narrow/table headers and diagram captions.
        if (b[1] < 0.14f && boxW > 0.50f && plain.length > 16) return@filter false
        val marginX = 0.22f
        val marginY = 0.08f
        val withinGeomY = b[1] <= gMaxY + 0.04f
        val belowDiagNonFooter = b[1] <= gMaxY + 0.20f && b[1] < 0.90f
        val overlapsDiag = b[2] >= gMinX - marginX && b[0] <= gMaxX + marginX &&
          b[3] >= gMinY - marginY && (withinGeomY || belowDiagNonFooter)
        overlapsDiag
      }

      kept.forEach { (el, _) ->
        if (el is DocumentText.SlideElement.TextBox) {
          el.paragraphs.forEach { p ->
            diagramOwnedParagraphKeys += p.runs.joinToString("") { it.text }.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
          }
        }
      }

      if (kept.isNotEmpty()) {
        var bMinX = Float.MAX_VALUE; var bMinY = Float.MAX_VALUE
        var bMaxX = -Float.MAX_VALUE; var bMaxY = -Float.MAX_VALUE
        kept.forEach { (el, _) ->
          val b = elementAabb(el)
          bMinX = minOf(bMinX, b[0]); bMinY = minOf(bMinY, b[1])
          bMaxX = maxOf(bMaxX, b[2]); bMaxY = maxOf(bMaxY, b[3])
        }
        diagRawMaxY = bMaxY
        val pad = 0.025f
        val cropMinX = (bMinX - pad).coerceIn(0f, 0.95f)
        val cropMinY = (bMinY - pad).coerceIn(0f, 0.95f)
        val cropMaxX = (bMaxX + pad).coerceIn(cropMinX + 0.05f, 1f)
        val cropMaxY = (bMaxY + pad).coerceIn(cropMinY + 0.05f, 1f)
        val spanX = (cropMaxX - cropMinX).coerceAtLeast(0.05f)
        val spanY = (cropMaxY - cropMinY).coerceAtLeast(0.05f)

        diagWidthPt = (slideW / EMU_PER_PT) * spanX
        diagHeightPt = (slideH / EMU_PER_PT) * spanY

        kept.forEach { (el, _) ->
          elements += when (el) {
            is DocumentText.SlideElement.ImageBox -> el.copy(
              xFrac = (el.xFrac - cropMinX) / spanX,
              yFrac = (el.yFrac - cropMinY) / spanY,
              wFrac = el.wFrac / spanX,
              hFrac = el.hFrac / spanY
            )
            is DocumentText.SlideElement.ConnectorBox -> el.copy(
              xFrac = (el.xFrac - cropMinX) / spanX,
              yFrac = (el.yFrac - cropMinY) / spanY,
              wFrac = el.wFrac / spanX,
              hFrac = el.hFrac / spanY
            )
            is DocumentText.SlideElement.TextBox -> el.copy(
              xFrac = (el.xFrac - cropMinX) / spanX,
              yFrac = (el.yFrac - cropMinY) / spanY,
              wFrac = el.wFrac / spanX,
              hFrac = el.hFrac / spanY
            )
          }
        }
      }
    } else {
      slidePart.pictures.forEach { convertPicture(it, "ppt/slides/", slideRels) }
    }

    // Collect prose & formatted text for the card header/body (excluding diagram labels already shown inside the diagram)
    var bodyMinY = Float.MAX_VALUE
    slidePart.shapes.forEach { rawShape ->
      val converted = convertShape(rawShape, allowEmptyGeometry = false) ?: return@forEach
      val isSlideNumPh = rawShape.phType == "sldNum" || rawShape.phType == "ftr" || rawShape.phType == "dt"
      val isTitlePh = rawShape.phType == "title" || rawShape.phType == "ctrTitle"
      var addedBody = false
      converted.paragraphs.forEach { p ->
        val plainKey = p.runs.joinToString("") { it.text }.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (!isSlideNumPh && plainKey !in diagramOwnedParagraphKeys) {
          allParagraphs += p
          if (plainKey.isNotEmpty()) {
            flatLines += plainKey
            if (!isTitlePh && plainKey != titleNormKey) addedBody = true
          }
        }
      }
      if (addedBody && rawShape.bounds != null) {
        bodyMinY = minOf(bodyMinY, rawShape.bounds.y / slideH)
      }
    }

    val fallbackTitleIdx = flatLines.indexOfFirst { !it.all(Char::isDigit) }.takeIf { it >= 0 } ?: 0
    val title = titleTextFromPh.ifBlank { flatLines.getOrNull(fallbackTitleIdx).orEmpty() }
    val normalizedTitle = title.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    val bodyParagraphs = if (title.isBlank()) {
      allParagraphs
    } else {
      var skippedTitle = false
      allParagraphs.filter { p ->
        val plain = p.runs.joinToString("") { it.text }.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (!skippedTitle && plain == normalizedTitle) {
          skippedTitle = true
          false
        } else !(plain.all(Char::isDigit) && plain.toIntOrNull() == slideNumber)
      }
    }
    val bullets = bodyParagraphs.mapNotNull { p ->
      val plain = p.runs.joinToString("") { it.text }.trim()
      if (plain.isEmpty()) null
      else {
        val pad = if (p.level > 0) "  ".repeat(p.level) else ""
        val prefix = p.bullet?.let { "$it " }.orEmpty()
        "$pad$prefix$plain"
      }
    }

    // Ensure all direct slide images are decoded in `images`.
    slideRels.byId.values
      .map { resolveZipTarget("ppt/slides/", it) }
      .forEach { addImageByZipPath(it) }

    val notesPath = slideRels.firstByTypeSuffix("/notesSlide")?.let { resolveZipTarget("ppt/slides/", it) }
      ?: "ppt/notesSlides/notesSlide$slideNumber.xml"
    val notes = entries[notesPath]?.let { OoxmlExtractor.extractText(it, skipFields = true) }.orEmpty()

    val preserveOriginal = hasFullSlideBg && elements.isNotEmpty()
    val finalBodyParagraphs = if (preserveOriginal) emptyList() else bodyParagraphs
    val finalBullets = if (preserveOriginal) emptyList() else bullets
    val diagramAboveBody = !preserveOriginal && isDiagram && elements.isNotEmpty() && bodyMinY < Float.MAX_VALUE && diagRawMaxY > 0f && diagRawMaxY <= bodyMinY + 0.02f

    return OoxmlExtractor.PptxSlideVisual(
      slideNumber = slideNumber,
      title = title,
      bullets = finalBullets,
      notes = notes,
      images = images,
      slideWidthPt = slideW / EMU_PER_PT,
      slideHeightPt = slideH / EMU_PER_PT,
      diagramWidthPt = diagWidthPt,
      diagramHeightPt = diagHeightPt,
      backgroundArgb = bgArgb,
      isDiagram = isDiagram && elements.isNotEmpty(),
      diagramAboveBody = diagramAboveBody,
      preserveOriginalColors = preserveOriginal,
      imageWidthFracs = imageWidthFracs,
      elements = elements,
      styledParagraphs = finalBodyParagraphs
    )
  }

  private val SYMBOL_ENC_MAP: Map<Int, String> = mapOf(
    0x20 to " ", 0x22 to "∀", 0x24 to "∃", 0x27 to "∋", 0x2A to "∗", 0x2D to "−",
    0x40 to "≅", 0x41 to "Α", 0x42 to "Β", 0x43 to "Χ", 0x44 to "Δ", 0x45 to "Ε",
    0x46 to "Φ", 0x47 to "Γ", 0x48 to "Η", 0x49 to "Ι", 0x4A to "ϑ", 0x4B to "Κ",
    0x4C to "Λ", 0x4D to "Μ", 0x4E to "Ν", 0x4F to "Ο", 0x50 to "Π", 0x51 to "Θ",
    0x52 to "Ρ", 0x53 to "Σ", 0x54 to "Τ", 0x55 to "Υ", 0x56 to "ς", 0x57 to "Ω",
    0x58 to "Ξ", 0x59 to "Ψ", 0x5A to "Ζ", 0x5C to "∴", 0x5E to "⊥",
    0x61 to "α", 0x62 to "β", 0x63 to "χ", 0x64 to "δ", 0x65 to "ε", 0x66 to "φ",
    0x67 to "γ", 0x68 to "η", 0x69 to "ι", 0x6A to "ϕ", 0x6B to "κ", 0x6C to "λ",
    0x6D to "μ", 0x6E to "ν", 0x6F to "ο", 0x70 to "π", 0x71 to "θ", 0x72 to "ρ",
    0x73 to "σ", 0x74 to "τ", 0x75 to "υ", 0x76 to "ϖ", 0x77 to "ω", 0x78 to "ξ",
    0x79 to "ψ", 0x7A to "ζ", 0x7E to "~",
    0xA3 to "≤", 0xA4 to "⁄", 0xA5 to "∞", 0xA6 to "ƒ", 0xA7 to "♣", 0xA8 to "♦",
    0xA9 to "♥", 0xAA to "♠", 0xAB to "↔", 0xAC to "←", 0xAD to "↑", 0xAE to "→", 0xAF to "↓",
    0xB0 to "°", 0xB1 to "±", 0xB2 to "″", 0xB3 to "≥", 0xB4 to "×", 0xB5 to "∝",
    0xB6 to "∂", 0xB7 to "•", 0xB8 to "÷", 0xB9 to "≠", 0xBA to "≡", 0xBB to "≈", 0xBC to "…",
    0xC0 to "ℵ", 0xC1 to "ℑ", 0xC2 to "ℜ", 0xC3 to "℘", 0xC4 to "⊗", 0xC5 to "⊕",
    0xC6 to "∅", 0xC7 to "∩", 0xC8 to "∪", 0xC9 to "⊃", 0xCA to "⊇", 0xCB to "⊄",
    0xCC to "⊂", 0xCD to "⊆", 0xCE to "∈", 0xCF to "∉",
    0xD0 to "∠", 0xD1 to "∇", 0xD2 to "®", 0xD3 to "©", 0xD4 to "™", 0xD5 to "∏",
    0xD6 to "√", 0xD7 to "·", 0xD8 to "¬", 0xD9 to "∧", 0xDA to "∨",
    0xDB to "⇔", 0xDC to "⇐", 0xDD to "⇑", 0xDE to "⇒", 0xDF to "⇓",
    0xE0 to "◊", 0xE1 to "⟨", 0xE5 to "∑", 0xF1 to "⟩", 0xF2 to "∫"
  )

  private val WINGDINGS_MAP: Map<Int, String> = mapOf(
    0x20 to " ", 0x6C to "●", 0x6E to "■", 0x6F to "□", 0x70 to "▪", 0x71 to "▫",
    0x75 to "◆", 0x76 to "❖", 0xA7 to "▪", 0xA8 to "◻", 0xB7 to "•",
    0xD8 to "➢", 0xE0 to "→", 0xE8 to "→", 0xF0 to "→", 0xFB to "✗", 0xFC to "✓", 0xFD to "☒", 0xFE to "☑"
  )

  /**
   * Decodes Windows Symbol / Wingdings private-use-area glyphs (U+F020..U+F0FF) and runs explicitly
   * tagged with `typeface="Symbol"` into standard cross-platform Unicode math and Greek symbols.
   */
  fun decodeSymbolText(raw: String, typeface: String? = null): String {
    if (raw.isEmpty()) return raw
    val isSymFont = typeface?.equals("Symbol", ignoreCase = true) == true
    val isWingFont = typeface?.contains("Wingdings", ignoreCase = true) == true ||
      typeface?.contains("Webdings", ignoreCase = true) == true
    val needsDecode = isSymFont || isWingFont || raw.any { it.code in 0xE000..0xF8FF }
    if (!needsDecode) return raw
    return buildString(raw.length) {
      for (ch in raw) {
        val code = ch.code
        when {
          code in 0xF020..0xF0FF -> {
            val low = code and 0xFF
            val mapped = if (isWingFont) WINGDINGS_MAP[low] ?: SYMBOL_ENC_MAP[low] else SYMBOL_ENC_MAP[low]
            append(mapped ?: if (low in 0x20..0x7E) low.toChar().toString() else "•")
          }
          isSymFont && code in 0x0020..0x00FF -> {
            append(SYMBOL_ENC_MAP[code] ?: ch.toString())
          }
          isWingFont && code in 0x0020..0x00FF -> {
            append(WINGDINGS_MAP[code] ?: ch.toString())
          }
          code in 0xE000..0xF8FF -> append("•")
          else -> append(ch)
        }
      }
    }
  }

  private fun normalizeBulletChar(raw: String, buFont: String? = null): String {
    if (raw.isEmpty()) return "•"
    val first = raw[0]
    if (buFont != null && (buFont.contains("Wingdings", true) || buFont.contains("Webdings", true))) {
      WINGDINGS_MAP[first.code and 0xFF]?.let { return it }
    }
    return when (first) {
      '\uF0B7', '\uF09F', '\uF06C', '\u00B7', '\u2022', '\u2219' -> "•"
      '\uF0A7', '\uF06E', '\u25AA', '\u25A0' -> "▪"
      '\uF0E0', '\uF0E8', '\uF0AE', '\uF0DE', '\uF0F0', '\u2192', '\u2794', '\u27A4', '\u21D2', '\u21A6' -> "→"
      '\uF0D8', '\u27A2' -> "➢"
      '\uF0D9', '\uF0DA', '\u25B8', '\u25BA' -> "▸"
      '\uF0FC', '\uF0FE', '\u2713', '\u2714' -> "✓"
      '\uF02D', '\u2013', '\u2014', '-' -> "–"
      else -> if (first.code in 0xE000..0xF8FF) "•" else raw
    }
  }

  private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
    val map = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        if (!entry.isDirectory) map[entry.name] = zip.readBytes()
        zip.closeEntry()
        entry = zip.nextEntry
      }
    }
    return map
  }

  private data class RelsInfo(val byId: Map<String, String>, val byType: List<Pair<String, String>>) {
    fun firstByTypeSuffix(suffix: String): String? =
      byType.firstOrNull { (type, _) -> type.endsWith(suffix) || type == suffix.removePrefix("/") }?.second
  }

  private fun parseRelationships(xmlBytes: ByteArray?): RelsInfo {
    if (xmlBytes == null) return RelsInfo(emptyMap(), emptyList())
    val byId = LinkedHashMap<String, String>()
    val byType = mutableListOf<Pair<String, String>>()
    streamXml(xmlBytes) { token, localName, _, attr ->
      if (token == XmlToken.START_TAG && localName == "Relationship") {
        val id = attr("Id").orEmpty()
        val type = attr("Type").orEmpty()
        val target = attr("Target").orEmpty()
        if (id.isNotBlank() && target.isNotBlank()) byId[id] = target
        if (type.isNotBlank() && target.isNotBlank()) byType += type to target
      }
    }
    return RelsInfo(byId, byType)
  }

  private fun resolveZipTarget(baseDir: String, target: String): String {
    if (target.startsWith("/")) return target.removePrefix("/")
    val stack = ArrayDeque<String>()
    for (part in (baseDir + target).split('/')) {
      when (part) {
        "", "." -> {}
        ".." -> stack.removeLastOrNull()
        else -> stack.addLast(part)
      }
    }
    return stack.joinToString("/")
  }

  private fun parseSlideSize(presBytes: ByteArray?): SlideSize {
    var cx = 9_144_000L
    var cy = 6_858_000L
    if (presBytes != null) {
      streamXml(presBytes) { token, localName, _, attr ->
        if (token == XmlToken.START_TAG && localName == "sldSz") {
          attr("cx")?.toLongOrNull()?.takeIf { it > 0 }?.let { cx = it }
          attr("cy")?.toLongOrNull()?.takeIf { it > 0 }?.let { cy = it }
        }
      }
    }
    return SlideSize(cx, cy)
  }

  private data class ColorSpec(
    val kind: String,
    val rawVal: String,
    var lumMod: Float? = null,
    var lumOff: Float? = null,
    var tint: Float? = null,
    var shade: Float? = null,
    var alpha: Float? = null
  ) {
    fun resolve(theme: Map<String, Int>, clrMap: Map<String, String>): Int? {
      val base = when (kind) {
        "srgbClr" -> parseHexRgb(rawVal)
        "sysClr" -> parseHexRgb(rawVal)
        "prstClr" -> NAMED_COLORS[rawVal.lowercase()]
        "schemeClr" -> {
          val mapped = clrMap[rawVal] ?: rawVal
          theme[mapped] ?: theme[rawVal] ?: when (mapped) {
            "lt1", "bg1" -> 0xFFFFFFFF.toInt()
            "dk1", "tx1" -> 0xFF000000.toInt()
            else -> null
          }
        }
        else -> null
      } ?: return null

      var r = ((base ushr 16) and 0xFF).toFloat() / 255f
      var g = ((base ushr 8) and 0xFF).toFloat() / 255f
      var b = (base and 0xFF).toFloat() / 255f

      lumMod?.let { m -> r *= m; g *= m; b *= m }
      lumOff?.let { o -> r += o; g += o; b += o }
      tint?.let { t -> r = 1f - (1f - r) * t; g = 1f - (1f - g) * t; b = 1f - (1f - b) * t }
      shade?.let { s -> r *= s; g *= s; b *= s }
      val a = ((alpha ?: 1f).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
      val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
      val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
      val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
      return (a shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
  }

  private fun parseHexRgb(hex: String): Int? {
    val clean = hex.trim().removePrefix("#")
    val rgb = clean.toIntOrNull(16) ?: return null
    return if (clean.length <= 6) (0xFF shl 24) or rgb else rgb
  }

  private fun parseThemeColors(themeBytes: ByteArray): Map<String, Int> {
    val colors = LinkedHashMap<String, Int>()
    var inScheme = false
    var donePrimaryScheme = false
    var currentSlot: String? = null
    streamXml(themeBytes) { token, localName, _, attr ->
      if (donePrimaryScheme) return@streamXml
      when (token) {
        XmlToken.START_TAG -> {
          if (localName == "clrScheme") inScheme = true
          else if (inScheme && currentSlot == null) currentSlot = localName
          else if (inScheme && currentSlot != null) {
            when (localName) {
              "srgbClr" -> attr("val")?.let(::parseHexRgb)?.let { colors[currentSlot!!] = it }
              "sysClr" -> (attr("lastClr") ?: attr("val"))?.let(::parseHexRgb)?.let { colors[currentSlot!!] = it }
            }
          }
        }
        XmlToken.END_TAG -> {
          if (localName == "clrScheme") {
            inScheme = false
            donePrimaryScheme = true
            currentSlot = null
          } else if (inScheme && localName == currentSlot) {
            currentSlot = null
          }
        }
        XmlToken.TEXT -> {}
      }
    }
    return colors
  }

  private fun defaultClrMap(): Map<String, String> = mapOf(
    "bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2",
    "accent1" to "accent1", "accent2" to "accent2", "accent3" to "accent3",
    "accent4" to "accent4", "accent5" to "accent5", "accent6" to "accent6",
    "hlink" to "hlink", "folHlink" to "folHlink"
  )

  private fun parseClrMap(masterBytes: ByteArray): Map<String, String> {
    val map = LinkedHashMap<String, String>(defaultClrMap())
    streamXml(masterBytes) { token, localName, _, attr ->
      if (token == XmlToken.START_TAG && localName == "clrMap") {
        map.keys.toList().forEach { key -> attr(key)?.takeIf { it.isNotBlank() }?.let { map[key] = it } }
      }
    }
    return map
  }

  private fun parseClrMapOverride(xmlBytes: ByteArray): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    streamXml(xmlBytes) { token, localName, _, attr ->
      if (token == XmlToken.START_TAG && localName == "overrideClrMapping") {
        defaultClrMap().keys.forEach { key -> attr(key)?.takeIf { it.isNotBlank() }?.let { map[key] = it } }
      }
    }
    return map
  }

  private data class TransformedBox(
    val bounds: BoxBounds,
    val rotDeg: Float,
    val flipH: Boolean,
    val flipV: Boolean
  )

  private data class GroupTransform(
    val offX: Long,
    val offY: Long,
    val extCx: Long,
    val extCy: Long,
    val chOffX: Long,
    val chOffY: Long,
    val chExtCx: Long,
    val chExtCy: Long,
    val rotDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false
  ) {
    private fun orientMatrix(deg: Float, fH: Boolean, fV: Boolean): DoubleArray {
      val rad = deg * Math.PI / 180.0
      val c = kotlin.math.cos(rad)
      val s = kotlin.math.sin(rad)
      val sh = if (fH) -1.0 else 1.0
      val sv = if (fV) -1.0 else 1.0
      // M = R(deg) * diag(sh, sv)
      return doubleArrayOf(c * sh, -s * sv, s * sh, c * sv)
    }

    fun transform(input: TransformedBox): TransformedBox {
      val b = input.bounds
      val sx = if (chExtCx > 0) extCx.toDouble() / chExtCx.toDouble() else 1.0
      val sy = if (chExtCy > 0) extCy.toDouble() / chExtCy.toDouble() else 1.0

      val childCenterX = b.x + b.cx * 0.5
      val childCenterY = b.y + b.cy * 0.5
      val localCenterX = if (chExtCx > 0) offX + (childCenterX - chOffX) * sx else offX + extCx * 0.5 + (childCenterX - chOffX)
      val localCenterY = if (chExtCy > 0) offY + (childCenterY - chOffY) * sy else offY + extCy * 0.5 + (childCenterY - chOffY)

      val newCx = (b.cx * sx).roundToInt().toLong()
      val newCy = (b.cy * sy).roundToInt().toLong()

      if (rotDeg == 0f && !flipH && !flipV) {
        return TransformedBox(
          bounds = BoxBounds(
            x = (localCenterX - newCx * 0.5).roundToInt().toLong(),
            y = (localCenterY - newCy * 0.5).roundToInt().toLong(),
            cx = newCx,
            cy = newCy
          ),
          rotDeg = input.rotDeg,
          flipH = input.flipH,
          flipV = input.flipV
        )
      }

      val gx = offX + extCx * 0.5
      val gy = offY + extCy * 0.5
      val dx = localCenterX - gx
      val dy = localCenterY - gy
      val fx = if (flipH) -dx else dx
      val fy = if (flipV) -dy else dy
      val rad = rotDeg * Math.PI / 180.0
      val c = kotlin.math.cos(rad)
      val s = kotlin.math.sin(rad)
      val newCenterX = gx + fx * c - fy * s
      val newCenterY = gy + fx * s + fy * c

      val (outRot, outFlipH, outFlipV) = if (!flipH && !flipV) {
        Triple(normalizeDeg(input.rotDeg + rotDeg), input.flipH, input.flipV)
      } else {
        val mGrp = orientMatrix(rotDeg, flipH, flipV)
        val mChild = orientMatrix(input.rotDeg, input.flipH, input.flipV)
        val n00 = mGrp[0] * mChild[0] + mGrp[1] * mChild[2]
        val n01 = mGrp[0] * mChild[1] + mGrp[1] * mChild[3]
        val n10 = mGrp[2] * mChild[0] + mGrp[3] * mChild[2]
        val n11 = mGrp[2] * mChild[1] + mGrp[3] * mChild[3]
        val det = n00 * n11 - n01 * n10
        val deg = (kotlin.math.atan2(-n01, n11) * 180.0 / Math.PI).toFloat()
        Triple(normalizeDeg(deg), det < 0.0, false)
      }

      return TransformedBox(
        bounds = BoxBounds(
          x = (newCenterX - newCx * 0.5).roundToInt().toLong(),
          y = (newCenterY - newCy * 0.5).roundToInt().toLong(),
          cx = newCx,
          cy = newCy
        ),
        rotDeg = outRot,
        flipH = outFlipH,
        flipV = outFlipV
      )
    }

    private fun normalizeDeg(d: Float): Float {
      var r = d % 360f
      if (r > 180f) r -= 360f
      if (r <= -180f) r += 360f
      return r
    }
  }

  private fun parsePart(xmlBytes: ByteArray, resolveColor: (ColorSpec?) -> Int?): ParsedPart {
    var showMasterSp = true
    var bgArgb: Int? = null
    var bgImageEmbed: String? = null

    val shapes = mutableListOf<RawShape>()
    val pictures = mutableListOf<RawPicture>()
    val connectors = mutableListOf<RawConnector>()
    val drawItems = mutableListOf<RawDrawItem>()
    var titleStyle = TextStyleList()
    var bodyStyle = TextStyleList()
    var otherStyle = TextStyleList()

    var depth = 0
    var bgDepth = -1
    var txStylesDepth = -1
    var styleBucket = ""
    var styleBucketDepth = -1
    var lstStyleDepth = -1
    var currentStyleLevels = LinkedHashMap<Int, LevelStyle>()
    var currentDefPPr = LevelStyle()

    var spDepth = -1
    var picDepth = -1
    var cxnDepth = -1
    var gfDepth = -1
    var gfX = 0L; var gfY = 0L; var gfCx = 0L; var gfCy = 0L
    var tblDepth = -1
    var trDepth = -1
    var tcDepth = -1
    var tcPrDepth = -1
    var tblGridCols = mutableListOf<Long>()
    data class RawTblCell(
      val col: Int,
      val span: Int,
      val vMerge: Boolean,
      val fillArgb: Int?,
      val paragraphs: List<RawParagraph>
    )
    var tblRows = mutableListOf<Pair<Long, MutableList<RawTblCell>>>()
    var curRowCells = mutableListOf<RawTblCell>()
    var curRowH = 0L
    var curColIdx = 0
    var curGridSpan = 1
    var curVMerge = false
    var curTcFillArgb: Int? = null
    var spPrDepth = -1
    var txBodyDepth = -1
    val grpSpDepthStack = ArrayDeque<Int>()
    var grpPrDepth = -1
    val grpTransforms = ArrayDeque<GroupTransform>()
    var grpOffX = 0L; var grpOffY = 0L; var grpExtCx = 0L; var grpExtCy = 0L
    var grpChOffX = 0L; var grpChOffY = 0L; var grpChExtCx = 0L; var grpChExtCy = 0L
    var grpRotDeg = 0f; var grpFlipH = false; var grpFlipV = false

    // Shape / Picture / Connector shared builders
    var phType: String? = null
    var phIdx: String? = null
    var boxX: Long? = null; var boxY: Long? = null; var boxCx: Long? = null; var boxCy: Long? = null
    var rotDeg = 0f
    var flipH = false
    var flipV = false
    var prstGeom = "rect"
    var adj1: Float? = null
    var adj2: Float? = null
    var adj3: Float? = null
    var adj4: Float? = null
    var spFillArgb: Int? = null
    var spNoFill = false
    var lnStrokeArgb: Int? = null
    var lnNoFill = false
    var lnWidthPt = 1f
    var lnDashed = false
    var lnHeadArrow: String? = null
    var lnTailArrow: String? = null
    var spVerticalAlign = "t"
    var spLstStyle = TextStyleList()
    val spParagraphs = mutableListOf<RawParagraph>()

    // Custom geometry builders
    var custGeomDepth = -1
    var customPaths = mutableListOf<DocumentText.CustomShapePath>()
    var curPathDepth = -1
    var curPathW = 1f
    var curPathH = 1f
    var curPathFill = true
    var curPathStroke = true
    var curPathOps = mutableListOf<DocumentText.SlidePathOp>()
    var pathCmd = ""
    var pathPts = mutableListOf<Pair<Float, Float>>()

    // Picture builder
    var picEmbedId = ""

    // Paragraph / Run builders
    var pDepth = -1
    var pPrDepth = -1
    var pLevel = 0
    var activeLevelStyle = LevelStyle()
    var activeStyleTargetLevel = -99
    var buClrDepth = -1
    var lnSpcDepth = -1
    var rPrDepth = -1
    var defRPrDepth = -1
    var solidFillDepth = -1
    var pattFillDepth = -1
    var pattClrTarget = ""
    var pattPrst = ""
    var pattFgArgb: Int? = null
    var pattBgArgb: Int? = null
    var shapeStyleDepth = -1
    var styleFillIdx = 0
    var styleLnIdx = 0
    val grpFillStack = ArrayDeque<Int?>()
    var gradFillDepth = -1
    var gradGsPos = 0f
    var gradStops = mutableListOf<DocumentText.SlideGradientStop>()
    var gradRadial = false
    var gradAngleDeg = 90f
    var lnDepth = -1
    var effectLstDepth = -1
    var extLstDepth = -1

    var pRuns = mutableListOf<RawRun>()
    var inR = false
    var inFld = false
    var inT = false
    var runText = StringBuilder()
    var runBold: Boolean? = null
    var runItalic: Boolean? = null
    var runSizePt: Float? = null
    var runColorArgb: Int? = null
    var runBaselinePct = 0f
    var runFontTypeface: String? = null
    var endParaSizePt: Float? = null

    var activeColorSpec: ColorSpec? = null
    var colorSpecTarget = "" // "bg", "spFill", "lnStroke", "buClr", "defRPr", "rPr"

    fun resetGeomProps() {
      boxX = null; boxY = null; boxCx = null; boxCy = null
      rotDeg = 0f; flipH = false; flipV = false
      prstGeom = "rect"; adj1 = null; adj2 = null; adj3 = null; adj4 = null
      spFillArgb = null; spNoFill = false
      gradStops = mutableListOf(); gradRadial = false; gradAngleDeg = 90f
      lnStrokeArgb = null; lnNoFill = false; lnWidthPt = 1f; lnDashed = false
      lnHeadArrow = null; lnTailArrow = null
      customPaths = mutableListOf()
    }

    fun applyTransformToBox(raw: BoxBounds?, rawRotDeg: Float, rawFlipH: Boolean, rawFlipV: Boolean): TransformedBox? {
      val b = raw ?: return null
      var cur = TransformedBox(b, rawRotDeg, rawFlipH, rawFlipV)
      for (g in grpTransforms.reversed()) {
        cur = g.transform(cur)
      }
      return cur
    }

    fun blendPatternColor(fg: Int?, bg: Int?, prst: String): Int? {
      if (fg == null) return bg
      if (bg == null) return fg
      val fgWeight = when {
        prst.startsWith("pct") -> (prst.removePrefix("pct").toIntOrNull()?.coerceIn(5, 95) ?: 50) / 100f
        prst.startsWith("lt") || prst.startsWith("nar") -> 0.25f
        prst.startsWith("dk") -> 0.65f
        else -> 0.35f
      }
      val bgWeight = 1f - fgWeight
      val a = ((((fg ushr 24) and 0xFF) * fgWeight) + (((bg ushr 24) and 0xFF) * bgWeight)).roundToInt().coerceIn(0, 255)
      val r = ((((fg ushr 16) and 0xFF) * fgWeight) + (((bg ushr 16) and 0xFF) * bgWeight)).roundToInt().coerceIn(0, 255)
      val g = ((((fg ushr 8) and 0xFF) * fgWeight) + (((bg ushr 8) and 0xFF) * bgWeight)).roundToInt().coerceIn(0, 255)
      val b = (((fg and 0xFF) * fgWeight) + ((bg and 0xFF) * bgWeight)).roundToInt().coerceIn(0, 255)
      return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun finishColorSpec() {
      val resolved = resolveColor(activeColorSpec)
      activeColorSpec = null
      if (resolved == null) return
      when (colorSpecTarget) {
        "bg" -> if (bgArgb == null) bgArgb = resolved
        "spFill" -> if (!spNoFill && spFillArgb == null) spFillArgb = resolved
        "pattFg" -> pattFgArgb = resolved
        "pattBg" -> pattBgArgb = resolved
        "grpFill" -> if (grpFillStack.isNotEmpty()) {
          grpFillStack[grpFillStack.lastIndex] = grpFillStack.last() ?: resolved
        }
        "fillRef" -> if (!spNoFill && spFillArgb == null && styleFillIdx > 0) spFillArgb = resolved
        "lnRef" -> if (!lnNoFill && lnStrokeArgb == null && styleLnIdx > 0) lnStrokeArgb = resolved
        "gradStop" -> if (!spNoFill) {
          gradStops += DocumentText.SlideGradientStop(gradGsPos, resolved)
          if (spFillArgb == null) spFillArgb = resolved
        }
        "tcFill" -> if (curTcFillArgb == null) curTcFillArgb = resolved
        "lnStroke" -> if (!lnNoFill && lnStrokeArgb == null) lnStrokeArgb = resolved
        "buClr" -> activeLevelStyle = activeLevelStyle.copy(buColorArgb = resolved)
        "defRPr" -> activeLevelStyle = activeLevelStyle.copy(colorArgb = resolved)
        "rPr" -> runColorArgb = resolved
      }
      colorSpecTarget = ""
    }

    val insideObject: () -> Boolean = { spDepth >= 0 || picDepth >= 0 || cxnDepth >= 0 }

    streamXml(xmlBytes) { token, localName, text, attr ->
      when (token) {
        XmlToken.START_TAG -> {
          depth++
          when (localName) {
            "extLst" -> if (extLstDepth < 0) extLstDepth = depth
            "sld", "sldLayout" -> {
              if (attr("showMasterSp") == "0") showMasterSp = false
            }
            "bg" -> bgDepth = depth
            "txStyles" -> txStylesDepth = depth
            "titleStyle", "bodyStyle", "otherStyle" -> if (txStylesDepth >= 0 && spDepth < 0) {
              styleBucket = localName
              styleBucketDepth = depth
              currentDefPPr = LevelStyle()
              currentStyleLevels = LinkedHashMap()
            }
            "grpSp" -> grpSpDepthStack.addLast(depth)
            "grpSpPr" -> if (grpSpDepthStack.isNotEmpty() && !insideObject()) {
              grpPrDepth = depth
              grpFillStack.addLast(null)
              grpOffX = 0L; grpOffY = 0L; grpExtCx = 1L; grpExtCy = 1L
              grpChOffX = 0L; grpChOffY = 0L; grpChExtCx = 1L; grpChExtCy = 1L
              grpRotDeg = 0f; grpFlipH = false; grpFlipV = false
            }
            "sp" -> if (!insideObject()) {
              spDepth = depth
              phType = null; phIdx = null
              spVerticalAlign = "t"
              spLstStyle = TextStyleList()
              spParagraphs.clear()
              resetGeomProps()
            }
            "pic" -> if (!insideObject()) {
              picDepth = depth
              picEmbedId = ""
              resetGeomProps()
            }
            "cxnSp" -> if (!insideObject()) {
              cxnDepth = depth
              resetGeomProps()
              prstGeom = "straightConnector1"
            }
            "graphicFrame" -> if (!insideObject()) {
              gfDepth = depth
              gfX = 0L; gfY = 0L; gfCx = 0L; gfCy = 0L
            }
            "tbl" -> if (gfDepth >= 0 && !insideObject()) {
              tblDepth = depth
              tblGridCols = mutableListOf()
              tblRows = mutableListOf()
            }
            "gridCol" -> if (tblDepth >= 0) {
              attr("w")?.toLongOrNull()?.takeIf { it > 0 }?.let { tblGridCols += it }
            }
            "tr" -> if (tblDepth >= 0) {
              trDepth = depth
              curRowH = attr("h")?.toLongOrNull()?.coerceAtLeast(100_000L) ?: 370_840L
              curRowCells = mutableListOf()
              curColIdx = 0
            }
            "tc" -> if (trDepth >= 0) {
              tcDepth = depth
              curGridSpan = attr("gridSpan")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
              curVMerge = attr("vMerge") == "1" || attr("rowSpan")?.let { false } == true
              curTcFillArgb = null
              spParagraphs.clear()
              spVerticalAlign = "ctr"
            }
            "tcPr" -> if (tcDepth >= 0) tcPrDepth = depth
            "spPr" -> if (insideObject()) spPrDepth = depth
            "txBody" -> if (spDepth >= 0 || tcDepth >= 0) txBodyDepth = depth
            "bodyPr" -> if (txBodyDepth >= 0) {
              attr("anchor")?.takeIf { it.isNotBlank() }?.let { spVerticalAlign = it }
            }
            "lstStyle" -> if ((spDepth >= 0 || tcDepth >= 0) && txBodyDepth >= 0) {
              lstStyleDepth = depth
              currentDefPPr = LevelStyle()
              currentStyleLevels = LinkedHashMap()
            }
            "ph" -> if (spDepth >= 0 && txBodyDepth < 0) {
              phType = attr("type") ?: phType
              phIdx = attr("idx") ?: phIdx
            }
            "xfrm" -> when {
              grpPrDepth >= 0 -> {
                attr("rot")?.toFloatOrNull()?.let { grpRotDeg = it / 60_000f }
                grpFlipH = attr("flipH") == "1" || attr("flipH") == "true"
                grpFlipV = attr("flipV") == "1" || attr("flipV") == "true"
              }
              spPrDepth >= 0 -> {
                attr("rot")?.toFloatOrNull()?.let { rotDeg = it / 60_000f }
                flipH = attr("flipH") == "1" || attr("flipH") == "true"
                flipV = attr("flipV") == "1" || attr("flipV") == "true"
              }
            }
            "off" -> when {
              grpPrDepth >= 0 -> {
                grpOffX = attr("x")?.toLongOrNull() ?: 0L
                grpOffY = attr("y")?.toLongOrNull() ?: 0L
              }
              spPrDepth >= 0 -> {
                boxX = attr("x")?.toLongOrNull()
                boxY = attr("y")?.toLongOrNull()
              }
              gfDepth >= 0 && tblDepth < 0 -> {
                gfX = attr("x")?.toLongOrNull() ?: 0L
                gfY = attr("y")?.toLongOrNull() ?: 0L
              }
            }
            "ext" -> if (extLstDepth < 0) {
              when {
                grpPrDepth >= 0 -> {
                  grpExtCx = attr("cx")?.toLongOrNull() ?: 1L
                  grpExtCy = attr("cy")?.toLongOrNull() ?: 1L
                }
                spPrDepth >= 0 -> {
                  boxCx = attr("cx")?.toLongOrNull()
                  boxCy = attr("cy")?.toLongOrNull()
                }
                gfDepth >= 0 && tblDepth < 0 -> {
                  gfCx = attr("cx")?.toLongOrNull() ?: 0L
                  gfCy = attr("cy")?.toLongOrNull() ?: 0L
                }
              }
            }
            "chOff" -> if (grpPrDepth >= 0) {
              grpChOffX = attr("x")?.toLongOrNull() ?: 0L
              grpChOffY = attr("y")?.toLongOrNull() ?: 0L
            }
            "chExt" -> if (grpPrDepth >= 0) {
              grpChExtCx = attr("cx")?.toLongOrNull() ?: 1L
              grpChExtCy = attr("cy")?.toLongOrNull() ?: 1L
            }
            "prstGeom" -> if (spPrDepth >= 0 && extLstDepth < 0) {
              attr("prst")?.takeIf { it.isNotBlank() }?.let { prstGeom = it }
            }
            "gd" -> if (spPrDepth >= 0 && extLstDepth < 0) {
              val fmla = attr("fmla").orEmpty()
              val v = if (fmla.startsWith("val ")) fmla.removePrefix("val ").trim().toFloatOrNull()?.div(100_000f) else null
              if (v != null) {
                when (attr("name")) {
                  "adj", "adj1" -> adj1 = v
                  "adj2" -> adj2 = v
                  "adj3" -> adj3 = v
                  "adj4" -> adj4 = v
                }
              }
            }
            "custGeom" -> if (spPrDepth >= 0 && extLstDepth < 0) custGeomDepth = depth
            "path" -> when {
              custGeomDepth >= 0 -> {
                curPathDepth = depth
                curPathW = attr("w")?.toFloatOrNull()?.coerceAtLeast(1f) ?: 100f
                curPathH = attr("h")?.toFloatOrNull()?.coerceAtLeast(1f) ?: 100f
                curPathFill = attr("fill") != "none"
                curPathStroke = attr("stroke") != "0" && attr("stroke") != "false"
                curPathOps = mutableListOf()
              }
              gradFillDepth >= 0 -> gradRadial = true
            }
            "moveTo", "lnTo", "quadBezTo", "cubicBezTo" -> if (curPathDepth >= 0) {
              pathCmd = localName
              pathPts = mutableListOf()
            }
            "close" -> if (curPathDepth >= 0) {
              curPathOps += DocumentText.SlidePathOp.Close
            }
            "pt" -> if (curPathDepth >= 0 && pathCmd.isNotEmpty()) {
              val px = attr("x")?.toFloatOrNull() ?: 0f
              val py = attr("y")?.toFloatOrNull() ?: 0f
              pathPts += px to py
            }
            "blip" -> if (extLstDepth < 0) {
              when {
                bgDepth >= 0 -> if (bgImageEmbed == null) bgImageEmbed = attr("embed").orEmpty()
                picDepth >= 0 -> picEmbedId = attr("embed").orEmpty()
              }
            }
            "ln" -> if (spPrDepth >= 0 && txBodyDepth < 0 && extLstDepth < 0) {
              lnDepth = depth
              lnWidthPt = attr("w")?.toFloatOrNull()?.div(EMU_PER_PT)?.coerceAtLeast(0.75f) ?: 1f
            }
            "prstDash" -> if (lnDepth >= 0 && extLstDepth < 0) {
              val dashVal = attr("val").orEmpty()
              if (dashVal.isNotBlank() && dashVal != "solid") lnDashed = true
            }
            "headEnd" -> if (lnDepth >= 0 && extLstDepth < 0) {
              attr("type")?.takeIf { it.isNotBlank() && it != "none" }?.let { lnHeadArrow = it }
            }
            "tailEnd" -> if (lnDepth >= 0 && extLstDepth < 0) {
              attr("type")?.takeIf { it.isNotBlank() && it != "none" }?.let { lnTailArrow = it }
            }
            "effectLst" -> effectLstDepth = depth
            "noFill" -> if (extLstDepth < 0 && spPrDepth >= 0 && txBodyDepth < 0) {
              if (lnDepth >= 0) lnNoFill = true else spNoFill = true
            }
            "solidFill" -> if (extLstDepth < 0 && effectLstDepth < 0) solidFillDepth = depth
            "pattFill" -> if (extLstDepth < 0 && effectLstDepth < 0 && spPrDepth >= 0 && txBodyDepth < 0) {
              pattFillDepth = depth
              pattPrst = attr("prst").orEmpty()
              pattFgArgb = null
              pattBgArgb = null
            }
            "fgClr", "bgClr" -> if (pattFillDepth >= 0) pattClrTarget = localName
            "grpFill" -> if (extLstDepth < 0 && spPrDepth >= 0 && txBodyDepth < 0 && !spNoFill && spFillArgb == null) {
              grpFillStack.lastOrNull { it != null }?.let { spFillArgb = it }
            }
            "style" -> if (insideObject() && spPrDepth < 0 && txBodyDepth < 0) {
              shapeStyleDepth = depth
              styleFillIdx = 0; styleLnIdx = 0
            }
            "fillRef" -> if (shapeStyleDepth >= 0) styleFillIdx = attr("idx")?.toIntOrNull() ?: 0
            "lnRef" -> if (shapeStyleDepth >= 0) styleLnIdx = attr("idx")?.toIntOrNull() ?: 0
            "gradFill" -> if (extLstDepth < 0 && effectLstDepth < 0 && spPrDepth >= 0 && txBodyDepth < 0 && lnDepth < 0) {
              gradFillDepth = depth
              gradStops = mutableListOf()
              gradRadial = false
              gradAngleDeg = 90f
            }
            "gs" -> if (gradFillDepth >= 0) {
              gradGsPos = attr("pos")?.toFloatOrNull()?.div(100_000f)?.coerceIn(0f, 1f) ?: 0f
            }
            "lin" -> if (gradFillDepth >= 0) {
              attr("ang")?.toFloatOrNull()?.div(60_000f)?.let { gradAngleDeg = it }
            }
            "srgbClr", "schemeClr", "sysClr", "prstClr" -> if (extLstDepth < 0 && effectLstDepth < 0) {
              val raw = attr("lastClr") ?: attr("val") ?: ""
              val target = when {
                rPrDepth >= 0 && solidFillDepth >= 0 -> "rPr"
                defRPrDepth >= 0 && solidFillDepth >= 0 -> "defRPr"
                buClrDepth >= 0 && solidFillDepth >= 0 -> "buClr"
                bgDepth >= 0 -> "bg"
                grpPrDepth >= 0 && solidFillDepth >= 0 -> "grpFill"
                lnDepth >= 0 && solidFillDepth >= 0 -> "lnStroke"
                tcPrDepth >= 0 && solidFillDepth >= 0 -> "tcFill"
                pattFillDepth >= 0 && pattClrTarget == "fgClr" -> "pattFg"
                pattFillDepth >= 0 && pattClrTarget == "bgClr" -> "pattBg"
                shapeStyleDepth >= 0 && styleFillIdx > 0 -> "fillRef"
                shapeStyleDepth >= 0 && styleLnIdx > 0 -> "lnRef"
                gradFillDepth >= 0 -> "gradStop"
                spPrDepth >= 0 && txBodyDepth < 0 && solidFillDepth >= 0 -> "spFill"
                else -> ""
              }
              if (target.isNotEmpty() && raw.isNotBlank()) {
                activeColorSpec = ColorSpec(localName, raw)
                colorSpecTarget = target
              }
            }
            "lumMod" -> activeColorSpec?.let { it.lumMod = attr("val")?.toFloatOrNull()?.div(100_000f) }
            "lumOff" -> activeColorSpec?.let { it.lumOff = attr("val")?.toFloatOrNull()?.div(100_000f) }
            "tint" -> activeColorSpec?.let { it.tint = attr("val")?.toFloatOrNull()?.div(100_000f) }
            "shade" -> activeColorSpec?.let { it.shade = attr("val")?.toFloatOrNull()?.div(100_000f) }
            "alpha" -> activeColorSpec?.let { it.alpha = attr("val")?.toFloatOrNull()?.div(100_000f) }
            "defPPr", "lvl1pPr", "lvl2pPr", "lvl3pPr", "lvl4pPr", "lvl5pPr", "lvl6pPr", "lvl7pPr", "lvl8pPr", "lvl9pPr" -> {
              if (lstStyleDepth >= 0 || styleBucketDepth >= 0) {
                activeStyleTargetLevel = if (localName == "defPPr") -1 else localName.removePrefix("lvl").removeSuffix("pPr").toInt() - 1
                activeLevelStyle = LevelStyle(
                  algn = attr("algn"),
                  marLPt = attr("marL")?.toFloatOrNull()?.div(EMU_PER_PT),
                  indentPt = attr("indent")?.toFloatOrNull()?.div(EMU_PER_PT)
                )
              }
            }
            "p" -> if (txBodyDepth >= 0) {
              pDepth = depth
              pLevel = 0
              activeLevelStyle = LevelStyle()
              pRuns = mutableListOf()
              endParaSizePt = null
            }
            "pPr" -> if (pDepth >= 0) {
              pPrDepth = depth
              activeStyleTargetLevel = -2
              pLevel = attr("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
              activeLevelStyle = LevelStyle(
                algn = attr("algn"),
                marLPt = attr("marL")?.toFloatOrNull()?.div(EMU_PER_PT),
                indentPt = attr("indent")?.toFloatOrNull()?.div(EMU_PER_PT)
              )
            }
            "lnSpc" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) lnSpcDepth = depth
            "spcPct" -> if (lnSpcDepth >= 0) {
              attr("val")?.toFloatOrNull()?.div(100_000f)?.let { pct ->
                activeLevelStyle = activeLevelStyle.copy(lnSpcPct = pct)
              }
            }
            "buNone" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) {
              activeLevelStyle = activeLevelStyle.copy(buNone = true, buChar = null, buAutoNum = null)
            }
            "buFont" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) {
              attr("typeface")?.takeIf { it.isNotBlank() }?.let { tf ->
                activeLevelStyle = activeLevelStyle.copy(buFont = tf)
              }
            }
            "buChar" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) {
              activeLevelStyle = activeLevelStyle.copy(buNone = false, buChar = attr("char") ?: "•", buAutoNum = null)
            }
            "buAutoNum" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) {
              activeLevelStyle = activeLevelStyle.copy(buNone = false, buChar = null, buAutoNum = true)
            }
            "buClr" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) buClrDepth = depth
            "defRPr" -> if (pPrDepth >= 0 || activeStyleTargetLevel >= -1) {
              defRPrDepth = depth
              activeLevelStyle = activeLevelStyle.copy(
                fontSizePt = attr("sz")?.toFloatOrNull()?.div(100f) ?: activeLevelStyle.fontSizePt,
                bold = attr("b")?.let { it == "1" || it == "true" } ?: activeLevelStyle.bold,
                italic = attr("i")?.let { it == "1" || it == "true" } ?: activeLevelStyle.italic
              )
            }
            "endParaRPr" -> if (pDepth >= 0) {
              attr("sz")?.toFloatOrNull()?.div(100f)?.let { endParaSizePt = it }
            }
            "r" -> if (pDepth >= 0) {
              inR = true; runText = StringBuilder(); runBold = null; runItalic = null; runSizePt = null; runColorArgb = null; runBaselinePct = 0f; runFontTypeface = null
            }
            "fld" -> if (pDepth >= 0) {
              inFld = true; runText = StringBuilder(); runBold = null; runItalic = null; runSizePt = null; runColorArgb = null; runBaselinePct = 0f; runFontTypeface = null
            }
            "sym" -> if (pDepth >= 0 && !inR && !inFld) {
              val symFont = attr("font") ?: attr("typeface")
              val charAttr = attr("char").orEmpty()
              val codePoint = charAttr.toIntOrNull(16) ?: charAttr.firstOrNull()?.code
              if (codePoint != null) {
                val decoded = decodeSymbolText(codePoint.toChar().toString(), symFont ?: "Symbol")
                if (decoded.isNotEmpty()) pRuns += RawRun(decoded, runBold, runItalic, endParaSizePt, runColorArgb, 0f)
              }
            }
            "rPr" -> if (inR || inFld) {
              rPrDepth = depth
              runSizePt = attr("sz")?.toFloatOrNull()?.div(100f) ?: runSizePt
              runBold = attr("b")?.let { it == "1" || it == "true" } ?: runBold
              runItalic = attr("i")?.let { it == "1" || it == "true" } ?: runItalic
              attr("baseline")?.toFloatOrNull()?.div(1000f)?.let { runBaselinePct = it }
            }
            "latin", "cs" -> if (rPrDepth >= 0) {
              attr("typeface")?.takeIf { it.isNotBlank() }?.let { if (runFontTypeface == null) runFontTypeface = it }
            }
            "t" -> if (inR || inFld) inT = true
            "br" -> if (pDepth >= 0) {
              if (inR || inFld) runText.append('\n')
              else pRuns += RawRun("\n", runBold, runItalic, runSizePt, runColorArgb)
            }
            "tab" -> if (inR || inFld) runText.append('\t')
          }
        }
        XmlToken.TEXT -> {
          if (inT && text != null) runText.append(text)
        }
        XmlToken.END_TAG -> {
          when (localName) {
            "extLst" -> if (depth == extLstDepth) extLstDepth = -1
            "srgbClr", "schemeClr", "sysClr", "prstClr" -> if (activeColorSpec != null) finishColorSpec()
            "solidFill" -> if (depth == solidFillDepth) solidFillDepth = -1
            "pattFill" -> if (depth == pattFillDepth) {
              if (!spNoFill && spFillArgb == null) {
                blendPatternColor(pattFgArgb, pattBgArgb, pattPrst)?.let { spFillArgb = it }
              }
              pattFillDepth = -1; pattClrTarget = ""; pattFgArgb = null; pattBgArgb = null; pattPrst = ""
            }
            "fgClr", "bgClr" -> if (pattFillDepth >= 0) pattClrTarget = ""
            "style" -> if (depth == shapeStyleDepth) shapeStyleDepth = -1
            "gradFill" -> if (depth == gradFillDepth) gradFillDepth = -1
            "ln" -> if (depth == lnDepth) lnDepth = -1
            "effectLst" -> if (depth == effectLstDepth) effectLstDepth = -1
            "moveTo" -> if (curPathDepth >= 0 && pathPts.isNotEmpty()) {
              curPathOps += DocumentText.SlidePathOp.MoveTo(pathPts[0].first, pathPts[0].second)
              pathCmd = ""
            }
            "lnTo" -> if (curPathDepth >= 0 && pathPts.isNotEmpty()) {
              curPathOps += DocumentText.SlidePathOp.LineTo(pathPts[0].first, pathPts[0].second)
              pathCmd = ""
            }
            "quadBezTo" -> if (curPathDepth >= 0 && pathPts.size >= 2) {
              curPathOps += DocumentText.SlidePathOp.QuadTo(pathPts[0].first, pathPts[0].second, pathPts[1].first, pathPts[1].second)
              pathCmd = ""
            }
            "cubicBezTo" -> if (curPathDepth >= 0 && pathPts.size >= 3) {
              curPathOps += DocumentText.SlidePathOp.CubicTo(
                pathPts[0].first, pathPts[0].second,
                pathPts[1].first, pathPts[1].second,
                pathPts[2].first, pathPts[2].second
              )
              pathCmd = ""
            }
            "path" -> if (depth == curPathDepth) {
              if (curPathOps.isNotEmpty()) {
                customPaths += DocumentText.CustomShapePath(
                  width = curPathW,
                  height = curPathH,
                  ops = curPathOps.toList(),
                  stroke = curPathStroke,
                  fill = curPathFill
                )
              }
              curPathDepth = -1
            }
            "custGeom" -> if (depth == custGeomDepth) custGeomDepth = -1
            "buClr" -> if (depth == buClrDepth) buClrDepth = -1
            "lnSpc" -> if (depth == lnSpcDepth) lnSpcDepth = -1
            "defRPr" -> if (depth == defRPrDepth) defRPrDepth = -1
            "rPr" -> if (depth == rPrDepth) rPrDepth = -1
            "t" -> inT = false
            "r" -> if (inR) {
              inR = false; inT = false
              val txt = decodeSymbolText(runText.toString(), runFontTypeface)
              if (txt.isNotEmpty()) pRuns += RawRun(txt, runBold, runItalic, runSizePt, runColorArgb, runBaselinePct)
            }
            "fld" -> if (inFld) {
              inFld = false; inT = false
              val txt = decodeSymbolText(runText.toString(), runFontTypeface)
              if (txt.isNotEmpty()) pRuns += RawRun(txt, runBold, runItalic, runSizePt, runColorArgb, runBaselinePct)
            }
            "pPr" -> if (depth == pPrDepth) {
              pPrDepth = -1
              activeStyleTargetLevel = -99
            }
            "p" -> if (depth == pDepth) {
              pDepth = -1
              if (pRuns.isNotEmpty()) {
                spParagraphs += RawParagraph(pLevel, activeLevelStyle, pRuns)
              } else if (spParagraphs.isNotEmpty() && spDepth >= 0 && tcDepth < 0) {
                spParagraphs += RawParagraph(
                  level = pLevel,
                  pPr = activeLevelStyle.copy(fontSizePt = endParaSizePt ?: activeLevelStyle.fontSizePt),
                  runs = emptyList(),
                  isSpacer = true
                )
              }
            }
            "defPPr", "lvl1pPr", "lvl2pPr", "lvl3pPr", "lvl4pPr", "lvl5pPr", "lvl6pPr", "lvl7pPr", "lvl8pPr", "lvl9pPr" -> {
              if (activeStyleTargetLevel == -1) currentDefPPr = activeLevelStyle
              else if (activeStyleTargetLevel in 0..8) currentStyleLevels[activeStyleTargetLevel] = activeLevelStyle
              activeStyleTargetLevel = -99
            }
            "lstStyle" -> if (depth == lstStyleDepth) {
              spLstStyle = TextStyleList(currentDefPPr, currentStyleLevels.toMap())
              lstStyleDepth = -1
            }
            "titleStyle", "bodyStyle", "otherStyle" -> if (depth == styleBucketDepth) {
              val built = TextStyleList(currentDefPPr, currentStyleLevels.toMap())
              when (styleBucket) {
                "titleStyle" -> titleStyle = built
                "bodyStyle" -> bodyStyle = built
                "otherStyle" -> otherStyle = built
              }
              styleBucket = ""
              styleBucketDepth = -1
            }
            "txStyles" -> if (depth == txStylesDepth) txStylesDepth = -1
            "bg" -> if (depth == bgDepth) bgDepth = -1
            "spPr" -> if (depth == spPrDepth) spPrDepth = -1
            "txBody" -> if (depth == txBodyDepth) txBodyDepth = -1
            "sp" -> if (depth == spDepth) {
              val xformed = if (boxX != null && boxY != null && boxCx != null && boxCy != null) {
                applyTransformToBox(BoxBounds(boxX!!, boxY!!, boxCx!!, boxCy!!), rotDeg, flipH, flipV)
              } else null
              val shape = RawShape(
                phType = phType, phIdx = phIdx, bounds = xformed?.bounds,
                inGroup = grpSpDepthStack.isNotEmpty(),
                rotDeg = xformed?.rotDeg ?: rotDeg, flipH = xformed?.flipH ?: flipH, flipV = xformed?.flipV ?: flipV,
                prstGeom = prstGeom, adj1 = adj1, adj2 = adj2, adj3 = adj3, adj4 = adj4, customPaths = customPaths.toList(),
                fillArgb = if (spNoFill) null else spFillArgb,
                gradientStops = if (spNoFill) emptyList() else gradStops.sortedBy { it.posFrac },
                gradientRadial = gradRadial,
                gradientAngleDeg = gradAngleDeg,
                strokeArgb = if (lnNoFill) null else lnStrokeArgb,
                strokeWidthPt = lnWidthPt, dashed = lnDashed,
                headArrow = lnHeadArrow, tailArrow = lnTailArrow,
                verticalAlign = spVerticalAlign, lstStyle = spLstStyle,
                paragraphs = spParagraphs.toList()
              )
              shapes += shape
              drawItems += RawDrawItem.Shape(shape)
              spDepth = -1
            }
            "pic" -> if (depth == picDepth) {
              val xformed = if (boxX != null && boxY != null && boxCx != null && boxCy != null) {
                applyTransformToBox(BoxBounds(boxX!!, boxY!!, boxCx!!, boxCy!!), rotDeg, flipH, flipV)
              } else null
              if (picEmbedId.isNotBlank()) {
                val pic = RawPicture(
                  bounds = xformed?.bounds, embedId = picEmbedId,
                  rotDeg = xformed?.rotDeg ?: rotDeg, flipH = xformed?.flipH ?: flipH, flipV = xformed?.flipV ?: flipV,
                  strokeArgb = if (lnNoFill) null else lnStrokeArgb,
                  strokeWidthPt = lnWidthPt
                )
                pictures += pic
                drawItems += RawDrawItem.Picture(pic)
              }
              picDepth = -1
            }
            "cxnSp" -> if (depth == cxnDepth) {
              val xformed = if (boxX != null && boxY != null && boxCx != null && boxCy != null) {
                applyTransformToBox(BoxBounds(boxX!!, boxY!!, boxCx!!, boxCy!!), rotDeg, flipH, flipV)
              } else null
              val cxn = RawConnector(
                bounds = xformed?.bounds, shapeType = prstGeom, adj1 = adj1 ?: 0.5f,
                rotDeg = xformed?.rotDeg ?: rotDeg, flipH = xformed?.flipH ?: flipH, flipV = xformed?.flipV ?: flipV,
                strokeArgb = if (lnNoFill) null else lnStrokeArgb,
                strokeWidthPt = lnWidthPt, dashed = lnDashed,
                headArrow = lnHeadArrow, tailArrow = lnTailArrow
              )
              connectors += cxn
              drawItems += RawDrawItem.Connector(cxn)
              cxnDepth = -1
            }
            "grpSpPr" -> if (depth == grpPrDepth) {
              grpTransforms.addLast(
                GroupTransform(grpOffX, grpOffY, grpExtCx, grpExtCy, grpChOffX, grpChOffY, grpChExtCx, grpChExtCy, grpRotDeg, grpFlipH, grpFlipV)
              )
              grpPrDepth = -1
            }
            "grpSp" -> if (grpSpDepthStack.lastOrNull() == depth) {
              grpSpDepthStack.removeLast()
              if (grpTransforms.isNotEmpty()) grpTransforms.removeLast()
              if (grpFillStack.isNotEmpty()) grpFillStack.removeLast()
            }
            "tcPr" -> if (depth == tcPrDepth) tcPrDepth = -1
            "tc" -> if (depth == tcDepth) {
              curRowCells += RawTblCell(curColIdx, curGridSpan, curVMerge, curTcFillArgb, spParagraphs.toList())
              curColIdx += curGridSpan
              spParagraphs.clear()
              tcDepth = -1
            }
            "tr" -> if (depth == trDepth) {
              tblRows += curRowH to curRowCells.toMutableList()
              trDepth = -1
            }
            "tbl" -> if (depth == tblDepth) {
              if (tblRows.isNotEmpty() && gfCx > 0 && gfCy > 0) {
                val cols = if (tblGridCols.isNotEmpty()) tblGridCols else {
                  val nCols = tblRows.maxOf { r -> r.second.sumOf { it.span } }.coerceAtLeast(1)
                  MutableList(nCols) { gfCx / nCols }
                }
                val sumColW = cols.sum().coerceAtLeast(1L).toDouble()
                val sumRowH = tblRows.sumOf { it.first }.coerceAtLeast(1L).toDouble()
                val sx = gfCx.toDouble() / sumColW
                val sy = gfCy.toDouble() / sumRowH
                var accY = 0.0
                tblRows.forEach { (rH, rCells) ->
                  val cellH = (rH * sy).roundToInt().toLong().coerceAtLeast(1L)
                  val cellY = gfY + accY.roundToInt().toLong()
                  rCells.forEach { c ->
                    if (!c.vMerge) {
                      val startCol = c.col.coerceIn(0, cols.lastIndex)
                      val endCol = (c.col + c.span).coerceIn(startCol + 1, cols.size)
                      val colOff = cols.take(startCol).sum()
                      val colW = cols.subList(startCol, endCol).sum()
                      val cellX = gfX + (colOff * sx).roundToInt().toLong()
                      val cellW = (colW * sx).roundToInt().toLong().coerceAtLeast(1L)
                      val xformed = applyTransformToBox(BoxBounds(cellX, cellY, cellW, cellH), 0f, false, false)
                      val shape = RawShape(
                        phType = null, phIdx = null, bounds = xformed?.bounds,
                        rotDeg = xformed?.rotDeg ?: 0f,
                        flipH = xformed?.flipH ?: false,
                        flipV = xformed?.flipV ?: false,
                        prstGeom = "rect",
                        fillArgb = c.fillArgb,
                        strokeArgb = 0xFF64748B.toInt(),
                        strokeWidthPt = 0.75f,
                        verticalAlign = "ctr",
                        lstStyle = TextStyleList(),
                        paragraphs = c.paragraphs
                      )
                      shapes += shape
                      drawItems += RawDrawItem.Shape(shape)
                    }
                  }
                  accY += rH * sy
                }
              }
              tblDepth = -1
            }
            "graphicFrame" -> if (depth == gfDepth) gfDepth = -1
          }
          depth--
        }
      }
    }

    return ParsedPart(
      showMasterSp = showMasterSp,
      bgArgb = bgArgb,
      bgImageEmbed = bgImageEmbed,
      titleStyle = titleStyle,
      bodyStyle = bodyStyle,
      otherStyle = otherStyle,
      shapes = shapes,
      pictures = pictures,
      connectors = connectors,
      drawItems = drawItems
    )
  }
}
