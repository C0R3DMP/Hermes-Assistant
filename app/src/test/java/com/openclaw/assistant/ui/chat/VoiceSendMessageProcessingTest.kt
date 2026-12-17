package com.openclaw.assistant.ui.chat

import android.app.Application
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.ui.voice.VoiceSessionGuard
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A14 Gap B: ChatViewModel.sendMessage() marks the open Voice Mode session
 * PROCESSING when the message comes from voice mode.
 *
 * Mocked: OpenClawApplication (delegates context/resources to the Robolectric
 * Application), SettingsRepository, ChatRepository, BackendRepository and
 * NodeRuntime. Real: ChatViewModel, VoiceSessionGuard and VoiceTurnResumeGate.
 * StandardTestDispatcher keeps the launched fast-path/backend work queued so
 * the assertion observes only the synchronous ownership and markProcessing code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSendMessageProcessingTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var mockApp: OpenClawApplication
    private lateinit var mockSettings: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)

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
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun voiceModeSendMessageMarksSessionProcessing() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        val turnId = vm.beginListeningTurnForTest()
        assertTrue("the listening turn must exist", turnId > 0L)
        assertEquals(VoiceSessionGuard.State.STARTING, vm.voiceSessionState())

        // A pending attachment takes the backend branch synchronously; the call
        // still comes from voice mode and must mark the session processing.
        vm.addAttachments(
            listOf(PendingFileAttachment("id-1", "note.txt", "text/plain", "aGVsbG8=")),
        )
        vm.sendMessage("hello")

        assertEquals(
            "a voice message in an open Voice Mode session must mark it PROCESSING",
            VoiceSessionGuard.State.PROCESSING,
            vm.voiceSessionState(),
        )

        vm.cancelActiveRequest()
        vm.setVoiceModeActive(false)
    }
}
