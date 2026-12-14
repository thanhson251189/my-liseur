package com.chmouel.liseur.mytextfix

import com.chmouel.liseur.reader.chapterKey
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class TextFixFeatureTest {

    @Test
    fun `dropHiddenLinks drops links without mediaType and keeps children of hidden parent`() {
        val child = Link(href = Url("Text/c2.xhtml")!!, title = "Chương 2")
        val hiddenParent = Link(href = Url("Text/c1_dup.xhtml")!!, title = "Chương 1", children = listOf(child))
        val first = Link(href = Url("Text/c1.xhtml")!!, title = "Chương 1")
        val hidden = setOf(chapterKey(hiddenParent.href.resolve().removeFragment().toString()))
        val result = dropHiddenLinks(listOf(first, hiddenParent), hidden)
        assertEquals(listOf("Text/c1.xhtml", "Text/c2.xhtml"), result.map { it.href.toString() })
    }
}
