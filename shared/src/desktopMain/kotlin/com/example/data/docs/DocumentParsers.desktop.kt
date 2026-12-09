package com.example.data.docs

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer

private val staxFactory: ThreadLocal<XMLInputFactory> = ThreadLocal.withInitial {
  XMLInputFactory.newInstance().apply {
    setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false)
    runCatching { setProperty(XMLInputFactory.SUPPORT_DTD, false) }
    runCatching { setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false) }
  }
}

internal actual fun streamXml(bytes: ByteArray, visitor: XmlVisitor) {
  val reader = staxFactory.get().createXMLStreamReader(ByteArrayInputStream(bytes), "UTF-8")
  try {
    while (reader.hasNext()) {
      when (reader.next()) {
        XMLStreamConstants.START_ELEMENT -> {
          val localName = reader.localName.substringAfter(':')
          visitor.onToken(XmlToken.START_TAG, localName, null) { attrName ->
            var found: String? = null
            for (i in 0 until reader.attributeCount) {
              val rawName = reader.getAttributeLocalName(i)
              if (rawName == attrName || rawName.substringAfter(':') == attrName) {
                found = reader.getAttributeValue(i)
                break
              }
            }
            found
          }
        }
        XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
          visitor.onToken(XmlToken.TEXT, "", reader.text) { null }
        }
        XMLStreamConstants.END_ELEMENT -> {
          visitor.onToken(XmlToken.END_TAG, reader.localName.substringAfter(':'), null) { null }
        }
      }
    }
  } finally {
    reader.close()
  }
}

actual suspend fun ocrImage(bytes: ByteArray): String = withContext(Dispatchers.IO) {
  if (!isWindows() || bytes.isEmpty()) return@withContext ""
  val tmpDir = Files.createTempDirectory("sp_img_ocr_").toFile()
  try {
    val file = File(tmpDir, "image.png")
    val decoded = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
    if (decoded != null) {
      ImageIO.write(preprocessForOcr(decoded), "png", file)
    } else {
      file.writeBytes(bytes)
    }
    runWindowsBatchOcr(tmpDir, listOf(file)).firstOrNull().orEmpty()
  } finally {
    tmpDir.deleteRecursively()
  }
}

actual suspend fun ocrScannedPdfPages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, String> =
  withContext(Dispatchers.IO) {
    if (!isWindows() || pageIndices.isEmpty()) return@withContext emptyMap()
    val tmpDir = Files.createTempDirectory("sp_pdf_ocr_").toFile()
    try {
      val renderedFiles = mutableListOf<Pair<Int, File>>()
      runCatching {
        Loader.loadPDF(bytes).use { doc ->
          val renderer = PDFRenderer(doc)
          val total = doc.numberOfPages
          for (pageNum in pageIndices) {
            val idx0 = pageNum - 1
            if (idx0 !in 0 until total) continue
            val img: BufferedImage = renderer.renderImageWithDPI(idx0, 240f)
            val pngFile = File(tmpDir, "page_$pageNum.png")
            ImageIO.write(preprocessForOcr(img), "png", pngFile)
            renderedFiles += pageNum to pngFile
          }
        }
      }
      if (renderedFiles.isEmpty()) return@withContext emptyMap()
      val recognized = runWindowsBatchOcr(tmpDir, renderedFiles.map { it.second })
      val out = LinkedHashMap<Int, String>()
      renderedFiles.forEachIndexed { i, (pageNum, _) ->
        val txt = recognized.getOrNull(i)?.trim().orEmpty()
        if (txt.isNotBlank()) out[pageNum] = txt
      }
      out
    } finally {
      tmpDir.deleteRecursively()
    }
  }

internal actual suspend fun renderPdfPagesAsImages(bytes: ByteArray, pageIndices: List<Int>): Map<Int, ByteArray> =
  withContext(Dispatchers.IO) {
    if (pageIndices.isEmpty() || bytes.isEmpty()) return@withContext emptyMap()
    val out = LinkedHashMap<Int, ByteArray>()
    runCatching {
      Loader.loadPDF(bytes).use { doc ->
        val renderer = PDFRenderer(doc)
        val total = doc.numberOfPages
        for (pageNum in pageIndices) {
          val idx0 = pageNum - 1
          if (idx0 !in 0 until total) continue
          val raw: BufferedImage = renderer.renderImageWithDPI(idx0, 160f)
          val img = downscaleIfNeeded(raw, maxDim = 1400)
          val baos = ByteArrayOutputStream()
          ImageIO.write(img, "png", baos)
          out[pageNum] = baos.toByteArray()
        }
      }
    }
    out
  }

/**
 * Tier 1 OCR enhancement: upscale tiny scans, normalize shadows/low contrast via percentile
 * grayscale stretch, and apply a gentle unsharp-mask convolution before local OCR.
 */
internal fun preprocessForOcr(src: BufferedImage): BufferedImage {
  val longest = max(src.width, src.height).coerceAtLeast(1)
  val scale = when {
    longest < 1100 -> 2.0
    longest > 2400 -> 2400.0 / longest
    else -> 1.0
  }
  val w = (src.width * scale).roundToInt().coerceAtLeast(1)
  val h = (src.height * scale).roundToInt().coerceAtLeast(1)

  val gray = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
  val g: Graphics2D = gray.createGraphics()
  g.color = java.awt.Color.WHITE
  g.fillRect(0, 0, w, h)
  g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
  g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
  g.drawImage(src, 0, 0, w, h, null)
  g.dispose()

  val raster = gray.raster
  val pixels = ByteArray(w * h)
  raster.getDataElements(0, 0, w, h, pixels)

  val hist = IntArray(256)
  for (b in pixels) hist[b.toInt() and 0xFF]++
  val total = pixels.size
  // Use 0.2% / 99% tails so sparse dark ink on a mostly-white page never drags lowCut into paper white.
  val lowTarget = (total / 500).coerceAtLeast(1)
  var lowCut = 0
  var sum = 0
  while (lowCut < 255) {
    sum += hist[lowCut]
    if (sum >= lowTarget) break
    lowCut++
  }
  val highTarget = (total / 100).coerceAtLeast(1)
  var highCut = 255
  sum = 0
  while (highCut > lowCut) {
    sum += hist[highCut]
    if (sum >= highTarget) break
    highCut--
  }
  val span = highCut - lowCut
  if (lowCut <= 180 && span in 24..205) {
    for (i in pixels.indices) {
      val v = pixels[i].toInt() and 0xFF
      val mapped = (((v - lowCut) * 255) / span).coerceIn(0, 255)
      pixels[i] = mapped.toByte()
    }
    raster.setDataElements(0, 0, w, h, pixels)
  }

  val sharpKernel = Kernel(
    3, 3,
    floatArrayOf(
      0f, -0.35f, 0f,
      -0.35f, 2.4f, -0.35f,
      0f, -0.35f, 0f
    )
  )
  val op = ConvolveOp(sharpKernel, ConvolveOp.EDGE_NO_OP, null)
  return op.filter(gray, null)
}

private fun downscaleIfNeeded(src: BufferedImage, maxDim: Int): BufferedImage {
  val longest = max(src.width, src.height)
  if (longest <= maxDim) return src
  val scale = maxDim.toDouble() / longest
  val w = (src.width * scale).roundToInt().coerceAtLeast(1)
  val h = (src.height * scale).roundToInt().coerceAtLeast(1)
  val dst = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
  val g = dst.createGraphics()
  g.color = java.awt.Color.WHITE
  g.fillRect(0, 0, w, h)
  g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
  g.drawImage(src, 0, 0, w, h, null)
  g.dispose()
  return dst
}

private fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")

private fun runWindowsBatchOcr(workDir: File, files: List<File>): List<String> {
  if (files.isEmpty()) return emptyList()
  val scriptFile = File(workDir, "ocr.ps1")
  scriptFile.writeText(
    """
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    ${'$'}null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType=WindowsRuntime]
    ${'$'}null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Foundation, ContentType=WindowsRuntime]
    ${'$'}null = [Windows.Storage.StorageFile, Windows.Foundation, ContentType=WindowsRuntime]
    ${'$'}null = [Windows.Storage.FileAccessMode, Windows.Foundation, ContentType=WindowsRuntime]
    ${'$'}engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages()
    if (${'$'}null -eq ${'$'}engine) { exit 0 }
    ${'$'}asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { ${'$'}_.Name -eq 'AsTask' -and ${'$'}_.GetParameters().Count -eq 1 -and ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
    function Await(${'$'}WinRtTask, ${'$'}ResultType) {
      ${'$'}netTask = ${'$'}asTaskGeneric.MakeGenericMethod(${'$'}ResultType).Invoke(${'$'}null, @(${'$'}WinRtTask))
      ${'$'}netTask.Wait(-1) | Out-Null
      ${'$'}netTask.Result
    }
    foreach (${'$'}p in ${'$'}args) {
      Write-Output "===SP_OCR_START==="
      try {
        ${'$'}file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync(${'$'}p)) ([Windows.Storage.StorageFile])
        ${'$'}stream = Await (${'$'}file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
        ${'$'}decoder = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync(${'$'}stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
        ${'$'}bmp = Await (${'$'}decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
        ${'$'}res = Await (${'$'}engine.RecognizeAsync(${'$'}bmp)) ([Windows.Media.Ocr.OcrResult])
        if (${'$'}res.Lines.Count -gt 0) {
          foreach (${'$'}ocrLine in ${'$'}res.Lines) { Write-Output ${'$'}ocrLine.Text }
        } else {
          Write-Output ${'$'}res.Text
        }
        ${'$'}stream.Dispose()
      } catch {
      }
      Write-Output "===SP_OCR_END==="
    }
    """.trimIndent()
  )
  val allResults = mutableListOf<String>()
  for (chunk in files.chunked(8)) {
    val cmd = mutableListOf(
      "powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
      "-File", scriptFile.absolutePath
    )
    chunk.forEach { cmd += it.absolutePath }

    val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
    val finished = proc.waitFor(60, TimeUnit.SECONDS)
    if (!finished) {
      proc.destroyForcibly()
      repeat(chunk.size) { allResults += "" }
      continue
    }
    val output = proc.inputStream.bufferedReader().readText()
    val parsed = mutableListOf<String>()
    var current: StringBuilder? = null
    for (line in output.lines()) {
      when {
        line.trim() == "===SP_OCR_START===" -> current = StringBuilder()
        line.trim() == "===SP_OCR_END===" -> {
          parsed += current?.toString()?.trim().orEmpty()
          current = null
        }
        current != null -> {
          if (current.isNotEmpty()) current.append('\n')
          current.append(line)
        }
      }
    }
    repeat(chunk.size) { idx -> allResults += parsed.getOrElse(idx) { "" } }
  }
  return allResults
}

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? = runCatching {
  if (bytes.isEmpty()) null else org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()
