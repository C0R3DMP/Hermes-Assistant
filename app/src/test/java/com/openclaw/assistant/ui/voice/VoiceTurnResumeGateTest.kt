package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * S6: the silence report and the end of the assistant reply can arrive in
 * either order. Both orders must end in exactly one listening resume, and the
 * microphone must never open before the reply is finished.
 */
class VoiceTurnResumeGateTest {

    private val gate = VoiceTurnResumeGate()

    /** Counts the resumes a caller would perform, one per true answer. */
    private var resumes = 0

    private fun claimResumeIfAllowed() {
        if (gate.onReplyFinished()) resumes++
    }

    // Order 1: the silence report arrives while the assistant is still busy.
    @Test
    fun silenceBeforeReplyEndPausesAndResumesExactlyOnce() {
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertTrue(gate.isPausedForReply())
        assertEquals("the microphone stays closed while the reply is produced", 0, resumes)

        // The reply finishes: this turn owes one resume, and gives it once.
        claimResumeIfAllowed()
        assertEquals(1, resumes)
        assertFalse(gate.isPausedForReply())

        // A repeated TTS completion must not open a second capture.
        claimResumeIfAllowed()
        assertEquals(1, resumes)
    }

    // Order 2: the reply finishes first, then the silence report arrives.
    @Test
    fun replyEndBeforeSilenceResumesExactlyOnce() {
        val turn = gate.beginTurn()

        // The reply ends and the resume path opens a capture for the next turn.
        claimResumeIfAllowed()
        assertEquals(1, resumes)
        val nextTurn = gate.beginTurn()

        // The silence report of the previous capture is late.
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertFalse("a stale capture must not pause the new turn", gate.isPausedForReply())
        assertEquals(1, resumes)
        assertTrue(nextTurn > turn)
    }

    // Order 2b: the reply ends, but the existing policy refused to reopen the
    // microphone. The late silence must restart the loop, not pause it.
    @Test
    fun silenceAfterARefusedResumeContinuesTheLoop() {
        val turn = gate.beginTurn()
        claimResumeIfAllowed()
        assertEquals(1, resumes)

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.CONTINUE_LOOP,
            gate.onSilenceWhileBusy(turn, keepLoop = true),
        )
        assertFalse("nothing is owed any more", gate.isPausedForReply())
    }

    @Test
    fun duplicateSilenceDuringOneTurnPausesOnlyOnce() {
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

        claimResumeIfAllowed()
        assertEquals(1, resumes)
    }

    @Test
    fun silenceWithoutTheBusyPolicyIsLeftToTheExistingBranches() {
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.CONTINUE_LOOP,
            gate.onSilenceWhileBusy(turn, keepLoop = false),
        )
        assertFalse(gate.isPausedForReply())
    }

    @Test
    fun staleReplyCompletionFromOlderTurnIsRejected() {
        val turnA = gate.beginTurn()
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY,
            gate.onSilenceWhileBusy(turnA, keepLoop = true),
        )
        assertTrue(gate.isPausedForReply())

        // Turn B starts before Turn A's delayed TTS completion arrives.
        val turnB = gate.beginTurn()
        assertTrue(turnB > turnA)

        assertFalse(
            "Turn A's delayed completion must not claim Turn B's resume",
            gate.onReplyFinished(turnA),
        )
        assertFalse(
            "Turn A's delayed completion must not reset Turn B's state",
            gate.isPausedForReply(),
        )

        assertTrue(
            "Turn B can still claim its own resume exactly once",
            gate.onReplyFinished(turnB),
        )
        assertFalse(
            "Duplicate completion for Turn B remains rejected",
            gate.onReplyFinished(turnB),
        )
    }

    @Test
    fun silenceFromAnUnknownTurnIsIgnored() {
        val turn = gate.beginTurn()

        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(turn + 1, keepLoop = true),
        )
        assertEquals(
            VoiceTurnResumeGate.SilenceDecision.IGNORED,
            gate.onSilenceWhileBusy(0L, keepLoop = true),
        )
        assertFalse(gate.isPausedForReply())
        assertEquals(0, resumes)
    }

    // S6 race: the two events on two threads, many times over. Whatever the
    // order, the turn never claims two resumes and never pauses twice.
    @Test
    fun concurrentSilenceAndReplyEndClaimOneResume() {
        repeat(200) {
            val localGate = VoiceTurnResumeGate()
            val turn = localGate.beginTurn()
            val pauses = AtomicInteger(0)
            val localResumes = AtomicInteger(0)
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)

            pool.execute {
                start.await()
                if (localGate.onSilenceWhileBusy(turn, keepLoop = true) ==
                    VoiceTurnResumeGate.SilenceDecision.PAUSE_FOR_REPLY
                ) {
                    pauses.incrementAndGet()
                }
            }
            pool.execute {
                start.await()
                if (localGate.onReplyFinished()) localResumes.incrementAndGet()
            }
            start.countDown()
            pool.shutdown()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))

            assertEquals("one resume per turn", 1, localResumes.get())
            assertTrue("no more than one pause per turn", pauses.get() <= 1)
            assertFalse("a claimed resume is never still pending", localGate.isPausedForReply())
        }
    }
}
