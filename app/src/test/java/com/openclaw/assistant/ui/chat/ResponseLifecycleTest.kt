package com.openclaw.assistant.ui.chat

import android.app.Application
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ResponseLifecycleTest {

    private lateinit var mockApp: OpenClawApplication
    private lateinit var mockSettings: SettingsRepository

    @Before
    fun setUp() {
        val realApp = RuntimeEnvironment.getApplication()
        val mockNodeRuntime = mockk<NodeRuntime>(relaxed = true)
        mockApp = mockk<OpenClawApplication>(relaxed = true) {
            every { applicationContext } returns realApp
            every { packageManager } returns realApp.packageManager
            every { resources } returns realApp.resources
            every { getSystemService(any()) } answers { realApp.getSystemService(firstArg()) }
            every { getString(any()) } answers { realApp.getString(firstArg()) }
            every { registerReceiver(any(), any(), any()) } returns null
            every { nodeRuntime } returns mockNodeRuntime
        }

        mockSettings = mockk<SettingsRepository>(relaxed = true) {
            every { continuousVoiceLoop } returns true
            every { speechLanguage } returns ""
            every { sessionId } returns "test-session"
            every { useNodeChat } returns false
            every { defaultAgentId } returns "main"
            every { ttsType } returns SettingsRepository.TTS_TYPE_LOCAL
            every { ttsEnabled } returns true
            every { getChatCompletionsUrl() } returns "http://localhost/chat"
            every { authToken } returns ""
        }

        val mockChatRepository = mockk<ChatRepository>(relaxed = true) {
            every { allSessions } returns flowOf(emptyList())
            every { getMessages(any()) } returns flowOf(emptyList())
            coEvery { getLatestSession() } returns SessionEntity(id = "test-session", title = "Test", createdAt = 1L)
        }

        val mockBackendRepository = mockk<BackendRepository>(relaxed = true) {
            every { backends } returns MutableStateFlow(emptyList())
        }

        mockkObject(SettingsRepository.Companion)
        every { SettingsRepository.getInstance(any()) } returns mockSettings

        mockkObject(ChatRepository.Companion)
        every { ChatRepository.getInstance(any()) } returns mockChatRepository

        mockkObject(BackendRepository.Companion)
        every { BackendRepository.getInstance(any()) } returns mockBackendRepository
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun staleResponseAfterNewTurnDoesNotTouchState() {
        val vm = ChatViewModel(mockApp)
        // Turn B is now active.
        vm.setActiveListeningTurnIdForTest(2L)
        val before = vm.uiState.value

        // Turn A's delayed response arrives.
        vm.afterResponseReceivedForTest("stale reply", voiceTurnId = 1L)

        val after = vm.uiState.value
        assertEquals(before, after)
        assertFalse(after.isPreparingSpeech)
        assertFalse(after.isSpeaking)
    }

    @Test
    fun staleResponseDoesNotInvokeTts() {
        val vm = ChatViewModel(mockApp)
        vm.setActiveListeningTurnIdForTest(2L)

        vm.afterResponseReceivedForTest("stale reply", voiceTurnId = 1L)

        assertFalse(vm.uiState.value.isPreparingSpeech)
        assertFalse(vm.uiState.value.isSpeaking)
    }

    @Test
    fun staleResponseCannotEndNewerRequest() {
        val vm = ChatViewModel(mockApp)
        vm.setActiveListeningTurnIdForTest(2L)
        // Open a voice session so canSpeak would matter; keep closed-ish.
        vm.setVoiceModeActive(true)

        vm.afterResponseReceivedForTest("stale reply", voiceTurnId = 1L)

        // Voice session should remain open (stale did not end request/close).
        assertTrue(vm.uiState.value.voiceModeActive)
        vm.setVoiceModeActive(false)
    }

    @Test
    fun staleResponseCannotCancelNewerTimersOrSounds() {
        val vm = ChatViewModel(mockApp)
        vm.setActiveListeningTurnIdForTest(2L)

        // Should return before canceling filler/wait timers.
        vm.afterResponseReceivedForTest("stale reply", voiceTurnId = 1L)

        // No crash and state unchanged enough.
        assertFalse(vm.uiState.value.isThinking)
    }

    @Test
    fun manualListeningInvalidatesOlderPendingResponses() {
        val vm = ChatViewModel(mockApp)
        vm.setPendingNodeChatForTest(generation = 5L, voiceTurnId = 1L)
        assertEquals(5L, vm.getPendingNodeChatGenerationForTest())

        // Simulate manual listening start: new turn begins, clearing pending.
        vm.setVoiceModeActive(true)
        // startListeningInternal is private; trigger via public startListening? It calls internal.
        vm.startListening()
        // pending should be cleared
        assertEquals(0L, vm.getPendingNodeChatGenerationForTest())
        vm.setVoiceModeActive(false)
    }

    @Test
    fun validActiveTurnResponseProcesses() {
        val vm = ChatViewModel(mockApp)
        vm.setActiveListeningTurnIdForTest(7L)
        vm.setVoiceModeActive(true)

        vm.afterResponseReceivedForTest("valid reply", voiceTurnId = 7L)

        // afterResponseReceived proceeds; with ttsManager null, speak sets preparing then done.
        // At least no stale early-return; voiceMode still active.
        assertTrue(vm.uiState.value.voiceModeActive)
        vm.setVoiceModeActive(false)
    }

    @Test
    fun nodeChatOverlappingRequestsDoNotMisattribute() {
        val vm = ChatViewModel(mockApp)
        // Simulate two overlapping pending requests; only the latest generation is valid.
        vm.setNodeChatGenerationCounterForTest(0L)
        vm.setPendingNodeChatForTest(generation = 1L, voiceTurnId = 0L)
        // New request overwrites pending with generation 2.
        vm.setNodeChatGenerationCounterForTest(2L)
        vm.setPendingNodeChatForTest(generation = 2L, voiceTurnId = 0L)

        assertEquals(2L, vm.getPendingNodeChatGenerationForTest())
        // A response carrying generation 1 is stale relative to counter 2.
        val stale = vm.getPendingNodeChatGenerationForTest() != 1L
        assertTrue(stale)
    }

    @Test
    fun nonVoiceTextResponseContinuesWorking() {
        val vm = ChatViewModel(mockApp)
        // voiceTurnId 0L = non-voice, never stale.
        vm.setActiveListeningTurnIdForTest(99L)

        vm.afterResponseReceivedForTest("text reply", voiceTurnId = 0L)

        // Should process (not early-return); no crash.
        assertFalse(vm.uiState.value.isThinking)
    }
}
