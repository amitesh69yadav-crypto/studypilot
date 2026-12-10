package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.connect.LmsCalendarItem
import com.example.data.connect.LmsCourse
import com.example.data.local.AppDatabase
import com.example.data.repository.StudyPilotRepository
import com.example.platform.PlatformActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Class dates come from the student's timetable when there is one, else from Canvas. */
class TimetableFirstTest {
  @Test
  fun aCourseInTheTimetableGetsNoClassesFromCanvas() = runBlocking<Unit> {
    val file = File.createTempFile("timetable-first", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    try {
      val dao = db.studyPilotDao()
      val repo = StudyPilotRepository(dao, ai = StudyAi(null).also { it.source = AiSource.BUILT_IN })
      repo.addSubject("Algorithms and Data Structures - 005412", "005412", "#000000", "u")
      repo.addSubject("Vehicle Electronics - 006990", "006990", "#000000", "u")
      fun lecture(id: String, date: String, start: String, end: String, title: String) =
        LmsCalendarItem(uid = "canvas:$id", title = title, kind = "LECTURE", date = date, startTime = start, endTime = end, location = "On campus")

      // Canvas first: its classes for both courses.
      val canvas = listOf(
        LmsCourse("Algorithms and Data Structures - 005412", "005412", emptyList(), emptyList(), listOf(
          lecture("1:pg:calendar:tbl:1:2030-12-08", "2030-12-08", "10:00", "12:00", "12th Lecture"),
          lecture("1:pg:calendar:tbl:2:2030-12-10", "2030-12-10", "08:00", "12:00", "5th Exercise Session"),
          LmsCalendarItem(uid = "canvas:1:assign:9", title = "Project part 1", kind = "ASSIGNMENT", date = "2030-12-06")
        )),
        LmsCourse("Vehicle Electronics - 006990", "006990", emptyList(), emptyList(), listOf(
          lecture("2:ann:0:txt:3:2030-12-09", "2030-12-09", "08:00", "12:00", "Lecture · Navigation")
        ))
      )
      repo.importCourses("u", canvas, "2030-12-01", sourceLabel = "Canvas")

      // Then the timetable, which has Algorithms (not Vehicle Electronics).
      val csv = """
        Start datum,Starttijd,Eind datum,Eindtijd,Vak,Activiteitstype,Lokaal
        08-12-2030,10:00,08-12-2030,12:00,Algorithms and Data Structures (2627),Hoorcollege,D.2.23
        11-12-2030,09:00,11-12-2030,11:00,Algorithms and Data Structures (2627),Hoorcollege,D.3.06
      """.trimIndent().toByteArray()
      repo.importTimetableDocuments("u", listOf(PlatformActions.PickedFile("timetable.csv", csv)), today = "2030-12-01")
      // And Canvas again, as every sync does.
      repo.importCourses("u", canvas, "2030-12-01", sourceLabel = "Canvas")

      val all = dao.getSessionsListForUser("u")
      val algo = all.filter { it.subjectName.startsWith("Algorithms") && it.eventKind == "LECTURE" }.sortedBy { it.date }
      assertEquals(listOf("2030-12-08", "2030-12-11"), algo.map { it.date }, "only the timetable's classes")
      assertTrue(algo.all { it.source == "COLLEGE_UPLOAD" }, algo.map { it.source }.toString())
      assertEquals("D.2.23", algo.first().location)
      assertEquals("12th Lecture", algo.first().topic, "Canvas still names the class")
      // Its deadline still comes from Canvas, and a course the timetable lacks keeps Canvas's classes.
      assertTrue(all.any { it.topic == "Project part 1" })
      assertTrue(all.any { it.subjectName.startsWith("Vehicle") && it.eventKind == "LECTURE" && it.date == "2030-12-09" })
    } finally {
      db.close(); file.delete()
    }
  }
}
