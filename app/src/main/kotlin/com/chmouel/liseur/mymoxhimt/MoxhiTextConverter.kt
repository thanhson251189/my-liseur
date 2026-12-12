package com.chmouel.liseur.mymoxhimt

/**
 * Traditional-to-simplified conversion by single characters, over the raw
 * HTML: text nodes are converted, tags, comments and script/style bodies
 * are copied byte for byte. Every replacement is one character for one
 * character, so the converted page keeps the original's length and the
 * reader's positions and selectors still line up.
 */
internal class MoxhiTextConverter(
    private val map: Map<Char, Char>,
) {
    fun convertText(text: String): String {
        val out = StringBuilder(text.length)
        for (char in text) out.append(map[char] ?: char)
        return out.toString()
    }

    fun tradCharCount(text: String): Int = text.count { it in map }

    fun convertHtml(html: String): String {
        val out = StringBuilder(html.length)
        var at = 0
        var rawTag: String? = null
        while (at < html.length) {
            if (rawTag != null) {
                val close = html.indexOf("</$rawTag", at, ignoreCase = true)
                if (close < 0) {
                    out.append(html.substring(at))
                    break
                }
                out.append(html.substring(at, close))
                at = close
                rawTag = null
                continue
            }
            val char = html[at]
            if (char != '<') {
                out.append(map[char] ?: char)
                at++
                continue
            }
            if (html.startsWith("<!--", at)) {
                val end = html.indexOf("-->", at + 4)
                val stop = if (end < 0) html.length else end + 3
                out.append(html.substring(at, stop))
                at = stop
                continue
            }
            if (html.startsWith("<![CDATA[", at)) {
                val end = html.indexOf("]]>", at + 9)
                val stop = if (end < 0) html.length else end + 3
                out.append(html.substring(at, stop))
                at = stop
                continue
            }
            // A tag: copy it whole (quoted attribute values may hold a '>').
            var nameStart = at + 1
            val closing = nameStart < html.length && html[nameStart] == '/'
            if (closing) nameStart++
            var nameEnd = nameStart
            while (nameEnd < html.length && html[nameEnd].isLetterOrDigit()) nameEnd++
            val tagName = html.substring(nameStart, nameEnd).lowercase()
            var scan = nameEnd
            var quote: Char? = null
            while (scan < html.length) {
                val scanned = html[scan]
                if (quote != null) {
                    if (scanned == quote) quote = null
                } else if (scanned == '"' || scanned == '\'') {
                    quote = scanned
                } else if (scanned == '>') {
                    break
                }
                scan++
            }
            val tagEnd = if (scan < html.length) scan + 1 else html.length
            out.append(html.substring(at, tagEnd))
            val selfClosing = tagEnd >= 2 && html[tagEnd - 2] == '/'
            if (!closing && !selfClosing && (tagName == "script" || tagName == "style")) {
                rawTag = tagName
            }
            at = tagEnd
        }
        return out.toString()
    }

    companion object {
        /** Parses "trad simp" lines; comments and malformed lines are skipped. */
        fun parseMap(text: String): Map<Char, Char> {
            val parsed = linkedMapOf<Char, Char>()
            for (line in text.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed[0] == '#') continue
                val parts = trimmed.split(WHITESPACE)
                if (parts.size >= 2 && parts[0].length == 1 && parts[1].length == 1) {
                    parsed[parts[0][0]] = parts[1][0]
                }
            }
            return parsed
        }

        private val WHITESPACE = Regex("\\s+")
    }
}

/**
 * Whether a book should open in simplified characters, from what it
 * declares plus how much traditional-only text a sample holds. A book
 * that declares simplified (or declares no Chinese at all, like a
 * Japanese one) is never converted.
 */
internal object MoxhiScriptDetect {
    private val TRADITIONAL_REGIONS = setOf("TW", "HK", "MO")

    /** Traditional characters enough to call a bare-`zh` book traditional. */
    const val MIN_TRAD_CHARS = 4

    fun shouldConvert(declared: List<String>, sampleTradChars: Int): Boolean {
        var chinese = false
        for (tag in declared) {
            val parts = tag.replace('_', '-').split('-').filter { it.isNotEmpty() }
            if (parts.firstOrNull()?.lowercase() != "zh") continue
            chinese = true
            val script = parts.drop(1)
                .firstOrNull { it.length == 4 && it.all(Char::isLetter) }
                ?.lowercase()
            val region = parts.drop(1)
                .firstOrNull { it.length == 2 && it.all(Char::isLetter) }
                ?.uppercase()
            if (script == "hant" || region in TRADITIONAL_REGIONS) return true
        }
        // Scraped books often declare simplified while printing traditional
        // characters, so the sample's own text decides for every other
        // Chinese book; a truly simplified sample holds almost none.
        return chinese && sampleTradChars >= MIN_TRAD_CHARS
    }
}
