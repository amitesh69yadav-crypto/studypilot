package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.local.AppDatabase
import com.example.data.model.CourseDocument
import com.example.data.repository.StudyPilotRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Delete all" in one subject's Unimportant tab removes only the files listed there. */
class UnimportantDeleteTest {
  @Test
  fun onlyTheListedUnimportantFilesAreDeleted() = runBlocking<Unit> {
    val file = File.createTempFile("unimportant", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    try {
      val dao = db.studyPilotDao()
      val repo = StudyPilotRepository(dao, ai = StudyAi(null).also { it.source = AiSource.BUILT_IN })
      fun doc(subject: String, title: String, relevance: String) = CourseDocument(
        userId = "u", subjectId = 0, subjectName = subject, title = title, source = "upload", externalId = "upload:$title",
        url = "", fileType = "pdf", remoteUpdatedAt = "", pageCount = 1, text = "", relevance = relevance
      )
      val networksNews = dao.upsertCourseDocument(doc("Networks", "Newsletter.pdf", "UNIMPORTANT"))
      val algoNews = dao.upsertCourseDocument(doc("Algorithms", "Welcome.pdf", "UNIMPORTANT"))
      val lecture = dao.upsertCourseDocument(doc("Networks", "Lecture 1.pdf", "IMPORTANT"))

      // Pressed in Networks: only its unimportant file goes (an important id passed by mistake is kept too).
      assertEquals(1, repo.deleteUnimportantDocuments("u", setOf(networksNews, lecture)))
      val left = dao.getCourseDocumentHeaders("u").map { it.id }.toSet()
      assertEquals(setOf(algoNews, lecture), left)
    } finally {
      db.close(); file.delete()
    }
  }
}
