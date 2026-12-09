package com.example.data.docs

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin reader for legacy `.xls` files (SpreadsheetML 2003 XML and OLE2/BIFF8 binary Excel)
 * so timetable exports downloaded as `.xls` extract dates, times, rooms, and subjects cleanly.
 */
internal object XlsExtractor {

  fun isOle2(bytes: ByteArray): Boolean =
    bytes.size >= 8 &&
      bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
      bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()

  fun isZip(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
      bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

  /** Extracts pipe-delimited rows from a SpreadsheetML XML `.xls` file (`<Row><Cell><Data>`). */
  fun extractSpreadsheetXml(xmlBytes: ByteArray): String {
    val rows = mutableListOf<String>()
    val cells = mutableListOf<String>()
    var inData = false
    var cellIdx = -1
    val cur = StringBuilder()

    streamXml(OoxmlExtractor.ensureXmlRoot(xmlBytes)) { token, localName, text, attr ->
      when (token) {
        XmlToken.START_TAG -> when (localName) {
          "Row" -> cells.clear()
          "Cell" -> {
            val explicit = attr("Index")?.toIntOrNull()
            cellIdx = if (explicit != null && explicit >= 1) explicit - 1 else cells.size
          }
          "Data" -> {
            inData = true
            cur.clear()
          }
        }
        XmlToken.TEXT -> if (inData && text != null) cur.append(text)
        XmlToken.END_TAG -> when (localName) {
          "Data" -> {
            inData = false
            val v = cur.toString().replace('\n', ' ').replace('\r', ' ').trim()
            val idx = cellIdx.coerceAtLeast(cells.size).coerceAtMost(64)
            while (cells.size < idx) cells += ""
            if (idx == cells.size) cells += v else cells[idx] = v
            cellIdx = -1
          }
          "Row" -> {
            while (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.lastIndex)
            if (cells.any { it.isNotEmpty() }) rows += cells.joinToString(" | ")
          }
        }
      }
    }
    return rows.joinToString("\n")
  }

  /** Extracts pipe-delimited worksheet rows from a binary OLE2 BIFF8 `.xls` file. */
  fun extractBiff8Rows(bytes: ByteArray): String {
    val workbookStream = readOle2Stream(bytes, setOf("workbook", "book")) ?: return ""
    return parseBiff8Workbook(workbookStream)
  }

  private fun readOle2Stream(bytes: ByteArray, namesLower: Set<String>): ByteArray? {
    if (!isOle2(bytes) || bytes.size < 512) return null
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val sectorShift = buf.getShort(30).toInt().coerceIn(9, 12)
    val sectorSize = 1 shl sectorShift
    val fatSectorsCount = buf.getInt(44).coerceIn(0, 1024)
    val dirFirstSector = buf.getInt(48)
    val miniCutoff = buf.getInt(56).takeIf { it > 0 } ?: 4096
    val miniFatFirstSector = buf.getInt(60)
    val difatFirstSector = buf.getInt(68)

    fun sectorOffset(sector: Int): Int = 512 + sector * sectorSize
    fun readSector(sector: Int): ByteArray? {
      val off = sectorOffset(sector)
      if (sector < 0 || off < 512 || off + sectorSize > bytes.size) return null
      return bytes.copyOfRange(off, off + sectorSize)
    }

    val fatSectors = mutableListOf<Int>()
    for (i in 0 until minOf(109, fatSectorsCount)) {
      val s = buf.getInt(76 + i * 4)
      if (s >= 0) fatSectors += s
    }
    var difatSec = difatFirstSector
    var guard = 0
    while (difatSec >= 0 && fatSectors.size < fatSectorsCount && guard++ < 64) {
      val sec = readSector(difatSec) ?: break
      val sb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
      val entries = sectorSize / 4 - 1
      for (i in 0 until entries) {
        if (fatSectors.size >= fatSectorsCount) break
        val s = sb.getInt(i * 4)
        if (s >= 0) fatSectors += s
      }
      difatSec = sb.getInt(entries * 4)
    }

    val fat = IntArray(fatSectors.size * (sectorSize / 4))
    var fatPos = 0
    for (fs in fatSectors) {
      val sec = readSector(fs) ?: continue
      val sb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN)
      for (i in 0 until sectorSize / 4) fat[fatPos++] = sb.getInt(i * 4)
    }

    fun followChain(startSector: Int, maxSize: Int = bytes.size): ByteArray {
      if (startSector < 0) return ByteArray(0)
      val out = java.io.ByteArrayOutputStream()
      var s = startSector
      var hops = 0
      while (s >= 0 && s < fat.size && hops++ < fat.size && out.size() < maxSize) {
        val sec = readSector(s) ?: break
        out.write(sec)
        s = fat[s]
      }
      return out.toByteArray()
    }

    val dirBytes = followChain(dirFirstSector)
    var rootStreamStart = -2
    var targetStart = -2
    var targetSize = 0
    var pos = 0
    while (pos + 128 <= dirBytes.size) {
      val db = ByteBuffer.wrap(dirBytes, pos, 128).order(ByteOrder.LITTLE_ENDIAN)
      val nameLen = db.getShort(64).toInt().coerceIn(0, 64)
      val entryType = dirBytes[pos + 66].toInt()
      if (nameLen >= 2) {
        val rawName = String(dirBytes, pos, (nameLen - 2).coerceAtLeast(0), Charsets.UTF_16LE).lowercase()
        val start = db.getInt(116)
        val size = db.getInt(120)
        if (entryType == 5) rootStreamStart = start
        if (entryType == 2 && rawName in namesLower) {
          targetStart = start
          targetSize = size
        }
      }
      pos += 128
    }
    if (targetStart < 0 || targetSize <= 0) return null

    if (targetSize >= miniCutoff || rootStreamStart < 0) {
      val raw = followChain(targetStart, targetSize)
      return raw.copyOf(minOf(targetSize, raw.size))
    }

    // Mini-stream fallback
    val miniContainer = followChain(rootStreamStart)
    val miniFatBytes = followChain(miniFatFirstSector)
    val mb = ByteBuffer.wrap(miniFatBytes).order(ByteOrder.LITTLE_ENDIAN)
    val out = java.io.ByteArrayOutputStream()
    var ms = targetStart
    var hops = 0
    while (ms >= 0 && ms * 4 + 4 <= miniFatBytes.size && hops++ < 8192 && out.size() < targetSize) {
      val off = ms * 64
      if (off + 64 <= miniContainer.size) out.write(miniContainer, off, 64)
      ms = mb.getInt(ms * 4)
    }
    val res = out.toByteArray()
    return res.copyOf(minOf(targetSize, res.size))
  }

  private fun parseBiff8Workbook(stream: ByteArray): String {
    val formats = HashMap<Int, String>()
    val xfFormatIds = mutableListOf<Int>()
    val sst = mutableListOf<String>()
    val sheets = mutableListOf<MutableMap<Int, MutableMap<Int, String>>>()
    var currentSheet = LinkedHashMap<Int, MutableMap<Int, String>>()
    var date1904 = false

    // Collect BIFF8 records first, merging CONTINUE (0x003C) onto SST (0x00FC)
    data class Rec(val id: Int, val chunks: MutableList<ByteArray>)
    val records = mutableListOf<Rec>()
    var off = 0
    while (off + 4 <= stream.size) {
      val recId = (stream[off].toInt() and 0xFF) or ((stream[off + 1].toInt() and 0xFF) shl 8)
      val recLen = (stream[off + 2].toInt() and 0xFF) or ((stream[off + 3].toInt() and 0xFF) shl 8)
      off += 4
      if (off + recLen > stream.size) break
      val payload = stream.copyOfRange(off, off + recLen)
      off += recLen
      if (recId == 0x003C && records.isNotEmpty()) {
        records.last().chunks += payload
      } else {
        records += Rec(recId, mutableListOf(payload))
      }
    }

    fun isDateFmt(xfIdx: Int): Pair<Boolean, Boolean> {
      val fmtId = xfFormatIds.getOrNull(xfIdx) ?: return false to false
      when (fmtId) {
        14, 15, 16, 17, 27, 28, 29, 30, 31, 34, 35, 36, 50, 51, 52, 53, 54, 55, 56, 57, 58 -> return true to false
        18, 19, 20, 21, 45, 46, 47 -> return false to true
        22 -> return true to true
      }
      val code = formats[fmtId]?.lowercase()
        ?.replace(Regex(""""[^"]*""""), "")
        ?.replace(Regex("""\[[^\]]*]"""), "") ?: return false to false
      if ('@' in code) return false to false
      return ('y' in code || 'd' in code) to ('h' in code || "am/pm" in code)
    }

    fun decodeRk(rk: Int): Double {
      val num = if ((rk and 2) != 0) {
        (rk shr 2).toDouble()
      } else {
        java.lang.Double.longBitsToDouble((rk and -4).toLong() shl 32)
      }
      return if ((rk and 1) != 0) num / 100.0 else num
    }

    fun formatNum(value: Double, xf: Int): String {
      val (d, t) = isDateFmt(xf)
      if (d || t) {
        val formatted = OoxmlExtractor.formatExcelSerial(value, d, t, date1904)
        if (formatted.isNotEmpty()) return formatted
      }
      val intVal = value.toLong()
      return if (value == intVal.toDouble()) intVal.toString() else value.toString()
    }

    fun setCell(row: Int, col: Int, text: String) {
      val clean = text.replace('\n', ' ').replace('\r', ' ').trim()
      if (clean.isEmpty()) return
      val r = currentSheet.getOrPut(row) { HashMap() }
      r[col] = clean
    }

    for (rec in records) {
      val d = rec.chunks.first()
      val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
      when (rec.id) {
        0x0022 -> if (d.size >= 2) date1904 = b.getShort(0).toInt() != 0 // DATEMODE
        0x041E -> if (d.size >= 5) { // FORMAT
          val fmtId = b.getShort(0).toInt() and 0xFFFF
          val cch = b.getShort(2).toInt() and 0xFFFF
          val flags = d[4].toInt() and 0xFF
          val text = if ((flags and 1) != 0 && 5 + cch * 2 <= d.size) {
            String(d, 5, cch * 2, Charsets.UTF_16LE)
          } else if (5 + cch <= d.size) {
            String(d, 5, cch, Charsets.ISO_8859_1)
          } else ""
          if (text.isNotEmpty()) formats[fmtId] = text
        }
        0x00E0 -> if (d.size >= 4) { // XF
          xfFormatIds += b.getShort(2).toInt() and 0xFFFF
        }
        0x00FC -> sst += parseBiff8Sst(rec.chunks) // SST
        0x0809 -> if (d.size >= 4 && (b.getShort(2).toInt() and 0xFFFF) == 0x0010) { // Worksheet BOF
          currentSheet = LinkedHashMap()
          sheets += currentSheet
        }
        0x00FD -> if (d.size >= 10) { // LABELSST
          val row = b.getShort(0).toInt() and 0xFFFF
          val col = b.getShort(2).toInt() and 0xFFFF
          val idx = b.getInt(6)
          sst.getOrNull(idx)?.let { setCell(row, col, it) }
        }
        0x0204 -> if (d.size >= 8) { // LABEL
          val row = b.getShort(0).toInt() and 0xFFFF
          val col = b.getShort(2).toInt() and 0xFFFF
          val cch = b.getShort(6).toInt() and 0xFFFF
          if (d.size >= 9 && (d[8].toInt() and 1) != 0 && 9 + cch * 2 <= d.size) {
            setCell(row, col, String(d, 9, cch * 2, Charsets.UTF_16LE))
          } else if (8 + cch <= d.size) {
            val start = if (d.size >= 9 + cch && (d[8].toInt() == 0 || d[8].toInt() == 1)) 9 else 8
            setCell(row, col, String(d, start, minOf(cch, d.size - start), Charsets.ISO_8859_1))
          }
        }
        0x027E -> if (d.size >= 10) { // RK
          val row = b.getShort(0).toInt() and 0xFFFF
          val col = b.getShort(2).toInt() and 0xFFFF
          val xf = b.getShort(4).toInt() and 0xFFFF
          setCell(row, col, formatNum(decodeRk(b.getInt(6)), xf))
        }
        0x00BD -> if (d.size >= 6) { // MULRK
          val row = b.getShort(0).toInt() and 0xFFFF
          var col = b.getShort(2).toInt() and 0xFFFF
          var p = 4
          while (p + 6 <= d.size - 2) {
            val xf = b.getShort(p).toInt() and 0xFFFF
            val rk = b.getInt(p + 2)
            setCell(row, col++, formatNum(decodeRk(rk), xf))
            p += 6
          }
        }
        0x0203 -> if (d.size >= 14) { // NUMBER
          val row = b.getShort(0).toInt() and 0xFFFF
          val col = b.getShort(2).toInt() and 0xFFFF
          val xf = b.getShort(4).toInt() and 0xFFFF
          setCell(row, col, formatNum(b.getDouble(6), xf))
        }
      }
    }

    return buildString {
      sheets.forEach { sheet ->
        sheet.keys.sorted().forEach { r ->
          val cells = sheet[r] ?: return@forEach
          val maxCol = (cells.keys.maxOrNull() ?: return@forEach).coerceAtMost(64)
          val line = (0..maxCol).joinToString(" | ") { cells[it].orEmpty() }
          if (line.isNotBlank()) appendLine(line)
        }
      }
    }
  }

  private fun parseBiff8Sst(chunks: List<ByteArray>): List<String> {
    if (chunks.isEmpty() || chunks[0].size < 8) return emptyList()
    var chunkIdx = 0
    var pos = 8 // skip cstTotal(4) + cstUnique(4)
    val totalUnique = ByteBuffer.wrap(chunks[0]).order(ByteOrder.LITTLE_ENDIAN).getInt(4).coerceIn(0, 100_000)

    fun readByte(): Int? {
      while (chunkIdx < chunks.size && pos >= chunks[chunkIdx].size) {
        chunkIdx++; pos = 0
      }
      return if (chunkIdx < chunks.size) chunks[chunkIdx][pos++].toInt() and 0xFF else null
    }

    fun readShort(): Int? {
      val b0 = readByte() ?: return null
      val b1 = readByte() ?: return null
      return b0 or (b1 shl 8)
    }

    fun readInt(): Int? {
      val s0 = readShort() ?: return null
      val s1 = readShort() ?: return null
      return s0 or (s1 shl 16)
    }

    val out = ArrayList<String>(minOf(totalUnique, 4096))
    for (i in 0 until totalUnique) {
      val cch = readShort() ?: break
      val flags = readByte() ?: break
      var isUtf16 = (flags and 0x01) != 0
      val hasExt = (flags and 0x04) != 0
      val hasRich = (flags and 0x08) != 0
      val cRun = if (hasRich) (readShort() ?: break) else 0
      val cbExt = if (hasExt) (readInt() ?: break) else 0

      val sb = StringBuilder(cch)
      var rem = cch
      while (rem > 0) {
        if (chunkIdx < chunks.size && pos >= chunks[chunkIdx].size) {
          chunkIdx++; pos = 0
          if (chunkIdx < chunks.size) {
            val contFlag = chunks[chunkIdx][pos++].toInt() and 0xFF
            isUtf16 = (contFlag and 0x01) != 0
          }
        }
        if (chunkIdx >= chunks.size) break
        if (isUtf16) {
          val b0 = readByte() ?: break
          val b1 = readByte() ?: break
          sb.append(((b1 shl 8) or b0).toChar())
        } else {
          val b0 = readByte() ?: break
          sb.append(b0.toChar())
        }
        rem--
      }
      repeat(cRun * 4 + cbExt) { readByte() ?: break }
      out += sb.toString()
    }
    return out
  }
}
