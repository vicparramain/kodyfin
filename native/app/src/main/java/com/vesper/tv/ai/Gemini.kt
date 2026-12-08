package com.vesper.tv.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Why Gemini gave nothing (Kodyfin's kodyfin.ai). */
enum class AiKind {
    /** The key is refused: wrong, expired or not allowed. */
    KEY,
    /** 429, the free tier's limit: [AiError.retryAfter] when Google says, [AiError.daily] for the day's quota. */
    QUOTA,
    /** 500, 502, 503 or 504 after the tries. */
    BUSY,
    /** The free tier is not offered where the request comes from. */
    REGION,
    /** Google blocked the prompt or the answer. */
    BLOCKED,
    /** Not the JSON asked for. */
    ANSWER,
    NETWORK,
    /** No such model. */
    MODEL,
    /** Google refused the request: a bug here. */
    REQUEST,
}

/** Gemini gave no answer. The message never holds the key. */
class AiError(val kind: AiKind, message: String, val status: Int? = null, val retryAfter: Double? = null,
              val daily: Boolean = false) : Exception(message)

/** An HTTP answer as [Transport] gives it: headers' names in lower case. */
class Reply(val status: Int, val headers: Map<String, String>, val body: ByteArray)

/** One request to Gemini's API ([path] under /v1beta); one that cannot reach Google throws AiError NETWORK. */
fun interface Transport {
    fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): Reply
}

/** Tokens an answer cost. */
data class Usage(val prompt: Int, val output: Int, val thoughts: Int, val total: Int)

/** [data]: the JSON the model wrote; [seconds] from the first try to the answer, waits included; [model]: Google's version. */
class Answer(val data: JSONObject, val usage: Usage, val seconds: Double, val tries: Int, val model: String)

/**
 * Gemini's REST API with the household's own key (Kodyfin's kodyfin.ai.Client, kept): the answer as
 * JSON of a schema, `store: false`, a 503 or 500 tried again after [BACKOFF]'s waits and a per-minute
 * 429 after the wait Google names, while the caller's budget lasts. What goes to Google is the
 * caller's: Ponme al día and ¿Qué me he perdido? send subtitle text and episode summaries, never the
 * server, the user or an id. [sleep], [clock] and [random]: for tests.
 */
class Gemini(
    key: String,
    private val transport: Transport,
    val model: String = MODEL,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val random: () -> Double = { Math.random() },
) {
    private val key = key.trim()

    /** Requests sent, retries included. */
    var requests = 0
        private set

    /** One request to the API; the answer's JSON, or AiError by Google's error. */
    suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val headers = mutableMapOf("x-goog-api-key" to key, "Accept" to "application/json", "User-Agent" to AGENT)
        val data = body?.toString()?.toByteArray(Charsets.UTF_8)
        if (data != null) headers["Content-Type"] = "application/json; charset=utf-8"
        requests++
        val reply = withContext(Dispatchers.IO) { transport.send(method, API + path, headers, data) }
        val answer = try {
            if (reply.body.isEmpty()) JSONObject() else JSONObject(String(reply.body, Charsets.UTF_8))
        } catch (e: JSONException) {
            null
        }
        if (reply.status >= 400) throw errorOf(reply.status, answer, reply.headers, path)
        return answer ?: throw AiError(AiKind.ANSWER, "$method ${path.substringBefore('?')}: not JSON")
    }

    /**
     * True when Google takes the key for the model, false when it refuses it; AiError for anything else.
     * Reading the model's description spends no quota.
     */
    suspend fun checkKey(): Boolean = try {
        call("GET", "/models/$model")
        true
    } catch (e: AiError) {
        if (e.kind == AiKind.KEY) false else throw e
    }

    /**
     * Ask the model, its answer JSON of [schema]. [budgetMs]: how long the tries may take, waits
     * included; [temperature]: the model's own (1.0 for Gemini 3) unless given. Text the household
     * reads asks 0.4: at 1.0 Flash-Lite misspelt Spanish now and then.
     */
    suspend fun generate(system: String, prompt: String, schema: JSONObject, maxOutput: Int = 2048,
                         budgetMs: Long = 60_000L, temperature: Double? = null): Answer {
        val config = JSONObject()
            .put("responseFormat", JSONObject().put("text", JSONObject().put("mimeType", "APPLICATION_JSON").put("schema", schema)))
            .put("maxOutputTokens", maxOutput)
        temperature?.let { config.put("temperature", it) }
        THINKING[model]?.let { config.put("thinkingConfig", JSONObject().put("thinkingLevel", it)) }
        // store: false keeps the request out of the project's logs, should the household turn billing on
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", config)
            .put("store", false)
        val started = clock()
        var tries = 0
        var answer: JSONObject? = null
        while (answer == null) {
            tries++
            try {
                answer = call("POST", "/models/$model:generateContent", body)
            } catch (error: AiError) {
                val left = budgetMs - (clock() - started)
                val wait = when {
                    (error.kind == AiKind.BUSY || error.kind == AiKind.NETWORK) && tries <= BACKOFF.size ->
                        (BACKOFF[tries - 1] * (0.8 + 0.4 * random())).toLong()
                    error.kind == AiKind.QUOTA && !error.daily && error.retryAfter != null && tries == 1 ->
                        (error.retryAfter * 1000).toLong() + 500L
                    else -> throw error
                }
                if (wait > left) throw error
                sleep(wait)
            }
        }
        val seconds = (clock() - started) / 1000.0
        return Answer(parseAnswer(answer), usageOf(answer), seconds, tries, answer.optString("modelVersion").ifEmpty { model })
    }

    companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val API = "/v1beta"
        /** The fastest model of the free tier, stable, which thinks minimally by default (Kodyfin's, 29 November 2026). */
        const val MODEL = "gemini-3.5-flash-lite"
        const val AGENT = "vesper (Android TV)"
        /** Waits between tries after a 503 or a 500 (ms), while the budget lasts. */
        val BACKOFF = listOf(1_000L, 3_000L, 8_000L)
        /** What thinking to ask of a model: Flash-Lite thinks minimally anyway and is left to its default. */
        private val THINKING = mapOf("gemini-3.8-flash" to "LOW", "gemini-3.6-flash" to "MINIMAL",
            "gemini-3-flash-preview" to "LOW")

        /**
         * HTTPS through the app's client (its Guard lets this one POST through), [timeoutMs] a request; [onCall]
         * hears each call as it starts, so a caller can cancel one a newer question made stale (Buscar).
         */
        fun okhttp(http: OkHttpClient, timeoutMs: Long, onCall: (okhttp3.Call) -> Unit = {}): Transport {
            val client = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            return Transport { method, path, headers, body ->
                val request = Request.Builder().url("https://$HOST$path")
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .method(method, body?.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                try {
                    client.newCall(request).also(onCall).execute().use { response ->
                        Reply(response.code, response.headers.associate { (name, value) -> name.lowercase() to value },
                            response.body?.bytes() ?: ByteArray(0))
                    }
                } catch (e: IOException) {
                    throw AiError(AiKind.NETWORK, "$method ${path.substringBefore('?')}: ${e.javaClass.simpleName}")
                }
            }
        }

        private val DURATION = Regex("""^\s*(\d+(?:\.\d+)?)s\s*$""")

        /** Google's "17s" or "0.5s" as seconds, or null. */
        fun duration(text: String?): Double? = text?.let { DURATION.find(it) }?.groupValues?.get(1)?.toDoubleOrNull()

        /** The AiError for an error answer of Google's API (google.rpc.Status in "error"). */
        fun errorOf(status: Int, answer: JSONObject?, headers: Map<String, String> = emptyMap(), path: String = ""): AiError {
            val error = answer?.optJSONObject("error") ?: JSONObject()
            val state = error.optString("status")
            val message = error.optString("message")
            val details = error.optJSONArray("details") ?: JSONArray()
            val detailList = (0 until details.length()).mapNotNull { details.optJSONObject(it) }
            val reasons = detailList.mapNotNull { it.optString("reason").ifEmpty { null } }.toSet()
            val where = "${path.substringBefore('?')}: HTTP $status $state".trim()
            if (status == 429) {
                var retry: Double? = null
                var daily = false
                val quota = mutableListOf<String>()
                for (detail in detailList) {
                    if (detail.optString("@type").endsWith("RetryInfo")) retry = duration(detail.optString("retryDelay"))
                    val violations = detail.optJSONArray("violations") ?: continue
                    for (i in 0 until violations.length()) {
                        val violation = violations.optJSONObject(i) ?: continue
                        val id = violation.optString("quotaId")
                        if (id.isNotEmpty()) quota += id
                        if ("PerDay" in id + violation.optString("quotaMetric")) daily = true
                    }
                }
                if (retry == null) retry = duration((headers["retry-after"] ?: "") + "s")
                return AiError(AiKind.QUOTA, where + if (quota.isEmpty()) "" else " " + quota.joinToString(", "), status, retry, daily)
            }
            if (status in setOf(500, 502, 503, 504)) return AiError(AiKind.BUSY, where, status)
            val lower = message.lowercase()
            if (status == 401 || status == 403 || reasons.any { it in KEY_REASONS } || "api key" in lower) {
                return AiError(AiKind.KEY, where, status)
            }
            if (state == "FAILED_PRECONDITION" || "location is not supported" in lower || "not available in your country" in lower) {
                return AiError(AiKind.REGION, where, status)
            }
            if (status == 404) return AiError(AiKind.MODEL, where, status)
            return AiError(AiKind.REQUEST, where + if (message.isEmpty()) "" else ": " + message.take(200), status)
        }

        private val KEY_REASONS = setOf("API_KEY_INVALID", "API_KEY_SERVICE_BLOCKED", "API_KEY_EXPIRED")

        /**
         * The JSON the model wrote, from a generateContent answer. AiError BLOCKED when Google blocked the
         * prompt or the answer, ANSWER when it is not whole JSON.
         */
        fun parseAnswer(answer: JSONObject): JSONObject {
            answer.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotEmpty() }?.let {
                throw AiError(AiKind.BLOCKED, "prompt blocked: $it")
            }
            val first = answer.optJSONArray("candidates")?.optJSONObject(0) ?: throw AiError(AiKind.ANSWER, "no candidates")
            val reason = first.optString("finishReason")
            val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            val text = (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }
                .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
            if (reason !in setOf("STOP", "MAX_TOKENS", "") && text.isEmpty()) throw AiError(AiKind.BLOCKED, "answer stopped: $reason")
            return try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw AiError(AiKind.ANSWER, "not JSON (${reason.ifEmpty { "no reason" }}, ${text.length} characters)")
            }
        }

        fun usageOf(answer: JSONObject): Usage {
            val usage = answer.optJSONObject("usageMetadata") ?: JSONObject()
            return Usage(usage.optInt("promptTokenCount"), usage.optInt("candidatesTokenCount"),
                usage.optInt("thoughtsTokenCount"), usage.optInt("totalTokenCount"))
        }
    }
}
