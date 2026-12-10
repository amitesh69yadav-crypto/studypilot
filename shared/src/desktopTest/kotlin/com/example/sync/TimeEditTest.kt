package com.example.sync

import com.example.data.connect.AcademicClassifier
import com.example.data.docs.ZipEntries
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** University timetables (TimeEdit): its Excel export and its calendar feed. */
class TimeEditTest {

  @Test
  fun aZipWhoseSizesComeAfterTheDataStillOpens() {
    val content = "<sheet>hello timetable</sheet>".toByteArray()
    val zip = ByteArrayOutputStream().also { out ->
      ZipOutputStream(out).use { z ->
        val e = ZipEntry("xl/worksheets/sheet1.xml").apply {
          method = ZipEntry.STORED; size = content.size.toLong(); compressedSize = content.size.toLong()
          crc = CRC32().apply { update(content) }.value
        }
        z.putNextEntry(e); z.write(content); z.closeEntry()
      }
    }.toByteArray()
    // As in TimeEdit's export: the part's own header says size 0 (Java's streaming reader then fails).
    for (at in listOf(18, 22)) for (i in 0 until 4) zip[at + i] = 0
    val streamed = runCatching {
      java.util.zip.ZipInputStream(zip.inputStream()).use { z -> z.nextEntry; z.readBytes() }
    }
    assertTrue(streamed.isFailure || streamed.getOrNull()?.isEmpty() == true, "the plain reader can't read it")
    assertEquals("<sheet>hello timetable</sheet>", ZipEntries.read(zip)["xl/worksheets/sheet1.xml"]?.decodeToString())
  }

  @Test
  fun dutchTimeEditColumnsGiveEveryClass() {
    val rows = """
      TimeEdit
      14-09-2026 - 19-12-2026
      Week | Weekdag | Start datum | Starttijd | Eind datum | Eindtijd | Titel | Vak | Studentgroep | Activiteitstype | Lokaal | Docent
      WK2 | Maandag | 21-09-2026 | 09:00 | 21-09-2026 | 12:00 |  | Programming in Java (2627) | studentgroup_2627 | Hoorcollege | P2.0.01 | De Cruz Lesley
      WK3 | Woensdag | 30-09-2026 | 11:00 | 30-09-2026 | 13:00 |  | Computer Systems (2627) | studentgroup_2627 | Hoorcollege, Werkcollege | G.6.52 | Schelkens Peter
    """.trimIndent()
    val events = AcademicClassifier.extractEventsFromDelimitedRows(rows, "x", "TimeEdit")
    assertEquals(2, events.size, events.toString())
    val java = events.first()
    assertEquals(listOf("2026-09-21", "09:00", "12:00", "P2.0.01", "LECTURE"), listOf(java.date, java.startTime, java.endTime, java.location, java.kind))
    assertTrue(java.courseName.startsWith("Programming in Java"), java.courseName)
  }

  @Test
  fun aFeedWithTheRoomAsTitleIsTurnedRightWayRound() {
    val (name, room) = AcademicClassifier.classAndRoom("D.2.10", "Operating Systems and Security 4024355ENR (Algemeen 2627) \nda Silva Gomes Bruno Tiago")
    assertEquals("Operating Systems and Security" to "D.2.10", name to room)
    assertEquals("Computer Systems" to "i.1.03", AcademicClassifier.classAndRoom("i.1.03", "Computer Systems 4004876EER (Algemeen 2627)"))
    // A normal event is left alone.
    assertEquals("Lecture: Graphs" to "E.0.04", AcademicClassifier.classAndRoom("Lecture: Graphs", "E.0.04"))
  }
}
