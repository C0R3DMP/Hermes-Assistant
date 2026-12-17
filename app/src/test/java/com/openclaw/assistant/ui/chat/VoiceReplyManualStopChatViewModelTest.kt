package com.openclaw.assistant.ui.chat

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.speech.TTSManager
import com.openclaw.assistant.speech.TTSState
import com.openclaw.assistant.ui.voice.VoiceSessionGuard
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * A14 Gap A: the real ChatViewModel.stopSpeaking() path.
 *
 * Mocked: OpenClawApplication (delegates context/resources to the Robolectric
 * Application), SettingsRepository, ChatRepository, BackendRepository,
 * NodeRuntime and TTSManager. The TTS flow is a suspended Channel.
 *
 * Real: ChatViewModel, VoiceSessionGuard, VoiceTurnResumeGate,
 * ContinuousVoicePolicy, SpeechRecognizerManager and the Robolectric
 * SpeechRecognizer shadow. The shadow creates the platform recognizer but
 * delivers no real audio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceReplyManualStopChatViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var realApp: Application
    private lateinit var mockApp: OpenClawApplication
    private lateinit var mockSettings: SettingsRepository
    private lateinit var vm: ChatViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowSpeechRecognizer.reset()

        realApp = RuntimeEnvironment.getApplication()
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

        vm = ChatViewModel(mockApp)
        vm.attachSpeechContext(realApp)
        vm.setVoiceModeActive(true)
    }

    @After
    fun tearDown() {
        vm.setVoiceModeActive(false)
        ShadowSpeechRecognizer.reset()
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun awaitRecognizerCreation(
        previous: SpeechRecognizer?,
        timeoutMs: Long = 5_000L,
    ) {
        fun hasNewRecognizer(): Boolean {
            val latest = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            return latest != null && latest !== previous
        }
        val stepMs = 50L
        var elapsed = 0L
        while (!hasNewRecognizer() && elapsed < timeoutMs) {
            dispatcher.scheduler.advanceTimeBy(stepMs)
            dispatcher.scheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
            elapsed += stepMs
        }
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "the real SpeechRecognizerManager must create a new platform recognizer within ${timeoutMs}ms",
            hasNewRecognizer(),
        )
    }

    private fun triggerRecognizerReady() {
        val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull(recognizer)
        shadowOf(recognizer).triggerOnReadyForSpeech(Bundle())
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()
    }

    @Test
    fun stopSpeakingCancelsSpeechReopensListeningAndIgnoresLateTtsFailure() {
        val ttsEvents = Channel<TTSState>(Channel.UNLIMITED)
        var speechFlowCompleted = false
        val tts = mockk<TTSManager>(relaxed = true) {
            every { isReady() } returns true
            every { speakWithProgress(any()) } returns
                ttsEvents.receiveAsFlow().onCompletion { speechFlowCompleted = true }
        }
        vm.setTtsManagerForTest(tts)

        val previousRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        vm.startListening()
        val turnId = vm.getActiveListeningTurnIdForTest()
        assertTrue("a real listening turn must start", turnId > 0L)
        awaitRecognizerCreation(previousRecognizer)
        val recognizerBeforeSpeech = ShadowSpeechRecognizer.getLatestSpeechRecognizer()

        vm.speakForTest("reply", turnId)
        assertTrue(ttsEvents.trySend(TTSState.Speaking).isSuccess)
        dispatcher.scheduler.runCurrent()
        assertTrue("TTS speaking must set the speaking state", vm.uiState.value.isSpeaking)
        assertFalse(vm.uiState.value.isPreparingSpeech)

        vm.stopSpeaking()
        dispatcher.scheduler.runCurrent()

        verify(atLeast = 1) { tts.stop() }
        assertTrue("stopSpeaking must cancel the speaking job", speechFlowCompleted)
        assertFalse("stopSpeaking must clear the speaking state", vm.uiState.value.isSpeaking)
        assertFalse("stopSpeaking must clear the preparing state", vm.uiState.value.isPreparingSpeech)

        val restartedTurn = vm.getActiveListeningTurnIdForTest()
        assertTrue("stopSpeaking must start a new listening turn", restartedTurn > turnId)
        assertFalse("the restarted turn must not inherit a pending pause", vm.isPausedForReplyForTest())
        assertFalse("the restarted turn must not inherit a resume claim", vm.isResumeClaimedForTest())

        awaitRecognizerCreation(recognizerBeforeSpeech)
        triggerRecognizerReady()
        assertTrue("the continuous loop must reopen the microphone", vm.uiState.value.isListening)
        assertEquals(
            "the restarted capture must mark the open session as listening",
            VoiceSessionGuard.State.LISTENING,
            vm.voiceSessionState(),
        )
        assertNull("manual stop must not show an error", vm.uiState.value.error)

        assertTrue(ttsEvents.trySend(TTSState.Error("late TTS failure")).isSuccess)
        ttsEvents.close()
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()

        assertNull(
            "a late TTS failure after stopSpeaking must not show an error",
            vm.uiState.value.error,
        )
        assertFalse(vm.uiState.value.isSpeaking)
        assertTrue(
            "a late TTS failure must not stop the restarted microphone",
            vm.uiState.value.isListening,
        )
        assertEquals(
            VoiceSessionGuard.State.LISTENING,
            vm.voiceSessionState(),
        )
    }
}
