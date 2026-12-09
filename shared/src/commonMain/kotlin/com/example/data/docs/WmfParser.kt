package com.example.data.docs

import kotlin.math.abs

/**
 * Pure-Kotlin Windows Metafile (.wmf) vector decoder for embedded PPTX clip-art and schematics.
 * Converts GDI vector primitives (polygons, polylines, ellipses, rectangles, lines, fills, strokes)
 * into transparent-background [DocumentText.SlideElement.TextBox] elements positioned inside the
 * target picture frame so diagrams blend directly into light slide cards and scale crisply at any zoom.
 */
internal object WmfParser {

  private const val ALDUS_MAGIC = 0x9AC6CDD7L

  private sealed interface GdiObj {
    data class Pen(val style: Int, val widthX: Int, val colorArgb: Int) : GdiObj
    data class Brush(val style: Int, val colorArgb: Int) : GdiObj
    data object Dummy : GdiObj
  }

  private data class DcState(
    val winOrgX: Float = 0f,
    val winOrgY: Float = 0f,
    val winExtX: Float = 1000f,
    val winExtY: Float = 1000f,
    val curX: Float = 0f,
    val curY: Float = 0f,
    val pen: GdiObj.Pen = GdiObj.Pen(style = 0, widthX = 1, colorArgb = 0xFF000000.toInt()),
    val brush: GdiObj.Brush = GdiObj.Brush(style = 1, colorArgb = 0xFF000000.toInt())
  )

  fun parseToElements(
    bytes: ByteArray,
    picXFrac: Float,
    picYFrac: Float,
    picWFrac: Float,
    picHFrac: Float,
    picWidthPt: Float,
    picHeightPt: Float = picWidthPt,
    slideWidthPt: Float = 720f,
    slideHeightPt: Float = 540f,
    rotDeg: Float = 0f,
    flipH: Boolean = false,
    flipV: Boolean = false
  ): List<DocumentText.SlideElement.TextBox> {
    if (bytes.size < 24 || picWFrac <= 0f || picHFrac <= 0f) return emptyList()

    var off = 0
    var dc = DcState()
    if (u32(bytes, 0) == ALDUS_MAGIC && bytes.size >= 40) {
      val left = i16(bytes, 6).toFloat()
      val top = i16(bytes, 8).toFloat()
      val right = i16(bytes, 10).toFloat()
      val bottom = i16(bytes, 12).toFloat()
      val w = (right - left).takeIf { abs(it) >= 1f } ?: 1000f
      val h = (bottom - top).takeIf { abs(it) >= 1f } ?: 1000f
      dc = dc.copy(winOrgX = left, winOrgY = top, winExtX = w, winExtY = h)
      off = 22
    }
    if (off + 18 > bytes.size) return emptyList()
    val headerWords = u16(bytes, off + 2)
    off += (headerWords * 2).coerceAtLeast(18)

    val handles = ArrayList<GdiObj?>(32)
    fun allocHandle(obj: GdiObj) {
      val freeIdx = handles.indexOfFirst { it == null }
      if (freeIdx >= 0) handles[freeIdx] = obj else handles += obj
    }

    val dcStack = ArrayDeque<DcState>()
    val result = mutableListOf<DocumentText.SlideElement.TextBox>()

    fun normX(wx: Float): Float {
      val ext = dc.winExtX.takeIf { abs(it) >= 1e-3f } ?: 1f
      return (wx - dc.winOrgX) / ext
    }

    fun normY(wy: Float): Float {
      val ext = dc.winExtY.takeIf { abs(it) >= 1e-3f } ?: 1f
      return (wy - dc.winOrgY) / ext
    }

    fun activeFill(): Int? = if (dc.brush.style == 1) null else dc.brush.colorArgb
    fun activeStroke(): Pair<Int?, Float> {
      if (dc.pen.style == 5) return null to 0f
      val extAbs = abs(dc.winExtX).coerceAtLeast(1f)
      val pt = ((dc.pen.widthX.coerceAtLeast(1).toFloat() / extAbs) * picWidthPt).coerceIn(0.65f, 3.2f)
      return dc.pen.colorArgb to pt
    }

    fun normToSlide(nx: Float, ny: Float): Pair<Float, Float> {
      if (rotDeg == 0f && !flipH && !flipV) {
        return (picXFrac + nx * picWFrac) to (picYFrac + ny * picHFrac)
      }
      val fx = ((if (flipH) 1f - nx else nx) - 0.5f) * picWidthPt
      val fy = ((if (flipV) 1f - ny else ny) - 0.5f) * picHeightPt
      val rad = rotDeg * kotlin.math.PI / 180.0
      val c = kotlin.math.cos(rad).toFloat()
      val s = kotlin.math.sin(rad).toFloat()
      val rxPt = fx * c - fy * s
      val ryPt = fx * s + fy * c
      return (picXFrac + 0.5f * picWFrac + rxPt / slideWidthPt) to
        (picYFrac + 0.5f * picHFrac + ryPt / slideHeightPt)
    }

    fun emitPath(pointsNorm: List<Pair<Float, Float>>, closed: Boolean) {
      if (pointsNorm.size < 2) return
      var nMinX = Float.MAX_VALUE; var nMinY = Float.MAX_VALUE
      var nMaxX = -Float.MAX_VALUE; var nMaxY = -Float.MAX_VALUE
      pointsNorm.forEach { (nx, ny) ->
        nMinX = minOf(nMinX, nx); nMinY = minOf(nMinY, ny)
        nMaxX = maxOf(nMaxX, nx); nMaxY = maxOf(nMaxY, ny)
      }
      val fill = if (closed) activeFill() else null
      val (stroke, strokePt) = activeStroke()
      if (fill == null && stroke == null) return

      // Skip opaque white background-clearing plates covering nearly the whole picture frame.
      if (closed && (nMaxX - nMinX) >= 0.94f && (nMaxY - nMinY) >= 0.94f && fill == 0xFFFFFFFF.toInt() && stroke == null) return

      val slidePts = pointsNorm.map { (nx, ny) -> normToSlide(nx, ny) }
      var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
      slidePts.forEach { (sx, sy) ->
        minX = minOf(minX, sx); minY = minOf(minY, sy)
        maxX = maxOf(maxX, sx); maxY = maxOf(maxY, sy)
      }
      val sw = (maxX - minX).coerceAtLeast(0.0005f)
      val sh = (maxY - minY).coerceAtLeast(0.0005f)

      val scaleW = 1000f
      val scaleH = 1000f
      val ops = ArrayList<DocumentText.SlidePathOp>(slidePts.size + 1)
      slidePts.forEachIndexed { idx, (sx, sy) ->
        val lx = ((sx - minX) / sw) * scaleW
        val ly = ((sy - minY) / sh) * scaleH
        ops += if (idx == 0) DocumentText.SlidePathOp.MoveTo(lx, ly) else DocumentText.SlidePathOp.LineTo(lx, ly)
      }
      if (closed) ops += DocumentText.SlidePathOp.Close

      result += DocumentText.SlideElement.TextBox(
        xFrac = minX,
        yFrac = minY,
        wFrac = sw,
        hFrac = sh,
        fillArgb = fill,
        strokeArgb = stroke,
        strokeWidthPt = strokePt,
        shapeType = "rect",
        customPaths = listOf(DocumentText.CustomShapePath(scaleW, scaleH, ops))
      )
    }

    while (off + 6 <= bytes.size) {
      val rdSize = u32(bytes, off)
      if (rdSize < 3L) break
      val recBytes = (rdSize * 2L).toInt()
      if (off + recBytes > bytes.size) break
      val fn = u16(bytes, off + 4)
      if (fn == 0x0000) break
      val pOff = off + 6
      val pCount = (rdSize.toInt() - 3).coerceAtLeast(0)

      when (fn) {
        0x001E -> dcStack.addLast(dc) // SAVEDC
        0x0127 -> if (dcStack.isNotEmpty()) { // RESTOREDC
          val n = if (pCount >= 1) i16(bytes, pOff) else -1
          val pops = if (n < 0) (-n).coerceAtMost(dcStack.size) else 1
          repeat(pops) { if (dcStack.isNotEmpty()) dc = dcStack.removeLast() }
        }
        0x020B -> if (pCount >= 2) { // SETWINDOWORG (y, x)
          dc = dc.copy(winOrgY = i16(bytes, pOff).toFloat(), winOrgX = i16(bytes, pOff + 2).toFloat())
        }
        0x020C -> if (pCount >= 2) { // SETWINDOWEXT (y, x)
          dc = dc.copy(winExtY = i16(bytes, pOff).toFloat(), winExtX = i16(bytes, pOff + 2).toFloat())
        }
        0x02FA -> if (pCount >= 5) { // CREATEPENINDIRECT
          val style = u16(bytes, pOff)
          val widthX = abs(i16(bytes, pOff + 2))
          val color = colorRefArgb(bytes, pOff + 6)
          allocHandle(GdiObj.Pen(style, widthX, color))
        }
        0x02FC -> if (pCount >= 4) { // CREATEBRUSHINDIRECT
          val style = u16(bytes, pOff)
          val color = colorRefArgb(bytes, pOff + 2)
          allocHandle(GdiObj.Brush(style, color))
        }
        0x02FB, 0x00F7, 0x01F9, 0x0142, 0x06FF, 0x02F8 -> allocHandle(GdiObj.Dummy)
        0x01F0 -> if (pCount >= 1) { // DELETEOBJECT
          val idx = u16(bytes, pOff)
          if (idx in handles.indices) handles[idx] = null
        }
        0x012D -> if (pCount >= 1) { // SELECTOBJECT
          val idx = u16(bytes, pOff)
          if (idx >= 0x8000) {
            when (idx and 0xFF) {
              0 -> dc = dc.copy(brush = GdiObj.Brush(0, 0xFFFFFFFF.toInt()))
              4 -> dc = dc.copy(brush = GdiObj.Brush(0, 0xFF000000.toInt()))
              5 -> dc = dc.copy(brush = GdiObj.Brush(1, 0))
              6 -> dc = dc.copy(pen = GdiObj.Pen(0, 1, 0xFFFFFFFF.toInt()))
              7 -> dc = dc.copy(pen = GdiObj.Pen(0, 1, 0xFF000000.toInt()))
              8 -> dc = dc.copy(pen = GdiObj.Pen(5, 0, 0))
            }
          } else if (idx in handles.indices) {
            when (val obj = handles[idx]) {
              is GdiObj.Pen -> dc = dc.copy(pen = obj)
              is GdiObj.Brush -> dc = dc.copy(brush = obj)
              else -> Unit
            }
          }
        }
        0x0213 -> if (pCount >= 2) { // MOVETO (y, x)
          dc = dc.copy(curY = i16(bytes, pOff).toFloat(), curX = i16(bytes, pOff + 2).toFloat())
        }
        0x0214 -> if (pCount >= 2) { // LINETO (y, x)
          val ny = i16(bytes, pOff).toFloat()
          val nx = i16(bytes, pOff + 2).toFloat()
          emitPath(listOf(normX(dc.curX) to normY(dc.curY), normX(nx) to normY(ny)), closed = false)
          dc = dc.copy(curX = nx, curY = ny)
        }
        0x0324, 0x0325 -> if (pCount >= 1) { // POLYGON / POLYLINE
          val nPts = u16(bytes, pOff)
          if (pCount >= 1 + nPts * 2 && nPts >= 2) {
            val pts = ArrayList<Pair<Float, Float>>(nPts)
            for (k in 0 until nPts) {
              val px = i16(bytes, pOff + 2 + k * 4).toFloat()
              val py = i16(bytes, pOff + 4 + k * 4).toFloat()
              pts += normX(px) to normY(py)
            }
            emitPath(pts, closed = (fn == 0x0324))
          }
        }
        0x0538 -> if (pCount >= 2) { // POLYPOLYGON
          val nPolys = u16(bytes, pOff)
          if (pCount >= 1 + nPolys) {
            val counts = IntArray(nPolys) { idx -> u16(bytes, pOff + 2 + idx * 2) }
            var ptOff = pOff + 2 + nPolys * 2
            counts.forEach { nPts ->
              if (ptOff + nPts * 4 <= off + recBytes && nPts >= 2) {
                val pts = ArrayList<Pair<Float, Float>>(nPts)
                for (k in 0 until nPts) {
                  val px = i16(bytes, ptOff + k * 4).toFloat()
                  val py = i16(bytes, ptOff + 2 + k * 4).toFloat()
                  pts += normX(px) to normY(py)
                }
                emitPath(pts, closed = true)
              }
              ptOff += nPts * 4
            }
          }
        }
        0x0418, 0x041B, 0x061C -> if (pCount >= 4) { // ELLIPSE, RECTANGLE, ROUNDRECT
          val rectStart = if (fn == 0x061C && pCount >= 6) pOff + 4 else pOff
          val bottom = i16(bytes, rectStart).toFloat()
          val right = i16(bytes, rectStart + 2).toFloat()
          val top = i16(bytes, rectStart + 4).toFloat()
          val left = i16(bytes, rectStart + 6).toFloat()
          val nx0 = normX(left); val ny0 = normY(top)
          val nx1 = normX(right); val ny1 = normY(bottom)
          val nMinX = minOf(nx0, nx1); val nMaxX = maxOf(nx0, nx1)
          val nMinY = minOf(ny0, ny1); val nMaxY = maxOf(ny0, ny1)
          if (rotDeg != 0f && fn != 0x0418) {
            emitPath(listOf(nMinX to nMinY, nMaxX to nMinY, nMaxX to nMaxY, nMinX to nMaxY), closed = true)
          } else {
            val fill = activeFill()
            val (stroke, strokePt) = activeStroke()
            val nW = (nMaxX - nMinX).coerceAtLeast(0.002f)
            val nH = (nMaxY - nMinY).coerceAtLeast(0.002f)
            if ((fill != null || stroke != null) && !(nW >= 0.94f && nH >= 0.94f && fill == 0xFFFFFFFF.toInt() && stroke == null)) {
              val c0 = normToSlide(nMinX, nMinY)
              val c1 = normToSlide(nMaxX, nMinY)
              val c2 = normToSlide(nMaxX, nMaxY)
              val c3 = normToSlide(nMinX, nMaxY)
              val minSx = minOf(c0.first, c1.first, c2.first, c3.first)
              val maxSx = maxOf(c0.first, c1.first, c2.first, c3.first)
              val minSy = minOf(c0.second, c1.second, c2.second, c3.second)
              val maxSy = maxOf(c0.second, c1.second, c2.second, c3.second)
              result += DocumentText.SlideElement.TextBox(
                xFrac = minSx,
                yFrac = minSy,
                wFrac = (maxSx - minSx).coerceAtLeast(0.0005f),
                hFrac = (maxSy - minSy).coerceAtLeast(0.0005f),
                fillArgb = fill,
                strokeArgb = stroke,
                strokeWidthPt = strokePt,
                shapeType = when (fn) {
                  0x0418 -> "ellipse"
                  0x061C -> "roundRect"
                  else -> "rect"
                }
              )
            }
          }
        }
      }
      off += recBytes
    }
    return result
  }

  private fun u16(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

  private fun i16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()

  private fun u32(b: ByteArray, off: Int): Long =
    (b[off].toLong() and 0xFFL) or
      ((b[off + 1].toLong() and 0xFFL) shl 8) or
      ((b[off + 2].toLong() and 0xFFL) shl 16) or
      ((b[off + 3].toLong() and 0xFFL) shl 24)

  private fun colorRefArgb(b: ByteArray, off: Int): Int {
    val r = b[off].toInt() and 0xFF
    val g = b[off + 1].toInt() and 0xFF
    val bl = b[off + 2].toInt() and 0xFF
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
  }

  private fun u32Int(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or
      ((b[off + 1].toInt() and 0xFF) shl 8) or
      ((b[off + 2].toInt() and 0xFF) shl 16) or
      ((b[off + 3].toInt() and 0xFF) shl 24)

  private fun i32(b: ByteArray, off: Int): Int = u32Int(b, off)

  private fun f32(b: ByteArray, off: Int): Float = Float.fromBits(u32Int(b, off))

  private data class EmfXform(
    val m11: Float = 1f,
    val m12: Float = 0f,
    val m21: Float = 0f,
    val m22: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f
  ) {
    fun apply(x: Float, y: Float): Pair<Float, Float> =
      (x * m11 + y * m21 + dx) to (x * m12 + y * m22 + dy)

    fun mul(rhs: EmfXform): EmfXform = EmfXform(
      m11 = m11 * rhs.m11 + m12 * rhs.m21,
      m12 = m11 * rhs.m12 + m12 * rhs.m22,
      m21 = m21 * rhs.m11 + m22 * rhs.m21,
      m22 = m21 * rhs.m12 + m22 * rhs.m22,
      dx = dx * rhs.m11 + dy * rhs.m21 + rhs.dx,
      dy = dx * rhs.m12 + dy * rhs.m22 + rhs.dy
    )
  }

  private data class EmfDcState(
    val xform: EmfXform = EmfXform(),
    val curX: Float = 0f,
    val curY: Float = 0f,
    val pen: GdiObj.Pen = GdiObj.Pen(style = 0, widthX = 1, colorArgb = 0xFF000000.toInt()),
    val brush: GdiObj.Brush = GdiObj.Brush(style = 1, colorArgb = 0xFF000000.toInt())
  )

  /**
   * Decodes Windows Enhanced Metafile (.emf) GDI records (world transforms, pens, brushes, polygons,
   * polylines, ellipses, rectangles, paths) into transparent-background [DocumentText.SlideElement.TextBox]
   * shapes mapped cleanly into the target picture box.
   */
  fun parseEmfToElements(
    bytes: ByteArray,
    picXFrac: Float,
    picYFrac: Float,
    picWFrac: Float,
    picHFrac: Float,
    picWidthPt: Float,
    picHeightPt: Float = picWidthPt,
    slideWidthPt: Float = 720f,
    slideHeightPt: Float = 540f,
    rotDeg: Float = 0f,
    flipH: Boolean = false,
    flipV: Boolean = false
  ): List<DocumentText.SlideElement.TextBox> {
    if (bytes.size < 88 || picWFrac <= 0f || picHFrac <= 0f) return emptyList()
    if (i32(bytes, 0) != 1 || i32(bytes, 40) != 0x464D4520) return emptyList()

    val bL = i32(bytes, 8).toFloat()
    val bT = i32(bytes, 12).toFloat()
    val bR = i32(bytes, 16).toFloat()
    val bB = i32(bytes, 20).toFloat()
    val devW = (bR - bL).takeIf { abs(it) >= 1f } ?: 1000f
    val devH = (bB - bT).takeIf { abs(it) >= 1f } ?: 1000f

    val handles = HashMap<Int, GdiObj>(64)
    val dcStack = ArrayDeque<EmfDcState>()
    var dc = EmfDcState()
    val result = mutableListOf<DocumentText.SlideElement.TextBox>()

    fun normToSlide(nx: Float, ny: Float): Pair<Float, Float> {
      if (rotDeg == 0f && !flipH && !flipV) {
        return (picXFrac + nx * picWFrac) to (picYFrac + ny * picHFrac)
      }
      val fx = ((if (flipH) 1f - nx else nx) - 0.5f) * picWidthPt
      val fy = ((if (flipV) 1f - ny else ny) - 0.5f) * picHeightPt
      val rad = rotDeg * kotlin.math.PI / 180.0
      val c = kotlin.math.cos(rad).toFloat()
      val s = kotlin.math.sin(rad).toFloat()
      val rxPt = fx * c - fy * s
      val ryPt = fx * s + fy * c
      return (picXFrac + 0.5f * picWFrac + rxPt / slideWidthPt) to
        (picYFrac + 0.5f * picHFrac + ryPt / slideHeightPt)
    }

    fun logicalToNorm(lx: Float, ly: Float): Pair<Float, Float> {
      val (dx, dy) = dc.xform.apply(lx, ly)
      return ((dx - bL) / devW) to ((dy - bT) / devH)
    }

    fun activeFill(): Int? = if (dc.brush.style == 1) null else dc.brush.colorArgb
    fun activeStroke(): Pair<Int?, Float> {
      if ((dc.pen.style and 0xF) == 5) return null to 0f
      val xfScale = ((abs(dc.xform.m11) + abs(dc.xform.m22)) * 0.5f).coerceAtLeast(0.1f)
      val devPenW = (dc.pen.widthX.coerceAtLeast(1).toFloat() * xfScale).coerceAtLeast(0.8f)
      val pt = ((devPenW / abs(devW)) * picWidthPt).coerceIn(0.65f, 2.8f)
      return dc.pen.colorArgb to pt
    }

    fun emitNormPath(pointsNorm: List<Pair<Float, Float>>, closed: Boolean) {
      if (pointsNorm.size < 2) return
      var nMinX = Float.MAX_VALUE; var nMinY = Float.MAX_VALUE
      var nMaxX = -Float.MAX_VALUE; var nMaxY = -Float.MAX_VALUE
      pointsNorm.forEach { (nx, ny) ->
        nMinX = minOf(nMinX, nx); nMinY = minOf(nMinY, ny)
        nMaxX = maxOf(nMaxX, nx); nMaxY = maxOf(nMaxY, ny)
      }
      val fill = if (closed) activeFill() else null
      val (stroke, strokePt) = activeStroke()
      if (fill == null && stroke == null) return
      if (closed && (nMaxX - nMinX) >= 0.94f && (nMaxY - nMinY) >= 0.94f && fill == 0xFFFFFFFF.toInt() && stroke == null) return

      val slidePts = pointsNorm.map { (nx, ny) -> normToSlide(nx, ny) }
      var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
      slidePts.forEach { (sx, sy) ->
        minX = minOf(minX, sx); minY = minOf(minY, sy)
        maxX = maxOf(maxX, sx); maxY = maxOf(maxY, sy)
      }
      val sw = (maxX - minX).coerceAtLeast(0.0005f)
      val sh = (maxY - minY).coerceAtLeast(0.0005f)
      val scaleW = 1000f
      val scaleH = 1000f
      val ops = ArrayList<DocumentText.SlidePathOp>(slidePts.size + 1)
      slidePts.forEachIndexed { idx, (sx, sy) ->
        val px = ((sx - minX) / sw) * scaleW
        val py = ((sy - minY) / sh) * scaleH
        ops += if (idx == 0) DocumentText.SlidePathOp.MoveTo(px, py) else DocumentText.SlidePathOp.LineTo(px, py)
      }
      if (closed) ops += DocumentText.SlidePathOp.Close
      result += DocumentText.SlideElement.TextBox(
        xFrac = minX, yFrac = minY, wFrac = sw, hFrac = sh,
        fillArgb = fill, strokeArgb = stroke, strokeWidthPt = strokePt,
        shapeType = "rect",
        customPaths = listOf(DocumentText.CustomShapePath(scaleW, scaleH, ops))
      )
    }

    var off = 0
    while (off + 8 <= bytes.size) {
      val type = i32(bytes, off)
      val size = i32(bytes, off + 4)
      if (size < 8 || off + size > bytes.size) break
      when (type) {
        14 -> break // EMR_EOF
        27 -> if (size >= 16) { // EMR_MOVETOEX
          dc = dc.copy(curX = i32(bytes, off + 8).toFloat(), curY = i32(bytes, off + 12).toFloat())
        }
        54 -> if (size >= 16) { // EMR_LINETO
          val nx = i32(bytes, off + 8).toFloat()
          val ny = i32(bytes, off + 12).toFloat()
          emitNormPath(listOf(logicalToNorm(dc.curX, dc.curY), logicalToNorm(nx, ny)), closed = false)
          dc = dc.copy(curX = nx, curY = ny)
        }
        33 -> dcStack.addLast(dc) // EMR_SAVEDC
        34 -> if (size >= 12 && dcStack.isNotEmpty()) { // EMR_RESTOREDC
          val rel = i32(bytes, off + 8)
          val pops = if (rel < 0) (-rel).coerceAtMost(dcStack.size) else 1
          repeat(pops) { if (dcStack.isNotEmpty()) dc = dcStack.removeLast() }
        }
        35 -> if (size >= 32) { // EMR_SETWORLDTRANSFORM
          dc = dc.copy(xform = EmfXform(f32(bytes, off + 8), f32(bytes, off + 12), f32(bytes, off + 16), f32(bytes, off + 20), f32(bytes, off + 24), f32(bytes, off + 28)))
        }
        36 -> if (size >= 36) { // EMR_MODIFYWORLDTRANSFORM
          val m = EmfXform(f32(bytes, off + 8), f32(bytes, off + 12), f32(bytes, off + 16), f32(bytes, off + 20), f32(bytes, off + 24), f32(bytes, off + 28))
          val next = when (i32(bytes, off + 32)) {
            1 -> EmfXform()
            2 -> m.mul(dc.xform)
            3 -> dc.xform.mul(m)
            else -> m
          }
          dc = dc.copy(xform = next)
        }
        37 -> if (size >= 12) { // EMR_SELECTOBJECT
          val ih = i32(bytes, off + 8)
          if (ih < 0) { // Stock object (bit 31 set)
            when (ih and 0xFF) {
              0 -> dc = dc.copy(brush = GdiObj.Brush(0, 0xFFFFFFFF.toInt()))
              4 -> dc = dc.copy(brush = GdiObj.Brush(0, 0xFF000000.toInt()))
              5 -> dc = dc.copy(brush = GdiObj.Brush(1, 0))
              6 -> dc = dc.copy(pen = GdiObj.Pen(0, 1, 0xFFFFFFFF.toInt()))
              7 -> dc = dc.copy(pen = GdiObj.Pen(0, 1, 0xFF000000.toInt()))
              8 -> dc = dc.copy(pen = GdiObj.Pen(5, 0, 0))
            }
          } else {
            when (val obj = handles[ih]) {
              is GdiObj.Pen -> dc = dc.copy(pen = obj)
              is GdiObj.Brush -> dc = dc.copy(brush = obj)
              else -> Unit
            }
          }
        }
        38 -> if (size >= 28) { // EMR_CREATEPEN
          val ih = i32(bytes, off + 8)
          val style = i32(bytes, off + 12)
          val widthX = abs(i32(bytes, off + 16))
          val color = colorRefArgb(bytes, off + 24)
          handles[ih] = GdiObj.Pen(style, widthX, color)
        }
        95 -> if (size >= 44) { // EMR_EXTCREATEPEN
          val ih = i32(bytes, off + 8)
          val style = i32(bytes, off + 28)
          val widthX = abs(i32(bytes, off + 32))
          val color = colorRefArgb(bytes, off + 40)
          handles[ih] = GdiObj.Pen(style, widthX, color)
        }
        39 -> if (size >= 24) { // EMR_CREATEBRUSHINDIRECT
          val ih = i32(bytes, off + 8)
          val style = i32(bytes, off + 12)
          val color = colorRefArgb(bytes, off + 16)
          handles[ih] = GdiObj.Brush(style, color)
        }
        82 -> if (size >= 12) { // EMR_EXTCREATEFONTINDIRECTW
          handles[i32(bytes, off + 8)] = GdiObj.Dummy
        }
        40 -> if (size >= 12) { // EMR_DELETEOBJECT
          handles.remove(i32(bytes, off + 8))
        }
        42, 43, 44 -> if (size >= 24) { // EMR_ELLIPSE, EMR_RECTANGLE, EMR_ROUNDRECT
          val l = i32(bytes, off + 8).toFloat()
          val t = i32(bytes, off + 12).toFloat()
          val r = i32(bytes, off + 16).toFloat()
          val b = i32(bytes, off + 20).toFloat()
          val n0 = logicalToNorm(l, t); val n1 = logicalToNorm(r, t)
          val n2 = logicalToNorm(r, b); val n3 = logicalToNorm(l, b)
          if (type == 42) {
            val fill = activeFill()
            val (stroke, strokePt) = activeStroke()
            val s0 = normToSlide(minOf(n0.first, n2.first), minOf(n0.second, n2.second))
            val s1 = normToSlide(maxOf(n0.first, n2.first), maxOf(n0.second, n2.second))
            if (fill != null || stroke != null) {
              result += DocumentText.SlideElement.TextBox(
                xFrac = minOf(s0.first, s1.first),
                yFrac = minOf(s0.second, s1.second),
                wFrac = abs(s1.first - s0.first).coerceAtLeast(0.0005f),
                hFrac = abs(s1.second - s0.second).coerceAtLeast(0.0005f),
                fillArgb = fill, strokeArgb = stroke, strokeWidthPt = strokePt,
                shapeType = "ellipse"
              )
            }
          } else {
            emitNormPath(listOf(n0, n1, n2, n3), closed = true)
          }
        }
        86, 87 -> if (size >= 28) { // EMR_POLYGON16, EMR_POLYLINE16
          val cnt = i32(bytes, off + 24)
          if (cnt >= 2 && 28 + cnt * 4 <= size) {
            val pts = ArrayList<Pair<Float, Float>>(cnt)
            for (k in 0 until cnt) {
              val px = i16(bytes, off + 28 + k * 4).toFloat()
              val py = i16(bytes, off + 30 + k * 4).toFloat()
              pts += logicalToNorm(px, py)
            }
            emitNormPath(pts, closed = (type == 86))
          }
        }
        3, 4 -> if (size >= 28) { // EMR_POLYGON, EMR_POLYLINE
          val cnt = i32(bytes, off + 24)
          if (cnt >= 2 && 28 + cnt * 8 <= size) {
            val pts = ArrayList<Pair<Float, Float>>(cnt)
            for (k in 0 until cnt) {
              val px = i32(bytes, off + 28 + k * 8).toFloat()
              val py = i32(bytes, off + 32 + k * 8).toFloat()
              pts += logicalToNorm(px, py)
            }
            emitNormPath(pts, closed = (type == 3))
          }
        }
        90, 91 -> if (size >= 32) { // EMR_POLYPOLYLINE16, EMR_POLYPOLYGON16
          val nPolys = i32(bytes, off + 24)
          if (nPolys >= 1 && 32 + nPolys * 4 <= size) {
            val counts = IntArray(nPolys) { idx -> i32(bytes, off + 32 + idx * 4) }
            var ptOff = off + 32 + nPolys * 4
            counts.forEach { cnt ->
              if (cnt >= 2 && ptOff + cnt * 4 <= off + size) {
                val pts = ArrayList<Pair<Float, Float>>(cnt)
                for (k in 0 until cnt) {
                  pts += logicalToNorm(i16(bytes, ptOff + k * 4).toFloat(), i16(bytes, ptOff + 2 + k * 4).toFloat())
                }
                emitNormPath(pts, closed = (type == 91))
              }
              ptOff += cnt * 4
            }
          }
        }
      }
      off += size
    }
    return result
  }
}
