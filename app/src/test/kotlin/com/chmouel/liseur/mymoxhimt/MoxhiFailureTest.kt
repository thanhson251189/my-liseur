package com.chmouel.liseur.mymoxhimt

import com.chmouel.liseur.translate.TranslationError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxhiFailureTest {
    @Test
    fun `an unexpected model stumble becomes a reportable failure named only by its class`() {
        val error = moxhiFailure(IllegalArgumentException("trim_meta keep_ids do not contain the eos token"))
        assertTrue(error is TranslationError.Failed)
        assertEquals("The translator failed: moxhi IllegalArgumentException", error.message)
        // The message never carries what the model was working on.
        assertTrue(error.message!!.length < 60)
    }

    @Test
    fun `a translation error is reported as itself, not wrapped`() {
        val original = TranslationError.NotDownloaded()
        assertSame(original, moxhiFailure(original))
    }
}
