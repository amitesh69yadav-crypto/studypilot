package com.example.data.docs

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

private val xmlFactory: ThreadLocal<XmlPullParserFactory> = ThreadLocal.withInitial {
  XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
}

internal actual fun streamXml(bytes: ByteArray, visitor: XmlVisitor) {
  val parser = xmlFactory.get().newPullParser()
  parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
  var event = parser.eventType
  while (event != XmlPullParser.END_DOCUMENT) {
    when (event) {
      XmlPullParser.START_TAG -> {
        val localName = parser.name.substringAfter(':')
        visitor.onToken(XmlToken.START_TAG, localName, null) { attrName ->
          var found: String? = null
          for (i in 0 until parser.attributeCount) {
            val rawName = parser.getAttributeName(i)
            if (rawName == attrName || rawName.substringAfter(':') == attrName) {
              found = parser.getAttributeValue(i)
              break
            }
          }
          found
        }
      }
      XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
        visitor.onToken(XmlToken.TEXT, "", parser.text) { null }
      }
      XmlPullParser.END_TAG -> {
        val localName = parser.name.substringAfter(':')
        visitor.onToken(XmlToken.END_TAG, localName, null) { null }
      }
    }
    event = parser.next()
  }
}

actual suspend fun ocrImage(bytes: ByteArray): String = withContext(Dispatchers.Default) {
  val raw = decodeScaledBitmap(bytes, maxDim = 2600) ?: return@withContext ""
  val enhanced = enhanceBitmapForOcr(raw)
  if (enhanced !== raw) raw.recycle()
  try {
    recognizeBitmap(enhanced)
  } finally {
    enhanced.recycle()
  }
}

actual suspend fun ocrScannedPdfPages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, String> =
  withContext(Dispatchers.IO) {
    if (pageIndices.isEmpty()) return@withContext emptyMap()
    val tmp = File.createTempFile("sp_pdf_ocr_", ".pdf")
    try {
      FileOutputStream(tmp).use { it.write(bytes) }
      val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
      val out = LinkedHashMap<Int, String>()
      pfd.use {
        PdfRenderer(it).use { renderer ->
          val total = renderer.pageCount
          for (pageNum in pageIndices) {
            val idx0 = pageNum - 1
            if (idx0 !in 0 until total) continue
            val raw = renderer.openPage(idx0).use { page ->
              val scale = minOf(3.0f, 2800f / max(page.width, page.height).coerceAtLeast(1))
              val w = (page.width * scale).roundToInt().coerceAtLeast(1)
              val h = (page.height * scale).roundToInt().coerceAtLeast(1)
              Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
              }
            }
            val enhanced = enhanceBitmapForOcr(raw)
            if (enhanced !== raw) raw.recycle()
            try {
              val recognized = recognizeBitmap(enhanced).trim()
              if (recognized.isNotBlank()) out[pageNum] = recognized
            } finally {
              enhanced.recycle()
            }
          }
        }
      }
      out
    } finally {
      tmp.delete()
    }
  }

internal actual suspend fun renderPdfPagesAsImages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, ByteArray> =
  withContext(Dispatchers.IO) {
    if (pageIndices.isEmpty() || bytes.isEmpty()) return@withContext emptyMap()
    val tmp = File.createTempFile("sp_pdf_vis_", ".pdf")
    try {
      FileOutputStream(tmp).use { it.write(bytes) }
      val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
      val out = LinkedHashMap<Int, ByteArray>()
      pfd.use {
        PdfRenderer(it).use { renderer ->
          val total = renderer.pageCount
          for (pageNum in pageIndices) {
            val idx0 = pageNum - 1
            if (idx0 !in 0 until total) continue
            val bitmap = renderer.openPage(idx0).use { page ->
              val scale = minOf(2.5f, 2200f / max(page.width, page.height).coerceAtLeast(1))
              val w = (page.width * scale).roundToInt().coerceAtLeast(1)
              val h = (page.height * scale).roundToInt().coerceAtLeast(1)
              Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
              }
            }
            try {
              val baos = ByteArrayOutputStream()
              bitmap.compress(Bitmap.CompressFormat.PNG, 95, baos)
              out[pageNum] = baos.toByteArray()
            } finally {
              bitmap.recycle()
            }
          }
        }
      }
      out
    } finally {
      tmp.delete()
    }
  }

private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
  var sample = 1
  val longest = max(bounds.outWidth, bounds.outHeight)
  while (longest / sample > maxDim) sample *= 2
  val opts = BitmapFactory.Options().apply { inSampleSize = sample }
  return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

/** High-contrast grayscale enhancement for faint, shadowed, or blurry scans before ML Kit OCR. */
private fun enhanceBitmapForOcr(src: Bitmap): Bitmap {
  val longest = max(src.width, src.height).coerceAtLeast(1)
  val scale = if (longest < 1100) 2f else 1f
  val w = (src.width * scale).roundToInt().coerceAtLeast(1)
  val h = (src.height * scale).roundToInt().coerceAtLeast(1)
  val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(out)
  canvas.drawColor(Color.WHITE)
  val contrast = 1.45f
  val translate = (-0.5f * contrast + 0.5f) * 255f
  val matrix = ColorMatrix().apply {
    setSaturation(0f)
    postConcat(
      ColorMatrix(
        floatArrayOf(
          contrast, 0f, 0f, 0f, translate,
          0f, contrast, 0f, 0f, translate,
          0f, 0f, contrast, 0f, translate,
          0f, 0f, 0f, 1f, 0f
        )
      )
    )
  }
  val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) }
  canvas.drawBitmap(src, null, android.graphics.Rect(0, 0, w, h), paint)
  return out
}

private suspend fun recognizeBitmap(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
  val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  val image = InputImage.fromBitmap(bitmap, 0)
  recognizer.process(image)
    .addOnSuccessListener { result ->
      recognizer.close()
      if (cont.isActive) cont.resume(result.text ?: "")
    }
    .addOnFailureListener {
      recognizer.close()
      if (cont.isActive) cont.resume("")
    }
}

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? = runCatching {
  if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()
