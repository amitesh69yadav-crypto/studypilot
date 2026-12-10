package com.example.data.docs

import java.io.ByteArrayInputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/**
 * The files inside a zip (an Office document: .xlsx, .pptx, .docx), by name. Reads the zip's
 * central directory, the index at its end that Excel and Word use, so files whose parts give their
 * sizes only after the data (as TimeEdit's Excel exports do) open too. Java's streaming reader
 * refuses those ("invalid entry size"); it's still the fallback for a zip whose index is damaged.
 */
object ZipEntries {

  fun read(bytes: ByteArray, keep: (String) -> Boolean = { true }): Map<String, ByteArray> =
    runCatching { fromCentralDirectory(bytes, keep) }.getOrNull()?.takeIf { it.isNotEmpty() }
      ?: fromStream(bytes, keep)

  private fun fromStream(bytes: ByteArray, keep: (String) -> Boolean): Map<String, ByteArray> {
    val map = LinkedHashMap<String, ByteArray>()
    runCatching {
      ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
          val e = zip.nextEntry ?: break
          if (!e.isDirectory && keep(e.name)) map[e.name] = zip.readBytes()
          zip.closeEntry()
        }
      }
    }
    return map
  }

  private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
  private fun u32(b: ByteArray, at: Int): Long = u16(b, at).toLong() or (u16(b, at + 2).toLong() shl 16)

  private fun fromCentralDirectory(bytes: ByteArray, keep: (String) -> Boolean): Map<String, ByteArray> {
    // End of central directory record: signature 0x06054b50, within the last 64 KB (comment).
    var eocd = -1
    for (i in bytes.size - 22 downTo maxOf(0, bytes.size - 22 - 65_535)) {
      if (u32(bytes, i) == 0x06054b50L) { eocd = i; break }
    }
    require(eocd >= 0) { "no zip index" }
    val count = u16(bytes, eocd + 10)
    var p = u32(bytes, eocd + 16).toInt()
    val map = LinkedHashMap<String, ByteArray>()
    repeat(count) {
      require(u32(bytes, p) == 0x02014b50L) { "bad zip index" }
      val method = u16(bytes, p + 10)
      val compressed = u32(bytes, p + 20).toInt()
      val size = u32(bytes, p + 24).toInt()
      val nameLen = u16(bytes, p + 28)
      val extraLen = u16(bytes, p + 30)
      val commentLen = u16(bytes, p + 32)
      val local = u32(bytes, p + 42).toInt()
      val name = String(bytes, p + 46, nameLen, Charsets.UTF_8)
      p += 46 + nameLen + extraLen + commentLen
      if (name.endsWith("/") || !keep(name)) return@repeat
      require(u32(bytes, local) == 0x04034b50L) { "bad zip entry" }
      val dataAt = local + 30 + u16(bytes, local + 26) + u16(bytes, local + 28)
      map[name] = when (method) {
        0 -> bytes.copyOfRange(dataAt, dataAt + compressed)
        8 -> Inflater(true).run {
          try {
            setInput(bytes, dataAt, compressed)
            val out = ByteArray(size)
            var n = 0
            while (n < size && !finished()) {
              val got = inflate(out, n, size - n)
              if (got == 0 && (needsInput() || needsDictionary())) break
              n += got
            }
            out
          } finally {
            end()
          }
        }
        else -> return@repeat
      }
    }
    return map
  }
}
