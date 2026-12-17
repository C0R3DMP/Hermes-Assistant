package com.openclaw.assistant.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun sameCommitShaIsNotAnUpdate() {
        assertFalse(
            UpdateChecker.isNewerVersion(
                current = "0.2.0-beta-26-gb664337",
                latest = "0.2.1-stage1-android-stt-lifecycle-b664337",
            ),
        )
    }

    @Test
    fun differentCommitShaReportsUpdate() {
        assertTrue(
            UpdateChecker.isNewerVersion(
                current = "0.2.0-beta-26-gb664337",
                latest = "0.2.1-stage1-android-stt-lifecycle-7c7c2b3",
            ),
        )
    }

    @Test
    fun dirtySuffixStillMatchesCommitSha() {
        assertFalse(
            UpdateChecker.isNewerVersion(
                current = "0.2.0-beta-26-gb664337-dirty",
                latest = "0.2.1-stage1-android-stt-lifecycle-b664337",
            ),
        )
    }

    @Test
    fun semverComparisonStillWorksForTaggedReleases() {
        assertTrue(UpdateChecker.isNewerVersion("0.2.0", "0.2.1"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.1", "0.2.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.1", "0.2.1"))
    }
}
