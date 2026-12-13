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
            if (whole.isNotEmpty() && whole in junk) {
                // removed with the node
            } else if (!engine.empty) {
                out.append(engine.apply(text))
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
    val cleaned = when {
        junk.isEmpty() -> out.toString()
        else -> JunkDetect.stripBlocks(out.toString(), junk)
    }
    val repaired = if (stripRepeats) JunkDetect.repairParagraphs(cleaned) else cleaned
    return if (stripRepeats) JunkDetect.stripRepeats(repaired) else repaired
}
