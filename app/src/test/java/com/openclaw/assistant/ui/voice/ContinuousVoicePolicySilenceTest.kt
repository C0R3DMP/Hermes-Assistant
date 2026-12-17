package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S6: a silence error (ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT) that arrives
 * while the assistant is still THINKING or SPEAKING must not end the
 * hands-free loop. The microphone stays closed until the reply finishes, and
 * the existing TTS/barge-in resume path reopens it after speech.
 */
class ContinuousVoicePolicySilenceTest {

    private fun keep(
        errorCode: Int?,
        continuousVoiceLoop: Boolean = true,
        isMuted: Boolean = false,
        sessionOpen: Boolean = true,
        assistantBusy: Boolean = true,
    ): Boolean = ContinuousVoicePolicy.shouldKeepContinuousLoopAfterSilence(
        errorCode = errorCode,
        continuousVoiceLoop = continuousVoiceLoop,
        isMuted = isMuted,
        sessionOpen = sessionOpen,
        assistantBusy = assistantBusy,
    )

    @Test
    fun silenceWhileAssistantIsThinkingKeepsTheLoop() {
        assertTrue(keep(ContinuousVoicePolicy.ERROR_NO_MATCH))
        assertTrue(keep(ContinuousVoicePolicy.ERROR_SPEECH_TIMEOUT))
    }

    @Test
    fun realErrorsDoNotKeepTheLoop() {
        assertFalse(keep(errorCode = 2)) // ERROR_NETWORK
        assertFalse(keep(errorCode = 9)) // ERROR_INSUFFICIENT_PERMISSIONS
        assertFalse(keep(errorCode = null))
    }

    @Test
    fun idleAssistantOrDisabledPolicyDoesNotKeepTheLoop() {
        assertFalse("silence while idle is not a reply to wait for", keep(
            errorCode = ContinuousVoicePolicy.ERROR_NO_MATCH,
            assistantBusy = false,
        ))
        assertFalse(keep(ContinuousVoicePolicy.ERROR_NO_MATCH, continuousVoiceLoop = false))
        assertFalse(keep(ContinuousVoicePolicy.ERROR_NO_MATCH, isMuted = true))
        assertFalse(keep(ContinuousVoicePolicy.ERROR_NO_MATCH, sessionOpen = false))
    }
}
