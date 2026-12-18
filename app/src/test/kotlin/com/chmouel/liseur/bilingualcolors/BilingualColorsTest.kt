package com.chmouel.liseur.bilingualcolors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BilingualColorsTest {
    @Test
    fun `hex helpers format and parse opaque colors`() {
        assertEquals("#FF8000", bilingualColorHex(0xFFFF8000.toInt()))
        assertEquals("#000000", bilingualColorHex(0xFF000000.toInt()))
        assertEquals(0xFF00FF00.toInt(), parseBilingualHex("#00ff00"))
        assertEquals(0xFF00FF00.toInt(), parseBilingualHex("00FF00"))
        assertNull(parseBilingualHex("#123"))
        assertNull(parseBilingualHex("zzzzzz"))
    }
}
