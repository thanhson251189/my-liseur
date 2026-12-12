package com.chmouel.liseur.myhyllm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyLanguagesTest {

    @Test
    fun `vi and en name the model card language names`() {
        assertEquals("Vietnamese", HyLanguages.nameFor("vi"))
        assertEquals("English", HyLanguages.nameFor("en"))
        assertEquals("Traditional Chinese", HyLanguages.nameFor("zh-Hant"))
    }

    @Test
    fun `an unmapped tag is refused`() {
        assertNull(HyLanguages.nameFor("xx"))
    }

    @Test
    fun `the prompt names the target and ends with the passage`() {
        val prompt = HyLanguages.prompt("Vietnamese", "他抬起头。")
        assertTrue(prompt.startsWith("Translate the following text into Vietnamese."))
        assertTrue(prompt.endsWith("他抬起头。"))
        assertTrue(prompt.contains("only output the translated result"))
    }

    @Test
    fun `the xianxia prompt demands the novel register and keeps the passage`() {
        val prompt = HyLanguages.prompt("Vietnamese", "他抬起头。", xianxia = true)
        assertTrue(prompt.contains("仙侠/修真文风"))
        assertTrue(prompt.contains("Trúc Cơ"))
        assertTrue(prompt.endsWith("他抬起头。"))
    }

    @Test
    fun `xianxia never leaks into non-vietnamese targets`() {
        val prompt = HyLanguages.prompt("English", "他抬起头。", xianxia = true)
        assertTrue(prompt.startsWith("Translate the following text into English."))
        assertTrue(!prompt.contains("仙侠"))
    }

    @Test
    fun `every listed target tag has a name`() {
        for (tag in HyLanguages.targets) {
            assertTrue("missing name for $tag", HyLanguages.nameFor(tag) != null)
        }
    }
}
