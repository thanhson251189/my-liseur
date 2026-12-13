package com.chmouel.liseur.mytts

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class MyReadAloudSpeedTest {
    @Test
    fun `the range runs 0_5 to 3 in tenth steps`() {
        assertEquals(0.5f, MyReadAloudSpeed.STEPS.first())
        assertEquals(3f, MyReadAloudSpeed.STEPS.last())
        assertEquals(26, MyReadAloudSpeed.STEPS.size)
        assertEquals(0.6f, MyReadAloudSpeed.STEPS[1])
        assertEquals(1.3f, MyReadAloudSpeed.STEPS[8])
    }

    @Test
    fun `a stored speed plays at the nearest tenth`() {
        assertEquals(1.3f, MyReadAloudSpeed.of(1.3f))
        assertEquals(1.3f, MyReadAloudSpeed.of(1.26f))
        assertEquals(0.9f, MyReadAloudSpeed.of(0.94f))
        assertEquals(3f, MyReadAloudSpeed.of(5f))
        assertEquals(0.5f, MyReadAloudSpeed.of(0f))
        assertEquals(1f, MyReadAloudSpeed.of(Float.NaN))
    }

    @Test
    fun `next cycles through the tenths and wraps`() {
        assertEquals(0.6f, MyReadAloudSpeed.next(0.5f))
        assertEquals(1.1f, MyReadAloudSpeed.next(1f))
        assertEquals(3f, MyReadAloudSpeed.next(2.9f))
        assertEquals(0.5f, MyReadAloudSpeed.next(3f))
        assertEquals(1.4f, MyReadAloudSpeed.next(1.26f))
    }

    @Test
    fun `a speed is written as the reader's language writes numbers`() {
        assertEquals("1", MyReadAloudSpeed.number(1f, Locale.US))
        assertEquals("1.3", MyReadAloudSpeed.number(1.3f, Locale.US))
        assertEquals("0,5", MyReadAloudSpeed.number(0.5f, Locale.FRANCE))
        assertEquals("1.2×", MyReadAloudSpeed.commandLabel(1.25f, Locale.US))
    }
}
