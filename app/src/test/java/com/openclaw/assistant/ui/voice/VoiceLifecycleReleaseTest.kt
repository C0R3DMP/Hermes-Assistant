package com.openclaw.assistant.ui.voice

import android.app.Application
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.ui.chat.ChatViewModel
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

/**
 * Voice Mode close paths at the ViewModel level.
 *
 * These tests prove the session state and the microphone flag after X, after a
 * repeated close and after the host Activity is destroyed. The platform
 * recognizer itself is not started here, so hardware verification is still
 * required for the privacy indicator (see docs/voice-mode-qa.md).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VoiceLifecycleReleaseTest {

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
        }

        val mockChatRepository = mockk<ChatRepository>(relaxed = true) {
            every { allSessions } returns flowOf(emptyList())
            every { getMessages(any()) } returns flowOf(emptyList())
            coEvery { getLatestSession() } returns SessionEntity(
                id = "test-session",
                title = "Test",
                createdAt = 1L,
            )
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
    fun pressingXClosesTheSessionAndStopsTheMicrophone() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        assertTrue(vm.uiState.value.voiceModeActive)

        // The X button calls onVoiceModeChanged(false).
        vm.setVoiceModeActive(false)

        assertEquals(VoiceSessionGuard.State.CLOSED, vm.voiceSessionState())
        assertFalse(vm.uiState.value.voiceModeActive)
        assertFalse("the microphone must not report listening", vm.uiState.value.isListening)
        assertFalse(vm.isVoiceSessionActive())
    }

    @Test
    fun repeatedCloseDoesNotReleaseOrReopenTheSession() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)

        vm.setVoiceModeActive(false)
        vm.setVoiceModeActive(false)
        vm.stopListening()

        assertEquals(VoiceSessionGuard.State.CLOSED, vm.voiceSessionState())
        assertFalse(vm.uiState.value.isListening)
    }

    @Test
    fun lateRestartCannotWakeAClosedSession() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        vm.setVoiceModeActive(false)
        val generationAfterClose = vm.voiceSessionState()

        // A queued restart (TTS resume, language switch, retry) fires late.
        vm.restartVoiceListening()

        assertEquals(generationAfterClose, vm.voiceSessionState())
        assertFalse("a closed session stays closed", vm.uiState.value.isListening)
    }

    @Test
    fun activityDestroyReleasesTheVoiceSession() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)

        vm.onHostDestroyed()

        assertEquals(VoiceSessionGuard.State.CLOSED, vm.voiceSessionState())
        assertFalse(vm.uiState.value.voiceModeActive)
        assertFalse(vm.uiState.value.isListening)
    }

    @Test
    fun newExplicitSessionAfterCloseWorks() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        vm.setVoiceModeActive(false)

        vm.setVoiceModeActive(true)

        assertEquals(VoiceSessionGuard.State.STARTING, vm.voiceSessionState())
        assertTrue(vm.uiState.value.voiceModeActive)
    }

    @Test
    fun languageSwitchAfterCloseDoesNotStartTheMicrophone() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        vm.setVoiceModeActive(false)

        vm.setVoiceLanguage("ar-SA")

        assertEquals(VoiceSessionGuard.State.CLOSED, vm.voiceSessionState())
        assertFalse(vm.uiState.value.isListening)
    }
}
