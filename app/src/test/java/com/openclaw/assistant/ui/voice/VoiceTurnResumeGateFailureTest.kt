package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A14 regression: a reply that ends in failure must still consume the pause
 * recorded by the silence report, so the gate is not left paused forever.
 */
class VoiceTurnResumeGateFailureTest {

    @Test
    fun failedReplyConsumesPendingPauseExactlyOnce() {
        val gate = VoiceTurnResumeGate()
        val turn = gate.beginTurn()

        assertTrue(
            gate.onSilenceWhileBusy(turn, keepLoop = true) ==
                VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
        )
        assertTrue(gate.isPausedForReply())

        // The reply failed: it still owes (and claims) the one resume.
        assertTrue(gate.onReplyFinished(turn))
        assertFalse(gate.isPausedForReply())

        // A late/second completion must not claim again.
        assertFalse(gate.onReplyFinished(turn))
    }
}