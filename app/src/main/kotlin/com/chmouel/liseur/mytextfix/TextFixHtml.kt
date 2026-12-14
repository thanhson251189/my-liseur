package com.chmouel.liseur.mytextfix

/**
 * Rewrites the raw XHTML a chapter is served as: word rules are applied
 * to the text between tags — tags, attributes, comments, CDATA and
 * script/style bodies are copied byte for byte — and whole paragraphs
 * named as junk are dropped with their tags.
 *
 * Unlike the traditional-to-simplified conversion this fork also does,
 * the text may grow or shrink: page positions are made from the served
 * bytes, so a reopened page stays exact and only bookmarks made before
 * an edit can drift.
 */
internal fun fixHtml(html: String, engine: TextFixEngine, junk: Set<String>, stripRepeats: Boolean): String {
    if (engine.empty && junk.isEmpty() && !stripRepeats) return html
    // Repair nested paragraphs and strip junk/echoes BEFORE applying word rules,
    // because junk signatures were sampled from the original book text.
    var current = if (stripRepeats) JunkDetect.repairParagraphs(html) else html
    if (junk.isNotEmpty()) current = JunkDetect.stripBlocks(current, junk)
    if (stripRepeats) current = JunkDetect.stripRepeats(current)
    if (engine.empty && junk.isEmpty()) return current

    val out = StringBuilder(current.length)
    var at = 0
    var rawTag: String? = null
    while (at < current.length) {
        if (rawTag != null) {
            val close = current.indexOf("</$rawTag", at, ignoreCase = true)
            if (close < 0) {
                out.append(current.substring(at))
                break
            }
            out.append(current.substring(at, close))
            at = close
            rawTag = null
            continue
        }
        if (current[at] != '<') {
            var end = current.indexOf('<', at)
            if (end < 0) end = current.length
            val text = current.substring(at, end)
            val whole = if (junk.isEmpty()) "" else JunkDetect.normalize(JunkDetect.decodeEntities(text))
            val insideParagraph = end + 3 <= current.length &&
                current.startsWith("</p", end, ignoreCase = true) &&
                (end + 3 == current.length || current[end + 3] == '>' || current[end + 3].isWhitespace())
            if (!insideParagraph && whole.isNotEmpty() && whole in junk) {
                // removed junk text node outside <p>
            } else if (!engine.empty) {
                out.append(applyRulesToXmlText(text, engine))
            } else {
                out.append(text)
            }
            at = end
            continue
        }
        if (current.startsWith("<!--", at)) {
            val end = current.indexOf("-->", at + 4)
            val stop = if (end < 0) current.length else end + 3
            out.append(current.substring(at, stop))
            at = stop
            continue
        }
        if (current.startsWith("<![CDATA[", at)) {
            val end = current.indexOf("]]>", at + 9)
            val stop = if (end < 0) current.length else end + 3
            out.append(current.substring(at, stop))
            at = stop
            continue
        }
        // A tag: copy it whole (quoted attribute values may hold a '>').
        var nameStart = at + 1
        val closing = nameStart < current.length && current[nameStart] == '/'
        if (closing) nameStart++
        var nameEnd = nameStart
        while (nameEnd < current.length && current[nameEnd].isLetterOrDigit()) nameEnd++
        val tagName = current.substring(nameStart, nameEnd).lowercase()
        var scan = nameEnd
        var quote: Char? = null
        while (scan < current.length) {
            val scanned = current[scan]
            if (quote != null) {
                if (scanned == quote) quote = null
            } else if (scanned == '"' || scanned == '\'') {
                quote = scanned
            } else if (scanned == '>') {
                break
            }
            scan++
        }
        val tagEnd = if (scan < current.length) scan + 1 else current.length
        out.append(current.substring(at, tagEnd))
        val selfClosing = tagEnd >= 2 && current[tagEnd - 2] == '/'
        if (!closing && !selfClosing && (tagName == "script" || tagName == "style")) {
            rawTag = tagName
        }
        at = tagEnd
    }
    return out.toString()
}

private fun applyRulesToXmlText(rawText: String, engine: TextFixEngine): String {
    if ('&' !in rawText) return engine.apply(rawText, ::escapeXmlText)
    val decoded = StringBuilder(rawText.length)
    val origStarts = ArrayList<Int>(rawText.length)
    val origEnds = ArrayList<Int>(rawText.length)
    JunkDetect.decodeEntitiesMapped(rawText) { piece, start, end ->
        for (ch in piece) {
            decoded.append(ch)
            origStarts.add(start)
            origEnds.add(end)
        }
    }
    val matches = engine.findMatches(decoded.toString())
    if (matches.isEmpty()) return rawText
    val out = StringBuilder(rawText.length)
    var rawCursor = 0
    for (match in matches) {
        val rawStart = origStarts[match.start]
        val rawEnd = origEnds[match.end - 1]
        if (rawStart > rawCursor) out.append(rawText, rawCursor, rawStart)
        out.append(escapeXmlText(match.replace))
        rawCursor = rawEnd
    }
    if (rawCursor < rawText.length) out.append(rawText, rawCursor, rawText.length)
    return out.toString()
}

private fun escapeXmlText(text: String): String {
    if ('&' !in text && '<' !in text && '>' !in text) return text
    val out = StringBuilder(text.length + 8)
    for (char in text) {
        when (char) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            else -> out.append(char)
        }
    }
    return out.toString()
}
