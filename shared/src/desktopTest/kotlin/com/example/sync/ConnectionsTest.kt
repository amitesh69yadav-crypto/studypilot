package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.connect.AcademicClassifier
import com.example.data.connect.CanvasSource
import com.example.data.connect.Html
import com.example.data.connect.Ical
import com.example.data.connect.MoodleSource
import com.example.data.local.AppDatabase
import com.example.data.model.StudyTask
import com.example.data.model.Subject
import com.example.data.model.TimetableSession
import com.example.data.repository.StudyPilotRepository
import com.example.platform.PlatformActions
import com.example.ui.components.formatSubjectLabel
import com.example.ui.orbit.visibleTimetableSessions
import com.example.ui.orbit.weekOf
import com.example.ui.screens.buildMonthGridCells
import com.example.ui.screens.monthDatesFor
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Calendar feeds, Canvas and Moodle imports. */
class ConnectionsTest {
  private val stockholm = TimeZone.getTimeZone("Europe/Stockholm")
  private fun millis(day: String) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = stockholm }.parse(day)!!.time

  private val feed = """
    BEGIN:VCALENDAR
    VERSION:2.0
    BEGIN:VEVENT
    UID:lec-1@timeedit
    DTSTART;TZID=Europe/Stockholm:20261130T081500
    DTEND;TZID=Europe/Stockholm:20261130T100000
    RRULE:FREQ=WEEKLY;BYDAY=MO,WE;UNTIL=20261211T235959Z
    EXDATE;TZID=Europe/Stockholm:20261202T081500
    SUMMARY:DA101 Data Structures\, Lecture
    LOCATION:Room B12
    DESCRIPTION:Teacher: A. Smith\nBring
     your laptop
    END:VEVENT
    BEGIN:VEVENT
    UID:lab-7
    DTSTART:20261201T130000Z
    DTEND:20261201T150000Z
    SUMMARY:DA101 Lab
    END:VEVENT
    BEGIN:VEVENT
    UID:exam-1
    DTSTART;VALUE=DATE:20261215
    SUMMARY:DA101 Final exam
    END:VEVENT
    BEGIN:VEVENT
    UID:gone
    STATUS:CANCELLED
    DTSTART:20261203T090000Z
    SUMMARY:Cancelled seminar
    END:VEVENT
    END:VCALENDAR
  """.trimIndent()

  @Test
  fun calendarFeedIsReadWithZonesRepeatsAndExceptions() {
    val events = Ical.parse(feed, millis("2026-11-28"), millis("2027-01-31"), stockholm)
    val lectures = events.filter { it.uid == "lec-1@timeedit" }
    // Mon 30 Nov, (Wed 2 Dec excluded), Mon 7, Wed 9 Dec; nothing after UNTIL.
    assertEquals(listOf("2026-11-30", "2026-12-07", "2026-12-09"), lectures.map { it.date })
    assertEquals("08:15" to "10:00", lectures.first().startTime to lectures.first().endTime)
    assertEquals("DA101 Data Structures, Lecture", lectures.first().summary)
    assertEquals("Teacher: A. Smith\nBringyour laptop", lectures.first().description)
    // 13:00 UTC is 14:00 in Stockholm in December.
    assertEquals("14:00", events.first { it.uid == "lab-7" }.startTime)
    assertTrue(events.first { it.uid == "exam-1" }.allDay)
    assertTrue(events.none { it.uid == "gone" })
  }

  @Test
  fun calendarImportIsRepeatableAndFollowsChanges() = runBlocking<Unit> {
    withRepo { repo, db ->
      val window = millis("2026-11-28") to millis("2027-01-31")
      val events = Ical.parse(feed, window.first, window.second, stockholm)
      val first = repo.importCalendar("u", "https://uni.example/feed.ics", events, "2026-11-28")
      assertEquals(4, first.sessions) // three lectures and the lab
      assertEquals(1, first.tasks) // the all-day exam
      val again = repo.importCalendar("u", "https://uni.example/feed.ics", events, "2026-11-28")
      assertEquals("Already up to date", again.toString())

      // The lab moves an hour and one lecture disappears from the feed.
      val moved = feed.replace("20261201T130000Z", "20261201T140000Z").replace("20261201T150000Z", "20261201T160000Z")
        .replace("UNTIL=20261211T235959Z", "UNTIL=20261208T235959Z")
      val third = repo.importCalendar("u", "https://uni.example/feed.ics", Ical.parse(moved, window.first, window.second, stockholm), "2026-11-28")
      assertEquals(1, third.updated)
      assertEquals(1, third.removed)
      val sessions = db.studyPilotDao().getSessionsListForUser("u")
      assertEquals(3, sessions.size)
      assertTrue(sessions.all { !it.isAlarmEnabled })
      assertEquals("15:00", sessions.first { it.topic == "DA101 Lab" }.startTime)
    }
  }

  @Test
  fun canvasAndMoodleCoursesBecomeSubjectsTopicsAndTasks() = runBlocking<Unit> {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    fun route(path: String, body: () -> String) = server.createContext(path) { ex ->
      val bytes = body().toByteArray()
      ex.sendResponseHeaders(if (ex.requestHeaders.getFirst("Authorization") == "Bearer revoked") 401 else 200, bytes.size.toLong())
      ex.responseBody.use { it.write(bytes) }
    }
    route("/api/v1/courses") {
      """[{"id":7,"name":"Data Structures","course_code":"DA101","syllabus_body":"<p>Week 1: <b>arrays</b> and lists</p><ul><li>Week 2: trees</li></ul>"}]"""
    }
    route("/api/v1/courses/7/pages") { """[{"url":"heaps","title":"Heaps"}]""" }
    route("/api/v1/courses/7/pages/heaps") { """{"title":"Heaps","body":"<p>A binary heap keeps the smallest item at the root &amp; supports O(log n) insert.</p>"}""" }
    route("/api/v1/courses/7/assignments") {
      """[{"name":"Lab 3: Heaps","due_at":"2026-12-04T22:59:00Z"},{"name":"Midterm exam","due_at":"2026-12-10T08:00:00Z"},{"name":"Old lab","due_at":"2026-10-01T10:00:00Z"},{"name":"No date","due_at":null}]"""
    }
    route("/webservice/rest/server.php") {
      """{"userid":5}"""
    }
    server.start()
    try {
      val base = "http://127.0.0.1:${server.address.port}"
      val courses = CanvasSource(base, "token").courses()
      assertEquals(listOf("Syllabus", "Heaps"), courses.single().topics.map { it.title })
      assertEquals("Week 1: arrays and lists\n\n- Week 2: trees", courses.single().topics.first().text)
      withRepo { repo, db ->
        val result = repo.importCourses("u", courses, "2026-11-28")
        assertEquals(1, result.subjects)
        assertEquals(2, result.topics)
        assertEquals(2, result.tasks) // the past lab and the undated one are skipped
        val tasks = db.studyPilotDao().getTasksForUser("u").first()
        assertEquals("EXAM", tasks.first { it.title == "Midterm exam" }.type)
        assertEquals("Already up to date", repo.importCourses("u", courses, "2026-11-28").toString())
        // Removing the course takes its imported topics with it, and a skipped course isn't re-added.
        val subject = db.studyPilotDao().getSubjectsForUser("u").first().single()
        repo.deleteSubject(subject)
        assertTrue(db.studyPilotDao().getTopicsForUser("u").first().none { it.sourceType == "IMPORTED_LMS" })
        val again = repo.importCourses("u", courses, "2026-11-28", skip = setOf("data structures"))
        assertEquals(0, again.subjects)
        assertTrue(db.studyPilotDao().getSubjectsForUser("u").first().isEmpty())
      }
      // A refused token says so instead of failing silently.
      val refused = runCatching { CanvasSource("$base/profile/settings", "revoked").courses() }.exceptionOrNull()
      assertTrue(refused?.message?.contains("refused") == true)
      // Moodle reports its own errors as JSON with "exception".
      server.removeContext("/webservice/rest/server.php")
      route("/webservice/rest/server.php") { """{"exception":"moodle_exception","message":"Invalid token"}""" }
      val moodle = runCatching { MoodleSource(base, "t").courses() }.exceptionOrNull()
      assertEquals("Moodle: Invalid token", moodle?.message)
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun copiedPageAddressesAreTrimmedToTheSite() {
    assertEquals("https://canvas.vub.be", com.example.data.connect.LmsHttp.siteRoot("https://canvas.vub.be/profile/settings"))
    assertEquals("https://canvas.uni.edu", com.example.data.connect.LmsHttp.siteRoot("canvas.uni.edu/"))
    assertEquals("http://127.0.0.1:8080", com.example.data.connect.LmsHttp.siteRoot("http://127.0.0.1:8080/courses/7"))
    assertEquals("https://uni.edu/moodle", com.example.data.connect.LmsHttp.moodleRoot("https://uni.edu/moodle/login/index.php"))
    assertEquals("https://moodle.uni.edu", com.example.data.connect.LmsHttp.moodleRoot("moodle.uni.edu/my/"))
  }

  @Test
  fun htmlBecomesReadableText() {
    assertEquals("Intro\n\n- one\n- two & three", Html.toText("<h2>Intro</h2><ul><li>one</li><li>two &amp; three</li></ul><script>x()</script>"))
  }

  @Test
  fun collegeClassifierDetectsEventsRelevanceSubjectsAndFreeSlots() {
    assertEquals("HOLIDAY", AcademicClassifier.classifyCollegeEvent("Winter Break - No Classes", allDay = true))
    assertEquals("EXAM", AcademicClassifier.classifyCollegeEvent("CS301 Midterm Exam", allDay = false))
    assertEquals("ASSIGNMENT", AcademicClassifier.classifyCollegeEvent("Homework 2 Submission Deadline", allDay = false))
    assertEquals("LECTURE", AcademicClassifier.classifyCollegeEvent("Java Loop Break Lecture", allDay = false))

    val studyDoc = AcademicClassifier.classifyDocumentRelevance("CS301_Lecture_4_Routing.pdf", "Chapter 4: OSPF routing tables and link-state algorithms.")
    val newsDoc = AcademicClassifier.classifyDocumentRelevance("Computer_Science_News_Digest_2026.pdf", "By Staff Reporter. Subscribe to our newsletter for weekly tech industry news.")
    assertTrue(studyDoc.isImportant)
    assertTrue(!newsDoc.isImportant)

    val subjects = listOf(
      Subject(id = 1L, userId = "u", name = "Advanced IT Networks", code = "CS301", colorHex = "#5B6CFF"),
      Subject(id = 2L, userId = "u", name = "Web Technologies", code = "WT202", colorHex = "#2E9E6B")
    )
    val match = AcademicClassifier.detectSubjectForFile("Lecture_03_OSPF.pdf", "Routing protocols in CS301 networks", subjects)
    assertEquals(1L, match.subject?.id)

    val busy = listOf(
      TimetableSession(userId = "u", subjectId = 1L, subjectName = "Advanced IT Networks", topic = "Lecture", date = "2026-12-02", startTime = "09:00", endTime = "11:00", source = "COLLEGE_CANVAS", eventKind = "LECTURE")
    )
    val planned = AcademicClassifier.buildStudyPlanBlocksAroundCollege("u", "2026-12-02", busy, subjects, emptyList(), emptyList(), maxBlocks = 1)
    assertEquals(1, planned.size)
    // Must not overlap 09:00-11:00 lecture (+ 15 min buffer).
    assertTrue(planned.single().endTime <= "08:45" || planned.single().startTime >= "11:15")

    // Holiday skips planning unless urgent exam within 2 days.
    val holidayList = listOf(
      TimetableSession(userId = "u", subjectId = 0L, subjectName = "Holiday", topic = "Public Holiday", date = "2026-12-25", startTime = "", endTime = "", source = "COLLEGE_ICS", eventKind = "HOLIDAY")
    )
    assertTrue(AcademicClassifier.buildStudyPlanBlocksAroundCollege("u", "2026-12-25", holidayList, subjects, emptyList(), emptyList()).isEmpty())

    // Merging vs separating college timetable sessions
    val mixed = busy + TimetableSession(userId = "u", subjectId = 1L, subjectName = "Advanced IT Networks", topic = "My Revision", date = "2026-12-02", startTime = "16:00", endTime = "17:00", source = "PERSONAL")
    assertEquals(2, visibleTimetableSessions(mixed, mergeCollege = true).size)
    assertEquals(1, visibleTimetableSessions(mixed, mergeCollege = false).size)
    assertEquals(1, visibleTimetableSessions(mixed, mergeCollege = false, collegeOnly = true).size)
  }

  @Test
  fun calendarHolidayAndCanvasFilesAutoSortImportantVsUnimportant() = runBlocking<Unit> {
    val pdfStudy = tinyPdf("HTTP Request Response Architecture Lecture Notes and Problem Set")
    val pdfNews = tinyPdf("Weekly Tech Industry News Digest. Subscribe to our newsletter for more news.")
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    fun routeBytes(path: String, bytes: ByteArray) = server.createContext(path) { ex ->
      ex.sendResponseHeaders(200, bytes.size.toLong())
      ex.responseBody.use { it.write(bytes) }
    }
    routeBytes("/api/v1/courses", """[{"id":9,"name":"Web Technologies","course_code":"WT202","syllabus_body":"<p>HTTP Architecture</p><ul><li>REST APIs</li></ul>"}]""".toByteArray())
    routeBytes("/api/v1/calendar_events", """[{"id":11,"title":"WT202 Lecture 1","start_at":"2026-12-04T09:00:00Z","end_at":"2026-12-04T10:30:00Z","all_day":false,"location_name":"Hall A"},{"id":12,"title":"Winter Holiday Break","start_at":"2026-12-24","all_day":true}]""".toByteArray())
    server.start()
    val base = "http://127.0.0.1:${server.address.port}"
    routeBytes("/files/lecture.pdf", pdfStudy)
    routeBytes("/files/news.pdf", pdfNews)
    routeBytes("/api/v1/courses/9/files", """[{"id":501,"display_name":"WT202_Lecture_Architecture.pdf","content-type":"application/pdf","url":"$base/files/lecture.pdf","updated_at":"2026-11-30T10:00:00Z","size":${pdfStudy.size}},{"id":502,"display_name":"Web_Tech_News_Newsletter.pdf","content-type":"application/pdf","url":"$base/files/news.pdf","updated_at":"2026-11-30T10:00:00Z","size":${pdfNews.size}}]""".toByteArray())

    val saveDir = kotlin.io.path.createTempDirectory("lms-files").toFile()
    try {
      withRepo { repo, db ->
        // Calendar holiday import
        val calFeed = """
          BEGIN:VCALENDAR
          VERSION:2.0
          BEGIN:VEVENT
          UID:hol-1
          DTSTART;VALUE=DATE:20261225
          SUMMARY:Christmas Public Holiday
          END:VEVENT
          END:VCALENDAR
        """.trimIndent()
        val holEvents = Ical.parse(calFeed, millis("2026-12-01"), millis("2026-12-31"), stockholm)
        val calSummary = repo.importCalendar("u", "https://uni.example/hol.ics", holEvents, "2026-12-01")
        assertEquals(1, calSummary.sessions)
        val calSessions = db.studyPilotDao().getSessionsListForUser("u")
        assertEquals("HOLIDAY", calSessions.single().eventKind)

        // Canvas sync: calendar events + auto-filtered files
        val courses = CanvasSource(base, "tok").courses()
        val summary = repo.importCourses("u", courses, "2026-12-01", saveDir = saveDir, sourceLabel = "Canvas")
        assertEquals(1, summary.filesImportant)
        assertEquals(1, summary.filesSkipped)

        val docs = db.studyPilotDao().getCourseDocumentsForUser("u").first()
        val imp = docs.first { it.title == "WT202_Lecture_Architecture.pdf" }
        val unimp = docs.first { it.title == "Web_Tech_News_Newsletter.pdf" }
        assertTrue(imp.isImportant && imp.useForStudy)
        assertTrue(!unimp.isImportant && !unimp.useForStudy && unimp.quizStatus == "skipped_unimportant")

        // Skipping Unimportant saves scan work: scanDocument refuses while Unimportant
        assertTrue(!repo.scanDocument("u", unimp.id))

        // Transferring Unimportant -> Important marks it eligible & queued for scanning
        repo.moveDocumentToImportant(unimp.id)
        val promoted = db.studyPilotDao().getCourseDocument(unimp.id)!!
        assertTrue(promoted.isImportant && promoted.useForStudy && promoted.quizStatus == "queued_ocr")

        // Batch auto-import sorts by subject and filters news automatically
        val batchRes = repo.autoImportDocuments(
          userId = "u",
          files = listOf(
            PlatformActions.PickedFile("WT202_REST_Tutorial.pdf", pdfStudy),
            PlatformActions.PickedFile("Campus_Club_Flyer_Poster.pdf", pdfNews)
          ),
          saveDir = saveDir
        )
        assertEquals(1, batchRes.importantCount)
        assertEquals(1, batchRes.unimportantCount)
        assertEquals(1, batchRes.bySubject["Web Technologies"])
        assertEquals(1, repo.deleteUnimportantDocuments("u"))

        // Memory auto-updates from connected Canvas course topics without duplicates on re-sync
        val memConcepts = db.studyPilotDao().getExtractedConceptsForUser("u").first()
        assertTrue(memConcepts.any { it.subjectName == "Web Technologies" && it.conceptName == "Syllabus" && it.sourceChatId == 0L })

        // Subject label helper avoids truncated duplicate codes like "Web Technologies - 0: Web Technologies - 009155"
        assertEquals("Web Technologies - 009155", formatSubjectLabel("Web Technologies - 009155", "Web Technologies - 0"))

        // 1-Month and 1-Week calendar grid helpers
        val novCells = buildMonthGridCells("2026-11-30")
        assertTrue(novCells.size % 7 == 0 && novCells.filterNotNull().size == 30)
        assertEquals(30, monthDatesFor("2026-11-30").size)
        assertEquals(7, weekOf("2026-11-30").size)
      }

      // Canvas HTML timetable tables inside course pages (/pages/calendar) with dd/MM/yyyy dates extract as LECTUREs
      val tableServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      fun tblRoute(path: String, json: String) = tableServer.createContext(path) { ex ->
        val b = json.toByteArray()
        ex.sendResponseHeaders(200, b.size.toLong())
        ex.responseBody.use { it.write(b) }
      }
      tblRoute("/api/v1/courses", """[{"id":48445,"name":"Advanced IT Networks","course_code":"48445","syllabus_body":""}]""")
      tblRoute("/api/v1/courses/48445/pages", """[{"url":"calendar","title":"Calendar: Advanced IT Networks"}]""")
      tblRoute(
        "/api/v1/courses/48445/pages/calendar",
        """{"title":"Calendar: Advanced IT Networks","body":"<p>Lesson overview students - 1st semester</p><table><tr><th>Week</th><th>Date/Hour</th><th>Location</th><th>Description</th></tr><tr><td>4</td><td>05/10/2026<br>13:00-17:00</td><td>Campus<br>E.0.04</td><td>Concepts: Networking fundamentals.<br>Practical exercises: Wireless Sensor Networks.</td></tr><tr><td>5</td><td>12/10/2026<br>13:00-17:00</td><td>Campus<br>E.0.04</td><td>Concepts: Communication theory.</td></tr></table>"}"""
      )
      tableServer.start()
      try {
        val tblBase = "http://127.0.0.1:${tableServer.address.port}"
        val tblCourses = CanvasSource(tblBase, "tok").courses()
        val lectures = tblCourses.single().events.filter { it.kind == "LECTURE" }
        assertEquals(2, lectures.size)
        assertEquals("2026-10-05", lectures[0].date)
        assertEquals("13:00", lectures[0].startTime)
        assertEquals("17:00", lectures[0].endTime)
        assertEquals("Campus E.0.04", lectures[0].location)
        assertTrue(lectures[0].title.contains("Networking fundamentals"))

        withRepo { tblRepo, tblDb ->
          tblRepo.importCourses("u2", tblCourses, "2026-11-30", sourceLabel = "Canvas")
          val importedSessions = tblDb.studyPilotDao().getSessionsListForUser("u2").filter { it.eventKind == "LECTURE" }
          assertEquals(2, importedSessions.size)
        }
      } finally {
        tableServer.stop(0)
      }
    } finally {
      server.stop(0)
      saveDir.deleteRecursively()
    }
  }

  @Test
  fun multiFormatTimetableUploadUpdatesCollegeCalendarAndCanvasChangesOverrideCleanly() = runBlocking<Unit> {
    val docxTimetable = zipEntries(
      "word/document.xml" to """
        <w:document><w:body>
          <w:tbl>
            <w:tr><w:tc><w:p><w:r><w:t>Date</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Location</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Description</w:t></w:r></w:p></w:tc></w:tr>
            <w:tr><w:tc><w:p><w:r><w:t>08/12/2026 13:00-17:00</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Campus E.0.04</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Routing Lecture</w:t></w:r></w:p></w:tc></w:tr>
          </w:tbl>
        </w:body></w:document>
      """.trimIndent()
    )
    val xlsxTimetable = zipEntries(
      "xl/sharedStrings.xml" to "<sst><si><t>Date</t></si><si><t>Hour</t></si><si><t>Location</t></si><si><t>Description</t></si><si><t>15/12/2026</t></si><si><t>09:00-11:00</t></si><si><t>Hall B1</t></si><si><t>Networks Final Exam</t></si></sst>",
      "xl/workbook.xml" to """<workbook><sheets><sheet name="Exams" r:id="rId1"/></sheets></workbook>""",
      "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
      "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="s"><v>0</v></c><c t="s"><v>1</v></c><c t="s"><v>2</v></c><c t="s"><v>3</v></c></row><row><c t="s"><v>4</v></c><c t="s"><v>5</v></c><c t="s"><v>6</v></c><c t="s"><v>7</v></c></row></sheetData></worksheet>"""
    )
    val csvTimetable = "Date,Time,Location,Description\n2026-12-24,All day,Campus,Christmas Public Holiday\n".toByteArray()

    withRepo { repo, db ->
      repo.addSubject("Advanced IT Networks", "NET101", "#5B6CFF", "u")
      val up = repo.importTimetableDocuments(
        userId = "u",
        files = listOf(
          PlatformActions.PickedFile("Advanced_IT_Networks_Schedule.docx", docxTimetable),
          PlatformActions.PickedFile("Networks_Exam_Dates.xlsx", xlsxTimetable),
          PlatformActions.PickedFile("Holiday_Calendar.csv", csvTimetable)
        ),
        today = "2026-12-01"
      )
      assertEquals(3, up.filesProcessed)
      assertEquals(3, up.sessionsAdded)
      assertEquals(1, up.tasksAdded) // Final Exam on 2026-12-15

      val beforeCanvas = db.studyPilotDao().getSessionsListForUser("u")
      val uploadedLecture = beforeCanvas.first { it.date == "2026-12-08" }
      assertEquals("COLLEGE_UPLOAD", uploadedLecture.source)
      assertEquals("13:00", uploadedLecture.startTime)
      assertEquals("Campus E.0.04", uploadedLecture.location)

      // Now Canvas pushes a room & time change for that same lecture on 2026-12-08
      val updatedCanvasCourse = com.example.data.connect.LmsCourse(
        name = "Advanced IT Networks",
        code = "NET101",
        topics = emptyList(),
        assignments = emptyList(),
        events = listOf(
          com.example.data.connect.LmsCalendarItem(
            // An announcement: a live change, which moves the timetable's class.
            uid = "canvas:99:ann:0:txt:1:2026-12-08",
            title = "Routing Lecture",
            kind = "LECTURE",
            date = "2026-12-08",
            startTime = "14:00",
            endTime = "18:00",
            location = "Room D.2.01"
          )
        )
      )
      val syncRes = repo.importCourses("u", listOf(updatedCanvasCourse), "2026-12-01", sourceLabel = "Canvas")
      assertEquals(0, syncRes.sessions)

      // The timetable was given, so it alone sets class dates and times: Canvas adds no class and
      // doesn't move this one; at most it names it.
      val afterCanvas = db.studyPilotDao().getSessionsListForUser("u").filter { it.date == "2026-12-08" }
      assertEquals(1, afterCanvas.size)
      assertEquals("13:00", afterCanvas.single().startTime)
      assertEquals("Campus E.0.04", afterCanvas.single().location)
      assertEquals("COLLEGE_UPLOAD", afterCanvas.single().source)
    }
  }

  @Test
  fun timeEditCsvWithDutchHeadersQuotesAndEmptyCellsImportsCleanly() = runBlocking<Unit> {
    val timeEditCsv = """
      ,,,,,,,,,,,,,
      TimeEdit,,,,,,,,,,,,,
      tt2,,,,,,,,,,,,,
      "Amitesh Yogesh, Yadav Amitesh Yogesh + Amitesh Yogesh, Yadav",,,,,,,,,,,,,
      14-09-2026 - 19-12-2026 ,,,,,,,,,,,,,
      Week,Weekdag,Start datum,Starttijd,Eind datum,Eindtijd,Titel,Vak,Studentgroep,Activiteitstype,Lokaal,Docent,Roosteraar -> Docent & Student,URL
      WK2,Maandag,21-09-2026,09:00,21-09-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,P2.0.01,De Cruz Lesley,,
      WK2,Dinsdag,22-09-2026,13:00,22-09-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
      WK4,Maandag,05-10-2026,13:00,05-10-2026,17:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
      WK13,Donderdag,10-12-2026,13:00,10-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
      https://cloud.timeedit.net/be_vub/web/student/example.html,,,,,,,,,,,,,
    """.trimIndent()

    withRepo { repo, db ->
      repo.addSubject("Web Technologies", "WT", "#0EA5E9", "u")
      val res = repo.importTimetableText("u", timeEditCsv, sourceName = "tt2", today = "2026-12-01")
      assertEquals(1, res.filesProcessed)
      assertEquals(4, res.sessionsAdded)

      val sessions = db.studyPilotDao().getSessionsListForUser("u").sortedBy { it.date }
      // Metadata banner line "14-09-2026 - 19-12-2026" must NOT produce a fake event
      assertTrue(sessions.none { it.date == "2026-09-14" })

      val java = sessions.first { it.date == "2026-09-21" }
      assertEquals("Programming in Java", java.subjectName)
      assertEquals("09:00", java.startTime)
      assertEquals("12:00", java.endTime)
      assertEquals("P2.0.01", java.location)
      assertTrue(java.topic.contains("Hoorcollege"))
      assertTrue(!java.topic.contains("studentgroup_"))

      val web = sessions.first { it.date == "2026-09-22" }
      assertEquals("Web Technologies", web.subjectName)
      assertEquals("13:00", web.startTime)
      assertEquals("15:00", web.endTime)
      assertEquals("G.1.53", web.location)

      val net = sessions.first { it.date == "2026-10-05" }
      assertEquals("Advanced IT Networks", net.subjectName)
      assertEquals("13:00", net.startTime)
      assertEquals("17:00", net.endTime)
      assertEquals("E.0.04", net.location)

      val cs = sessions.first { it.date == "2026-12-10" }
      assertEquals("Computer Systems", cs.subjectName)
      assertEquals("13:00", cs.startTime)
      assertEquals("15:00", cs.endTime)
      assertEquals("G.1.53", cs.location)
    }
  }

  @Test
  fun utf16CsvXlsxSerialDatesAndLegacyXlsTimetablesImportCleanly() = runBlocking<Unit> {
    val utf16Body = "Week,Start datum,Starttijd,Eindtijd,Vak,Activiteitstype,Lokaal\nWK2,21-09-2026,09:00,12:00,Programming in Java (2627),Hoorcollege,P2.0.01\n"
    val utf16CsvBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16Body.toByteArray(Charsets.UTF_16LE)

    // Excel 1900 serial: 46287 = 2026-09-22, 0.5416666667 = 13:00, 0.625 = 15:00
    val xlsxSerial = zipEntries(
      "xl/styles.xml" to """
        <styleSheet>
          <cellXfs count="3">
            <xf numFmtId="0"/>
            <xf numFmtId="14"/>
            <xf numFmtId="20"/>
          </cellXfs>
        </styleSheet>
      """.trimIndent(),
      "xl/sharedStrings.xml" to "<sst><si><t>Start datum</t></si><si><t>Starttijd</t></si><si><t>Eindtijd</t></si><si><t>Vak</t></si><si><t>Lokaal</t></si><si><t>Web Technologies</t></si><si><t>G.1.53</t></si></sst>",
      "xl/workbook.xml" to """<workbook><sheets><sheet name="TimeEdit" r:id="rId1"/></sheets></workbook>""",
      "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
      "xl/worksheets/sheet1.xml" to """
        <worksheet><sheetData>
          <row>
            <c r="A1" t="s"><v>0</v></c>
            <c r="B1" t="s"><v>1</v></c>
            <c r="C1" t="s"><v>2</v></c>
            <c r="D1" t="s"><v>3</v></c>
            <c r="E1" t="s"><v>4</v></c>
          </row>
          <row>
            <c r="A2" s="1"><v>46287</v></c>
            <c r="B2" s="2"><v>0.5416666667</v></c>
            <c r="C2" s="2"><v>0.625</v></c>
            <c r="D2" t="s"><v>5</v></c>
            <c r="E2" t="s"><v>6</v></c>
          </row>
        </sheetData></worksheet>
      """.trimIndent()
    )

    val xmlSpreadsheetXls = """
      <?xml version="1.0"?>
      <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet" xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
        <Worksheet ss:Name="Schedule">
          <Table>
            <Row><Cell><Data ss:Type="String">Start datum</Data></Cell><Cell><Data ss:Type="String">Starttijd</Data></Cell><Cell><Data ss:Type="String">Eindtijd</Data></Cell><Cell><Data ss:Type="String">Vak</Data></Cell><Cell><Data ss:Type="String">Lokaal</Data></Cell></Row>
            <Row><Cell><Data ss:Type="String">25-09-2026</Data></Cell><Cell><Data ss:Type="String">09:00</Data></Cell><Cell><Data ss:Type="String">12:00</Data></Cell><Cell><Data ss:Type="String">Scripting Languages</Data></Cell><Cell><Data ss:Type="String">K.2.55</Data></Cell></Row>
          </Table>
        </Worksheet>
      </Workbook>
    """.trimIndent().toByteArray()

    withRepo { repo, db ->
      val res = repo.importTimetableDocuments(
        userId = "u",
        files = listOf(
          PlatformActions.PickedFile("timeedit_unicode.csv", utf16CsvBytes),
          PlatformActions.PickedFile("timeedit_serials.xlsx", xlsxSerial),
          PlatformActions.PickedFile("timeedit_export.xls", xmlSpreadsheetXls)
        ),
        today = "2026-09-01"
      )
      assertEquals(3, res.filesProcessed)
      assertEquals(3, res.sessionsAdded)

      val sessions = db.studyPilotDao().getSessionsListForUser("u")
      val s1 = sessions.first { it.date == "2026-09-21" }
      assertEquals("Programming in Java", s1.subjectName)
      assertEquals("09:00", s1.startTime)
      assertEquals("12:00", s1.endTime)
      assertEquals("P2.0.01", s1.location)

      val s2 = sessions.first { it.date == "2026-09-22" }
      assertEquals("Web Technologies", s2.subjectName)
      assertEquals("13:00", s2.startTime)
      assertEquals("15:00", s2.endTime)
      assertEquals("G.1.53", s2.location)

      val s3 = sessions.first { it.date == "2026-09-25" }
      assertEquals("Scripting Languages", s3.subjectName)
      assertEquals("09:00", s3.startTime)
      assertEquals("12:00", s3.endTime)
      assertEquals("K.2.55", s3.location)
    }
  }

  @Test
  fun fullVerbatimTimeEdit76LineCsvImportsAll65Lectures() = runBlocking<Unit> {
    val fullCsv = """
,,,,,,,,,,,,,
TimeEdit,,,,,,,,,,,,,
tt2,,,,,,,,,,,,,
"Amitesh Yogesh, Yadav Amitesh Yogesh + Amitesh Yogesh, Yadav",,,,,,,,,,,,,
14-09-2026 - 19-12-2026 ,,,,,,,,,,,,,
Week,Weekdag,Start datum,Starttijd,Eind datum,Eindtijd,Titel,Vak,Studentgroep,Activiteitstype,Lokaal,Docent,Roosteraar -> Docent & Student,URL
WK2,Maandag,21-09-2026,09:00,21-09-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,P2.0.01,De Cruz Lesley,,
WK2,Dinsdag,22-09-2026,13:00,22-09-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK2,Vrijdag,25-09-2026,09:00,25-09-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK3,Maandag,28-09-2026,09:00,28-09-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,P2.0.01,De Cruz Lesley,,
WK3,Dinsdag,29-09-2026,13:00,29-09-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK3,Woensdag,30-09-2026,11:00,30-09-2026,13:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.6.52,"Schelkens Peter, Temmermans Frederik",,
WK3,Vrijdag,02-10-2026,09:00,02-10-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK4,Maandag,05-10-2026,09:00,05-10-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,i.2.02,De Cruz Lesley,,
WK4,Maandag,05-10-2026,13:00,05-10-2026,17:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK4,Dinsdag,06-10-2026,09:00,06-10-2026,10:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,i.1.08,De Cruz Lesley,,
WK4,Woensdag,07-10-2026,11:00,07-10-2026,13:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.6.52,"Schelkens Peter, Temmermans Frederik",,
WK4,Donderdag,08-10-2026,14:00,08-10-2026,16:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,E.0.06,Signer Beat,,
WK4,Vrijdag,09-10-2026,09:00,09-10-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK5,Maandag,12-10-2026,09:00,12-10-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,i.1.07,De Cruz Lesley,,
WK5,Maandag,12-10-2026,13:00,12-10-2026,17:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK5,Dinsdag,13-10-2026,13:00,13-10-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK5,Donderdag,15-10-2026,14:00,15-10-2026,16:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",E.0.06,"Schelkens Peter, Temmermans Frederik",,
WK5,Vrijdag,16-10-2026,09:00,16-10-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK6,Maandag,19-10-2026,13:00,19-10-2026,17:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK6,Dinsdag,20-10-2026,10:00,20-10-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK6,Dinsdag,20-10-2026,13:00,20-10-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK6,Woensdag,21-10-2026,11:00,21-10-2026,13:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.6.52,"Schelkens Peter, Temmermans Frederik",,
WK6,Vrijdag,23-10-2026,09:00,23-10-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK7,Maandag,26-10-2026,09:00,26-10-2026,12:00,,Programming in Java (2627),studentgroup_2627_4023571DNR_algemeen,Hoorcollege,K.2.55,De Cruz Lesley,,
WK7,Maandag,26-10-2026,13:00,26-10-2026,17:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK7,Dinsdag,27-10-2026,10:00,27-10-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK7,Dinsdag,27-10-2026,13:00,27-10-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,D.0.07,Signer Beat,,
WK7,Woensdag,28-10-2026,11:00,28-10-2026,13:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.6.52,"Schelkens Peter, Temmermans Frederik",,
WK7,Vrijdag,30-10-2026,09:00,30-10-2026,12:00,,Scripting Languages (2627),studentgroup_2627_4013765EER_algemeen,Hoorcollege,K.2.55,Cornelis Bruno,,
WK8,Dinsdag,03-11-2026,08:00,03-11-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK8,Dinsdag,03-11-2026,10:00,03-11-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK8,Dinsdag,03-11-2026,13:00,03-11-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK8,Woensdag,04-11-2026,08:00,04-11-2026,12:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK8,Donderdag,05-11-2026,13:00,05-11-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
WK8,Vrijdag,06-11-2026,09:00,06-11-2026,11:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.3.06,"Jansen Bart, Omelina Lubos",,
WK9,Maandag,09-11-2026,16:00,09-11-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK9,Dinsdag,10-11-2026,08:00,10-11-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK9,Dinsdag,10-11-2026,10:00,10-11-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK9,Dinsdag,10-11-2026,13:00,10-11-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK9,Donderdag,12-11-2026,13:00,12-11-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
WK9,Vrijdag,13-11-2026,09:00,13-11-2026,11:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.3.06,"Jansen Bart, Omelina Lubos",,
WK10,Maandag,16-11-2026,16:00,16-11-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK10,Dinsdag,17-11-2026,08:00,17-11-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK10,Dinsdag,17-11-2026,10:00,17-11-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK10,Dinsdag,17-11-2026,13:00,17-11-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK10,Woensdag,18-11-2026,08:00,18-11-2026,12:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,E.0.04,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK11,Maandag,23-11-2026,16:00,23-11-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK11,Dinsdag,24-11-2026,08:00,24-11-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK11,Dinsdag,24-11-2026,10:00,24-11-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK11,Dinsdag,24-11-2026,13:00,24-11-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,D.0.07,Signer Beat,,
WK11,Woensdag,25-11-2026,08:00,25-11-2026,12:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Werkcollege,E.2.12,Lataire John,,
WK11,Woensdag,25-11-2026,13:00,25-11-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",i.1.03,"Schelkens Peter, Temmermans Frederik",,
WK11,Donderdag,26-11-2026,08:00,26-11-2026,12:00,,Advanced IT Networks (2627),studentgroup_2627_4020724ENR_algemeen,Werkcollege,i.0.02,"Deac Diana, Steenhaut Kris, Thielemans Steffen",,
WK11,Donderdag,26-11-2026,13:00,26-11-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
WK11,Vrijdag,27-11-2026,09:00,27-11-2026,11:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.3.06,"Jansen Bart, Omelina Lubos",,
WK12,Maandag,30-11-2026,16:00,30-11-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK12,Dinsdag,01-12-2026,08:00,01-12-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK12,Dinsdag,01-12-2026,10:00,01-12-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK12,Dinsdag,01-12-2026,13:00,01-12-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,E.0.10,Signer Beat,,
WK12,Woensdag,02-12-2026,08:00,02-12-2026,12:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Werkcollege,E.2.12,Lataire John,,
WK12,Woensdag,02-12-2026,13:00,02-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",i.1.03,"Schelkens Peter, Temmermans Frederik",,
WK12,Donderdag,03-12-2026,13:00,03-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
WK12,Vrijdag,04-12-2026,09:00,04-12-2026,11:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.3.06,"Jansen Bart, Omelina Lubos",,
WK13,Maandag,07-12-2026,16:00,07-12-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK13,Dinsdag,08-12-2026,08:00,08-12-2026,10:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Hoorcollege,E.0.04,"Jacobs Valéry Ann, Lataire John, Van Den Bossche Peter",,
WK13,Dinsdag,08-12-2026,10:00,08-12-2026,12:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.2.23,"Jansen Bart, Omelina Lubos",,
WK13,Dinsdag,08-12-2026,13:00,08-12-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,D.0.07,Signer Beat,,
WK13,Woensdag,09-12-2026,08:00,09-12-2026,12:00,,"Navigation and Intelligent Vehicles (2627), Vehicle Electronics (2627)","studentgroup_2627_4016376ENR_algemeen, studentgroup_2627_4019818ENR_algemeen",Werkcollege,E.2.12,Lataire John,,
WK13,Woensdag,09-12-2026,13:00,09-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",i.1.03,"Schelkens Peter, Temmermans Frederik",,
WK13,Donderdag,10-12-2026,13:00,10-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
WK13,Vrijdag,11-12-2026,09:00,11-12-2026,11:00,,"Algorithms and Data Structures (2627), Niet-numerieke algoritmen (2627)","studentgroup_2627_1019188BNR_algemeen, studentgroup_2627_4013759ENR_algemeen",Hoorcollege,D.3.06,"Jansen Bart, Omelina Lubos",,
WK14,Maandag,14-12-2026,16:00,14-12-2026,18:00,,Operating Systems and Security (2627),studentgroup_2627_4024355ENR_algemeen,Hoorcollege,D.2.10,da Silva Gomes Bruno Tiago,,
WK14,Dinsdag,15-12-2026,13:00,15-12-2026,15:00,,"Web Technologies (2627), Web Technologies (2627)","studentgroup_2627_1019888BNR_algemeen, studentgroup_2627_4019862ANR_algemeen",Hoorcollege,G.1.53,Signer Beat,,
WK14,Woensdag,16-12-2026,13:00,16-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",i.1.03,"Schelkens Peter, Temmermans Frederik",,
WK14,Donderdag,17-12-2026,13:00,17-12-2026,15:00,,Computer Systems (2627),studentgroup_2627_4004876EER_algemeen,"Hoorcollege, Werkcollege",G.1.53,"Schelkens Peter, Temmermans Frederik",,
,,,,,,,,,,,,,
,,,,,,,,,,,,,
,,,,,,,,,,,,,
,,,,,,,,,,,,,
https://cloud.timeedit.net/be_vub/web/student/ri1Y6345W07Z3WQ396786463515056810XvXyY7QZ47Q506545f0ZbfAoQZQy0ZZQQlZyZ3oZ80QbqyQ0byuuoQ4QZuZ7g5by0rcn4cQcc6.html,,,,,,,,,,,,,
    """.trimIndent()

    withRepo { repo, db ->
      val res = repo.importTimetableText("u", fullCsv, sourceName = "TimeEdit_tt2", today = "2026-12-02")
      assertEquals(1, res.filesProcessed)
      assertTrue(res.sessionsAdded >= 70, "Expected all TimeEdit rows imported, got ${res.sessionsAdded}")
      val dec = db.studyPilotDao().getSessionsListForUser("u").filter { it.date.startsWith("2026-12") }
      assertTrue(dec.size >= 15, "Expected December classes on preview calendar, got ${dec.size}")
    }
  }

  private fun zipEntries(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().use { out ->
    ZipOutputStream(out).use { z ->
      for ((name, content) in entries) {
        z.putNextEntry(ZipEntry(name))
        z.write(content.toByteArray())
        z.closeEntry()
      }
    }
    out.toByteArray()
  }

  private fun tinyPdf(text: String): ByteArray = ByteArrayOutputStream().use { out ->
    PDDocument().use { doc ->
      val page = PDPage()
      doc.addPage(page)
      PDPageContentStream(doc, page).use { cs ->
        cs.beginText()
        cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
        cs.newLineAtOffset(50f, 700f)
        cs.showText(text)
        cs.endText()
      }
      doc.save(out)
    }
    out.toByteArray()
  }

  private suspend fun withRepo(block: suspend (StudyPilotRepository, AppDatabase) -> Unit) {
    val file = File.createTempFile("connections", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    try {
      block(StudyPilotRepository(db.studyPilotDao()), db)
    } finally {
      db.close(); file.delete()
    }
  }
}
