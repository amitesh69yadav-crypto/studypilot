package com.example.data.docs

import java.awt.geom.Point2D
import org.apache.pdfbox.Loader
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.graphics.image.PDImage
import org.apache.pdfbox.text.PDFTextStripper

actual fun pdfPages(bytes: ByteArray): List<String> =
  Loader.loadPDF(bytes).use { doc ->
    val stripper = PDFTextStripper()
    (1..doc.numberOfPages).map { page ->
      stripper.startPage = page
      stripper.endPage = page
      stripper.getText(doc)
    }
  }

internal actual fun pdfFirstPages(bytes: ByteArray, maxPages: Int): List<String> = runCatching {
  Loader.loadPDF(bytes).use { doc ->
    val limit = minOf(maxPages.coerceAtLeast(1), doc.numberOfPages)
    val stripper = PDFTextStripper()
    (1..limit).map { page ->
      stripper.startPage = page
      stripper.endPage = page
      stripper.getText(doc)
    }
  }
}.getOrDefault(emptyList())

private fun pageContainsDiagramImage(page: PDPage): Boolean {
  val box = page.cropBox ?: page.mediaBox
  val pageArea = (box.width * box.height).coerceAtLeast(1f)
  var foundDiagram = false
  val engine = object : PDFGraphicsStreamEngine(page) {
    override fun drawImage(pdImage: PDImage) {
      if (foundDiagram) return
      val pixels = pdImage.width.toLong() * pdImage.height.toLong()
      val longest = maxOf(pdImage.width, pdImage.height)
      val ctm = graphicsState.currentTransformationMatrix
      val drawnArea = kotlin.math.abs(ctm.scalingFactorX * ctm.scalingFactorY)
      val coverage = drawnArea / pageArea
      if (pixels >= 160_000L && longest >= 450 && coverage >= 0.075f) {
        foundDiagram = true
      }
    }
    override fun appendRectangle(p0: Point2D, p1: Point2D, p2: Point2D, p3: Point2D) {}
    override fun clip(windingRule: Int) {}
    override fun moveTo(x: Float, y: Float) {}
    override fun lineTo(x: Float, y: Float) {}
    override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {}
    override fun getCurrentPoint(): Point2D = Point2D.Float()
    override fun closePath() {}
    override fun endPath() {}
    override fun strokePath() {}
    override fun fillPath(windingRule: Int) {}
    override fun fillAndStrokePath(windingRule: Int) {}
    override fun shadingFill(shadingName: COSName) {}
  }
  runCatching { engine.processPage(page) }
  return foundDiagram
}

/**
 * Extracts text and diagram-flagged 1-based page numbers in a single PDFBox parse pass.
 */
internal actual fun pdfExtractPagesAndDiagrams(bytes: ByteArray): PdfExtractResult = runCatching {
  val pages = ArrayList<String>()
  val flagged = LinkedHashSet<Int>()
  Loader.loadPDF(bytes).use { doc ->
    val stripper = PDFTextStripper()
    val count = doc.numberOfPages
    pages.ensureCapacity(count)
    for (p in 1..count) {
      stripper.startPage = p
      stripper.endPage = p
      pages += stripper.getText(doc)
      if (pageContainsDiagramImage(doc.getPage(p - 1))) flagged += p
    }
  }
  PdfExtractResult(pages, flagged)
}.getOrDefault(PdfExtractResult(emptyList(), emptySet()))

internal actual fun pdfPageHasDiagramImage(bytes: ByteArray, pageNumber: Int): Boolean = runCatching {
  if (pageNumber <= 0) return@runCatching false
  Loader.loadPDF(bytes).use { doc ->
    if (pageNumber > doc.numberOfPages) false else pageContainsDiagramImage(doc.getPage(pageNumber - 1))
  }
}.getOrDefault(false)

/**
 * Identifies 1-based PDF pages that embed a significant raster diagram/figure (large pixel
 * dimensions and drawn coverage >= 7.5% of the page) so local OCR can capture embedded diagram labels.
 */
internal actual fun pdfDiagramPages(bytes: ByteArray): Set<Int> = runCatching {
  val flagged = LinkedHashSet<Int>()
  Loader.loadPDF(bytes).use { doc ->
    for (p in 1..doc.numberOfPages) {
      if (pageContainsDiagramImage(doc.getPage(p - 1))) flagged += p
    }
  }
  flagged
}.getOrDefault(emptySet())
