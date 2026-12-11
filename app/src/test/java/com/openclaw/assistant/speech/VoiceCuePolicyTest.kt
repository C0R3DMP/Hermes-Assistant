package com.openclaw.assistant.speech

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCuePolicyTest {

    @Test
    fun playsInNormalModeWithVolume() {
        assertTrue(
            VoiceCuePolicy.shouldPlay(
                enabled = true,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
                musicVolume = 5,
            ),
        )
    }

    @Test
    fun staysSilentWhenDisabled() {
        assertFalse(
            VoiceCuePolicy.shouldPlay(
                enabled = false,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
                musicVolume = 5,
            ),
        )
    }

    @Test
    fun staysSilentInSilentMode() {
        assertFalse(
            VoiceCuePolicy.shouldPlay(
                enabled = true,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
                musicVolume = 5,
            ),
        )
    }

    @Test
    fun staysSilentInVibrateMode() {
        assertFalse(
            VoiceCuePolicy.shouldPlay(
                enabled = true,
                ringerMode = AudioManager.RINGER_MODE_VIBRATE,
                musicVolume = 5,
            ),
        )
    }

    @Test
    fun staysSilentAtZeroVolume() {
        assertFalse(
            VoiceCuePolicy.shouldPlay(
                enabled = true,
                ringerMode = AudioManager.RINGER_MODE_NORMAL,
                musicVolume = 0,
            ),
        )
    }
}
