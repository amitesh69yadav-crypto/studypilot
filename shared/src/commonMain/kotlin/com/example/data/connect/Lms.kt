package com.example.data.connect

import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** A course from a learning system, in the shape the app stores: subject, topics and tasks. */
data class LmsCourse(
  val name: String,
  val code: String,
  /** Syllabus, module and page texts, each becoming a topic with these notes. */
  val topics: List<LmsTopic>,
  val assignments: List<LmsAssignment>,
  /** Detected college schedule events (lectures, exams, assignment submissions, holidays). */
  val events: List<LmsCalendarItem> = emptyList(),
  /** Downloadable course files (PDF, slides, docs, images) discovered inside the course. */
  val files: List<LmsFileItem> = emptyList()
)

data class LmsTopic(val title: String, val text: String)

/** [dueDate] is "yyyy-MM-dd" in this device's time zone, or blank when there is none. */
data class LmsAssignment(val title: String, val dueDate: String, val isExam: Boolean)

/** A timed or all-day academic calendar event discovered from an LMS or announcement. */
data class LmsCalendarItem(
  val uid: String,
  val title: String,
  /** "LECTURE", "EXAM", "ASSIGNMENT", "HOLIDAY", "EVENT". */
  val kind: String,
  /** "yyyy-MM-dd" */
  val date: String,
  /** "HH:mm" or "" for all-day (e.g. holidays). */
  val startTime: String = "",
  val endTime: String = "",
  val location: String = "",
  val description: String = "",
  val allDay: Boolean = startTime.isBlank(),
  val courseName: String = ""
)

/** A downloadable file attached to an LMS course, module, coursework, or announcement. */
data class LmsFileItem(
  val externalId: String,
  val title: String,
  val url: String,
  val fileType: String,
  val remoteUpdatedAt: String = "",
  val sizeBytes: Long = 0L,
  val downloadUrl: String = url,
  val bearerToken: String? = null,
  val googleDriveFileId: String? = null,
  val contextHint: String = ""
)

/** A learning system the app can read courses from. */
interface LmsSource {
  val label: String
  suspend fun courses(): List<LmsCourse>
}

class LmsException(message: String) : Exception(message)

object LmsHttp {
  val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  suspend fun get(url: String, bearer: String? = null): String = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build()
    client.newCall(request).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      when {
        resp.code == 401 || resp.code == 403 -> throw LmsException("The service refused the sign-in or token (${resp.code}). Check it and try again.")
        resp.code == 404 -> throw LmsException("Nothing found at that address (404). Check the URL.")
        !resp.isSuccessful -> throw LmsException("The service answered ${resp.code}.")
      }
      body
    }
  }

  /** Downloads binary bytes up to [maxBytes] (default 35 MB) cleanly without crashing on oversized media. */
  suspend fun getBytes(url: String, bearer: String? = null, maxBytes: Long = 35L * 1024 * 1024): ByteArray = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build()
    client.newCall(request).execute().use { resp ->
      if (!resp.isSuccessful) throw LmsException("Download failed (${resp.code}).")
      val len = resp.body?.contentLength() ?: -1L
      if (len > maxBytes) throw LmsException("File is larger than ${maxBytes / (1024 * 1024)} MB.")
      val bytes = resp.body?.bytes() ?: ByteArray(0)
      if (bytes.size > maxBytes) throw LmsException("File is larger than ${maxBytes / (1024 * 1024)} MB.")
      bytes
    }
  }

  /** Base URL as typed ("canvas.uni.edu", "https://canvas.uni.edu/") to "https://canvas.uni.edu". */
  fun base(url: String): String {
    val t = url.trim().trimEnd('/')
    return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
  }

  /**
   * Canvas always lives at the root of its site, so any page path copied from the browser
   * ("https://canvas.uni.edu/profile/settings") is dropped.
   */
  fun siteRoot(url: String): String {
    val full = base(url)
    val parsed = full.toHttpUrlOrNull() ?: return full
    val port = if (parsed.port == okhttp3.HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
    return "${parsed.scheme}://${parsed.host}$port"
  }

  /**
   * Moodle can live in a folder ("uni.edu/moodle"), so only the page part of a copied address is
   * dropped: everything from "/login", "/my", "/course", "/user", "/admin", "/mod" or a ".php" page on.
   */
  fun moodleRoot(url: String): String {
    val full = base(url)
    val cut = Regex("/(login|my|course|user|admin|mod|grade|calendar|message)(/|$)|/[^/]+\\.php").find(full.substringAfter("://"))
    return if (cut == null) full else full.substringBefore("://") + "://" + full.substringAfter("://").substring(0, cut.range.first)
  }
}

/** Plain text from the HTML learning systems store pages and syllabi in. */
object Html {
  fun toText(html: String?): String {
    if (html.isNullOrBlank()) return ""
    return html
      .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
      .replace(Regex("(?i)</t[hd]>"), " | ")
      .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</h[1-6]>|</tr>"), "\n")
      .replace(Regex("(?i)<li[^>]*>"), "\n- ")
      .replace(Regex("<[^>]+>"), "")
      .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
      .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
      .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString().orEmpty() }
      .lines().map { it.trim().trimEnd('|').trim() }
      .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
  }
}

private val DAY = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private fun localDay(millis: Long) = DAY.apply { timeZone = TimeZone.getDefault() }.format(millis)
private fun localClock(millis: Long) = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = TimeZone.getDefault() }.format(millis)
private fun looksLikeExam(title: String) = Regex("(?i)\\b(exam|midterm|final|test|quiz|tenta)").containsMatchIn(title)

/** ISO 8601 ("2026-12-01T22:59:59Z", with or without millis or offset) to a local date, or blank. */
internal fun isoToLocalDay(iso: String?): String =
  AcademicClassifier.isoToLocalDateTime(iso)?.first.orEmpty()

private fun addOneHour(clock: String): String {
  if (!clock.contains(':')) return ""
  val parts = clock.split(':')
  val h = parts[0].toIntOrNull() ?: return ""
  val m = parts[1].toIntOrNull() ?: 0
  val end = (h * 60 + m + 60).coerceAtMost(23 * 60 + 59)
  return "%02d:%02d".format(end / 60, end % 60)
}

/**
 * Canvas, with a personal access token (Account > Settings > New access token). Reads active
 * courses, syllabus, wiki pages, assignments, calendar events, announcements, and course files.
 */
class CanvasSource(baseUrl: String, private val token: String) : LmsSource {
  override val label = "Canvas"
  private val base = LmsHttp.siteRoot(baseUrl)
  private val CANCELLED = Regex("(?i)cancel|no (class|lecture|lesson)|geen (les|college)|afgelast|vervalt")

  /**
   * Every page of a Canvas list (it sends at most per_page items at a time, 100 at most), up to
   * [maxPages] pages, so a long semester's events and assignments aren't cut off.
   */
  private suspend fun list(path: String, maxPages: Int = 10): JSONArray {
    val perPage = Regex("per_page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 10
    val out = JSONArray()
    for (page in 1..maxPages) {
      val sep = if ('?' in path) '&' else '?'
      val arr = JSONArray(LmsHttp.get("$base/api/v1/$path${sep}page=$page", token))
      for (i in 0 until arr.length()) out.put(arr.get(i))
      if (arr.length() < perPage) break
    }
    return out
  }

  private fun parseCalendarArray(calArr: JSONArray, defaultKind: String? = null): List<Pair<String, LmsCalendarItem>> {
    val out = mutableListOf<Pair<String, LmsCalendarItem>>()
    for (i in 0 until calArr.length()) {
      val ev = calArr.optJSONObject(i) ?: continue
      val title = ev.optString("title").ifBlank { continue }
      val desc = Html.toText(ev.optString("description"))
      val allDay = ev.optBoolean("all_day", false)
      val startDt = AcademicClassifier.isoToLocalDateTime(ev.optString("start_at")) ?: continue
      val endDt = AcademicClassifier.isoToLocalDateTime(ev.optString("end_at"))
      val kind = AcademicClassifier.classifyCollegeEvent(
        summary = title,
        description = desc,
        allDay = allDay,
        explicitKind = if (defaultKind == "assignment") {
          if (looksLikeExam(title)) "EXAM" else "ASSIGNMENT"
        } else null
      )
      val st = if (allDay || kind == "HOLIDAY") "" else startDt.second.ifBlank { "09:00" }
      val et = if (st.isBlank()) "" else endDt?.second?.takeIf { it.isNotBlank() } ?: addOneHour(st)
      val ctx = ev.optString("context_code")
      out += ctx to LmsCalendarItem(
        uid = "canvas:cal:${ev.optString("id", title.hashCode().toString())}:${startDt.first}",
        title = title,
        kind = kind,
        date = startDt.first,
        startTime = st,
        endTime = et,
        location = ev.optString("location_name").ifBlank { ev.optString("location_address") },
        description = desc.take(600),
        allDay = st.isBlank()
      )
    }
    return out
  }

  override suspend fun courses(): List<LmsCourse> {
    val now = System.currentTimeMillis()
    val startDate = localDay(now - 150L * 86_400_000L)
    val endDate = localDay(now + 240L * 86_400_000L)
    val courses = list("courses?enrollment_state=active&include[]=syllabus_body&per_page=100")
    // Account/user-level calendar events capture campus-wide holidays and dates outside course filters.
    val globalCal = runCatching {
      val arr = list("calendar_events?type=event&start_date=$startDate&end_date=$endDate&per_page=100")
      parseCalendarArray(arr)
    }.getOrDefault(emptyList())

    val activeCourses = (0 until courses.length()).mapNotNull { courses.optJSONObject(it) }
      .filter { !it.optBoolean("access_restricted_by_date", false) && it.has("name") }

    val schedulePageRe = Regex("(?i)(calendar|schedule|timetable|roster|rooster|lessen|planning|overview|exam)")

    // Courses load side by side (four at a time) instead of one after another: each course is a dozen
    // requests that mostly wait on the network.
    val gate = kotlinx.coroutines.sync.Semaphore(4)
    return kotlinx.coroutines.coroutineScope {
      activeCourses.mapIndexed { idx, c ->
        async(kotlinx.coroutines.Dispatchers.IO) { gate.withPermit {
        val id = c.getLong("id")
        val courseName = c.optString("name").trim()
        val topics = mutableListOf<LmsTopic>()
        val events = mutableListOf<LmsCalendarItem>()
        val files = mutableListOf<LmsFileItem>()

        val rawSyllabus = c.optString("syllabus_body", "")
        val syllabus = Html.toText(rawSyllabus)
        if (syllabus.length > 20) {
          topics += LmsTopic("Syllabus", syllabus)
          events += AcademicClassifier.extractEventsFromHtmlTables(rawSyllabus, "canvas:$id:syl", courseName)
          events += AcademicClassifier.extractEventsFromText(syllabus, "canvas:$id:syl", courseName, allowLectures = schedulePageRe.containsMatchIn(syllabus))
        }

        val fetchedSlugs = HashSet<String>()
        fun processPageHtml(pageTitle: String, slugKey: String, bodyHtml: String) {
          val plain = Html.toText(bodyHtml)
          if (plain.length > 40) topics += LmsTopic(pageTitle, plain)
          // Another group's schedule ("Calendar work students"): kept as a page, not put on the calendar.
          if (AcademicClassifier.WORK_STUDENTS_RE.containsMatchIn(pageTitle) || AcademicClassifier.WORK_STUDENTS_RE.containsMatchIn(slugKey)) return
          val isSchedulePage = schedulePageRe.containsMatchIn(pageTitle) || schedulePageRe.containsMatchIn(slugKey)
          val tableEvents = AcademicClassifier.extractEventsFromHtmlTables(bodyHtml, "canvas:$id:pg:$slugKey", courseName)
          events += tableEvents
          if (tableEvents.isEmpty()) {
            events += AcademicClassifier.extractEventsFromText(plain, "canvas:$id:pg:$slugKey", pageTitle, allowLectures = isSchedulePage)
          }
        }

        // 1. Course Front Page (many universities embed the course timetable right on Home/Front Page)
        runCatching {
          val fp = JSONObject(LmsHttp.get("$base/api/v1/courses/$id/front_page", token))
          val fpSlug = fp.optString("url", "front_page")
          val fpBody = fp.optString("body")
          if (fpBody.isNotBlank()) {
            fetchedSlugs += fpSlug
            processPageHtml(fp.optString("title", "Front page"), fpSlug, fpBody)
          }
        }

        // 2. Prioritize Calendar / Schedule / Timetable pages before recency cap!
        runCatching {
          val pages = list("courses/$id/pages?per_page=50&sort=updated_at&order=desc")
          val allMeta = (0 until pages.length()).mapNotNull { pages.optJSONObject(it) }
          val prioritized = (
            allMeta.filter {
              schedulePageRe.containsMatchIn(it.optString("url")) || schedulePageRe.containsMatchIn(it.optString("title"))
            } + allMeta
            ).distinctBy { it.optString("url") }.take(20)

          for (meta in prioritized) {
            val slug = meta.optString("url").orEmpty()
            if (slug.isBlank() || !fetchedSlugs.add(slug)) continue
            val page = JSONObject(LmsHttp.get("$base/api/v1/courses/$id/pages/$slug", token))
            processPageHtml(page.optString("title", slug), slug, page.optString("body"))
          }
        }
        val assignments = runCatching {
          val a = list("courses/$id/assignments?per_page=100&order_by=due_at")
          (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { x ->
            val title = x.optString("name", "Assignment")
            val dt = AcademicClassifier.isoToLocalDateTime(x.optString("due_at"))
            val isExam = looksLikeExam(title)
            if (dt != null && dt.first.isNotBlank()) {
              val st = dt.second.ifBlank { "23:00" }
              events += LmsCalendarItem(
                uid = "canvas:assign:${x.optLong("id", title.hashCode().toLong())}:${dt.first}",
                title = title,
                kind = if (isExam) "EXAM" else "ASSIGNMENT",
                date = dt.first,
                startTime = st,
                endTime = addOneHour(st),
                description = Html.toText(x.optString("description")).take(500),
                allDay = false
              )
            }
            LmsAssignment(title, dt?.first.orEmpty(), isExam)
          }
        }.getOrDefault(emptyList())

        // Calendar events for the course (full semester range: lectures, exams, holidays)
        // Assignments come from the assignments list above; their calendar copies would show twice.
        for (calType in listOf("event")) {
          runCatching {
            val calArr = list("calendar_events?context_codes[]=course_$id&type=$calType&start_date=$startDate&end_date=$endDate&per_page=100")
            events += parseCalendarArray(calArr, calType).map { it.second }
          }
        }
        // Attach matching global events + any general holiday notices on the first active course.
        for ((ctx, ev) in globalCal) {
          if (ctx == "course_$id" || (idx == 0 && !ctx.startsWith("course_"))) {
            events += ev
          }
        }

        // Modules ("Week 3 – 5 October", "Lecture 4 (12/10)"): each week's lecture date.
        runCatching {
          val mods = list("courses/$id/modules?include[]=items&per_page=50")
          for (m in 0 until mods.length()) {
            val mod = mods.optJSONObject(m) ?: continue
            val items = mod.optJSONArray("items")
            val lines = listOf(mod.optString("name")) + (0 until (items?.length() ?: 0)).mapNotNull { items?.optJSONObject(it)?.optString("title") }
            events += AcademicClassifier.extractEventsFromText(lines.joinToString("\n"), "canvas:$id:mod:$m", mod.optString("name").ifBlank { courseName }, allowLectures = true)
              .filter { it.kind != "ASSIGNMENT" }
          }
        }

        // Announcements (often carry exam schedule notices, holidays, and class cancellations)
        runCatching {
          val ann = list("courses/$id/discussion_topics?only_announcements=true&per_page=15")
          for (i in 0 until ann.length()) {
            val aObj = ann.optJSONObject(i) ?: continue
            val annTitle = aObj.optString("title", "Announcement")
            val msg = Html.toText(aObj.optString("message"))
            events += AcademicClassifier.extractEventsFromText("$annTitle\n$msg", "canvas:$id:ann:$i", annTitle)
              // Assignments come from the assignments list; lecture dates and exams are kept, named after
              // the announcement rather than a sentence of it.
              .filter { it.kind != "ASSIGNMENT" }
              .map { e ->
                // The whole announcement goes along, so a later step can see what it changes (moved
                // "from Thursday", a new room, a cancellation).
                val whole = (annTitle + "\n" + msg).take(1500)
                when {
                  CANCELLED.containsMatchIn(e.description) -> e.copy(title = "Cancelled: ${annTitle.take(90)}", kind = "EVENT", description = whole)
                  e.kind == "LECTURE" -> e.copy(title = "Lecture · ${annTitle.take(90)}", description = whole)
                  else -> e.copy(title = annTitle.take(110), description = whole)
                }
              }
          }
        }

        // Course files (PDF, PPTX, DOCX, XLSX, images)
        runCatching {
          val fArr = list("courses/$id/files?per_page=40&sort=updated_at&order=desc")
          for (i in 0 until fArr.length()) {
            val fObj = fArr.optJSONObject(i) ?: continue
            val fname = fObj.optString("display_name").ifBlank { fObj.optString("filename") }.trim()
            val fType = com.example.data.docs.DocumentText.typeOf(fname, fObj.optString("content-type")) ?: continue
            val dl = fObj.optString("url")
            if (dl.isBlank()) continue
            val fSize = fObj.optLong("size", 0L)
            if (fSize > 35L * 1024 * 1024) continue
            files += LmsFileItem(
              externalId = "canvas:file:${fObj.optString("id", fname)}",
              title = fname,
              url = fObj.optString("html_url").ifBlank { dl },
              fileType = fType,
              remoteUpdatedAt = fObj.optString("updated_at"),
              sizeBytes = fSize,
              downloadUrl = dl,
              bearerToken = token,
              contextHint = "Canvas course file · $courseName"
            )
          }
        }

        LmsCourse(
          name = courseName,
          code = c.optString("course_code").trim(),
          topics = topics,
          assignments = assignments,
          events = AcademicClassifier.combineLectures(events.distinctBy { it.uid }),
          files = files.distinctBy { it.externalId }
        )
      } }
      }.awaitAll()
    }
  }

}

/**
 * Moodle, with a web-service token (Profile > Preferences > Security keys, "Moodle mobile web
 * service"). Reads enrolled courses, each section's summary and activities, assignments, calendar events, and files.
 */
class MoodleSource(baseUrl: String, private val token: String) : LmsSource {
  override val label = "Moodle"
  private val base = LmsHttp.moodleRoot(baseUrl)

  private suspend fun call(function: String, vararg args: Pair<String, String>): Any {
    val url = "$base/webservice/rest/server.php".toHttpUrlOrNull()?.newBuilder()
      ?.addQueryParameter("wstoken", token)
      ?.addQueryParameter("moodlewsrestformat", "json")
      ?.addQueryParameter("wsfunction", function)
      ?.apply { args.forEach { (k, v) -> addQueryParameter(k, v) } }
      ?.build() ?: throw LmsException("That isn't a valid Moodle address.")
    val text = LmsHttp.get(url.toString())
    val json: Any = if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
    if (json is JSONObject && json.has("exception")) throw LmsException("Moodle: ${json.optString("message", "the request failed")}")
    return json
  }

  override suspend fun courses(): List<LmsCourse> {
    val me = call("core_webservice_get_site_info") as JSONObject
    val list = call("core_enrol_get_users_courses", "userid" to me.getLong("userid").toString()) as JSONArray
    val courses = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
    val assignmentsByCourse = runCatching {
      val args = courses.mapIndexed { i, c -> "courseids[$i]" to c.getLong("id").toString() }.toTypedArray()
      val res = call("mod_assign_get_assignments", *args) as JSONObject
      val arr = res.optJSONArray("courses") ?: JSONArray()
      (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.associate { c ->
        val a = c.optJSONArray("assignments") ?: JSONArray()
        c.getLong("id") to (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { x ->
          val title = x.optString("name", "Assignment")
          val due = x.optLong("duedate", 0L)
          val dueDay = if (due > 0) localDay(due * 1000) else ""
          val dueClock = if (due > 0) localClock(due * 1000) else ""
          LmsAssignment(title, dueDay, looksLikeExam(title)) to (x.optLong("id", title.hashCode().toLong()) to dueClock)
        }
      }
    }.getOrDefault(emptyMap())

    val calendarEventsByCourse = runCatching {
      val args = courses.mapIndexed { i, c -> "events[courseids][$i]" to c.getLong("id").toString() }.toTypedArray()
      val res = call("core_calendar_get_calendar_events", *args) as JSONObject
      val arr = res.optJSONArray("events") ?: JSONArray()
      (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.groupBy { it.optLong("courseid", 0L) }
    }.getOrDefault(emptyMap())

    return courses.map { c ->
      val id = c.getLong("id")
      val courseName = Html.toText(c.optString("fullname")).ifBlank { c.optString("shortname") }
      val topics = mutableListOf<LmsTopic>()
      val events = mutableListOf<LmsCalendarItem>()
      val files = mutableListOf<LmsFileItem>()

      Html.toText(c.optString("summary")).takeIf { it.length > 20 }?.let { topics += LmsTopic("Course overview", it) }
      runCatching {
        val sections = call("core_course_get_contents", "courseid" to id.toString()) as JSONArray
        for (i in 0 until sections.length()) {
          val s = sections.optJSONObject(i) ?: continue
          val secName = s.optString("name").ifBlank { "Section ${i + 1}" }
          val modules = s.optJSONArray("modules") ?: JSONArray()
          val text = buildString {
            append(Html.toText(s.optString("summary")))
            for (m in 0 until modules.length()) {
              val mod = modules.optJSONObject(m) ?: continue
              append("\n- ").append(mod.optString("name"))
              Html.toText(mod.optString("description")).takeIf { it.isNotBlank() }?.let { append(": ").append(it.take(600)) }
              val contents = mod.optJSONArray("contents")
              if (contents != null) {
                for (ci in 0 until contents.length()) {
                  val fObj = contents.optJSONObject(ci) ?: continue
                  if (fObj.optString("type") != "file") continue
                  val fname = fObj.optString("filename").trim()
                  val fType = com.example.data.docs.DocumentText.typeOf(fname) ?: continue
                  val rawUrl = fObj.optString("fileurl").ifBlank { continue }
                  val dlUrl = if (rawUrl.contains("?")) "$rawUrl&token=$token" else "$rawUrl?token=$token"
                  val fSize = fObj.optLong("filesize", 0L)
                  if (fSize > 35L * 1024 * 1024) continue
                  files += LmsFileItem(
                    externalId = "moodle:file:$id:$fname",
                    title = fname,
                    url = rawUrl,
                    fileType = fType,
                    remoteUpdatedAt = fObj.optLong("timemodified", 0L).toString(),
                    sizeBytes = fSize,
                    downloadUrl = dlUrl,
                    contextHint = "Moodle module $secName · $courseName"
                  )
                }
              }
            }
          }.trim()
          if (text.length > 20) topics += LmsTopic(secName, text)
        }
      }

      val rawAssigns = assignmentsByCourse[id].orEmpty()
      for ((a, meta) in rawAssigns) {
        if (a.dueDate.isNotBlank()) {
          val st = meta.second.ifBlank { "23:00" }
          events += LmsCalendarItem(
            uid = "moodle:assign:${meta.first}:${a.dueDate}",
            title = a.title,
            kind = if (a.isExam) "EXAM" else "ASSIGNMENT",
            date = a.dueDate,
            startTime = st,
            endTime = addOneHour(st)
          )
        }
      }
      for (ev in calendarEventsByCourse[id].orEmpty()) {
        val title = ev.optString("name").ifBlank { continue }
        val desc = Html.toText(ev.optString("description"))
        val startSec = ev.optLong("timestart", 0L)
        if (startSec <= 0L) continue
        val durSec = ev.optLong("timeduration", 3600L).coerceAtLeast(1800L)
        val kind = AcademicClassifier.classifyCollegeEvent(title, desc)
        val date = localDay(startSec * 1000)
        val st = if (kind == "HOLIDAY") "" else localClock(startSec * 1000)
        val et = if (st.isBlank()) "" else localClock((startSec + durSec) * 1000)
        events += LmsCalendarItem(
          uid = "moodle:cal:${ev.optLong("id", startSec)}:$date",
          title = title,
          kind = kind,
          date = date,
          startTime = st,
          endTime = et,
          location = ev.optString("location"),
          description = desc.take(600),
          allDay = st.isBlank()
        )
      }

      LmsCourse(
        name = courseName,
        code = c.optString("shortname").trim(),
        topics = topics,
        assignments = rawAssigns.map { it.first },
        events = AcademicClassifier.combineLectures(events.distinctBy { it.uid }),
        files = files.distinctBy { it.externalId }
      )
    }
  }
}

/**
 * Google Classroom, with an access token from Google sign-in (read-only course, coursework and
 * material scopes). Reads active courses, coursework, materials, calendar deadlines, announcements, and attached Drive files.
 */
class ClassroomSource(private val accessToken: String) : LmsSource {
  override val label = "Google Classroom"
  private val api = "https://classroom.googleapis.com/v1"

  private suspend fun get(path: String): JSONObject = JSONObject(LmsHttp.get("$api/$path", accessToken))

  override suspend fun courses(): List<LmsCourse> {
    val list = get("courses?courseStates=ACTIVE&pageSize=50").optJSONArray("courses") ?: JSONArray()
    return (0 until list.length()).mapNotNull { list.optJSONObject(it) }.map { c ->
      val id = c.getString("id")
      val courseName = c.optString("name").trim()
      val topics = mutableListOf<LmsTopic>()
      val events = mutableListOf<LmsCalendarItem>()
      val files = mutableListOf<LmsFileItem>()

      c.optString("description").takeIf { it.length > 20 }?.let { topics += LmsTopic("Course overview", it) }
      runCatching {
        val materials = get("courses/$id/courseWorkMaterials?pageSize=30").optJSONArray("courseWorkMaterial") ?: JSONArray()
        for (i in 0 until materials.length()) {
          val m = materials.optJSONObject(i) ?: continue
          val matTitle = m.optString("title", "Material")
          val text = (m.optString("description") + "\n" + materialLinks(m.optJSONArray("materials"))).trim()
          if (text.length > 10) topics += LmsTopic(matTitle, text)
          collectDriveFiles(m.optJSONArray("materials"), "Classroom material · $matTitle · $courseName", files)
        }
      }
      runCatching {
        val posts = get("courses/$id/announcements?pageSize=10").optJSONArray("announcements") ?: JSONArray()
        val annTexts = mutableListOf<String>()
        for (i in 0 until posts.length()) {
          val p = posts.optJSONObject(i) ?: continue
          val t = p.optString("text").trim()
          if (t.isNotBlank()) {
            annTexts += t
            events += AcademicClassifier.extractEventsFromText(t, "classroom:$id:ann:$i", courseName)
          }
          collectDriveFiles(p.optJSONArray("materials"), "Classroom announcement · $courseName", files)
        }
        val text = annTexts.joinToString("\n\n")
        if (text.length > 20) topics += LmsTopic("Announcements", text)
      }
      val work = runCatching {
        val arr = get("courses/$id/courseWork?pageSize=50").optJSONArray("courseWork") ?: JSONArray()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { w ->
          val title = w.optString("title", "Assignment")
          val dueDt = classroomDueDateTime(w)
          val isExam = looksLikeExam(title)
          if (dueDt != null && dueDt.first.isNotBlank()) {
            events += LmsCalendarItem(
              uid = "classroom:work:${w.optString("id", title.hashCode().toString())}:${dueDt.first}",
              title = title,
              kind = if (isExam) "EXAM" else "ASSIGNMENT",
              date = dueDt.first,
              startTime = dueDt.second,
              endTime = addOneHour(dueDt.second),
              description = w.optString("description").take(500)
            )
          }
          collectDriveFiles(w.optJSONArray("materials"), "Classroom coursework · $title · $courseName", files)
          LmsAssignment(title, dueDt?.first.orEmpty(), isExam)
        }
      }.getOrDefault(emptyList())
      LmsCourse(
        name = courseName,
        code = c.optString("section").trim(),
        topics = topics,
        assignments = work,
        events = AcademicClassifier.combineLectures(events.distinctBy { it.uid }),
        files = files.distinctBy { it.externalId }
      )
    }
  }

  private fun collectDriveFiles(materials: JSONArray?, hint: String, out: MutableList<LmsFileItem>) {
    materials ?: return
    for (i in 0 until materials.length()) {
      val df = materials.optJSONObject(i)?.optJSONObject("driveFile")?.optJSONObject("driveFile") ?: continue
      val fId = df.optString("id").ifBlank { continue }
      val fTitle = df.optString("title").trim()
      val fType = com.example.data.docs.DocumentText.typeOf(fTitle) ?: continue
      val alt = df.optString("alternateLink")
      out += LmsFileItem(
        externalId = "classroom:drive:$fId",
        title = fTitle,
        url = alt,
        fileType = fType,
        downloadUrl = "https://www.googleapis.com/drive/v3/files/$fId?alt=media",
        bearerToken = accessToken,
        googleDriveFileId = fId,
        contextHint = hint
      )
    }
  }

  private fun materialLinks(materials: JSONArray?): String {
    materials ?: return ""
    return (0 until materials.length()).mapNotNull { materials.optJSONObject(it) }.mapNotNull { m ->
      m.optJSONObject("driveFile")?.optJSONObject("driveFile")?.let { "- ${it.optString("title")}: ${it.optString("alternateLink")}" }
        ?: m.optJSONObject("link")?.let { "- ${it.optString("title", it.optString("url"))}: ${it.optString("url")}" }
        ?: m.optJSONObject("youtubeVideo")?.let { "- ${it.optString("title")}: ${it.optString("alternateLink")}" }
    }.joinToString("\n")
  }

  private fun classroomDueDateTime(w: JSONObject): Pair<String, String>? {
    val d = w.optJSONObject("dueDate") ?: return null
    val t = w.optJSONObject("dueTime")
    val iso = "%04d-%02d-%02dT%02d:%02d:00Z".format(d.optInt("year"), d.optInt("month"), d.optInt("day"), t?.optInt("hours") ?: 23, t?.optInt("minutes") ?: 59)
    return AcademicClassifier.isoToLocalDateTime(iso)
  }

  /** Classroom gives the due date and time in UTC as separate parts. */
  private fun classroomDue(w: JSONObject): String = classroomDueDateTime(w)?.first.orEmpty()
}
