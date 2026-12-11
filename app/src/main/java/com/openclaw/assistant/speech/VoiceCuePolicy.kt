package com.openclaw.assistant.speech

import android.media.AudioManager

/**
 * Decides whether a waiting/feedback cue may play.
 *
 * The cue must follow the user's setting and the phone's silent mode, and it
 * must stay silent when media volume is zero.
 */
object VoiceCuePolicy {

    fun shouldPlay(
        enabled: Boolean,
        ringerMode: Int,
        musicVolume: Int,
    ): Boolean {
        if (!enabled) return false
        if (ringerMode == AudioManager.RINGER_MODE_SILENT) return false
        if (ringerMode == AudioManager.RINGER_MODE_VIBRATE) return false
        return musicVolume > 0
    }
}

/** The short, original cues used by Voice Mode. */
enum class VoiceCue {
    /** Microphone is open. Two soft rising notes. */
    LISTENING,

    /** Request sent, waiting for the model. One low note. */
    PROCESSING,

    /** The answer starts. One short high note. */
    RESPONSE,
}
