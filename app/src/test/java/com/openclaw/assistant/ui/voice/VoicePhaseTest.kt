package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePhaseTest {

    @Test
    fun idleWhenNothingHappens() {
        assertEquals(VoicePhase.IDLE, phase())
    }

    @Test
    fun listeningWinsOverThinking() {
        assertEquals(VoicePhase.LISTENING, phase(listening = true, thinking = true))
    }

    @Test
    fun preparingSpeechCountsAsSpeaking() {
        assertEquals(VoicePhase.SPEAKING, phase(preparingSpeech = true))
    }

    @Test
    fun speakingWinsOverThinking() {
        assertEquals(VoicePhase.SPEAKING, phase(thinking = true, speaking = true))
    }

    @Test
    fun errorOnlyWhenIdle() {
        assertEquals(VoicePhase.ERROR, phase(error = true))
        assertEquals(VoicePhase.LISTENING, phase(listening = true, error = true))
    }

    @Test
    fun flagsMatchPhase() {
        assertTrue(VoicePhase.LISTENING.isMicrophoneActive)
        assertFalse(VoicePhase.LISTENING.canBargeIn)
        assertTrue(VoicePhase.SPEAKING.canBargeIn)
        assertTrue(VoicePhase.THINKING.isBusy)
        assertFalse(VoicePhase.IDLE.isBusy)
    }

    private fun phase(
        listening: Boolean = false,
        thinking: Boolean = false,
        preparingSpeech: Boolean = false,
        speaking: Boolean = false,
        error: Boolean = false,
    ) = VoicePhase.from(listening, thinking, preparingSpeech, speaking, error)
}
