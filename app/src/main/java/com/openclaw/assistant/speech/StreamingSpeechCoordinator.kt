package com.openclaw.assistant.speech

/**
 * Turns a token stream into speakable sentences, so TTS can start before the
 * full answer has arrived.
 *
 * Pure Kotlin: the caller feeds deltas and speaks the returned segments.
 */
class StreamingSpeechCoordinator(
    private val maxSegmentChars: Int = 220,
    private val minSegmentChars: Int = 12,
) {
    private val pending = StringBuilder()
    private var spoken = 0

    /** Number of segments returned for playback so far. */
    val spokenSegments: Int get() = spoken

    /** True when at least one segment was already handed to TTS. */
    val hasSpoken: Boolean get() = spoken > 0

    fun feed(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        pending.append(delta)
        return drain(completeSentencesOnly = true)
    }

    /** Remaining text at the end of the response. */
    fun flush(): String {
        val rest = pending.toString().trim()
        pending.setLength(0)
        return rest
    }

    fun reset() {
        pending.setLength(0)
        spoken = 0
    }

    private fun drain(completeSentencesOnly: Boolean): List<String> {
        val out = mutableListOf<String>()

        var boundary = lastSentenceBoundary()
        while (boundary > 0) {
            val segment = pending.substring(0, boundary).trim()
            pending.delete(0, boundary)
            if (segment.isNotEmpty()) {
                out += VoiceLanguage.splitForSpeech(segment, maxSegmentChars)
                spoken += out.size
            }
            boundary = lastSentenceBoundary()
        }

        if (!completeSentencesOnly) return out

        // A very long run without punctuation would delay speech too much.
        while (pending.length > maxSegmentChars * 2) {
            val window = pending.substring(0, maxSegmentChars)
            val cut = window.lastIndexOf(' ').takeIf { it > minSegmentChars } ?: maxSegmentChars
            val segment = pending.substring(0, cut).trim()
            pending.delete(0, cut)
            if (segment.isNotEmpty()) {
                out += segment
                spoken++
            }
        }
        return out
    }

    private fun lastSentenceBoundary(): Int {
        var boundary = -1
        for (ender in SENTENCE_ENDERS) {
            var index = pending.indexOf(ender)
            while (index >= 0) {
                val end = index + ender.length
                if (end >= minSegmentChars) boundary = maxOf(boundary, end)
                index = pending.indexOf(ender, index + 1)
            }
        }
        if (boundary < 0) return -1
        // Keep the character that follows the terminator when it is a space:
        // it belongs before the next sentence, not inside this one.
        return boundary
    }

    companion object {
        private val SENTENCE_ENDERS =
            listOf("。", "．", ".", "!", "?", "！", "？", "؟", "…", "\n")
    }
}
