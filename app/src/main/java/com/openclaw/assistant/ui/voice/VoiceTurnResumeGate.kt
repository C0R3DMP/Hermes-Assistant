package com.openclaw.assistant.ui.voice

/**
 * S6: decides who reopens the microphone for one hands-free turn.
 *
 * A silence report from the recognizer and the end of the assistant reply can
 * arrive in either order. Without a shared owner, one order resumes the
 * microphone twice and the other order never resumes it again:
 *
 *  - silence first: the capture ends, the reply is still coming, so the reply
 *    end owns the one resume;
 *  - reply end first: the resume already ran, so the late silence must not
 *    pause the loop a second time.
 *
 * Every listening turn gets a new id from [beginTurn]. A callback that still
 * carries an older id belongs to a capture that no longer owns the microphone,
 * so it changes nothing.
 *
 * The gate never opens the microphone itself. It only names the one caller that
 * may do so, and the caller still applies the existing TTS and barge-in policy.
 *
 * Pure Kotlin (no Android types), so both orders are covered by JVM tests.
 */
internal class VoiceTurnResumeGate {

    enum class SilenceDecision {
        /** The capture must end and the reply end will resume listening. */
        PAUSE_FOR_REPLY,

        /** Nothing is pending: use the existing silence branches. */
        CONTINUE_LOOP,

        /** A duplicate or stale callback: end the capture and do nothing else. */
        IGNORED,
    }

    private val lock = Any()
    private var nextTurnId = 0L
    private var turnId = 0L
    private var pausedForReply = false
    private var resumeClaimed = false

    /** Opens one listening turn and returns its id. Clears the previous turn. */
    fun beginTurn(): Long = synchronized(lock) {
        turnId = ++nextTurnId
        pausedForReply = false
        resumeClaimed = false
        turnId
    }

    /**
     * A silence report arrived for [turnId]. [keepLoop] is the answer of the
     * existing silence policy: the assistant is busy, the loop is on, the voice
     * is not muted and the session is open.
     */
    fun onSilenceWhileBusy(turnId: Long, keepLoop: Boolean): SilenceDecision = synchronized(lock) {
        if (turnId != this.turnId) return SilenceDecision.IGNORED
        if (!keepLoop) return SilenceDecision.CONTINUE_LOOP
        if (pausedForReply) return SilenceDecision.IGNORED
        if (resumeClaimed) return SilenceDecision.CONTINUE_LOOP
        pausedForReply = true
        SilenceDecision.PAUSE_FOR_REPLY
    }

    /**
     * The reply finished (speech completed, or TTS was off).
     *
     * [turnId] must be the turn that started the TTS. A delayed completion
     * from an older turn is ignored, so it can neither claim nor reset the
     * newer turn.
     *
     * @return true exactly once per turn: the caller may start the one listening
     *     resume that this turn still owes.
     */
    fun onReplyFinished(turnId: Long): Boolean = synchronized(lock) {
        if (turnId != this.turnId) return false
        if (resumeClaimed) return false
        resumeClaimed = true
        pausedForReply = false
        true
    }

    /**
     * Compatibility overload for the current turn. It is equivalent to calling
     * [onReplyFinished] with the active turn id.
     */
    fun onReplyFinished(): Boolean {
        val currentTurnId = synchronized(lock) { this.turnId }
        return onReplyFinished(currentTurnId)
    }

    /** True while a capture ended and no resume was claimed yet. */
    fun isPausedForReply(): Boolean = synchronized(lock) { pausedForReply }

    /** True after the current turn claimed its one resume. */
    fun isResumeClaimed(): Boolean = synchronized(lock) { resumeClaimed }
}
