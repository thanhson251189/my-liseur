package com.chmouel.liseur.myenmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChineseClauseSplitterTest {

    @Test
    fun `returns null for short sentences and sentences without clause delimiters`() {
        assertNull(ChineseClauseSplitter.split("「不要紧张，你成绩这么好，一定能过的。」"))
        assertNull(ChineseClauseSplitter.split("这是一个非常非常长但是完全没有逗号或者分号来分割的中文句子。"))
        assertNull(ChineseClauseSplitter.split("   "))
    }

    @Test
    fun `unwraps outer dialogue quotes, splits long Chinese line, converts mid comma, and rejoins`() {
        val source = "「手术费的事情不用担心，妈找了个新兼职，一定会帮你凑齐的，你踏踏实实参加面试。」"
        val plan = ChineseClauseSplitter.split(source)
        assertNotNull(plan)
        plan!!
        assertEquals("“", plan.leadingQuote)
        assertEquals("”", plan.trailingQuote)
        assertEquals(
            listOf(
                "手术费的事情不用担心，妈找了个新兼职。",
                "一定会帮你凑齐的，你踏踏实实参加面试。",
            ),
            plan.clauses,
        )
        assertEquals(
            "“Don't worry. Make sure you attend the interview.”",
            ChineseClauseSplitter.join(plan, listOf("Don't worry.", "Make sure you attend the interview.")),
        )
    }

    @Test
    fun `does not unwrap separate quoted segments inside one line`() {
        val source = "「你先别急，事情总有办法解决的。」他停了一下，又继续说道「明天早上我们再一起过去看看。」"
        val plan = ChineseClauseSplitter.split(source)
        assertNotNull(plan)
        plan!!
        assertEquals("", plan.leadingQuote)
        assertEquals("", plan.trailingQuote)
    }

    @Test
    fun `does not split numeric commas like 1,000`() {
        val source = "这次的奖金大约有1,000,000元人民币左右，而且全部都是免税直接打入他的银行卡里面的。"
        val plan = ChineseClauseSplitter.split(source)
        assertNotNull(plan)
        plan!!
        assertEquals(2, plan.clauses.size)
        assertEquals("这次的奖金大约有1,000,000元人民币左右。", plan.clauses[0])
    }
}
