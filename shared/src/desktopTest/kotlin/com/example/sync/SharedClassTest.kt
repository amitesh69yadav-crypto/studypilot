package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.local.AppDatabase
import com.example.data.model.TimetableSession
import com.example.data.repository.StudyPilotRepository
import com.example.ui.screens.buildCollegeEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One class listed under two subjects (TimeEdit lists a shared class for both courses). */
class SharedClassTest {
  private fun s(id: Long, subject: String, topic: String, source: String) = TimetableSession(
    id = id, userId = "u", subjectId = 0, subjectName = subject, topic = topic, date = "2030-12-09",
    startTime = "08:00", endTime = "12:00", location = "E.2.12", eventKind = "LECTURE", source = source
  )

  @Test
  fun twinsAreFoundAndTheStudentsChoiceSticks() = runBlocking<Unit> {
    val ics = s(0, "Navigation and Intelligent Vehicles", "Navigation and Intelligent Vehicles", "COLLEGE_ICS")
    val upload = s(0, "Vehicle Electronics - 006990", "Navigation and Intelligent Vehicles · Werkcollege", "COLLEGE_UPLOAD")
    val other = s(0, "Vehicle Electronics - 006990", "Kalman filtering", "COLLEGE_UPLOAD").copy(startTime = "13:00", endTime = "15:00")

    val entries = buildCollegeEntries(listOf(ics.copy(id = 1), upload.copy(id = 2), other.copy(id = 3)), emptyList(), "2030-12-01")
    assertEquals(listOf(2L), entries.single { it.session?.id == 1L }.twins.map { it.id })
    assertEquals(listOf(1L), entries.single { it.session?.id == 2L }.twins.map { it.id })
    assertTrue(entries.single { it.session?.id == 3L }.twins.isEmpty())

    val file = File.createTempFile("shared-class", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    try {
      val dao = db.studyPilotDao()
      val repo = StudyPilotRepository(dao, ai = StudyAi(null).also { it.source = AiSource.BUILT_IN })
      listOf(ics, upload, other).forEach { dao.insertSession(it) }
      val choice = mapOf(repo.classKey(upload) to "Vehicle Electronics - 006990")
      assertEquals(1, repo.applyClassChoices("u", choice))
      // An import brings the other copy back; the choice removes it again.
      dao.insertSession(ics)
      assertEquals(1, repo.applyClassChoices("u", choice))
      val left = dao.getSessionsListForUser("u")
      assertEquals(setOf("Navigation and Intelligent Vehicles · Werkcollege", "Kalman filtering"), left.map { it.topic }.toSet())
      // "Keep both" removes nothing.
      dao.insertSession(ics)
      assertEquals(0, repo.applyClassChoices("u", mapOf(repo.classKey(upload) to "BOTH")))
    } finally {
      db.close(); file.delete()
    }
  }
}
