package com.openclaw.assistant.service

import android.app.Application
import android.media.ToneGenerator
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.compose.runtime.MutableState
import com.openclaw.assistant.R
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.speech.SpeechRecognizerManager
import com.openclaw.assistant.speech.SpeechResult
import com.openclaw.assistant.speech.TTSManager
import com.openclaw.assistant.speech.TTSState
import com.openclaw.assistant.speech.VoiceCuePlayer
import com.openclaw.assistant.ui.voice.VoiceSessionGuard
import com.openclaw.assistant.ui.voice.VoiceTurnResumeGate
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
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
 * A14 failure branches at the real OpenClawSession.speakResponse method.
 *
 * A14 added recovery to the TTS-returned-failure and TTS-thrown-exception
 * branches. The session has no public test seam for its private TTS, speech
 * manager or turn state, so the test injects those dependencies through their
 * existing private fields and invokes the existing method. It does not replace
 * the production flow with a test copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OpenClawSessionA14FailureTest {

    private enum class FailureMode {
        RETURNED_ERROR,
        THROWN_EXCEPTION,
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var realApp: Application
    private lateinit var session: OpenClawSession
    private lateinit var speechManager: SpeechRecognizerManager
    private lateinit var mockSettings: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowSpeechRecognizer.reset()

        realApp = RuntimeEnvironment.getApplication()
        mockSettings = mockk<SettingsRepository>(relaxed = true) {
            every { continuousVoiceLoop } returns true
            every { ttsEnabled } returns true
            every { ttsBargeInEnabled } returns false
            every { continuousMode } returns false
            every { fillerPhrasesEnabled } returns false
            every { speechLanguage } returns ""
            every { speechSilenceTimeout } returns 2500L
        }
        val mockChatRepository = mockk<ChatRepository>(relaxed = true)

        mockkObject(SettingsRepository.Companion)
        every { SettingsRepository.getInstance(any()) } returns mockSettings

        mockkObject(ChatRepository.Companion)
        every { ChatRepository.getInstance(any()) } returns mockChatRepository

        speechManager = mockk<SpeechRecognizerManager>(relaxed = true)
        session = OpenClawSession(realApp)
        setField("speechManager", speechManager)
    }

    @After
    fun tearDown() {
        runCatching { (field("scope") as CoroutineScope).cancel() }
        runCatching { speechManager.destroy() }
        runCatching { (field("voiceCues") as VoiceCuePlayer).release() }
        runCatching { (field("toneGenerator") as ToneGenerator).release() }
        ShadowSpeechRecognizer.reset()
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun field(name: String): Any? {
        val field = OpenClawSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(session)
    }

    private fun setField(name: String, value: Any?) {
        val field = OpenClawSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun voiceSession(): VoiceSessionGuard = field("voiceSession") as VoiceSessionGuard

    private fun resumeGate(): VoiceTurnResumeGate = field("voiceTurnResumeGate") as VoiceTurnResumeGate

    private fun activeTurnId(): Long = field("activeListeningTurnId") as Long

    private fun currentState(): MutableState<AssistantState> =
        @Suppress("UNCHECKED_CAST")
        (field("currentState") as MutableState<AssistantState>)

    private fun errorMessageState(): MutableState<String?> =
        @Suppress("UNCHECKED_CAST")
        (field("errorMessage") as MutableState<String?>)

    private fun mutedState(): MutableState<Boolean> =
        @Suppress("UNCHECKED_CAST")
        (field("isVoiceMicMuted") as MutableState<Boolean>)

    private fun assertSpeechErrorState() {
        assertEquals(AssistantState.ERROR, currentState().value)
        assertEquals(
            "the failure must set the general speech error message",
            realApp.getString(R.string.error_speech_general),
            errorMessageState().value,
        )
    }

    private fun invokeSpeakResponse(text: String, turnId: Long) {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "speakResponse" && candidate.parameterTypes.size == 2
        }
        method.isAccessible = true
        method.invoke(session, text, turnId)
    }

    private fun invokeStopSpeaking() {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "stopSpeaking" && candidate.parameterTypes.isEmpty()
        }
        method.isAccessible = true
        method.invoke(session)
    }

    private fun invokeStartListening() {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "startListening" &&
                candidate.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType))
        }
        method.isAccessible = true
        method.invoke(session, 50L)
    }

    /** Advances the test clock in small steps until [condition] is true. */
    private fun advanceUntil(
        message: String,
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        val stepMs = 50L
        var elapsed = 0L
        while (!condition() && elapsed < timeoutMs) {
            dispatcher.scheduler.advanceTimeBy(stepMs)
            dispatcher.scheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
            elapsed += stepMs
        }
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()
        assertTrue("$message within ${timeoutMs}ms", condition())
    }

    /** Opens an owned session/turn and puts its resume gate in the pending pause state. */
    private fun preparePendingPause(): Long {
        val token = voiceSession().open()
        setField("activeVoiceToken", token)
        val gate = resumeGate()
        val turnId = gate.beginTurn()
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turnId, keepLoop = true),
        )
        setField("activeListeningTurnId", turnId)
        return turnId
    }

    private fun immediateTts(mode: FailureMode): TTSManager = mockk(relaxed = true) {
        every { speakWithProgress(any()) } answers {
            when (mode) {
                FailureMode.RETURNED_ERROR -> flowOf(TTSState.Error("TTS failed"))
                FailureMode.THROWN_EXCEPTION -> throw IllegalStateException("TTS threw")
            }
        }
    }

    private fun suspendedTts(): Pair<TTSManager, Channel<TTSState>> {
        val channel = Channel<TTSState>(Channel.UNLIMITED)
        val tts = mockk<TTSManager>(relaxed = true) {
            every { speakWithProgress(any()) } returns channel.receiveAsFlow()
        }
        return tts to channel
    }

    private fun completeSuspended(mode: FailureMode, channel: Channel<TTSState>) {
        when (mode) {
            FailureMode.RETURNED_ERROR -> {
                assertTrue(channel.trySend(TTSState.Error("TTS failed")).isSuccess)
                channel.close()
            }
            FailureMode.THROWN_EXCEPTION -> channel.close(IllegalStateException("TTS threw"))
        }
        dispatcher.scheduler.runCurrent()
    }

    private fun assertEligibleFailureClaimedOnce(turnId: Long) {
        val gate = resumeGate()
        assertFalse("the eligible pending pause must not stay stuck", gate.isPausedForReply())
        assertTrue("the failure branch must claim the one resume", gate.isResumeClaimed())
        assertEquals("the failure branch must not start a new turn", turnId, activeTurnId())
        assertSpeechErrorState()
        verify(exactly = 0) { speechManager.startListening(any(), any()) }
        assertFalse("the failure branch must not open the microphone", voiceSession().state == VoiceSessionGuard.State.LISTENING)
    }

    private fun assertPendingPauseKeptAndNoMicStart(turnId: Long) {
        val gate = resumeGate()
        assertTrue("the pending pause must remain unclaimed", gate.isPausedForReply())
        assertFalse("the rejected failure must not claim the resume", gate.isResumeClaimed())
        assertEquals("the ownership must not change", turnId, activeTurnId())
        verify(exactly = 0) { speechManager.startListening(any(), any()) }
    }

    @Test
    fun ttsReturnedFailureClaimsCurrentOwnedTurnOnceWithoutMicRestart() {
        val turnId = preparePendingPause()
        setField("ttsManager", immediateTts(FailureMode.RETURNED_ERROR))

        invokeSpeakResponse("reply", turnId)

        assertEligibleFailureClaimedOnce(turnId)
        assertFalse("a duplicate failure must not claim again", resumeGate().onReplyFinished(turnId))
    }

    @Test
    fun ttsThrownExceptionClaimsCurrentOwnedTurnOnceWithoutMicRestart() {
        val turnId = preparePendingPause()
        setField("ttsManager", immediateTts(FailureMode.THROWN_EXCEPTION))

        invokeSpeakResponse("reply", turnId)

        assertEligibleFailureClaimedOnce(turnId)
        assertFalse("a duplicate failure must not claim again", resumeGate().onReplyFinished(turnId))
    }

    private fun assertStaleTurnFailureKeepsNewerPause(mode: FailureMode) {
        val (tts, channel) = suspendedTts()
        setField("ttsManager", tts)
        val oldTurn = preparePendingPause()
        invokeSpeakResponse("old reply", oldTurn)

        val gate = resumeGate()
        val newTurn = gate.beginTurn()
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(newTurn, keepLoop = true),
        )
        setField("activeListeningTurnId", newTurn)

        completeSuspended(mode, channel)

        assertPendingPauseKeptAndNoMicStart(newTurn)
        assertSpeechErrorState()
        assertTrue("the newer turn still owns its one claim", gate.onReplyFinished(newTurn))
        assertFalse(gate.onReplyFinished(newTurn))
    }

    @Test
    fun ttsReturnedFailureForStaleTurnDoesNotConsumeNewerTurnsPause() {
        assertStaleTurnFailureKeepsNewerPause(FailureMode.RETURNED_ERROR)
    }

    @Test
    fun ttsThrownExceptionForStaleTurnDoesNotConsumeNewerTurnsPause() {
        assertStaleTurnFailureKeepsNewerPause(FailureMode.THROWN_EXCEPTION)
    }

    private fun assertStaleSessionTokenKeepsPause(mode: FailureMode) {
        val (tts, channel) = suspendedTts()
        setField("ttsManager", tts)
        val turnId = preparePendingPause()
        invokeSpeakResponse("reply", turnId)

        // A newer session starts while the old reply is still speaking. The
        // request still carries the old token, so it may not resume or claim.
        val oldToken = field("activeVoiceToken") as VoiceSessionGuard.Token
        val newToken = voiceSession().open()
        assertTrue(newToken.generation > oldToken.generation)

        completeSuspended(mode, channel)

        assertPendingPauseKeptAndNoMicStart(turnId)
        assertSpeechErrorState()
    }

    @Test
    fun ttsReturnedFailureAfterSessionTokenChangeDoesNotConsumePause() {
        assertStaleSessionTokenKeepsPause(FailureMode.RETURNED_ERROR)
    }

    @Test
    fun ttsThrownExceptionAfterSessionTokenChangeDoesNotConsumePause() {
        assertStaleSessionTokenKeepsPause(FailureMode.THROWN_EXCEPTION)
    }

    private fun assertMutedFailureKeepsPause(mode: FailureMode) {
        val turnId = preparePendingPause()
        mutedState().value = true
        setField("ttsManager", immediateTts(mode))

        invokeSpeakResponse("reply", turnId)

        assertPendingPauseKeptAndNoMicStart(turnId)
        assertSpeechErrorState()
    }

    @Test
    fun mutedSessionDoesNotClaimForReturnedFailure() {
        assertMutedFailureKeepsPause(FailureMode.RETURNED_ERROR)
    }

    @Test
    fun mutedSessionDoesNotClaimForThrownException() {
        assertMutedFailureKeepsPause(FailureMode.THROWN_EXCEPTION)
    }

    @Test
    fun manualStopCancelsTtsAndRestartsListeningWithoutLateFailureClaim() {
        val (tts, channel) = suspendedTts()
        setField("ttsManager", tts)
        val turnId = preparePendingPause()

        val micEvents = Channel<SpeechResult>(Channel.UNLIMITED)
        val micStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        every { speechManager.startListening(any(), any()) } answers {
            micStarted.set(true)
            micEvents.receiveAsFlow()
        }

        invokeSpeakResponse("reply", turnId)
        dispatcher.scheduler.runCurrent()
        assertEquals(AssistantState.PREPARING_SPEECH, currentState().value)

        // Normal session state: open, unmuted, continuous loop on. This is
        // the real onStopSpeaking callback path.
        invokeStopSpeaking()
        dispatcher.scheduler.runCurrent()

        verify(atLeast = 1) { tts.stop() }
        verify(atLeast = 1) { speechManager.stopListening() }
        assertNull("manual stop must release the speaking job", field("speakingJob"))
        assertTrue(
            "manual stop must suppress the late TTS failure",
            field("ignoreNextTtsStop") as Boolean,
        )
        assertEquals(AssistantState.PROCESSING, currentState().value)
        assertNull(errorMessageState().value)

        completeSuspended(FailureMode.THROWN_EXCEPTION, channel)
        assertEquals(
            "the late TTS failure must not become an error",
            AssistantState.PROCESSING,
            currentState().value,
        )
        assertNull(errorMessageState().value)
        val gate = resumeGate()
        assertTrue("the late failure must not claim the pending pause", gate.isPausedForReply())
        assertFalse(gate.isResumeClaimed())

        // The normal barge-in path restarts listening after the interrupt delay.
        advanceUntil("the interrupted listening turn must restart") { micStarted.get() }
        val restartedTurn = activeTurnId()
        assertTrue("the restart must open a new listening turn", restartedTurn > turnId)
        assertEquals(AssistantState.PROCESSING, currentState().value)
        assertFalse("the new listening turn must not inherit a claim", gate.isResumeClaimed())
        assertFalse("the new listening turn must not stay paused", gate.isPausedForReply())
        assertFalse(
            "the old turn's late failure cannot claim after the restart",
            gate.onReplyFinished(turnId),
        )
        verify(exactly = 1) { speechManager.startListening(any(), any()) }
    }

    @Test
    fun cancelledTtsDoesNotClaimThePendingPauseOrRestartMic() {
        val (tts, channel) = suspendedTts()
        setField("ttsManager", tts)
        val turnId = preparePendingPause()
        invokeSpeakResponse("reply", turnId)

        channel.close(CancellationException("TTS cancelled"))
        dispatcher.scheduler.runCurrent()

        assertPendingPauseKeptAndNoMicStart(turnId)
        assertNotEquals(
            "cancellation must not become an error state",
            AssistantState.ERROR,
            currentState().value,
        )
        assertNull("cancellation must not set an error message", errorMessageState().value)
    }

    @Test
    fun realSpeechErrorWhileAssistantBusyMarksVoiceSessionProcessing() {
        val realSpeechManager = SpeechRecognizerManager(realApp)
        speechManager = realSpeechManager
        setField("speechManager", realSpeechManager)
        voiceSession().open()

        invokeStartListening()
        advanceUntil("the real recognizer must be created") {
            ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null
        }
        val turnId = activeTurnId()
        assertTrue(turnId > 0L)
        assertEquals(VoiceSessionGuard.State.STARTING, voiceSession().state)

        val (tts, ttsEvents) = suspendedTts()
        setField("ttsManager", tts)
        invokeSpeakResponse("reply", turnId)
        assertTrue(ttsEvents.trySend(TTSState.Speaking).isSuccess)
        dispatcher.scheduler.runCurrent()
        assertEquals(AssistantState.SPEAKING, currentState().value)

        val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull(recognizer)
        shadowOf(recognizer).triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()

        assertEquals(
            "the real SpeechResult.Error while speaking must mark the session processing",
            VoiceSessionGuard.State.PROCESSING,
            voiceSession().state,
        )
        assertTrue(resumeGate().isPausedForReply())
        assertFalse(resumeGate().isResumeClaimed())
    }
}
