package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionGuardTest {

    @Test
    fun closeDuringBackendGenerationCancelsVoiceRequest() {
        val guard = VoiceSessionGuard()
        guard.open()
        val request = guard.beginRequest(fromVoiceMode = true)

        val result = guard.close()

        assertTrue(result.cancelVoiceRequest)
        assertFalse(guard.canSpeak(request))
    }

    @Test
    fun closeDoesNotCancelTextChatRequest() {
        val guard = VoiceSessionGuard()
        guard.open()
        guard.beginRequest(fromVoiceMode = false)

        val result = guard.close()

        assertFalse("a typed request must keep running", result.cancelVoiceRequest)
        assertTrue("text chat speech is not owned by Voice Mode", guard.canSpeak(null))
    }

    @Test
    fun closeWhileTtsIsQueuedBlocksQueuedSpeech() {
        val guard = VoiceSessionGuard()
        guard.open()
        val request = guard.beginRequest(fromVoiceMode = true)

        // A sentence is waiting in the speech queue when the screen closes.
        assertTrue(guard.canSpeak(request))
        guard.close()

        assertFalse("queued segment must not play after close", guard.canSpeak(request))
    }

    @Test
    fun reopenedSessionRejectsOldTokenAndAllowsNewOne() {
        val guard = VoiceSessionGuard()
        guard.open()
        val oldRequest = guard.beginRequest(fromVoiceMode = true)
        guard.close()

        val newSession = guard.open()
        val newRequest = guard.beginRequest(fromVoiceMode = true)

        assertFalse("old reply must not speak into the new session", guard.canSpeak(oldRequest))
        assertTrue(guard.canSpeak(newRequest))
        assertEquals(newSession, newRequest)
        assertFalse(guard.isCurrent(oldRequest))
        assertTrue(guard.isCurrent(newRequest))
    }

    @Test
    fun rapidOpenCloseReopenKeepsOnlyLatestSession() {
        val guard = VoiceSessionGuard()
        val first = guard.open()
        guard.beginRequest(fromVoiceMode = true)
        guard.close()
        guard.close()
        val second = guard.open()
        guard.close()
        val third = guard.open()
        val request = guard.beginRequest(fromVoiceMode = true)

        assertTrue("text chat keeps speaking", guard.canSpeak(null))
        assertFalse(guard.canSpeak(first))
        assertFalse(guard.canSpeak(second))
        assertTrue(guard.canSpeak(request))
        assertTrue(guard.isCurrent(third))
    }

    @Test
    fun closeWithoutOpenDoesNotCancelAnything() {
        val guard = VoiceSessionGuard()

        val result = guard.close()

        assertFalse(result.cancelVoiceRequest)
        assertFalse(guard.isOpen)
    }

    @Test
    fun stateIsExplicitAndFollowsTheSessionLifecycle() {
        val guard = VoiceSessionGuard()
        assertEquals(VoiceSessionGuard.State.IDLE, guard.state)

        guard.open()
        assertEquals(VoiceSessionGuard.State.STARTING, guard.state)

        guard.markListening()
        assertEquals(VoiceSessionGuard.State.LISTENING, guard.state)

        guard.markProcessing()
        assertEquals(VoiceSessionGuard.State.PROCESSING, guard.state)

        guard.markIdle()
        assertEquals(VoiceSessionGuard.State.IDLE, guard.state)

        assertTrue(guard.requestStop())
        assertEquals(VoiceSessionGuard.State.STOPPING, guard.state)

        guard.close()
        assertEquals("a closed session stays closed", VoiceSessionGuard.State.CLOSED, guard.state)
    }

    @Test
    fun repeatedStopRequestIsSafeAndHonoredOnlyOnce() {
        val guard = VoiceSessionGuard()
        guard.open()
        guard.markListening()
        val token = guard.beginRequest(fromVoiceMode = true)

        assertTrue(guard.requestStop())
        assertFalse("the second stop must not release resources again", guard.requestStop())
        assertFalse("a stopping session cannot speak", guard.canSpeak(token))

        guard.close()
        assertFalse("stop after close is a no-op", guard.requestStop())
        assertEquals(VoiceSessionGuard.State.CLOSED, guard.state)
    }

    @Test
    fun stoppedSessionDoesNotRestartItself() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        guard.requestStop()
        guard.close()

        assertFalse("no late callback may reopen a closed session", guard.isCurrent(token))
        assertFalse(guard.canSpeak(token))
        assertFalse(guard.isOpen)
    }

    @Test
    fun newExplicitStartAfterCloseIsAllowed() {
        val guard = VoiceSessionGuard()
        guard.open()
        guard.close()

        val reopened = guard.open()

        assertEquals(VoiceSessionGuard.State.STARTING, guard.state)
        assertTrue(guard.isOpen)
        assertTrue(guard.isCurrent(reopened))
    }

    @Test
    fun closedSessionCannotSpeakEvenBeforeARequestStarts() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        guard.close()

        assertFalse(guard.canSpeak(token))
        assertTrue("text chat keeps speaking", guard.canSpeak(null))
    }
}
