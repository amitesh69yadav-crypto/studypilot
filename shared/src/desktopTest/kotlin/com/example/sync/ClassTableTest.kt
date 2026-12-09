package com.example.sync

import com.example.data.connect.AcademicClassifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A Canvas "Calendar" page's class table, as the Programming in Java course writes it. */
class ClassTableTest {

  private val html = """
    <h2>Overview of classes</h2>
    <table>
      <tr><th>Week</th><th>Date/ Hour</th><th>Location</th><th>Description</th><th>Preparation / post-processing</th></tr>
      <tr><td>1</td><td></td><td></td><td>Welcome week</td><td></td></tr>
      <tr><td rowspan="2">2</td><td><p>Mon 21/09</p><p>9:00 - 12:00</p></td><td>On campus</td>
        <td><p>HOC 1:</p><ul><li>Preliminaries and background</li><li>Hello World, variables and types</li><li>Operators and control flow</li></ul></td><td></td></tr>
      <tr><td><p>Tue 22/09</p><p>9:00-12:00</p></td><td>On campus</td>
        <td><p>WPO 1:</p><p>Code compiling<br>Introductory exercises</p></td><td>Make additional exercises on Dodona</td></tr>
      <tr><td rowspan="2">5</td><td><p>Mon 12/10</p><p>09:00 to 12:00</p></td><td>On campus</td>
        <td><p>HOC 4:</p><ul><li>Nested classes</li><li>Exceptions</li><li>[If time permits: The exam project]</li></ul></td>
        <td>Prior to the lecture: read material of the previous HOC</td></tr>
      <tr><td><p>Thu 29/10</p><p>10:00 to 13:00</p></td><td>On campus</td><td><ul><li>WPO6</li><li>Q&amp;A project</li></ul></td><td></td></tr>
      <tr><td>8</td><td>Mon 2/11</td><td>No class</td><td>VUB holiday</td><td></td></tr>
      <tr><td>10</td><td></td><td></td><td>Deadline UML and description of Java project</td><td>Work on project</td></tr>
    </table>
  """.trimIndent()

  private fun lec(uid: String, date: String, start: String, end: String, title: String, room: String = "On campus", text: String = title) =
    com.example.data.connect.LmsCalendarItem(uid = uid, title = title, kind = "LECTURE", date = date, startTime = start, endTime = end, location = room, description = text)

  @Test
  fun theLatestAnnouncementsUpdateTheLectures() {
    val table = listOf(
      lec("c:1:pg:calendar:tbl:1:2026-11-26", "2026-11-26", "08:00", "10:00", "WPO 8: Graphs"),          // a Thursday
      lec("c:1:pg:calendar:tbl:2:2026-12-03", "2026-12-03", "08:00", "10:00", "WPO 9: Sorting"),
      lec("c:1:pg:calendar:tbl:3:2026-12-07", "2026-12-07", "09:00", "12:00", "HOC 10: Heaps", room = "On campus"),
      lec("c:1:pg:calendar:tbl:4:2026-12-14", "2026-12-14", "09:00", "12:00", "HOC 11: Hashing")
    )
    val announcements = listOf(
      // Moved from Thursday to Wednesday the same week.
      lec("c:1:ann:0:txt:3:2026-11-25", "2026-11-25", "08:30", "09:30", "Lecture · Schedule change",
        text = "Schedule change\nSince there is a scheduling conflict on Thursday morning, the exercise session is moved from Thursday to Wednesday 25/11 at 8:30."),
      // A room change for one day.
      com.example.data.connect.LmsCalendarItem(uid = "c:1:ann:1:txt:2:2026-12-07", title = "Room change", kind = "EVENT", date = "2026-12-07",
        description = "Room change\nOn 07/12 the lecture takes place in room E.0.04 instead of the usual auditorium."),
      // Cancelled.
      com.example.data.connect.LmsCalendarItem(uid = "c:1:ann:2:txt:1:2026-12-14", title = "Cancelled: No class on Monday", kind = "EVENT", date = "2026-12-14",
        description = "No class on Monday 14/12: the lecturer is ill.")
    )
    val out = AcademicClassifier.combineLectures(table + announcements)
    val lectures = out.filter { it.kind == "LECTURE" }.sortedBy { it.date }
    assertTrue(lectures.none { it.date == "2026-11-26" }, "the Thursday session moved away")
    assertTrue(lectures.any { it.date == "2026-11-25" && it.startTime == "08:30" }, "it's on Wednesday now")
    assertTrue(lectures.any { it.date == "2026-12-03" }, "next week's Thursday is untouched")
    assertEquals("E.0.04", lectures.single { it.date == "2026-12-07" }.location)
    val dec14 = out.filter { it.date == "2026-12-14" && ":tbl:" in it.uid }.single()
    assertEquals("EVENT", dec14.kind)
    assertTrue(dec14.title.startsWith("Cancelled: HOC 11"), dec14.title)
  }

  @Test
  fun anotherGroupsScheduleIsLeftOutAndEveningTimesAreRight() {
    val page = """
      <h3>Regular students</h3>
      <table><tr><th>Week</th><th>Date/ Hour</th><th>Location</th><th>Description</th></tr>
        <tr><td>2</td><td>Mon 05/10 13:00 - 17:00</td><td>Campus E.0.04</td><td><p>Concepts: Networking fundamentals.</p><p>Practical exercises: Wireless sensors</p></td></tr>
      </table>
      <h3>Working students</h3>
      <table><tr><th>Week</th><th>Date/ Hour</th><th>Location</th><th>Description</th></tr>
        <tr><td>2</td><td>26/09 7:00 p.m. to 10:00 p.m.</td><td>Online</td><td>Introduction - title</td></tr>
      </table>
    """.trimIndent()
    val events = AcademicClassifier.extractEventsFromHtmlTables(page, "c:pg:calendar", "Networks")
    assertEquals(1, events.size, events.toString())
    assertEquals("Networking fundamentals. Practical exercises: Wireless sensors", events.single().title)
    assertEquals("Campus E.0.04", events.single().location)

    // Read on its own, the evening class is 19:00-22:00, not in the morning.
    val evening = AcademicClassifier.extractEventsFromHtmlTables(
      "<table><tr><th>Date</th><th>Description</th></tr><tr><td>26/09 7:00 p.m. to 10:00 p.m.</td><td>Lecture</td></tr></table>", "c:pg:x", "Networks"
    ).single()
    assertEquals("19:00" to "22:00", evening.startTime to evening.endTime)
  }

  @Test
  fun everyClassInTheTableIsALecture() {
    val events = AcademicClassifier.extractEventsFromHtmlTables(html, "canvas:49459:pg:calendar", "Programming in Java")
    val lectures = events.filter { it.kind == "LECTURE" }
    assertEquals(listOf("09-21", "09-22", "10-12", "10-29"), lectures.map { it.date.takeLast(5) })
    // The year comes from the academic year (September onwards is its first year).
    assertTrue(lectures.all { it.date.take(4) == lectures.first().date.take(4) }, lectures.map { it.date }.toString())

    val hoc1 = lectures.first()
    assertEquals("09:00" to "12:00", hoc1.startTime to hoc1.endTime)
    assertEquals("On campus", hoc1.location)
    assertEquals("HOC 1: Preliminaries and background, Hello World, variables and types, Operators and control flow", hoc1.title)
    assertEquals("10:00" to "13:00", lectures.last().startTime to lectures.last().endTime)
    // "[the exam project]" in a lecture's list doesn't make the lecture an exam.
    assertTrue(lectures[2].title.startsWith("HOC 4"), lectures[2].title)

    val holiday = events.single { it.date.endsWith("11-02") }
    assertEquals("HOLIDAY", holiday.kind)
  }
}
