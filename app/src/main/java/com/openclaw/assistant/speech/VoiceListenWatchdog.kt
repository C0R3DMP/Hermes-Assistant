package com.openclaw.assistant.speech

/**
 * Watchdog for one listening turn of the continuous voice loop.
 *
 * The recognizer can fail to report any result (for example when the device is
 * locked). The voice session then stops waiting after this time. The value is a
 * named setting: 120 seconds is the default and keeps the previous behaviour.
 */
object VoiceListenWatchdog {

    /** Default watchdog: 120 seconds. */
    const val DEFAULT_MS = 120_000L

    /** Values below this are treated as a missing setting. */
    const val MIN_MS = 5_000L

    /** The configured watchdog, or [DEFAULT_MS] when the value is not usable. */
    fun effective(configuredMs: Long): Long =
        if (configuredMs < MIN_MS) DEFAULT_MS else configuredMs
}
