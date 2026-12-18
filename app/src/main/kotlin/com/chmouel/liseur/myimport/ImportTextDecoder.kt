package com.chmouel.liseur.myimport

import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Turns the bytes of a picked text file back into text.
 *
 * A BOM decides first, then a strict UTF-8 read; when that fails the file is
 * almost always a Chinese one saved as GBK/GB2312 (read as GB18030, its
 * superset) or Big5. Both decode almost any bytes without an error, so the
 * two readings are scored by how many common Chinese characters they
 * produce and the better one wins.
 */
internal object ImportTextDecoder {
    const val MAX_BYTES: Long = 64L * 1024 * 1024

    /** Encodings the import screen offers besides automatic detection. */
    val offered: List<String> = listOf("UTF-8", "GB18030", "Big5", "UTF-16LE", "UTF-16BE")

    data class Decoded(val text: String, val charsetName: String)

    fun decode(bytes: ByteArray, forced: String? = null): Decoded {
        if (bytes.isEmpty()) return Decoded("", Charsets.UTF_8.name())
        if (forced != null) {
            val charset = runCatching { Charset.forName(forced) }.getOrNull() ?: Charsets.UTF_8
            return Decoded(read(bytes, charset, skipBom(bytes, charset)), charset.name())
        }
        bomCharset(bytes)?.let { return Decoded(read(bytes, it, skipBom(bytes, it)), it.name()) }
        utf16WithoutBom(bytes)?.let { return Decoded(read(bytes, it, 0), it.name()) }

        strict(bytes, Charsets.UTF_8)?.let { return Decoded(it, Charsets.UTF_8.name()) }
        utf16ByPlausibility(bytes)?.let { return Decoded(read(bytes, it, 0), it.name()) }

        val gb = Charset.forName("GB18030")
        val big5 = runCatching { Charset.forName("Big5") }.getOrNull()
        if (big5 == null) return Decoded(read(bytes, gb, 0), gb.name())
        // Score both readings on a small probe first: decoding a whole large
        // book twice just to pick one would peak at several copies in memory.
        val probe = bytes.copyOfRange(0, minOf(bytes.size, PROBE_BYTES))
        val gbScore = plausibility(read(probe, gb, 0))
        val big5Score = plausibility(read(probe, big5, 0))
        val chosen = if (big5Score > gbScore) big5 else gb
        return Decoded(read(bytes, chosen, 0), chosen.name())
    }

    private fun read(bytes: ByteArray, charset: Charset, skip: Int): String =
        String(bytes, skip, bytes.size - skip, charset).removePrefix("\uFEFF")

    private fun strict(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    }

    private fun bomCharset(bytes: ByteArray): Charset? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        }
        return null
    }

    private fun skipBom(bytes: ByteArray, charset: Charset): Int = when {
        charset == Charsets.UTF_8 && bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> 3
        charset == Charsets.UTF_16LE && bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> 2
        charset == Charsets.UTF_16BE && bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> 2
        else -> 0
    }

    /** A UTF-16 file without a BOM is spotted by the NUL bytes of its ASCII. */
    private fun utf16WithoutBom(bytes: ByteArray): Charset? {
        if (bytes.size < 16) return null
        val sample = minOf(bytes.size, 4096)
        var zeros = 0
        for (i in 0 until sample) if (bytes[i] == 0.toByte()) zeros++
        if (zeros * 4 < sample) return null
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until sample) {
            if (bytes[i] == 0.toByte()) {
                if (i % 2 == 0) evenZeros++ else oddZeros++
            }
        }
        return if (oddZeros >= evenZeros) Charsets.UTF_16LE else Charsets.UTF_16BE
    }

    /**
     * Mostly-CJK UTF-16 has few NUL bytes, so when strict UTF-8 fails its
     * 16-bit code units are scored in both byte orders; plausible CJK/kana/
     * punctuation in one order and nonsense in the other picks UTF-16 over
     * GB18030/Big5 decodings of the same bytes.
     */
    private fun utf16ByPlausibility(bytes: ByteArray): Charset? {
        if (bytes.size < 16) return null
        val sample = minOf(bytes.size, 4096)
        val evenSample = sample and 1.inv()
        if (evenSample < 4) return null
        val le = utf16Plausibility(bytes, evenSample, littleEndian = true)
        val be = utf16Plausibility(bytes, evenSample, littleEndian = false)
        return when {
            le >= UTF16_MIN_PLAUSIBILITY && le > be + 0.05 -> Charsets.UTF_16LE
            be >= UTF16_MIN_PLAUSIBILITY && be > le + 0.05 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun utf16Plausibility(bytes: ByteArray, length: Int, littleEndian: Boolean): Double {
        var good = 0
        var total = 0
        var i = 0
        while (i + 1 < length) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val code = if (littleEndian) b0 or (b1 shl 8) else (b0 shl 8) or b1
            if (code in 0xD800..0xDBFF && i + 3 < length) {
                val b2 = bytes[i + 2].toInt() and 0xFF
                val b3 = bytes[i + 3].toInt() and 0xFF
                val low = if (littleEndian) b2 or (b3 shl 8) else (b2 shl 8) or b3
                if (low in 0xDC00..0xDFFF) {
                    good += 2
                    total += 2
                    i += 4
                    continue
                }
            }
            total++
            if (isUtf16TextUnit(code)) good++
            i += 2
        }
        return if (total == 0) 0.0 else good.toDouble() / total
    }

    private fun isUtf16TextUnit(code: Int): Boolean =
        code == 0x9 || code == 0xA || code == 0xD ||
            code in 0x20..0x7E ||
            code in 0xA0..0x24F ||
            code in 0x2000..0x206F ||
            code in 0x3000..0x30FF ||
            code in 0x3400..0x4DBF ||
            code in 0x4E00..0x9FFF ||
            code in 0xAC00..0xD7AF ||
            code in 0xFF00..0xFFEF

    /**
     * How much decoded text looks like real Chinese: the share of very
     * common characters. A wrong decoding mostly produces rare ideographs
     * and punctuation soup, so it scores lower.
     */
    private fun plausibility(text: String): Double {
        if (text.isEmpty()) return 0.0
        val sample = text.length.coerceAtMost(100_000)
        var hits = 0
        var letters = 0
        for (i in 0 until sample) {
            val c = text[i]
            if (c.isLetter()) letters++
            if (c in COMMON) hits++
        }
        if (letters == 0) return 0.0
        return hits.toDouble() / letters
    }

    private const val COMMON =
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军者意无力它与长把机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被利什二等产或新己制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形社便空决治展马科司五基眼书非则听白却界达光放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切院让识候带导争运笑飞风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布始怎呢存未远叫台单影具罗字爱击流备兵连调深商算质团集百需价花党华城石级整府离况亚请技际约示复病息究线似官火断精满支视消越器容照须九增研写称企八功吗包片史委乎查轻易早曾除农找装广显吧阿李标谈吃图念六引历首医局突专费号尽另周较注语仅考落青随选列武红响虽推势参希古众构房半节土投某案黑维革划敌致陈律足态护七兴派孩验责营星够章音跟志底站严巴例防族供效续施留讲型料终答紧黄绝奇察母京段依批群项故按河米围江织害斗双境客纪采举杀攻父苏密低朝友诉止细愿千值仍男钱破网热助倒育属坐帝限船脸职速刻乐否刚威毛状率甚独球般普怕弹校苦创假久错承印晚兰试股拿脑预谁益阳若哪微尼继送急血惊伤素药适波夜省初喜卫源食险待述陆习置居劳财环排福纳欢雷警获模充负云停木游龙树疑层冷洲冲射略范竟句室异激汉村哈策演简卡罪判担州静退既衣您宗积余痛检差富灵协角占配征修皮挥胜降阶审沉坚善妈刘读啊超免压银买皇养伊怀执副乱抗犯追帮宣佛岁航优怪香著田铁控税左右份穿艺背阵草脚概恶块顿敢守酒岛托央户烈洋哥索胡款靠评版宝座释景顾弟登货互付伯慢欧换闻危忙核暗姐介坏讨丽良序升监临亮露永呼味野架域沙掉括舰鱼杂误湾吉减编楚肯测败屋跑梦散温困剑渐封救贵枪缺楼县尚毫移娘朋画班智亦耳恩短掌恐遗固席松秘谢鲁遇康虑幸均销钟诗藏赶剧票损忽巨炮旧端探湖录叶春乡附吸予礼港雨呀板庭妇归睛饭额含顺输摇招婚脱补谓督毒油疗旅泽材灭逐莫笔亡鲜词圣择寻厂睡博勒烟授诺伦岸奥唐卖俄炸载洛健堂旁宫喝借君禁阴园谋宋避抓荣姑孙逃牙束跳顶玉镇雪午练迫爷篇肉嘴馆遍凡础洞卷坦牛宁纸诸训私庄祖丝翻暴森塔默握戏隐熟骨访弱蒙歌店鬼软典欲萨伙遭盘爸扩盖弄雄稳忘亿刺拥徒姆杨齐赛趣曲刀床迎冰虚玩析窗醒妻透购替塞努休虎扬途侵刑绿兄迅套贸毕唯谷轮库迹尤竞街促延震弃甲伟麻川申缓潜闪售灯针哲络抵朱埃抱鼓植纯夏忍页杰筑折郑贝尊吴秀混臣雅振染盛怒舞圆搞狂措姓残秋培迷诚宽宇猛摆梅毁伸摩盟末乃悲拍丁赵硬麦蒋操耶阻订彩抽赞魔纷沿喊违妹浪汇币丰蓝殊献桌啦瓦莱援译夺汽烧距裁偏符勇触课敬哭懂墙袭召罚侠厅拜巧侧韩冒债曼融惯享戴童犹乘挂奖绍厚纵障讯涉彻刊丈爆乌役描洗玛患妙镜唱烦签仙彼弗症仿倾牌陷鸟轰咱菜闭奋疫庆郑糊威艰厉辞莉俩悉鉴"

    private const val PROBE_BYTES = 512 * 1024
    private const val UTF16_MIN_PLAUSIBILITY = 0.92
}
