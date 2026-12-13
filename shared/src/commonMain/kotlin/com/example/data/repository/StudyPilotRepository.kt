package com.example.data.repository

import com.example.data.ai.rag.KnowledgeIndex
import com.example.data.ai.rag.KnowledgePassage
import com.example.data.remote.ChatLinkFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.example.data.ai.ChatKnowledgeExtractor
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import com.example.data.ai.LocalAiEngine
import com.example.data.local.StudyPilotDao
import com.example.data.model.ExtractedConcept
import com.example.data.model.ImportedChat
import com.example.data.model.QuizAttempt
import com.example.data.model.QuizConfig
import com.example.data.model.QuizQuestion
import com.example.data.model.StudyTask
import com.example.data.model.StudyTopic
import com.example.data.model.Subject
import com.example.data.model.TimetableSession
import com.example.data.model.TutorMessageEntity
import com.example.data.model.TutorSession
import com.example.data.remote.EvaluationResult
import com.example.data.ai.StudyAi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.example.platform.CloudStore
import com.example.platform.KeyValueStore

private fun Map<String, Any?>.str(key: String): String? = this[key] as? String
private fun Map<String, Any?>.bool(key: String): Boolean? = this[key] as? Boolean


class StudyPilotRepository(
  private val dao: StudyPilotDao,
  /** Remembers which profiles already got (or deleted) sample data. Null in tests. */
  private val prefs: KeyValueStore? = null,
  /** Cloud backup for Google-signed-in users; [CloudStore.None] when unavailable. */
  private val cloud: CloudStore = CloudStore.None,
  val ai: StudyAi = StudyAi(),
  /** Sync ids of study_topics rows; see [QuizSources]. */
  stableTopicIds: suspend (List<Long>) -> Map<Long, String> = { emptyMap() }
) {

  /** Turns tutor conversations, imported chats and concepts into quiz topics. */
  val quizSources = QuizSources(dao, prefs, stableTopicIds)

  fun markSampleDataDeleted(userId: String) {
    val targetUserId = userId.ifBlank { "guest_user" }
    prefs?.edit {
      putBoolean("sample_data_deleted_$targetUserId", true)
      putBoolean("has_seeded_sample_data_$targetUserId", true)
    }
  }

  suspend fun deleteAllSampleData(userId: String) {
    val targetUserId = userId.ifBlank { "guest_user" }
    markSampleDataDeleted(targetUserId)
    deleteUserData(targetUserId)
  }

  private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
  private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

  fun getTodayDateString(): String = dateFormat.format(Date())

  fun getSubjectsForUser(userId: String): Flow<List<Subject>> = dao.getSubjectsForUser(userId)
  fun getSessionsForUser(userId: String): Flow<List<TimetableSession>> = dao.getSessionsForUser(userId)
  fun getTopicsForUser(userId: String): Flow<List<StudyTopic>> = dao.getTopicsForUser(userId)
  fun getTasksForUser(userId: String): Flow<List<StudyTask>> = dao.getTasksForUser(userId)
  fun getQuizAttemptsForUser(userId: String): Flow<List<QuizAttempt>> = dao.getQuizAttemptsForUser(userId)
  fun getTutorSessionsForUser(userId: String): Flow<List<TutorSession>> = dao.getTutorSessionsForUser(userId)
  fun getScheduleFormatsForUser(userId: String): Flow<List<com.example.data.model.ScheduleFormat>> = dao.getScheduleFormatsForUser(userId)

  /**
   * Cloud sync only applies to the cloud user who is signed in on this device (Google sign-in).
   * Firestore rules allow each user to touch only users/{their uid}, so anything else would be rejected.
   */
  fun isCloudUser(userId: String): Boolean = userId.isNotBlank() && cloud.currentUserId() == userId

  private fun syncToFirestore(path: String, data: Map<String, Any?>) {
    if (!isCloudUser(path.removePrefix("users/").substringBefore("/"))) return
    cloud.set(path, data)
  }

  suspend fun getSessionById(id: Long): TimetableSession? = dao.getSessionById(id)

  fun saveUserProfile(user: com.example.data.model.UserProfile) {
    syncToFirestore(
      "users/${user.id}",
      mapOf(
        "id" to user.id,
        "name" to user.name,
        "email" to user.email,
        "role" to user.role,
        "university" to user.university,
        "studentId" to user.studentId,
        "avatarInitials" to user.avatarInitials,
        "authProvider" to user.authProvider,
        "lastLoginTime" to user.lastLoginTime
      )
    )
  }

  private fun deleteFromFirestore(path: String) {
    if (!isCloudUser(path.removePrefix("users/").substringBefore("/"))) return
    cloud.delete(path)
  }

  suspend fun deleteUserData(userId: String) {
    dao.deleteQuestionsForUser(userId)
    dao.deleteSubjectsForUser(userId)
    dao.deleteSessionsForUser(userId)
    dao.deleteTopicsForUser(userId)
    dao.deleteTasksForUser(userId)
    dao.deleteQuizAttemptsForUser(userId)
    dao.clearTutorHistoryForUser(userId)
    dao.deleteScheduleFormatsForUser(userId)
    dao.deleteExtractedConceptsForUser(userId)
    dao.deleteImportedChatsForUser(userId)
    if (!isCloudUser(userId)) return
    cloud.delete("users/$userId")
    for (collection in CLOUD_COLLECTIONS) cloud.deleteCollection("users/$userId/$collection")
  }

  /** Copies cloud subjects, sessions and tasks this device doesn't have yet. Returns false if the cloud was unreachable. */
  suspend fun pullUserDataFromFirestore(userId: String): Boolean {
    if (!isCloudUser(userId)) return false
    return try {
      coroutineScope {
        val subjectsDeferred = async { cloud.list("users/$userId/subjects") }
        val sessionsDeferred = async { cloud.list("users/$userId/sessions") }
        val tasksDeferred = async { cloud.list("users/$userId/tasks") }
        val localSubjectsDeferred = async { dao.getSubjectsForUser(userId).first() }
        val localSessionsDeferred = async { dao.getSessionsListForUser(userId) }
        val localTasksDeferred = async { dao.getTasksForUser(userId).first() }

        val subjectsSnap = subjectsDeferred.await()
        if (subjectsSnap.isNotEmpty()) {
          val currentCodes = localSubjectsDeferred.await().mapTo(HashSet()) { it.code }
          val newSubjects = subjectsSnap.mapNotNull { doc ->
            val name = doc.str("name") ?: ""
            val code = doc.str("code") ?: ""
            val color = doc.str("colorHex") ?: "#4F6D7A"
            if (name.isNotBlank() && !currentCodes.contains(code)) {
              Subject(userId = userId, name = name, code = code, colorHex = color)
            } else null
          }
          if (newSubjects.isNotEmpty()) dao.insertSubjects(newSubjects)
        }

        val sessionsSnap = sessionsDeferred.await()
        if (sessionsSnap.isNotEmpty()) {
          val currentKeys = localSessionsDeferred.await().mapTo(HashSet()) { "${it.date}_${it.startTime}_${it.subjectName}" }
          val newSessions = sessionsSnap.mapNotNull { doc ->
            val date = doc.str("date") ?: ""
            val startTime = doc.str("startTime") ?: ""
            val subjectName = doc.str("subjectName") ?: ""
            val key = "${date}_${startTime}_${subjectName}"
            if (date.isNotBlank() && !currentKeys.contains(key)) {
              TimetableSession(
                userId = userId,
                subjectId = doc.str("subjectId")?.toLongOrNull() ?: 0L,
                subjectName = subjectName,
                topic = doc.str("topic") ?: "",
                date = date,
                startTime = startTime,
                endTime = doc.str("endTime") ?: "",
                location = doc.str("location") ?: "",
                notes = doc.str("notes") ?: "",
                recurringDays = doc.str("recurringDays") ?: "",
                isAlarmEnabled = doc.bool("isAlarmEnabled") ?: doc.bool("alarmEnabled") ?: true
              )
            } else null
          }
          if (newSessions.isNotEmpty()) dao.insertSessions(newSessions)
        }

        val tasksSnap = tasksDeferred.await()
        if (tasksSnap.isNotEmpty()) {
          val currentTitles = localTasksDeferred.await().mapTo(HashSet()) { it.title }
          val todayStr = getTodayDateString()
          val newTasks = tasksSnap.mapNotNull { doc ->
            val title = doc.str("title") ?: ""
            if (title.isNotBlank() && !currentTitles.contains(title)) {
              StudyTask(
                userId = userId,
                subjectName = doc.str("subjectName") ?: "General Studies",
                title = title,
                dueDate = doc.str("dueDate") ?: todayStr,
                type = doc.str("type") ?: doc.str("taskType") ?: "ASSIGNMENT",
                isCompleted = doc.bool("isCompleted") ?: false,
                priority = doc.str("priority") ?: "MEDIUM"
              )
            } else null
          }
          if (newTasks.isNotEmpty()) dao.insertTasks(newTasks)
        }
      }
      true
    } catch (e: Exception) {
      com.example.platform.Log.w(TAG, "Cloud pull failed", e)
      false
    }
  }

  // --- CRUD Operations ---
  suspend fun addSubject(name: String, code: String, colorHex: String, userId: String = ""): Long {
    val id = dao.insertSubject(Subject(userId = userId, name = name, code = code, colorHex = colorHex))
    if (userId.isNotBlank()) {
      syncToFirestore("users/$userId/subjects/$id", mapOf(
        "id" to id.toString(),
        "userId" to userId,
        "name" to name,
        "code" to code,
        "colorHex" to colorHex,
        "createdAt" to System.currentTimeMillis()
      ))
    }
    return id
  }

  suspend fun deleteSubject(subject: Subject) {
    // Topics the student made stay, under General; ones imported from a course site go with it.
    val owned = if (subject.userId.isNotBlank()) dao.getTopicsForUser(subject.userId).first() else dao.getAllTopics().first()
    val (imported, own) = owned.filter { it.subjectId == subject.id }.partition { it.sourceType == "IMPORTED_LMS" }
    imported.forEach { deleteTopic(it.id, subject.userId) }
    dao.getCourseDocumentHeaders(subject.userId).filter { it.subjectId == subject.id && it.localPath.isNotBlank() }
      .forEach { runCatching { java.io.File(it.localPath).delete() } }
    dao.deleteCourseDocumentsForSubject(subject.userId, subject.id)
    if (subject.userId.isNotBlank()) {
      dao.getExtractedConceptsForUser(subject.userId).first()
        .filter { it.sourceChatId == 0L && it.subjectId == subject.id }
        .forEach { dao.deleteExtractedConceptById(it.id) }
    }
    val moved = own.map { it.copy(subjectId = 0L, subjectName = "General") }
    if (moved.isNotEmpty()) dao.updateTopics(moved)
    dao.deleteSubject(subject)
    courseCache = null
    if (subject.userId.isNotBlank()) {
      deleteFromFirestore("users/${subject.userId}/subjects/${subject.id}")
      markSampleDataDeleted(subject.userId)
    }
  }

  private fun sessionDocument(session: TimetableSession, id: Long) = mapOf(
    "id" to id.toString(),
    "userId" to session.userId,
    "subjectId" to session.subjectId.toString(),
    "subjectName" to session.subjectName,
    "topic" to session.topic,
    "date" to session.date,
    "startTime" to session.startTime,
    "endTime" to session.endTime,
    "location" to session.location,
    "notes" to session.notes,
    "recurringDays" to session.recurringDays,
    "status" to session.status,
    "isAlarmEnabled" to session.isAlarmEnabled,
    "source" to session.source,
    "eventKind" to session.eventKind
  )

  suspend fun addSession(session: TimetableSession): Long {
    val id = dao.insertSession(session)
    syncToFirestore("users/${session.userId}/sessions/$id", sessionDocument(session, id))
    return id
  }

  suspend fun updateSession(session: TimetableSession) {
    dao.updateSession(session)
    syncToFirestore("users/${session.userId}/sessions/${session.id}", sessionDocument(session, session.id))
  }

  /**
   * The same class at the same time, however a source subtitled it ("Navigation and Intelligent
   * Vehicles" and "Navigation and Intelligent Vehicles · Werkcollege"): its day, start and name.
   */
  fun classKey(s: TimetableSession): String =
    "${s.date}|${s.startTime}|${s.topic.substringBefore(" · ").trim().lowercase()}"

  /**
   * Applies the student's choices for classes listed twice (under two subjects): for a key chosen
   * to keep under one subject, the copies under other subjects are removed, also when an import
   * brings them back. "BOTH" keeps them all. Returns how many were removed.
   */
  suspend fun applyClassChoices(userId: String, choices: Map<String, String>): Int {
    if (choices.values.all { it == "BOTH" }) return 0
    val extra = dao.getSessionsListForUser(userId).filter { s ->
      s.isCollegeEvent && s.eventKind.equals("LECTURE", true) &&
        choices[classKey(s)]?.let { kept -> kept != "BOTH" && !s.subjectName.equals(kept, true) } == true
    }
    extra.forEach { dao.deleteSessionById(it.id) }
    return extra.size
  }

  suspend fun deleteSession(id: Long, userId: String = "") {
    dao.deleteSessionById(id)
    if (userId.isNotBlank()) {
      deleteFromFirestore("users/$userId/sessions/$id")
      markSampleDataDeleted(userId)
    }
  }

  suspend fun addSessions(sessions: List<TimetableSession>) {
    if (sessions.isEmpty()) return
    dao.insertSessions(sessions)
  }

  suspend fun clearSessionsForDate(date: String, userId: String = "") {
    if (userId.isNotBlank()) {
      dao.deleteSessionsForDateAndUser(userId, date)
    } else {
      dao.deleteSessionsForDate(date)
    }
  }

  suspend fun replaceSessionsForDate(date: String, sessions: List<TimetableSession>, userId: String = "") {
    if (userId.isNotBlank()) {
      dao.replaceSessionsForDateAndUser(userId, date, sessions)
    } else {
      dao.replaceSessionsForDate(date, sessions)
    }
  }

  suspend fun addScheduleFormat(format: com.example.data.model.ScheduleFormat): Long {
    return dao.insertScheduleFormat(format)
  }

  suspend fun deleteScheduleFormat(id: Long) {
    dao.deleteScheduleFormatById(id)
  }

  suspend fun addTopic(topic: StudyTopic): Long {
    val id = dao.insertTopic(topic)
    if (topic.userId.isNotBlank()) {
      syncToFirestore("users/${topic.userId}/topics/$id", mapOf(
        "id" to id.toString(),
        "userId" to topic.userId,
        "subjectId" to topic.subjectId.toString(),
        "subjectName" to topic.subjectName,
        "title" to topic.title,
        "dateStudied" to topic.dateStudied,
        "masteryLevel" to topic.masteryLevel,
        "descriptionNotes" to topic.descriptionNotes
      ))
    }
    return id
  }

  suspend fun updateTopic(topic: StudyTopic) {
    dao.updateTopic(topic)
    if (topic.userId.isNotBlank()) {
      syncToFirestore("users/${topic.userId}/topics/${topic.id}", mapOf(
        "id" to topic.id.toString(),
        "userId" to topic.userId,
        "subjectId" to topic.subjectId.toString(),
        "subjectName" to topic.subjectName,
        "title" to topic.title,
        "dateStudied" to topic.dateStudied,
        "masteryLevel" to topic.masteryLevel,
        "descriptionNotes" to topic.descriptionNotes
      ))
    }
  }

  suspend fun deleteTopic(id: Long, userId: String = "") {
    dao.getTopicById(id)?.let { quizSources.onTopicDeleted(it) }
    // Its questions go with it; nothing else uses them.
    dao.getQuestionsForTopicIds(listOf(id)).map { it.id }.takeIf { it.isNotEmpty() }?.let { dao.deleteQuestionsByIds(it) }
    dao.deleteTopicById(id)
    if (userId.isNotBlank()) {
      deleteFromFirestore("users/$userId/topics/$id")
      markSampleDataDeleted(userId)
    }
  }

  suspend fun addTask(task: StudyTask): Long {
    val id = dao.insertTask(task)
    if (task.userId.isNotBlank()) {
      syncToFirestore("users/${task.userId}/tasks/$id", mapOf(
        "id" to id.toString(),
        "userId" to task.userId,
        "title" to task.title,
        "subjectName" to task.subjectName,
        "dueDate" to task.dueDate,
        "isCompleted" to task.isCompleted,
        "priority" to task.priority
      ))
    }
    return id
  }

  suspend fun updateTask(task: StudyTask) {
    dao.updateTask(task)
    if (task.userId.isNotBlank()) {
      syncToFirestore("users/${task.userId}/tasks/${task.id}", mapOf(
        "id" to task.id.toString(),
        "userId" to task.userId,
        "title" to task.title,
        "subjectName" to task.subjectName,
        "dueDate" to task.dueDate,
        "isCompleted" to task.isCompleted,
        "priority" to task.priority
      ))
    }
  }

  suspend fun deleteTask(id: Long, userId: String = "") {
    dao.deleteTaskById(id)
    if (userId.isNotBlank()) {
      deleteFromFirestore("users/$userId/tasks/$id")
      markSampleDataDeleted(userId)
    }
  }

  // --- AI Summarization & Chat ---
  suspend fun summarizeMaterial(title: String, rawContent: String): String {
    return ai.summarizeMaterial(title, rawContent)
  }

  // --- Connected services (calendar feeds, Canvas, Moodle, Google Classroom) ---

  /** What one import changed, for the status line. */
  data class ImportSummary(
    val subjects: Int = 0,
    val topics: Int = 0,
    val tasks: Int = 0,
    val sessions: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val filesImportant: Int = 0,
    val filesSkipped: Int = 0
  ) {
    private fun n(count: Int, one: String, many: String) = "$count ${if (count == 1) one else many}"
    override fun toString(): String = listOfNotNull(
      subjects.takeIf { it > 0 }?.let { n(it, "new subject", "new subjects") },
      topics.takeIf { it > 0 }?.let { n(it, "new topic", "new topics") },
      tasks.takeIf { it > 0 }?.let { n(it, "new task", "new tasks") },
      sessions.takeIf { it > 0 }?.let { n(it, "new class", "new classes") },
      filesImportant.takeIf { it > 0 }?.let { n(it, "study file", "study files") },
      filesSkipped.takeIf { it > 0 }?.let { "$it unimportant skipped" },
      updated.takeIf { it > 0 }?.let { "$it updated" },
      removed.takeIf { it > 0 }?.let { "$it removed" }
    ).joinToString(", ").ifBlank { "Already up to date" }
  }

  /**
   * Puts a calendar feed's events into the college timetable (lectures, exams, submissions, and
   * holidays). Each imported event remembers its UID ("ics:<feed>:<uid>:<date>"), so re-importing
   * updates moved events and drops cancelled future ones without duplicates.
   */
  suspend fun importCalendar(userId: String, feedUrl: String, feedEvents: List<com.example.data.connect.CalendarEvent>, today: String): ImportSummary {
    // Class name in the title and room in the location, whichever way round the feed has them.
    val events = feedEvents.map { e ->
      val (name, room) = com.example.data.connect.AcademicClassifier.classAndRoom(e.summary, e.location)
      if (name == e.summary) e else e.copy(summary = name, location = room, description = listOf(e.location, e.description).filter { it.isNotBlank() }.joinToString("\n"))
    }
    val feed = "ics:" + feedUrl.trim().hashCode().toUInt().toString(16) + ":"
    val existing = dao.getSessionsListForUser(userId)
    val mine = existing.filter { it.googleCalendarEventId?.startsWith(feed) == true }.associateBy { it.googleCalendarEventId!! }
    val subjects = dao.getSubjectsForUser(userId).first()
    val tasks = dao.getTasksForUser(userId).first().toMutableList()
    var added = 0
    var updated = 0
    var removed = 0
    var newTasks = 0
    val seen = HashSet<String>()

    // "Algorithms and Data Structures" is the subject "Algorithms and Data Structures - 005412" too.
    fun bare(name: String) = name.substringBefore(" - ").replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()
    fun matchedSubjectFor(e: com.example.data.connect.CalendarEvent): Subject? = subjects.firstOrNull { s ->
      (s.code.isNotBlank() && s.code.length >= 3 && e.summary.contains(s.code, ignoreCase = true)) ||
        e.summary.contains(s.name, ignoreCase = true) ||
        (bare(s.name).length >= 4 && bare(e.summary).equals(bare(s.name), ignoreCase = true)) ||
        (bare(s.name).length >= 6 && e.summary.contains(bare(s.name), ignoreCase = true)) ||
        (s.name.length >= 4 && e.description.contains(s.name, ignoreCase = true))
    }

    for (e in events) {
      val kind = com.example.data.connect.AcademicClassifier.classifyCollegeEvent(e.summary, e.description, e.allDay)
      val includeInTimetable = !e.allDay || kind == "HOLIDAY"
      val subject = matchedSubjectFor(e)
      val subjectName = if (kind == "HOLIDAY") {
        "Holiday"
      } else {
        subject?.name ?: e.summary.split(',', ';', '|').first().split(" - ").first().trim().take(40).ifBlank { "General" }
      }

      if (includeInTimetable) {
        val ref = feed + e.uid + ":" + e.date
        if (seen.add(ref)) {
          val notes = listOf(e.description.take(1500), "From your college calendar feed").filter { it.isNotBlank() }.joinToString("\n\n")
          val old = mine[ref]
          if (old != null) {
            val changed = old.copy(
              startTime = if (e.allDay) "" else e.startTime,
              endTime = if (e.allDay) "" else e.endTime,
              location = e.location,
              subjectId = subject?.id ?: old.subjectId,
              subjectName = subjectName,
              // A topic Canvas added ("HOC 4: Nested classes…") is kept over the bare course name.
              topic = if (old.topic.length > e.summary.length && old.topic.isNotBlank() && !old.topic.equals(subjectName, true)) old.topic else e.summary.take(120),
              source = "COLLEGE_ICS",
              eventKind = kind
            )
            if (changed != old) {
              dao.updateSession(changed)
              updated++
            }
          } else {
            val duplicate = existing.any {
              it.date == e.date &&
                it.startTime == (if (e.allDay) "" else e.startTime) &&
                (it.subjectName.equals(subjectName, true) || it.topic.equals(e.summary, true))
            }
            if (!duplicate) {
              dao.insertSession(
                TimetableSession(
                  userId = userId,
                  subjectId = subject?.id ?: 0L,
                  subjectName = subjectName,
                  topic = e.summary.take(120),
                  date = e.date,
                  startTime = if (e.allDay) "" else e.startTime,
                  endTime = if (e.allDay) "" else e.endTime,
                  location = e.location,
                  notes = notes,
                  isAlarmEnabled = false,
                  googleCalendarEventId = ref,
                  sessionCategory = if (kind == "HOLIDAY") "PERSONAL" else "ACADEMIC",
                  source = "COLLEGE_ICS",
                  eventKind = kind
                )
              )
              added++
            }
          }
        }
      }

      if (e.date >= today && (kind == "EXAM" || kind == "ASSIGNMENT")) {
        val taskTitle = e.summary.take(120)
        if (tasks.none { it.title.equals(taskTitle, true) && it.dueDate == e.date }) {
          val task = StudyTask(
            userId = userId,
            subjectName = subject?.name ?: "General",
            title = taskTitle,
            dueDate = e.date,
            type = if (kind == "EXAM") "EXAM" else "ASSIGNMENT"
          )
          addTask(task)
          tasks += task
          newTasks++
        }
      }
    }
    // Future classes from this feed that it no longer lists were cancelled or moved.
    mine.values.filter { it.googleCalendarEventId !in seen && it.date >= today }.forEach {
      dao.deleteSessionById(it.id)
      removed++
    }
    dropClassesTheTimetableReplaces(userId) // class dates come from the timetable when there is one
    return ImportSummary(sessions = added, tasks = newTasks, updated = updated, removed = removed)
  }

  private fun lmsSourceTag(sourceLabel: String): String = when {
    sourceLabel.contains("canvas", true) -> "COLLEGE_CANVAS"
    sourceLabel.contains("classroom", true) -> "COLLEGE_CLASSROOM"
    sourceLabel.contains("moodle", true) -> "COLLEGE_MOODLE"
    else -> "COLLEGE_LMS"
  }

  /**
   * Adds a learning system's courses: subjects, syllabus/pages, assignments, timed college calendar
   * events (lectures, exams, submissions, holidays), and study-filtered course files.
   */
  /** "Algorithms and Data Structures - 005412" and "Algorithms and Data Structures (2627)" are one course. */
  private fun courseKey(name: String) = name.substringBefore(" - ").replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim().lowercase()

  /** Whether the student's own timetable (a calendar link or an uploaded file) has this course's classes. */
  private fun timetableCovers(sessions: List<TimetableSession>, subjectId: Long, subjectName: String): Boolean =
    sessions.any { s ->
      (s.source.equals("COLLEGE_UPLOAD", true) || s.source.equals("COLLEGE_ICS", true)) && s.eventKind.equals("LECTURE", true) &&
        ((subjectId != 0L && s.subjectId == subjectId) || courseKey(s.subjectName) == courseKey(subjectName))
    }

  /** A timetable entry named only after its course ("Computer Systems · Hoorcollege"), which Canvas can name better. */
  private fun isBareClassName(topic: String, subjectName: String): Boolean =
    topic.isBlank() || topic.lowercase().startsWith(courseKey(subjectName)) || courseKey(topic) == courseKey(subjectName)

  /**
   * Class dates come from the student's timetable when there is one: for every course it covers,
   * classes added from Canvas, Moodle or Classroom are removed (their deadlines, exams and holidays
   * stay). Courses the timetable doesn't have keep their classes from those apps. Returns how many went.
   */
  suspend fun dropClassesTheTimetableReplaces(userId: String): Int {
    val sessions = dao.getSessionsListForUser(userId)
    val replaced = sessions.filter { s ->
      s.isCollegeEvent && s.eventKind.equals("LECTURE", true) &&
        !s.source.equals("COLLEGE_UPLOAD", true) && !s.source.equals("COLLEGE_ICS", true) &&
        timetableCovers(sessions, s.subjectId, s.subjectName)
    }
    replaced.forEach { dao.deleteSessionById(it.id) }
    return replaced.size
  }

  suspend fun importCourses(
    userId: String,
    courses: List<com.example.data.connect.LmsCourse>,
    today: String,
    /** Lower-case names of courses the student removed; they aren't added back. */
    skip: Set<String> = emptySet(),
    saveDir: java.io.File? = null,
    sourceLabel: String = "LMS"
  ): ImportSummary {
    var subjects = dao.getSubjectsForUser(userId).first()
    val topics = dao.getTopicsForUser(userId).first()
    val tasks = dao.getTasksForUser(userId).first().toMutableList()
    val existingSessions = dao.getSessionsListForUser(userId).toMutableList()
    val lmsSessionMap = existingSessions
      .filter { it.googleCalendarEventId?.startsWith("lms:") == true }
      .associateByTo(HashMap()) { it.googleCalendarEventId!! }
    val existingDocs = dao.getCourseDocumentHeaders(userId)
      .filter { it.externalId.isNotBlank() }
      .associateBy { it.externalId }

    val palette = listOf("#5B6CFF", "#2E9E6B", "#E0823A", "#C2477C", "#3A8FD8", "#8C5BD6", "#C9A227", "#3AA6A0")
    val sessionSource = lmsSourceTag(sourceLabel)
    var newSubjects = 0
    var newTopics = 0
    var newTasks = 0
    var newSessions = 0
    var updated = 0
    var filesImportant = 0
    var filesSkipped = 0

    val semesterWindowFloor = com.example.ui.orbit.shiftDate(today, -150)
    for (course in courses.filter { it.name.isNotBlank() && it.name.take(60).lowercase() !in skip }) {
      val name = course.name.take(60)
      var subject = subjects.firstOrNull { it.name.equals(name, true) || (course.code.isNotBlank() && it.code.equals(course.code, true)) }
      if (subject == null) {
        val code = course.code.take(20).ifBlank { name.take(8).uppercase() }
        val color = palette[(subjects.size + newSubjects) % palette.size]
        val id = addSubject(name, code, color, userId)
        subject = Subject(id = id, userId = userId, name = name, code = code, colorHex = color)
        subjects = subjects + subject
        newSubjects++
      }
      val memoryItems = mutableListOf<Pair<String, String>>()
      for (t in course.topics) {
        val title = t.title.trim().take(80)
        if (title.isBlank()) continue
        val notes = t.text.take(12_000)
        memoryItems += title to notes
        val old = topics.firstOrNull { it.subjectId == subject.id && it.title.equals(title, true) }
        if (old == null) {
          addTopic(
            StudyTopic(
              userId = userId, subjectId = subject.id, subjectName = subject.name, title = title,
              dateStudied = today, descriptionNotes = notes, sourceType = "IMPORTED_LMS", nextRevisionDate = today
            )
          )
          newTopics++
        } else if (old.descriptionNotes != notes && old.sourceType == "IMPORTED_LMS") {
          updateTopic(old.copy(descriptionNotes = notes))
          updated++
        }
      }
      if (memoryItems.isNotEmpty()) {
        syncMemoryConceptsForSubject(
          userId = userId,
          subjectId = subject.id,
          subjectName = subject.name,
          sourceTag = sourceLabel,
          sourceTitle = "$sourceLabel · ${course.name}",
          items = memoryItems
        )
      }
      for (a in course.assignments.filter { it.dueDate.isNotBlank() }) {
        val title = a.title.trim().take(120)
        val old = tasks.firstOrNull { it.subjectName.equals(subject.name, true) && it.title.equals(title, true) }
        if (old == null) {
          if (a.dueDate < today) continue
          val created = StudyTask(userId = userId, subjectName = subject.name, title = title, dueDate = a.dueDate, type = if (a.isExam) "EXAM" else "ASSIGNMENT")
          addTask(created)
          tasks += created
          newTasks++
        } else if (old.dueDate != a.dueDate && !old.isCompleted) {
          updateTask(old.copy(dueDate = a.dueDate))
          updated++
        }
      }

      // College calendar events from LMS (lectures, exams, assignment submissions, holidays).
      // Also updates any matching uploaded timetable session (`COLLEGE_UPLOAD`) when Canvas changes time/room/date!
      val seenCourseRefs = HashSet<String>()
      for (ev in course.events) {
        if (ev.date.isBlank() || (ev.date < semesterWindowFloor && !ev.kind.equals("HOLIDAY", true))) continue
        val ref = "lms:${ev.uid}"
        seenCourseRefs += ref
        val evSubjectName = if (ev.kind == "HOLIDAY") "Holiday" else subject.name
        val evSubjectId = if (ev.kind == "HOLIDAY") 0L else subject.id

        fun overlaps(s1: String, e1: String, s2: String, e2: String): Boolean {
          fun m(t: String) = t.split(':').let { p -> (p.getOrNull(0)?.toIntOrNull() ?: return@let null) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0) }
          val a1 = m(s1) ?: return false; val b1 = m(e1) ?: (a1 + 60)
          val a2 = m(s2) ?: return false; val b2 = m(e2) ?: (a2 + 60)
          return a1 < b2 && a2 < b1
        }
        val uploadMatch = if (lmsSessionMap[ref] == null || ev.kind == "LECTURE") {
          existingSessions.firstOrNull { s ->
            (s.source.equals("COLLEGE_UPLOAD", true) || s.source.equals("COLLEGE_ICS", true)) &&
              (s.subjectId == evSubjectId || s.subjectName.equals(evSubjectName, true)) &&
              (
                (s.date == ev.date && (s.topic.equals(ev.title, true) || s.startTime == ev.startTime || overlaps(s.startTime, s.endTime, ev.startTime, ev.endTime))) ||
                  (s.topic.equals(ev.title, true) && kotlin.math.abs(daysDiffSimple(s.date, ev.date)) <= 7)
                )
          }
        } else null

        if (ev.kind == "LECTURE" && timetableCovers(existingSessions, evSubjectId, evSubjectName)) {
          // The timetable gives this course's classes; Canvas only names one it lists ("HOC 3: …").
          if (uploadMatch != null && ev.title.length > 3 && isBareClassName(uploadMatch.topic, uploadMatch.subjectName)) {
            val named = uploadMatch.copy(topic = ev.title.take(120))
            dao.updateSession(named)
            existingSessions.replaceAll { if (it.id == named.id) named else it }
            updated++
          }
          continue
        }
        // The official timetable has this class: Canvas's own copy (from an earlier sync) goes, and
        // the official entry carries Canvas's topic from now on.
        val ownCopy = lmsSessionMap[ref]
        if (uploadMatch != null && ownCopy != null && ownCopy.id != uploadMatch.id && ev.kind == "LECTURE") {
          dao.deleteSessionById(ownCopy.id)
          existingSessions.removeAll { it.id == ownCopy.id }
          lmsSessionMap.remove(ref)
        }
        val old = (if (ev.kind == "LECTURE") uploadMatch else null) ?: lmsSessionMap[ref] ?: uploadMatch
        // A live change (an announcement, or Canvas's own calendar) may move the official timetable's
        // class; an overview table on a course page may not (it isn't kept up to date).
        val liveChange = ":ann:" in ev.uid || ":cal:" in ev.uid && ":pg:" !in ev.uid
        if (old != null && !liveChange && (old.source.equals("COLLEGE_UPLOAD", true) || old.source.equals("COLLEGE_ICS", true))) {
          // The official timetable's entry: it says when and where; Canvas only adds what the class is about.
          val official = old.copy(
            topic = if (ev.kind == "LECTURE" && ev.title.length > 3) ev.title.take(120) else old.topic,
            notes = listOf(old.notes, ev.description.take(800)).filter { it.isNotBlank() }.distinct().joinToString("\n\n").take(1500)
          )
          if (official != old) {
            dao.updateSession(official)
            existingSessions.replaceAll { if (it.id == old.id) official else it }
            updated++
          }
          lmsSessionMap[ref] = official
        } else if (old != null) {
          val changed = old.copy(
            subjectId = evSubjectId,
            subjectName = evSubjectName,
            topic = ev.title.take(120),
            date = ev.date,
            startTime = ev.startTime,
            endTime = ev.endTime,
            location = ev.location.ifBlank { old.location },
            notes = ev.description.take(1200).ifBlank { old.notes },
            googleCalendarEventId = ref,
            source = sessionSource,
            eventKind = ev.kind
          )
          if (changed != old) {
            dao.updateSession(changed)
            val idxOld = existingSessions.indexOfFirst { it.id == old.id }
            if (idxOld >= 0) existingSessions[idxOld] = changed
            lmsSessionMap[ref] = changed
            updated++
          } else if (uploadMatch != null) {
            lmsSessionMap[ref] = changed
          }
        } else {
          val duplicate = existingSessions.any {
            it.date == ev.date &&
              it.startTime == ev.startTime &&
              it.topic.equals(ev.title, true) &&
              it.subjectName.equals(evSubjectName, true)
          }
          if (!duplicate) {
            val inserted = TimetableSession(
              userId = userId,
              subjectId = evSubjectId,
              subjectName = evSubjectName,
              topic = ev.title.take(120),
              date = ev.date,
              startTime = ev.startTime,
              endTime = ev.endTime,
              location = ev.location.ifBlank { sourceLabel },
              notes = ev.description.take(1200).ifBlank { "Imported from $sourceLabel" },
              isAlarmEnabled = false,
              googleCalendarEventId = ref,
              sessionCategory = if (ev.kind == "HOLIDAY") "PERSONAL" else "ACADEMIC",
              source = sessionSource,
              eventKind = ev.kind
            )
            val sid = dao.insertSession(inserted)
            val stored = inserted.copy(id = sid)
            lmsSessionMap[ref] = stored
            existingSessions += stored
            newSessions++
          }
        }
      }
      // Drop LMS-made entries for this subject that the import no longer produces (Canvas removed or
      // moved them, or an older import misread them). The student's own sessions are never touched.
      if (course.events.isNotEmpty()) {
        existingSessions
          .filter { s ->
            s.source == sessionSource &&
              s.subjectId == subject.id &&
              s.googleCalendarEventId?.startsWith("lms:") == true &&
              s.googleCalendarEventId !in seenCourseRefs
          }
          .toList()
          .forEach { stale ->
            dao.deleteSessionById(stale.id)
            existingSessions.removeAll { it.id == stale.id }
            lmsSessionMap.remove(stale.googleCalendarEventId)
          }
      }

      // Automated course file ingestion & Important/Unimportant pre-scan filter
      if (saveDir != null && course.files.isNotEmpty()) {
        for (f in course.files.take(20)) {
          val prev = existingDocs[f.externalId]
          val localExists = prev != null && prev.localPath.isNotBlank() && java.io.File(prev.localPath).isFile
          if (prev != null && localExists && (prev.remoteUpdatedAt == f.remoteUpdatedAt || f.remoteUpdatedAt.isBlank())) {
            continue
          }
          val bytes = runCatching {
            com.example.data.connect.LmsHttp.getBytes(f.downloadUrl, f.bearerToken)
          }.getOrNull() ?: continue
          if (bytes.isEmpty()) continue

          val peekText = withContext(Dispatchers.Default) {
            com.example.data.docs.DocumentText.quickPeek(bytes, f.fileType, maxPages = 2)
          }
          val decision = com.example.data.connect.AcademicClassifier.classifyDocumentRelevance(
            fileName = f.title,
            sampleText = peekText,
            sourceContext = f.contextHint
          )
          // Preserve manual user override if the file already existed.
          val isImportant = prev?.isImportant ?: decision.isImportant
          val reason = if (prev != null) prev.filterReason.ifBlank { decision.reason } else decision.reason
          val subDir = if (isImportant) safeName(subject.name) else java.io.File(safeName(subject.name), "Unimportant").path
          val target = uniqueFile(java.io.File(saveDir, subDir), safeName(f.title.take(160)))
          withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
          }
          dao.upsertCourseDocument(
            com.example.data.model.CourseDocument(
              id = prev?.id ?: 0L,
              userId = userId,
              subjectId = subject.id,
              subjectName = subject.name,
              title = f.title.take(160),
              source = sourceLabel.lowercase(),
              externalId = f.externalId,
              url = f.url,
              fileType = f.fileType,
              remoteUpdatedAt = f.remoteUpdatedAt,
              pageCount = prev?.pageCount ?: 0,
              text = if (isImportant) prev?.text.orEmpty() else "",
              localPath = target.absolutePath,
              sizeBytes = bytes.size.toLong(),
              useForStudy = isImportant,
              quizStatus = if (isImportant) "queued_ocr" else "skipped_unimportant",
              quizProgress = if (isImportant) 2 else 0,
              relevance = if (isImportant) "IMPORTANT" else "UNIMPORTANT",
              filterReason = reason
            )
          )
          if (isImportant) filesImportant++ else filesSkipped++
        }
      }
    }
    dropClassesTheTimetableReplaces(userId) // class dates come from the timetable when there is one
    return ImportSummary(
      subjects = newSubjects,
      topics = newTopics,
      tasks = newTasks,
      sessions = newSessions,
      updated = updated,
      filesImportant = filesImportant,
      filesSkipped = filesSkipped
    )
  }

  // --- Notes ---
  fun notesFor(userId: String): Flow<List<com.example.data.model.StudyNote>> = dao.getNotesForUser(userId)

  /** Adds [note], or updates it when it already has an id. Returns its id. */
  suspend fun saveNote(note: com.example.data.model.StudyNote): Long =
    if (note.id == 0L) dao.insertNote(note) else { dao.updateNote(note); note.id }

  suspend fun deleteNote(id: Long) = dao.deleteNote(id)

  /** Every saved tutor chat with its messages, newest first. */
  suspend fun tutorChatsWithMessages(userId: String): List<Pair<TutorSession, List<TutorMessageEntity>>> =
    dao.getTutorSessionsForUser(userId).first().sortedByDescending { it.lastUpdatedAt }.map { it to dao.getMessagesForSessionSync(it.id) }

  suspend fun chatWithTutor(
    history: List<com.example.data.model.ChatMessage>,
    systemInstruction: String,
    subjectContext: String? = null,
    onPartial: ((String) -> Unit)? = null,
    knowledge: List<KnowledgePassage> = emptyList(),
    strict: Boolean = false,
    resolvedBackends: List<com.example.data.ai.llm.LlmBackend>? = null,
    onBackendSelected: ((String) -> Unit)? = null
  ): com.example.data.remote.ChatResponse {
    return ai.chat(history, systemInstruction, subjectContext, onPartial, knowledge, strict, resolvedBackends, onBackendSelected)
  }

  // --- AI Tutor History & Persistence ---
  fun getTutorSessionsForSubject(subjectId: Long): Flow<List<TutorSession>> {
    return dao.getTutorSessionsForSubject(subjectId)
  }

  suspend fun getTutorSessionById(id: Long): TutorSession? {
    return dao.getTutorSessionById(id)
  }

  suspend fun getMessagesForSessionSync(sessionId: Long): List<TutorMessageEntity> {
    return dao.getMessagesForSessionSync(sessionId)
  }

  fun getMessagesForSession(sessionId: Long): Flow<List<TutorMessageEntity>> {
    return dao.getMessagesForSession(sessionId)
  }

  suspend fun createTutorSession(
    subjectId: Long?,
    subjectName: String,
    title: String,
    previewSnippet: String,
    modelUsed: String,
    searchGroundingUsed: Boolean,
    userId: String = ""
  ): Long {
    val session = TutorSession(
      userId = userId,
      subjectId = subjectId,
      subjectName = subjectName,
      title = title,
      previewSnippet = previewSnippet,
      modelUsed = modelUsed,
      searchGroundingUsed = searchGroundingUsed,
      messageCount = 0,
      createdAt = System.currentTimeMillis(),
      lastUpdatedAt = System.currentTimeMillis()
    )
    val id = dao.insertTutorSession(session)
    if (userId.isNotBlank()) {
      syncToFirestore("users/$userId/tutorSessions/$id", mapOf(
        "id" to id.toString(),
        "userId" to userId,
        "title" to title,
        "subjectName" to subjectName,
        "createdAt" to System.currentTimeMillis()
      ))
    }
    return id
  }

  suspend fun saveTutorMessage(
    sessionId: Long,
    role: String,
    text: String,
    modelName: String,
    searchGroundingUsed: Boolean,
    groundingSourcesJson: String = "",
    searchQueriesJson: String = "",
    isError: Boolean = false
  ): Long {
    val msgId = dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = sessionId,
        role = role,
        text = text,
        timestamp = System.currentTimeMillis(),
        modelName = modelName,
        searchGroundingUsed = searchGroundingUsed,
        groundingSourcesJson = groundingSourcesJson,
        searchQueriesJson = searchQueriesJson,
        isError = isError
      )
    )
    val session = dao.getTutorSessionById(sessionId)
    if (session != null) {
      val snippet = if (role == "model") text.take(160) else session.previewSnippet
      dao.updateTutorSession(
        session.copy(
          messageCount = session.messageCount + 1,
          previewSnippet = snippet,
          lastUpdatedAt = System.currentTimeMillis()
        )
      )
    }
    return msgId
  }

  suspend fun deleteTutorSession(sessionId: Long) {
    dao.deleteTutorSessionAtomic(sessionId)
  }

  suspend fun clearTutorHistory(userId: String) {
    dao.clearTutorHistoryForUser(userId)
  }

  // --- AI Chat History Import & Intelligent Learning Memory ---
  fun getImportedChatsForUser(userId: String): Flow<List<ImportedChat>> {
    return dao.getImportedChatsForUser(userId)
  }

  fun getExtractedConceptsForUser(userId: String): Flow<List<ExtractedConcept>> {
    return dao.getExtractedConceptsForUser(userId)
  }

  fun getConceptsForChat(userId: String, chatId: Long): Flow<List<ExtractedConcept>> {
    return dao.getConceptsForChat(userId, chatId)
  }

  suspend fun saveImportedChatWithConcepts(
    userId: String,
    chat: ImportedChat,
    drafts: List<ChatKnowledgeExtractor.ExtractedConceptDraft>
  ): Long {
    val chatId = dao.insertImportedChat(chat.copy(userId = userId, extractedConceptsCount = drafts.size))
    addConceptsToChat(userId, chat.copy(id = chatId), drafts)
    invalidateKnowledge()
    return chatId
  }

  /** Saves [drafts] as concepts of [chat] and gives each one a topic, so they appear in Topics and quizzes. */
  private suspend fun addConceptsToChat(
    userId: String,
    chat: ImportedChat,
    drafts: List<ChatKnowledgeExtractor.ExtractedConceptDraft>
  ) {
    val chatId = chat.id
    val conceptsToInsert = drafts.map { draft ->
      ExtractedConcept(
        userId = userId,
        sourceChatId = chatId,
        sourceChatTitle = chat.title,
        subjectId = chat.subjectId,
        subjectName = chat.subjectName,
        topic = draft.topic,
        subtopic = draft.subtopic,
        conceptName = draft.conceptName,
        definition = draft.definition,
        technicalDetails = draft.technicalDetails,
        formulaOrCode = draft.formulaOrCode,
        problemsSolved = draft.problemsSolved,
        keyFacts = draft.keyFacts,
        misconceptionsAndCorrections = draft.misconceptionsAndCorrections,
        importanceScore = draft.importanceScore,
        tags = draft.tags.ifBlank { chat.tags },
        relatedConceptsJson = org.json.JSONArray(draft.relatedConcepts).toString()
      )
    }

    if (conceptsToInsert.isNotEmpty()) {
      dao.insertExtractedConcepts(conceptsToInsert)

      // Synchronize with StudyTopics in batch so they integrate into Topic browser and Quiz system
      val today = getTodayDateString()
      val userTopicsByLowerTitle = dao.getTopicsForUser(userId).first()
        .associateBy { it.title.lowercase(Locale.ROOT) }
      val topicsToUpdate = mutableListOf<StudyTopic>()
      val topicsToInsert = mutableListOf<StudyTopic>()
      val aiSummaryTag = "Extracted from ${chat.title} (${chat.aiPlatform})"

      for (c in conceptsToInsert) {
        val existingTopic = userTopicsByLowerTitle[c.conceptName.lowercase(Locale.ROOT)]
        val notes = buildString {
          append(c.definition)
          if (c.technicalDetails.isNotBlank()) append("\n\n• Technical: ${c.technicalDetails}")
          if (c.formulaOrCode.isNotBlank()) append("\n\n```\n${c.formulaOrCode}\n```")
          if (c.misconceptionsAndCorrections.isNotBlank()) append("\n\n⚠️ Exam Trap: ${c.misconceptionsAndCorrections}")
        }
        if (existingTopic != null) {
          topicsToUpdate.add(
            existingTopic.copy(
              descriptionNotes = notes,
              aiSummary = aiSummaryTag
            )
          )
        } else {
          topicsToInsert.add(
            StudyTopic(
              userId = userId,
              subjectId = c.subjectId ?: 0L,
              subjectName = c.subjectName,
              title = c.conceptName,
              dateStudied = today,
              descriptionNotes = notes,
              sourceType = "IMPORTED_CHAT",
              uploadedFileName = chat.title,
              nextRevisionDate = today,
              aiSummary = aiSummaryTag
            )
          )
        }
      }
      if (topicsToUpdate.isNotEmpty()) dao.updateTopics(topicsToUpdate)
      if (topicsToInsert.isNotEmpty()) dao.insertTopics(topicsToInsert)
    }
  }

  // --- Imported chat links: checking for new messages ---

  sealed class ChatLinkCheck {
    object NoChange : ChatLinkCheck()
    /** [added] is only the part that wasn't there before; [fullText] replaces the stored copy. */
    data class Updated(val added: String, val fullText: String) : ChatLinkCheck()
    data class Failed(val message: String) : ChatLinkCheck()
  }

  /**
   * Opens [chat]'s share link again and returns what's new. Share links are snapshots: ChatGPT and
   * most others only show later messages after the share is updated on their side.
   */
  suspend fun checkChatLink(chat: ImportedChat): ChatLinkCheck {
    if (chat.sourceUrl.isBlank()) return ChatLinkCheck.Failed("This chat wasn't imported from a link.")
    val fetched = ChatLinkFetcher.fetchChatFromUrl(chat.sourceUrl, forceFresh = true)
    if (!fetched.isSuccess || fetched.conversationText.isBlank()) {
      return ChatLinkCheck.Failed(fetched.errorMessage ?: "Couldn't open the link. Is it still public?")
    }
    val added = newChatMaterial(chat.rawConversation, fetched.conversationText)
    if (added.isBlank()) {
      dao.updateImportedChat(chat.copy(lastProcessedAt = System.currentTimeMillis()))
      return ChatLinkCheck.NoChange
    }
    return ChatLinkCheck.Updated(added, fetched.conversationText)
  }

  /** Stores the refreshed conversation and the concepts found in its new part. */
  suspend fun applyChatUpdate(
    userId: String,
    chat: ImportedChat,
    fullText: String,
    drafts: List<ChatKnowledgeExtractor.ExtractedConceptDraft>,
    addedMessages: Int
  ): ImportedChat {
    addConceptsToChat(userId, chat, drafts)
    val updated = chat.copy(
      rawConversation = fullText,
      wordCount = fullText.split(Regex("""\s+""")).count { it.isNotBlank() },
      messageCount = chat.messageCount + addedMessages,
      extractedConceptsCount = chat.extractedConceptsCount + drafts.size,
      lastProcessedAt = System.currentTimeMillis()
    )
    dao.updateImportedChat(updated)
    invalidateKnowledge()
    return updated
  }

  // --- Searching the student's own material (RAG) ---

  private class CachedIndex(val userId: String, val at: Long, val index: KnowledgeIndex)

  @Volatile private var knowledgeCache: CachedIndex? = null

  /** Everything the student keeps, indexed for search; rebuilt at most every half minute. */
  suspend fun knowledgeIndex(userId: String): KnowledgeIndex {
    knowledgeCache?.let { if (it.userId == userId && System.currentTimeMillis() - it.at < 30_000) return it.index }
    val chats = dao.getImportedChatsForUser(userId).first()
    val sessions = dao.getTutorSessionsForUser(userId).first().map { it to dao.getMessagesForSessionSync(it.id) }
    val topics = dao.getTopicsForUser(userId).first()
    val concepts = dao.getExtractedConceptsForUser(userId).first()
    val index = withContext(Dispatchers.Default) { KnowledgeIndex.build(chats, sessions, topics, concepts) }
    knowledgeCache = CachedIndex(userId, System.currentTimeMillis(), index)
    return index
  }

  fun invalidateKnowledge() {
    knowledgeCache = null
  }

  /** Passages from the student's material that answer [query], leaving out the conversation in progress. */
  suspend fun searchKnowledge(userId: String, query: String, currentSessionTitle: String? = null): List<KnowledgePassage> = kotlinx.coroutines.coroutineScope {
    val ownDeferred = async(Dispatchers.Default) {
      knowledgeIndex(userId).search(query, limit = 6)
        .filterNot { currentSessionTitle != null && it.sourceTitle == "Tutor chat: $currentSessionTitle" }
        .filter { it.subject.isBlank() } // course pages come from the course-material search below
        .take(3)
    }
    val courseDeferred = async(Dispatchers.Default) {
      searchCourseMaterial(userId, query, subjectName = null, limit = 3)
    }
    (ownDeferred.await() + courseDeferred.await()).take(6)
  }

  /** Removes questions whose topic no longer exists (left by older versions). Returns how many. */
  suspend fun purgeOrphanQuestions(): Int {
    val ids = dao.getOrphanQuestionIds()
    ids.chunked(500).forEach { dao.deleteQuestionsByIds(it) }
    return ids.size
  }

  // --- Course files ("College notes") ---

  private class CachedCourseIndex(val userId: String, val signature: String, val index: KnowledgeIndex)

  @Volatile private var courseCache: CachedCourseIndex? = null

  /** Course files and course pages, indexed; rebuilt only when files or topics change. */
  private suspend fun courseIndex(userId: String): KnowledgeIndex {
    val topics = dao.getTopicsForUser(userId).first().filter { it.sourceType == "IMPORTED_LMS" }
    val signature = dao.courseDocumentsSignature(userId) + "|" + topics.size + ":" + topics.sumOf { it.descriptionNotes.length }
    courseCache?.let { if (it.userId == userId && it.signature == signature) return it.index }
    val docs = dao.getCourseDocumentsForUser(userId).first()
    val index = withContext(Dispatchers.Default) { KnowledgeIndex.buildCourseMaterial(docs, topics) }
    courseCache = CachedCourseIndex(userId, signature, index)
    return index
  }

  /**
   * The best passages from the student's course files and pages for [query]. With [subjectName],
   * that course's material first, then the rest if it has nothing.
   */
  suspend fun searchCourseMaterial(userId: String, query: String, subjectName: String?, limit: Int = 6): List<KnowledgePassage> {
    val found = courseIndex(userId).search(query, limit = limit * 4)
    if (subjectName == null) return found.take(limit)
    val inSubject = found.filter { it.subject.equals(subjectName, ignoreCase = true) }
    return (inSubject.ifEmpty { found }).take(limit)
  }

  fun courseDocuments(userId: String) = dao.getCourseDocumentsForUser(userId)

  /** Marks course files as chosen (or not) for quizzes and the tutor. */
  suspend fun setUseForStudy(ids: List<Long>, use: Boolean) {
    if (ids.isNotEmpty()) dao.setUseForStudy(ids, use)
    courseCache = null
  }

  /**
   * Adds a document the student uploaded (PDF, PowerPoint or Word) under [subjectName], creating the
   * subject if it's new. Its text is read now; a copy is kept in [saveDir] when the device keeps files
   * (the PC). [scanDocument] then finds its topics. Returns the document's id.
   */
  suspend fun addUploadedDocument(userId: String, fileName: String, bytes: ByteArray, subjectName: String, saveDir: java.io.File?, selectedPages: Set<Int>? = null, deferOcr: Boolean = false): Long {
    val type = com.example.data.docs.DocumentText.typeOf(fileName) ?: throw IllegalArgumentException("Only PDF, PowerPoint (.pptx), Excel (.xlsx), Word (.docx) and image files can be added.")
    val name = subjectName.trim().ifBlank { "General" }
    val subjects = dao.getSubjectsForUser(userId).first()
    val subjectColor = listOf("#5B6CFF", "#2E9E6B", "#E0823A", "#C2477C", "#3A8FD8")[subjects.size % 5]
    val subject = subjects.firstOrNull { it.name.equals(name, ignoreCase = true) }
      ?: if (name.equals("General", ignoreCase = true)) null
      else addSubject(name, name.take(8).uppercase(), subjectColor, userId)
        .let { id -> Subject(id = id, userId = userId, name = name, code = name.take(8).uppercase(), colorHex = subjectColor) }
    val pages = withContext(Dispatchers.Default) {
      if (deferOcr && type != "image") com.example.data.docs.DocumentText.pages(bytes, type)
      else com.example.data.docs.DocumentText.pagesWithOcr(bytes, type, selectedPages)
    }.mapIndexed { idx, text -> if (selectedPages == null || (idx + 1) in selectedPages) text else "" }
    val target = saveDir?.let { dir -> uniqueFile(java.io.File(dir, safeName(subject?.name ?: "General")), safeName(fileName.take(160))) }
    if (target != null) withContext(Dispatchers.IO) { target.parentFile?.mkdirs(); target.writeBytes(bytes) }
    courseCache = null
    return dao.upsertCourseDocument(
      com.example.data.model.CourseDocument(
        userId = userId,
        subjectId = subject?.id ?: 0L,
        subjectName = subject?.name ?: "General",
        title = fileName.take(160),
        source = "upload",
        externalId = "upload:" + java.util.UUID.randomUUID().toString(),
        url = "",
        fileType = type,
        remoteUpdatedAt = System.currentTimeMillis().toString(),
        pageCount = pages.size,
        text = pages.joinToString("\u000C").take(400_000),
        localPath = target?.absolutePath.orEmpty(),
        sizeBytes = bytes.size.toLong(),
        useForStudy = true,
        quizStatus = if (deferOcr) "queued_ocr" else "queued",
        quizProgress = 2
      )
    )
  }

  suspend fun document(id: Long) = dao.getCourseDocument(id)

  /**
   * Upserts knowledge entries into Memory (`extracted_concepts`) when connected applications
   * (Canvas, Classroom, Moodle) or scanned documents fetch new study material.
   */
  suspend fun syncMemoryConceptsForSubject(
    userId: String,
    subjectId: Long?,
    subjectName: String,
    sourceTag: String,
    sourceTitle: String,
    items: List<Pair<String, String>>
  ) {
    if (userId.isBlank() || items.isEmpty()) return
    val existing = dao.getExtractedConceptsForUser(userId).first()
      .filter { it.subjectName.equals(subjectName, true) }
    val byName = existing.associateByTo(HashMap()) { it.conceptName.trim().lowercase() }
    val now = System.currentTimeMillis()
    for ((rawTitle, rawBody) in items.take(25)) {
      val title = rawTitle.trim().take(80)
      val body = rawBody.trim()
      if (title.isBlank() || body.isBlank()) continue
      val lines = body.lines().map { it.trim().removePrefix("- ").removePrefix("• ") }.filter { it.length > 8 }
      val defText = lines.take(2).joinToString(" ").take(360).ifBlank { body.take(360) }
      val keyText = lines.drop(1).take(4).joinToString("\n").take(500)
      val prev = byName[title.lowercase()]
      if (prev == null) {
        val inserted = ExtractedConcept(
          userId = userId,
          sourceChatId = 0L,
          sourceChatTitle = sourceTitle.take(120),
          subjectId = subjectId,
          subjectName = subjectName,
          topic = title,
          conceptName = title,
          definition = defText,
          technicalDetails = body.take(900),
          keyFacts = keyText,
          extractedAt = now,
          tags = sourceTag
        )
        val cid = dao.insertExtractedConcept(inserted)
        byName[title.lowercase()] = inserted.copy(id = cid)
      } else if (prev.sourceChatId == 0L && (prev.definition != defText || prev.technicalDetails != body.take(900))) {
        val updated = prev.copy(
          subjectId = subjectId ?: prev.subjectId,
          sourceChatTitle = sourceTitle.take(120),
          definition = defText,
          technicalDetails = body.take(900),
          keyFacts = keyText,
          tags = sourceTag
        )
        dao.updateExtractedConcept(updated)
        byName[title.lowercase()] = updated
      }
    }
  }

  /** Removes a document: its topics (and their questions), its record, and the kept copy. */
  suspend fun removeDocument(userId: String, docId: Long) {
    val doc = dao.getCourseDocument(docId) ?: return
    dao.getTopicsForUser(userId).first().filter { it.uploadedFileName == doc.externalId }.forEach { deleteTopic(it.id, userId) }
    dao.deleteCourseDocument(doc.id)
    if (doc.localPath.isNotBlank()) runCatching { java.io.File(doc.localPath).delete() }
    courseCache = null
  }

  data class AutoImportResult(
    val importantIds: List<Long>,
    val importantCount: Int,
    val unimportantCount: Int,
    val bySubject: Map<String, Int>
  )

  /**
   * Automatically classifies a batch of picked files:
   * - Rejects non-study files (news, newsletters, flyers, admin clutter) into the Unimportant tab
   *   WITHOUT running OCR or AI scanning, saving energy and time.
   * - Matches Important study files to the best Subject automatically and queues them for scanning.
   */
  suspend fun autoImportDocuments(
    userId: String,
    files: List<com.example.platform.PlatformActions.PickedFile>,
    saveDir: java.io.File?,
    hintSubject: String? = null
  ): AutoImportResult {
    val subjects = dao.getSubjectsForUser(userId).first()
    val topics = dao.getTopicsForUser(userId).first()
    val existing = dao.getCourseDocumentHeaders(userId)
    val importantIds = mutableListOf<Long>()
    var importantCount = 0
    var unimportantCount = 0
    val bySubject = LinkedHashMap<String, Int>()

    for (file in files) {
      val type = com.example.data.docs.DocumentText.typeOf(file.name) ?: continue
      val alreadyExists = existing.any {
        it.title.equals(file.name.take(160), true) && it.sizeBytes == file.bytes.size.toLong()
      }
      if (alreadyExists) continue

      val peekText = withContext(Dispatchers.Default) {
        com.example.data.docs.DocumentText.quickPeek(file.bytes, type, maxPages = 2)
      }
      val relevance = com.example.data.connect.AcademicClassifier.classifyDocumentRelevance(
        fileName = file.name,
        sampleText = peekText
      )
      val matched = com.example.data.connect.AcademicClassifier.detectSubjectForFile(
        fileName = file.name,
        sampleText = peekText,
        subjects = subjects,
        topics = topics,
        hintSubject = hintSubject
      )
      val subjectId = matched.subject?.id ?: 0L
      val subjectName = matched.subjectName
      val folderName = if (relevance.isImportant) safeName(subjectName) else java.io.File(safeName(subjectName), "Unimportant").path
      val target = saveDir?.let { dir -> uniqueFile(java.io.File(dir, folderName), safeName(file.name.take(160))) }
      if (target != null) {
        withContext(Dispatchers.IO) {
          target.parentFile?.mkdirs()
          target.writeBytes(file.bytes)
        }
      }
      val id = dao.upsertCourseDocument(
        com.example.data.model.CourseDocument(
          userId = userId,
          subjectId = subjectId,
          subjectName = subjectName,
          title = file.name.take(160),
          source = "upload",
          externalId = "auto:" + java.util.UUID.randomUUID().toString(),
          url = "",
          fileType = type,
          remoteUpdatedAt = System.currentTimeMillis().toString(),
          pageCount = 0,
          text = "",
          localPath = target?.absolutePath.orEmpty(),
          sizeBytes = file.bytes.size.toLong(),
          useForStudy = relevance.isImportant,
          quizStatus = if (relevance.isImportant) "queued_ocr" else "skipped_unimportant",
          quizProgress = if (relevance.isImportant) 2 else 0,
          relevance = if (relevance.isImportant) "IMPORTANT" else "UNIMPORTANT",
          filterReason = relevance.reason
        )
      )
      if (relevance.isImportant) {
        importantIds += id
        importantCount++
        bySubject[subjectName] = (bySubject[subjectName] ?: 0) + 1
      } else {
        unimportantCount++
      }
    }
    courseCache = null
    return AutoImportResult(importantIds, importantCount, unimportantCount, bySubject)
  }

  /** Transfers a previously skipped Unimportant file into Important and queues it for scanning. */
  suspend fun moveDocumentToImportant(docId: Long) {
    dao.updateCourseDocumentRelevance(
      id = docId,
      relevance = "IMPORTANT",
      useForStudy = true,
      quizStatus = "queued_ocr",
      quizProgress = 2,
      filterReason = "Moved to Important by you"
    )
    courseCache = null
  }

  /** Moves a file into Unimportant (removes it from future scanning & study quizzes without deleting the file). */
  suspend fun moveDocumentToUnimportant(docId: Long) {
    dao.updateCourseDocumentRelevance(
      id = docId,
      relevance = "UNIMPORTANT",
      useForStudy = false,
      quizStatus = "skipped_unimportant",
      quizProgress = 0,
      filterReason = "Moved to Unimportant by you"
    )
    courseCache = null
  }

  /** Deletes all Unimportant files (and their local copies) for [userId]. */
  suspend fun deleteUnimportantDocuments(userId: String, onlyIds: Set<Long>? = null): Int {
    // Only the files the student was shown (one subject's list), never every subject's.
    val unimportant = dao.getCourseDocumentHeaders(userId).filter { !it.isImportant && (onlyIds == null || it.id in onlyIds) }
    for (doc in unimportant) {
      removeDocument(userId, doc.id)
    }
    return unimportant.size
  }

  private fun daysDiffSimple(aYmd: String, bYmd: String): Int = runCatching {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    val a = fmt.parse(aYmd)!!.time
    val b = fmt.parse(bYmd)!!.time
    ((b - a) / 86_400_000L).toInt()
  }.getOrDefault(999)

  data class TimetableUploadResult(
    val filesProcessed: Int,
    val sessionsAdded: Int,
    val sessionsUpdated: Int,
    val tasksAdded: Int
  )

  /**
   * Parses one or multiple uploaded timetable files in any supported format (PDF, Word `.docx`,
   * Excel `.xlsx`, PowerPoint `.pptx`, `.ics`, CSV/text, HTML, or PNG/JPG/WebP screenshot via OCR)
   * and updates the College Timetable (`source = "COLLEGE_UPLOAD"`). Subsequent Canvas syncs update
   * these entries automatically if class times, rooms, or dates change.
   */
  suspend fun importTimetableDocuments(
    userId: String,
    files: List<com.example.platform.PlatformActions.PickedFile>,
    today: String = todayIso()
  ): TimetableUploadResult {
    val subjects = dao.getSubjectsForUser(userId).first()
    val topics = dao.getTopicsForUser(userId).first()
    val tasks = dao.getTasksForUser(userId).first().toMutableList()
    val existingSessions = dao.getSessionsListForUser(userId).toMutableList()
    val uploadMap = existingSessions
      .filter { it.googleCalendarEventId?.startsWith("upload:") == true }
      .associateByTo(HashMap()) { it.googleCalendarEventId!! }

    var filesProcessed = 0
    var sessionsAdded = 0
    var sessionsUpdated = 0
    var tasksAdded = 0
    val nowMs = System.currentTimeMillis()

    for (file in files) {
      val lower = file.name.trim().lowercase()
      val baseCourse = file.name.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
      val fileKey = file.name.trim().lowercase().hashCode().toUInt().toString(16)

      val events: List<com.example.data.connect.LmsCalendarItem> = when {
        lower.endsWith(".ics") || lower.endsWith(".ical") -> {
          val text = decodeTextSmart(file.bytes)
          parseIcalItems(text, nowMs)
        }
        lower.endsWith(".html") || lower.endsWith(".htm") -> {
          val html = decodeTextSmart(file.bytes)
          parseHtmlTimetableItems(html, "html:$fileKey", baseCourse)
        }
        lower.endsWith(".csv") || lower.endsWith(".tsv") || lower.endsWith(".tab") || lower.endsWith(".txt") -> {
          val text = decodeTextSmart(file.bytes)
          when {
            text.contains("BEGIN:VCALENDAR", ignoreCase = true) -> parseIcalItems(text, nowMs)
            text.contains("<tr", ignoreCase = true) && text.contains("<td", ignoreCase = true) ->
              parseHtmlTimetableItems(text, "html:$fileKey", baseCourse)
            text.contains("<Row", ignoreCase = false) && text.contains("<Data", ignoreCase = false) ->
              com.example.data.connect.AcademicClassifier.extractEventsFromDelimitedRows(
                com.example.data.docs.XlsExtractor.extractSpreadsheetXml(file.bytes), "xml:$fileKey", baseCourse
              )
            else -> com.example.data.connect.AcademicClassifier.extractEventsFromDelimitedRows(
              text, "txt:$fileKey", baseCourse
            )
          }
        }
        lower.endsWith(".xls") -> {
          val rawText = withContext(Dispatchers.Default) {
            when {
              com.example.data.docs.XlsExtractor.isZip(file.bytes) ->
                com.example.data.docs.DocumentText.pages(file.bytes, "xlsx").joinToString("\n")
              com.example.data.docs.XlsExtractor.isOle2(file.bytes) ->
                com.example.data.docs.XlsExtractor.extractBiff8Rows(file.bytes)
              else -> {
                val txt = decodeTextSmart(file.bytes)
                when {
                  txt.contains("<tr", ignoreCase = true) && txt.contains("<td", ignoreCase = true) -> txt
                  txt.contains("<Row") && txt.contains("<Data") ->
                    com.example.data.docs.XlsExtractor.extractSpreadsheetXml(file.bytes)
                  else -> txt
                }
              }
            }
          }
          if (rawText.contains("<tr", ignoreCase = true) && rawText.contains("<td", ignoreCase = true)) {
            parseHtmlTimetableItems(rawText, "xls:$fileKey", baseCourse)
          } else {
            com.example.data.connect.AcademicClassifier.extractEventsFromDelimitedRows(rawText, "xls:$fileKey", baseCourse)
          }
        }
        else -> {
          val docType = com.example.data.docs.DocumentText.typeOf(file.name) ?: continue
          val rawText = withContext(Dispatchers.Default) {
            if (docType == "image") {
              com.example.data.docs.DocumentText.pagesWithOcr(file.bytes, "image").joinToString("\n")
            } else {
              val extracted = com.example.data.docs.DocumentText.pages(file.bytes, docType)
              val joined = extracted.joinToString("\n")
              if (docType == "pdf" && joined.trim().length < 60) {
                com.example.data.docs.DocumentText.pagesWithOcr(file.bytes, "pdf").joinToString("\n")
              } else joined
            }
          }
          com.example.data.connect.AcademicClassifier.extractEventsFromDelimitedRows(rawText, "$docType:$fileKey", baseCourse)
        }
      }.distinctBy { it.date + "|" + it.startTime + "|" + it.kind + "|" + it.title.lowercase() }

      if (events.isNotEmpty()) filesProcessed++

      for (ev in events) {
        if (ev.date.isBlank()) continue
        val match = com.example.data.connect.AcademicClassifier.detectSubjectForFile(
          fileName = ev.courseName.ifBlank { file.name },
          sampleText = "${ev.courseName}\n${ev.title}\n${ev.description}",
          subjects = subjects,
          topics = topics,
          hintSubject = ev.courseName
        )
        val isHol = ev.kind.equals("HOLIDAY", true)
        val subjectId = if (isHol) 0L else (match.subject?.id ?: 0L)
        val subjectName = if (isHol) "Holiday" else match.subject?.name ?: ev.courseName.ifBlank { baseCourse }.take(50).ifBlank { "General" }
        val ref = "upload:$fileKey:${ev.uid}"
        val old = uploadMap[ref]
        if (old != null) {
          val updatedRow = old.copy(
            subjectId = subjectId,
            subjectName = subjectName,
            topic = ev.title.take(120),
            date = ev.date,
            startTime = ev.startTime,
            endTime = ev.endTime,
            location = ev.location.ifBlank { old.location },
            eventKind = ev.kind,
            source = "COLLEGE_UPLOAD"
          )
          if (updatedRow != old) {
            dao.updateSession(updatedRow)
            uploadMap[ref] = updatedRow
            sessionsUpdated++
          }
        } else {
          // The same class from Canvas (or another import): one entry. The official timetable is the
          // authority on when and where, so its time and room win; Canvas's topic title stays.
          fun mins(t: String) = t.split(':').let { p -> (p.getOrNull(0)?.toIntOrNull() ?: return@let null) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0) }
          val evStart = mins(ev.startTime)
          val evEnd = mins(ev.endTime) ?: evStart?.plus(60)
          val same = existingSessions.firstOrNull {
            it.isCollegeEvent && it.date == ev.date && it.googleCalendarEventId?.startsWith("upload:") != true &&
              (it.topic.equals(ev.title, true) || it.subjectName.equals(subjectName, true)) &&
              (it.startTime == ev.startTime || run {
                val s0 = mins(it.startTime); val e0 = mins(it.endTime) ?: s0?.plus(60)
                s0 != null && evStart != null && s0 < (evEnd ?: evStart) && evStart < (e0 ?: s0)
              })
          }
          if (same != null) {
            // It becomes the timetable's entry (so a later Canvas sync can't put its own time and
            // "On campus" back), keeping Canvas's topic.
            val merged = same.copy(
              startTime = ev.startTime.ifBlank { same.startTime },
              endTime = ev.endTime.ifBlank { same.endTime },
              location = ev.location.ifBlank { same.location },
              googleCalendarEventId = ref,
              source = "COLLEGE_UPLOAD"
            )
            if (merged != same) {
              dao.updateSession(merged)
              existingSessions.replaceAll { if (it.id == same.id) merged else it }
              uploadMap[ref] = merged
              sessionsUpdated++
            }
          } else {
            val inserted = TimetableSession(
              userId = userId,
              subjectId = subjectId,
              subjectName = subjectName,
              topic = ev.title.take(120),
              date = ev.date,
              startTime = ev.startTime,
              endTime = ev.endTime,
              location = ev.location.ifBlank { file.name.take(40) },
              notes = ev.description.take(1200).ifBlank { "Imported from ${file.name}" },
              isAlarmEnabled = false,
              googleCalendarEventId = ref,
              sessionCategory = if (isHol) "PERSONAL" else "ACADEMIC",
              source = "COLLEGE_UPLOAD",
              eventKind = ev.kind
            )
            val sid = dao.insertSession(inserted)
            val stored = inserted.copy(id = sid)
            uploadMap[ref] = stored
            existingSessions += stored
            sessionsAdded++
          }
        }

        if (ev.date >= today && (ev.kind == "EXAM" || ev.kind == "ASSIGNMENT")) {
          val taskTitle = ev.title.take(120)
          if (tasks.none { it.title.equals(taskTitle, true) && it.dueDate == ev.date }) {
            val created = StudyTask(
              userId = userId,
              subjectName = subjectName,
              title = taskTitle,
              dueDate = ev.date,
              type = if (ev.kind == "EXAM") "EXAM" else "ASSIGNMENT"
            )
            addTask(created)
            tasks += created
            tasksAdded++
          }
        }
      }
    }
    dropClassesTheTimetableReplaces(userId) // class dates come from the timetable when there is one
    return TimetableUploadResult(filesProcessed, sessionsAdded, sessionsUpdated, tasksAdded)
  }

  /** Imports pasted timetable text (CSV, TSV, ICS, HTML, or plain lines) into the College Timetable. */
  suspend fun importTimetableText(
    userId: String,
    rawText: String,
    sourceName: String = "Pasted_Timetable",
    today: String = todayIso()
  ): TimetableUploadResult {
    val clean = rawText.trim()
    if (clean.isBlank()) return TimetableUploadResult(0, 0, 0, 0)
    val ext = when {
      clean.contains("BEGIN:VCALENDAR", ignoreCase = true) -> "ics"
      clean.contains("<tr", ignoreCase = true) && clean.contains("<td", ignoreCase = true) -> "html"
      else -> "csv"
    }
    return importTimetableDocuments(
      userId = userId,
      files = listOf(com.example.platform.PlatformActions.PickedFile("${sourceName.trim()}.$ext", clean.encodeToByteArray())),
      today = today
    )
  }

  private fun decodeTextSmart(bytes: ByteArray): String {
    if (bytes.size >= 2) {
      if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).removePrefix("\uFEFF")
      }
      if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).removePrefix("\uFEFF")
      }
    }
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
      return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 8) {
      val limit = minOf(64, bytes.size)
      val oddNuls = (1 until limit step 2).count { bytes[it] == 0.toByte() }
      val evenPrintable = (0 until limit step 2).count { bytes[it] in 0x20..0x7E }
      if (oddNuls > limit / 4 && evenPrintable > limit / 4) {
        return String(bytes, Charsets.UTF_16LE).removePrefix("\uFEFF")
      }
    }
    return try {
      val dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
      dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: Exception) {
      String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).removePrefix("\uFEFF")
    }
  }

  private fun parseIcalItems(text: String, nowMs: Long): List<com.example.data.connect.LmsCalendarItem> =
    com.example.data.connect.Ical.parse(text, nowMs - 150L * 86_400_000L, nowMs + 240L * 86_400_000L)
      .map { e ->
        val kind = com.example.data.connect.AcademicClassifier.classifyCollegeEvent(e.summary, e.description, e.allDay)
        com.example.data.connect.LmsCalendarItem(
          uid = e.uid + ":" + e.date,
          title = e.summary,
          kind = kind,
          date = e.date,
          startTime = if (kind == "HOLIDAY" || e.allDay) "" else e.startTime,
          endTime = if (kind == "HOLIDAY" || e.allDay) "" else e.endTime,
          location = e.location,
          description = e.description,
          allDay = kind == "HOLIDAY" || e.allDay
        )
      }

  private fun parseHtmlTimetableItems(
    html: String,
    uidPrefix: String,
    baseCourse: String
  ): List<com.example.data.connect.LmsCalendarItem> {
    val fromTables = com.example.data.connect.AcademicClassifier.extractEventsFromHtmlTables(html, uidPrefix, baseCourse)
    val tableSlots = fromTables.mapTo(HashSet()) { "${it.date}|${it.startTime}|${it.kind}" }
    val fromText = com.example.data.connect.AcademicClassifier.extractEventsFromText(
      com.example.data.connect.Html.toText(html), uidPrefix, baseCourse, allowLectures = true
    ).filter { "${it.date}|${it.startTime}|${it.kind}" !in tableSlots }
    return fromTables + fromText
  }

  /**
   * Plans non-overlapping personal study blocks across [dates] around the user's college schedule
   * (lectures, exams, assignment deadlines, and holidays).
   */
  suspend fun planStudyAroundCollege(userId: String, dates: List<String>, maxPerDay: Int = 2): Pair<Int, Int> {
    val sessions = dao.getSessionsListForUser(userId).toMutableList()
    val subjects = dao.getSubjectsForUser(userId).first()
    val tasks = dao.getTasksForUser(userId).first()
    val topics = dao.getTopicsForUser(userId).first()
    var added = 0
    var holidaysSkipped = 0
    for (date in dates.distinct()) {
      val isHoliday = sessions.any { it.date == date && it.eventKind.equals("HOLIDAY", true) }
      val blocks = com.example.data.connect.AcademicClassifier.buildStudyPlanBlocksAroundCollege(
        userId = userId,
        date = date,
        existingSessions = sessions,
        subjects = subjects,
        tasks = tasks,
        topics = topics,
        maxBlocks = maxPerDay
      )
      if (isHoliday && blocks.isEmpty()) holidaysSkipped++
      for (b in blocks) {
        val sid = addSession(b)
        sessions += b.copy(id = sid)
        added++
      }
    }
    return added to holidaysSkipped
  }

  /** The topics read from a document, for a quiz on just that document. */
  suspend fun topicsOfDocument(userId: String, externalId: String): List<StudyTopic> =
    dao.getTopicsForUser(userId).first().filter { it.uploadedFileName == externalId }

  private fun safeName(name: String) = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim().trimEnd('.').ifBlank { "file" }

  private fun uniqueFile(dir: java.io.File, name: String): java.io.File {
    var f = java.io.File(dir, name)
    var n = 2
    while (f.exists()) {
      f = java.io.File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "pdf"))
      n++
    }
    return f
  }

  /**
   * Reads a document into knowledge: finds the topics it actually teaches (a model, your API key
   * first; or the built-in reader) and saves them as topics under its subject, with study notes. The
   * tutor and quizzes use them; questions are written when a quiz is made. Progress is saved on the
   * document as it goes, so both devices show it.
   */
  suspend fun scanDocument(
    userId: String,
    docId: Long,
    selectedPages: Set<Int>? = null
  ): Boolean {
    var doc = dao.getCourseDocument(docId) ?: return false
    if (!doc.isImportant) return false
    suspend fun stage(status: String, progress: Int) = dao.setQuizStatus(doc.id, status, progress)
    return try {
      val file = doc.localPath.takeIf { it.isNotBlank() }?.let { java.io.File(it) }?.takeIf { it.isFile }
      val fileBytes = file?.let { withContext(Dispatchers.IO) { it.readBytes() } }
      val isPdf = doc.fileType.equals("pdf", true) || (file?.name?.endsWith(".pdf", true) == true)
      val isImage = doc.fileType.equals("image", true)
      val deferredOcr = doc.quizStatus == "queued_ocr"
      stage("reading", 5)

      // 1. Run local parsers + on-device OCR (ML Kit / Windows OCR) first before cloud multimodal APIs.
      if (fileBytes != null) {
        val currentPages = doc.pages
        val needsExtraction = deferredOcr || doc.text.isBlank() ||
          (isPdf && (
            (currentPages.isNotEmpty() && currentPages.all { it.isBlank() }) ||
              currentPages.any { com.example.data.docs.DocumentText.hasGarbledPdfText(it) }
            ))
        if (needsExtraction) {
          val extracted = withContext(Dispatchers.Default) {
            com.example.data.docs.DocumentText.pagesWithOcr(fileBytes, doc.fileType, selectedPages)
          }.mapIndexed { idx, text -> if (selectedPages == null || (idx + 1) in selectedPages) text else "" }
          if (extracted.isNotEmpty()) {
            doc = doc.copy(text = extracted.joinToString("\u000C").take(400_000), pageCount = extracted.size, quizStatus = "reading", quizProgress = 10)
            dao.upsertCourseDocument(doc)
          }
        }
      }

      // 2. Tier 2: Local Ollama Vision only on truly blank or sparse visual-diagram pages (skip clean divider/title slides).
      if (fileBytes != null && (isPdf || isImage) && ai.canReadImagesLocally()) {
        val mutablePages = doc.pages.toMutableList()
        val sparseIndices = when {
          isImage -> if (mutablePages.firstOrNull().orEmpty().trim().length < 80) listOf(1) else emptyList()
          else -> {
            val alwaysSparse = mutableListOf<Int>()
            val maybeDiagram = mutableListOf<Int>()
            for ((idx, txt) in mutablePages.withIndex()) {
              val p = idx + 1
              if (selectedPages != null && p !in selectedPages) continue
              val trimmedLen = txt.trim().length
              if (trimmedLen < 25) alwaysSparse += p
              else if (trimmedLen < 80) maybeDiagram += p
            }
            if (alwaysSparse.size >= 4 || maybeDiagram.isEmpty()) {
              alwaysSparse.take(4)
            } else {
              val hasDiagram = when {
                maybeDiagram.size == 1 -> if (com.example.data.docs.DocumentText.pdfPageHasDiagram(fileBytes, maybeDiagram[0])) setOf(maybeDiagram[0]) else emptySet()
                else -> com.example.data.docs.pdfDiagramPages(fileBytes)
              }
              (alwaysSparse + maybeDiagram.filter { it in hasDiagram }).sorted().take(4)
            }
          }
        }
        if (sparseIndices.isNotEmpty()) {
          stage("reading", 10)
          val pageImages = if (isImage) mapOf(1 to fileBytes)
          else com.example.data.docs.DocumentText.renderPagesAsImages(fileBytes, sparseIndices)
          var updated = false
          pageImages.forEach { (pageNum, imgBytes) ->
            val visionText = withTimeoutOrNull(45_000L) {
              ai.extractVisualPageWithOllama(imgBytes, "${doc.title} p.$pageNum")
            }
            if (!visionText.isNullOrBlank()) {
              val idx = pageNum - 1
              val existing = mutablePages.getOrNull(idx).orEmpty().trim()
              val combined = if (existing.isBlank()) visionText else "$existing\n\n[Visual / Diagram Notes]\n$visionText"
              if (idx in mutablePages.indices) mutablePages[idx] = combined
              else if (mutablePages.isEmpty() && idx == 0) mutablePages += combined
              updated = true
            }
          }
          if (updated) {
            doc = doc.copy(text = mutablePages.joinToString("\u000C").take(400_000), pageCount = maxOf(doc.pageCount, mutablePages.size), quizStatus = "reading", quizProgress = 12)
            dao.upsertCourseDocument(doc)
          }
        }
      }

      val pages = doc.pages
      val missed = mutableSetOf<Int>()
      val sections = sections(pages, 9000, selectedPages)
      val isPdfOrImage = isPdf || isImage
      val extractedChars = sections.sumOf { it.text.trim().length }

      // 3. Cloud multimodal fallback ONLY when local extraction + OCR + Ollama Vision yielded insufficient text.
      val wholePdf = if (isPdfOrImage && extractedChars < 40 && fileBytes != null && ai.canReadPdf(fileBytes.size)) {
        val mime = if (doc.fileType.equals("image", true)) com.example.data.connect.DriveClient.mimeFor("image").let {
          when {
            doc.title.lowercase().endsWith(".jpg") || doc.title.lowercase().endsWith(".jpeg") -> "image/jpeg"
            doc.title.lowercase().endsWith(".webp") -> "image/webp"
            else -> it
          }
        } else "application/pdf"
        stage("topics", 15)
        ai.topicsInPdf(doc.title, doc.subjectName, fileBytes, doc.pageCount, missed, selectedPages, mime) { done, total ->
          stage("topics", 15 + 70 * done / total)
        }?.takeIf { it.isNotEmpty() }
      } else {
        null
      }

      if (sections.isEmpty() && wholePdf == null) {
        stage("failed: no readable text (a scan or images only)", 0)
        return false
      }

      // 3. The topics the file teaches: from local/OCR text sections, or any pages cloud PDF missed.
      if (wholePdf == null) stage("topics", 15)
      val targetSections = if (wholePdf != null) sections.filter { s -> s.pages.any { it in missed } } else sections
      val byTitle = LinkedHashMap<String, MutableList<com.example.data.ai.StudyAi.FileTopic>>()
      wholePdf?.forEach { t -> byTitle.getOrPut(t.title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()) { mutableListOf() } += t }
      val builtIn = mutableListOf<Pair<String, String>>()
      var fallbackWhy: String? = null
      // Two parts per key that can read at once (3 to 6): each key answers in turn, and a busy one
      // hands over to the next. More keys, faster reading.
      val read = java.util.concurrent.atomic.AtomicInteger()
      val gate = kotlinx.coroutines.sync.Semaphore((ai.cloudsFor(com.example.data.ai.AiJob.READ).size * 2).coerceIn(3, 6))
      val answers = kotlinx.coroutines.coroutineScope {
        targetSections.map { section ->
          async {
            gate.withPermit {
              ai.waitForCloud()
              val topics = ai.topicsInFile(doc.title, doc.subjectName, section.text)
              val why = if (topics == null) ai.lastError ?: "no AI model answered" else null
              stage("topics", (if (wholePdf != null) 85 else 15) + (if (wholePdf != null) 10 else 80) * read.incrementAndGet() / targetSections.size.coerceAtLeast(1))
              Triple(section, topics, why)
            }
          }
        }.awaitAll()
      }
      for ((section, found, why) in answers) {
        if (found != null) {
          // A share of the topics per part, so a long file's later chapters aren't crowded out.
          found.take(maxOf(2, 24 / sections.size)).forEach { t -> byTitle.getOrPut(t.title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()) { mutableListOf() } += t }
        } else {
          fallbackWhy = why
          com.example.platform.Log.w("QuizFromFile", "Built-in reader for part of ${doc.title}: $fallbackWhy")
          // No model answered for this part: the built-in reader takes these pages, the rest keeps the model's topics.
          builtIn += com.example.data.ai.LectureQuiz.topicsFromPages(pages, doc.title.substringBeforeLast('.'), only = section.pages).map { it.title to it.notes }
        }
      }
      val found: List<Pair<String, String>> = run {
        byTitle.values.take(25).map { parts ->
          val first = parts.first()
          val pageList = parts.flatMap { it.pages }.distinct().sorted()
          val excerpt = pageList.take(4).mapNotNull { pages.getOrNull(it - 1) }.joinToString("\n\n").take(2500)
          first.title to buildString {
            append(parts.joinToString("\n\n") { it.summary })
            val points = parts.flatMap { it.keyPoints }.distinct()
            if (points.isNotEmpty()) append("\n\nKey points:\n").append(points.joinToString("\n") { "- $it" })
            if (excerpt.isNotBlank()) append("\n\nFrom the file").append(if (pageList.isNotEmpty()) " (p. ${pageList.joinToString(", ")})" else "").append(":\n").append(excerpt)
          }
        } + builtIn.filter { (title, _) -> byTitle.keys.none { it == title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() } }
      }
      if (found.isEmpty()) {
        stage("failed: no study topics found (only course information?)", 0)
        return false
      }

      // 2. Topics under the file's subject, replacing what an earlier quiz made from this file.
      dao.getTopicsForUser(userId).first().filter { it.sourceType == "COURSE_FILE" && it.uploadedFileName == doc.externalId }
        .forEach { deleteTopic(it.id, userId) }
      val today = todayIso()
      val made = found.map { (title, notes) ->
        val topic = StudyTopic(
          userId = userId, subjectId = doc.subjectId, subjectName = doc.subjectName, title = title.take(80),
          dateStudied = today, descriptionNotes = notes.take(60_000), sourceType = "COURSE_FILE",
          uploadedFileName = doc.externalId, nextRevisionDate = today
        )
        topic.copy(id = addTopic(topic))
      }
      syncMemoryConceptsForSubject(
        userId = userId,
        subjectId = doc.subjectId.takeIf { it > 0L },
        subjectName = doc.subjectName,
        sourceTag = if (doc.source == "upload") "Study File" else doc.source.replaceFirstChar { it.uppercase() },
        sourceTitle = doc.title,
        items = made.map { it.title to it.descriptionNotes }
      )

      courseCache = null
      // "ready", or "ready: built-in reader (why)" when no model could read (part of) the file.
      stage(if (fallbackWhy == null) "ready" else "ready: built-in reader ($fallbackWhy)".take(200), 100)
      true
    } catch (e: kotlinx.coroutines.CancellationException) {
      stage("failed: stopped before it finished", 0)
      throw e
    } catch (e: Exception) {
      stage("failed: ${e.message ?: "something went wrong"}".take(160), 0)
      false
    }
  }

  private class Section(val text: String, val pages: Set<Int>)

  /**
   * Page texts joined into sections of about [size] characters, each page marked "[Page n]". Lines
   * repeated on most pages (headers, footers, author lines) are left out.
   */
  private fun sections(pages: List<String>, size: Int, selectedPages: Set<Int>? = null): List<Section> {
    val clean = com.example.data.ai.LectureQuiz.withoutBoilerplate(pages)
    val out = mutableListOf<Section>()
    val current = StringBuilder()
    val inCurrent = mutableSetOf<Int>()
    clean.forEachIndexed { i, page ->
      val pageNum = i + 1
      if (selectedPages != null && pageNum !in selectedPages) return@forEachIndexed
      if (page.isBlank()) return@forEachIndexed
      val piece = "[Page $pageNum]\n" + page.take(size)
      if (current.length + piece.length > size && current.isNotEmpty()) {
        out += Section(current.toString(), inCurrent.toSet())
        current.clear(); inCurrent.clear()
      }
      current.append(piece).append("\n\n")
      inCurrent += pageNum
    }
    if (current.isNotBlank()) out += Section(current.toString(), inCurrent.toSet())
    return out.take(12) // a long book: its first dozen sections
  }

  suspend fun resolveOrCreateSubjectForImport(
    userId: String,
    title: String,
    rawText: String,
    sourceUrl: String,
    discoveredTopics: List<String>,
    manualSubject: Subject? = null
  ): Subject {
    if (manualSubject != null) return manualSubject

    val existingSubjects = dao.getSubjectsForUser(userId).first()
    val suggestion = ChatKnowledgeExtractor.detectBestSubject(
      title = title,
      rawText = rawText,
      sourceUrl = sourceUrl,
      discoveredTopics = discoveredTopics,
      existingSubjects = existingSubjects
    )
    if (suggestion.matchedSubject != null) {
      return suggestion.matchedSubject
    }

    val existingByName = existingSubjects.firstOrNull {
      it.name.equals(suggestion.suggestedName, ignoreCase = true)
    }
    if (existingByName != null) {
      return existingByName
    }

    val newSubId = addSubject(
      name = suggestion.suggestedName,
      code = suggestion.suggestedCode,
      colorHex = suggestion.suggestedColorHex,
      userId = userId
    )
    return Subject(
      id = newSubId,
      userId = userId,
      name = suggestion.suggestedName,
      code = suggestion.suggestedCode,
      colorHex = suggestion.suggestedColorHex
    )
  }

  suspend fun moveImportedChatToSubject(
    userId: String,
    chat: ImportedChat,
    targetSubject: Subject
  ) {
    dao.updateImportedChat(
      chat.copy(
        subjectId = targetSubject.id,
        subjectName = targetSubject.name
      )
    )
    dao.updateConceptsSubjectForChat(
      chatId = chat.id,
      subjectId = targetSubject.id,
      subjectName = targetSubject.name
    )
    val topicsToUpdate = dao.getTopicsForUser(userId).first()
      .filter { it.sourceType == "IMPORTED_CHAT" && it.uploadedFileName == chat.title }
      .map { it.copy(subjectId = targetSubject.id, subjectName = targetSubject.name) }
    if (topicsToUpdate.isNotEmpty()) {
      dao.updateTopics(topicsToUpdate)
    }
  }

  suspend fun updateImportedChat(chat: ImportedChat) {
    dao.updateImportedChat(chat)
  }

  suspend fun deleteImportedChat(userId: String, chatId: Long) {
    val chat = dao.getImportedChatById(chatId)
    val chatTitle = chat?.title ?: ""
    dao.deleteImportedChatAtomic(chatId)
    if (chatTitle.isNotBlank()) {
      val topics = dao.getTopicsForUser(userId).first()
      for (t in topics) {
        if (t.sourceType == "IMPORTED_CHAT" && t.uploadedFileName == chatTitle) {
          deleteTopic(t.id, userId)
        }
      }
    }
  }

  suspend fun updateExtractedConcept(concept: ExtractedConcept) {
    dao.updateExtractedConcept(concept)
  }

  suspend fun deleteExtractedConcept(conceptId: Long) {
    dao.deleteExtractedConceptById(conceptId)
  }

  // --- Quiz Generation & Assembly ---
  data class GeneratedQuiz(
    val questions: List<QuizQuestion>,
    val testedTopics: List<StudyTopic>,
    val queuedUntestedTopics: List<StudyTopic>,
    val isAllCovered: Boolean
  )

  suspend fun assembleWeekendQuiz(
    config: QuizConfig,
    filterSubjectId: Long? = null,
    forceWeakOnly: Boolean = false,
    userId: String = "",
    /** Only these topics (a quiz on one document). */
    onlyTopicIds: Set<Long>? = null,
    /** Called as each topic's questions are ready: (done, total, topic title). */
    onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }
  ): GeneratedQuiz {
    // Everything stored (tutor conversations, imported chats, concepts) becomes quiz material.
    if (userId.isNotBlank()) runCatching { quizSources.refresh(userId) }
    val allTopicsList = (if (userId.isNotBlank()) {
      dao.getTopicsForUser(userId).first()
    } else {
      dao.getAllTopics().first()
    }).filter { it.sourceType != "IMPORTED_LMS" } // course pages (info, overviews) aren't quiz material
    if (allTopicsList.isEmpty()) {
      return GeneratedQuiz(emptyList(), emptyList(), emptyList(), isAllCovered = true)
    }

    var eligibleTopics = if (onlyTopicIds != null) allTopicsList.filter { it.id in onlyTopicIds } else when (filterSubjectId) {
      null -> allTopicsList
      // "General": topics whose subject doesn't exist (none chosen, or since deleted).
      0L -> {
        val known = (if (userId.isNotBlank()) dao.getSubjectsForUser(userId) else dao.getAllSubjects()).first().mapTo(HashSet()) { it.id }
        allTopicsList.filter { it.subjectId !in known }
      }
      else -> allTopicsList.filter { it.subjectId == filterSubjectId }
    }

    // Filter by questionSource: ALL, MANUAL, IMPORTED_CHAT, UPLOAD
    eligibleTopics = when (config.questionSource) {
      "MANUAL" -> eligibleTopics.filter { it.sourceType == "MANUAL" || it.sourceType == "PASTED" }
      "IMPORTED_CHAT" -> eligibleTopics.filter { it.sourceType == "IMPORTED_CHAT" }
      QuizSources.TUTOR_CHAT -> eligibleTopics.filter { it.sourceType == QuizSources.TUTOR_CHAT }
      "UPLOAD" -> eligibleTopics.filter { it.sourceType == "UPLOAD" }
      else -> eligibleTopics
    }

    if (eligibleTopics.isEmpty()) {
      return GeneratedQuiz(emptyList(), emptyList(), emptyList(), isAllCovered = true)
    }

    // Sort topics by priority:
    // 1. Weak / Struggling topics
    // 2. Overdue / Never tested topics
    // 3. Spaced repetition interval reached
    val sortedTopics = eligibleTopics.sortedWith(
      compareByDescending<StudyTopic> { topic ->
        var priorityScore = 0
        if (topic.masteryLevel == "STRUGGLING") priorityScore += 50
        if (topic.timesTested == 0) priorityScore += 40
        if (topic.timesTested > 0 && topic.timesCorrect < topic.timesTested) priorityScore += 30
        if (topic.nextRevisionDate <= getTodayDateString()) priorityScore += 20
        priorityScore
      }.thenBy { it.lastTestedDate ?: "1970-01-01" }
    )

    val targetTopicList = if (forceWeakOnly) {
      sortedTopics.filter { it.masteryLevel == "STRUGGLING" || it.timesCorrect < it.timesTested }
        .ifEmpty { sortedTopics }
    } else {
      sortedTopics
    }

    val maxQuestions = config.questionCount.coerceAtLeast(1)
    val questionsPerTopic = if (targetTopicList.size >= maxQuestions) 1 else (maxQuestions / targetTopicList.size).coerceAtLeast(1)
    // 10 questions over 6 topics is 2,2,2,2,1,1, not 1 each.
    val oneMoreFor = if (targetTopicList.size >= maxQuestions) 0 else maxQuestions % targetTopicList.size

    val history = askedHistory(userId)
    val distractors = LocalAiEngine.distractorPool(allTopicsList)
    val concepts = conceptsFor(userId, targetTopicList)

    // How many questions each topic gives: the count is spread, weakest topics first. Questions
    // already written (the reserve) come first, a few per topic, so the quiz starts without waiting
    // for the AI; only what's still missing is written now.
    val askedWords = history.keys.map { LocalAiEngine.keyWords(it.substringBefore("|")) }
    val ready = targetTopicList.associateWith { t ->
      savedQuestions(t, config).count { LocalAiEngine.questionKey(it) !in history && !LocalAiEngine.isNearDuplicate(it.questionText, askedWords) }
    }
    val needs = LinkedHashMap<StudyTopic, Int>()
    var planned = 0
    for ((index, topic) in targetTopicList.withIndex()) {
      if (planned >= maxQuestions) break
      val share = questionsPerTopic + if (index < oneMoreFor) 1 else 0
      val n = minOf(ready.getValue(topic), maxOf(share, 3), maxQuestions - planned)
      if (n > 0) { needs[topic] = n; planned += n }
    }
    // Still short: the rest of what's ready, before anything has to be written.
    for (topic in targetTopicList) {
      if (planned >= maxQuestions) break
      val have = needs[topic] ?: 0
      val n = minOf(ready.getValue(topic) - have, maxQuestions - planned)
      if (n > 0) { needs[topic] = have + n; planned += n }
    }
    for ((index, topic) in targetTopicList.withIndex()) {
      if (planned >= maxQuestions) break
      val share = questionsPerTopic + if (index < oneMoreFor) 1 else 0
      val have = needs[topic] ?: 0
      val n = (share - have).coerceAtMost(maxQuestions - planned)
      if (n > 0) { needs[topic] = have + n; planned += n }
    }

    val done = java.util.concurrent.atomic.AtomicInteger(0)
    onProgress(0, needs.size, needs.keys.firstOrNull()?.title.orEmpty())
    val picked: List<Pair<StudyTopic, List<QuizQuestion>>> = coroutineScope {
      needs.map { (topic, n) ->
        async {
          (topic to pickQuestions(topic, n, config, history, concepts[topic.title], distractors)).also { onProgress(done.incrementAndGet(), needs.size, topic.title) }
        }
      }.awaitAll()
    }.toMutableList().also { list ->
      // A topic that came up short: take more from the topics that weren't needed.
      var total = list.sumOf { it.second.size }
      for (topic in targetTopicList.drop(needs.size)) {
        if (total >= maxQuestions) break
        val more = pickQuestions(topic, (maxQuestions - total).coerceAtMost(questionsPerTopic), config, history, concepts[topic.title], distractors)
        if (more.isNotEmpty()) {
          list.add(topic to more)
          total += more.size
        }
      }
    }

    val selectedTopics = picked.filter { it.second.isNotEmpty() }.map { it.first }
    val assembledQuestions = picked.flatMap { it.second }.shuffled()
    rememberServed(assembledQuestions)

    val selectedIds = selectedTopics.map { it.id }.toSet()
    val queuedUntested = eligibleTopics.filter { !selectedIds.contains(it.id) }
    val isAllCovered = queuedUntested.isEmpty()

    return GeneratedQuiz(
      questions = assembledQuestions,
      testedTopics = selectedTopics,
      queuedUntestedTopics = queuedUntested,
      isAllCovered = isAllCovered
    )
  }

  // --- Which questions a quiz gets ---

  /**
   * A model on the PC or phone works through requests one at a time; sending a quiz's worth at once
   * leaves the last ones waiting past the timeout, so two at a time. A cloud model answers many
   * requests in parallel, so a quiz's topics are written together there.
   */
  private val localModelSlots = kotlinx.coroutines.sync.Semaphore(2)
  private val cloudModelSlots = kotlinx.coroutines.sync.Semaphore(6)
  private suspend fun modelSlots() =
    if (ai.backend(com.example.data.ai.AiTask.ANSWER)?.label?.startsWith("Cloud") == true) cloudModelSlots else localModelSlots

  /** Questions served this session (newest last), so leaving a quiz early still moves on to new ones. */
  private val recentlyServed = LinkedHashSet<String>()

  private fun rememberServed(questions: List<QuizQuestion>) = synchronized(recentlyServed) {
    questions.forEach { q ->
      val key = LocalAiEngine.questionKey(q)
      recentlyServed.remove(key)
      recentlyServed.add(key)
    }
  }

  /**
   * When each question was last asked, as a rank (higher is more recent): from finished quizzes,
   * which sync between devices, then this session's quizzes.
   */
  private suspend fun askedHistory(userId: String): Map<String, Int> {
    val attempts = (if (userId.isNotBlank()) dao.getQuizAttemptsForUser(userId) else dao.getAllQuizAttempts()).first()
    val rank = HashMap<String, Int>()
    var n = 0
    for (attempt in attempts.sortedBy { it.id }) {
      n++
      runCatching { org.json.JSONArray(attempt.detailsJson.ifBlank { "[]" }) }.getOrNull()?.let { arr ->
        for (i in 0 until arr.length()) {
          val k = arr.optJSONObject(i)?.optString("k")?.takeIf { it.isNotBlank() } ?: continue
          // Early records kept "question|answer" for every question.
          rank[if (k.startsWith("which of these is from your")) k else k.substringBefore("|")] = n
        }
      }
    }
    synchronized(recentlyServed) { recentlyServed.forEach { rank[it] = ++n } }
    return rank
  }

  private suspend fun conceptsFor(userId: String, topics: List<StudyTopic>): Map<String, ExtractedConcept> {
    // Topics made from a chat are named after the concept, so match on the concept's name.
    val titles = topics.filter { it.sourceType == "IMPORTED_CHAT" }.map { it.title }.distinct()
    return if (titles.isEmpty()) emptyMap() else dao.getConceptsByNames(userId, titles).associateBy { it.conceptName }
  }

  private fun fits(q: QuizQuestion, config: QuizConfig) =
    (config.difficulty == "MIXED" || q.difficulty.equals(config.difficulty, ignoreCase = true)) &&
      (config.questionTypes.isEmpty() || q.questionType in config.questionTypes)

  /** The topic's saved questions that fit [config]; placeholders from a time without a model are deleted. */
  private suspend fun savedQuestions(topic: StudyTopic, config: QuizConfig): List<QuizQuestion> {
    val (placeholders, real) = dao.getQuestionsForTopicIds(listOf(topic.id)).partition { LocalAiEngine.isGenericTemplate(it) }
    if (placeholders.isNotEmpty()) dao.deleteQuestionsByIds(placeholders.map { it.id })
    return real.filter { fits(it, config) }
  }

  /**
   * [n] questions on [topic]: ones never asked first, then newly written ones (the model is told
   * what already exists), then the ones asked longest ago.
   */
  private suspend fun pickQuestions(
    topic: StudyTopic,
    n: Int,
    config: QuizConfig,
    history: Map<String, Int>,
    concept: ExtractedConcept?,
    distractors: List<Pair<Long, String>>
  ): List<QuizQuestion> {
    if (n <= 0) return emptyList()
    val saved = savedQuestions(topic, config)
    // Not asked before, not even reworded.
    val askedWords = history.keys.map { LocalAiEngine.keyWords(it.substringBefore("|")) }
    val chosen = saved
      .filter { LocalAiEngine.questionKey(it) !in history && !LocalAiEngine.isNearDuplicate(it.questionText, askedWords) }
      .shuffled().take(n).toMutableList()
    if (chosen.size < n) chosen += writeNewQuestions(topic, n - chosen.size, config, saved, history.keys, concept, distractors)
    if (chosen.size < n) {
      val chosenIds = chosen.mapTo(HashSet()) { it.id }
      chosen += saved.filter { it.id !in chosenIds }.sortedBy { history[LocalAiEngine.questionKey(it)] ?: 0 }.take(n - chosen.size)
    }
    // Labelled with the topic as it is now (it may have moved subject or been renamed).
    return chosen.map { it.copy(subjectName = topic.subjectName, topicTitle = topic.title) }
  }

  /**
   * Writes and saves up to [count] questions on [topic] that differ from [existing]. Uses the model,
   * else multiple choice built from the material. Saved questions get their ids, which the quiz
   * screen keys answers by.
   */
  private suspend fun writeNewQuestions(
    topic: StudyTopic,
    count: Int,
    config: QuizConfig,
    existing: List<QuizQuestion>,
    asked: Set<String>,
    concept: ExtractedConcept?,
    distractors: List<Pair<Long, String>>,
    /** Only the model's questions (for the reserve); nothing when no model answers. */
    modelOnly: Boolean = false
  ): List<QuizQuestion> {
    val known = existing.mapTo(HashSet()) { LocalAiEngine.questionKey(it) } + asked
    val avoid = existing.map { it.questionText }
    val fromModel = modelSlots().withPermit {
      // A few spare, since some come back as repeats of what the student already had.
      val ask = if (avoid.isEmpty()) count else (count + 2).coerceAtMost(6)
      if (concept != null) {
        ai.modelQuestionsForConcept(concept, ask, config.difficulty, config.questionTypes, avoid).map { it.copy(topicId = topic.id) }
      } else {
        ai.modelQuestionsForTopic(topic, ask, config.difficulty, config.questionTypes, avoid)
      }
    }
    // Drop the model's repeats, reworded ones included, and repeats within its own reply.
    val knownWords = (existing.map { LocalAiEngine.keyWords(it.questionText) } + asked.map { LocalAiEngine.keyWords(it.substringBefore("|")) }).toMutableList()
    var fresh = fromModel.filter { q ->
      val isNew = LocalAiEngine.questionKey(q) !in known && !LocalAiEngine.isNearDuplicate(q.questionText, knownWords)
      if (isNew) knownWords.add(LocalAiEngine.keyWords(q.questionText))
      isNew
    }
    if (fresh.size < count && !modelOnly) {
      val local = buildList {
        // Real questions from definitions, key terms and lists in the material; other topics'
        // definitions make the wrong options.
        // Wrong options from the same subject, so they're plausible ("Lemma" is no option for a
        // question on telephone networks); other subjects only when it has too few terms.
        val others = (if (topic.userId.isNotBlank()) dao.getTopicsForUser(topic.userId).first() else dao.getAllTopics().first())
          .filter { it.id != topic.id && it.sourceType != "IMPORTED_LMS" }
        val sameSubject = others.filter { it.subjectId == topic.subjectId }.flatMap { com.example.data.ai.LectureQuiz.definitions(it.descriptionNotes) }
        val pool = (if (sameSubject.size >= 6) sameSubject else sameSubject + others.filter { it.subjectId != topic.subjectId }
          .flatMap { com.example.data.ai.LectureQuiz.definitions(it.descriptionNotes) }).take(80)
        addAll(com.example.data.ai.LectureQuiz.questions(topic, count * 3, config.difficulty.takeIf { it != "MIXED" } ?: "MEDIUM", pool).filter { fits(it, config) })
        if (concept != null) {
          // It cycles through question types; ask for extra and keep the allowed ones.
          addAll(LocalAiEngine.generateLocalQuizQuestionsForConcept(concept, count * 4, config.difficulty).filter { fits(it, config) })
        }
        if (config.questionTypes.isEmpty() || StudyAi.MCQ in config.questionTypes) {
          addAll(LocalAiEngine.mcqFromNotes(topic, count, config.difficulty, distractors, known))
        }
        if (config.questionTypes.isEmpty() || "SHORT_ANSWER" in config.questionTypes) {
          addAll(LocalAiEngine.questionsFromNotes(topic, count, config.difficulty))
        }
      }
      val taken = fresh.mapTo(HashSet()) { LocalAiEngine.questionKey(it) }
      fresh = fresh + local.filter { val k = LocalAiEngine.questionKey(it); k !in known && taken.add(k) }
    }
    // Too little material for multiple choice (it needs three wrong options) and no model: a typed-answer
    // question from the notes beats an empty quiz.
    if (fresh.isEmpty() && existing.isEmpty() && !modelOnly) {
      fresh = LocalAiEngine.questionsFromNotes(topic, count, config.difficulty).filter { LocalAiEngine.questionKey(it) !in known }
    }
    fresh = fresh.take(count).map { it.copy(topicId = topic.id) }
    if (fresh.isEmpty()) return emptyList()
    currentCoroutineContext().ensureActive() // a cancelled look-ahead saves nothing
    val ids = dao.insertQuestions(fresh)
    return fresh.zip(ids) { q, id -> q.copy(id = id) }
  }

  /**
   * Keeps [perSubject] unasked questions written by the AI ready for every subject, and for every
   * uploaded document on its own (its "Make quiz"), so a quiz starts at once from them instead of
   * waiting for the model. The topics with the fewest ready questions get new ones first. One group
   * at a time, waiting out a free plan's "slow down", so it doesn't use up the limits the student's
   * own requests need. Nothing is written when no model is set up (built-in questions are instant
   * anyway). [onlySubjectIds] limits it to some subjects. Returns how many questions were written.
   */
  suspend fun topUpQuestionReserve(userId: String, config: QuizConfig, perSubject: Int = 10, onlySubjectIds: Set<Long>? = null): Int {
    if (ai.quizBackends().isEmpty()) return 0
    val all = (if (userId.isNotBlank()) dao.getTopicsForUser(userId).first() else dao.getAllTopics().first())
      .filter { it.sourceType != "IMPORTED_LMS" }
    val history = askedHistory(userId)
    val askedWords = history.keys.map { LocalAiEngine.keyWords(it.substringBefore("|")) }
    val distractors = LocalAiEngine.distractorPool(all)
    val written = java.util.concurrent.atomic.AtomicInteger()
    // A document's topics are a group of their own; the rest of a subject's topics are another.
    val groups = all.filter { onlySubjectIds == null || it.subjectId in onlySubjectIds }
      .groupBy { t -> t.uploadedFileName?.takeIf { t.sourceType == "COURSE_FILE" && it.startsWith("upload:") } ?: "subject:${t.subjectId}" }
      // Documents first: they were just added, and "Make quiz" on them is what's waited for.
      .entries.sortedBy { !it.key.startsWith("upload:") }.map { it.value }
    // Three subjects or documents fill at once (each mostly waits on the AI), not one after another.
    val slots = kotlinx.coroutines.sync.Semaphore(3)
    kotlinx.coroutines.coroutineScope {
    groups.map { topics -> async { slots.withPermit {
        run {
          val ready = topics.associateWith { t ->
            savedQuestions(t, config).count { LocalAiEngine.questionKey(it) !in history && !LocalAiEngine.isNearDuplicate(it.questionText, askedWords) }
          }.toMutableMap()
          var missing = perSubject - ready.values.sum()
          if (missing <= 0) return@run
          val concepts = conceptsFor(userId, topics)
          var failures = 0
          while (missing > 0 && failures < 3) {
            currentCoroutineContext().ensureActive()
            ai.waitForCloud()
            val topic = ready.minByOrNull { it.value }?.key ?: break
            // Four per request: fewer round trips to the AI for the same number of questions.
            val made = writeNewQuestions(topic, minOf(4, missing), config, savedQuestions(topic, config), history.keys, concepts[topic.title], distractors, modelOnly = true)
            // A topic the model gives nothing for isn't asked again this time.
            ready[topic] = if (made.isEmpty()) Int.MAX_VALUE else ready.getValue(topic) + made.size
            if (made.isEmpty()) failures++ else failures = 0
            missing -= made.size
            written.addAndGet(made.size)
          }
        }
    } } }.awaitAll()
    }
    return written.get()
  }

  /**
   * Writes new questions ahead of time for [topics] (up to [perTopic] each), so the next quiz is ready
   * sooner and different. Topics that already have enough unasked questions are skipped.
   */
  suspend fun prepareNextQuestions(topics: List<StudyTopic>, perTopic: Int, config: QuizConfig, userId: String) {
    val history = askedHistory(userId)
    val all = if (userId.isNotBlank()) dao.getTopicsForUser(userId).first() else dao.getAllTopics().first()
    val distractors = LocalAiEngine.distractorPool(all)
    val concepts = conceptsFor(userId, topics)
    val askedWords = history.keys.map { LocalAiEngine.keyWords(it.substringBefore("|")) }
    kotlinx.coroutines.coroutineScope {
      topics.map { topic ->
        async {
          currentCoroutineContext().ensureActive()
          val saved = savedQuestions(topic, config)
          val unasked = saved.count { LocalAiEngine.questionKey(it) !in history && !LocalAiEngine.isNearDuplicate(it.questionText, askedWords) }
          if (unasked < perTopic) {
            writeNewQuestions(topic, perTopic - unasked, config, saved, history.keys, concepts[topic.title], distractors)
          }
        }
      }.awaitAll()
    }
  }

  suspend fun evaluateUserAnswer(
    question: QuizQuestion,
    userAnswer: String
  ): EvaluationResult {
    return ai.evaluateAnswer(question, userAnswer)
  }

  // --- Spaced Repetition Updates ---
  suspend fun recordQuizResults(
    title: String,
    questions: List<QuizQuestion>,
    userAnswers: Map<Long, String>,
    evaluations: Map<Long, EvaluationResult>,
    topicsCoveredCount: Int,
    topicsSkippedCount: Int,
    userId: String = ""
  ): QuizAttempt {
    val total = questions.size
    val correctCount = questions.count { q ->
      evaluations[q.id]?.isCorrect == true
    }
    val scorePercentage = if (total > 0) (correctCount * 100 / total) else 0
    val today = getTodayDateString()

    // Group question results by topic to update spaced repetition
    val topicResults = mutableMapOf<Long, MutableList<Boolean>>()
    for (q in questions) {
      val isCorrect = evaluations[q.id]?.isCorrect ?: false
      topicResults.getOrPut(q.topicId) { mutableListOf() }.add(isCorrect)
    }

    val topicIds = topicResults.keys.toList()
    val topicsById = if (topicIds.isNotEmpty()) {
      dao.getTopicsByIds(topicIds).associateBy { it.id }
    } else emptyMap()
    val topicTitles = topicsById.values.map { it.title }.distinct()
    val conceptsByTopicTitle = if (topicTitles.isNotEmpty()) {
      dao.getConceptsByTopics(userId, topicTitles).associateBy { it.topic }
    } else emptyMap()

    val updatedTopics = mutableListOf<StudyTopic>()
    val updatedConcepts = mutableListOf<ExtractedConcept>()

    for ((topicId, results) in topicResults) {
      val topic = topicsById[topicId] ?: continue
      val allCorrect = results.all { it }
      val totalTested = topic.timesTested + results.size
      val totalCorrect = topic.timesCorrect + results.count { it }

      // Spaced repetition interval algorithm: 1d -> 3d -> 7d -> 14d -> 30d
      val newInterval = if (allCorrect) {
        when (topic.repetitionIntervalDays) {
          1 -> 3
          3 -> 7
          7 -> 14
          14 -> 30
          else -> 30
        }
      } else {
        1 // Reset to 1 day on mistake
      }

      val newMastery = when {
        !allCorrect -> "STRUGGLING"
        totalCorrect >= 3 -> "MASTERED"
        else -> "FAMILIAR"
      }

      val cal = Calendar.getInstance()
      cal.add(Calendar.DAY_OF_YEAR, newInterval)
      val nextRevDate = dateFormat.format(cal.time)

      updatedTopics.add(
        topic.copy(
          timesTested = totalTested,
          timesCorrect = totalCorrect,
          repetitionIntervalDays = newInterval,
          masteryLevel = newMastery,
          nextRevisionDate = nextRevDate,
          lastTestedDate = today
        )
      )

      val matchingConcept = conceptsByTopicTitle[topic.title]
      if (matchingConcept != null) {
        updatedConcepts.add(
          matchingConcept.copy(
            timesTested = matchingConcept.timesTested + results.size,
            timesCorrect = matchingConcept.timesCorrect + results.count { it },
            masteryLevel = newMastery,
            lastTestedDate = today,
            nextRevisionDate = nextRevDate
          )
        )
      }
    }

    if (updatedTopics.isNotEmpty()) dao.updateTopics(updatedTopics)
    if (updatedConcepts.isNotEmpty()) dao.updateExtractedConcepts(updatedConcepts)

    val attempt = QuizAttempt(
      userId = userId,
      title = title,
      dateAttempted = dateTimeFormat.format(Date()),
      totalQuestions = total,
      correctCount = correctCount,
      scorePercentage = scorePercentage,
      topicsCoveredCount = topicsCoveredCount,
      topicsSkippedCount = topicsSkippedCount,
      // Which questions were asked (synced with the attempt), so later quizzes can ask new ones.
      detailsJson = org.json.JSONArray().also { arr ->
        questions.forEach { q ->
          arr.put(org.json.JSONObject().put("k", LocalAiEngine.questionKey(q)).put("t", q.topicTitle).put("ok", evaluations[q.id]?.isCorrect == true))
        }
      }.toString()
    )
    val id = dao.insertQuizAttempt(attempt)
    if (userId.isNotBlank()) {
      syncToFirestore("users/$userId/quizAttempts/$id", mapOf(
        "id" to id.toString(),
        "userId" to userId,
        "scorePercentage" to scorePercentage,
        "totalQuestions" to total,
        "correctAnswers" to correctCount
      ))
    }
    return attempt.copy(id = id)
  }

  // --- Seed Initial University Data ---
  suspend fun seedSampleUniversityData(userId: String = "", force: Boolean = false) {
    val targetUserId = userId.ifBlank { "guest_user" }
    val seededKey = "has_seeded_sample_data_$targetUserId"
    val deletedKey = "sample_data_deleted_$targetUserId"

    if (!force) {
      if (prefs?.getBoolean(deletedKey, false) == true) {
        // User explicitly deleted sample data. NEVER re-seed automatically!
        return
      }
      if (prefs?.getBoolean(seededKey, false) == true) {
        // Already seeded for this user. Do NOT auto-re-seed.
        return
      }
      val currentLocal = dao.getSubjectsForUser(targetUserId).first()
      if (currentLocal.isNotEmpty()) {
        prefs?.edit { putBoolean(seededKey, true) }
        return
      }
    }

    // Mark as seeded
    prefs?.edit {
      putBoolean(seededKey, true)
      putBoolean(deletedKey, false)
    }

    val isMed = targetUserId.contains("med", ignoreCase = true)
    val isEng = targetUserId.contains("eng", ignoreCase = true)

    val csSub = when {
      isMed -> Subject(userId = targetUserId, name = "Human Physiology & Anatomy", code = "MED101", colorHex = "#D86343")
      isEng -> Subject(userId = targetUserId, name = "Thermodynamics & Fluids", code = "ME201", colorHex = "#D86343")
      else -> Subject(userId = targetUserId, name = "Data Structures & Algorithms", code = "CS201", colorHex = "#D86343")
    }
    val mathSub = when {
      isMed -> Subject(userId = targetUserId, name = "Biochemistry & Genetics", code = "BIO220", colorHex = "#F69176")
      isEng -> Subject(userId = targetUserId, name = "Materials Science & Statics", code = "ME210", colorHex = "#F69176")
      else -> Subject(userId = targetUserId, name = "Linear Algebra & Calculus", code = "MATH220", colorHex = "#F69176")
    }
    val physSub = when {
      isMed -> Subject(userId = targetUserId, name = "Medical Pharmacology", code = "PHARM310", colorHex = "#EBCBB0")
      isEng -> Subject(userId = targetUserId, name = "Robotics & Control Systems", code = "ME340", colorHex = "#EBCBB0")
      else -> Subject(userId = targetUserId, name = "Classical & Quantum Physics", code = "PHYS140", colorHex = "#EBCBB0")
    }
    val engSub = when {
      isMed -> Subject(userId = targetUserId, name = "Clinical Evidence & Biostats", code = "MED240", colorHex = "#E9F4EE")
      isEng -> Subject(userId = targetUserId, name = "Computer-Aided Design (CAD)", code = "ME115", colorHex = "#E9F4EE")
      else -> Subject(userId = targetUserId, name = "Software Engineering Principles", code = "CS310", colorHex = "#E9F4EE")
    }

    val csId = dao.insertSubject(csSub)
    val mathId = dao.insertSubject(mathSub)
    val physId = dao.insertSubject(physSub)
    val engId = dao.insertSubject(engSub)

    val today = getTodayDateString()

    // Sessions
    val sessions = listOf(
      TimetableSession(
        userId = targetUserId,
        subjectId = csId,
        subjectName = csSub.name,
        topic = if (isMed) "Cardiovascular & Respiratory Mechanisms" else if (isEng) "First Law of Thermodynamics & Heat Cycles" else "Binary Search Trees & AVL Rotations",
        date = today,
        startTime = "09:00",
        endTime = "10:30",
        location = if (isMed) "Medical School Lecture Hall A" else if (isEng) "Engineering Lab 3" else "Hall C, Turing Building",
        notes = "Bring lecture notes and review slides.",
        recurringDays = "Mon,Wed,Fri",
        reminderMinutes = 0,
        status = "SCHEDULED"
      ),
      TimetableSession(
        userId = targetUserId,
        subjectId = mathId,
        subjectName = mathSub.name,
        topic = if (isMed) "Enzyme Kinetics & Cellular Respiration" else if (isEng) "Stress-Strain Tensors & Hooke's Law" else "Eigenvalues & Eigenvector Transformations",
        date = today,
        startTime = "11:00",
        endTime = "12:30",
        location = "Lecture Theatre 2",
        notes = "Weekly assignment problem sets.",
        recurringDays = "Tue,Thu",
        reminderMinutes = 0,
        status = "SCHEDULED"
      ),
      TimetableSession(
        userId = targetUserId,
        subjectId = physId,
        subjectName = physSub.name,
        topic = if (isMed) "Receptor Agonists & Pharmacokinetics" else if (isEng) "PID Control Loops & Transfer Functions" else "Wave-Particle Duality & Schrödinger Eq",
        date = today,
        startTime = "14:00",
        endTime = "15:30",
        location = "Specialized Research Lab",
        notes = "Laboratory experiment and group collaboration.",
        recurringDays = "Wed",
        reminderMinutes = 0,
        status = "SCHEDULED"
      )
    )
    dao.insertSessions(sessions)

    // Default Pre-built Schedule Formats
    val standardDayJson = org.json.JSONArray().apply {
      put(org.json.JSONObject().apply {
        put("subjectId", csId)
        put("subjectName", csSub.name)
        put("topic", "Core Computer Science Lecture & Lab")
        put("startTime", "09:00")
        put("endTime", "10:30")
        put("location", "Hall C, Turing Building")
        put("notes", "Morning lecture & live coding lab")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", mathId)
        put("subjectName", mathSub.name)
        put("topic", "Theoretical Proofs & Practice Exercises")
        put("startTime", "11:00")
        put("endTime", "12:30")
        put("location", "Lecture Theatre 2")
        put("notes", "Matrix diagonalization & homework review")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", physId)
        put("subjectName", physSub.name)
        put("topic", "Laboratory Experiment & Group Problem Set")
        put("startTime", "14:00")
        put("endTime", "15:30")
        put("location", "Physics Lab 4")
        put("notes", "Hands-on measurement and lab report prep")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", csId)
        put("subjectName", "Study Sprint")
        put("topic", "Active Recall & Evening AI Revision")
        put("startTime", "16:30")
        put("endTime", "18:00")
        put("location", "Library Quiet Area")
        put("notes", "Practice questions with AI tutor")
        put("isAlarmEnabled", true)
      })
    }.toString()

    val deepWorkJson = org.json.JSONArray().apply {
      put(org.json.JSONObject().apply {
        put("subjectId", csId)
        put("subjectName", "Exam Focus")
        put("topic", "Deep Work Sprint 1: Past Papers & Quizzes")
        put("startTime", "09:30")
        put("endTime", "11:30")
        put("location", "Home Study Desk")
        put("notes", "Zero distraction exam conditions")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", mathId)
        put("subjectName", "Problem Solving")
        put("topic", "Deep Work Sprint 2: Hard Problem Sets")
        put("startTime", "13:00")
        put("endTime", "15:00")
        put("location", "University Library Floor 3")
        put("notes", "Step-by-step proofs and calculations")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", engId)
        put("subjectName", "Review & Consolidation")
        put("topic", "Deep Work Sprint 3: AI Tutor Doubt Clearing")
        put("startTime", "16:00")
        put("endTime", "17:30")
        put("location", "Quiet Study Pod")
        put("notes", "Review weak areas with AI tutor")
        put("isAlarmEnabled", true)
      })
    }.toString()

    val lightReviewJson = org.json.JSONArray().apply {
      put(org.json.JSONObject().apply {
        put("subjectId", csId)
        put("subjectName", "Light Study")
        put("topic", "Morning Reading & Concept Mapping")
        put("startTime", "10:00")
        put("endTime", "11:30")
        put("location", "Campus Café")
        put("notes", "High-level summary review")
        put("isAlarmEnabled", true)
      })
      put(org.json.JSONObject().apply {
        put("subjectId", mathId)
        put("subjectName", "Light Study")
        put("topic", "Afternoon Problem Solving Warmup")
        put("startTime", "15:00")
        put("endTime", "16:30")
        put("location", "Student Lounge")
        put("notes", "Quick drill questions")
        put("isAlarmEnabled", true)
      })
    }.toString()

    dao.insertScheduleFormat(
      com.example.data.model.ScheduleFormat(
        userId = targetUserId,
        name = "Standard Academic Day",
        description = "Balanced 4-session day: Morning Lectures, Afternoon Lab, Evening Review",
        formatSessionsJson = standardDayJson
      )
    )
    dao.insertScheduleFormat(
      com.example.data.model.ScheduleFormat(
        userId = targetUserId,
        name = "Exam Prep Deep Work",
        description = "3 intensive 2-hour revision intervals with active recall & alarms",
        formatSessionsJson = deepWorkJson
      )
    )
    dao.insertScheduleFormat(
      com.example.data.model.ScheduleFormat(
        userId = targetUserId,
        name = "Weekend Light Revision",
        description = "2 relaxed study blocks for consolidating concepts and notes",
        formatSessionsJson = lightReviewJson
      )
    )

    // Topics
    val topics = listOf(
      StudyTopic(
        userId = targetUserId,
        subjectId = csId,
        subjectName = csSub.name,
        title = if (isMed) "Cardiovascular Pressure & Heart Dynamics" else if (isEng) "Carnot Cycle & Entropy Variations" else "AVL Tree Rotations & Self-Balancing",
        dateStudied = today,
        descriptionNotes = if (isMed) "Systemic vascular resistance, Frank-Starling law, and arterial blood pressure regulation." else if (isEng) "Reversible thermodynamic processes, isentropic expansions, and maximum theoretical engine efficiency." else "Self-balancing binary search trees maintain O(log n) height using Left-Left, Right-Right, Left-Right, and Right-Left rotations when balance factor exceeds +/-1.",
        sourceType = "MANUAL",
        masteryLevel = "FAMILIAR",
        repetitionIntervalDays = 3,
        nextRevisionDate = today,
        timesTested = 2,
        timesCorrect = 2,
        lastTestedDate = today
      ),
      StudyTopic(
        userId = targetUserId,
        subjectId = mathId,
        subjectName = mathSub.name,
        title = if (isMed) "Glycolysis & Citric Acid Cycle Pathways" else if (isEng) "Mohr's Circle & Principal Stress Analysis" else "Eigenvalues and Characteristic Equations",
        dateStudied = today,
        descriptionNotes = if (isMed) "Glucose oxidation, pyruvate conversion, electron transport chain ATP yield." else if (isEng) "2D state of stress transformations, shear stress maxima, and failure criteria." else "Roots of det(A - lambda*I) = 0 give the eigenvalues. Geometric multiplicity versus algebraic multiplicity determines matrix diagonalizability.",
        sourceType = "PASTED",
        masteryLevel = "UNTESTED",
        repetitionIntervalDays = 1,
        nextRevisionDate = today,
        timesTested = 0,
        timesCorrect = 0,
        lastTestedDate = null
      ),
      StudyTopic(
        userId = targetUserId,
        subjectId = physId,
        subjectName = physSub.name,
        title = if (isMed) "Pharmacodynamics & Dose-Response Curves" else if (isEng) "Second-Order System Damping & Frequency Response" else "Conservation of Angular Momentum",
        dateStudied = today,
        descriptionNotes = if (isMed) "EC50, efficacy vs potency, competitive vs noncompetitive antagonists." else if (isEng) "Underdamped vs critically damped systems, natural frequency, Bode gain and phase margin." else "When net external torque on a system is zero, total angular momentum L = I*omega remains constant throughout motion.",
        sourceType = "MANUAL",
        masteryLevel = "MASTERED",
        repetitionIntervalDays = 14,
        nextRevisionDate = today,
        timesTested = 4,
        timesCorrect = 4,
        lastTestedDate = today
      ),
      StudyTopic(
        userId = targetUserId,
        subjectId = engId,
        subjectName = engSub.name,
        title = if (isMed) "Clinical Trial Protocols & Ethics" else if (isEng) "Finite Element Method & Solid Mechanics" else "SOLID Architecture Principles",
        dateStudied = today,
        descriptionNotes = if (isMed) "Double-blind randomized controlled trials, placebo controls, informed consent." else if (isEng) "Mesh discretization, stiffness matrix formulation, boundary condition solving." else "Single Responsibility, Open/Closed, Liskov Substitution, Interface Segregation, and Dependency Inversion. Foundation of clean decoupled architecture.",
        sourceType = "MANUAL",
        masteryLevel = "FAMILIAR",
        repetitionIntervalDays = 7,
        nextRevisionDate = today,
        timesTested = 2,
        timesCorrect = 2,
        lastTestedDate = today
      )
    )
    dao.insertTopics(topics)

    // Initial questions for instant weekend quiz
    val allInsertedTopics = dao.getTopicsForUser(targetUserId).first()
    val questions = mutableListOf<QuizQuestion>()
    for (t in allInsertedTopics) {
      if (t.title.contains("AVL")) {
        questions.add(
          QuizQuestion(
            topicId = t.id,
            subjectName = t.subjectName,
            topicTitle = t.title,
            questionType = "MULTIPLE_CHOICE",
            difficulty = "MEDIUM",
            questionText = "What is the worst-case search time complexity in an AVL Tree with N elements?",
            optionsJson = "O(log N),O(N),O(N log N),O(1)",
            correctAnswer = "O(log N)",
            explanation = "Because AVL trees enforce a strict balance factor difference <= 1, tree height is guaranteed O(log N)."
          )
        )
        questions.add(
          QuizQuestion(
            topicId = t.id,
            subjectName = t.subjectName,
            topicTitle = t.title,
            questionType = "TRUE_FALSE",
            difficulty = "EASY",
            questionText = "True or False: An AVL tree rotation takes O(1) constant time to rebalance a node.",
            optionsJson = "True,False",
            correctAnswer = "True",
            explanation = "Rotations simply rearrange child and parent pointers, taking strictly O(1) operations."
          )
        )
      } else if (t.title.contains("Dijkstra")) {
        questions.add(
          QuizQuestion(
            topicId = t.id,
            subjectName = t.subjectName,
            topicTitle = t.title,
            questionType = "MULTIPLE_CHOICE",
            difficulty = "HARD",
            questionText = "Why does standard Dijkstra's algorithm fail on graphs with negative edge weights?",
            optionsJson = "It assumes once a node is visited its distance is finalized,Min-heap doesn't support negative values,Negative weights cause cycles,Graph vertices become disconnected",
            correctAnswer = "It assumes once a node is visited its distance is finalized",
            explanation = "Dijkstra greedily marks vertices finalized; a negative weight later could invalidate already finalized shortest paths."
          )
        )
        questions.add(
          QuizQuestion(
            topicId = t.id,
            subjectName = t.subjectName,
            topicTitle = t.title,
            questionType = "CODING",
            difficulty = "HARD",
            questionText = "Implement the distance relaxation step in Dijkstra's algorithm.",
            optionsJson = "",
            correctAnswer = "dist[v] = dist[u] + weight",
            explanation = "If dist[u] + weight < dist[v], update dist[v] and push into priority queue.",
            codeStarter = "fun relax(u: Int, v: Int, weight: Int, dist: MutableMap<Int, Int>) {\n    // Write relaxation logic:\n    if (dist.getValue(u) + weight < dist.getOrDefault(v, Int.MAX_VALUE)) {\n        dist[v] = dist.getValue(u) + weight\n    }\n}"
          )
        )
      } else if (t.title.contains("Eigenvalues")) {
        questions.add(
          QuizQuestion(
            topicId = t.id,
            subjectName = t.subjectName,
            topicTitle = t.title,
            questionType = "SHORT_ANSWER",
            difficulty = "MEDIUM",
            questionText = "What equation is solved to determine the eigenvalues lambda of an n x n matrix A?",
            optionsJson = "",
            correctAnswer = "det(A - lambda*I) = 0",
            explanation = "The characteristic polynomial det(A - lambda*I) = 0 yields the eigenvalues."
          )
        )
      }
    }
    if (questions.isNotEmpty()) {
      dao.insertQuestions(questions)
    }

    // Tasks & Exams
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, 4)
    val examDate = dateFormat.format(cal.time)
    cal.add(Calendar.DAY_OF_YEAR, 3)
    val assignDate = dateFormat.format(cal.time)

    val tasks = listOf(
      StudyTask(
        userId = targetUserId,
        subjectName = csSub.name,
        title = if (isMed) "Clinical Anatomy Midterm Examination" else if (isEng) "Thermodynamic Heat Cycles Exam" else "Midterm Examination (Sorting & Trees)",
        dueDate = examDate,
        type = "EXAM",
        priority = "HIGH"
      ),
      StudyTask(
        userId = targetUserId,
        subjectName = mathSub.name,
        title = if (isMed) "Problem Set 4: Cellular Respiration Pathway" else if (isEng) "Problem Set 4: Stress-Strain Tensor" else "Problem Set 4: Vector Spaces & Inner Products",
        dueDate = assignDate,
        type = "ASSIGNMENT",
        priority = "MEDIUM"
      ),
      StudyTask(
        userId = targetUserId,
        subjectName = engSub.name,
        title = if (isMed) "Clinical Case Study & Diagnostic Report" else if (isEng) "CAD Model & Assembly Drawing Submission" else "System Design & UML Class Diagram Submission",
        dueDate = assignDate,
        type = "ASSIGNMENT",
        priority = "LOW"
      )
    )
    dao.insertTasks(tasks)

    // Seed Sample AI Tutor History across subjects
    val now = System.currentTimeMillis()
    val hour = 3600_000L

    // 1. First Tutor Session
    val session1Id = dao.insertTutorSession(
      TutorSession(
        userId = targetUserId,
        subjectId = csId,
        subjectName = csSub.name,
        title = if (isMed) "Cardiovascular Pressure & Dynamics Review" else if (isEng) "First Law of Thermodynamics & Heat Cycles" else "AVL Tree Left-Right (LR) Rotation Implementation",
        previewSnippet = if (isMed) "Systemic vascular resistance and arterial regulation." else if (isEng) "State transformations and entropy equations." else "An LR rotation is performed when a node is inserted into the right subtree of the left child.",
        modelUsed = "gemini-2.5-flash",
        searchGroundingUsed = false,
        messageCount = 2,
        createdAt = now - (3 * hour),
        lastUpdatedAt = now - (3 * hour)
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session1Id,
        role = "user",
        text = "Can you explain how AVL tree double rotations (Left-Right) work and show clean Kotlin code for it?",
        timestamp = now - (3 * hour),
        modelName = "gemini-2.5-flash"
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session1Id,
        role = "model",
        text = """
# AVL Tree Double Rotations (LR Rotation)

An **LR Rotation** is required when a node is inserted into the *right subtree* of the *left child*, causing the balance factor of the ancestor to exceed `+1` (left-heavy) while the left child's balance factor is `-1`.

## Step-by-Step Mechanism
1. **First Rotation**: Perform a **Left Rotation** on the left child `node.left`.
2. **Second Rotation**: Perform a **Right Rotation** on the unbalanced root node `node`.

## Kotlin Implementation
```kotlin
fun rotateLeftRight(node: AvlNode): AvlNode {
    // Step 1: Left rotate on left child
    node.left = rotateLeft(node.left!!)
    // Step 2: Right rotate on root
    return rotateRight(node)
}
```

> **Invariant Guaranteed**: After the double rotation, tree height balance is restored and all subtrees strictly maintain `|height(left) - height(right)| <= 1`.

### Asymptotic Complexity
* **Time Complexity**: `O(1)` constant pointer re-assignments.
* **Search & Insertion Overall**: `O(log N)` guaranteed worst-case boundary.
        """.trimIndent(),
        timestamp = now - (3 * hour) + 2000L,
        modelName = "gemini-2.5-flash"
      )
    )

    // 2. Second Tutor Session
    val session2Id = dao.insertTutorSession(
      TutorSession(
        userId = targetUserId,
        subjectId = mathId,
        subjectName = mathSub.name,
        title = if (isMed) "Cellular Genetics & Respiration Pathway" else if (isEng) "Materials Science & Statics Equations" else "Matrix Diagonalization & Eigenvalue Criterion",
        previewSnippet = if (isMed) "ATP production and biochemical enzymatic control." else if (isEng) "Mohr's circle and principal stresses." else "An n x n matrix A is diagonalizable if and only if it has n linearly independent eigenvectors.",
        modelUsed = "gemini-2.5-pro",
        searchGroundingUsed = false,
        messageCount = 2,
        createdAt = now - (6 * hour),
        lastUpdatedAt = now - (6 * hour)
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session2Id,
        role = "user",
        text = "Prove the necessary and sufficient condition for an n x n matrix A to be diagonalizable.",
        timestamp = now - (6 * hour),
        modelName = "gemini-2.5-pro"
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session2Id,
        role = "model",
        text = """
# Diagonalizability Criterion for Linear Operators

An n × n matrix A is **diagonalizable** if and only if there exists an invertible modal matrix P such that:
`P⁻¹ A P = D`
where D is a diagonal matrix containing the eigenvalues λ₁, ..., λₙ.

## Fundamental Theorem
> **Theorem**: An n × n matrix A is diagonalizable if and only if Rⁿ admits an eigenbasis consisting of n linearly independent eigenvectors.

### Proof Outline
1. **Sufficiency (<=)**:
   * Suppose v₁, ..., vₙ are linearly independent eigenvectors with A·vᵢ = λᵢ·vᵢ.
   * Define P = [v₁ | ... | vₙ]. Since vectors are independent, det(P) != 0 so P⁻¹ exists.
   * Then A P = [A·v₁ | ... | A·vₙ] = [λ₁·v₁ | ... | λₙ·vₙ] = P D.
   * Multiply both sides by P⁻¹ yields `P⁻¹ A P = D`.
2. **Necessity (=>)**:
   * If P⁻¹ A P = D, then A P = P D.
   * Equating the j-th columns shows A·pⱼ = dⱼⱼ·pⱼ.
   * Because P is invertible, its columns p₁, ..., pₙ are non-zero and linearly independent.

### Key Exam Check
* For every eigenvalue λ, ensure **Geometric Multiplicity** = dim(ker(A - λ·I)) matches its **Algebraic Multiplicity**!
        """.trimIndent(),
        timestamp = now - (6 * hour) + 3000L,
        modelName = "gemini-2.5-pro"
      )
    )

    // 3. Third Tutor Session with Search Grounding
    val session3Id = dao.insertTutorSession(
      TutorSession(
        userId = targetUserId,
        subjectId = physId,
        subjectName = physSub.name,
        title = if (isMed) "Medical Pharmacology Drug Mechanisms" else if (isEng) "Robotics Transfer Functions & PID Loops" else "Wave-Particle Duality & Davisson-Germer Experiment",
        previewSnippet = if (isMed) "Receptor-ligand binding and pharmacodynamics." else if (isEng) "Proportional-Integral-Derivative error tuning." else "De Broglie proposed lambda = h / p. Verified experimentally by Davisson & Germer through electron diffraction through nickel crystal lattice.",
        modelUsed = "gemini-2.5-flash",
        searchGroundingUsed = true,
        messageCount = 2,
        createdAt = now - (12 * hour),
        lastUpdatedAt = now - (12 * hour)
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session3Id,
        role = "user",
        text = "What was the critical experimental verification of de Broglie matter waves?",
        timestamp = now - (12 * hour),
        modelName = "gemini-2.5-flash",
        searchGroundingUsed = true
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session3Id,
        role = "model",
        text = """
# Experimental Verification of De Broglie Hypothesis

In 1924, Louis de Broglie hypothesized that particles such as electrons possess wave-like characteristics with wavelength:
`λ = h / p = h / (m · v)`

## The Davisson-Germer Experiment (1927)
Clinton Davisson and Lester Germer fired slow-moving electrons at a crystalline **nickel target**:
* The scattered electrons exhibited **constructive and destructive interference patterns**.
* The peak scattering angle corresponded precisely to **Bragg's Law**:
`n · λ = 2d · sin(θ)`
* This proved beyond doubt that massive particles undergo wave diffraction.

> **Key Takeaway**: Matter waves are not electromagnetic; they are probability amplitude waves governed by the Schrödinger equation.
        """.trimIndent(),
        timestamp = now - (12 * hour) + 2500L,
        modelName = "gemini-2.5-flash",
        searchGroundingUsed = true,
        groundingSourcesJson = """[{"title":"Nobel Prize in Physics 1937 - Wave Properties of Electrons","url":"https://www.nobelprize.org"},{"title":"Davisson-Germer Experiment on HyperPhysics","url":"http://hyperphysics.phy-astr.gsu.edu"}]"""
      )
    )

    // 4. General Academic Session
    val session4Id = dao.insertTutorSession(
      TutorSession(
        userId = targetUserId,
        subjectId = null,
        subjectName = "General",
        title = "Active Recall & Spaced Repetition Scheduling",
        previewSnippet = "Combine the Leitner 5-stage box method with active retrieval practice to prevent the Ebbinghaus forgetting curve.",
        modelUsed = "gemini-2.5-flash",
        searchGroundingUsed = false,
        messageCount = 2,
        createdAt = now - (24 * hour),
        lastUpdatedAt = now - (24 * hour)
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session4Id,
        role = "user",
        text = "How should I structure my weekly revision for university exams using spaced repetition?",
        timestamp = now - (24 * hour),
        modelName = "gemini-2.5-flash"
      )
    )
    dao.insertTutorMessage(
      TutorMessageEntity(
        sessionId = session4Id,
        role = "model",
        text = """
# Optimal Spaced Repetition Framework for University Exams

To counter the exponential **Ebbinghaus Forgetting Curve**, structure your revision intervals as follows:

## 1. The 1-3-7-14-30 Day Protocol
* **Day 0**: Attend lecture, take notes, and log the topic in StudyPilot.
* **Day 1**: Initial recall test (10-minute quiz or concept reconstruction).
* **Day 3**: Second retrieval practice. Focus on edge cases.
* **Day 7**: Weekend Revision Quiz covering all topics logged this week.
* **Day 14**: Interleaved testing with related subjects.
* **Day 30**: Full past-exam simulation.

## 2. Active Recall vs Passive Rereading
> Rereading lecture slides provides the illusion of competence. **Self-testing without notes** triggers synaptic consolidation and produces 2.5x higher retention.
        """.trimIndent(),
        timestamp = now - (24 * hour) + 2000L,
        modelName = "gemini-2.5-flash"
      )
    )
  }

  private companion object {
    const val TAG = "StudyPilotRepository"
    val CLOUD_COLLECTIONS = listOf("subjects", "sessions", "tasks", "topics", "quizAttempts", "tutorSessions")
  }
}

/**
 * What [new] has that [old] didn't: the tail when the conversation simply grew, otherwise the
 * paragraphs that are new (a re-fetch can format the start slightly differently).
 */
fun newChatMaterial(old: String, new: String): String {
  val o = old.trim()
  val n = new.trim()
  if (n == o || n.isBlank()) return ""
  if (o.isNotBlank() && n.startsWith(o)) return n.substring(o.length).trim()
  fun norm(t: String) = t.lowercase().replace(Regex("""\s+"""), " ").trim()
  val known = o.split(Regex("""\n\s*\n""")).map(::norm).toHashSet()
  return n.split(Regex("""\n\s*\n""")).filter { it.isNotBlank() && norm(it) !in known }.joinToString("\n\n")

}

/** Today as "yyyy-MM-dd" in this device's time zone. */
internal fun todayIso(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
