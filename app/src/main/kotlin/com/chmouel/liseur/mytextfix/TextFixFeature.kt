package com.chmouel.liseur.mytextfix

import android.content.Context
import com.chmouel.liseur.mywebnovel.WebNovelContainer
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
        webNovelContainer: WebNovelContainer? = container as? WebNovelContainer,
    ): Container<Resource> {
        store.awaitLoaded()
        val fixReading = store.prefs.fixReading.value
        val cleanJunk = store.prefs.cleanJunk.value
        if (!fixReading && !cleanJunk) return container
        val engine = if (fixReading) store.engineFor(bookUrl) else TextFixEngine.EMPTY
        val junk = if (cleanJunk) sampleJunk(container, manifest, job, webNovelContainer) else emptySet()
        // Cleaning repeats needs the wrap even when no rule or signature hit:
        // title echoes live in every chapter, not in the sampled set.
        if (engine.empty && junk.isEmpty() && !cleanJunk) return container
        return TextFixContainer(container, engine, junk, stripRepeats = cleanJunk)
    }

    /**
     * [manifest] without the chapters that repeat an earlier chapter's
     * name within the same contents level: identical copies leave the contents
     * and the reading order, chapters with their own text only leave the contents,
     * so a scraper that cut one chapter into pieces keeps every word.
     */
    fun cleanManifest(
        manifest: Manifest,
        container: Container<Resource>,
        job: Job?,
    ): Manifest {
        if (!store.prefs.cleanJunk.value) return manifest
        if (container is WebNovelContainer) return manifest
        val chapters = manifest.readingOrder.filter { it.mediaType in HTML }.associateBy { keyOf(it) }
        if (chapters.size < 2) return manifest
        val candidateGroups = mutableListOf<List<String>>()
        collectSiblingDuplicateGroups(manifest.tableOfContents, chapters, candidateGroups)
        if (candidateGroups.isEmpty()) return manifest

        val digests = HashMap<String, String?>()
        val copies = mutableSetOf<String>()
        val hidden = mutableSetOf<String>()
        for (distinct in candidateGroups) {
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

    private fun collectSiblingDuplicateGroups(
        links: List<Link>,
        chapters: Map<String, Link>,
        out: MutableList<List<String>>,
    ) {
        val byTitle = linkedMapOf<String, MutableList<String>>()
        for (entry in links) {
            val title = entry.title?.trim().orEmpty()
            val key = keyOf(entry)
            if (title.isNotEmpty() && key in chapters) {
                byTitle.getOrPut(JunkDetect.normalize(title).lowercase()) { mutableListOf() }.add(key)
            }
            if (entry.children.isNotEmpty()) {
                collectSiblingDuplicateGroups(entry.children, chapters, out)
            }
        }
        for (keys in byTitle.values) {
            val distinct = keys.distinct()
            if (distinct.size in 2..MAX_DUP_GROUP) out += distinct
        }
    }

    /** Paragraph texts repeated across the sampled chapters of this book. */
    private fun sampleJunk(
        container: Container<Resource>,
        manifest: Manifest,
        job: Job?,
        webNovelContainer: WebNovelContainer?,
    ): Set<String> {
        val chapters = manifest.readingOrder.filter { it.mediaType in HTML }
        if (chapters.size < JunkDetect.MIN_SIGNATURE_FILES) return emptySet()
        return runBlocking(job ?: EmptyCoroutineContext) {
            val eligible = if (webNovelContainer == null) {
                chapters
            } else {
                chapters.filter { webNovelContainer.isChapterCached(chapterUrl(it)) }
            }
            if (eligible.size < JunkDetect.MIN_SIGNATURE_FILES) return@runBlocking emptySet()
            val samples = spread(eligible, MAX_SAMPLE_FILES).mapNotNull { link ->
                val raw = container[chapterUrl(link)]?.use { it.read().getOrNull() } ?: return@mapNotNull null
                val (html, _) = decodeHtmlBytes(raw)
                JunkDetect.paragraphTexts(html)
            }
            JunkDetect.signatures(samples)
        }
    }

    /** The chapter's sameness mark: whole-file size plus its text, normalized; enough for copies, bounded to be cheap to read. */
    private fun chapterDigest(chapter: Link, container: Container<Resource>, job: Job?): String? =
        runBlocking(job ?: EmptyCoroutineContext) {
            container[chapterUrl(chapter)]?.use { resource ->
                // A whole-chapter budget instead of the old 8 KB head: a long <style> block in the
                // head used to fill the sample, making distinct chapters sharing that head look alike.
                val headBytes = resource.read(0 until DIGEST_BYTES).getOrNull() ?: return@use null
                val (head, _) = decodeHtmlBytes(headBytes)
                val size = resource.length().getOrNull() ?: headBytes.size.toLong()
                val strippedHead = HEAD_BLOCK.replace(head, " ")
                "$size|" + JunkDetect.digest(NOISE.replace(strippedHead, " ")).take(DIGEST_CHARS)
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
        const val DIGEST_BYTES = 1L * 1024 * 1024
        const val DIGEST_CHARS = 200_000
        val HEAD_BLOCK = Regex("(?is)<head\\b.*?</head>")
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
