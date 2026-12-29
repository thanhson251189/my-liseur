package com.chmouel.liseur.myupdate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyUpdateAutoCheckTest {

    @Test
    fun `shouldAutoCheck enforces OFF, DAILY 24h gate, and ON_LAUNCH cold-start plus resume cooldown`() {
        val day = 24L * 60 * 60 * 1000
        val cooldown = 60_000L
        val now = 1_000_000_000L

        assertFalse(shouldAutoCheck(MyUpdateCheckMode.OFF, now, 0L, 0L, fromResume = false))
        assertFalse(shouldAutoCheck(MyUpdateCheckMode.OFF, now, 0L, 0L, fromResume = true))

        assertTrue(shouldAutoCheck(MyUpdateCheckMode.DAILY, now, 0L, 0L, fromResume = false))
        assertFalse(shouldAutoCheck(MyUpdateCheckMode.DAILY, now, now - 1_000L, 0L, fromResume = false))
        assertTrue(shouldAutoCheck(MyUpdateCheckMode.DAILY, now, now - day, 0L, fromResume = false))
        assertTrue(shouldAutoCheck(MyUpdateCheckMode.DAILY, now, now + 5_000L, 0L, fromResume = false))

        // Cold launch always checks even if persisted check happened 1s ago.
        assertTrue(shouldAutoCheck(MyUpdateCheckMode.ON_LAUNCH, now, now - 1_000L, 0L, fromResume = false))
        // Immediate rotation or quick resume within 60s stays quiet.
        assertFalse(shouldAutoCheck(MyUpdateCheckMode.ON_LAUNCH, now, now - 1_000L, now - 10_000L, fromResume = false))
        assertFalse(shouldAutoCheck(MyUpdateCheckMode.ON_LAUNCH, now, now - 1_000L, now - 10_000L, fromResume = true))
        // Returning after cooldown re-checks automatically.
        assertTrue(shouldAutoCheck(MyUpdateCheckMode.ON_LAUNCH, now, now - cooldown, now - cooldown, fromResume = true))
    }

    @Test
    fun `resolvePendingCheckAction replaces stale pending APK when a newer release exists`() {
        val v1 = MyForkVersion(0, 40, 0, 22)
        val v2 = MyForkVersion(0, 40, 0, 23)

        assertTrue(
            resolvePendingCheckAction(
                ready = false,
                pendingTag = "v0.40.0-fork.22",
                pendingVersion = v1,
                releaseTag = "v0.40.0-fork.23",
                releaseVersion = v2,
                fileExists = true,
                wasReady = true,
            ) == PendingCheckAction.CLEAR_AND_OFFER,
        )
        assertTrue(
            resolvePendingCheckAction(
                ready = false,
                pendingTag = "v0.40.0-fork.23",
                pendingVersion = v2,
                releaseTag = "v0.40.0-fork.22",
                releaseVersion = v1,
                fileExists = true,
                wasReady = true,
            ) == PendingCheckAction.KEEP_READY,
        )
        assertTrue(
            resolvePendingCheckAction(
                ready = true,
                pendingTag = "v0.40.0-fork.23",
                pendingVersion = v2,
                releaseTag = "v0.40.0-fork.23",
                releaseVersion = v2,
                fileExists = true,
                wasReady = true,
            ) == PendingCheckAction.KEEP_READY,
        )
    }
}
