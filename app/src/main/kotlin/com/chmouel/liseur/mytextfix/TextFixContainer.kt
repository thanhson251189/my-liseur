package com.chmouel.liseur.mytextfix

import java.nio.charset.Charset
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.map

/** Serves HTML resources with the reader's word rules applied; everything else passes through. */
internal class TextFixContainer(
    private val delegate: Container<Resource>,
    private val engine: TextFixEngine,
    private val junk: Set<String>,
    private val stripRepeats: Boolean,
) : Container<Resource> {
    override val entries: Set<Url>
        get() = delegate.entries

    override fun get(url: Url): Resource? {
        val resource = delegate.get(url) ?: return null
        if (!isHtml(url)) return resource
        return resource.map { bytes ->
            val (html, charset) = decodeHtmlBytes(bytes)
            Try.success(encodeHtmlBytes(fixHtml(html, engine, junk, stripRepeats), charset))
        }
    }

    override fun close() = delegate.close()

    private fun isHtml(url: Url): Boolean {
        val path = url.toString().substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".xhtml") || path.endsWith(".html") || path.endsWith(".htm") || path.endsWith(".xml")
    }
}

private val XML_ENCODING = Regex("""(?i)\bencoding\s*=\s*["']([a-zA-Z0-9._-]+)["']""")
private val META_CHARSET = Regex("""(?i)\bcharset\s*=\s*["']?\s*([a-zA-Z0-9._-]+)""")

internal fun decodeHtmlBytes(bytes: ByteArray): Pair<String, Charset> {
    val charset = detectHtmlCharset(bytes)
    return String(bytes, charset) to charset
}

/**
 * Encodes fixed HTML back with its [charset] when every character still fits it
 * (a rule may have put Vietnamese letters into a GBK page); otherwise as UTF-8
 * with the declared encoding rewritten, so the text never turns into `?`.
 */
internal fun encodeHtmlBytes(html: String, charset: Charset): ByteArray {
    val encodable = charset == Charsets.UTF_8 ||
        (charset.canEncode() && charset.newEncoder().canEncode(html))
    if (encodable) return html.toByteArray(charset)
    // Only the declarations in the head are rewritten, never `encoding=` text in the body.
    val cut = minOf(html.length, DECLARATION_SCAN)
    val head = html.substring(0, cut)
    var retagged = XML_ENCODING_DECL.replace(head) { "${it.groupValues[1]}UTF-8${it.groupValues[2]}" }
    retagged = META_CHARSET_DECL.replace(retagged) { "${it.groupValues[1]}UTF-8" }
    val text = if (retagged == head) html else retagged + html.substring(cut)
    return text.toByteArray(Charsets.UTF_8)
}

private const val DECLARATION_SCAN = 2048

private val XML_ENCODING_DECL = Regex("""(?i)(\bencoding\s*=\s*["'])[a-zA-Z0-9._-]+(["'])""")
private val META_CHARSET_DECL = Regex("""(?i)(\bcharset\s*=\s*["']?\s*)[a-zA-Z0-9._-]+""")

private fun detectHtmlCharset(bytes: ByteArray): Charset {
    if (bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
        return Charsets.UTF_8
    }
    if (bytes.size >= 2) {
        if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
    }
    val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
    val declared = XML_ENCODING.find(head)?.groupValues?.get(1)
        ?: META_CHARSET.find(head)?.groupValues?.get(1)
    if (declared != null) {
        val parsed = runCatching { Charset.forName(declared) }.getOrNull()
        if (parsed != null) return parsed
    }
    return Charsets.UTF_8
}
