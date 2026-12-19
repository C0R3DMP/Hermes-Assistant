package com.openclaw.assistant.ui.voice

/**
 * Pure policy decisions for the hands-free continuous voice loop.
 *
 * Kept free of Android framework types so every branch can be verified
 * directly in JVM unit tests alongside [VoiceSessionGuard].
 */
object ContinuousVoicePolicy {

    /**
     * Fixed delay after TTS finishes before reopening the microphone.
     * This reduces the chance of speaker-to-mic echo pickup. It does not
     * guarantee that echo is prevented.
     */
    const val TTS_RESUME_LISTEN_DELAY_MS = 350L

    /** Mirrors [android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT]. */
    const val ERROR_SPEECH_TIMEOUT = 6

    /** Mirrors [android.speech.SpeechRecognizer.ERROR_NO_MATCH]. */
    const val ERROR_NO_MATCH = 7

    fun shouldResumeListeningAfterTts(
        continuousVoiceLoop: Boolean,
        isMuted: Boolean,
        sessionOpen: Boolean,
        isCurrentToken: Boolean,
        lastInputWasVoice: Boolean,
    ): Boolean =
        continuousVoiceLoop &&
            !isMuted &&
            sessionOpen &&
            isCurrentToken &&
            lastInputWasVoice

    fun shouldResumeListeningAfterStopSpeaking(
        continuousVoiceLoop: Boolean,
        isMuted: Boolean,
        sessionOpen: Boolean,
    ): Boolean =
        continuousVoiceLoop &&
            !isMuted &&
            sessionOpen

    fun isGracefulSilenceTimeout(
        errorCode: Int?,
        continuousVoiceLoop: Boolean,
        isMuted: Boolean,
        sessionOpen: Boolean,
    ): Boolean =
        continuousVoiceLoop &&
            !isMuted &&
            sessionOpen &&
            isSilenceError(errorCode)

    /**
     * S6: a silence error that arrives while the assistant is still thinking
     * or speaking must not end the hands-free loop.
     *
     * The microphone stays closed for now. The reply's TTS completion path
     * reopens it only when the existing barge-in and continuous-loop policy
     * allows that, so the microphone is never opened during TTS.
     */
    fun shouldKeepContinuousLoopAfterSilence(
        errorCode: Int?,
        continuousVoiceLoop: Boolean,
        isMuted: Boolean,
        sessionOpen: Boolean,
        assistantBusy: Boolean,
    ): Boolean =
        isSilenceError(errorCode) &&
            continuousVoiceLoop &&
            !isMuted &&
            sessionOpen &&
            assistantBusy

    /** True for the two provider errors that only mean "no speech detected". */
    fun isSilenceError(errorCode: Int?): Boolean =
        errorCode == ERROR_NO_MATCH || errorCode == ERROR_SPEECH_TIMEOUT
}
