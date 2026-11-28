package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.ai.llm.CloudProvider
import com.example.data.local.AppDatabase
import com.example.data.model.QuizConfig
import com.example.data.model.StudyTopic
import com.example.data.repository.StudyPilotRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Each subject keeps 10 AI-written questions ready, so a quiz starts without waiting. */
class QuestionReserveTest {

  private val WORDS = listOf("pointer", "array", "recursion", "invariant", "amortised", "rotation", "balance", "pivot", "partition", "hashing",
    "collision", "probing", "traversal", "frontier", "relaxation", "heapify", "sentinel", "overflow", "capacity", "iterator", "comparator",
    "stability", "locality", "cache", "bucket", "degree", "cycle", "spanning", "matching", "flow", "latency", "throughput", "lock", "deadlock")

  private fun topic(subjectId: Long, subject: String, title: String) = StudyTopic(
    userId = "u", subjectId = subjectId, subjectName = subject, title = title, dateStudied = "",
    descriptionNotes = "$title is a data structure. It stores elements and supports insertion, deletion and lookup in different times."
  )

  @Test
  fun everySubjectGetsTenReadyQuestionsAndNoBuiltInOnes() = runBlocking<Unit> {
    val n = AtomicInteger()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      executor = java.util.concurrent.Executors.newFixedThreadPool(6)
      createContext("/v1/chat/completions") { ex ->
        val prompt = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages").let { it.getJSONObject(it.length() - 1).getString("content") }
        val count = Regex("Write exactly (\\d+)").find(prompt)?.groupValues?.get(1)?.toInt() ?: 3
        val questions = JSONArray()
        repeat(count) {
          val i = n.incrementAndGet()
          val words = WORDS.shuffled(java.util.Random(i.toLong())).take(5).joinToString(" ")
          questions.put(JSONObject().put("questionText", "Model question: which $words?").put("questionType", "MULTIPLE_CHOICE")
            .put("optionsJson", JSONArray().put("Answer $i").put("Wrong a$i").put("Wrong b$i").put("Wrong c$i")).put("correctAnswer", "Answer $i").put("explanation", "Because."))
        }
        val reply = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", JSONObject().put("questions", questions).toString())))).toString().toByteArray()
        ex.sendResponseHeaders(200, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
      }
      start()
    }
    val file = File.createTempFile("reserve", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    try {
      val ai = StudyAi(null).also {
        it.source = AiSource.CLOUD
        it.cloud.provider = CloudProvider.CUSTOM
        it.cloud.customBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
        it.cloud.apiKey = "k"
        it.cloud.model = "m"
      }
      val repo = StudyPilotRepository(db.studyPilotDao(), ai = ai)
      val ids = listOf(topic(1, "Algorithms", "Stacks"), topic(1, "Algorithms", "Queues"), topic(1, "Algorithms", "Heaps"), topic(2, "Networks", "Routing"))
        .map { repo.addTopic(it) }
      val config = QuizConfig(questionCount = 10)

      repo.topUpQuestionReserve("u", config)
      val dao = db.studyPilotDao()
      fun countFor(topicIds: List<Long>) = runBlocking { dao.getQuestionsForTopicIds(topicIds) }
      val algo = countFor(ids.take(3))
      val net = countFor(ids.drop(3))
      assertTrue(algo.size >= 10 && net.size >= 10, "algorithms ${algo.size}, networks ${net.size}")
      assertTrue((algo + net).all { it.questionText.startsWith("Model question") }, "only the model's questions")
      // Spread over the subject's topics, not all on one.
      assertTrue(ids.take(3).all { id -> algo.count { it.topicId == id } >= 2 }, algo.groupingBy { it.topicId }.eachCount().toString())

      // Already full: nothing more is written.
      assertEquals(0, repo.topUpQuestionReserve("u", config))

      // A quiz on the subject takes ready questions without asking the model again.
      val before = n.get()
      val quiz = repo.assembleWeekendQuiz(config, filterSubjectId = 1, userId = "u")
      assertEquals(10, quiz.questions.size)
      assertEquals(before, n.get(), "the quiz came from the reserve")

      // A document added to that subject gets ten of its own, though the subject already has plenty.
      val docTopics = listOf("Telegraph", "Telephone").map {
        repo.addTopic(topic(1, "Algorithms", it).copy(sourceType = "COURSE_FILE", uploadedFileName = "upload:lecture-1"))
      }
      repo.topUpQuestionReserve("u", config, onlySubjectIds = setOf(1))
      assertTrue(countFor(docTopics).size >= 10, "document: ${countFor(docTopics).size}")

      // Without a model nothing is written (built-in questions are made on the spot instead).
      val noModel = StudyPilotRepository(dao, ai = StudyAi(null).also { it.source = AiSource.BUILT_IN })
      noModel.addTopic(topic(3, "Databases", "Indexes"))
      assertEquals(0, noModel.topUpQuestionReserve("u", config, onlySubjectIds = setOf(3)))
    } finally {
      server.stop(0); db.close(); file.delete()
    }
  }
}
