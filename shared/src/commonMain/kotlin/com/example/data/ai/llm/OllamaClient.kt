package com.example.data.ai.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Talks to Ollama running on the user's computer (https://ollama.com).
 * The phone reaches it over Wi-Fi, so Ollama must listen on the network (OLLAMA_HOST=0.0.0.0).
 */
class OllamaClient(
  private val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(300, TimeUnit.SECONDS) // a whole quiz batch from a big model on a busy PC, not streamed
    .build(),
  private val probeHttp: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(600, TimeUnit.MILLISECONDS)
    .readTimeout(2, TimeUnit.SECONDS)
    .build()
) {

  /** e.g. "http://192.168.1.60:11434". Blank means not set up. */
  @Volatile var baseUrl: String = ""
    set(value) {
      field = value.trim().trimEnd('/').let { if (it.isNotBlank() && !it.startsWith("http")) "http://$it" else it }
        .let { if (it.isNotBlank() && !Regex(":\\d+$").containsMatchIn(it.substringAfter("://"))) "$it:$DEFAULT_PORT" else it }
      probe = null
    }

  /** Model to use; blank picks the first chat model installed. */
  @Volatile var preferredModel: String = ""

  data class Status(
    val reachable: Boolean,
    val models: List<String>,
    val error: String? = null,
    val visionModels: List<String> = emptyList()
  )

  private class CachedProbe(val url: String, val status: Status, val at: Long)

  @Volatile private var probe: CachedProbe? = null

  /** Whether the PC answers, and which models it has. Cached briefly so each question doesn't re-probe. */
  suspend fun status(forceRefresh: Boolean = false): Status = withContext(Dispatchers.IO) {
    val url = baseUrl
    if (url.isBlank()) return@withContext Status(false, emptyList(), "No PC address set")
    probe?.let { if (!forceRefresh && it.url == url && System.currentTimeMillis() - it.at < PROBE_TTL_MS) return@withContext it.status }
    val status = fetchModels(url)
    probe = CachedProbe(url, status, System.currentTimeMillis())
    status
  }

  private fun fetchModels(url: String): Status = try {
    probeHttp.newCall(Request.Builder().url("$url/api/tags").build()).execute().use { resp ->
      if (!resp.isSuccessful) return Status(false, emptyList(), "HTTP ${resp.code}")
      val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("models") ?: JSONArray()
      val models = mutableListOf<String>()
      val visionModels = mutableListOf<String>()
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val name = obj.optString("name").takeIf(String::isNotBlank) ?: continue
        models += name
        val caps = obj.optJSONArray("capabilities")
        val supportsVision = if (caps != null) {
          (0 until caps.length()).any { caps.optString(it).equals("vision", ignoreCase = true) }
        } else {
          VISION_MODEL_NAME.containsMatchIn(name)
        }
        if (supportsVision) visionModels += name
      }
      Status(true, models, visionModels = visionModels)
    }
  } catch (e: Exception) {
    Status(false, emptyList(), e.message ?: e.javaClass.simpleName)
  }

  /** The model that will be used, or null if the PC can't be reached or has no chat model. */
  suspend fun chosenModel(): String? {
    val status = status()
    if (!status.reachable) return null
    val chatModels = status.models.filterNot { it.contains("embed", ignoreCase = true) }
    val wanted = preferredModel.trim()
    val textFirst = chatModels.firstOrNull { it !in status.visionModels }
    return chatModels.firstOrNull { it.equals(wanted, true) || (wanted.isNotBlank() && it.startsWith("$wanted:", true)) }
      ?: textFirst
      ?: chatModels.firstOrNull()
  }

  /** Installed vision-capable model for offline handwriting, math, and diagram reading, or null. */
  suspend fun chosenVisionModel(): String? {
    val st = status()
    if (!st.reachable || st.visionModels.isEmpty()) return null
    val wanted = preferredModel.trim()
    return st.visionModels.firstOrNull { it.equals(wanted, true) || (wanted.isNotBlank() && it.startsWith("$wanted:", true)) }
      ?: st.visionModels.firstOrNull { Regex(":([1-4])b\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }
      ?: st.visionModels.firstOrNull()
  }

  suspend fun backendOrNull(): LlmBackend? {
    val model = chosenModel() ?: return null
    return Backend(model)
  }

  /** Reads rendered page/handwriting/diagram PNGs using an installed local Ollama vision model. */
  suspend fun chatWithImages(
    system: String,
    prompt: String,
    images: List<ByteArray>,
    maxTokens: Int = 2_000
  ): String = withContext(Dispatchers.IO) {
    val model = chosenVisionModel() ?: throw LlmException("No vision model found in Ollama (try: ollama pull qwen2.5vl:3b)")
    val encoded = JSONArray().apply {
      images.forEach { put(java.util.Base64.getEncoder().encodeToString(it)) }
    }
    val effectivePrompt = if (model.contains("qwen3", ignoreCase = true) && !prompt.contains("/no_think")) {
      "$prompt\n/no_think"
    } else prompt
    val messages = JSONArray().apply {
      if (system.isNotBlank()) put(JSONObject().put("role", "system").put("content", system))
      put(JSONObject().put("role", "user").put("content", effectivePrompt).put("images", encoded))
    }
    runWithThinkFallback(model, messages, temperature = 0.2, maxOutputTokens = maxTokens.coerceAtLeast(1_000), json = false, onPartial = null)
  }

  private inner class Backend(private val model: String) : LlmBackend {
    override val label = "PC · $model"

    override suspend fun generate(request: LlmRequest, onPartial: ((String) -> Unit)?): String =
      withContext(Dispatchers.IO) {
        val messages = JSONArray().apply {
          if (request.system.isNotBlank()) put(JSONObject().put("role", "system").put("content", request.system))
          request.turns.forEach { put(JSONObject().put("role", if (it.fromUser) "user" else "assistant").put("content", it.text)) }
        }
        runWithThinkFallback(model, messages, request.temperature, request.maxOutputTokens, request.json, onPartial)
      }
  }

  private fun runWithThinkFallback(
    model: String,
    messages: JSONArray,
    temperature: Double,
    maxOutputTokens: Int,
    json: Boolean,
    onPartial: ((String) -> Unit)?
  ): String = try {
    executeChat(model, messages, temperature, maxOutputTokens, json, onPartial, sendThink = true)
  } catch (e: LlmException) {
    // Older Ollama versions and some models reject the "think" flag; retry without it.
    if (e.message?.contains("think", ignoreCase = true) == true) {
      executeChat(model, messages, temperature, maxOutputTokens, json, onPartial, sendThink = false)
    } else throw e
  }

  private fun executeChat(
    model: String,
    messages: JSONArray,
    temperature: Double,
    maxOutputTokens: Int,
    json: Boolean,
    onPartial: ((String) -> Unit)?,
    sendThink: Boolean
  ): String {
    val body = JSONObject().apply {
      put("model", model)
      put("messages", messages)
      put("stream", onPartial != null)
      if (sendThink) put("think", false)
      if (json) put("format", "json")
      put("keep_alive", "15m")
      put("options", JSONObject().put("temperature", temperature).put("num_predict", maxOutputTokens).put("num_ctx", 8192))
    }.toString()

    val call = http.newCall(
      Request.Builder().url("$baseUrl/api/chat").post(body.toRequestBody(JSON)).build()
    )
    try {
      call.execute().use { resp ->
        if (!resp.isSuccessful) {
          val err = resp.body?.string().orEmpty()
          throw LlmException("Ollama HTTP ${resp.code}: ${err.take(200)}")
        }
        val source = resp.body?.source() ?: throw LlmException("Empty reply from Ollama")
        if (onPartial == null) {
          return stripThinking(JSONObject(source.readUtf8()).optJSONObject("message")?.optString("content").orEmpty())
        }
        val text = StringBuilder()
        while (!source.exhausted()) {
          val line = source.readUtf8Line()?.takeIf { it.isNotBlank() } ?: continue
          val chunk = JSONObject(line)
          chunk.optString("error").takeIf { it.isNotBlank() }?.let { throw LlmException("Ollama: $it") }
          text.append(chunk.optJSONObject("message")?.optString("content").orEmpty())
          onPartial(stripThinking(text.toString()))
          if (chunk.optBoolean("done")) break
        }
        return stripThinking(text.toString())
      }
    } catch (e: LlmException) {
      throw e
    } catch (e: Exception) {
      probe = null // force a fresh reachability check next time
      throw LlmException("Lost connection to the PC: ${e.message}", e)
    }
  }

  /**
   * Looks for Ollama on this device, the Wi-Fi network [subnetPrefix] ("192.168.1"), and an emulator's host.
   * Returns its base URL, or null if nothing answers.
   */
  suspend fun findOnNetwork(subnetPrefix: String?): String? = withContext(Dispatchers.IO) {
    val candidates = mutableListOf("http://10.0.2.2:$DEFAULT_PORT", "http://127.0.0.1:$DEFAULT_PORT")
    subnetPrefix?.let { prefix ->
      (1..254).mapTo(candidates) { "http://$prefix.$it:$DEFAULT_PORT" }
    }
    val quick = OkHttpClient.Builder()
      .connectTimeout(400, TimeUnit.MILLISECONDS)
      .readTimeout(1500, TimeUnit.MILLISECONDS)
      .build()
    val limit = Semaphore(48)
    coroutineScope {
      candidates.map { url ->
        async {
          limit.withPermit {
            try {
              quick.newCall(Request.Builder().url("$url/api/tags").build()).execute().use { resp ->
                if (resp.isSuccessful && resp.body?.string().orEmpty().contains("models")) url else null
              }
            } catch (_: Exception) {
              null
            }
          }
        }
      }.awaitAll().firstOrNull { it != null }
    }
  }

  companion object {
    const val DEFAULT_PORT = 11434
    private const val PROBE_TTL_MS = 60_000L
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val VISION_MODEL_NAME = Regex(
      """(vision|llava|minicpm-v|moondream|pixtral|qwen[\d.]*-?vl|gemma3|internvl|bakllava|granite[\d.]*-vision)""",
      RegexOption.IGNORE_CASE
    )
  }
}
