package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousVoicePolicyTest {

    @Test
    fun resumesListeningAfterTtsWhenLoopEnabledUnmutedAndGuardOpen() {
        val guard = VoiceSessionGuard()
        val token = guard.open()

        val shouldResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
            continuousVoiceLoop = true,
            isMuted = false,
            sessionOpen = guard.isOpen,
            isCurrentToken = guard.isCurrent(token),
            lastInputWasVoice = true,
        )

        assertTrue(shouldResume)
    }

    @Test
    fun doesNotResumeAfterTtsWhenLoopDisabled() {
        val guard = VoiceSessionGuard()
        val token = guard.open()

        val shouldResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
            continuousVoiceLoop = false,
            isMuted = false,
            sessionOpen = guard.isOpen,
            isCurrentToken = guard.isCurrent(token),
            lastInputWasVoice = true,
        )

        assertFalse(shouldResume)
    }

    @Test
    fun doesNotResumeAfterTtsWhenMicMuted() {
        val guard = VoiceSessionGuard()
        val token = guard.open()

        val shouldResume = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
            continuousVoiceLoop = true,
            isMuted = true,
            sessionOpen = guard.isOpen,
            isCurrentToken = guard.isCurrent(token),
            lastInputWasVoice = true,
        )

        assertFalse(shouldResume)
    }

    @Test
    fun muteAloneDeniesResumeAfterTtsWhenEveryOtherConditionPasses() {
        val guard = VoiceSessionGuard()
        val token = guard.open()

        assertTrue(
            ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
                isCurrentToken = guard.isCurrent(token),
                lastInputWasVoice = true,
            ),
        )
        assertFalse(
            "continuous loop, open session, current token and voice input are all true; only mute must deny resume",
            ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = true,
                isMuted = true,
                sessionOpen = guard.isOpen,
                isCurrentToken = guard.isCurrent(token),
                lastInputWasVoice = true,
            ),
        )
    }

    @Test
    fun doesNotResumeAfterTtsWhenGuardClosedOrTokenStale() {
        val guard = VoiceSessionGuard()
        val oldToken = guard.open()
        guard.close()

        assertFalse(
            ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
                isCurrentToken = guard.isCurrent(oldToken),
                lastInputWasVoice = true,
            ),
        )

        // Even after reopening, the stale token from the closed session must not resume.
        guard.open()
        assertFalse(
            ContinuousVoicePolicy.shouldResumeListeningAfterTts(
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
                isCurrentToken = guard.isCurrent(oldToken),
                lastInputWasVoice = true,
            ),
        )
    }

    @Test
    fun stopSpeakingResumesListeningOnlyWhenLoopEnabledUnmutedAndOpen() {
        val guard = VoiceSessionGuard()
        guard.open()

        assertTrue(
            ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
                continuousVoiceLoop = false,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
                continuousVoiceLoop = true,
                isMuted = true,
                sessionOpen = guard.isOpen,
            ),
        )

        guard.close()
        assertFalse(
            ContinuousVoicePolicy.shouldResumeListeningAfterStopSpeaking(
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
    }

    @Test
    fun treatsNoMatchAndSpeechTimeoutAsGracefulSilenceDuringLoop() {
        val guard = VoiceSessionGuard()
        guard.open()

        assertTrue(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = ContinuousVoicePolicy.ERROR_NO_MATCH,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertTrue(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = ContinuousVoicePolicy.ERROR_SPEECH_TIMEOUT,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
    }

    @Test
    fun realErrorsAndDisabledLoopDoNotTriggerGracefulSilence() {
        val guard = VoiceSessionGuard()
        guard.open()

        // ERROR_INSUFFICIENT_PERMISSIONS (9) and ERROR_NETWORK (2) must surface as errors.
        assertFalse(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = 9,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = 2,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = ContinuousVoicePolicy.ERROR_NO_MATCH,
                continuousVoiceLoop = false,
                isMuted = false,
                sessionOpen = guard.isOpen,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.isGracefulSilenceTimeout(
                errorCode = ContinuousVoicePolicy.ERROR_SPEECH_TIMEOUT,
                continuousVoiceLoop = true,
                isMuted = true,
                sessionOpen = guard.isOpen,
            ),
        )
    }
}
