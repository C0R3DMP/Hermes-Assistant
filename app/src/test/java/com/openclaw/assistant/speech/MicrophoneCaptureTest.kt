package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Microphone ownership and late-callback protection, without Android.
 *
 * Every test here guards the bug of Milestone 3.2: the privacy indicator stayed
 * green because a closed capture could still emit and the resource was released
 * again, or not at all.
 */
class MicrophoneCaptureTest {

    @Test
    fun beginStartsOneCapture() {
        val capture = MicrophoneCapture()

        val handle = capture.begin()

        assertNotNull(handle)
        assertEquals(MicrophoneCapture.State.STARTING, capture.state)
        assertTrue(capture.isOpen)
        assertTrue(capture.canEmit(handle!!))
    }

    @Test
    fun secondBeginIsRejectedWhileTheFirstCaptureIsOpen() {
        val capture = MicrophoneCapture()
        val first = capture.begin()!!

        val second = capture.begin()

        assertNull("two recognizers must never hold the microphone", second)
        assertTrue(capture.canEmit(first))
    }

    @Test
    fun stopReleasesExactlyOnce() {
        val capture = MicrophoneCapture()
        val handle = capture.begin()!!

        val firstStop = capture.finish(handle)
        val secondStop = capture.finish(handle)

        assertTrue("the owner releases the recognizer on the first stop", firstStop)
        assertFalse("a repeated stop must not release again", secondStop)
        assertEquals(MicrophoneCapture.State.CLOSED, capture.state)
        assertTrue(capture.isClosed)
        assertFalse(capture.isOpen)
    }

    @Test
    fun closedCaptureRejectsLateCallbacks() {
        val capture = MicrophoneCapture()
        val handle = capture.begin()!!
        capture.markListening(handle)
        capture.finish(handle)

        assertFalse("onResults after close must not reach the collector", capture.canEmit(handle))
        assertFalse("onRmsChanged after close must not move the orb", capture.canEmit(handle))
        assertFalse(capture.markProcessing(handle))
    }

    @Test
    fun staleFlowCannotCloseANewerCapture() {
        val capture = MicrophoneCapture()
        val oldHandle = capture.begin()!!
        capture.finish(oldHandle)

        val newHandle = capture.begin()!!
        assertTrue(capture.canEmit(newHandle))

        // The old flow's awaitClose runs late.
        val staleStop = capture.finish(oldHandle)

        assertFalse("a stale flow must not release the new capture", staleStop)
        assertTrue("the new capture keeps the microphone", capture.canEmit(newHandle))
        assertTrue(capture.isOpen)
    }

    @Test
    fun explicitStartAfterCloseOpensANewCapture() {
        val capture = MicrophoneCapture()
        val first = capture.begin()!!
        capture.finish(first)

        val second = capture.begin()

        assertNotNull("a new user action may open a new capture", second)
        assertFalse(capture.isClosed)
        assertTrue(capture.canEmit(second!!))
        assertFalse(capture.canEmit(first))
    }

    @Test
    fun stateFollowsTheRecognizerEvents() {
        val capture = MicrophoneCapture()
        val handle = capture.begin()!!

        capture.markListening(handle)
        assertEquals(MicrophoneCapture.State.LISTENING, capture.state)

        capture.markProcessing(handle)
        assertEquals(MicrophoneCapture.State.PROCESSING, capture.state)
        assertTrue(capture.canEmit(handle))

        // Ended speech still allows the final result.
        capture.finish(handle)
        assertEquals(MicrophoneCapture.State.CLOSED, capture.state)
    }
}
