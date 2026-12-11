package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingSpeechCoordinatorTest {

    @Test
    fun speaksCompleteSentenceBeforeStreamEnds() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        assertTrue(coordinator.feed("Hello there").isEmpty())
        val segments = coordinator.feed(". This is the answer")
        assertEquals(listOf("Hello there."), segments)
        assertTrue(coordinator.hasSpoken)
    }

    @Test
    fun keepsIncompleteSentenceForLater() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        val segments = coordinator.feed("The result is")
        assertTrue(segments.isEmpty())
        assertEquals("The result is", coordinator.flush().trim())
    }

    @Test
    fun earlierDeltaSegmentFlushContainsOnlyTail() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        coordinator.feed("First sentence. Second part")
        assertEquals("Second part", coordinator.flush())
        assertEquals(1, coordinator.spokenSegments)
    }

    @Test
    fun arabicQuestionMarkEndsSegment() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        val segments = coordinator.feed("كيف حالك؟ أنا بخير")
        assertEquals(listOf("كيف حالك؟"), segments)
    }

    @Test
    fun noDuplicatePlaybackAcrossDeltas() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        val first = coordinator.feed("One sentence. ")
        val second = coordinator.feed("Another sentence. ")
        assertEquals(listOf("One sentence."), first)
        assertEquals(listOf("Another sentence."), second)
        assertEquals(2, coordinator.spokenSegments)
        assertEquals("", coordinator.flush())
    }

    @Test
    fun resetClearsPendingAndCounter() {
        val coordinator = StreamingSpeechCoordinator(minSegmentChars = 5)
        coordinator.feed("Sentence one. left over")
        coordinator.reset()
        assertFalse(coordinator.hasSpoken)
        assertEquals("", coordinator.flush())
    }

    @Test
    fun longRunWithoutPunctuationIsCut() {
        val coordinator = StreamingSpeechCoordinator(maxSegmentChars = 40, minSegmentChars = 5)
        val text = "word ".repeat(60)
        val segments = coordinator.feed(text)
        assertTrue(segments.isNotEmpty())
        assertTrue(segments.all { it.length <= 40 })
    }
}
