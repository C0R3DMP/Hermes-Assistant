package com.openclaw.assistant.ui.voice

/**
 * Tracks one Voice Mode session.
 *
 * The screen can open, close and open again quickly. A reply or a queued
 * sentence from an old session must never reach the new one. Every request and
 * every speech segment carries the [Token] of the session that started it.
 *
 * The guard also answers one question for the close path: does the in-flight
 * request belong to Voice Mode? Only then may closing the screen cancel it.
 * A text-chat request is never owned by Voice Mode.
 */
class VoiceSessionGuard {

    data class Token(val generation: Long)

    data class CloseResult(
        /** True when Voice Mode owns the in-flight request and must cancel it. */
        val cancelVoiceRequest: Boolean,
    )

    private var generation = 0L
    private var open = false
    private var requestFromVoiceMode = false

    val isOpen: Boolean
        @Synchronized get() = open

    /** Opens a new session and invalidates every token from earlier sessions. */
    @Synchronized
    fun open(): Token {
        generation++
        open = true
        requestFromVoiceMode = false
        return Token(generation)
    }

    /**
     * Closes the session. The generation moves on, so old tokens become stale
     * and old speech segments are rejected.
     */
    @Synchronized
    fun close(): CloseResult {
        val cancel = open && requestFromVoiceMode
        generation++
        open = false
        requestFromVoiceMode = false
        return CloseResult(cancel)
    }

    /**
     * Marks the request that is starting. [fromVoiceMode] must be true only
     * when the request came from the open Voice Mode screen.
     */
    @Synchronized
    fun beginRequest(fromVoiceMode: Boolean): Token {
        requestFromVoiceMode = open && fromVoiceMode
        return Token(generation)
    }

    /** Marks the in-flight request as finished. */
    @Synchronized
    fun endRequest() {
        requestFromVoiceMode = false
    }

    /**
     * True when [token] may still speak.
     *
     * A null token belongs to text chat, which Voice Mode never owns, so it is
     * always allowed. A token speaks only while its session is open and current.
     */
    @Synchronized
    fun canSpeak(token: Token?): Boolean {
        if (token == null) return true
        return open && token.generation == generation
    }

    /** True when [token] belongs to the current generation. */
    @Synchronized
    fun isCurrent(token: Token?): Boolean = token == null || token.generation == generation

    /**
     * Token of the open session, or null when no session is open.
     * A caller can hold it and later ask [isCurrent] before it acts, so work
     * that started in an old session never reaches a new one.
     */
    @Synchronized
    fun currentToken(): Token? = if (open) Token(generation) else null
}
