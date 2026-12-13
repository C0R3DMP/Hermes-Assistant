package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceUiStatusTest {

    @Test
    fun phasesMapOneToOne() {
        assertEquals(VoiceUiStatus.IDLE, VoiceUiStatusResolver.resolve(VoicePhase.IDLE, false))
        assertEquals(VoiceUiStatus.LISTENING, VoiceUiStatusResolver.resolve(VoicePhase.LISTENING, false))
        assertEquals(VoiceUiStatus.THINKING, VoiceUiStatusResolver.resolve(VoicePhase.THINKING, false))
        assertEquals(VoiceUiStatus.SPEAKING, VoiceUiStatusResolver.resolve(VoicePhase.SPEAKING, false))
        assertEquals(VoiceUiStatus.ERROR, VoiceUiStatusResolver.resolve(VoicePhase.ERROR, false))
    }

    @Test
    fun localCommandWinsOverWaitingForServer() {
        assertEquals(VoiceUiStatus.LOCAL, VoiceUiStatusResolver.resolve(VoicePhase.THINKING, true))
    }

    @Test
    fun localCommandShowsWhenIdle() {
        assertEquals(VoiceUiStatus.LOCAL, VoiceUiStatusResolver.resolve(VoicePhase.IDLE, true))
    }

    @Test
    fun speakingKeepsItsOwnState() {
        assertEquals(VoiceUiStatus.SPEAKING, VoiceUiStatusResolver.resolve(VoicePhase.SPEAKING, true))
    }

    @Test
    fun listeningKeepsItsOwnState() {
        assertEquals(VoiceUiStatus.LISTENING, VoiceUiStatusResolver.resolve(VoicePhase.LISTENING, true))
    }

    @Test
    fun errorKeepsItsOwnState() {
        assertEquals(VoiceUiStatus.ERROR, VoiceUiStatusResolver.resolve(VoicePhase.ERROR, true))
    }

    @Test
    fun flagsMatchStatus() {
        assertTrue(VoiceUiStatus.LOCAL.isLocal)
        assertFalse(VoiceUiStatus.THINKING.isLocal)
        assertTrue(VoiceUiStatus.LISTENING.isMicrophoneActive)
        assertFalse(VoiceUiStatus.SPEAKING.isMicrophoneActive)
    }
}
