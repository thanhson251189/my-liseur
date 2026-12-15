package com.chmouel.liseur.myupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyForkVersionTest {

    @Test
    fun `fork tags parse with their fork number`() {
        assertEquals(
            MyForkVersion(0, 37, 0, 1),
            MyForkVersion.parseTag("v0.37.0-fork.1"),
        )
        assertEquals(
            MyForkVersion(0, 37, 0, 12),
            MyForkVersion.parseTag("v0.37.0-fork.12"),
        )
    }

    @Test
    fun `plain upstream tags parse with fork zero`() {
        assertEquals(MyForkVersion(0, 38, 0, 0), MyForkVersion.parseTag("v0.38.0"))
    }

    @Test
    fun `prerelease and malformed tags are not versions`() {
        assertNull(MyForkVersion.parseTag("v0.37.0-rc.1"))
        assertNull(MyForkVersion.parseTag("v0.37.0-nightly.20261213"))
        assertNull(MyForkVersion.parseTag("v0.37.0-fork"))
        assertNull(MyForkVersion.parseTag("0.37.0-fork.1"))
        assertNull(MyForkVersion.parseTag("v0.37-fork.1"))
        assertNull(MyForkVersion.parseTag("fork.2"))
        assertNull(MyForkVersion.parseTag(""))
    }

    @Test
    fun `fork numbers order within the same upstream version`() {
        val fork1 = MyForkVersion.parseTag("v0.37.0-fork.1")!!
        val fork2 = MyForkVersion.parseTag("v0.37.0-fork.2")!!
        assertTrue(fork1 < fork2)
        assertEquals(0, fork2.compareTo(MyForkVersion(0, 37, 0, 2)))
    }

    @Test
    fun `a newer upstream version wins over any fork number`() {
        val fork99 = MyForkVersion.parseTag("v0.37.0-fork.99")!!
        val nextFork1 = MyForkVersion.parseTag("v0.37.1-fork.1")!!
        val plainNext = MyForkVersion.parseTag("v0.38.0")!!
        assertTrue(fork99 < nextFork1)
        assertTrue(fork99 < plainNext)
    }

    @Test
    fun `installed combines versionName with the embedded fork build`() {
        assertEquals(
            MyForkVersion(0, 37, 0, 2),
            MyForkVersion.installed("0.37.0", forkBuild = 2),
        )
        assertEquals("0.37.0-fork.2", MyForkVersion.installed("0.37.0", 2)!!.label)
        assertEquals("0.37.0", MyForkVersion.installed("0.37.0", 0)!!.label)
    }

    @Test
    fun `a fork number spelled into versionName beats the embedded build`() {
        assertEquals(
            MyForkVersion(0, 37, 0, 5),
            MyForkVersion.installed("0.37.0-fork.5", forkBuild = 2),
        )
    }

    @Test
    fun `debug suffixes still read the upstream triple`() {
        assertEquals(
            MyForkVersion(0, 37, 0, 2),
            MyForkVersion.installed("0.37.0-dev", forkBuild = 2),
        )
        assertNull(MyForkVersion.installed("dev", forkBuild = 2))
    }

    @Test
    fun `the fork1 app with no embedded build is offered the next fork`() {
        // fork.1 shipped before FORK_BUILD existed; on such a build the
        // field reads 0 in the updater's comparison, and fork.2 wins.
        val running = MyForkVersion.installed("0.37.0", forkBuild = 0)!!
        val offered = MyForkVersion.parseTag("v0.37.0-fork.2")!!
        assertTrue(offered > running)
    }

    @Test
    fun `a build is never offered its own tag`() {
        val running = MyForkVersion.installed("0.37.0", forkBuild = 2)!!
        val offered = MyForkVersion.parseTag("v0.37.0-fork.2")!!
        assertEquals(0, offered.compareTo(running))
    }

    @Test
    fun `integer overflow in tag or versionName returns null instead of throwing`() {
        assertNull(MyForkVersion.parseTag("v99999999999999.0.0-fork.1"))
        assertNull(MyForkVersion.parseTag("v0.37.0-fork.99999999999999"))
        assertNull(MyForkVersion.installed("99999999999999.0.0", forkBuild = 1))
    }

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
}
