package com.openclaw.assistant.speech

/**
 * Ownership bookkeeping for the one microphone capture of a
 * [SpeechRecognizerManager].
 *
 * The platform recognizer reports results, errors and partial text from
 * callbacks that can arrive after the capture was already closed. Every
 * callback therefore carries a [Handle], and [canEmit] answers whether that
 * handle still owns the microphone. A closed capture never reopens on its own:
 * only an explicit [begin] from a new user start creates a new handle.
 *
 * Pure Kotlin (no Android types), so every race is covered by JVM unit tests.
 */
class MicrophoneCapture {

    enum class State {
        IDLE,
        STARTING,
        LISTENING,
        PROCESSING,
        STOPPING,
        CLOSED,
    }

    data class Handle(val id: Long)

    private var nextId = 0L
    private var current: Handle? = null

    @Volatile
    private var captureState: State = State.IDLE

    @get:Synchronized
    val state: State get() = captureState

    @get:Synchronized
    val isClosed: Boolean get() = captureState == State.CLOSED

    /** True while a capture exists and has not been closed. */
    @get:Synchronized
    val isOpen: Boolean
        get() = current != null && captureState != State.CLOSED && captureState != State.STOPPING

    /**
     * Starts one explicit capture. Returns null when a capture is still open;
     * the caller must close the old one first, so two recognizers can never
     * hold the microphone at the same time.
     */
    @Synchronized
    fun begin(): Handle? {
        if (isOpen) return null
        nextId++
        val handle = Handle(nextId)
        current = handle
        captureState = State.STARTING
        return handle
    }

    /** The recognizer opened the microphone. */
    @Synchronized
    fun markListening(handle: Handle): Boolean {
        if (!isCurrent(handle)) return false
        captureState = State.LISTENING
        return true
    }

    /** The recognizer stopped the input and is writing the result. */
    @Synchronized
    fun markProcessing(handle: Handle): Boolean {
        if (!isCurrent(handle)) return false
        captureState = State.PROCESSING
        return true
    }

    /** True when [handle] may still send events to its collector. */
    @Synchronized
    fun canEmit(handle: Handle): Boolean {
        if (!isCurrent(handle)) return false
        return when (captureState) {
            State.STARTING, State.LISTENING, State.PROCESSING -> true
            State.IDLE, State.STOPPING, State.CLOSED -> false
        }
    }

    /**
     * Closes [handle]. Returns true exactly once for the handle that still owns
     * the capture, so the owner releases the audio resource one time only.
     * A stale handle (an old flow that closes after a newer start) returns
     * false and leaves the new capture untouched.
     */
    @Synchronized
    fun finish(handle: Handle): Boolean {
        if (!isCurrent(handle)) return false
        if (captureState == State.CLOSED) return false
        captureState = State.STOPPING
        current = null
        captureState = State.CLOSED
        return true
    }

    @Synchronized
    private fun isCurrent(handle: Handle): Boolean = current === handle
}
