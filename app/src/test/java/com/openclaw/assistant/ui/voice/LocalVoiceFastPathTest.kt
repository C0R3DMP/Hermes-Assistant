package com.openclaw.assistant.ui.voice

import com.openclaw.assistant.data.repository.ChatRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalVoiceFastPathTest {

    /** Stands in for the network/LLM client; it must stay untouched on a hit. */
    private interface LlmClient {
        fun send(text: String)
    }

    /** Stands in for BridgeRegistry.byName(...).execute(...). */
    private interface CapabilityExecutor {
        suspend fun execute(name: String, arguments: JsonObject): JsonObject?
    }

    private val chatRepository = mockk<ChatRepository>(relaxed = true)
    private val llm = mockk<LlmClient>(relaxed = true)
    private val executor = mockk<CapabilityExecutor>()

    private val delivered = mutableListOf<String>()

    private fun dispatcher(capabilities: Set<String>) = LocalVoiceIntentDispatcher(
        availableCapabilities = { capabilities },
        executeCapability = { name, arguments -> executor.execute(name, arguments) },
        persistTurn = { text, isUser -> chatRepository.addMessage("session", text, isUser) },
        deliverReply = { reply -> delivered += reply },
        fallbackToLlm = { text -> llm.send(text) },
    )

    @Test
    fun fastPathRunsTheBridgeCapabilityAndNeverCallsTheLlm() = runTest {
        coEvery { executor.execute(any(), any()) } returns buildJsonObject {
            put("volume", 40)
            put("max", 100)
        }

        val outcome = dispatcher(setOf("audio.volume.get")).handle("what is the volume")

        assertEquals(LocalFastPathOutcome.HANDLED, outcome)
        coVerify(exactly = 1) { executor.execute("audio.volume.get", any()) }
        verify(exactly = 0) { llm.send(any()) }
        coVerify(exactly = 2) { chatRepository.addMessage("session", any(), any()) }
        assertEquals(1, delivered.size)
        assertTrue(delivered.first().contains("40"))
    }

    @Test
    fun arabicCommandRunsLocallyAndRepliesInArabic() = runTest {
        coEvery { executor.execute("audio.volume.set", any()) } returns buildJsonObject {
            put("ok", true)
            put("volume", 40)
        }

        val outcome = dispatcher(setOf("audio.volume.set")).handle("اضبط الصوت على 40")

        assertEquals(LocalFastPathOutcome.HANDLED, outcome)
        verify(exactly = 0) { llm.send(any()) }
        assertTrue("reply must be Arabic", delivered.first().any { it in '\u0600'..'\u06FF' })
    }

    @Test
    fun turkishCommandRunsLocally() = runTest {
        coEvery { executor.execute("media.next", any()) } returns buildJsonObject { put("ok", true) }

        val outcome = dispatcher(setOf("media.next")).handle("sonraki şarkı")

        assertEquals(LocalFastPathOutcome.HANDLED, outcome)
        verify(exactly = 0) { llm.send(any()) }
        assertTrue(delivered.first().contains("parça"))
    }

    @Test
    fun generalQuestionFallsBackToTheLlmWithoutTouchingTheBridge() = runTest {
        val outcome = dispatcher(setOf("audio.volume.get")).handle("how do I keep my battery healthy?")

        assertEquals(LocalFastPathOutcome.UNMATCHED, outcome)
        verify(exactly = 1) { llm.send("how do I keep my battery healthy?") }
        coVerify(exactly = 0) { executor.execute(any(), any()) }
        coVerify(exactly = 0) { chatRepository.addMessage(any(), any(), any()) }
        assertTrue(delivered.isEmpty())
    }

    @Test
    fun unknownCapabilityFallsBackToTheLlm() = runTest {
        val outcome = dispatcher(emptySet()).handle("where am i")

        assertEquals(LocalFastPathOutcome.UNMATCHED, outcome)
        verify(exactly = 1) { llm.send(any()) }
        coVerify(exactly = 0) { executor.execute(any(), any()) }
    }

    @Test
    fun failedBridgeCallFallsBackToTheLlm() = runTest {
        coEvery { executor.execute(any(), any()) } returns buildJsonObject { put("ok", false) }

        val outcome = dispatcher(setOf("media.play_pause")).handle("pause the music")

        assertEquals(LocalFastPathOutcome.FALLBACK, outcome)
        verify(exactly = 1) { llm.send("pause the music") }
        assertTrue(delivered.isEmpty())
        coVerify(exactly = 0) { chatRepository.addMessage(any(), any(), any()) }
    }

    @Test
    fun arabicVolumeQuestionStaysLocalWhenTheBridgeGroupsAreOff() = runTest {
        coEvery { executor.execute("audio.volume.get", any()) } returns buildJsonObject {
            put("volume", 55)
            put("max", 100)
        }
        // The bridge advertises nothing: every group is off, or the encrypted
        // settings failed to load. "كم مستوى الصوت" must still answer here.
        val capabilities = LocalVoiceAvailability.resolve(emptySet())

        val outcome = dispatcher(capabilities).handle("كم مستوى الصوت")

        assertEquals(LocalFastPathOutcome.HANDLED, outcome)
        verify(exactly = 0) { llm.send(any()) }
        assertTrue(delivered.first().contains("55"))
    }

    @Test
    fun speechVariantsOfTheVolumeQuestionNeverReachTheNetwork() = runTest {
        coEvery { executor.execute("audio.volume.get", any()) } returns buildJsonObject {
            put("volume", 30)
            put("max", 100)
        }
        val capabilities = LocalVoiceAvailability.resolve(emptySet())

        for (utterance in listOf("كام مستوى الصوت", "كم مستوي الصوت", "كم مستوى الصوت؟")) {
            val outcome = dispatcher(capabilities).handle(utterance)
            assertEquals(utterance, LocalFastPathOutcome.HANDLED, outcome)
        }

        verify(exactly = 0) { llm.send(any()) }
    }

    @Test
    fun thrownBridgeErrorFallsBackToTheLlm() = runTest {
        coEvery { executor.execute(any(), any()) } throws IllegalStateException("bridge down")

        val outcome = dispatcher(setOf("wifi.status")).handle("is wifi on")

        assertEquals(LocalFastPathOutcome.FALLBACK, outcome)
        verify(exactly = 1) { llm.send(any()) }
        assertTrue(delivered.isEmpty())
    }
}
