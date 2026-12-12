package com.openclaw.assistant.ui.voice

/**
 * Pure policy decisions for the hands-free continuous voice loop.
 *
 * Kept free of Android framework types so every branch can be verified
 * directly in JVM unit tests alongside [VoiceSessionGuard].
 */
object ContinuousVoicePolicy {

    /** Short delay after TTS finishes before reopening the microphone to avoid echo. */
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
            (errorCode == ERROR_NO_MATCH || errorCode == ERROR_SPEECH_TIMEOUT)
}
