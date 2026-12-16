package com.openclaw.assistant.speech

import com.openclaw.assistant.ui.voice.VoiceTurnResumeGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S7 session behavior at the pure-policy level: a watchdog timeout is treated
 * as a silence report, and a late timeout from an old listening turn cannot
 * pause or resume a new turn.
 *
 * This does not replace a full [com.openclaw.assistant.service.OpenClawSession]
 * integration test. It covers the turn ownership and exactly-once rules that
 * the session applies to the watchdog result.
 */
class VoiceListenWatchdogSessionTest {

    @Test
    fun watchdogTimeoutWhileBusyPausesAndOldTimeoutCannotPauseANewTurn() {
        val gate = VoiceTurnResumeGate()
        val oldTurn = gate.beginTurn()
        assertEquals(10_000L, VoiceListenWatchdog.effective(10_000L))

        // The watchdog fired while THINKING/SPEAKING: it is a silence report.
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(oldTurn, keepLoop = true),
        )
        assertTrue(gate.isPausedForReply())

        // A new capture starts before the old watchdog callback is handled.
        val newTurn = gate.beginTurn()
        assertTrue(newTurn > oldTurn)
        assertEquals(
            "the old watchdog must not touch the new turn",
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(oldTurn, keepLoop = true),
        )
        assertFalse(gate.isPausedForReply())

        // The new turn's own watchdog pause still resumes exactly once.
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(newTurn, keepLoop = true),
        )
        assertTrue(gate.onReplyFinished(newTurn))
        assertFalse(gate.onReplyFinished(newTurn))
    }

    @Test
    fun watchdogTimeoutWithoutABusyReplyDoesNotPause() {
        val gate = VoiceTurnResumeGate()
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.CONTINUE_LOOP,
            gate.onSilenceWhileBusy(turn, keepLoop = false),
        )
        assertFalse(gate.isPausedForReply())
    }
}