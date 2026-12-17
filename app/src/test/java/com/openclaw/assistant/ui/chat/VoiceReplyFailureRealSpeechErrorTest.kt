package com.openclaw.assistant.ui.chat

import android.app.Application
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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
 * A14 integration through the real ChatViewModel speech listener.
 *
 * The recognizer error comes from the real SpeechRecognizerManager callback
 * flow, driven by Robolectric's SpeechRecognizer shadow. No pause is injected
 * with a test hook.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceReplyFailureRealSpeechErrorTest {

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

    private fun installSuspendedTts(): Channel<TTSState> {
        val channel = Channel<TTSState>(Channel.UNLIMITED)
        val tts = mockk<TTSManager>(relaxed = true) {
            every { isReady() } returns true
            every { speakWithProgress(any()) } returns channel.receiveAsFlow()
        }
        vm.setTtsManagerForTest(tts)
        return channel
    }

    /** Advances the test clock in small steps until a new recognizer exists. */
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
        // SpeechRecognizer.setRecognitionListener posts the listener to the
        // platform main looper before the shadow can deliver recognizer errors.
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "the real SpeechRecognizerManager must create a new platform recognizer within ${timeoutMs}ms",
            hasNewRecognizer(),
        )
    }

    /**
     * Starts listening through the real public entry point. The ViewModel
     * listener delays briefly before SpeechRecognizerManager opens the real
     * recognizer, so advance the test clock within a bound to let that happen.
     */
    private fun startListeningAndCreateRecognizer(): Long {
        val previousRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        vm.startListening()
        val turnId = vm.getActiveListeningTurnIdForTest()
        assertTrue("a real listening turn must start", turnId > 0L)
        awaitRecognizerCreation(previousRecognizer)
        return turnId
    }

    private fun triggerRecognizerError(code: Int) {
        val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull(recognizer)
        shadowOf(recognizer).triggerOnError(code)
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()
    }

    private fun beginSpeaking(turnId: Long, channel: Channel<TTSState>): SpeechRecognizer? {
        vm.speakForTest("reply", turnId)
        assertTrue(channel.trySend(TTSState.Speaking).isSuccess)
        dispatcher.scheduler.runCurrent()
        assertTrue("the assistant must be busy while TTS is speaking", vm.uiState.value.isSpeaking)
        return ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    }

    @Test
    fun realSpeechErrorPausesTheTurnAndEligibleTtsFailureConsumesThePauseWithoutRestart() {
        val ttsEvents = installSuspendedTts()
        val turnId = startListeningAndCreateRecognizer()
        val recognizerBeforeError = beginSpeaking(turnId, ttsEvents)
        assertEquals(
            "the open Voice Mode session must not be PROCESSING before the real SpeechResult.Error",
            VoiceSessionGuard.State.STARTING,
            vm.voiceSessionState(),
        )

        triggerRecognizerError(SpeechRecognizer.ERROR_NO_MATCH)

        assertTrue(
            "the real SpeechResult.Error must pause the busy turn for the reply",
            vm.isPausedForReplyForTest(),
        )
        assertFalse(vm.isResumeClaimedForTest())
        assertFalse(vm.uiState.value.isListening)
        assertEquals(turnId, vm.getActiveListeningTurnIdForTest())
        assertEquals(
            "the real SpeechResult.Error must mark the Voice Mode session processing before TTS fails",
            VoiceSessionGuard.State.PROCESSING,
            vm.voiceSessionState(),
        )

        assertTrue(ttsEvents.trySend(TTSState.Error("TTS failed")).isSuccess)
        ttsEvents.close()
        dispatcher.scheduler.runCurrent()

        assertFalse("the eligible pause must be consumed after the TTS failure", vm.isPausedForReplyForTest())
        assertTrue("the failure path must claim the resume exactly once", vm.isResumeClaimedForTest())
        assertFalse("the failure path must not reopen the microphone", vm.uiState.value.isListening)
        assertEquals("the failure path must not start a new turn", turnId, vm.getActiveListeningTurnIdForTest())
        assertSame(
            "the failure path must not create a new recognizer",
            recognizerBeforeError,
            ShadowSpeechRecognizer.getLatestSpeechRecognizer(),
        )
    }

    @Test
    fun staleTtsFailureCannotConsumeANewerTurnsRealSpeechErrorPause() {
        val oldTtsEvents = installSuspendedTts()
        val oldTurn = startListeningAndCreateRecognizer()
        beginSpeaking(oldTurn, oldTtsEvents)

        // Turn 1 pauses on a real recognizer error.
        triggerRecognizerError(SpeechRecognizer.ERROR_NO_MATCH)
        assertTrue(vm.isPausedForReplyForTest())
        assertEquals(oldTurn, vm.getActiveListeningTurnIdForTest())

        // Turn 2 starts while turn 1's TTS job is still speaking.
        val newTurn = startListeningAndCreateRecognizer()
        assertTrue(newTurn > oldTurn)
        triggerRecognizerError(SpeechRecognizer.ERROR_NO_MATCH)
        assertTrue(
            "turn 2 must have its own real pending pause",
            vm.isPausedForReplyForTest(),
        )
        assertFalse(vm.isResumeClaimedForTest())
        assertEquals(newTurn, vm.getActiveListeningTurnIdForTest())
        assertEquals(
            "the newer real SpeechResult.Error must also mark the session processing",
            VoiceSessionGuard.State.PROCESSING,
            vm.voiceSessionState(),
        )

        // The old turn's TTS now fails late.
        assertTrue(oldTtsEvents.trySend(TTSState.Error("late old TTS failure")).isSuccess)
        oldTtsEvents.close()
        dispatcher.scheduler.runCurrent()

        assertEquals("the newer turn must stay active", newTurn, vm.getActiveListeningTurnIdForTest())
        assertTrue(
            "the stale failure must not consume the newer turn's pause",
            vm.isPausedForReplyForTest(),
        )
        assertFalse("the stale failure must not claim any resume", vm.isResumeClaimedForTest())
        assertFalse(vm.uiState.value.isListening)

        assertTrue("the newer turn still owns its one claim", vm.claimListeningResumeForTest(newTurn))
        assertFalse(vm.claimListeningResumeForTest(newTurn))
    }
}
