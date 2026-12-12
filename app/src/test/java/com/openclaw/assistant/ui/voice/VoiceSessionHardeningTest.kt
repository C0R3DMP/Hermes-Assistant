package com.openclaw.assistant.ui.voice

import android.app.Application
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.speech.VoiceLanguage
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VoiceSessionHardeningTest {

    private var storedContinuousVoiceLoop: Boolean = true
    private var storedSpeechLanguage: String = ""
    private var storedSessionId: String = "test-session"

    private lateinit var mockApp: OpenClawApplication
    private lateinit var mockSettings: SettingsRepository

    @Before
    fun setUp() {
        storedContinuousVoiceLoop = true
        storedSpeechLanguage = ""
        storedSessionId = "test-session"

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
            every { continuousVoiceLoop } answers { storedContinuousVoiceLoop }
            every { continuousVoiceLoop = any() } answers { storedContinuousVoiceLoop = firstArg() }
            every { speechLanguage } answers { storedSpeechLanguage }
            every { speechLanguage = any() } answers { storedSpeechLanguage = firstArg() }
            every { sessionId } answers { storedSessionId }
            every { sessionId = any() } answers { storedSessionId = firstArg() }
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
                createdAt = 1L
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
    fun chatViewModelInitializesContinuousLoopFromSettings() {
        storedContinuousVoiceLoop = false
        storedSpeechLanguage = "tr-TR"

        val vm = ChatViewModel(mockApp)
        assertFalse(vm.uiState.value.continuousVoiceLoop)
        assertEquals("tr-TR", vm.uiState.value.voiceLanguage)
    }

    @Test
    fun setVoiceLanguageKeepsMicMutedWhenVoiceModeIsMuted() {
        storedSpeechLanguage = ""

        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        vm.muteVoiceMic()
        assertTrue(vm.uiState.value.isVoiceMicMuted)

        vm.setVoiceLanguage("en-US")

        assertTrue("changing language while muted must keep mic muted", vm.uiState.value.isVoiceMicMuted)
        assertFalse("changing language while muted must not start listening", vm.uiState.value.isListening)
        assertEquals("en-US", vm.uiState.value.voiceLanguage)
        assertEquals("en-US", storedSpeechLanguage)

        vm.setVoiceModeActive(false)
    }

    @Test
    fun voiceSessionGuardIsolatesOverlaySessionAndBlocksStaleCallbacks() {
        val guard = VoiceSessionGuard()
        val firstSession = guard.open()
        val firstRequest = guard.beginRequest(fromVoiceMode = true)
        assertTrue(guard.canSpeak(firstRequest))

        val closeResult = guard.close()
        assertTrue(closeResult.cancelVoiceRequest)
        assertFalse(guard.canSpeak(firstRequest))
        assertFalse(guard.isCurrent(firstSession))

        val secondSession = guard.open()
        assertTrue(guard.isCurrent(secondSession))
        assertFalse(guard.isCurrent(firstSession))
        assertFalse(guard.canSpeak(firstRequest))
    }

    @Test
    fun voiceLanguageDetectionDistinguishesArabicAndLatinForRtlLayout() {
        assertEquals(VoiceLanguage.SpokenLanguage.ARABIC, VoiceLanguage.detect("مرحبا كيف حالك"))
        assertEquals(VoiceLanguage.SpokenLanguage.ENGLISH, VoiceLanguage.detect("How are you"))
        assertEquals(VoiceLanguage.SpokenLanguage.TURKISH, VoiceLanguage.detect("Merhaba nasılsın"))
    }
}
