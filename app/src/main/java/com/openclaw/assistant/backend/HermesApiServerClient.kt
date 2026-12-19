package com.openclaw.assistant.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Client for a Hermes API Server (https://github.com/NousResearch/hermes-agent).
 * Speaks both the OpenAI-compatible `/v1/chat/completions` API and the
 * Hermes-native `/v1/runs` API.
 *
 * The client is intentionally stateless apart from `currentCall` which tracks the
 * in-flight HTTP call so [stopCurrentRun] can cancel it and (for the Runs API) also
 * issue a server-side stop request.
 *
 * Behaviour notes (verified against the Hermes API Server implementation):
 *  - The `model` field is omitted when the user has not configured one. Hermes
 *    treats an unknown model name as an upstream provider model id, so sending a
 *    placeholder such as `default` makes the request fail.
 *  - The Runs API takes `input`, optional `session_id` and optional
 *    `conversation_history` (array of `{role, content}`). It does not read
 *    `messages`, so history is sent as `conversation_history` instead.
 *  - If the Runs API is not available (`404`/`405`) the client falls back to
 *    `/v1/chat/completions` so older Hermes builds keep working.
 */
class HermesApiServerClient(
    override val config: AgentBackendConfig,
    httpClient: OkHttpClient? = null,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : AgentClient {

    private val streamIdleTimeoutSeconds: Long =
        effectiveStreamIdleTimeoutSeconds(config.streamIdleTimeoutSeconds)

    private val httpClient: OkHttpClient =
        httpClient ?: defaultHttpClient(config.connectTimeoutSeconds, config.streamIdleTimeoutSeconds)

    @Volatile private var currentCall: Call? = null
    @Volatile private var currentRunId: String? = null
    private val runGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * Resolves the effective base URL: prefers the racer-selected winner from
     * [HermesEndpointSelection] if one exists for this backend, otherwise the
     * config's canonical baseUrl. The first call into [testConnection] / send
     * triggers a race across [AgentBackendConfig.baseUrl] +
     * [AgentBackendConfig.secondaryUrls] and caches the result.
     */
    private val baseUrl: String
        get() {
            val cached = HermesEndpointSelection.forBackend(config.id)
            if (cached != null) return cached
            return config.baseUrl ?: error("Hermes backend has no baseUrl")
        }

    private val token: String?
        get() = config.apiKeyOrToken?.takeIf { it.isNotBlank() }

    /**
     * The configured model, or null when unset. Treats the legacy placeholder
     * value `default` as unset so old saved backends do not send a model name
     * that Hermes would forward to the provider verbatim.
     */
    internal val modelNameOrNull: String?
        get() = config.modelName?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("default", ignoreCase = true) }

    private fun candidateEndpoints(): List<String> = buildList {
        config.baseUrl?.takeIf { it.isNotBlank() }?.let { add(it) }
        addAll(config.secondaryUrls.filter { it.isNotBlank() })
    }

    private suspend fun resolveBaseUrl(): String {
        HermesEndpointSelection.forBackend(config.id)?.let { return it }
        val candidates = candidateEndpoints()
        if (candidates.size > 1) {
            val outcome = HermesEndpointRacer().race(candidates, token)
            if (outcome != null && outcome.ok) {
                HermesEndpointSelection.remember(config.id, outcome.url)
                return outcome.url
            }
        }
        return config.baseUrl ?: error("Hermes backend has no baseUrl")
    }

    override suspend fun testConnection(): ConnectionTestResult = withContext(Dispatchers.IO) {
        // Race all configured endpoints. Caches the winner so subsequent
        // streaming requests don't re-probe.
        val candidates = candidateEndpoints()
        if (candidates.size > 1) {
            val outcome = HermesEndpointRacer().race(candidates, token)
            if (outcome != null && outcome.ok) {
                HermesEndpointSelection.remember(config.id, outcome.url)
                val tag = if (outcome.url == config.baseUrl) "OK" else "OK via ${outcome.url}"
                return@withContext ConnectionTestResult(true, tag, outcome.latencyMs)
            }
            if (outcome != null) {
                return@withContext ConnectionTestResult(
                    false,
                    outcome.errorMessage ?: "HTTP ${outcome.httpStatus}",
                    outcome.latencyMs,
                )
            }
            return@withContext ConnectionTestResult(false, "No endpoints reachable")
        }
        try {
            val started = System.currentTimeMillis()
            val req = authed(Request.Builder().url(HermesUrl.modelsUrl(baseUrl)).get()).build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    ConnectionTestResult(true, "OK", System.currentTimeMillis() - started)
                } else if (resp.code == 404) {
                    // Older Hermes builds do not expose /v1/models. /health is the
                    // documented liveness endpoint (also aliased under /v1).
                    probeHealth(started)
                } else if (resp.code == 401 || resp.code == 403) {
                    ConnectionTestResult(false, "Authentication failed (HTTP ${resp.code}). Check the API key.")
                } else ConnectionTestResult(false, "HTTP ${resp.code}")
            }
        } catch (e: Exception) {
            ConnectionTestResult(false, describeNetworkFailure(e))
        }
    }

    private fun probeHealth(started: Long): ConnectionTestResult {
        val rootReq = authed(Request.Builder().url(HermesUrl.rootHealthUrl(baseUrl)).get()).build()
        httpClient.newCall(rootReq).execute().use { root ->
            if (root.isSuccessful) {
                return ConnectionTestResult(true, "OK (via /health)", System.currentTimeMillis() - started)
            }
            if (root.code == 401 || root.code == 403) {
                return ConnectionTestResult(
                    false,
                    "Authentication failed (HTTP ${root.code}). Check the API key.",
                )
            }
            return ConnectionTestResult(false, "HTTP ${root.code}")
        }
    }

    /**
     * Model ids advertised by the server's OpenAI-compatible `GET /v1/models`.
     * Returns an empty list on any failure so setup can fall back cleanly.
     */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val endpoint = runCatching { resolveBaseUrl() }.getOrNull() ?: return@withContext emptyList()
        try {
            val req = authed(Request.Builder().url(HermesUrl.modelsUrl(endpoint)).get()).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                parseModelIds(resp.body?.string().orEmpty())
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseModelIds(payload: String): List<String> = runCatching {
        val root = json.parseToJsonElement(payload).jsonObject
        val array = (root["data"] as? JsonArray)
            ?: (root["models"] as? JsonArray)
            ?: return emptyList()
        array.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull
                is JsonObject -> (item["id"] ?: item["model"] ?: item["name"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                else -> null
            }
        }.map(String::trim).filter(String::isNotEmpty)
    }.getOrDefault(emptyList())

    override fun sendMessage(
        messages: List<AgentMessage>,
        options: AgentSendOptions,
    ): Flow<AgentEvent> = when {
        config.useRunsApi -> sendViaRunsApi(messages, options)
        else -> sendViaChatCompletions(messages, options)
    }.flowOn(Dispatchers.IO)

    override suspend fun stopCurrentRun(): Boolean {
        runGeneration.incrementAndGet()
        val call = currentCall
        val cancelled = call?.also { it.cancel() } != null
        val runId = currentRunId
        if (runId != null) {
            withContext(Dispatchers.IO) {
                try {
                    val req = authed(
                        Request.Builder()
                            .url(HermesUrl.runStopUrl(resolveBaseUrl(), runId))
                            .post(EMPTY_JSON_BODY),
                    ).build()
                    httpClient.newCall(req).execute().close()
                } catch (_: Exception) { /* best-effort */ }
            }
        }
        if (currentCall === call) currentCall = null
        if (currentRunId == runId) currentRunId = null
        return cancelled
    }

    internal fun buildChatRequestBody(messages: List<AgentMessage>, stream: Boolean): String =
        buildJsonObject {
            modelNameOrNull?.let { put("model", it) }
            put("stream", stream)
            put("messages", messageArray(messages))
        }.toString()

    internal fun buildRunsRequestBody(
        messages: List<AgentMessage>,
        sessionId: String? = null,
    ): String = buildJsonObject {
        modelNameOrNull?.let { put("model", it) }
        put("input", runsInput(messages))
        sessionId?.takeIf { it.isNotBlank() }?.let { put("session_id", it) }
        val history = runsHistory(messages)
        if (history.isNotEmpty()) put("conversation_history", history)
    }.toString()

    internal fun messageArray(messages: List<AgentMessage>): JsonArray = buildJsonArray {
        messages.forEach { m ->
            add(buildJsonObject {
                put("role", m.role)
                put("content", m.content)
            })
        }
    }

    private fun runsInput(messages: List<AgentMessage>): String =
        messages.lastOrNull { it.role.equals("user", ignoreCase = true) }?.content
            ?: messages.lastOrNull()?.content
            ?: ""

    /**
     * Everything before the final user turn, in Hermes' `conversation_history`
     * shape (`[{role, content}]`).
     */
    internal fun runsHistory(messages: List<AgentMessage>): JsonArray {
        val lastUserIndex = messages.indexOfLast { it.role.equals("user", ignoreCase = true) }
        val history = when {
            lastUserIndex > 0 -> messages.subList(0, lastUserIndex)
            lastUserIndex == 0 -> emptyList()
            messages.size > 1 -> messages.dropLast(1)
            else -> emptyList()
        }
        return messageArray(history)
    }

    private fun sendViaChatCompletions(
        messages: List<AgentMessage>,
        options: AgentSendOptions,
    ): Flow<AgentEvent> = flow {
        emit(AgentEvent.Started())
        val selectedBaseUrl = resolveBaseUrl()
        val stream = options.stream && config.useStreaming
        val body = buildChatRequestBody(messages, stream).toRequestBody(JSON_MEDIA)
        val req = authed(
            Request.Builder().url(HermesUrl.chatCompletionsUrl(selectedBaseUrl)).post(body),
        ).also { builder ->
            if (stream) builder.header("Accept", "text/event-stream")
            applySessionHeaders(builder, options)
        }.build()

        val call = httpClient.newCall(req)
        currentCall = call
        val cancelOnJob = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errorText = resp.body?.string()?.let(::extractErrorMessage).orEmpty()
                    emit(AgentEvent.Error(httpErrorMessage(resp.code, errorText.ifBlank { resp.message })))
                    return@flow
                }
                val source = resp.body?.source() ?: run {
                    emit(AgentEvent.Error("Empty response body"))
                    return@flow
                }
                if (!stream) {
                    val text = source.readUtf8()
                    val finalText = extractNonStreamingContent(text)
                    if (finalText.isBlank()) {
                        emit(AgentEvent.Error("Hermes returned an empty response"))
                    } else {
                        emit(AgentEvent.Completed(finalText))
                    }
                    return@flow
                }
                val parser = SseParser()
                val collected = StringBuilder()
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    val ev = parser.feed(line) ?: continue
                    when (val mapped = mapSseEvent(ev, collected)) {
                        is AgentEvent.Completed -> { emit(mapped); return@flow }
                        is AgentEvent.Error -> { emit(mapped); return@flow }
                        null -> Unit
                        else -> emit(mapped)
                    }
                }
                emit(AgentEvent.Error("Stream ended unexpectedly before completion"))
            }
        } catch (e: IOException) {
            when {
                call.isCanceled() -> emit(AgentEvent.Error("Cancelled"))
                e is java.net.SocketTimeoutException -> emit(AgentEvent.Error("Stream timed out after ${streamIdleTimeoutSeconds}s without data from Hermes", e))
                else -> emit(AgentEvent.Error(e.message ?: "I/O error", e))
            }
        } finally {
            cancelOnJob?.dispose()
            if (currentCall === call) currentCall = null
        }
    }

    private fun sendViaRunsApi(
        messages: List<AgentMessage>,
        options: AgentSendOptions,
    ): Flow<AgentEvent> = flow {
        val myGeneration = runGeneration.incrementAndGet()
        val selectedBaseUrl = resolveBaseUrl()
        val createBody = buildRunsRequestBody(messages, options.sessionId).toRequestBody(JSON_MEDIA)

        val createReq = authed(Request.Builder().url(HermesUrl.runsUrl(selectedBaseUrl)).post(createBody)).apply {
            applySessionHeaders(this, options)
        }.build()
        val createCall = httpClient.newCall(createReq)
        currentCall = createCall
        val createCancelOnJob = currentCoroutineContext()[Job]?.invokeOnCompletion { createCall.cancel() }
        var runsUnsupported = false
        val runId = try {
            createCall.execute().use { resp ->
                if (resp.code == 404 || resp.code == 405) {
                    // Runs API not present on this Hermes build.
                    runsUnsupported = true
                    return@use null
                }
                if (!resp.isSuccessful) {
                    val errorText = resp.body?.string()?.let(::extractErrorMessage).orEmpty()
                    emit(AgentEvent.Error("Run create failed: " + httpErrorMessage(resp.code, errorText)))
                    return@use null
                }
                val text = resp.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                obj?.get("id")?.jsonPrimitive?.content
                    ?: obj?.get("run_id")?.jsonPrimitive?.content
                    ?: run {
                        emit(AgentEvent.Error("Run id missing in Hermes response"))
                        null
                    }
            }
        } finally {
            createCancelOnJob?.dispose()
            if (currentCall === createCall) currentCall = null
        }

        if (runsUnsupported) {
            // Fall back to the OpenAI-compatible endpoint on the same server.
            sendViaChatCompletions(messages, options).collect { emit(it) }
            return@flow
        }
        if (runId == null) return@flow
        if (runGeneration.get() != myGeneration) {
            withContext(Dispatchers.IO) {
                try {
                    val req = authed(
                        Request.Builder()
                            .url(HermesUrl.runStopUrl(selectedBaseUrl, runId))
                            .post(EMPTY_JSON_BODY),
                    ).build()
                    httpClient.newCall(req).execute().close()
                } catch (_: Exception) { /* best-effort */ }
            }
            emit(AgentEvent.Error("Cancelled"))
            return@flow
        }

        currentRunId = runId
        emit(AgentEvent.Started(runId))

        val eventsReq = authed(Request.Builder().url(HermesUrl.runEventsUrl(selectedBaseUrl, runId)).get())
            .header("Accept", "text/event-stream").apply {
                applySessionHeaders(this, options)
            }.build()
        val eventsCall = httpClient.newCall(eventsReq)
        currentCall = eventsCall
        val eventsCancelOnJob = currentCoroutineContext()[Job]?.invokeOnCompletion { eventsCall.cancel() }
        try {
            eventsCall.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errorText = resp.body?.string()?.let(::extractErrorMessage).orEmpty()
                    emit(AgentEvent.Error("Run events failed: " + httpErrorMessage(resp.code, errorText)))
                    return@flow
                }
                val source = resp.body?.source() ?: run {
                    emit(AgentEvent.Error("Empty run event stream"))
                    return@flow
                }
                val parser = SseParser()
                val collected = StringBuilder()
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    val ev = parser.feed(line) ?: continue
                    val mapped = mapSseEvent(ev, collected, runIdHint = runId)
                    when (mapped) {
                        is AgentEvent.Completed -> { emit(mapped); return@flow }
                        is AgentEvent.Error -> { emit(mapped); return@flow }
                        null -> Unit
                        else -> emit(mapped)
                    }
                }
                emit(AgentEvent.Error("Stream ended unexpectedly before completion"))
            }
        } catch (e: IOException) {
            when {
                eventsCall.isCanceled() -> emit(AgentEvent.Error("Cancelled"))
                e is java.net.SocketTimeoutException -> emit(AgentEvent.Error("Stream timed out after ${streamIdleTimeoutSeconds}s without data from Hermes", e))
                else -> emit(AgentEvent.Error(e.message ?: "I/O error", e))
            }
        } finally {
            eventsCancelOnJob?.dispose()
            if (currentCall === eventsCall) currentCall = null
            if (currentRunId == runId) currentRunId = null
        }
    }

    internal fun mapSseEvent(
        ev: SseEvent,
        collected: StringBuilder,
        runIdHint: String? = null,
    ): AgentEvent? {
        val raw = ev.data
        if (raw == "[DONE]") return AgentEvent.Completed(collected.toString(), runIdHint)
        return when (ev.event) {
            "hermes.tool.progress" -> parseToolProgress(raw)
            else -> parseHermesEvent(raw, collected, runIdHint) ?: parseTokenDelta(raw, collected)
        }
    }

    private fun parseToolProgress(payload: String): AgentEvent.ToolProgress? = runCatching {
        val obj = json.parseToJsonElement(payload).jsonObject
        val tool = obj["tool"]?.jsonPrimitive?.content ?: "unknown"
        val stage = obj["stage"]?.jsonPrimitive?.content ?: "progress"
        val detail = obj["detail"]?.jsonPrimitive?.content
        AgentEvent.ToolProgress(tool, stage, detail)
    }.getOrNull()

    private fun parseHermesEvent(payload: String, collected: StringBuilder, runIdHint: String?): AgentEvent? = runCatching {
        val obj = json.parseToJsonElement(payload).jsonObject
        val eventType = obj["event"]?.jsonPrimitive?.contentOrNullSafe()
            ?: obj["type"]?.jsonPrimitive?.contentOrNullSafe()
            ?: return@runCatching null
        when (eventType) {
            "message.delta", "assistant.delta", "response.output_text.delta" -> {
                val token = obj["delta"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["text"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["payload"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["payload"]?.jsonObject?.get("rendered")?.jsonPrimitive?.contentOrNullSafe()
                if (token.isNullOrEmpty()) null else {
                    collected.append(token)
                    AgentEvent.TokenDelta(token)
                }
            }
            "tool.progress", "tool.started", "tool.pending", "tool.completed", "tool.failed" -> {
                val tool = obj["tool"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["tool_name"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["name"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: "unknown"
                val detail = obj["delta"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["message"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["error"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["result_preview"]?.jsonPrimitive?.contentOrNullSafe()
                AgentEvent.ToolProgress(tool, eventType.substringAfter('.'), detail)
            }
            "reasoning.available", "reasoning.delta", "thinking.delta", "message.interim" -> null
            "run.completed", "response.completed", "done" -> {
                val finalText = obj["output"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: obj["message"]?.jsonPrimitive?.contentOrNullSafe()
                    ?: collected.toString()
                AgentEvent.Completed(finalText, runIdHint ?: obj["run_id"]?.jsonPrimitive?.contentOrNullSafe())
            }
            "run.failed", "error" -> {
                AgentEvent.Error(
                    obj["error"]?.jsonPrimitive?.contentOrNullSafe()
                        ?: obj["message"]?.jsonPrimitive?.contentOrNullSafe()
                        ?: "Hermes run failed",
                )
            }
            else -> null
        }
    }.getOrNull()

    private fun parseTokenDelta(payload: String, collected: StringBuilder): AgentEvent? = runCatching {
        val obj = json.parseToJsonElement(payload).jsonObject
        val choices = obj["choices"] as? JsonArray ?: return@runCatching null
        val first = choices.firstOrNull()?.jsonObject ?: return@runCatching null
        val delta = first["delta"] as? JsonObject
        val token = delta?.get("content")?.jsonPrimitive?.contentOrNullSafe()
            ?: first["text"]?.jsonPrimitive?.contentOrNullSafe()
        if (token.isNullOrEmpty()) {
            val finish = first["finish_reason"]?.jsonPrimitive?.contentOrNullSafe()
            return@runCatching if (finish != null) AgentEvent.Completed(collected.toString()) else null
        }
        collected.append(token)
        AgentEvent.TokenDelta(token)
    }.getOrNull()

    private fun extractNonStreamingContent(text: String): String = runCatching {
        val obj = json.parseToJsonElement(text).jsonObject
        val choices = obj["choices"] as? JsonArray
        val first = choices?.firstOrNull()?.jsonObject
        first?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: first?.get("text")?.jsonPrimitive?.content
            ?: ""
    }.getOrDefault("")

    private fun extractErrorMessage(text: String): String = runCatching {
        val obj = json.parseToJsonElement(text).jsonObject
        val err = obj["error"]?.jsonObject
        err?.get("message")?.jsonPrimitive?.contentOrNullSafe()
            ?: obj["message"]?.jsonPrimitive?.contentOrNullSafe()
            ?: text
    }.getOrDefault(text).take(500)

    private fun httpErrorMessage(code: Int, detail: String): String = when (code) {
        401, 403 -> "Authentication failed (HTTP $code). Check the Hermes API key."
        404 -> "Endpoint not found (HTTP 404). Check the server URL and port."
        429 -> "Hermes is rate limiting requests (HTTP 429). Try again later."
        in 500..599 -> "Hermes server error (HTTP $code). " + detail
        else -> "HTTP $code" + detail.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    }

    private fun describeNetworkFailure(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Host not found. Check the server URL."
        is java.net.ConnectException -> "Connection refused. Check the host, port and that the Hermes API server is running."
        is java.net.SocketTimeoutException -> "Connection timed out. Check the URL, port and network (LAN/VPN)."
        is javax.net.ssl.SSLException -> "TLS error. Check HTTPS configuration and certificate."
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun authed(builder: Request.Builder): Request.Builder {
        token?.let { builder.header("Authorization", "Bearer $it") }
        return builder
    }


    private fun applySessionHeaders(builder: Request.Builder, options: AgentSendOptions) {
        options.sessionId?.takeIf { it.isNotBlank() }?.let { builder.header("X-Hermes-Session-Id", it) }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_JSON_BODY = "{}".toRequestBody("application/json".toMediaType())

        const val DEFAULT_STREAM_IDLE_TIMEOUT_SECONDS = 90L

        internal fun effectiveStreamIdleTimeoutSeconds(configuredSeconds: Int?): Long =
            (configuredSeconds?.toLong() ?: DEFAULT_STREAM_IDLE_TIMEOUT_SECONDS).coerceIn(15L, 600L)

        fun defaultHttpClient(
            connectTimeoutSeconds: Int? = null,
            streamIdleTimeoutSeconds: Int? = null,
        ): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout((connectTimeoutSeconds ?: 20).coerceIn(3, 120).toLong(), TimeUnit.SECONDS)
                .readTimeout(effectiveStreamIdleTimeoutSeconds(streamIdleTimeoutSeconds), TimeUnit.SECONDS) // idle timeout between SSE reads
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
    }
}

private fun JsonPrimitive.contentOrNullSafe(): String? = try { content } catch (_: Throwable) { null }
