package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2 regression tests: the normal TTS completion path must honour the S6
 * resume gate exactly once, and a hands-free setting must decide whether the
 * microphone is reopened. These tests compose the real policy and the real
 * gate, so they check the actual resume decision instead of the gate alone.
 */
class VoiceResumeDecisionTest {

    private val gate = VoiceTurnResumeGate()

    private fun ttsResumeDecision(
        continuousVoiceLoop: Boolean,
        guard: VoiceSessionGuard,
        token: VoiceSessionGuard.Token?,
        turnId: Long,
        muted: Boolean = false,
        lastInputWasVoice: Boolean = true,
    ): Boolean {
        val policyAllows = ContinuousVoicePolicy.shouldResumeListeningAfterTts(
            continuousVoiceLoop = continuousVoiceLoop,
            isMuted = muted,
            sessionOpen = guard.isOpen,
            isCurrentToken = guard.isCurrent(token),
            lastInputWasVoice = lastInputWasVoice,
        )
        // Mirror ChatViewModel.speak(): claim the resume only when the policy allows it.
        return policyAllows && if (policyAllows) gate.onReplyFinished(turnId) else false
    }

    @Test
    fun silenceBeforeReplyCompletionPausesAndResumesExactlyOnce() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertTrue(gate.isPausedForReply())

        assertTrue("the reply completion must resume once", ttsResumeDecision(true, guard, token, turn))
        assertFalse("the pause must be cleared after the resume", gate.isPausedForReply())

        assertFalse("a second TTS completion must not resume", gate.onReplyFinished())
    }

    @Test
    fun replyCompletionBeforeSilenceDoesNotResumeTwice() {
        val turn = gate.beginTurn()

        assertTrue("first reply completion claims the resume", gate.onReplyFinished(turn))
        val nextTurn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertFalse("a stale capture must not pause the newer turn", gate.isPausedForReply())
        assertTrue(nextTurn > turn)
    }

    @Test
    fun duplicateReplyCompletionIsRejected() {
        val turn = gate.beginTurn()

        assertTrue(gate.onReplyFinished(turn))
        assertFalse(gate.onReplyFinished(turn))
        assertFalse(gate.onReplyFinished(turn))
    }

    @Test
    fun duplicateSilenceCallbackPausesOnlyOnce() {
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertTrue(gate.isPausedForReply())
    }

    @Test
    fun staleCallbackFromOlderTurnDoesNotResumeNewerTurn() {
        val oldTurn = gate.beginTurn()
        val newTurn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(oldTurn, keepLoop = true),
        )
        assertFalse("the older turn must not pause the newer one", gate.isPausedForReply())

        assertTrue("the newer turn can still claim its own resume", gate.onReplyFinished(newTurn))
        assertTrue(newTurn > oldTurn)
    }

    @Test
    fun ttsCompletionWithHandsFreeEnabledResumesListening() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        val turn = gate.beginTurn()

        assertTrue("hands-free enabled must reopen the microphone", ttsResumeDecision(true, guard, token, turn))
    }

    @Test
    fun staleResponseFromOlderTurnDoesNotResumeNewerTurn() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        val oldTurn = gate.beginTurn()
        val newTurn = gate.beginTurn()

        assertFalse(
            "a stale response must not resume a newer turn",
            ttsResumeDecision(true, guard, token, oldTurn),
        )
        assertTrue(
            "the active turn can still resume exactly once",
            ttsResumeDecision(true, guard, token, newTurn),
        )
        assertFalse(
            "a duplicate response for the active turn remains rejected",
            ttsResumeDecision(true, guard, token, newTurn),
        )
    }

    @Test
    fun manualListeningStartInvalidatesOlderPendingResponse() {
        val oldTurn = gate.beginTurn()
        val newTurn = gate.beginTurn()

        assertFalse(
            "an older pending response cannot claim after a manual start",
            gate.onReplyFinished(oldTurn),
        )
        assertTrue(
            "the manually started turn keeps its own resume claim",
            gate.onReplyFinished(newTurn),
        )
    }

    @Test
    fun ttsCompletionWithHandsFreeDisabledDoesNotResumeListening() {
        val guard = VoiceSessionGuard()
        val token = guard.open()
        val turn = gate.beginTurn()

        assertFalse("hands-free disabled must not reopen the microphone", ttsResumeDecision(false, guard, token, turn))

        // The gate must remain unclaimed so a later enabled turn can still claim it.
        assertTrue("the resume was not claimed while disabled", gate.onReplyFinished(turn))
    }
}
