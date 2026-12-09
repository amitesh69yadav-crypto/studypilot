package com.example.sync

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.example.data.ai.AiJob
import com.example.data.ai.AiSource
import com.example.data.ai.StudyAi
import com.example.data.ai.llm.CloudProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.StudyPilotRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Several API keys: each job uses the key best at it, and PDFs go whole to a key that reads them. */
class KeyRoutingTest {

  private fun aiWith(selected: CloudProvider, vararg others: CloudProvider) = StudyAi(null).also { ai ->
    ai.cloud.provider = selected
    ai.cloud.apiKey = "k-$selected"
    ai.setOtherKeys(others.map { StudyAi.CloudKey(it, "k-$it") })
  }

  @Test
  fun eachJobUsesTheKeyBestAtIt() {
    val ai = aiWith(CloudProvider.MISTRAL, CloudProvider.GEMINI, CloudProvider.GROQ, CloudProvider.ANTHROPIC)
    fun order(job: AiJob) = ai.cloudsFor(job).map { it.provider }
    // Quizzes: the fastest first. Reading: the ones that read PDFs. Chat: the key picked in Settings.
    assertEquals(listOf(CloudProvider.GROQ, CloudProvider.GEMINI, CloudProvider.MISTRAL, CloudProvider.ANTHROPIC), order(AiJob.QUIZ))
    assertEquals(listOf(CloudProvider.GEMINI, CloudProvider.ANTHROPIC, CloudProvider.GROQ, CloudProvider.MISTRAL), order(AiJob.READ))
    assertEquals(CloudProvider.MISTRAL, order(AiJob.CHAT).first())
    assertEquals(
      mapOf(CloudProvider.MISTRAL to listOf(AiJob.CHAT), CloudProvider.GROQ to listOf(AiJob.QUIZ), CloudProvider.GEMINI to listOf(AiJob.READ)),
      ai.jobsByKey()
    )
    // A key the student picks for a job goes first; the others stay as backups.
    ai.jobProvider = mapOf(AiJob.QUIZ to CloudProvider.ANTHROPIC)
    assertEquals(listOf(CloudProvider.ANTHROPIC, CloudProvider.GROQ, CloudProvider.GEMINI, CloudProvider.MISTRAL), order(AiJob.QUIZ))
    // Removing a key drops it.
    ai.setOtherKeys(listOf(StudyAi.CloudKey(CloudProvider.GROQ, "k")))
    assertEquals(listOf(CloudProvider.GROQ, CloudProvider.MISTRAL), order(AiJob.QUIZ))
    assertTrue(!ai.canReadPdf(1000), "no key reads PDFs any more")
  }

  @Test
  fun aPdfIsReadWholeByGeminiIntoTopics() = runBlocking<Unit> {
    val seen = mutableListOf<JSONObject>()
    val topics = JSONObject().put("topics", JSONArray()
      .put(JSONObject().put("title", "Binary Search Trees").put("summary", "A binary search tree keeps smaller keys left and larger keys right, so search takes O(h) steps.")
        .put("keyPoints", JSONArray().put("In-order traversal visits keys in sorted order")).put("pages", JSONArray().put(2).put(3)))
      .put(JSONObject().put("title", "Course schedule").put("summary", "The exam is in January and the project deadline is 20 December.").put("pages", JSONArray().put(1))))
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1beta/models/") { ex ->
        synchronized(seen) { seen += JSONObject(ex.requestBody.readBytes().decodeToString()).put("_path", ex.requestURI.path).put("_key", ex.requestHeaders.getFirst("x-goog-api-key")) }
        val reply = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray()
          .put(JSONObject().put("text", "thinking…").put("thought", true))
          .put(JSONObject().put("text", "```json\n$topics\n```")))))).toString().toByteArray()
        ex.sendResponseHeaders(200, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
      }
      start()
    }
    val file = File.createTempFile("routing", ".db").also { it.delete() }
    val db = AppDatabase.configure(Room.databaseBuilder<AppDatabase>(name = file.absolutePath).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO))
    val dir = kotlin.io.path.createTempDirectory("uploads").toFile()
    try {
      // Groq picked in Settings (it can't read PDFs); a Gemini key is saved too.
      val ai = aiWith(CloudProvider.GROQ, CloudProvider.GEMINI).also { it.source = AiSource.CLOUD }
      ai.keyFor(CloudProvider.GEMINI)!!.apply { geminiBaseUrlForTests = "http://127.0.0.1:${server.address.port}/v1beta"; model = "gemini-2.5-flash" }
      val repo = StudyPilotRepository(db.studyPilotDao(), ai = ai)
      // A scanned PDF: no text to extract, which only a model that reads the file can handle.
      val pdf = "%PDF-1.4 scanned pages".toByteArray()
      val id = repo.addUploadedDocument("u", "Exercises.pdf", pdf, "Algorithms", dir)
      assertTrue(repo.scanDocument("u", id))
      val doc = repo.document(id)!!
      assertEquals("ready", doc.quizStatus)
      assertEquals(listOf("Binary Search Trees"), repo.topicsOfDocument("u", doc.externalId).map { it.title }, "course info is left out")

      val request = seen.single()
      assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", request.getString("_path"))
      assertEquals("k-GEMINI", request.getString("_key"))
      val parts = request.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
      val inline = parts.getJSONObject(0).getJSONObject("inline_data")
      assertEquals("application/pdf", inline.getString("mime_type"))
      assertEquals(pdf.toList(), java.util.Base64.getDecoder().decode(inline.getString("data")).toList())
    } finally {
      server.stop(0); db.close(); file.delete(); dir.deleteRecursively()
    }
  }

  @Test
  fun aRetiredGeminiModelIsSwappedForTheNewestFlashTheKeyLists() = runBlocking<Unit> {
    val asked = mutableListOf<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1beta/openai/models") { ex ->
        val ids = listOf("gemini-2.5-flash", "gemini-2.5-flash-image", "gemini-3-flash-preview", "gemini-3.8-flash", "gemini-3.1-pro-preview")
        val body = JSONObject().put("data", JSONArray().apply { ids.forEach { put(JSONObject().put("id", "models/$it")) } }).toString().toByteArray()
        ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
      }
      createContext("/v1beta/models/") { ex ->
        val model = ex.requestURI.path.substringAfterLast('/').substringBefore(':')
        synchronized(asked) { asked += model }
        val (code, text) = if (model == "gemini-3.8-flash") {
          404 to """{"error":{"code":404,"message":"This model models/gemini-3.8-flash is no longer available to new users.","status":"NOT_FOUND"}}"""
        } else {
          200 to JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "{\"topics\": []}")))))).toString()
        }
        val bytes = text.toByteArray()
        ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
      }
      start()
    }
    try {
      val ai = aiWith(CloudProvider.GEMINI)
      ai.cloud.geminiBaseUrlForTests = "http://127.0.0.1:${server.address.port}/v1beta"
      assertEquals(emptyList(), ai.topicsInPdf("Notes.pdf", "Algorithms", "%PDF-1.4".toByteArray()))
      // The newest stable Flash first; when that's refused, the newest preview.
      assertEquals(listOf("gemini-3.8-flash", "gemini-3-flash-preview"), asked)
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun aLongPdfIsReadInPartsAtTheSameTimeAndUnreadPagesAreReported() = runBlocking<Unit> {
    val prompts = java.util.Collections.synchronizedList(mutableListOf<String>())
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      executor = java.util.concurrent.Executors.newFixedThreadPool(4)
      createContext("/v1beta/models/") { ex ->
        val body = JSONObject(ex.requestBody.readBytes().decodeToString())
        val prompt = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(1).getString("text")
        prompts += prompt
        val range = Regex("Read pages (\\d+)-(\\d+)").find(prompt)!!.groupValues
        val (code, text) = if (range[1] == "31") {
          503 to """{"error":{"message":"This model is currently experiencing high demand."}}"""
        } else {
          val topic = JSONObject().put("title", "Topic of pages ${range[1]}").put("summary", "A long enough summary of what these pages teach about sorting.").put("pages", JSONArray().put(range[1].toInt()))
          val answer = JSONObject().put("topics", JSONArray().put(topic)).toString()
          val parts = JSONArray().put(JSONObject().put("text", answer))
          200 to JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", parts)))).toString()
        }
        val bytes = text.toByteArray()
        ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
      }
      start()
    }
    try {
      val ai = aiWith(CloudProvider.GEMINI)
      ai.cloud.geminiBaseUrlForTests = "http://127.0.0.1:${server.address.port}/v1beta"
      ai.cloud.model = "gemini-3-flash"
      val missed = mutableSetOf<Int>()
      val topics = ai.topicsInPdf("Book.pdf", "Algorithms", "%PDF-1.4".toByteArray(), pageCount = 40, missed = missed)!!
      assertEquals(listOf("Topic of pages 1", "Topic of pages 16"), topics.map { it.title })
      assertEquals((31..40).toSet(), missed, "the part that failed is left for the text reader")
      assertTrue(prompts.any { "Read pages 1-15" in it } && prompts.any { "Read pages 16-30" in it } && prompts.any { "Read pages 31-40" in it })
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun topicsOnTheSamePagesAreJoinedButSectionsStayApart() {
    fun t(title: String, pages: IntRange, summary: String = "Notes on $title.") = StudyAi.FileTopic(title, summary, listOf("$title fact"), pages.toList())
    val merged = StudyAi(null).mergeOverlapping(listOf(
      t("Circular Vectors", 41..45), t("Circular Vectors and Lists", 41..45, "Longer notes on circular vectors and circular lists."),
      t("Linked Lists", 19..29), t("Double Linked Lists", 25..29), t("Graphs", 63..72)
    ))
    assertEquals(listOf("Circular Vectors and Lists", "Linked Lists", "Double Linked Lists", "Graphs"), merged.map { it.title })
    assertEquals(listOf("Circular Vectors fact", "Circular Vectors and Lists fact"), merged.first().keyPoints)
  }

  @Test
  fun aModelsDailyLimitMovesToTheKeysNextModel() = runBlocking<Unit> {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1/models") { ex ->
        val body = JSONObject().put("data", JSONArray().put(JSONObject().put("id", "big")).put(JSONObject().put("id", "small"))).toString().toByteArray()
        ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
      }
      createContext("/v1/chat/completions") { ex ->
        val model = JSONObject(ex.requestBody.readBytes().decodeToString()).getString("model")
        val (code, text) = if (model == "big") {
          429 to """{"error":{"message":"Rate limit reached for model `big` on tokens per day (TPD): Limit 200000, Used 199990."}}"""
        } else {
          200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "from small")))).toString()
        }
        val bytes = text.toByteArray()
        ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
      }
      start()
    }
    try {
      val ai = StudyAi(null).also {
        it.cloud.provider = CloudProvider.CUSTOM
        it.cloud.customBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
        it.cloud.apiKey = "k"
        it.cloud.model = "big"
      }
      assertEquals("from small", ai.prompt("hi", preferCloud = true))
      assertEquals(0L, ai.cloud.pausedForMs(), "the key isn't paused for one model's daily limit")
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun quizzesGoToAnotherKeysMainModelBeforeASmallOne() = runBlocking<Unit> {
    val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    var geminiUp = true
    fun reply(ex: com.sun.net.httpserver.HttpExchange, code: Int, text: String) {
      val bytes = text.toByteArray(); ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
    }
    fun answer(text: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1/models") { ex -> reply(ex, 200, JSONObject().put("data", JSONArray().put(JSONObject().put("id", "gpt-oss-120b")).put(JSONObject().put("id", "gpt-oss-20b"))).toString()) }
      createContext("/v1/chat/completions") { ex ->
        val model = JSONObject(ex.requestBody.readBytes().decodeToString()).getString("model"); asked += model
        if (model == "gpt-oss-120b") reply(ex, 429, """{"error":{"message":"Rate limit reached for model on tokens per day (TPD)"}}""") else reply(ex, 200, answer("from $model"))
      }
      createContext("/v1beta/openai/chat/completions") { ex ->
        ex.requestBody.readBytes(); asked += "gemini"
        if (geminiUp) reply(ex, 200, answer("from gemini")) else reply(ex, 400, """{"error":{"message":"Bad request"}}""")
      }
      start()
    }
    try {
      val ai = StudyAi(null).also {
        it.source = AiSource.CLOUD
        it.cloud.provider = CloudProvider.CUSTOM
        it.cloud.customBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
        it.cloud.apiKey = "k"
        it.cloud.model = "gpt-oss-120b"
        it.setOtherKeys(listOf(StudyAi.CloudKey(CloudProvider.GEMINI, "g", "gemini-3-flash")))
        it.keyFor(CloudProvider.GEMINI)!!.geminiBaseUrlForTests = "http://127.0.0.1:${server.address.port}/v1beta"
        it.jobProvider = mapOf(com.example.data.ai.AiJob.QUIZ to CloudProvider.CUSTOM) // this key first, as Groq would be
      }
      // The big model's day is used up: Gemini writes the quiz, not the 20b.
      assertEquals("from gemini", ai.prompt("q", preferCloud = true))
      assertTrue("gpt-oss-20b" !in asked, asked.toString())
      // Only when no other key answers is the small model used.
      geminiUp = false
      assertEquals("from gpt-oss-20b", ai.prompt("q", preferCloud = true))
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun aSecondKeyOfTheSameProviderTakesOverAtTheLimit() = runBlocking<Unit> {
    val used = java.util.Collections.synchronizedList(mutableListOf<String>())
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1/chat/completions") { ex ->
        ex.requestBody.readBytes()
        val key = ex.requestHeaders.getFirst("Authorization").removePrefix("Bearer ")
        used += key
        val (code, text) = if (key == "first") 429 to """{"error":{"message":"Rate limit reached on tokens per day (TPD)"}}"""
          else 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "from $key")))).toString()
        val bytes = text.toByteArray(); ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
      }
      start()
    }
    try {
      val url = "http://127.0.0.1:${server.address.port}/v1"
      val ai = StudyAi(null).also {
        it.source = AiSource.CLOUD
        it.cloud.provider = CloudProvider.CUSTOM; it.cloud.customBaseUrl = url; it.cloud.model = "m"; it.cloud.apiKey = "first"
        it.setOtherKeys(listOf(StudyAi.CloudKey(CloudProvider.CUSTOM, "first", "m", url, 0), StudyAi.CloudKey(CloudProvider.CUSTOM, "second", "m", url, 1)))
      }
      assertEquals(2, ai.cloudsFor(com.example.data.ai.AiJob.QUIZ).size, "both keys count")
      assertEquals("from second", ai.prompt("q", preferCloud = true))
      assertEquals(listOf("first", "second"), used)
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun aPastedKeyIsRecognised() {
    // Made-up keys in each provider's format.
    assertEquals(CloudProvider.GROQ, CloudProvider.ofKey("gsk_abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMN"))
    assertEquals(CloudProvider.GEMINI, CloudProvider.ofKey(" AIzaSyA-abcdefghijklmnopqrstuvwxyz0123 "))
    assertEquals(CloudProvider.ANTHROPIC, CloudProvider.ofKey("sk-ant-api03-abcdef"))
    assertEquals(CloudProvider.OPENROUTER, CloudProvider.ofKey("sk-or-v1-abcdef"))
    assertEquals(CloudProvider.DEEPSEEK, CloudProvider.ofKey("sk-0123456789abcdef0123456789abcdef"))
    assertEquals(CloudProvider.OPENAI, CloudProvider.ofKey("sk-proj-abcdefGHIJ"))
    assertEquals(CloudProvider.MISTRAL, CloudProvider.ofKey("AbCdEfGhIjKlMnOpQrStUvWxYz012345"))
    assertEquals(CloudProvider.GEMINI, CloudProvider.ofKey("AQ.Abcdefghijklmnopqrstuvwxyz0123456789"))
    assertEquals(null, CloudProvider.ofKey("hello"))
  }

  @Test
  fun aDailyLimitIsReportedAndANewKeyStartsAfresh() = runBlocking<Unit> {
    val events = mutableListOf<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1/chat/completions") { ex ->
        ex.requestBody.readBytes()
        val auth = ex.requestHeaders.getFirst("Authorization")
        val (code, text) = when (auth) {
          "Bearer old" -> 429 to """{"error":{"message":"Rate limit reached on requests per day (RPD)"}}"""
          "Bearer wrong" -> 401 to """{"error":{"message":"Invalid API Key"}}"""
          else -> 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "ok")))).toString()
        }
        val bytes = text.toByteArray(); ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
      }
      start()
    }
    try {
      val clientEvents = mutableListOf<String>()
      val ai = StudyAi(null).also {
        it.source = AiSource.CLOUD
        it.cloud.provider = CloudProvider.CUSTOM
        it.cloud.customBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
        it.cloud.model = "m"
        it.cloud.apiKey = "old"
        it.onKeyEvent = { p, e, _ -> events += "$p:$e" }
        it.onClientKeyEvent = { c, e, _ -> clientEvents += "${c.apiKey}:$e" }
      }
      assertEquals(null, ai.prompt("q"))
      assertEquals(listOf("CUSTOM:DAILY_LIMIT"), events)
      assertEquals(listOf("old:DAILY_LIMIT"), clientEvents)
      // The student puts in a new key: the model the old one used up is tried again.
      ai.cloud.apiKey = "new"
      assertEquals("ok", ai.prompt("q"))
      ai.cloud.apiKey = "wrong"
      ai.prompt("q")
      assertEquals("CUSTOM:REJECTED", events.last())
      assertEquals("wrong:REJECTED", clientEvents.last())
    } finally {
      server.stop(0)
    }
  }

  @Test
  fun smallModelsAreToldApartByName() {
    val small = listOf("openai/gpt-oss-20b", "llama-3.1-8b-instant", "gemini-2.5-flash-lite", "gpt-4o-mini", "mistral-small-latest")
    val big = listOf("openai/gpt-oss-120b", "llama-3.3-70b-versatile", "gemini-flash-latest", "gemini-3.8-flash", "claude-haiku-5-5", "deepseek-chat")
    small.forEach { assertTrue(com.example.data.ai.llm.CloudClient.isSmallModel(it), it) }
    big.forEach { assertTrue(!com.example.data.ai.llm.CloudClient.isSmallModel(it), it) }
  }

  @Test
  fun claudeReadsAPdfAsADocument() = runBlocking<Unit> {
    var body: JSONObject? = null
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/v1/messages") { ex ->
        body = JSONObject(ex.requestBody.readBytes().decodeToString())
        val reply = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "{\"topics\": []}"))).toString().toByteArray()
        ex.sendResponseHeaders(200, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
      }
      start()
    }
    try {
      val ai = aiWith(CloudProvider.ANTHROPIC)
      ai.cloud.anthropicBaseUrlForTests = "http://127.0.0.1:${server.address.port}/v1"
      ai.cloud.model = "claude-haiku-5-5"
      assertEquals(emptyList(), ai.topicsInPdf("Notes.pdf", "Networks", "%PDF-1.4".toByteArray()))
      val content = body!!.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
      assertEquals("document", content.getJSONObject(0).getString("type"))
      assertEquals("application/pdf", content.getJSONObject(0).getJSONObject("source").getString("media_type"))
    } finally {
      server.stop(0)
    }
  }
}
