package com.openclaw.assistant.speech

/**
 * Start/stop/release bookkeeping for the one microphone capture of
 * [SpeechRecognizerManager].
 *
 * One private lock object guards every transition, so a start on one thread
 * cannot interleave with a stop or release on another. Earlier code locked the
 * `ProducerScope` while starting and the manager while stopping, which allowed
 * two recognizers to overlap.
 *
 * [release] answers exactly once per capture: the first call returns the
 * recognizer to destroy, and every later call (including a stale flow that
 * closes after a newer start) returns null. A stale capture can therefore
 * never destroy, release or clear a newer capture.
 *
 * Pure Kotlin (no Android types), so every race is covered by JVM tests.
 */
internal class SpeechCaptureLifecycle {

    internal class Capture internal constructor(
        val id: Long,
        /** Opaque owner token, the [MicrophoneCapture.Handle] in production. */
        val handle: Any,
    ) {
        @Volatile
        internal var recognizer: Any? = null

        @Volatile
        internal var released: Boolean = false
    }

    private val lock = Any()
    private var nextId = 0L
    private var active: Capture? = null

    /** The capture that currently owns the microphone, if any. */
    val activeCapture: Capture?
        get() = synchronized(lock) { active }

    /**
     * Opens the single capture slot. Returns null while another capture is
     * open, so two recognizers can never hold the microphone at the same time.
     */
    fun begin(handle: Any): Capture? = synchronized(lock) {
        if (active != null) return null
        Capture(++nextId, handle).also { active = it }
    }

    /**
     * Binds the platform recognizer to [capture]. Returns false when the
     * capture already lost ownership (a stop or a newer start won the race);
     * the caller must destroy that recognizer itself.
     */
    fun attach(capture: Capture, recognizer: Any): Boolean = synchronized(lock) {
        if (active !== capture || capture.released) return false
        capture.recognizer = recognizer
        true
    }

    /** Takes the active capture for a stop. Safe to call repeatedly. */
    fun take(): Capture? = synchronized(lock) {
        val capture = active ?: return null
        active = null
        capture
    }

    /**
     * Marks [capture] released and returns its recognizer exactly once.
     * A null, already released or stale capture returns null and leaves the
     * current owner untouched.
     */
    fun release(capture: Capture?): Any? = synchronized(lock) {
        if (capture == null || capture.released) return null
        capture.released = true
        if (active === capture) active = null
        capture.recognizer
    }
}
