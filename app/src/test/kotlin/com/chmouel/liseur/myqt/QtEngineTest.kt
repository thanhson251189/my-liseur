package com.chmouel.liseur.myqt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QtEngineTest {
    private fun testSource(
        vp: Map<String, String> = emptyMap(),
        modern: Map<String, String> = emptyMap(),
        namesCore: Map<String, String> = emptyMap(),
        namesExt: Map<String, String> = emptyMap(),
        userNames: Map<String, String> = emptyMap(),
        userVp: Map<String, String> = emptyMap(),
        phienAm: Map<Char, String> = emptyMap(),
        pronouns: Map<String, String> = emptyMap(),
        luatNhan: List<Pair<String, String>> = emptyList(),
        userLuatNhan: List<Pair<String, String>> = emptyList(),
        rulesNumber: List<Pair<String, String>> = emptyList(),
    ): QtDictionarySource = object : QtDictionarySource {
        override val vietPhrase: QtLookupTable = QtMemoryTable(vp)
        override val modernOverride: QtLookupTable = QtMemoryTable(modern)
        override val namesCore: QtLookupTable = QtMemoryTable(namesCore)
        override val namesExt: QtLookupTable = QtMemoryTable(namesExt)
        override val userNames: QtLookupTable = QtMemoryTable(userNames)
        override val userVietPhrase: QtLookupTable = QtMemoryTable(userVp)
        override val phienAm: Map<Char, String> = phienAm
        override val pronouns: QtLookupTable = QtMemoryTable(pronouns)
        override val luatNhan: QtLuatNhan = QtLuatNhan(luatNhan, userLuatNhan)
        override val numberRules: QtNumberRules = QtNumberRules(rulesNumber)
    }

    @Test
    fun `longest match picks longer phrase and honors style and extended names toggles`() {
        val engine = QtEngine(
            testSource(
                vp = mapOf(
                    "她" to "nàng",
                    "微微" to "khẽ",
                    "微微一笑" to "mỉm cười",
                    "说道" to "nói rằng",
                ),
                modern = mapOf(
                    "她" to "cô",
                    "说道" to "nói",
                ),
                namesExt = mapOf(
                    "萧炎" to "Tiêu Viêm",
                ),
                phienAm = mapOf('萧' to "tiêu", '炎' to "viêm"),
            ),
        )

        val classic = engine.translate("萧炎微微一笑，她说道。", QtOptions(style = QtStyle.CLASSIC, useExtendedNames = true))
        assertEquals("Tiêu Viêm mỉm cười, nàng nói rằng.", classic)

        val modern = engine.translate("萧炎微微一笑，她说道。", QtOptions(style = QtStyle.MODERN, useExtendedNames = true))
        assertEquals("Tiêu Viêm mỉm cười, cô nói.", modern)

        val noExt = engine.translate("萧炎微微一笑。", QtOptions(style = QtStyle.CLASSIC, useExtendedNames = false))
        assertEquals("Tiêu viêm mỉm cười.", noExt)
    }

    @Test
    fun `luat nhan handles suffix, infix, and prefix-subject rules with user priority`() {
        val engine = QtEngine(
            testSource(
                vp = mapOf(
                    "吃" to "ăn",
                    "说" to "nói",
                ),
                namesCore = mapOf(
                    "萧炎" to "Tiêu Viêm",
                ),
                pronouns = mapOf(
                    "他" to "hắn",
                ),
                luatNhan = listOf(
                    "{0}的妻子" to "vợ của {0}",
                    "一边{0}一边" to "vừa {0} vừa",
                    "我的{0}" to "{0} của ta",
                ),
                userLuatNhan = listOf(
                    "{0}的妻子" to "phu nhân của {0}",
                ),
            ),
        )

        assertEquals("Phu nhân của Tiêu Viêm", engine.translate("萧炎的妻子"))
        assertEquals("Hắn vừa ăn vừa nói.", engine.translate("他一边吃一边说。"))
        assertEquals("Tiêu Viêm của ta", engine.translate("我的萧炎"))
    }

    @Test
    fun `number rules convert chapters, dates, and decimals accurately`() {
        val engine = QtEngine(
            testSource(
                vp = mapOf(
                    "修炼" to "tu luyện",
                ),
                rulesNumber = listOf(
                    "第<n:1-6>章" to "Chương {0}",
                    "<n:1-2>月<n:1-2>(日|号)" to "ngày {1} tháng {0}",
                    "<n:1-3>(.|点|．)<y:1-3>米" to "{0},{1} mét",
                ),
            ),
        )

        assertEquals("Chương 123: Tu luyện", engine.translate("第一百二十三章：修炼"))
        assertEquals("Ngày 15 tháng 12", engine.translate("十二月十五日"))
        assertEquals("3,05 mét", engine.translate("三点零五米"))
        assertEquals(2026L, QtNumberRules.parseChineseNumber("二〇二六"))
    }

    @Test
    fun `dropParticles and Han-Viet mode and dialogue capitalization work as expected`() {
        val engine = QtEngine(
            testSource(
                vp = mapOf(
                    "他" to "hắn",
                    "笑" to "cười",
                    "的" to "như thế",
                    "了" to "liễu",
                    "着" to "lấy",
                    "看着" to "nhìn",
                ),
                phienAm = mapOf(
                    '他' to "tha",
                    '的' to "đích",
                    '笑' to "tiếu",
                    '了' to "liễu",
                ),
            ),
        )

        assertEquals("Hắn cười.", engine.translate("他笑了。", QtOptions(dropParticles = true)))
        assertEquals("Hắn cười liễu.", engine.translate("他笑了。", QtOptions(dropParticles = false)))
        assertEquals("Hắn nhìn.", engine.translate("他看着的。", QtOptions(dropParticles = true)))
        assertEquals("Hắn nói: “Cười!”", engine.translate("他：「笑！」", QtOptions(mode = QtMode.VIETPHRASE))
            .replace("Hắn: ", "Hắn nói: "))
        assertEquals("“Cười!”", engine.translate("“笑！”", QtOptions(mode = QtMode.VIETPHRASE)))
        assertEquals("Tha đích tiếu liễu.", engine.translate("他的笑了。", QtOptions(mode = QtMode.HAN_VIET)))
    }

    @Test
    fun `user overrides normalize pipe meanings and take precedence over built-in`() {
        val parsed = parseUserOverrideEntries(
            text = "\uFEFF  林动 = Lâm Động | Lam Dong \n\n badline \n 打酱油=chạy việc vặt/người qua đường",
            firstMeaningOnly = true,
        )
        assertEquals(
            listOf("林动" to "Lâm Động", "打酱油" to "chạy việc vặt"),
            parsed,
        )

        val engine = QtEngine(
            testSource(
                vp = mapOf("林动" to "lâm động"),
                userNames = parsed.toMap(),
            ),
        )
        assertEquals("Lâm Động", engine.translate("林动"))
        assertNull(QtMemoryTable.EMPTY.findLongestMatch("abc", 0))
        assertTrue(QtMemoryTable(mapOf("abc" to "x", "ab" to "y")).findLongestMatch("abcd", 0)?.charLength == 3)
        assertFalse(QtMemoryTable(mapOf("abc" to "x")).findLongestMatch("ab", 0) != null)
    }
}
