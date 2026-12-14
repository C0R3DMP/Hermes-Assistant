package com.openclaw.assistant.speech

/**
 * S3: bounded wait for the main thread to finish releasing a recognizer.
 *
 * [SpeechRecognizerManager] destroys a recognizer on the main thread, because
 * `cancel()` and `destroy()` must run there. A caller on another thread waits
 * for that work. The previous code waited for a fixed five seconds and then
 * gave up, which let a new recognizer start while the old one was still held.
 * The wait is now:
 *
 *  - tied to the actual completion of the queued release, not to a delay;
 *  - bounded by [DEFAULT_TIMEOUT_MS], so a lost or blocked main thread cannot
 *    block the caller forever;
 *  - counted, so a timeout leaves the release *pending*. The manager then
 *    refuses to start a new capture until the pending release completes, so an
 *    old and a new recognizer never overlap. A late completion clears it.
 *
 * Pure Kotlin with an injectable clock, so every wait path is a JVM test.
 */
internal class RecognizerReleaseGate(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val sliceMs: Long = SLICE_MS,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    companion object {
        /**
         * Upper bound for one wait. The release itself is three fast calls on
         * the main thread, so this is many times the expected duration.
         */
        const val DEFAULT_TIMEOUT_MS = 2_000L

        /** Longest single wait, so an interrupt or a dead looper is noticed. */
        const val SLICE_MS = 250L
    }

    private val lock = Any()
    private var pending = 0
    private var deadlineMs = 0L

    /** Registers one release that the main thread must finish. */
    fun beginRelease(): Int = synchronized(lock) {
        if (pending == 0) deadlineMs = clockMs() + timeoutMs
        pending++
        pending
    }

    /** Marks one registered release as done. A late completion is counted. */
    fun completeRelease(): Int = synchronized(lock) {
        if (pending > 0) {
            pending--
            if (pending == 0) deadlineMs = 0L
        }
        pending
    }

    /** True while a recognizer release has not completed. */
    fun isPending(): Boolean = synchronized(lock) { pending > 0 }

    /** Number of releases that have not completed. */
    fun pendingCount(): Int = synchronized(lock) { pending }

    /**
     * The next bounded wait, in milliseconds.
     *
     * @return 0 when the timeout is used up, so the caller must stop waiting
     *     and leave the release pending.
     */
    fun nextWaitMs(): Long = synchronized(lock) {
        if (pending == 0) return 0L
        val remaining = deadlineMs - clockMs()
        when {
            remaining <= 0L -> 0L
            remaining < sliceMs -> remaining
            else -> sliceMs
        }
    }
}
