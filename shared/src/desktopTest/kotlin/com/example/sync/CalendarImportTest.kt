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
          put(JSONObject().put("id", from + i).put("title", "Lecture ${from + i}").put("start_at", "${day}T09:00:00Z").put("end_at", "${day}T11:00:00Z").put("context_code", "course_5"))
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
      val lectures = course.events.filter { it.title.startsWith("Lecture ") }
      assertEquals(150, lectures.size, "every page of calendar events")
      assertEquals(listOf("1", "2"), pagesAsked)
      // The assignment once (from the assignments list), not again from the calendar.
      assertEquals(1, course.assignments.size)
      // The announcement gives the exam, titled by the announcement; its sentences aren't lectures.
      val fromAnnouncement = course.events.filter { it.uid.contains(":ann:") }
      assertTrue(fromAnnouncement.isNotEmpty() && fromAnnouncement.all { it.title == "Exam info" && it.kind == "EXAM" }, fromAnnouncement.toString())
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun untimedItemsAndLateDeadlinesShowOnTheirDay() {
    fun s(topic: String, kind: String, start: String) = TimetableSession(userId = "u", subjectId = 1, subjectName = "Networks", topic = topic, date = day, startTime = start, endTime = start, eventKind = kind, source = "COLLEGE_CANVAS")
    val sessions = listOf(s("Report", "ASSIGNMENT", "23:59"), s("Written exam", "EXAM", ""), s("Lecture", "LECTURE", "09:00"), s("Christmas", "HOLIDAY", ""))
    assertEquals(listOf("Report", "Written exam"), allDayOn(sessions, day).map { it.topic })
  }
}
