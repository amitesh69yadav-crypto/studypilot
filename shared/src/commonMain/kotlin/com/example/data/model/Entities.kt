package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "subjects")
data class Subject(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val name: String,
  val code: String,
  val colorHex: String,
  val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "timetable_sessions")
data class TimetableSession(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val subjectId: Long,
  val subjectName: String,
  val topic: String,
  val date: String, // "YYYY-MM-DD"
  val startTime: String, // "HH:mm"
  val endTime: String, // "HH:mm"
  val location: String = "Campus Lecture Hall",
  val notes: String = "",
  val recurringDays: String = "", // e.g., "Mon,Wed,Fri" or empty
  val reminderMinutes: Int = 0,
  val status: String = "SCHEDULED", // SCHEDULED, COMPLETED, MISSED, RESCHEDULED
  val isAlarmEnabled: Boolean = true,
  val googleCalendarEventId: String? = null,
  val sessionCategory: String = "ACADEMIC", // ACADEMIC, FOOD, SLEEP, EXERCISE, PERSONAL
  val isRoutineOnly: Boolean = false,
  /** "PERSONAL" or "COLLEGE_ICS" / "COLLEGE_CANVAS" / "COLLEGE_MOODLE" / "COLLEGE_CLASSROOM". */
  @androidx.room.ColumnInfo(defaultValue = "PERSONAL") val source: String = "PERSONAL",
  /** "", "LECTURE", "EXAM", "ASSIGNMENT", "HOLIDAY", "EVENT". */
  @androidx.room.ColumnInfo(defaultValue = "") val eventKind: String = ""
) {
  val isCollegeEvent: Boolean get() = source.startsWith("COLLEGE_", ignoreCase = true)
}

@Entity(tableName = "study_topics")
data class StudyTopic(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val subjectId: Long,
  val subjectName: String,
  val title: String,
  val dateStudied: String, // "YYYY-MM-DD"
  val descriptionNotes: String,
  val sourceType: String = "MANUAL", // MANUAL, UPLOAD, PASTED
  val uploadedFileName: String? = null,
  val masteryLevel: String = "UNTESTED", // UNTESTED, STRUGGLING, FAMILIAR, MASTERED
  val repetitionIntervalDays: Int = 1,
  val nextRevisionDate: String = "", // "YYYY-MM-DD"
  val timesTested: Int = 0,
  val timesCorrect: Int = 0,
  val lastTestedDate: String? = null,
  val aiSummary: String? = null
)

@Entity(tableName = "quiz_questions")
data class QuizQuestion(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val topicId: Long,
  val subjectName: String,
  val topicTitle: String,
  val questionType: String, // MULTIPLE_CHOICE, TRUE_FALSE, SHORT_ANSWER, CODING
  val difficulty: String = "MEDIUM", // EASY, MEDIUM, HARD
  val questionText: String,
  val optionsJson: String = "", // Comma/pipe separated or JSON list
  val correctAnswer: String,
  val explanation: String,
  val codeStarter: String? = null,
  val sourceConversationId: Long? = null,
  val sourceConversationTitle: String? = null
)

@Entity(tableName = "quiz_attempts")
data class QuizAttempt(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val title: String,
  val dateAttempted: String, // "YYYY-MM-DD HH:mm"
  val totalQuestions: Int,
  val correctCount: Int,
  val scorePercentage: Int,
  val topicsCoveredCount: Int,
  val topicsSkippedCount: Int,
  val detailsJson: String = "" // Serialized answer breakdown
)

@Entity(tableName = "study_tasks")
data class StudyTask(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val subjectName: String,
  val title: String,
  val dueDate: String, // "YYYY-MM-DD"
  val type: String = "ASSIGNMENT", // ASSIGNMENT, EXAM, TASK
  val isCompleted: Boolean = false,
  val priority: String = "MEDIUM" // HIGH, MEDIUM, LOW
)

data class QuizConfig(
  val quizDays: String = "Saturday & Sunday",
  val quizTime: String = "10:00 AM",
  val questionCount: Int = 10,
  val difficulty: String = "MIXED", // EASY, MEDIUM, HARD, MIXED
  // Multiple choice by default; the quiz settings can add the other types.
  val questionTypes: Set<String> = setOf("MULTIPLE_CHOICE"),
  val prioritizeWeakTopics: Boolean = true,
  val questionSource: String = "ALL", // ALL, MANUAL, IMPORTED_CHAT, TUTOR_CHAT, UPLOAD
  /** Only this subject's topics; null for all subjects, 0 for topics without a subject. */
  val subjectId: Long? = null
)

@Entity(tableName = "imported_chats")
data class ImportedChat(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val title: String,
  val subjectId: Long? = null,
  val subjectName: String = "General",
  val sourceUrl: String = "",
  val rawConversation: String,
  val tags: String = "", // comma-separated tags
  val aiPlatform: String = "ChatGPT", // ChatGPT, Gemini, Claude, DeepSeek, Other
  val importedAt: Long = System.currentTimeMillis(),
  val lastProcessedAt: Long? = null,
  val status: String = "PROCESSED", // PENDING, PROCESSING, PROCESSED, ERROR
  val extractedConceptsCount: Int = 0,
  val chunkCount: Int = 1,
  val wordCount: Int = 0,
  val messageCount: Int = 0,
  val notes: String = ""
)

@Entity(tableName = "extracted_concepts")
data class ExtractedConcept(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val sourceChatId: Long,
  val sourceChatTitle: String,
  val subjectId: Long? = null,
  val subjectName: String = "General",
  val topic: String, // Main topic e.g. "Binary Search Trees"
  val subtopic: String = "", // Subtopic e.g. "AVL Balancing"
  val conceptName: String, // Concept e.g. "LR Rotation"
  val definition: String, // Core academic definition
  val technicalDetails: String = "", // Methodology, technical mechanism
  val formulaOrCode: String = "", // Formulas, algorithms, or code example
  val problemsSolved: String = "", // Questions asked and problems solved
  val keyFacts: String = "", // Facts and relationships
  val misconceptionsAndCorrections: String = "", // Common student traps & corrections
  val importanceScore: Int = 3, // 1 (Introductory) to 5 (Advanced Exam Core)
  val masteryLevel: String = "UNTESTED", // UNTESTED, STRUGGLING, FAMILIAR, MASTERED
  val timesTested: Int = 0,
  val timesCorrect: Int = 0,
  val lastTestedDate: String? = null,
  val nextRevisionDate: String = "",
  val extractedAt: Long = System.currentTimeMillis(),
  val relatedConceptsJson: String = "[]", // List of related concept names serialized
  val tags: String = ""
)

@Entity(tableName = "tutor_sessions")
data class TutorSession(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val subjectId: Long? = null,
  val subjectName: String = "General",
  val title: String,
  val previewSnippet: String,
  val modelUsed: String = "gemini-3.5-flash",
  val searchGroundingUsed: Boolean = false,
  val messageCount: Int = 0,
  val createdAt: Long = System.currentTimeMillis(),
  val lastUpdatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "tutor_messages")
data class TutorMessageEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sessionId: Long,
  val role: String, // "user" or "model"
  val text: String,
  val timestamp: Long = System.currentTimeMillis(),
  val modelName: String = "gemini-2.5-flash",
  val searchGroundingUsed: Boolean = false,
  val groundingSourcesJson: String = "",
  val searchQueriesJson: String = "",
  val isError: Boolean = false
)

@Entity(tableName = "schedule_formats")
data class ScheduleFormat(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val name: String,
  val description: String = "",
  val formatSessionsJson: String = "[]", // List of SessionTemplate items serialized to JSON
  val createdAt: Long = System.currentTimeMillis()
)

data class UserProfile(
  val id: String = "guest_user",
  val name: String = "Guest",
  val email: String = "",
  val role: String = "Guest Mode",
  val university: String = "Local Session",
  val studentId: String = "GUEST",
  val avatarInitials: String = "G",
  val isLoggedIn: Boolean = false,
  val authProvider: String = "Guest Mode",
  val rememberMe: Boolean = false,
  val lastLoginTime: Long = System.currentTimeMillis()
)

/**
 * A note the user wrote, filed as subject > chapter > topic and synced between devices.
 * [title] is the chapter, [heading] the topic within it, [body] plain text.
 */
@Entity(tableName = "notes")
data class StudyNote(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val title: String,
  val body: String,
  @androidx.room.ColumnInfo(defaultValue = "") val heading: String = "",
  val subjectName: String = "General",
  val pinned: Boolean = false,
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis()
)

/**
 * A course file (lecture PDF, slides, document) read from a learning system. Only its text is kept,
 * page by page, for the tutor's "College notes" answers; the file itself stays on the course site.
 */
@Entity(tableName = "course_documents")
data class CourseDocument(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: String = "",
  val subjectId: Long = 0,
  val subjectName: String,
  /** File name, e.g. "Lecture 5 - Routing.pdf". */
  val title: String,
  /** "canvas", "moodle" */
  val source: String,
  /** The file's id on the course site, so a changed file is read again and an unchanged one isn't. */
  val externalId: String,
  /** Where the student can open the original. */
  val url: String,
  /** "pdf", "pptx", "docx" */
  val fileType: String,
  /** The course site's last-modified stamp for the file. */
  val remoteUpdatedAt: String,
  val pageCount: Int,
  /** Page (or slide) texts separated by form feeds, so answers can cite "p. 12". */
  val text: String,
  val fetchedAt: Long = System.currentTimeMillis(),
  /** Where the original file is kept on the PC; blank on the phone and before it's downloaded. */
  @androidx.room.ColumnInfo(defaultValue = "") val localPath: String = "",
  @androidx.room.ColumnInfo(defaultValue = "0") val sizeBytes: Long = 0,
  /** The student chose this file for quizzes and the tutor's College notes. */
  @androidx.room.ColumnInfo(defaultValue = "0") val useForStudy: Boolean = false,
  /**
   * Making a quiz from this file: "" (not asked), "queued", "reading", "topics", "questions",
   * "ready", "skipped_unimportant", or "failed: why". Synced, so the phone shows the PC's progress.
   */
  @androidx.room.ColumnInfo(defaultValue = "") val quizStatus: String = "",
  /** 0-100 while a quiz is being made. */
  @androidx.room.ColumnInfo(defaultValue = "0") val quizProgress: Int = 0,
  /** "IMPORTANT" (study material, eligible for scanning) or "UNIMPORTANT" (news/non-study clutter, skipped). */
  @androidx.room.ColumnInfo(defaultValue = "IMPORTANT") val relevance: String = "IMPORTANT",
  /** Short note explaining why the classifier placed this file under Important or Unimportant. */
  @androidx.room.ColumnInfo(defaultValue = "") val filterReason: String = ""
) {
  val pages: List<String> get() = text.split('\u000C')
  val isImportant: Boolean get() = !relevance.equals("UNIMPORTANT", ignoreCase = true)
}
