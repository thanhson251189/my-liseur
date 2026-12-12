package com.chmouel.liseur.mymoxhimt

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.map
import org.readium.r2.shared.util.use

/**
 * Decides, per book being opened, whether its pages open in simplified
 * characters, and wraps the container that serves them when they do.
 * The book file is never touched; the original positions are kept by
 * serving the same bytes with one character swapped for one.
 */
class MoxhiScriptConversion(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = MoxhiPreferences(appContext)

    private val converter: MoxhiTextConverter by lazy {
        val text = appContext.assets.open(MAP_ASSET).bufferedReader().use { it.readText() }
        MoxhiTextConverter(MoxhiTextConverter.parseMap(text))
    }

    fun wrapIfTraditional(
        container: Container<Resource>,
        manifest: Manifest,
        job: Job?,
    ): Container<Resource> {
        if (!preferences.simplifyReading.value) return container
        val declared = manifest.metadata.languages
        // A declared traditional script needs no sample; every other
        // Chinese book is settled by the text it actually prints, read
        // across the first chapters (a cover page alone says nothing).
        if (MoxhiScriptDetect.shouldConvert(declared, sampleTradChars = 0)) {
            return MoxhiSimplifiedContainer(container, converter)
        }
        if (!MoxhiScriptDetect.shouldConvert(declared, sampleTradChars = Int.MAX_VALUE)) {
            return container
        }
        val sample = runBlocking(job ?: EmptyCoroutineContext) {
            val text = StringBuilder()
            for (link in manifest.readingOrder.filter { it.mediaType in HTML }.take(MAX_SAMPLE_FILES)) {
                if (text.length >= SAMPLE_CHARS) break
                container[link.href.resolve()]?.use { resource ->
                    resource.read().getOrNull()?.decodeToString()?.let { text.append(it) }
                }
            }
            text.toString()
        }
        val tradChars = converter.tradCharCount(sample.take(SAMPLE_CHARS))
        val convert = MoxhiScriptDetect.shouldConvert(declared, tradChars)
        Log.w(TAG, "declared=$declared sampleTradChars=$tradChars convert=$convert")
        return if (convert) {
            MoxhiSimplifiedContainer(container, converter)
        } else {
            container
        }
    }

    private companion object {
        const val TAG = "moxhi-script"
        const val MAP_ASSET = "mymoxhimt/trad_simp.txt"
        const val SAMPLE_CHARS = 6_000
        const val MAX_SAMPLE_FILES = 8
        val HTML = setOf(MediaType.XHTML, MediaType.HTML)
    }
}

/** Serves HTML resources with their text converted; everything else passes through. */
internal class MoxhiSimplifiedContainer(
    private val delegate: Container<Resource>,
    private val converter: MoxhiTextConverter,
) : Container<Resource> {
    override val entries: Set<Url>
        get() = delegate.entries

    override fun get(url: Url): Resource? {
        val resource = delegate.get(url) ?: return null
        if (!isHtml(url)) return resource
        return resource.map { bytes ->
            Try.success(converter.convertHtml(bytes.decodeToString()).encodeToByteArray())
        }
    }

    override fun close() = delegate.close()

    private fun isHtml(url: Url): Boolean {
        val path = url.toString().substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".xhtml") || path.endsWith(".html") || path.endsWith(".htm")
    }
}
