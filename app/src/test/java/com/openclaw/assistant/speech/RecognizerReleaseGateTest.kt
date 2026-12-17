package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S3: the wait for a recognizer release is bounded and still exclusive.
 *
 * A lost callback must not block the caller forever, and a timeout must not let
 * a new recognizer start while the old one is still held. Both are decided
 * here, without Android.
 */
class RecognizerReleaseGateTest {

    private var now = 0L

    private fun newGate(timeoutMs: Long = 1_000L, sliceMs: Long = 200L) =
        RecognizerReleaseGate(timeoutMs = timeoutMs, sliceMs = sliceMs, clockMs = { now })

    @Test
    fun aMissingCompletionStopsTheWaitAtTheTimeout() {
        val gate = newGate()

        gate.beginRelease()
        assertTrue(gate.isPending())
        assertEquals(200L, gate.nextWaitMs())

        // The main thread never runs. Every wait is a bounded slice.
        now += 400L
        assertEquals(200L, gate.nextWaitMs())

        now += 600L
        assertEquals("the timeout is used up, so the caller stops waiting", 0L, gate.nextWaitMs())
        assertTrue("the release stays pending, so no new capture may start", gate.isPending())
    }

    @Test
    fun theWaitSlicesNeverExceedTheSliceOrTheTimeout() {
        val gate = newGate(timeoutMs = 1_000L, sliceMs = 300L)

        gate.beginRelease()
        var total = 0L
        while (true) {
            val wait = gate.nextWaitMs()
            if (wait == 0L) break
            assertTrue("one slice is at most 300 ms", wait <= 300L)
            total += wait
            now += wait
        }
        assertEquals("the whole wait is the timeout", 1_000L, total)
    }

    @Test
    fun completionClearsPendingSoTheNextCaptureMayStart() {
        val gate = newGate()

        gate.beginRelease()
        assertEquals(0, gate.completeRelease())

        assertFalse(gate.isPending())
        assertEquals(0L, gate.nextWaitMs())
    }

    @Test
    fun anInterruptedWaitLeavesTheReleasePending() {
        val gate = newGate()

        gate.beginRelease()
        // An interrupt ends the wait early; the queued release is not done.
        now += 50L
        assertTrue(gate.isPending())

        // The caller gives up after the timeout; a new capture is still refused.
        now += 2_000L
        assertEquals(0L, gate.nextWaitMs())
        assertTrue(gate.isPending())
    }

    @Test
    fun aLateCompletionOfATimedOutReleaseClearsTheGate() {
        val gate = newGate()

        gate.beginRelease()
        now += 5_000L
        assertEquals(0L, gate.nextWaitMs())
        assertTrue(gate.isPending())

        // The main thread finally caught up.
        gate.completeRelease()
        assertFalse(gate.isPending())
    }

    @Test
    fun twoReleasesAreCountedSeparately() {
        val gate = newGate()

        gate.beginRelease()
        gate.beginRelease()
        assertTrue(gate.pendingCount() == 2)

        gate.completeRelease()
        assertEquals(1, gate.pendingCount())
        assertTrue("one release is still owed", gate.isPending())

        gate.completeRelease()
        assertFalse(gate.isPending())
    }

    @Test
    fun completingWithoutRegisteringDoesNotGoNegative() {
        val gate = newGate()

        assertEquals(0, gate.completeRelease())
        assertEquals(0, gate.completeRelease())
        assertFalse(gate.isPending())
    }
}
