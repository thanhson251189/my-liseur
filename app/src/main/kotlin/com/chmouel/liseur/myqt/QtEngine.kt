package com.chmouel.liseur.myqt

import java.util.Locale

internal enum class QtMode {
    VIETPHRASE,
    HAN_VIET,
}

internal enum class QtStyle {
    CLASSIC,
    MODERN,
}

internal data class QtOptions(
    val mode: QtMode = QtMode.VIETPHRASE,
    val style: QtStyle = QtStyle.CLASSIC,
    val useExtendedNames: Boolean = true,
    val dropParticles: Boolean = true,
)

internal interface QtDictionarySource {
    val vietPhrase: QtLookupTable
    val modernOverride: QtLookupTable
    val namesCore: QtLookupTable
    val namesExt: QtLookupTable
    val userNames: QtLookupTable
    val userVietPhrase: QtLookupTable
    val phienAm: Map<Char, String>
    val pronouns: QtLookupTable
    val luatNhan: QtLuatNhan
    val numberRules: QtNumberRules
}

internal class QtCompositeSource(
    dict: QtBinaryDict,
    overrides: QtUserOverrides,
) : QtDictionarySource {
    override val vietPhrase: QtLookupTable = dict.vietPhrase
    override val modernOverride: QtLookupTable = dict.modernOverride
    override val namesCore: QtLookupTable = dict.namesCore
    override val namesExt: QtLookupTable = dict.namesExt
    override val userNames: QtLookupTable = overrides.names
    override val userVietPhrase: QtLookupTable = overrides.vietPhrase
    override val phienAm: Map<Char, String> = dict.phienAm
    override val pronouns: QtLookupTable = QtMemoryTable(dict.pronouns)
    override val luatNhan: QtLuatNhan = QtLuatNhan(dict.luatNhan, overrides.luatNhanRules)
    override val numberRules: QtNumberRules = QtNumberRules(dict.rulesNumber)
}

/**
 * Pure Kotlin, lock-free Quick Translator engine (`VietPhrase` + `Names` +
 * `LuatNhan` + `Rules_Number` + `PhienAm`).
 */
internal class QtEngine(
    private val source: QtDictionarySource,
) {
    fun translate(text: String, options: QtOptions = QtOptions()): String {
        if (text.isBlank()) return text
        val lines = text.split('\n')
        val out = StringBuilder(text.length * 2)
        for (idx in lines.indices) {
            if (idx > 0) out.append('\n')
            val translatedLine = when (options.mode) {
                QtMode.HAN_VIET -> translateHanVietLine(lines[idx])
                QtMode.VIETPHRASE -> translateVietPhraseLine(lines[idx], options, allowInfix = true, capitalizeStart = true)
            }
            out.append(translatedLine)
        }
        return out.toString()
    }

    private fun translateHanVietLine(line: String): String {
        if (line.isEmpty()) return ""
        val tokens = ArrayList<String>(line.length)
        var pos = 0
        while (pos < line.length) {
            val ch = line[pos]
            if (ch.isWhitespace()) {
                pos++
                continue
            }
            val normalizedPunct = PUNCT_MAP[ch]
            if (normalizedPunct != null) {
                if (ch == '…' && pos + 1 < line.length && line[pos + 1] == '…') pos++
                if (ch == '—' && pos + 1 < line.length && line[pos + 1] == '—') pos++
                tokens.add(normalizedPunct)
                pos++
                continue
            }
            if (isAsciiWordChar(ch)) {
                val end = scanAsciiWordEnd(line, pos)
                tokens.add(line.substring(pos, end))
                pos = end
                continue
            }
            val reading = source.phienAm[ch]
            tokens.add(reading ?: ch.toString())
            pos++
        }
        return formatTokens(tokens)
    }

    private fun translateVietPhraseLine(
        line: String,
        options: QtOptions,
        allowInfix: Boolean,
        capitalizeStart: Boolean,
    ): String {
        if (line.isEmpty()) return ""
        val tokens = ArrayList<String>(line.length)
        var pos = 0

        while (pos < line.length) {
            val ch = line[pos]
            if (ch.isWhitespace()) {
                pos++
                continue
            }

            val numMatch = source.numberRules.matchAt(line, pos)
            if (numMatch != null) {
                tokens.add(numMatch.value)
                pos += numMatch.charLength
                continue
            }

            if (allowInfix) {
                val infixMatch = source.luatNhan.matchInfix(
                    text = line,
                    startPos = pos,
                    translateInner = { inner ->
                        translateVietPhraseLine(inner, options, allowInfix = false, capitalizeStart = false)
                    },
                    matchSubjectAt = { subjectPos -> matchSubject(line, subjectPos, options) },
                )
                if (infixMatch != null) {
                    tokens.add(infixMatch.value)
                    pos += infixMatch.charLength
                    continue
                }
            }

            val tokenMatch = matchBestToken(line, pos, options)
            if (tokenMatch != null) {
                val isStandaloneParticle = options.dropParticles &&
                    tokenMatch.charLength == 1 &&
                    ch in DROP_PARTICLES &&
                    source.userNames.findLongestMatch(line, pos)?.charLength != 1 &&
                    source.userVietPhrase.findLongestMatch(line, pos)?.charLength != 1
                if (!isStandaloneParticle) {
                    tokens.add(tokenMatch.value)
                }
                pos += tokenMatch.charLength
                continue
            }

            val normalizedPunct = PUNCT_MAP[ch]
            if (normalizedPunct != null) {
                if (ch == '…' && pos + 1 < line.length && line[pos + 1] == '…') pos++
                if (ch == '—' && pos + 1 < line.length && line[pos + 1] == '—') pos++
                tokens.add(normalizedPunct)
                pos++
                continue
            }

            if (isAsciiWordChar(ch)) {
                val end = scanAsciiWordEnd(line, pos)
                tokens.add(line.substring(pos, end))
                pos = end
                continue
            }

            if (options.dropParticles && ch in DROP_PARTICLES) {
                pos++
                continue
            }

            val reading = source.phienAm[ch]
            tokens.add(reading ?: ch.toString())
            pos++
        }

        return formatTokens(tokens, capitalizeStart = capitalizeStart)
    }

    private fun matchBestToken(line: String, pos: Int, options: QtOptions): QtMatch? {
        val subjectMatch = matchSubject(line, pos, options)
        val phraseMatch = matchPhrase(line, pos, options)

        val subjectWithLuat = subjectMatch?.let { subj ->
            val suffix = source.luatNhan.matchSuffix(line, pos + subj.charLength, subj.value)
            if (suffix != null) {
                QtMatch(subj.charLength + suffix.charLength, suffix.value)
            } else {
                subj
            }
        }

        return when {
            subjectWithLuat == null -> phraseMatch
            phraseMatch == null -> subjectWithLuat
            subjectWithLuat.charLength >= phraseMatch.charLength -> subjectWithLuat
            else -> phraseMatch
        }
    }

    private fun matchSubject(line: String, pos: Int, options: QtOptions): QtMatch? {
        val userName = source.userNames.findLongestMatch(line, pos)
        val coreName = source.namesCore.findLongestMatch(line, pos)
        val extName = if (options.useExtendedNames) source.namesExt.findLongestMatch(line, pos) else null
        val nameMatch = pickBest(userName, pickBest(coreName, extName))

        val pronoun = source.pronouns.findLongestMatch(line, pos)
        val effectivePronoun = if (pronoun != null && options.style == QtStyle.MODERN) {
            val modern = source.modernOverride.findLongestMatch(line, pos)
            if (modern != null && modern.charLength == pronoun.charLength) modern else pronoun
        } else {
            pronoun
        }

        return pickBest(nameMatch, effectivePronoun)
    }

    private fun matchPhrase(line: String, pos: Int, options: QtOptions): QtMatch? {
        val userVp = source.userVietPhrase.findLongestMatch(line, pos)
        val baseVp = source.vietPhrase.findLongestMatch(line, pos)
        val modernVp = if (options.style == QtStyle.MODERN) {
            source.modernOverride.findLongestMatch(line, pos)
        } else {
            null
        }

        val effectiveBuiltIn = pickBest(modernVp, baseVp)
        return pickBest(userVp, effectiveBuiltIn)
    }

    private fun pickBest(preferred: QtMatch?, fallback: QtMatch?): QtMatch? = when {
        preferred == null -> fallback
        fallback == null -> preferred
        preferred.charLength >= fallback.charLength -> preferred
        else -> fallback
    }

    private fun scanAsciiWordEnd(text: String, startPos: Int): Int {
        var pos = startPos + 1
        while (pos < text.length && isAsciiWordPart(text[pos])) {
            pos++
        }
        return pos
    }

    private fun formatTokens(
        tokens: List<String>,
        capitalizeStart: Boolean = true,
    ): String {
        if (tokens.isEmpty()) return ""
        val sb = StringBuilder(tokens.size * 6)
        var capitalizeNext = capitalizeStart
        var prevToken: String? = null

        for (raw in tokens) {
            val token = raw.trim()
            if (token.isEmpty()) continue

            val isClosingOrTrailing = token in TRAILING_PUNCT
            val isOpening = token in OPENING_PUNCT

            if (sb.isNotEmpty() && prevToken != null) {
                val prevIsOpening = prevToken in OPENING_PUNCT
                if (!prevIsOpening && !isClosingOrTrailing) {
                    sb.append(' ')
                }
            }

            if (isOpening || isClosingOrTrailing) {
                sb.append(token)
                if (token in SENTENCE_END_PUNCT || token in DIALOGUE_OPEN_PUNCT) {
                    capitalizeNext = true
                }
            } else {
                if (capitalizeNext) {
                    sb.append(capitalizeFirstLetter(token))
                    capitalizeNext = false
                } else {
                    sb.append(token)
                }
            }
            prevToken = token
        }
        return sb.toString()
    }

    private companion object {
        val VI_LOCALE: Locale = Locale.forLanguageTag("vi")
        val DROP_PARTICLES = setOf('的', '了', '着')

        val PUNCT_MAP = mapOf(
            '，' to ",",
            '。' to ".",
            '！' to "!",
            '？' to "?",
            '：' to ":",
            '；' to ";",
            '、' to ",",
            '（' to "(",
            '）' to ")",
            '【' to "[",
            '】' to "]",
            '《' to "«",
            '》' to "»",
            '「' to "“",
            '」' to "”",
            '『' to "“",
            '』' to "”",
            '“' to "“",
            '”' to "”",
            '‘' to "‘",
            '’' to "’",
            '…' to "...",
            '—' to "—",
            '　' to " ",
        )

        val OPENING_PUNCT = setOf("(", "[", "“", "‘", "«")
        val DIALOGUE_OPEN_PUNCT = setOf("“", "«")
        val SENTENCE_END_PUNCT = setOf(".", "!", "?", ":", "...")
        val TRAILING_PUNCT = setOf(",", ".", "!", "?", ":", ";", ")", "]", "”", "’", "»", "...", "%")

        fun isAsciiWordChar(ch: Char): Boolean = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9'

        fun isAsciiWordPart(ch: Char): Boolean =
            isAsciiWordChar(ch) || ch == '.' || ch == '-' || ch == '_'

        fun capitalizeFirstLetter(token: String): String {
            val first = token.firstOrNull() ?: return token
            if (!first.isLetter()) return token
            return first.toString().uppercase(VI_LOCALE) + token.substring(1)
        }
    }
}
