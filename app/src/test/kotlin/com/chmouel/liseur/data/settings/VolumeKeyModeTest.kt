package com.chmouel.liseur.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyModeTest {

    @Test
    fun `every mode survives a round trip through its id`() {
        for (mode in VolumeKeyMode.entries) {
            assertEquals(mode, VolumeKeyMode.fromId(mode.id))
        }
    }

    @Test
    fun `an unknown id uses the fork default off behavior`() {
        // Fork hook (MY_CHANGES.md): VolumeKeyMode.Default is OFF in this fork.
        assertEquals(VolumeKeyMode.OFF, VolumeKeyMode.Default)
        assertEquals(VolumeKeyMode.OFF, VolumeKeyMode.fromId(null))
        assertEquals(VolumeKeyMode.OFF, VolumeKeyMode.fromId("sideways"))
    }

    @Test
    fun `fork reading defaults start in scroll mode with volume keys off`() {
        // Fork hook (MY_CHANGES.md): pure JVM check for AppSettings defaults.
        val defaults = AppSettings()
        assertTrue(defaults.scrollMode)
        assertEquals(VolumeKeyMode.OFF, defaults.volumeKeyMode)
    }

    @Test
    fun `each mode chooses the correct volume key direction`() {
        assertEquals(true, VolumeKeyMode.ON.forwardFor(isVolumeDown = true))
        assertEquals(false, VolumeKeyMode.ON.forwardFor(isVolumeDown = false))
        assertNull(VolumeKeyMode.OFF.forwardFor(isVolumeDown = true))
        assertNull(VolumeKeyMode.OFF.forwardFor(isVolumeDown = false))
        assertEquals(false, VolumeKeyMode.REVERSED.forwardFor(isVolumeDown = true))
        assertEquals(true, VolumeKeyMode.REVERSED.forwardFor(isVolumeDown = false))
    }
}
