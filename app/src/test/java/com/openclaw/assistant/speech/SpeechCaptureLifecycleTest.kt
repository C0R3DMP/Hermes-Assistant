package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Start/stop/release bookkeeping for one microphone capture, without Android.
 *
 * These tests guard three defects of Stage 1:
 *  - S1: start and stop must use one independent lock, not the producer scope;
 *  - S2: every owned recognizer is destroyed exactly once, even when a guard
 *    already closed the handle;
 *  - S3: a stale capture or a late callback can never destroy or invalidate a
 *    newer capture.
 */
class SpeechCaptureLifecycleTest {

    private class FakeRecognizer {
        val destroyCount = AtomicInteger(0)

        fun destroy() {
            destroyCount.incrementAndGet()
        }
    }

    /** Mirrors the manager: the release token is destroyed one time only. */
    private fun release(lifecycle: SpeechCaptureLifecycle, capture: SpeechCaptureLifecycle.Capture?): FakeRecognizer? {
        val recognizer = lifecycle.release(capture) as FakeRecognizer?
        recognizer?.destroy()
        return recognizer
    }

    // S2: exactly-once destruction.
    @Test
    fun releaseReturnsTheRecognizerExactlyOnce() {
        val lifecycle = SpeechCaptureLifecycle()
        val capture = lifecycle.begin(handle = "h1")!!
        val recognizer = FakeRecognizer()
        assertTrue(lifecycle.attach(capture, recognizer))

        assertSame(recognizer, release(lifecycle, capture))
        assertNull("a repeated release must not destroy again", release(lifecycle, capture))

        assertEquals(1, recognizer.destroyCount.get())
    }

    // S2: a failed or repeated guard finish must not skip destruction.
    @Test
    fun releaseDestroysEvenWhenTheGuardAlreadyRejectedTheHandle() {
        val guard = MicrophoneCapture()
        val handle = guard.begin()!!
        assertTrue(guard.finish(handle))

        val lifecycle = SpeechCaptureLifecycle()
        val capture = lifecycle.begin(handle)!!
        val recognizer = FakeRecognizer()
        assertTrue(lifecycle.attach(capture, recognizer))

        // The guard already closed the handle; the owned recognizer still
        // has to be destroyed, and only once.
        assertSame(recognizer, release(lifecycle, capture))
        assertNull(release(lifecycle, capture))
        assertEquals(1, recognizer.destroyCount.get())
    }

    // S1/S2: an explicit stop returns the one owner and nothing else.
    @Test
    fun takeReturnsTheOneActiveCaptureAndClearsIt() {
        val lifecycle = SpeechCaptureLifecycle()
        val first = lifecycle.begin(handle = "h1")!!

        assertSame(first, lifecycle.take())
        assertNull(lifecycle.activeCapture)
        assertNull("a second stop has nothing to take", lifecycle.take())
    }

    // S2/S3: a stale release must not touch a newer capture.
    @Test
    fun staleCaptureCannotDestroyOrClearANewerCapture() {
        val lifecycle = SpeechCaptureLifecycle()
        val old = lifecycle.begin(handle = "old")!!
        val oldRecognizer = FakeRecognizer()
        assertTrue(lifecycle.attach(old, oldRecognizer))
        assertSame(old, lifecycle.take())
        assertSame(oldRecognizer, release(lifecycle, old))

        val new = lifecycle.begin(handle = "new")!!
        val newRecognizer = FakeRecognizer()
        assertTrue(lifecycle.attach(new, newRecognizer))

        // A late close of the old flow runs after the new start.
        assertNull("a stale capture must not release the new one", release(lifecycle, old))
        assertSame("the new capture keeps ownership", new, lifecycle.activeCapture)

        assertSame(newRecognizer, release(lifecycle, new))
        assertEquals(1, newRecognizer.destroyCount.get())
    }

    // S3: a recognizer that finishes creation after the capture became stale
    // must be rejected, so it can never hold the microphone of a newer start.
    @Test
    fun lateAttachOfAStaleCaptureIsRejected() {
        val lifecycle = SpeechCaptureLifecycle()
        val old = lifecycle.begin(handle = "old")!!
        assertSame(old, lifecycle.take())

        val new = lifecycle.begin(handle = "new")!!
        val newRecognizer = FakeRecognizer()

        assertFalse("a stale capture must not attach a recognizer", lifecycle.attach(old, FakeRecognizer()))
        assertTrue(lifecycle.attach(new, newRecognizer))
        assertSame(new, lifecycle.activeCapture)
    }

    // S1: concurrent start/stop keeps one owner and destroys each capture once.
    @Test
    fun concurrentStartStopReleasesEachCaptureExactlyOnce() {
        val lifecycle = SpeechCaptureLifecycle()
        val threads = 8
        val iterations = 400
        val pool = Executors.newFixedThreadPool(threads)
        val barrier = CyclicBarrier(threads)
        val recognizers = Collections.synchronizedList(mutableListOf<FakeRecognizer>())

        repeat(threads) { thread ->
            pool.submit {
                barrier.await()
                repeat(iterations) {
                    val capture = lifecycle.begin(handle = "h$thread") ?: return@repeat
                    val recognizer = FakeRecognizer()
                    if (lifecycle.attach(capture, recognizer)) {
                        recognizers.add(recognizer)
                        if (thread % 2 == 0) {
                            release(lifecycle, capture)
                        } else {
                            release(lifecycle, lifecycle.take())
                        }
                    } else {
                        // The capture became stale before the recognizer
                        // existed. The manager destroys that recognizer itself.
                        recognizer.destroy()
                    }
                }
            }
        }

        pool.shutdown()
        assertTrue("concurrent start/stop must finish", pool.awaitTermination(30, TimeUnit.SECONDS))
        recognizers.forEach { recognizer ->
            assertEquals("every owned recognizer is destroyed once", 1, recognizer.destroyCount.get())
        }
        assertNull("no capture is left behind", lifecycle.activeCapture)
    }
}
