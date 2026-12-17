package com.openclaw.assistant.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionForegroundServiceOwnerTest {

    @Test
    fun `first acquire starts service and last release stops it`() {
        val tracker = SessionForegroundService.Companion.OwnerTracker()
        assertTrue(tracker.acquire(SessionForegroundService.OWNER_CHAT))
        assertFalse(tracker.acquire(SessionForegroundService.OWNER_CHAT))
        assertTrue(tracker.hasActive())

        assertTrue(tracker.release(SessionForegroundService.OWNER_CHAT))
        assertFalse(tracker.hasActive())
        assertFalse(tracker.release(SessionForegroundService.OWNER_CHAT))
    }

    @Test
    fun `overlapping owners do not stop service prematurely`() {
        val tracker = SessionForegroundService.Companion.OwnerTracker()
        assertTrue(tracker.acquire(SessionForegroundService.OWNER_SESSION))
        assertFalse(tracker.acquire(SessionForegroundService.OWNER_CHAT))

        assertFalse(tracker.release(SessionForegroundService.OWNER_CHAT))
        assertTrue(tracker.hasActive())

        assertTrue(tracker.release(SessionForegroundService.OWNER_SESSION))
        assertFalse(tracker.hasActive())
    }

    @Test
    fun `clear resets active owners after system stop`() {
        val tracker = SessionForegroundService.Companion.OwnerTracker()
        tracker.acquire(SessionForegroundService.OWNER_CHAT)
        tracker.acquire(SessionForegroundService.OWNER_SESSION)

        tracker.clear()

        assertFalse(tracker.hasActive())
        assertTrue(tracker.acquire(SessionForegroundService.OWNER_CHAT))
    }
}
