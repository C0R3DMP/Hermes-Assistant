package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousVoicePolicyHeadsetTest {

    @Test
    fun `resumeListenDelayMs uses fast handoff on headset and safe delay on speaker`() {
        assertEquals(
            ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_HEADSET_MS,
            ContinuousVoicePolicy.resumeListenDelayMs(isHeadsetConnected = true),
        )
        assertEquals(
            ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS,
            ContinuousVoicePolicy.resumeListenDelayMs(isHeadsetConnected = false),
        )
        assertTrue(
            ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_HEADSET_MS <
                ContinuousVoicePolicy.TTS_RESUME_LISTEN_DELAY_MS,
        )
    }

    @Test
    fun `shouldAllowAutoBargeIn requires headset and active unmuted loop`() {
        assertTrue(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = true,
                isHeadsetConnected = true,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = true,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = true,
                isHeadsetConnected = false,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = true,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = false,
                isHeadsetConnected = true,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = true,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = true,
                isHeadsetConnected = true,
                continuousVoiceLoop = true,
                isMuted = true,
                sessionOpen = true,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = true,
                isHeadsetConnected = true,
                continuousVoiceLoop = false,
                isMuted = false,
                sessionOpen = true,
            ),
        )
        assertFalse(
            ContinuousVoicePolicy.shouldAllowAutoBargeIn(
                bargeInEnabled = true,
                isHeadsetConnected = true,
                continuousVoiceLoop = true,
                isMuted = false,
                sessionOpen = false,
            ),
        )
    }
}
