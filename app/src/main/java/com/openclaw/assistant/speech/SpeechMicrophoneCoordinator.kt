package com.openclaw.assistant.speech

/**
 * Process-wide owner of the single microphone capture.
 *
 * [MicrophoneCapture], [SpeechCaptureLifecycle] and [RecognizerReleaseGate] are
 * already correct for one manager, but each [SpeechRecognizerManager] used to
 * create its own copies. Two managers could therefore start two recognizers at
 * the same time. Sharing one coordinator across every manager makes the
 * existing per-capture guards apply to the whole process.
 *
 * Pure Kotlin (no Android types), so the coordination is covered by JVM tests.
 */
class SpeechMicrophoneCoordinator(
    val captureGuard: MicrophoneCapture = MicrophoneCapture(),
    val lifecycle: SpeechCaptureLifecycle = SpeechCaptureLifecycle(),
    val releaseGate: RecognizerReleaseGate = RecognizerReleaseGate(),
) {

    companion object {
        @Volatile
        var processDefault: SpeechMicrophoneCoordinator = SpeechMicrophoneCoordinator()
            private set

        /** Resets the shared coordinator; for tests only. */
        internal fun resetForTest() {
            processDefault = SpeechMicrophoneCoordinator()
        }
    }
}
