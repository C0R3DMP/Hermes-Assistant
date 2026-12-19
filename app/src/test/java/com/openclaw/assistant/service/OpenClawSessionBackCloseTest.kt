package com.openclaw.assistant.service

import android.app.Application
import android.media.ToneGenerator
import android.os.Looper
import androidx.compose.runtime.MutableState
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.data.repository.ChatRepository
import com.openclaw.assistant.speech.SpeechRecognizerManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * System Back in the assistant session (OpenClawSession) must close the
 * session like X. The test calls the real [OpenClawSession.onBackPressed]
 * override, the shared method the X button invokes, and the real [onHide]
 * callback, then checks that no late callback can open the microphone again.
 *
 * The platform recognizer is mocked. Hardware verification on a phone is still
 * required (see docs/voice-mode-qa.md).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OpenClawSessionBackCloseTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var realApp: Application
    private lateinit var session: OpenClawSession
    private lateinit var speechManager: SpeechRecognizerManager
    private lateinit var ttsManager: TTSManager

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        realApp = RuntimeEnvironment.getApplication()

        val mockSettings = mockk<SettingsRepository>(relaxed = true) {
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

        speechManager = mockk(relaxed = true)
        ttsManager = mockk(relaxed = true)
        session = OpenClawSession(realApp)
        // Attach the Robolectric fake session service so finish() runs like it
        // does after onCreate(), without starting TTS or a real recognizer.
        shadowOf(session).create()
        setField("speechManager", speechManager)
        setField("ttsManager", ttsManager)
    }

    @After
    fun tearDown() {
        runCatching { (field("scope") as CoroutineScope).cancel() }
        runCatching { (field("voiceCues") as VoiceCuePlayer).release() }
        runCatching { (field("toneGenerator") as ToneGenerator).release() }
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

    private fun scope(): CoroutineScope = field("scope") as CoroutineScope

    private fun isUserDismissed(): Boolean = field("isUserDismissed") as Boolean

    private fun currentState(): MutableState<AssistantState> =
        @Suppress("UNCHECKED_CAST")
        (field("currentState") as MutableState<AssistantState>)

    private fun invokeStartListening() {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "startListening" &&
                candidate.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType))
        }
        method.isAccessible = true
        method.invoke(session, 0L)
    }

    private fun invokeCloseFromUser() {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "closeFromUser" && candidate.parameterTypes.isEmpty()
        }
        method.isAccessible = true
        method.invoke(session)
    }

    private fun invokeSpeakResponse(text: String, turnId: Long) {
        val method = OpenClawSession::class.java.declaredMethods.first { candidate ->
            candidate.name == "speakResponse" && candidate.parameterTypes.size == 2
        }
        method.isAccessible = true
        method.invoke(session, text, turnId)
    }

    private fun runMain() {
        dispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        dispatcher.scheduler.runCurrent()
    }

    /** Opens one real session/turn and leaves it in [state]. */
    private fun prepareActiveTurn(state: AssistantState): Long {
        val token = voiceSession().open()
        setField("activeVoiceToken", token)
        val turnId = resumeGate().beginTurn()
        setField("activeListeningTurnId", turnId)
        setField("isUserDismissed", false)
        currentState().value = state
        return turnId
    }

    /**
     * After a user close the system delivers the hide callback, which runs the
     * full cleanup. finish() in Robolectric calls onDestroy directly, so the
     * test calls onHide() to complete the real callback sequence.
     */
    private fun assertClosedAndNoMicRestart() {
        assertTrue("finish() must be requested", shadowOf(session).isFinishing)
        session.onHide()
        val guard = voiceSession()
        assertEquals(VoiceSessionGuard.State.CLOSED, guard.state)
        assertFalse(guard.isOpen)
        assertTrue("the close path must cancel the session scope", !scope().isActive)
        verify(atLeast = 1) { speechManager.stopListening() }

        // A late queued callback (TTS resume, silence retry, retry button) must
        // not open the microphone again.
        invokeStartListening()
        verify(exactly = 0) { speechManager.startListening(any(), any()) }
    }

    @Test
    fun backInListeningClosesTheSessionLikeX() {
        prepareActiveTurn(AssistantState.LISTENING)

        session.onBackPressed()
        assertTrue("back must mark the user dismissal", isUserDismissed())

        assertClosedAndNoMicRestart()
    }

    @Test
    fun backInThinkingClosesTheSessionLikeX() {
        prepareActiveTurn(AssistantState.THINKING)

        session.onBackPressed()

        assertClosedAndNoMicRestart()
    }

    @Test
    fun backInSpeakingClosesTheSessionAndCancelsTheReply() {
        val turnId = prepareActiveTurn(AssistantState.PREPARING_SPEECH)
        val channel = Channel<TTSState>(Channel.UNLIMITED)
        every { ttsManager.speakWithProgress(any()) } returns channel.receiveAsFlow()
        invokeSpeakResponse("reply", turnId)
        runMain()
        assertTrue(channel.trySend(TTSState.Speaking).isSuccess)
        runMain()
        assertEquals(AssistantState.SPEAKING, currentState().value)

        session.onBackPressed()

        assertClosedAndNoMicRestart()
        verify(atLeast = 1) { ttsManager.stop() }
        assertTrue(shadowOf(session).isFinishing)

        // The reply completes late after the close: no microphone restart.
        assertTrue(channel.trySend(TTSState.Done).isSuccess)
        channel.close()
        runMain()
        verify(exactly = 0) { speechManager.startListening(any(), any()) }
        assertEquals(VoiceSessionGuard.State.CLOSED, voiceSession().state)
    }

    @Test
    fun xButtonCloseUsesTheSameClosePathAndIsIdempotent() {
        prepareActiveTurn(AssistantState.LISTENING)

        invokeCloseFromUser()
        invokeCloseFromUser()

        assertClosedAndNoMicRestart()
        // A second close request must not finish the session a second time.
        verify(exactly = 1) { ttsManager.shutdown() }
    }

    @Test
    fun repeatedBackPressIsIdempotent() {
        prepareActiveTurn(AssistantState.THINKING)

        session.onBackPressed()
        session.onBackPressed()

        assertClosedAndNoMicRestart()
        verify(exactly = 1) { ttsManager.shutdown() }
    }

    @Test
    fun backFollowedBySystemHideStaysClosedAndCannotRestartListening() {
        prepareActiveTurn(AssistantState.SPEAKING)

        session.onBackPressed()
        // The system then delivers the hide callback for the finished session.
        session.onHide()

        assertClosedAndNoMicRestart()
    }

    @Test
    fun normalHideInListeningKeepsTheTurnAlive() {
        assertNormalHideKeepsTurnAlive(AssistantState.LISTENING)
    }

    @Test
    fun normalHideInThinkingKeepsTheTurnAlive() {
        assertNormalHideKeepsTurnAlive(AssistantState.THINKING)
    }

    @Test
    fun normalHideInSpeakingKeepsTheTurnAlive() {
        assertNormalHideKeepsTurnAlive(AssistantState.SPEAKING)
    }

    private fun assertNormalHideKeepsTurnAlive(state: AssistantState) {
        prepareActiveTurn(state)

        // Screen-off/normal system hide while the user did not press Back or X.
        session.onHide()

        assertFalse("normal hide must not finish the session", shadowOf(session).isFinishing)
        assertTrue("normal hide must keep the session open", voiceSession().isOpen)
        assertFalse("normal hide must not run the user close", isUserDismissed())
        assertTrue("normal hide must keep the scope alive", scope().isActive)
        assertEquals(state, currentState().value)
        verify(exactly = 0) { speechManager.stopListening() }
        verify(exactly = 0) { speechManager.startListening(any(), any()) }
        verify(exactly = 0) { ttsManager.stop() }
    }

    @Test
    fun normalHideInIdleStillCleansUpAsBefore() {
        val token = voiceSession().open()
        setField("activeVoiceToken", token)
        currentState().value = AssistantState.IDLE

        session.onHide()

        assertFalse(shadowOf(session).isFinishing)
        assertEquals(VoiceSessionGuard.State.CLOSED, voiceSession().state)
        assertFalse(voiceSession().isOpen)
        assertTrue(!scope().isActive)
        verify(atLeast = 1) { speechManager.stopListening() }
    }
}
