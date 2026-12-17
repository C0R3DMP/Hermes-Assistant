package com.openclaw.assistant.backend

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

/**
 * HTTP-level tests against a local MockWebServer. These cover real request
 * building, auth headers, streaming SSE parsing and the Runs API fallback.
 */
class HermesApiServerClientHttpTest {

    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl() = server.url("/").toString().trimEnd('/')

    private fun client(
        token: String? = "key-123",
        useRunsApi: Boolean = false,
        useStreaming: Boolean = true,
    ) = HermesApiServerClient(
        AgentBackendConfig(
            id = "test-backend",
            displayName = "Hermes",
            type = BackendType.HERMES_API_SERVER,
            baseUrl = baseUrl(),
            apiKeyOrToken = token,
            useRunsApi = useRunsApi,
            useStreaming = useStreaming,
        ),
    )

    @Test fun `connection test sends bearer token to models endpoint`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val result = client().testConnection()
        assertTrue(result.message, result.ok)
        val request = server.takeRequest()
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer key-123", request.getHeader("Authorization"))
    }

    @Test fun `connection test reports authentication failure`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        val result = client(token = "wrong").testConnection()
        assertTrue(!result.ok)
        assertTrue(result.message, result.message.contains("Authentication failed"))
    }

    @Test fun `connection test falls back to root health when models is missing`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        val result = client().testConnection()
        assertTrue(result.message, result.ok)
        assertEquals("/v1/models", server.takeRequest().path)
        assertEquals("/health", server.takeRequest().path)
    }

    @Test fun `unreachable server returns a clear error`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val unreachable = HermesApiServerClient(
            AgentBackendConfig(
                id = "unreachable",
                displayName = "Hermes",
                type = BackendType.HERMES_API_SERVER,
                baseUrl = "http://127.0.0.1:$port",
                connectTimeoutSeconds = 3,
            ),
        )
        val result = unreachable.testConnection()
        assertTrue(!result.ok)
        assertTrue(result.message, result.message.isNotBlank())
    }

    @Test fun `streaming chat completions yields deltas and final text`() = runBlocking {
        val sse = """
            data: {"choices":[{"delta":{"content":"Hel"}}]}

            data: {"choices":[{"delta":{"content":"lo"}}]}

            data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

        """.trimIndent().replace("\n", "\r\n") + "\r\n"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sse),
        )
        val events = client().sendMessage(
            listOf(AgentMessage.user("hi")),
            AgentSendOptions(stream = true),
        ).toList()

        val deltas = events.filterIsInstance<AgentEvent.TokenDelta>().map { it.text }
        assertEquals(listOf("Hel", "lo"), deltas)
        val completed = events.filterIsInstance<AgentEvent.Completed>().single()
        assertEquals("Hello", completed.finalText)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertTrue(request.body.readUtf8().contains("\"stream\":true"))
    }

    @Test fun `non streaming response returns completed text`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"مرحبا"}}]}""",
            ),
        )
        val events = client().sendMessage(
            listOf(AgentMessage.user("hi")),
            AgentSendOptions(stream = false),
        ).toList()
        assertEquals("مرحبا", events.filterIsInstance<AgentEvent.Completed>().single().finalText)
    }

    @Test fun `empty non streaming response becomes an error`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[]}"""))
        val events = client().sendMessage(
            listOf(AgentMessage.user("hi")),
            AgentSendOptions(stream = false),
        ).toList()
        assertTrue(events.any { it is AgentEvent.Error })
    }

    @Test fun `http error body is surfaced`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":{"message":"model not found"}}"""),
        )
        val events = client().sendMessage(
            listOf(AgentMessage.user("hi")),
            AgentSendOptions(stream = true),
        ).toList()
        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertTrue(error.message, error.message.contains("model not found"))
    }

    @Test fun `runs api streams events`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(202)
                .setBody("""{"run_id":"run_1","status":"started"}"""),
        )
        val eventsBody = """
            event: message

            data: {"event":"message.delta","run_id":"run_1","delta":"Hi "}

            data: {"event":"message.delta","run_id":"run_1","delta":"there"}

            data: {"event":"run.completed","run_id":"run_1","output":"Hi there"}

        """.trimIndent().replace("\n", "\r\n") + "\r\n"
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(eventsBody),
        )

        val events = client(useRunsApi = true).sendMessage(
            listOf(AgentMessage.user("hello")),
            AgentSendOptions(stream = true, sessionId = "s1"),
        ).toList()

        assertTrue(events.first() is AgentEvent.Started)
        assertEquals("Hi there", events.filterIsInstance<AgentEvent.Completed>().single().finalText)

        val create = server.takeRequest()
        assertEquals("/v1/runs", create.path)
        val createBody = create.body.readUtf8()
        assertTrue(createBody.contains("\"input\":\"hello\""))
        assertTrue(createBody.contains("\"session_id\":\"s1\""))

        val stream = server.takeRequest()
        assertEquals("/v1/runs/run_1/events", stream.path)
    }

    @Test fun `runs api 404 falls back to chat completions`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"no runs"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"fallback ok"}}]}""",
            ),
        )
        val events = client(useRunsApi = true).sendMessage(
            listOf(AgentMessage.user("hello")),
            AgentSendOptions(stream = false),
        ).toList()

        assertEquals("fallback ok", events.filterIsInstance<AgentEvent.Completed>().single().finalText)
        assertEquals("/v1/runs", server.takeRequest().path)
        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test fun `stop run with no active request is a no-op`() = runBlocking {
        val result = client(useRunsApi = true).stopCurrentRun()
        assertEquals(false, result)
        assertEquals(0, server.requestCount)
    }

    @Test fun `truncated streaming chat completions emits error instead of completed`() = runBlocking {
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\r\n\r\n"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sse),
        )
        val events = client().sendMessage(
            listOf(AgentMessage.user("hi")),
            AgentSendOptions(stream = true),
        ).toList()

        assertTrue(events.none { it is AgentEvent.Completed })
        assertTrue(events.any { it is AgentEvent.Error })
    }

    @Test fun `truncated runs api stream emits error instead of completed`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(202)
                .setBody("""{"run_id":"run_trunc","status":"started"}"""),
        )
        val eventsBody = "data: {\"event\":\"message.delta\",\"run_id\":\"run_trunc\",\"delta\":\"Hi\"}\r\n\r\n"
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(eventsBody),
        )

        val events = client(useRunsApi = true).sendMessage(
            listOf(AgentMessage.user("hello")),
            AgentSendOptions(stream = true),
        ).toList()

        assertTrue(events.none { it is AgentEvent.Completed })
        assertTrue(events.any { it is AgentEvent.Error })
    }

    @Test fun `default stream idle timeout is positive`() {
        assertTrue(HermesApiServerClient.DEFAULT_STREAM_IDLE_TIMEOUT_SECONDS > 0L)
    }

    @Test fun `stream idle timeout is configurable and clamped safely`() {
        assertEquals(90L, HermesApiServerClient.effectiveStreamIdleTimeoutSeconds(null))
        assertEquals(15L, HermesApiServerClient.effectiveStreamIdleTimeoutSeconds(1))
        assertEquals(180L, HermesApiServerClient.effectiveStreamIdleTimeoutSeconds(180))
        assertEquals(600L, HermesApiServerClient.effectiveStreamIdleTimeoutSeconds(9999))
    }
}
