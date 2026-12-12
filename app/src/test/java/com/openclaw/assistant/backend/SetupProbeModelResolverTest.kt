package com.openclaw.assistant.backend

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * Covers the first-run "Required live test" model selection: the probe must
 * use the first model the server advertises, fall back safely when discovery
 * fails, and never forward the free-tier `nous/welcome` placeholder.
 */
class SetupProbeModelResolverTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(modelName: String? = null) = AgentBackendConfig(
        id = "setup-probe-${System.nanoTime()}",
        displayName = "Hermes",
        type = BackendType.HERMES_API_SERVER,
        baseUrl = server.url("/").toString().trimEnd('/'),
        apiKeyOrToken = "key-123",
        modelName = modelName,
        useRunsApi = false,
    )

    @Test
    fun `uses first model advertised by v1 models`() = runBlocking {
        val source = mockk<SetupProbeModelSource>()
        coEvery { source.listModels() } returns listOf("hermes-fast", "hermes-quality")

        val resolved = SetupProbeModelResolver.chooseModel(source, "user-pick")

        assertEquals("hermes-fast", resolved)
        coVerify(exactly = 1) { source.listModels() }
    }

    @Test
    fun `falls back to configured model when discovery is empty`() = runBlocking {
        val source = mockk<SetupProbeModelSource>()
        coEvery { source.listModels() } returns emptyList()

        assertEquals(
            "user-pick",
            SetupProbeModelResolver.chooseModel(source, " user-pick "),
        )
    }

    @Test
    fun `falls back to default when discovery fails and nothing is configured`() = runBlocking {
        val source = mockk<SetupProbeModelSource>()
        coEvery { source.listModels() } throws IOException("offline")

        assertEquals(
            SetupProbeModelResolver.FALLBACK_MODEL,
            SetupProbeModelResolver.chooseModel(source, null),
        )
    }

    @Test
    fun `never forwards the nous welcome placeholder`() = runBlocking {
        val source = mockk<SetupProbeModelSource>()
        coEvery { source.listModels() } returns listOf("nous/welcome")

        val resolved = SetupProbeModelResolver.chooseModel(source, "nous/welcome")
        assertEquals(SetupProbeModelResolver.FALLBACK_MODEL, resolved)

        val body = HermesApiServerClient(config(modelName = "nous/welcome").copy(modelName = resolved))
            .buildChatRequestBody(listOf(AgentMessage.user("ping")), stream = false)
        assertFalse(body, body.contains("nous/welcome"))
        assertFalse(body, body.contains("\"model\""))
    }

    @Test
    fun `prefers a real advertised model over a saved placeholder`() = runBlocking {
        val source = mockk<SetupProbeModelSource>()
        coEvery { source.listModels() } returns listOf("nous/welcome", "hermes-3")

        assertEquals(
            "hermes-3",
            SetupProbeModelResolver.chooseModel(source, "nous/welcome"),
        )
    }

    @Test
    fun `listModels reads the v1 models endpoint and the first allowed model wins`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"object":"list","data":[{"id":"nous/welcome"},{"id":"hermes-3"}]}"""),
        )

        val ids = HermesApiServerClient(config()).listModels()

        assertEquals(listOf("nous/welcome", "hermes-3"), ids)
        assertEquals("hermes-3", SetupProbeModelResolver.chooseModel(ids, null))

        val request = server.takeRequest()
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer key-123", request.getHeader("Authorization"))
    }

    @Test
    fun `listModels returns empty on http failure so setup falls back`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))

        val ids = HermesApiServerClient(config()).listModels()

        assertTrue(ids.isEmpty())
        assertEquals(
            SetupProbeModelResolver.FALLBACK_MODEL,
            SetupProbeModelResolver.chooseModel(ids, null),
        )
    }
}
