package com.openclaw.assistant.ui.chat

import android.app.Application
import com.openclaw.assistant.OpenClawApplication
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.local.entity.SessionEntity
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.node.NodeRuntime
import com.openclaw.assistant.speech.TTSManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
 * A14 regression at the real ChatViewModel speak path.
 *
 * The TTS mock throws from isReady(), before the normal policy assignment in
 * speak(). The recovery path must still release an eligible pending pause,
 * must never open the microphone, and must keep manual stop, mute, stale-turn,
 * cancellation and duplicate-completion rules intact.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceReplyFailureResumeTest {

    private val dispatcher = UnconfinedTestDispatcher()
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

    private fun viewModelWithPausedTurn(tts: TTSManager): Pair<ChatViewModel, Long> {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        vm.setTtsManagerForTest(tts)
        val turnId = vm.beginListeningTurnForTest()
        assertTrue(vm.pauseForReplyForTest(turnId))
        assertTrue("the turn must start with a pending pause", vm.isPausedForReplyForTest())
        return vm to turnId
    }

    private fun failingTts(error: Throwable): TTSManager = mockk<TTSManager>(relaxed = true) {
        every { stop() } returns Unit
        every { isReady() } throws error
    }

    @Test
    fun exceptionBeforePolicyAssignmentConsumesTheEligiblePendingPause() {
        val (vm, turnId) = viewModelWithPausedTurn(failingTts(IllegalStateException("TTS init failed")))
        val activeBefore = vm.getActiveListeningTurnIdForTest()

        vm.speakForTest("reply", turnId)

        assertFalse("the eligible pending pause must not stay stuck", vm.isPausedForReplyForTest())
        assertTrue("the failure recovery consumed the pause exactly once", vm.isResumeClaimedForTest())
        assertEquals("the failure path must not start a new listening turn", activeBefore, vm.getActiveListeningTurnIdForTest())
        assertFalse("the failure path must not reopen the microphone", vm.uiState.value.isListening)
        assertFalse(vm.uiState.value.isSpeaking)
        vm.setVoiceModeActive(false)
    }

    @Test
    fun mutedSessionDoesNotClaimThePendingPause() {
        val (vm, turnId) = viewModelWithPausedTurn(failingTts(IllegalStateException("TTS init failed")))
        vm.muteVoiceMic()
        assertTrue(vm.uiState.value.isVoiceMicMuted)
        assertTrue("mute must leave the gate untouched", vm.isPausedForReplyForTest())

        vm.speakForTest("reply", turnId)

        assertTrue("a muted session must not claim the resume", vm.isPausedForReplyForTest())
        assertFalse(vm.isResumeClaimedForTest())
        assertTrue(vm.uiState.value.isVoiceMicMuted)
        assertFalse(vm.uiState.value.isListening)
        vm.setVoiceModeActive(false)
    }

    @Test
    fun manuallyStoppedSessionDoesNotClaimThePendingPause() {
        val (vm, turnId) = viewModelWithPausedTurn(failingTts(IllegalStateException("TTS init failed")))
        vm.stopListening()
        assertTrue("manual stop must leave the gate untouched", vm.isPausedForReplyForTest())

        vm.speakForTest("reply", turnId)

        assertTrue("a manually stopped session must not claim the resume", vm.isPausedForReplyForTest())
        assertFalse(vm.isResumeClaimedForTest())
        assertFalse("manual stop must not be overridden by failure recovery", vm.uiState.value.isListening)
        vm.setVoiceModeActive(false)
    }

    @Test
    fun staleTurnFailureDoesNotConsumeTheNewerTurnsPause() {
        val vm = ChatViewModel(mockApp)
        vm.setVoiceModeActive(true)
        val oldTurn = vm.beginListeningTurnForTest()
        assertTrue(vm.pauseForReplyForTest(oldTurn))

        var newerTurn = 0L
        val tts = mockk<TTSManager>(relaxed = true) {
            every { stop() } returns Unit
            every { isReady() } answers {
                newerTurn = vm.beginListeningTurnForTest()
                assertTrue(vm.pauseForReplyForTest(newerTurn))
                throw IllegalStateException("late TTS failure from old turn")
            }
        }
        vm.setTtsManagerForTest(tts)

        vm.speakForTest("old reply", oldTurn)

        assertEquals("the newer turn is still active", newerTurn, vm.getActiveListeningTurnIdForTest())
        assertTrue("the stale turn must not consume the newer turn's pause", vm.isPausedForReplyForTest())
        assertFalse(vm.isResumeClaimedForTest())
        assertFalse(vm.uiState.value.isListening)
        assertTrue(
            "the newer turn still owns its one claim",
            vm.claimListeningResumeForTest(newerTurn),
        )
        assertFalse(vm.claimListeningResumeForTest(newerTurn))
        vm.setVoiceModeActive(false)
    }

    @Test
    fun cancellationExceptionDoesNotClaimThePendingPause() {
        val (vm, turnId) = viewModelWithPausedTurn(
            failingTts(CancellationException("speech request cancelled")),
        )
        val activeBefore = vm.getActiveListeningTurnIdForTest()

        vm.speakForTest("reply", turnId)

        assertTrue("cancellation must not claim the resume", vm.isPausedForReplyForTest())
        assertFalse(vm.isResumeClaimedForTest())
        assertFalse(vm.uiState.value.isListening)
        assertEquals(activeBefore, vm.getActiveListeningTurnIdForTest())
        vm.setVoiceModeActive(false)
    }

    @Test
    fun duplicateCompletionCannotClaimTwice() {
        val (vm, turnId) = viewModelWithPausedTurn(failingTts(IllegalStateException("TTS init failed")))
        val activeBefore = vm.getActiveListeningTurnIdForTest()

        vm.speakForTest("first completion", turnId)
        assertFalse(vm.isPausedForReplyForTest())
        assertTrue(vm.isResumeClaimedForTest())

        vm.speakForTest("duplicate completion", turnId)

        assertTrue("the turn keeps exactly one claim", vm.isResumeClaimedForTest())
        assertFalse("a duplicate completion must be rejected", vm.claimListeningResumeForTest(turnId))
        assertFalse("a duplicate completion must not reopen the microphone", vm.uiState.value.isListening)
        assertEquals(activeBefore, vm.getActiveListeningTurnIdForTest())
        vm.setVoiceModeActive(false)
    }

    @Test
    fun cleanupExceptionAfterOriginalTtsFailureStillClaimsTheEligiblePauseExactlyOnce() {
        val events = mutableListOf<String>()
        val original = IllegalStateException("original TTS failure")
        val cleanup = IllegalStateException("TTS stop failure during cleanup")
        var stopCalls = 0
        val tts = mockk<TTSManager>(relaxed = true) {
            every { isReady() } answers {
                events += "isReady"
                throw original
            }
            every { stop() } answers {
                events += "stop"
                stopCalls++
                // The first stop is the superseded-speech cleanup before the
                // original failure. The second stop is A14 error cleanup.
                if (stopCalls == 2) throw cleanup else Unit
            }
        }
        val (vm, turnId) = viewModelWithPausedTurn(tts)
        val activeBefore = vm.getActiveListeningTurnIdForTest()

        vm.speakForTest("reply", turnId)

        assertEquals(
            "the original isReady failure stays the reason for recovery; cleanup stop runs after it",
            listOf("stop", "isReady", "stop"),
            events,
        )
        assertFalse("the eligible pending pause must not stay stuck", vm.isPausedForReplyForTest())
        assertTrue("the failure recovery must still claim the pause", vm.isResumeClaimedForTest())
        assertFalse("a cleanup exception must not reopen the microphone", vm.uiState.value.isListening)
        assertFalse("cleanup failure must not leave speech in progress", vm.uiState.value.isSpeaking)
        assertEquals(activeBefore, vm.getActiveListeningTurnIdForTest())
        assertFalse("the turn must keep exactly one claim after cleanup failure", vm.claimListeningResumeForTest(turnId))
        vm.setVoiceModeActive(false)
    }
}
