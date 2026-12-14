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
        if (html[at] != '<') {
            // One text node up to the next tag: a whole junk node goes,
            // what stays gets its word rules.
            var end = html.indexOf('<', at)
            if (end < 0) end = html.length
            val text = html.substring(at, end)
            val whole = if (junk.isEmpty()) "" else JunkDetect.normalize(JunkDetect.decodeEntities(text))
            val insideParagraph = end < html.length && html.startsWith("</p", end, ignoreCase = true)
            if (!insideParagraph && whole.isNotEmpty() && whole in junk) {
                // removed with the node
            } else if (!engine.empty) {
                out.append(engine.apply(text, ::escapeXmlText))
            } else {
                out.append(text)
            }
            at = end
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
    // Flatten broken nested <p><p>…</p></p> before stripping junk blocks so a dropped ad
    // never leaves an unmatched closing </p> behind.
    val repaired = if (stripRepeats) JunkDetect.repairParagraphs(out.toString()) else out.toString()
    val cleaned = if (junk.isEmpty()) repaired else JunkDetect.stripBlocks(repaired, junk)
    return if (stripRepeats) JunkDetect.stripRepeats(cleaned) else cleaned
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
