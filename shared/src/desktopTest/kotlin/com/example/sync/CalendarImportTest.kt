package com.example.sync

import com.example.data.connect.CanvasSource
import com.example.data.model.TimetableSession
import com.example.ui.orbit.allDayOn
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Canvas: every page of events, each assignment once, no announcement sentences as lectures. */
class CalendarImportTest {

  private val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() + 7 * 86_400_000L))

  @Test
  fun canvasEventsAreReadPageByPageWithoutDuplicatesOrFragments() = runBlocking<Unit> {
    val pagesAsked = mutableListOf<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    fun route(path: String, body: (String) -> String) = server.createContext(path) { ex ->
      val bytes = body(ex.requestURI.rawQuery.orEmpty()).toByteArray()
      ex.sendResponseHeaders(200, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
    }
    route("/api/v1/courses") { q -> if ("page=1" in q || "page=" !in q) """[{"id":5,"name":"Networks"}]""" else "[]" }
    // 150 lectures: a full first page of 100, then 50.
    route("/api/v1/calendar_events") { q ->
      if ("context_codes" !in q) return@route "[]"
      pagesAsked += q.substringAfterLast("&page=")
      val page = q.substringAfterLast("&page=").toInt()
      val from = (page - 1) * 100
      val count = when (page) { 1 -> 100; 2 -> 50; else -> 0 }
      JSONArray().apply {
        repeat(count) { i ->
          val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() + (8L + from + i) * 86_400_000L))
          put(JSONObject().put("id", from + i).put("title", "Lecture ${from + i}").put("start_at", "${d}T09:00:00Z").put("end_at", "${d}T11:00:00Z").put("context_code", "course_5"))
        }
      }.toString()
    }
    route("/api/v1/courses/5/assignments") { """[{"id":1,"name":"Report","due_at":"${day}T21:59:00Z"}]""" }
    route("/api/v1/courses/5/discussion_topics") {
      """[{"title":"Exam info","message":"<p>The written exam is on $day at 09:00 in room E.0.04.</p><p>So that those of you who were planning around the lecture on $day at 13:00 know.</p>"}]"""
    }
    route("/api/v1/courses/5/pages") { "[]" }
    route("/api/v1/courses/5/files") { "[]" }
    server.start()
    try {
      val course = CanvasSource("http://127.0.0.1:${server.address.port}", "tok").courses().single()
      val lectures = course.events.filter { ":cal:" in it.uid }
      assertEquals(150, lectures.size, "every page of calendar events")
      assertEquals(listOf("1", "2"), pagesAsked)
      // The assignment once (from the assignments list), not again from the calendar.
      assertEquals(1, course.assignments.size)
      // The announcement gives the exam and the lecture it mentions, named after the announcement,
      // never a sentence of it.
      val fromAnnouncement = course.events.filter { it.uid.contains(":ann:") }
      assertTrue(fromAnnouncement.any { it.kind == "EXAM" && it.title == "Exam info" }, fromAnnouncement.toString())
      assertTrue(fromAnnouncement.none { it.title.startsWith("So that") }, fromAnnouncement.toString())
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun lecturesFromSeveralSourcesAreCombinedAndWeeklyGapsFilled() {
    fun lec(uid: String, date: String, start: String, end: String, title: String, room: String = "Canvas") =
      com.example.data.connect.LmsCalendarItem(uid = uid, title = title, kind = "LECTURE", date = date, startTime = start, endTime = end, location = room, description = title)
    val events = listOf(
      // The same Monday lecture from the course page's table and from an announcement.
      lec("canvas:1:pg:calendar:tbl:1:2026-10-05", "2026-10-05", "13:00", "17:00", "Networking fundamentals", "E.0.04"),
      lec("canvas:1:ann:0:txt:3:2026-10-05", "2026-10-05", "13:00", "14:00", "Lecture · First session"),
      lec("canvas:1:pg:calendar:tbl:2:2026-10-12", "2026-10-12", "13:00", "17:00", "Communication theory", "E.0.04"),
      // 19 October isn't listed anywhere.
      lec("canvas:1:pg:calendar:tbl:4:2026-10-26", "2026-10-26", "13:00", "17:00", "Wireless networks", "E.0.04"),
      com.example.data.connect.LmsCalendarItem(uid = "x", title = "Report", kind = "ASSIGNMENT", date = "2026-10-20")
    )
    val out = com.example.data.connect.AcademicClassifier.combineLectures(events)
    val lectures = out.filter { it.kind == "LECTURE" }.sortedBy { it.date }
    assertEquals(listOf("2026-10-05", "2026-10-12", "2026-10-19", "2026-10-26"), lectures.map { it.date })
    val first = lectures.first()
    assertEquals(Triple("Networking fundamentals", "13:00", "17:00"), Triple(first.title, first.startTime, first.endTime))
    assertEquals("E.0.04", first.location)
    assertTrue("First session" in first.description, "details from both sources are kept")
    assertEquals("Lecture (expected)", lectures[2].title)
    assertEquals("E.0.04", lectures[2].location)
    assertEquals(1, out.count { it.kind == "ASSIGNMENT" })
  }

  @Test
  fun untimedItemsAndLateDeadlinesShowOnTheirDay() {
    fun s(topic: String, kind: String, start: String) = TimetableSession(userId = "u", subjectId = 1, subjectName = "Networks", topic = topic, date = day, startTime = start, endTime = start, eventKind = kind, source = "COLLEGE_CANVAS")
    val sessions = listOf(s("Report", "ASSIGNMENT", "23:59"), s("Written exam", "EXAM", ""), s("Lecture", "LECTURE", "09:00"), s("Christmas", "HOLIDAY", ""))
    assertEquals(listOf("Report", "Written exam"), allDayOn(sessions, day).map { it.topic })
  }
}
