package com.example.data.connect

import com.example.data.model.StudyTask
import com.example.data.model.StudyTopic
import com.example.data.model.Subject
import com.example.data.model.TimetableSession
import com.example.ui.orbit.blocksOn
import com.example.ui.orbit.timeOf
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Automated academic classification & scheduling utilities:
 * 1. Categorizes college calendar/LMS events into HOLIDAY, EXAM, ASSIGNMENT, LECTURE, or EVENT.
 * 2. Filters study-relevant files (Important) vs non-study clutter/news (Unimportant) without OCR/LLM cost.
 * 3. Detects which Subject a document belongs to from filename, metadata, and header text peek.
 * 4. Builds conflict-free personal study blocks around college lectures, exams, deadlines, and holidays.
 */
object AcademicClassifier {

  data class RelevanceDecision(val isImportant: Boolean, val reason: String)
  data class SubjectMatch(val subject: Subject?, val subjectName: String, val score: Int)

  private val HOLIDAY_REGEX = Regex(
    "(?i)\\b(public holiday|national holiday|bank holiday|university closed|campus closed|school closed|no classes|classes cancel+ed|class cancel+ed|semester break|mid[- ]?semester break|spring break|winter break|autumn break|summer break|reading week|study break|vacation|recess|holiday|vakantie|feestdag|lesvrij|kerstvakantie|paasvakantie|herfstvakantie|krokusvakantie|thanksgiving|christmas|easter|good friday|eid|diwali|hanukkah|new year'?s)\\b"
  )
  private val EXAM_REGEX = Regex(
    "(?i)\\b(final exam|mid[- ]?term|midterm|exam|examen|herexamen|viva|oral test|practical test|lab exam|tenta|tentamen|deeltest|toets|proctored|assessment test|quiz)\\b"
  )
  private val ASSIGNMENT_REGEX = Regex(
    "(?i)\\b(assignment|submission|submit|deadline|due date|homework|coursework|deliverable|lab report|project due|turn[- ]?in|hand[- ]?in|essay due|report due|opdracht|inleveren|indienen|verslag|taak)\\b"
  )
  private val LECTURE_REGEX = Regex(
    "(?i)\\b(lecture|class|seminar|tutorial|lab session|laboratory|workshop|recitation|colloquium|practical|studio|session|hoorcollege|werkcollege|oefenzitting|practicum|college|week\\s+\\d+)\\b"
  )
  private val CODE_REGEX = Regex("\\b[A-Z]{2,5}[- ]?\\d{3,4}\\b")

  /** Classifies a calendar or LMS event into HOLIDAY, EXAM, ASSIGNMENT, LECTURE, or EVENT. */
  fun classifyCollegeEvent(
    summary: String,
    description: String = "",
    allDay: Boolean = false,
    explicitKind: String? = null
  ): String {
    if (!explicitKind.isNullOrBlank()) {
      return explicitKind.uppercase()
    }
    val combined = "$summary\n$description"
    return when {
      // Guard technical terms like "loop break" or "break-even" in CS classes
      HOLIDAY_REGEX.containsMatchIn(summary) ||
        (allDay && HOLIDAY_REGEX.containsMatchIn(combined)) ||
        (HOLIDAY_REGEX.containsMatchIn(description) && !LECTURE_REGEX.containsMatchIn(summary)) -> "HOLIDAY"
      EXAM_REGEX.containsMatchIn(summary) -> "EXAM"
      ASSIGNMENT_REGEX.containsMatchIn(summary) || ASSIGNMENT_REGEX.containsMatchIn(description) -> "ASSIGNMENT"
      LECTURE_REGEX.containsMatchIn(summary) || CODE_REGEX.containsMatchIn(summary) -> "LECTURE"
      !allDay -> "LECTURE"
      else -> "EVENT"
    }
  }

  private val NEWS_TITLE_REGEX = Regex(
    "(?i)\\b(news|newsletter|breaking|press[- ]?release|daily[- ]?(brief|digest|update)|weekly[- ]?(digest|roundup|update)|gazette|newspaper|magazine|editorial|opinion|blog[- ]?post|tech[- ]?news|world[- ]?news|campus[- ]?news|industry[- ]?(news|report|update)|media[- ]?release|headline|bulletins?|circular|event[- ]?flyer|flyer|poster|brochure|career[- ]?fair|job[- ]?fair|internship[- ]?fair|cafeteria|dining[- ]?menu|parking[- ]?permit|housing[- ]?guide|tuition|invoice|fee[- ]?receipt|policy[- ]?update|club[- ]?invite|hackathon[- ]?flyer|webinar[- ]?invite|party|concert|sports[- ]?schedule)\\b"
  )
  private val NEWS_BODY_REGEX = Regex(
    "(?i)\\b(subscribe to our newsletter|by staff reporter|reuters|associated press|press release|breaking news|read more at|unsubscribe|follow us on|marketing@|ticket price|open to all students.*free pizza|rsvp now)\\b"
  )
  private val STUDY_STRONG_REGEX = Regex(
    "(?i)\\b(lecture|slides?|chapter|unit\\s+\\d+|module\\s+\\d+|week\\s+\\d+|syllabus|curriculum|tutorial|lab\\s*(manual|sheet|exercise|\\d+)|worksheet|problem[- ]?set|homework|assignment|mid[- ]?term|final\\s*exam|past[- ]?paper|solution|answer[- ]?key|cheat[- ]?sheet|study[- ]?guide|theorem|proof|algorithm|pseudocode|architecture|protocol|learning objectives?|table of contents)\\b"
  )

  /**
   * Fast pre-scan relevance classifier: distinguishes study material belonging to coursework
   * from non-study clutter such as subject-related news articles, newsletters, or campus flyers.
   * Runs purely on filename, LMS context, and a light first-page text peek (zero OCR/LLM cost).
   */
  fun classifyDocumentRelevance(
    fileName: String,
    sampleText: String,
    sourceContext: String = ""
  ): RelevanceDecision {
    val name = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
    val headText = sampleText.take(2_500)
    val newsInName = NEWS_TITLE_REGEX.findAll(name).count()
    val newsInContext = NEWS_TITLE_REGEX.findAll(sourceContext).count()
    val newsInBody = NEWS_BODY_REGEX.findAll(headText).count() +
      (if (Regex("(?i)\\b(news|newsletter|press release|breaking)\\b").containsMatchIn(headText.take(400))) 1 else 0)

    val studyInName = STUDY_STRONG_REGEX.findAll(name).count()
    val studyInBody = STUDY_STRONG_REGEX.findAll(headText).count()

    val isLmsMaterial = sourceContext.contains("module", true) ||
      sourceContext.contains("syllabus", true) ||
      sourceContext.contains("coursework", true) ||
      sourceContext.contains("lecture", true)

    val negativeScore = newsInName * 4 + newsInContext * 2 + newsInBody * 3
    val positiveScore = studyInName * 4 + studyInBody * 2 + (if (isLmsMaterial) 2 else 0)

    if (negativeScore > 0 && negativeScore >= positiveScore && studyInName == 0) {
      val label = when {
        Regex("(?i)news|newsletter|magazine|gazette|press|digest|blog").containsMatchIn("$name $sourceContext $headText") ->
          "Filtered out: looks like news / article digest"
        Regex("(?i)flyer|poster|club|fair|party|concert|webinar|invite").containsMatchIn("$name $sourceContext $headText") ->
          "Filtered out: campus notice / event flyer"
        else -> "Filtered out: non-study / administrative document"
      }
      return RelevanceDecision(isImportant = false, reason = label)
    }

    val reason = when {
      studyInName > 0 || studyInBody > 0 -> "Study material detected automatically"
      isLmsMaterial -> "Imported from course materials"
      else -> "Course study file"
    }
    return RelevanceDecision(isImportant = true, reason = reason)
  }

  private val STOPWORDS = setOf(
    "the", "and", "for", "with", "from", "into", "about", "that", "this", "notes", "lecture",
    "slides", "pdf", "pptx", "docx", "xlsx", "week", "part", "chapter", "unit", "module",
    "course", "class", "introduction", "intro", "fundamentals", "principles", "basics", "advanced",
    "studies", "general", "file", "document", "scan", "final", "copy", "v1", "v2"
  )

  private fun tokens(s: String): List<String> =
    Regex("[A-Za-z0-9]{2,}").findAll(s.lowercase())
      .map { it.value }
      .filter { it !in STOPWORDS && !it.all { ch -> ch.isDigit() && it.length <= 2 } }
      .distinct()
      .toList()

  /**
   * Matches a file to one of the user's [subjects] using explicit hints, subject codes, subject
   * names, and existing topic titles before falling back to General.
   */
  fun detectSubjectForFile(
    fileName: String,
    sampleText: String,
    subjects: List<Subject>,
    topics: List<StudyTopic> = emptyList(),
    hintSubject: String? = null
  ): SubjectMatch {
    if (subjects.isEmpty()) {
      val cleanHint = hintSubject?.trim()?.takeIf { it.isNotBlank() && !it.equals("General", true) }
      return SubjectMatch(null, cleanHint ?: "General", if (cleanHint != null) 5 else 0)
    }
    if (!hintSubject.isNullOrBlank() && !hintSubject.equals("General", true)) {
      subjects.firstOrNull {
        it.name.equals(hintSubject.trim(), true) ||
          (it.code.isNotBlank() && it.code.equals(hintSubject.trim(), true))
      }?.let { return SubjectMatch(it, it.name, 20) }
    }

    val lowerName = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').lowercase()
    val lowerBody = sampleText.take(4_000).lowercase()
    val nameTokens = tokens(lowerName).toSet()
    val bodyTokens = tokens(lowerBody).toSet()
    val topicsBySub = topics.groupBy { it.subjectId }

    var bestSub: Subject? = null
    var bestScore = 0
    for (s in subjects) {
      var score = 0
      val subNameLower = s.name.trim().lowercase()
      val subCodeLower = s.code.trim().lowercase()
      if (subCodeLower.length >= 2) {
        if (lowerName.contains(subCodeLower)) score += 12
        else if (lowerBody.contains(subCodeLower)) score += 6
      }
      if (subNameLower.length >= 4) {
        if (lowerName.contains(subNameLower)) score += 16
        else if (lowerBody.contains(subNameLower)) score += 8
      }
      for (tok in tokens(s.name)) {
        if (tok in nameTokens) score += 6
        if (tok in bodyTokens) score += 2
      }
      val topicTokens = topicsBySub[s.id].orEmpty().flatMap { tokens(it.title) }.toSet()
      var topicHits = 0
      for (tok in topicTokens) {
        if (tok in nameTokens) { score += 4; topicHits++ }
        else if (tok in bodyTokens) { score += 2; topicHits++ }
        if (topicHits >= 5) break
      }
      if (score > bestScore) {
        bestScore = score
        bestSub = s
      }
    }

    return if (bestSub != null && bestScore >= 4) {
      SubjectMatch(bestSub, bestSub.name, bestScore)
    } else {
      SubjectMatch(null, "General", 0)
    }
  }

  /**
   * Builds non-overlapping study blocks on [date] ("yyyy-MM-dd") around existing college classes,
   * exams, and personal routines, skipping regular study on holiday dates unless an exam/assignment
   * is due within 2 days.
   */
  fun buildStudyPlanBlocksAroundCollege(
    userId: String,
    date: String,
    existingSessions: List<TimetableSession>,
    subjects: List<Subject>,
    tasks: List<StudyTask>,
    topics: List<StudyTopic>,
    maxBlocks: Int = 2
  ): List<TimetableSession> {
    if (maxBlocks <= 0) return emptyList()
    val isHoliday = existingSessions.any { it.date == date && it.eventKind.equals("HOLIDAY", true) }
    val urgentTasks = tasks.filter { !it.isCompleted && it.dueDate >= date && daysBetween(date, it.dueDate) in 0..2 }
    if (isHoliday && urgentTasks.isEmpty()) return emptyList()

    val busy = blocksOn(existingSessions, date)
      .map { it.start to it.end }
      .sortedBy { it.first }
      .toMutableList()

    val prioritySubjects = buildList {
      tasks.filter { !it.isCompleted && it.dueDate >= date }
        .sortedBy { it.dueDate }
        .forEach { t ->
          subjects.firstOrNull { it.name.equals(t.subjectName, true) }?.let { add(it to "Prep: ${t.title.take(40)}") }
        }
      topics.filter { it.masteryLevel == "STRUGGLING" }
        .forEach { top ->
          subjects.firstOrNull { it.id == top.subjectId || it.name.equals(top.subjectName, true) }
            ?.let { add(it to "Review: ${top.title.take(40)}") }
        }
      subjects.forEach { s -> add(s to "${s.name} study session") }
    }.distinctBy { it.first.id to it.second }

    if (prioritySubjects.isEmpty()) return emptyList()

    val candidates = mutableListOf<TimetableSession>()
    val buffer = 15
    val blockDur = 60
    val dayStart = 8 * 60
    val dayEnd = 21 * 60

    var cursor = dayStart
    var idx = 0
    while (cursor + blockDur <= dayEnd && candidates.size < maxBlocks) {
      val slotEnd = cursor + blockDur
      val blocker = busy.firstOrNull { (bs, be) ->
        cursor < (be + buffer) && slotEnd > (bs - buffer)
      }
      if (blocker == null) {
        val (sub, label) = prioritySubjects[idx % prioritySubjects.size]
        idx++
        candidates += TimetableSession(
          userId = userId,
          subjectId = sub.id,
          subjectName = sub.name,
          topic = label,
          date = date,
          startTime = timeOf(cursor),
          endTime = timeOf(slotEnd),
          location = "Study Block",
          notes = "Auto-planned around your college schedule",
          isAlarmEnabled = false,
          sessionCategory = "ACADEMIC",
          source = "PERSONAL",
          eventKind = ""
        )
        busy += (cursor to slotEnd)
        cursor = slotEnd + 15
      } else {
        cursor = maxOf(cursor + 30, blocker.second + buffer)
      }
    }
    return candidates
  }

  private fun daysBetween(fromYmd: String, toYmd: String): Int = runCatching {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val a = fmt.parse(fromYmd)!!.time
    val b = fmt.parse(toYmd)!!.time
    ((b - a) / 86_400_000L).toInt()
  }.getOrDefault(999)

  /** Parses an ISO timestamp into ("yyyy-MM-dd", "HH:mm") in local timezone. */
  fun isoToLocalDateTime(iso: String?): Pair<String, String>? {
    if (iso.isNullOrBlank() || iso == "null") return null
    val patterns = listOf(
      "yyyy-MM-dd'T'HH:mm:ssXXX",
      "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
      "yyyy-MM-dd'T'HH:mm:ss'Z'",
      "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
    )
    val tz = java.util.TimeZone.getDefault()
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
    val clockFmt = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }
    for (p in patterns) {
      val f = SimpleDateFormat(p, Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
      runCatching {
        val d = f.parse(iso)!!
        return dayFmt.format(d) to clockFmt.format(d)
      }
    }
    if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(iso.take(10))) {
      return iso.take(10) to ""
    }
    return null
  }

  private val TIME_RANGE_RE = Regex(
    // "9:00 - 12:00", "09:00 to 12:00", "7:00 p.m. to 10:00 p.m." (groups: start h, m, am/pm, end h, m, am/pm).
    """\b(\d{1,2})[:h.](\d{2})(?!\d)\s*(?:([ap])\.?\s?m\.?\s*)?(?:-|–|—|to|tot)\s*(\d{1,2})[:h.](\d{2})(?!\d)(?:\s*([ap])\.?\s?m\b\.?)?""",
    RegexOption.IGNORE_CASE
  )
  private val SINGLE_CLOCK_RE = Regex("""\b(\d{1,2}):(\d{2})(?:\s*(AM|PM))?\b""", RegexOption.IGNORE_CASE)
  /** Another group's schedule: working students ("werkstudenten"), evening or part-time classes. */
  val WORK_STUDENTS_RE = Regex("""(?i)work(ing)?[- ]?students?|werkstudent|evening (students|classes)|part[- ]time students""")
  private val WORK_STUDENT_SECTION_RE = Regex("""(?is)<h[1-6][^>]*>(?:(?!</h[1-6]).)*(work(ing)?[- ]?students?|werkstudent|part[- ]time students)(?:(?!</h[1-6]).)*</h[1-6]>.*?(?=<h[1-6]|$)""")
  private val ISO_DATE_RE = Regex("""\b(20\d{2}-\d{2}-\d{2})\b""")
  /** "21/09" or "Mon 21/09" (day/month, no year), never part of a longer number like 21/09/2026 or 1/2/3. */
  private val DAY_MONTH_RE = Regex("""(?<![\d/.])(\d{1,2})/(\d{1,2})(?![\d/])""")

  /**
   * The year of a day and month without one, in the current academic year: September to December
   * in the year it starts, January to August in the next.
   */
  private fun academicYearFor(month: Int): Int {
    val now = Calendar.getInstance()
    val start = if (now.get(Calendar.MONTH) + 1 >= 8) now.get(Calendar.YEAR) else now.get(Calendar.YEAR) - 1
    return if (month >= 8) start else start + 1
  }
  private val EURO_DATE_RE = Regex("""\b(\d{1,2})[/.\-](\d{1,2})[/.\-](20\d{2}|\d{2})\b""")
  private val MONTH_NAME_RE = Regex(
    """(?i)\b(?:(\d{1,2})(?:st|nd|rd|th)?\s+)?(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)(?:\s+(\d{1,2})(?:st|nd|rd|th)?)?(?:,?\s*(20\d{2}))?\b"""
  )
  private val SCHEDULE_PAGE_HINT_RE = Regex(
    "(?i)\\b(calendar|schedule|timetable|lesson overview|rooster|lessen|planning|course dates|sessions)\\b"
  )

  private fun parseDateInText(line: String, fallbackYear: Int): String? {
    ISO_DATE_RE.find(line)?.groupValues?.get(1)?.let { return it }
    EURO_DATE_RE.find(line)?.let { m ->
      val a = m.groupValues[1].toIntOrNull() ?: return@let
      val b = m.groupValues[2].toIntOrNull() ?: return@let
      val yrRaw = m.groupValues[3].toIntOrNull() ?: return@let
      val yr = if (yrRaw < 100) 2000 + yrRaw else yrRaw
      val (day, month) = when {
        a > 12 && b in 1..12 -> a to b
        b > 12 && a in 1..12 -> b to a
        a in 1..31 && b in 1..12 -> a to b // dd/MM/yyyy (European / Canvas VUB convention)
        else -> return@let
      }
      if (day in 1..31 && month in 1..12) return "%04d-%02d-%02d".format(yr, month, day)
    }
    DAY_MONTH_RE.find(line)?.let { m ->
      val day = m.groupValues[1].toIntOrNull() ?: return@let
      val month = m.groupValues[2].toIntOrNull() ?: return@let
      if (day in 1..31 && month in 1..12) return "%04d-%02d-%02d".format(academicYearFor(month), month, day)
    }
    MONTH_NAME_RE.find(line)?.let { m ->
      val preDay = m.groupValues[1].toIntOrNull()
      val postDay = m.groupValues[3].toIntOrNull()
      val day = (postDay ?: preDay)?.takeIf { it in 1..31 } ?: return@let
      val mon = m.groupValues[2].take(3).lowercase()
      val monthIdx = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(mon)
      if (monthIdx < 0) return@let
      val yr = m.groupValues[4].toIntOrNull() ?: fallbackYear
      return "%04d-%02d-%02d".format(yr, monthIdx + 1, day)
    }
    return null
  }

  private fun parseTimeRangeOrClock(text: String): Pair<String, String>? {
    TIME_RANGE_RE.find(text)?.let { m ->
      // a.m./p.m. on either end ("7:00 to 10:00 p.m." is both in the evening).
      val endHalf = m.groupValues[6].lowercase()
      // "7:00 to 10:00 p.m." shares the p.m.; "11:00 to 1:00 p.m." starts in the morning.
      val startHalf = m.groupValues[3].lowercase().ifBlank {
        val s12 = m.groupValues[1].toIntOrNull() ?: 0
        val e12 = m.groupValues[4].toIntOrNull() ?: 0
        if (s12 <= e12 && e12 != 12) endHalf else ""
      }
      fun hour24(h: Int, half: String) = when {
        half == "p" && h < 12 -> h + 12
        half == "a" && h == 12 -> 0
        else -> h
      }
      val sh = hour24(m.groupValues[1].toIntOrNull() ?: return@let, startHalf).coerceIn(0, 23)
      val sm = m.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
      val eh = hour24(m.groupValues[4].toIntOrNull() ?: return@let, endHalf).coerceIn(0, 23)
      val em = m.groupValues[5].toIntOrNull()?.coerceIn(0, 59) ?: 0
      return "%02d:%02d".format(sh, sm) to "%02d:%02d".format(eh, em)
    }
    SINGLE_CLOCK_RE.find(text)?.let { m ->
      var h = m.groupValues[1].toIntOrNull() ?: 9
      val min = m.groupValues[2].toIntOrNull() ?: 0
      val ap = m.groupValues[3].uppercase()
      if (ap == "PM" && h < 12) h += 12
      if (ap == "AM" && h == 12) h = 0
      val startMin = h.coerceIn(0, 23) * 60 + min.coerceIn(0, 59)
      val endMin = (startMin + 60).coerceAtMost(23 * 60 + 59)
      return timeOf(startMin) to timeOf(endMin)
    }
    return null
  }

  private fun stripCellHtml(cellHtml: String): String =
    Html.toText(
      cellHtml
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), " ")
    ).replace(Regex("\\s+"), " ").trim()

  /**
   * Parses HTML schedule tables (Canvas "Calendar" / "Lesson overview" pages with Week | Date/Hour |
   * Location | Description columns) into lectures, exams, assignments and holidays. Copes with what
   * real pages do: a Week cell spanning several rows (later rows have fewer cells), dates without a
   * year ("Mon 21/09"), the time on its own line ("09:00 to 12:00"), and descriptions in lists.
   */
  fun extractEventsFromHtmlTables(
    html: String?,
    uidPrefix: String,
    courseName: String
  ): List<LmsCalendarItem> {
    if (html.isNullOrBlank() || !html.contains("<tr", ignoreCase = true)) return emptyList()
    val fallbackYear = Calendar.getInstance().get(Calendar.YEAR)
    // A page may hold another group's schedule too (working students, evening classes): leave out a
    // section from its heading to the next heading.
    val ownHtml = WORK_STUDENT_SECTION_RE.replace(html, "")
    val rowRe = Regex("(?is)<tr[^>]*>(.*?)</tr>")
    val cellRe = Regex("(?is)<t[hd][^>]*>(.*?)</t[hd]>")

    var headerCount = 0
    var dateCol = -1
    var locCol = -1
    var descCol = -1
    val out = mutableListOf<LmsCalendarItem>()

    rowRe.findAll(ownHtml).forEachIndexed { rIdx, rowMatch ->
      val rawCells = cellRe.findAll(rowMatch.groupValues[1]).map { it.groupValues[1] }.toList()
      val cells = rawCells.map { stripCellHtml(it) }
      if (cells.isEmpty()) return@forEachIndexed

      val isHeader = rowMatch.groupValues[1].contains("<th", ignoreCase = true) ||
        (dateCol < 0 && cells.any { Regex("(?i)\\b(date|datum|hour|time)\\b").containsMatchIn(it) })
      if (isHeader) {
        headerCount = cells.size
        cells.forEachIndexed { i, h ->
          if (dateCol < 0 && Regex("(?i)\\b(date|datum|hour|time|when)\\b").containsMatchIn(h)) dateCol = i
          if (locCol < 0 && Regex("(?i)\\b(location|room|lokaal|campus|hall|place)\\b").containsMatchIn(h)) locCol = i
          if (descCol < 0 && Regex("(?i)\\b(description|topic|subject|title|lesson|content|inhoud|activity)\\b").containsMatchIn(h)) descCol = i
        }
        return@forEachIndexed
      }

      // A cell spanning rows above (e.g. "Week") leaves this row short: its columns shift left.
      val shift = if (headerCount > cells.size) headerCount - cells.size else 0
      fun col(c: Int) = (c - shift).takeIf { c >= 0 && it in cells.indices }

      val dateCellIdx = col(dateCol)?.takeIf { parseDateInText(cells[it], fallbackYear) != null }
        ?: cells.indexOfFirst { parseDateInText(it, fallbackYear) != null }
      if (dateCellIdx !in cells.indices) return@forEachIndexed

      val date = parseDateInText(cells[dateCellIdx], fallbackYear) ?: return@forEachIndexed
      val times = parseTimeRangeOrClock(cells[dateCellIdx])
        ?: cells.firstNotNullOfOrNull { parseTimeRangeOrClock(it) }

      val looksLikePlace = Regex("(?i)\\b(campus|room|hall|auditorium|building|online|teams|zoom|aula|lokaal)\\b|\\b[A-Z]\\.?\\s?\\d+\\.\\d+\\b")
      val location = col(locCol)?.takeIf { it != dateCellIdx }?.let { cells[it] }?.takeIf { it.isNotBlank() }
        ?: cells.firstOrNull { c -> c.isNotBlank() && parseDateInText(c, fallbackYear) == null && c.length < 60 && looksLikePlace.containsMatchIn(c) }.orEmpty()

      // The description: its column, else the longest other cell (never the date, place or week number).
      val descIdx = col(descCol)?.takeIf { it != dateCellIdx && cells[it].isNotBlank() }
      val descHtml = descIdx?.let { rawCells[it] }
      val description = descIdx?.let { cells[it] }
        ?: cells.filterIndexed { i, c -> i != dateCellIdx && c != location && c.isNotBlank() && !Regex("^\\d{1,2}$").matches(c.trim()) }
          .maxByOrNull { it.length }
        ?: ""
      val title = titleFromCell(descHtml, description).ifBlank { "$courseName lecture" }

      val rowJoined = cells.filter { it.isNotBlank() }.joinToString(" · ")
      val classMarker = Regex("(?i)\\b(HOC|WPO|lecture|lesson|class|seminar|tutorial|exercise session|practical|practicum|lab|werkcollege|hoorcollege|oefenzitting)\\s*\\d*")
      val kind = when {
        Regex("(?i)\\bno (class|classes|lecture|lesson)\\b|geen (les|college)").containsMatchIn(rowJoined) ->
          if (HOLIDAY_REGEX.containsMatchIn(rowJoined)) "HOLIDAY" else "EVENT"
        HOLIDAY_REGEX.containsMatchIn(description) && !classMarker.containsMatchIn(description) -> "HOLIDAY"
        // The description says what it is: a class ("HOC 4: … [the exam project]") stays a class.
        classMarker.containsMatchIn(description) -> "LECTURE"
        EXAM_REGEX.containsMatchIn(description) -> "EXAM"
        ASSIGNMENT_REGEX.containsMatchIn(description) -> "ASSIGNMENT"
        else -> "LECTURE"
      }
      val st = if (kind == "HOLIDAY") "" else (times?.first ?: "")
      val et = if (kind == "HOLIDAY") "" else (times?.second ?: "")

      out += LmsCalendarItem(
        uid = "$uidPrefix:tbl:$rIdx:$date",
        title = if (kind == "EVENT") "No class: ${title.take(100)}" else title,
        kind = kind,
        date = date,
        startTime = st,
        endTime = et,
        location = location.take(80),
        description = rowJoined.take(800),
        allDay = st.isBlank()
      )
    }
    return out.distinctBy { it.date + "|" + it.startTime + "|" + it.title.lowercase() }
  }

  /**
   * A short title from a description cell: its first line ("HOC 1:") followed by the points under
   * it ("HOC 1: Preliminaries and background, Hello World, variables and types"), at most 120 characters.
   */
  private fun titleFromCell(cellHtml: String?, flat: String): String {
    val lines = if (cellHtml != null) {
      Html.toText(cellHtml.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>"), "\n"))
        .lines().map { it.trim().trimStart('-', '•', '·', '*', ' ') }.filter { it.isNotBlank() }
    } else listOf(flat)
    if (lines.isEmpty()) return flat.take(120)
    val head = lines.first().trimEnd(':').replace(Regex("""(?i)^Concepts:\s*"""), "")
    val rest = lines.drop(1)
    val joiner = if (head.endsWith('.') || head.endsWith(')')) " " else ": "
    val text = if (rest.isEmpty()) head else head + joiner + rest.joinToString(", ")
    return text.replace(Regex("\\s+"), " ").take(120).trim()
  }

  /**
   * Scans announcement, syllabus, or schedule page text for explicit dated events (`HOLIDAY`, `EXAM`,
   * `ASSIGNMENT`, and when [allowLectures] or a timed lecture marker is present, `LECTURE`).
   */
  fun extractEventsFromText(
    text: String,
    uidPrefix: String,
    defaultTitle: String,
    location: String = "",
    allowLectures: Boolean = false
  ): List<LmsCalendarItem> {
    if (text.isBlank()) return emptyList()
    val currentYear = Calendar.getInstance().get(Calendar.YEAR)
    val isScheduleDoc = allowLectures || SCHEDULE_PAGE_HINT_RE.containsMatchIn(defaultTitle) || SCHEDULE_PAGE_HINT_RE.containsMatchIn(text.take(600))
    val out = mutableListOf<LmsCalendarItem>()

    val lines = text.lines().take(200)
    lines.forEachIndexed { idx, rawLine ->
      val line = rawLine.trim()
      if (line.length < 8 || DATE_RANGE_BANNER_RE.matches(line)) return@forEachIndexed
      val date = parseDateInText(line, currentYear) ?: return@forEachIndexed

      // The lines after it (blank ones skipped): the time, the place and what the class is about.
      val after = lines.drop(idx + 1).take(8).map { it.trim() }.filter { it.isNotBlank() }.takeWhile { parseDateInText(it, currentYear) == null }
      val nextLine = after.firstOrNull().orEmpty()
      val times = parseTimeRangeOrClock(line) ?: after.take(2).firstNotNullOfOrNull { parseTimeRangeOrClock(it) }
      val context = if (times != null && parseTimeRangeOrClock(line) == null && nextLine.isNotBlank()) "$line · $nextLine" else line
      val about = after.map { it.trimStart('-', '•', '·', '*', ' ') }.filter { l ->
        parseTimeRangeOrClock(l) == null && !Regex("""(?i)^(on campus|online|campus\b.*|room\b.*|[A-Z]\.?\s?\d+\.\d+)$""").matches(l)
      }.take(4)

      val kind = when {
        HOLIDAY_REGEX.containsMatchIn(context) -> "HOLIDAY"
        EXAM_REGEX.containsMatchIn(context) -> "EXAM"
        ASSIGNMENT_REGEX.containsMatchIn(context) -> "ASSIGNMENT"
        // A dated line on an exam page ("Exam organisation") is about the exam, not a lecture.
        EXAM_REGEX.containsMatchIn(defaultTitle) && !LECTURE_REGEX.containsMatchIn(context) -> "EXAM"
        isScheduleDoc || (times != null && LECTURE_REGEX.containsMatchIn(context)) -> "LECTURE"
        else -> null
      } ?: return@forEachIndexed

      val lineTitle = line
        .replace(ISO_DATE_RE, "")
        .replace(EURO_DATE_RE, "")
        .replace(DAY_MONTH_RE, "")
        .replace(TIME_RANGE_RE, "")
        .replace(Regex("""(?i)^(mon|tue|wed|thu|fri|sat|sun|ma|di|wo|do|vr|za|zo)[a-z]*\.?\b"""), "")
        .trim(' ', '|', '-', '·', ':', ',')
      // Only a date on the line ("Mon 21/09"): the class is described on the lines below it.
      val cleanTitle = (if (lineTitle.length >= 4) lineTitle else about.joinToString(" ").trim())
        .take(110)
        .ifBlank { defaultTitle }

      val st = if (kind == "HOLIDAY") "" else (times?.first ?: "")
      val et = if (kind == "HOLIDAY") "" else (times?.second ?: "")
      out += LmsCalendarItem(
        uid = "$uidPrefix:txt:$idx:$date",
        title = cleanTitle,
        kind = kind,
        date = date,
        startTime = st,
        endTime = et,
        location = location,
        description = context.take(600),
        allDay = kind == "HOLIDAY" || st.isBlank()
      )
    }
    return out.distinctBy { it.date + "|" + it.kind + "|" + it.title.lowercase() }
  }

  private val DATE_RANGE_BANNER_RE = Regex(
    """^\s*\d{1,2}[/.\-]\d{1,2}[/.\-]\d{2,4}\s*[-–—]\s*\d{1,2}[/.\-]\d{1,2}[/.\-]\d{2,4}\s*$"""
  )
  private val SINGLE_CLOCK_NORMALIZE_RE = Regex("""^\s*(\d{1,2})[:h.](\d{2})(?:\s*(AM|PM))?.*$""", RegexOption.IGNORE_CASE)

  private fun parseClockOnly(raw: String): String? {
    val m = SINGLE_CLOCK_NORMALIZE_RE.matchEntire(raw.trim()) ?: return null
    var h = m.groupValues[1].toIntOrNull() ?: return null
    val min = m.groupValues[2].toIntOrNull() ?: return null
    val ap = m.groupValues[3].uppercase()
    if (ap == "PM" && h < 12) h += 12
    if (ap == "AM" && h == 12) h = 0
    return if (h in 0..23 && min in 0..59) "%02d:%02d".format(h, min) else null
  }

  private fun splitDelimitedCells(line: String, sep: Char): List<String> {
    val result = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
      val ch = line[i]
      when {
        ch == '"' -> {
          if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
            cur.append('"')
            i++
          } else {
            inQuotes = !inQuotes
          }
        }
        ch == sep && !inQuotes -> {
          result += cur.toString().trim()
          cur.clear()
        }
        else -> cur.append(ch)
      }
      i++
    }
    result += cur.toString().trim()
    return result
  }

  private fun countUnquoted(line: String, sep: Char): Int {
    var count = 0
    var inQuotes = false
    for (ch in line) {
      if (ch == '"') inQuotes = !inQuotes
      else if (ch == sep && !inQuotes) count++
    }
    return count
  }

  private fun cleanCourseLabel(raw: String): String {
    if (raw.isBlank()) return ""
    val parts = raw.split(',')
      .map { it.trim().replace(Regex("\\s*\\(\\d{4}(?:-\\d{4})?\\)\\s*$"), "").trim() }
      .filter { it.isNotBlank() }
      .distinctBy { it.lowercase() }
    return parts.firstOrNull().orEmpty()
  }

  private fun splitRecordsRespectingQuotes(text: String): List<String> {
    if ('"' !in text) return text.lines()
    val records = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
      val ch = text[i]
      when (ch) {
        '"' -> {
          cur.append(ch)
          if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
            cur.append('"')
            i++
          } else {
            inQuotes = !inQuotes
          }
        }
        '\n' -> {
          if (inQuotes) {
            cur.append(' ')
          } else {
            records += cur.toString()
            cur.clear()
          }
        }
        '\r' -> {
          if (!inQuotes) {
            records += cur.toString()
            cur.clear()
            if (i + 1 < text.length && text[i + 1] == '\n') i++
          }
        }
        else -> cur.append(ch)
      }
      i++
    }
    if (cur.isNotEmpty()) records += cur.toString()
    return records
  }

  /**
   * Extracts timetable rows from pipe/tab/CSV-delimited documents (.xlsx sheets, .docx tables,
   * CSV/TSV/TimeEdit/text exports, PDF tables, and OCR'd timetable screenshots) where columns may hold
   * Date, Start/End Time, Location, Subject/Course, Activity Type, and Description.
   */
  fun extractEventsFromDelimitedRows(
    text: String,
    uidPrefix: String,
    defaultCourseName: String
  ): List<LmsCalendarItem> {
    val cleanText = text.removePrefix("\uFEFF")
    if (cleanText.isBlank()) return emptyList()
    val fallbackYear = Calendar.getInstance().get(Calendar.YEAR)
    val lines = splitRecordsRespectingQuotes(cleanText).map { it.trim() }.filter { it.isNotBlank() }.take(1500)
    var headerSep: Char? = null
    var dateCol = -1
    var endDateCol = -1
    var timeCol = -1
    var endTimeCol = -1
    var locCol = -1
    var descCol = -1
    var subjCol = -1
    var typeCol = -1
    val ignoredCols = HashSet<Int>()
    val out = mutableListOf<LmsCalendarItem>()
    val matchedIndices = HashSet<Int>()

    for ((idx, line) in lines.withIndex()) {
      if (idx in matchedIndices) continue
      val activeHeaderSep = headerSep
      val sep: Char? = when {
        activeHeaderSep != null && countUnquoted(line, activeHeaderSep) >= 1 -> activeHeaderSep
        countUnquoted(line, '|') >= 1 -> '|'
        countUnquoted(line, '\t') >= 1 -> '\t'
        countUnquoted(line, ';') >= 2 -> ';'
        countUnquoted(line, ',') >= 2 -> ','
        else -> null
      }
      val rawCells = when {
        sep != null -> splitDelimitedCells(line, sep)
        Regex("\\s{2,}").findAll(line).count() >= 2 -> line.split(Regex("\\s{2,}")).map { it.trim() }
        else -> listOf(line)
      }
      if (rawCells.all { it.isBlank() }) {
        matchedIndices += idx
        continue
      }
      // Trim trailing empty cells only when no header is active, preserving column indices once aligned
      val nonBlankCells = rawCells.filter { it.isNotBlank() }
      if (nonBlankCells.isEmpty()) {
        matchedIndices += idx
        continue
      }

      // Skip metadata banner lines such as TimeEdit's semester range "14-09-2026 - 19-12-2026"
      if (nonBlankCells.size == 1 && DATE_RANGE_BANNER_RE.matches(nonBlankCells.first())) {
        matchedIndices += idx
        continue
      }

      val looksLikeHeader = nonBlankCells.size >= 2 &&
        rawCells.any { Regex("(?i)\\b(date|datum|hour|time|start\\s*datum|starttijd|eindtijd|tijd|vak)\\b").containsMatchIn(it) } &&
        rawCells.none { parseDateInText(it, fallbackYear) != null }
      if (looksLikeHeader) {
        headerSep = sep
        dateCol = -1; endDateCol = -1; timeCol = -1; endTimeCol = -1
        locCol = -1; descCol = -1; subjCol = -1; typeCol = -1
        ignoredCols.clear()
        rawCells.forEachIndexed { i, h ->
          if (h.isBlank()) return@forEachIndexed
          when {
            endDateCol < 0 && Regex("(?i)\\b(eind\\s*datum|end\\s*date)\\b").containsMatchIn(h) -> {
              endDateCol = i; ignoredCols += i
            }
            dateCol < 0 && Regex("(?i)\\b(start\\s*datum|start\\s*date|datum|date|when)\\b").containsMatchIn(h) -> dateCol = i
            endTimeCol < 0 && Regex("(?i)\\b(eind\\s*tijd|eindtijd|end\\s*time|finish|tot)\\b").containsMatchIn(h) -> endTimeCol = i
            timeCol < 0 && Regex("(?i)\\b(start\\s*tijd|starttijd|begin\\s*tijd|begintijd|hour|time|slot|start|tijd|uur)\\b").containsMatchIn(h) -> timeCol = i
            locCol < 0 && Regex("(?i)\\b(location|room|lokaal|campus|hall|place|zaal|gebouw)\\b").containsMatchIn(h) -> locCol = i
            subjCol < 0 && Regex("(?i)\\b(subject|course|vak|module|code|cursus)\\b").containsMatchIn(h) -> subjCol = i
            typeCol < 0 && Regex("(?i)\\b(activiteitstype|activity\\s*type|werkvorm|type|soort)\\b").containsMatchIn(h) -> typeCol = i
            descCol < 0 && Regex("(?i)\\b(description|topic|titel|title|lesson|content|inhoud|activity|onderwerp)\\b").containsMatchIn(h) -> descCol = i
            Regex("(?i)\\b(week|weekdag|weekday|studentgroep|student\\s*group|roosteraar|url|link|docent|teacher|lecturer|instructor)\\b").containsMatchIn(h) -> {
              ignoredCols += i
            }
          }
        }
        // Fallback for simple "Date | Day | ..." tables where only "Day" exists
        if (dateCol < 0) {
          rawCells.forEachIndexed { i, h ->
            if (dateCol < 0 && Regex("(?i)\\b(day|dag)\\b").containsMatchIn(h)) dateCol = i
          }
        }
        matchedIndices += idx
        continue
      }

      val dateIdx = dateCol.takeIf { it in rawCells.indices && parseDateInText(rawCells[it], fallbackYear) != null }
        ?: rawCells.indexOfFirst { parseDateInText(it, fallbackYear) != null }
      if (dateIdx !in rawCells.indices) continue

      val date = parseDateInText(rawCells[dateIdx], fallbackYear) ?: continue
      val nextLine = lines.getOrNull(idx + 1).orEmpty()

      val startCellTime = timeCol.takeIf { it in rawCells.indices }?.let { rawCells[it] }.orEmpty()
      val endCellTime = endTimeCol.takeIf { it in rawCells.indices }?.let { rawCells[it] }.orEmpty()
      val pairedTimes: Pair<String, String>? = run {
        val stExplicit = parseClockOnly(startCellTime)
        val etExplicit = parseClockOnly(endCellTime)
        when {
          stExplicit != null && etExplicit != null -> stExplicit to etExplicit
          startCellTime.isNotBlank() -> parseTimeRangeOrClock(startCellTime)
          else -> null
        }
      }
      val times = pairedTimes
        ?: parseTimeRangeOrClock(rawCells[dateIdx])
        ?: rawCells.firstNotNullOfOrNull { parseTimeRangeOrClock(it) }
        ?: if (parseDateInText(nextLine, fallbackYear) == null) parseTimeRangeOrClock(nextLine) else null

      val location = locCol.takeIf { it in rawCells.indices && it != dateIdx }?.let { rawCells[it] }.orEmpty()
        .ifBlank {
          rawCells.firstOrNull { c ->
            c != rawCells[dateIdx] &&
              Regex("(?i)\\b(campus|room|hall|auditorium|building|online|teams|zoom)\\b|\\b[A-Z]\\.?\\d+\\.\\d+\\b").containsMatchIn(c)
          }.orEmpty()
        }

      val subjRaw = subjCol.takeIf { it in rawCells.indices && it != dateIdx }?.let { rawCells[it] }.orEmpty()
      val cleanSubj = cleanCourseLabel(subjRaw)
      val descCell = descCol.takeIf { it in rawCells.indices && it != dateIdx }?.let { rawCells[it] }.orEmpty()
      val typeCell = typeCol.takeIf { it in rawCells.indices && it != dateIdx }?.let { rawCells[it] }.orEmpty()
      val fallbackCell = rawCells.filterIndexed { i, c ->
        c.isNotBlank() && i != dateIdx && i != endDateCol && i != timeCol && i != endTimeCol &&
          i != locCol && i !in ignoredCols && !Regex("^\\d{1,2}$").matches(c)
      }.maxByOrNull { it.length }.orEmpty()

      val rawTitle = when {
        cleanSubj.isNotBlank() && descCell.isNotBlank() && !descCell.equals(cleanSubj, true) -> "$cleanSubj: $descCell"
        cleanSubj.isNotBlank() && typeCell.isNotBlank() -> "$cleanSubj · $typeCell"
        descCell.isNotBlank() && typeCell.isNotBlank() && !descCell.equals(typeCell, true) -> "$descCell · $typeCell"
        subjRaw.isNotBlank() && descCell.isNotBlank() -> "$subjRaw: $descCell"
        descCell.isNotBlank() -> descCell
        cleanSubj.isNotBlank() -> cleanSubj
        typeCell.isNotBlank() -> typeCell
        else -> fallbackCell
      }.ifBlank { "$defaultCourseName Lecture" }

      val rowContext = nonBlankCells.joinToString(" · ") +
        if (nextLine.isNotBlank() && parseDateInText(nextLine, fallbackYear) == null) " · $nextLine" else ""
      val kind = when {
        HOLIDAY_REGEX.containsMatchIn(rowContext) -> "HOLIDAY"
        EXAM_REGEX.containsMatchIn(rowContext) -> "EXAM"
        ASSIGNMENT_REGEX.containsMatchIn(rowContext) -> "ASSIGNMENT"
        else -> "LECTURE"
      }
      val st = if (kind == "HOLIDAY") "" else (times?.first ?: "")
      val et = if (kind == "HOLIDAY") "" else (times?.second ?: "")
      matchedIndices += idx
      if (nextLine.isNotBlank() && parseDateInText(nextLine, fallbackYear) == null && parseTimeRangeOrClock(nextLine) != null) {
        matchedIndices += (idx + 1)
      }
      out += LmsCalendarItem(
        uid = "$uidPrefix:row:$idx:$date",
        title = rawTitle.replace(Regex("(?i)^Concepts:\\s*"), "").take(120),
        kind = kind,
        date = date,
        startTime = st,
        endTime = et,
        location = location.take(80),
        description = rowContext.take(600),
        allDay = kind == "HOLIDAY" || st.isBlank(),
        courseName = cleanSubj
      )
    }

    val unparsedText = lines.filterIndexed { i, _ -> i !in matchedIndices }.joinToString("\n")
    val merged = out + extractEventsFromText(unparsedText, uidPrefix, defaultCourseName, allowLectures = true)
    return merged.distinctBy { it.date + "|" + it.startTime + "|" + it.kind + "|" + it.title.lowercase() }
  }

  // --- Lectures from everything a course mentions ---

  /**
   * One course's lectures from all its sources (calendar, syllabus and page tables, modules,
   * announcements), combined: entries on the same day at overlapping times (or one with a time and
   * one without) become one lecture, keeping the best title, the room and all details. When at least
   * three lectures share a weekday and time, the weeks between the first and last of them that have
   * no lecture get an "expected" one (a weekly class the course didn't list every time). Other kinds
   * of events pass through unchanged.
   */
  fun combineLectures(events: List<LmsCalendarItem>): List<LmsCalendarItem> {
    val (lectures, others) = events.partition { it.kind == "LECTURE" }
    if (lectures.isEmpty()) return events
    fun minutes(t: String) = t.split(':').let { p -> (p.getOrNull(0)?.toIntOrNull() ?: return@let null) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0) }
    fun rank(e: LmsCalendarItem) = when {
      ":pg:" in e.uid || ":syl" in e.uid || ":cal:" in e.uid -> 0
      ":mod:" in e.uid -> 1
      else -> 2
    }
    fun realRoom(l: String) = l.isNotBlank() && !l.equals("Canvas", true) && !l.equals("Moodle", true) && !l.equals("Classroom", true)

    val merged = mutableListOf<LmsCalendarItem>()
    for ((_, sameDay) in lectures.groupBy { it.date }) {
      val clusters = mutableListOf<MutableList<LmsCalendarItem>>()
      for (e in sameDay.sortedWith(compareBy({ it.startTime.isBlank() }, { it.startTime }))) {
        val s = minutes(e.startTime)
        val en = minutes(e.endTime) ?: s?.plus(60)
        val home = clusters.firstOrNull { c ->
          c.any { o ->
            val os = minutes(o.startTime)
            val oe = minutes(o.endTime) ?: os?.plus(60)
            s == null || os == null || (s < (oe ?: os) && os < (en ?: s))
          }
        }
        if (home != null) home += e else clusters += mutableListOf(e)
      }
      for (c in clusters) {
        val best = c.minWith(compareBy({ rank(it) }, { it.startTime.isBlank() }))
        val timed = c.filter { it.startTime.isNotBlank() }
        val start = timed.mapNotNull { e -> minutes(e.startTime)?.let { it to e.startTime } }.minByOrNull { it.first }?.second ?: ""
        val end = timed.mapNotNull { e -> minutes(e.endTime)?.let { it to e.endTime } }.maxByOrNull { it.first }?.second ?: ""
        merged += best.copy(
          startTime = start,
          endTime = end,
          allDay = start.isBlank(),
          location = c.map { it.location }.firstOrNull { realRoom(it) } ?: best.location,
          description = c.map { it.description }.filter { it.isNotBlank() }.distinct().joinToString("\n\n").take(1500)
        )
      }
    }

    // A weekly class: the weeks between its first and last listed lecture that have none (counted
    // before announcements cancel or move any, so a cancelled week isn't filled back in).
    val expected = mutableListOf<LmsCalendarItem>()
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    val byPattern = merged.filter { it.startTime.isNotBlank() }.groupBy { e ->
      val cal = java.util.Calendar.getInstance().apply { time = fmt.parse(e.date)!! }
      Triple(cal.get(java.util.Calendar.DAY_OF_WEEK), e.startTime, e.endTime)
    }
    val lectureWeeks = merged.map { e -> java.util.Calendar.getInstance().apply { time = fmt.parse(e.date)!! }.let { it.get(java.util.Calendar.YEAR) * 100 + it.get(java.util.Calendar.WEEK_OF_YEAR) } }.toSet()
    for ((_, series) in byPattern) {
      if (series.size < 3) continue
      val sorted = series.sortedBy { it.date }
      val cal = java.util.Calendar.getInstance().apply { time = fmt.parse(sorted.first().date)!! }
      val last = sorted.last().date
      val template = sorted.first()
      while (true) {
        cal.add(java.util.Calendar.DAY_OF_YEAR, 7)
        val d = fmt.format(cal.time)
        if (d >= last) break
        val week = cal.get(java.util.Calendar.YEAR) * 100 + cal.get(java.util.Calendar.WEEK_OF_YEAR)
        if (week in lectureWeeks) continue
        expected += template.copy(
          uid = template.uid.substringBefore(":txt:") + ":expected:$d",
          title = "Lecture (expected)",
          date = d,
          description = "Expected: this course has a lecture on this weekday and time most weeks. Check your official timetable."
        )
      }
    }
    return applyAnnouncements(others + merged) + expected
  }

  private val MOVED_RE = Regex("""(?i)\b(moved|rescheduled|postponed|instead of|in plaats van|verplaatst|uitgesteld|verschoven)\b""")
  private val CANCEL_RE = Regex("""(?i)\b(cancel+ed|cancel+ation|no (class|classes|lecture|lesson)|geen (les|college)|afgelast|vervalt)\b""")
  private val ROOM_RE = Regex("""(?i)\b(room|lokaal|location|locatie|aula)\b[^.\n]{0,40}?\b([A-Z]\.?\s?\d{1,2}\.\d{1,3}|[A-Z]\s\d\.\d{1,3})\b""")
  private val WEEKDAY_NAMES = mapOf(
    "monday" to java.util.Calendar.MONDAY, "tuesday" to java.util.Calendar.TUESDAY, "wednesday" to java.util.Calendar.WEDNESDAY,
    "thursday" to java.util.Calendar.THURSDAY, "friday" to java.util.Calendar.FRIDAY,
    "maandag" to java.util.Calendar.MONDAY, "dinsdag" to java.util.Calendar.TUESDAY, "woensdag" to java.util.Calendar.WEDNESDAY,
    "donderdag" to java.util.Calendar.THURSDAY, "vrijdag" to java.util.Calendar.FRIDAY
  )

  /**
   * Announcements are the newest word on a course's classes, so they change what the calendar,
   * pages and tables said: a cancelled class shows as cancelled, a moved one leaves its old day
   * (named by date or weekday, "moved from Thursday to Wednesday"), and a room change gives that
   * day's class its new room.
   */
  fun applyAnnouncements(events: List<LmsCalendarItem>): List<LmsCalendarItem> {
    val fromAnnouncements = events.filter { ":ann:" in it.uid }
    if (fromAnnouncements.isEmpty()) return events
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    fun cal(d: String) = java.util.Calendar.getInstance().apply { time = fmt.parse(d)!! }
    fun sameWeek(a: String, b: String) = cal(a).let { x -> cal(b).let { y -> x.get(java.util.Calendar.YEAR) == y.get(java.util.Calendar.YEAR) && x.get(java.util.Calendar.WEEK_OF_YEAR) == y.get(java.util.Calendar.WEEK_OF_YEAR) } }
    var out = events
    for (a in fromAnnouncements) {
      val text = a.title + "\n" + a.description
      when {
        CANCEL_RE.containsMatchIn(text) -> out = out.map { e ->
          if (e.kind == "LECTURE" && e.date == a.date && ":ann:" !in e.uid) e.copy(kind = "EVENT", title = "Cancelled: ${e.title}".take(120), description = (text + "\n\n" + e.description).take(1500))
          else e
        }
        MOVED_RE.containsMatchIn(text) && a.kind == "LECTURE" -> {
          // The old day: a date mentioned before the new one, or "from <weekday>" in the same week.
          val oldDates = Regex("""\b(\d{1,2})/(\d{1,2})\b""").findAll(text).mapNotNull { m ->
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
            if (d in 1..31 && mo in 1..12) "%s-%02d-%02d".format(a.date.take(4), mo, d) else null
          }.filter { it != a.date }.toSet()
          val oldWeekdays = WEEKDAY_NAMES.filterKeys { w -> Regex("""(?i)\bfrom (the )?$w|\bvan $w|\b$w\b(?=[^.]*\b(to|naar)\b)""").containsMatchIn(text) }.values.toSet()
          out = out.filterNot { e ->
            e.kind == "LECTURE" && ":ann:" !in e.uid && e.date != a.date &&
              (e.date in oldDates || (sameWeek(e.date, a.date) && cal(e.date).get(java.util.Calendar.DAY_OF_WEEK) in oldWeekdays))
          }
        }
        else -> ROOM_RE.find(text)?.let { m ->
          val room = m.groupValues[2].trim()
          out = out.map { e -> if (e.kind == "LECTURE" && e.date == a.date && ":ann:" !in e.uid) e.copy(location = room) else e }
        }
      }
    }
    return out
  }

  // --- Timetable feeds that put things in other fields ---

  /** A room code on its own: "D.2.10", "i.1.03", "E.0.04", "P2.0.01", "K.2.55". */
  private val ROOM_CODE_RE = Regex("""^\s*[A-Za-z]{1,2}\.?\s?\d{1,2}\.\d{1,3}(\.\d{1,3})?\s*$""")

  /**
   * A calendar event's class name and room. Some timetables (TimeEdit) put the room in the title
   * and "course code (group) lecturer" in the location; then they're swapped, and the course
   * name loses its codes ("Operating Systems and Security 4024355ENR (Algemeen 2627)" becomes
   * "Operating Systems and Security"). Other events come back as they are.
   */
  fun classAndRoom(summary: String, location: String): Pair<String, String> {
    if (!ROOM_CODE_RE.matches(summary) || location.isBlank()) return summary to location
    val firstLine = location.lines().firstOrNull { it.isNotBlank() }.orEmpty()
    val course = firstLine
      .replace(Regex("""\s+\d{5,}[A-Z]{2,4}\b.*$"""), "")
      .replace(Regex("""\s*\((?:Algemeen|General)?\s*\d{4}\)\s*$""", RegexOption.IGNORE_CASE), "")
      .trim()
    return (course.ifBlank { firstLine.trim() }) to summary.trim()
  }
}
