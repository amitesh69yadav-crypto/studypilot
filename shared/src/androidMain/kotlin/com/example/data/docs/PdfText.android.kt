package com.example.data.docs

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper

/** PDFBox on Android needs its resources set up once; the app does this at start. */
object PdfSupport {
  @Volatile private var ready = false
  fun init(context: Context) {
    if (!ready) {
      PDFBoxResourceLoader.init(context.applicationContext)
      ready = true
    }
  }
}

actual fun pdfPages(bytes: ByteArray): List<String> =
  PDDocument.load(bytes).use { doc ->
    val stripper = PDFTextStripper()
    (1..doc.numberOfPages).map { page ->
      stripper.startPage = page
      stripper.endPage = page
      stripper.getText(doc)
    }
  }

internal actual fun pdfFirstPages(bytes: ByteArray, maxPages: Int): List<String> = runCatching {
  PDDocument.load(bytes).use { doc ->
    val limit = minOf(maxPages.coerceAtLeast(1), doc.numberOfPages)
    val stripper = PDFTextStripper()
    (1..limit).map { page ->
      stripper.startPage = page
      stripper.endPage = page
      stripper.getText(doc)
    }
  }
}.getOrDefault(emptyList())

/** Recursively checks if [resources] references a large raster diagram image (>= 160k px, >= 450 px edge). */
private fun hasLargeDiagramImage(resources: PDResources?, depth: Int = 0): Boolean {
  if (resources == null || depth > 4) return false
  for (name in resources.xObjectNames) {
    val xobj = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
    when (xobj) {
      is PDImageXObject -> {
        val pixels = xobj.width.toLong() * xobj.height.toLong()
        if (pixels >= 160_000L && maxOf(xobj.width, xobj.height) >= 450) return true
      }
      is PDFormXObject -> if (hasLargeDiagramImage(xobj.resources, depth + 1)) return true
    }
  }
  return false
}

internal actual fun pdfExtractPagesAndDiagrams(bytes: ByteArray): PdfExtractResult = runCatching {
  val pages = ArrayList<String>()
  val flagged = LinkedHashSet<Int>()
  PDDocument.load(bytes).use { doc ->
    val stripper = PDFTextStripper()
    val count = doc.numberOfPages
    pages.ensureCapacity(count)
    for (p in 1..count) {
      stripper.startPage = p
      stripper.endPage = p
      pages += stripper.getText(doc)
      if (hasLargeDiagramImage(doc.getPage(p - 1).resources)) flagged += p
    }
  }
  PdfExtractResult(pages, flagged)
}.getOrDefault(PdfExtractResult(emptyList(), emptySet()))

internal actual fun pdfPageHasDiagramImage(bytes: ByteArray, pageNumber: Int): Boolean = runCatching {
  if (pageNumber <= 0) return@runCatching false
  PDDocument.load(bytes).use { doc ->
    if (pageNumber > doc.numberOfPages) false else hasLargeDiagramImage(doc.getPage(pageNumber - 1).resources)
  }
}.getOrDefault(false)

internal actual fun pdfDiagramPages(bytes: ByteArray): Set<Int> = runCatching {
  val flagged = LinkedHashSet<Int>()
  PDDocument.load(bytes).use { doc ->
    for (p in 1..doc.numberOfPages) {
      if (hasLargeDiagramImage(doc.getPage(p - 1).resources)) flagged += p
    }
  }
  flagged
}.getOrDefault(emptySet())
