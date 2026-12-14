package com.chmouel.liseur.mytextfix

import android.content.Context
import com.chmouel.liseur.reader.chapterKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.use
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Decides, per book being opened, what the reader's word rules and junk
 * cleaning do to it, and rewires the opening container and manifest.
 * The book file is never touched: pages are served rewritten, and the
 * contents list and reading order are filtered while the book is built.
 *
 * Word rules apply to the book's own text from the next opening on, the
 * way the simplified-reading conversion works; translations take them at
 * once.
 */
class TextFixFeature(context: Context) {
    private val store = TextFix.get(context)

    /** Serves [container]'s HTML with word rules applied and repeated junk stripped. */
    fun wrap(
        container: Container<Resource>,
        manifest: Manifest,
        job: Job?,
        bookUrl: String?,
    ): Container<Resource> {
        store.awaitLoaded()
        val fixReading = store.prefs.fixReading.value
        val cleanJunk = store.prefs.cleanJunk.value
        if (!fixReading && !cleanJunk) return container
        val engine = if (fixReading) store.engineFor(bookUrl) else TextFixEngine.EMPTY
        val junk = if (cleanJunk) sampleJunk(container, manifest, job) else emptySet()
        // Cleaning repeats needs the wrap even when no rule or signature hit:
        // title echoes live in every chapter, not in the sampled set.
        if (engine.empty && junk.isEmpty() && !cleanJunk) return container
        return TextFixContainer(container, engine, junk, stripRepeats = cleanJunk)
    }

    /**
     * [manifest] without the chapters that repeat an earlier chapter's
     * name: identical copies leave the contents and the reading order,
     * chapters with their own text only leave the contents, so a scraper
     * that cut one chapter into pieces keeps every word.
     */
    fun cleanManifest(
        manifest: Manifest,
        container: Container<Resource>,
        job: Job?,
    ): Manifest {
        if (!store.prefs.cleanJunk.value) return manifest
        val chapters = manifest.readingOrder.filter { it.mediaType in HTML }.associateBy { keyOf(it) }
        if (chapters.size < 2) return manifest
        val candidates = manifest.tableOfContents.flattenLinks()
            .mapNotNull { entry ->
                val title = entry.title?.trim().orEmpty()
                val key = keyOf(entry)
                title.takeIf { it.isNotEmpty() && key in chapters }?.let { title to key }
            }
            .groupBy({ JunkDetect.normalize(it.first).lowercase() }, { it.second })
            .filter { (_, keys) -> keys.distinct().size > 1 }
        if (candidates.isEmpty()) return manifest

        val digests = HashMap<String, String?>()
        val copies = mutableSetOf<String>()
        val hidden = mutableSetOf<String>()
        for ((_, keys) in candidates) {
            val distinct = keys.distinct()
            if (distinct.size < 2 || distinct.size > MAX_DUP_GROUP) continue
            val duplicates = duplicateChapters(distinct.map { "" to it }) { key ->
                digests.getOrPut(key) { chapters[key]?.let { chapterDigest(it, container, job) } }
            }
            copies += duplicates.copies
            hidden += duplicates.hiddenFromContents
        }
        if (hidden.isEmpty()) return manifest

        val tableOfContents = dropLinks(manifest.tableOfContents, hidden)
        var readingOrder = manifest.readingOrder
        if (copies.isNotEmpty() && store.prefs.skipCopies.value) {
            val kept = readingOrder.filterNot { it.mediaType in HTML && keyOf(it) in copies }
            if (kept.any { it.mediaType in HTML }) readingOrder = kept
        }
        return manifest.copy(tableOfContents = tableOfContents, readingOrder = readingOrder)
    }

    /** Paragraph texts repeated across the sampled chapters of this book. */
    private fun sampleJunk(container: Container<Resource>, manifest: Manifest, job: Job?): Set<String> {
        val chapters = manifest.readingOrder.filter { it.mediaType in HTML }
        if (chapters.size < JunkDetect.MIN_SIGNATURE_FILES) return emptySet()
        return runBlocking(job ?: EmptyCoroutineContext) {
            val samples = spread(chapters, MAX_SAMPLE_FILES).mapNotNull { link ->
                val html = container[chapterUrl(link)]?.use { it.read().getOrNull()?.decodeToString() }
                    ?: return@mapNotNull null
                JunkDetect.paragraphTexts(html)
            }
            JunkDetect.signatures(samples)
        }
    }

    /** The chapter's sameness mark: whole-file size plus its leading text, normalized; enough for copies, cheap to read. */
    private fun chapterDigest(chapter: Link, container: Container<Resource>, job: Job?): String? =
        runBlocking(job ?: EmptyCoroutineContext) {
            container[chapterUrl(chapter)]?.use { resource ->
                val head = resource.read(0 until HEAD_BYTES).getOrNull()?.decodeToString() ?: return@use null
                val size = resource.length().getOrNull() ?: head.length.toLong()
                "$size|" + JunkDetect.digest(NOISE.replace(head, " ")).take(DIGEST_CHARS)
            }
        }

    private fun chapterUrl(link: Link): Url = link.href.resolve().removeFragment()

    private fun keyOf(link: Link): String = chapterKey(chapterUrl(link).toString())

    private fun dropLinks(links: List<Link>, hidden: Set<String>): List<Link> =
        dropHiddenLinks(links, hidden)

    private fun <T> spread(items: List<T>, wanted: Int): List<T> {
        if (items.size <= wanted) return items
        return (0 until wanted).map { items[it * items.size / wanted] }
    }

    private companion object {
        val HTML = setOf(MediaType.XHTML, MediaType.HTML)
        const val MAX_SAMPLE_FILES = 16
        const val MAX_DUP_GROUP = 150
        const val HEAD_BYTES = 8_192L
        const val DIGEST_CHARS = 200_000
        val NOISE = Regex("(?is)<(script|style)\\b.*?</\\1>|<[^>]+>")
    }
}

private fun List<Link>.flattenLinks(): List<Link> = flatMap { listOf(it) + it.children.flattenLinks() }

internal fun dropHiddenLinks(links: List<Link>, hidden: Set<String>): List<Link> =
    links.flatMap { link ->
        val children = if (link.children.isEmpty()) emptyList() else dropHiddenLinks(link.children, hidden)
        val key = chapterKey(link.href.resolve().removeFragment().toString())
        if (key in hidden) children else listOf(link.copy(children = children))
    }
