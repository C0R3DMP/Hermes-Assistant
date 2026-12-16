package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S6: a manual listening start opens a new turn. A late silence report or a
 * late TTS completion from the old turn must not pause or claim the new turn.
 */
class VoiceTurnResumeGateManualListeningTest {

    @Test
    fun manualListeningStartsANewTurnAndOldTtsCompletionCannotClaim() {
        val gate = VoiceTurnResumeGate()
        val oldTurn = gate.beginTurn()
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(oldTurn, keepLoop = true),
        )

        // The user taps the microphone before the old reply finishes.
        val manualTurn = gate.beginTurn()
        assertTrue(manualTurn > oldTurn)
        assertFalse("the old TTS completion owns nothing now", gate.onReplyFinished(oldTurn))
        assertFalse("the new turn is not paused", gate.isPausedForReply())

        // The new turn still resumes exactly once.
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(manualTurn, keepLoop = true),
        )
        assertTrue(gate.onReplyFinished(manualTurn))
        assertFalse(gate.onReplyFinished(manualTurn))
    }

    @Test
    fun ttsCompletionClaimsOneResumeAfterSilence() {
        val gate = VoiceTurnResumeGate()
        val turn = gate.beginTurn()
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )

        assertTrue("TTS completion claims the one resume", gate.onReplyFinished(turn))
        assertFalse("a repeated completion claims nothing", gate.onReplyFinished(turn))
    }
}