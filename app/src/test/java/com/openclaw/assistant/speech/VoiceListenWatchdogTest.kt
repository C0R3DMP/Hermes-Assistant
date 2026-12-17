package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * S7: the listening watchdog is a named, configurable value. 120 seconds stays
 * the default, so an install that never changes the setting keeps the old
 * behaviour exactly.
 */
class VoiceListenWatchdogTest {

    @Test
    fun defaultWatchdogIs120Seconds() {
        assertEquals(120_000L, VoiceListenWatchdog.DEFAULT_MS)
        assertEquals(120_000L, VoiceListenWatchdog.effective(VoiceListenWatchdog.DEFAULT_MS))
    }

    @Test
    fun configuredValueIsUsed() {
        assertEquals(90_000L, VoiceListenWatchdog.effective(90_000L))
    }

    @Test
    fun invalidConfiguredValueFallsBackToTheDefault() {
        assertEquals(120_000L, VoiceListenWatchdog.effective(0L))
        assertEquals(120_000L, VoiceListenWatchdog.effective(-5_000L))
        assertEquals(120_000L, VoiceListenWatchdog.effective(VoiceListenWatchdog.MIN_MS - 1L))
    }
}
