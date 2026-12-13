package com.chmouel.liseur.mytextfix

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
            Try.success(fixHtml(bytes.decodeToString(), engine, junk, stripRepeats).encodeToByteArray())
        }
    }

    override fun close() = delegate.close()

    private fun isHtml(url: Url): Boolean {
        val path = url.toString().substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".xhtml") || path.endsWith(".html") || path.endsWith(".htm")
    }
}
