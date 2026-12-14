package com.openclaw.assistant.speech

/**
 * Watchdog for one listening turn of the continuous voice loop.
 *
 * The recognizer can fail to report any result (for example when the device is
 * locked). The voice session then stops waiting after this time. The value is a
 * named setting: 120 seconds is the default and keeps the previous behaviour.
 *
 * Scope of the setting (S7): it is an **internal preference**, not a user-facing
 * setting. It is read from [com.openclaw.assistant.data.SettingsRepository] and
 * no screen shows or changes it, so a normal install always uses the 120 second
 * default. A later stage can add a control without changing the key or the
 * default.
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
