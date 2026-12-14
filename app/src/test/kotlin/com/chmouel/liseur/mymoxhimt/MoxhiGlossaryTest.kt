package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiGlossaryTest {

    private val diep = MoxhiTerm(source = "叶尘", found = "trần diệp", wanted = "Diệp Trần")

    @Test
    fun `a term is only applied when the original names it`() {
        val answer = "Trần Diệp chậm rãi nâng tay lên."
        assertEquals("Diệp Trần chậm rãi nâng tay lên.", MoxhiGlossary.apply("叶尘缓缓抬起手。", answer, listOf(diep)))
        // The same words in a sentence the book did not name the character in stay put.
        assertEquals(answer, MoxhiGlossary.apply("老者缓缓抬起手。", answer, listOf(diep)))
    }

    @Test
    fun `every occurrence goes, whatever case the model used`() {
        val answer = "Trần Diệp nhìn trần diệp, rồi Trần Diệp cười."
        assertEquals(
            "Diệp Trần nhìn Diệp Trần, rồi Diệp Trần cười.",
            MoxhiGlossary.apply("叶尘看着叶尘，然后叶尘笑了。", answer, listOf(diep)),
        )
    }

    @Test
    fun `the longer rendering is settled before the shorter one inside it`() {
        val short = MoxhiTerm("叶", "diệp", "Diệp")
        val long = MoxhiTerm("叶尘", "trần diệp", "Diệp Trần")
        assertEquals(
            "Diệp Trần và Diệp",
            MoxhiGlossary.apply("叶尘与叶。", "trần diệp và diệp", listOf(short, long)),
        )
    }

    @Test
    fun `a term that already matches, is too short, or names nothing is left alone`() {
        val same = MoxhiTerm("叶尘", "Diệp Trần", "diệp trần")
        assertEquals("Việc này.", MoxhiGlossary.apply("叶尘。", "Việc này.", listOf(same)))
        val tiny = MoxhiTerm("剑", "g", "Kiếm")
        assertEquals("g kiếm.", MoxhiGlossary.apply("剑。", "g kiếm.", listOf(tiny)))
        assertEquals("Không gì.", MoxhiGlossary.apply("别的。", "Không gì.", listOf(diep)))
    }

    @Test
    fun `a word the model passed through untouched is caught too`() {
        // Measured on a phone: asked for the bare word the model answered "iPhonee",
        // but inside the sentence it wrote "iPhone". The learned rendering alone would
        // have missed it, so the source word itself is a shape worth swapping as well.
        val term = MoxhiTerm("iPhone", "iPhonee", "smartphone")
        assertEquals(
            "Hắn lấy ra smartphone chụp một tấm ảnh.",
            MoxhiGlossary.apply("他拿出iPhone拍了一张照片。", "Hắn lấy ra iPhone chụp một tấm ảnh.", listOf(term)),
        )
    }

    @Test
    fun `terms survive a round trip through storage`() {
        val terms = listOf(diep, MoxhiTerm("剑冢", "mộ kiếm", "Kiếm Trủng"))
        assertEquals(terms, MoxhiGlossary.decode(MoxhiGlossary.encode(terms)))
        assertEquals(emptyList<MoxhiTerm>(), MoxhiGlossary.decode(MoxhiGlossary.encode(emptyList())))
    }

    @Test
    fun `broken storage costs nothing`() {
        assertEquals(emptyList<MoxhiTerm>(), MoxhiGlossary.decode("not json"))
        assertEquals(emptyList<MoxhiTerm>(), MoxhiGlossary.decode("""[{"source":"","wanted":"x"}]"""))
        assertEquals(
            listOf(MoxhiTerm("叶尘", "", "Diệp Trần")),
            MoxhiGlossary.decode("""[{"source":"叶尘","wanted":"Diệp Trần"}]"""),
        )
    }

    @Test
    fun `short learned forms never rewrite the inside of another vietnamese word`() {
        val term = MoxhiTerm("梨", "lê", "Lê")
        assertEquals(
            "Hắn bước lên lầu nhìn quả Lê.",
            MoxhiGlossary.apply("他走上楼看着梨。", "Hắn bước lên lầu nhìn quả lê.", listOf(term)),
        )
    }

    @Test
    fun `source word still swaps even when bare found already matched wanted`() {
        val term = MoxhiTerm("iPhone", "smartphone", "smartphone")
        assertEquals(
            "Hắn cầm smartphone đi.",
            MoxhiGlossary.apply("他拿着iPhone走了。", "Hắn cầm iPhone đi.", listOf(term)),
        )
    }
}
