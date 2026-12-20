package com.chmouel.liseur.bilingualcolors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `hex to text keeps only the rgb channels`() {
        assertEquals("#345678", bilingualColorHex(0x12345678))
        assertEquals("#FFFFFF", bilingualColorHex(0xFFFFFFFF.toInt()))
    }

    @Test
    fun `hex parsing trims spaces and rejects wrong lengths or signs`() {
        assertEquals(0xFFAABBCC.toInt(), parseBilingualHex("  #AaBbCc  "))
        assertEquals(0xFF000000.toInt(), parseBilingualHex("000000"))
        assertNull(parseBilingualHex("#00FF0"))
        assertNull(parseBilingualHex("#00FF00X"))
        assertNull(parseBilingualHex("-0FF00"))
    }

    @Test
    fun `colors are the default only while both slots are unset`() {
        assertTrue(BilingualColors().isDefault)
        assertFalse(BilingualColors(original = 0xFF112233.toInt()).isDefault)
        assertFalse(BilingualColors(translation = 0xFF445566.toInt()).isDefault)
        assertFalse(BilingualColors(original = 0xFF112233.toInt(), translation = 0xFF445566.toInt()).isDefault)
    }
}
