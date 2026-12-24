package com.chmouel.liseur.mywebnovel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Adapter for 小说之家 (https://xszj.org).
 * UTF-8 server-rendered pages: book `/b/{id}`, paginated table of contents
 * `/b/{id}/cs/{page}`, chapters `/b/{id}/c/{chapterId}` with `?page=N` sub-pages.
 * The site's search (`/s?keyword=…`) is guarded by an image captcha; when it
 * answers with the captcha page, search returns an empty list.
 */
object XszjSource : WebNovelSource {
    override val id: String = "xszj"
    override val name: String = "小说之家 (xszj)"
    override val defaultBaseUrl: String = "https://xszj.org"
    override val contentType: ContentType = ContentType.TEXT
    override val language: SourceLanguage = SourceLanguage.ZH
    override val tags: Set<SourceTag> = setOf(SourceTag.RAW)

    override val browseSections: List<WebNovelBrowseSection> = listOf(
        WebNovelBrowseSection("latest", BrowseKind.LATEST),
        WebNovelBrowseSection("ranking", BrowseKind.RANKING),
    )

    override suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
        pagePath: String?,
    ): WebNovelBrowsePage = withContext(Dispatchers.IO) {
        if (sectionId == "ranking") {
            val resp = client.getHtml(resolveUrl(baseUrl, "/t/week"))
            WebNovelBrowsePage(parseRanking(resp.html, baseUrl))
        } else {
            val resp = client.getHtml(resolveUrl(baseUrl, "/"))
            WebNovelBrowsePage(parseLatest(resp.html, baseUrl))
        }
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val url = resolveUrl(baseUrl, "/s?keyword=${WebNovelHttp.encodeUtf8(clean)}")
        val resp = client.getHtml(url, referer = resolveUrl(baseUrl, "/"))
        parseSearchResults(resp.html, baseUrl)
    }

    override suspend fun detail(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelDetail = withContext(Dispatchers.IO) {
        val resp = client.getHtml(resolveUrl(baseUrl, bookPath))
        val header = parseBookHeader(resp.html, baseUrl, bookPath)
        val tocBase = bookPath.trimEnd('/')

        val allChapters = ArrayList<WebNovelChapterRef>()
        val seenPaths = HashSet<String>()
        val visited = HashSet<String>()
        var nextPath: String? = "$tocBase/cs/1"
        var previousPageUrl = resolveUrl(baseUrl, bookPath)
        var pages = 0
        while (nextPath != null && nextPath !in visited && pages < MAX_TOC_PAGES) {
            visited += nextPath
            pages++
            val pageUrl = resolveUrl(baseUrl, nextPath)
            val pageResp = client.getHtml(pageUrl, referer = previousPageUrl)
            val effectiveUrl = pageResp.finalUrl.ifBlank { pageUrl }
            val tocPage = parseTocPage(pageResp.html, baseUrl, effectiveUrl, tocBase)
            for (ch in tocPage.chapters) {
                if (seenPaths.add(ch.chapterPath)) {
                    allChapters += ch.copy(index = allChapters.size)
                }
            }
            previousPageUrl = effectiveUrl
            nextPath = tocPage.nextPagePath
        }
        header.copy(chapters = allChapters)
    }

    override suspend fun chapterContent(
        client: WebNovelHttp,
        baseUrl: String,
        chapterPath: String,
    ): String = withContext(Dispatchers.IO) {
        val basePath = chapterPath.substringBefore('?')
        val paragraphs = mutableListOf<String>()
        val visited = HashSet<String>()
        var currentPath: String? = chapterPath
        var steps = 0
        while (currentPath != null && currentPath !in visited && steps < MAX_SUBPAGES) {
            visited += currentPath
            steps++
            val reqUrl = resolveUrl(baseUrl, currentPath)
            val resp = client.getHtml(reqUrl)
            val pageUrl = resp.finalUrl.ifBlank { reqUrl }
            val page = parseChapterPage(resp.html, baseUrl, pageUrl, basePath)
            paragraphs += page.paragraphs
            currentPath = page.nextPagePath
        }
        paragraphs.joinToString("\n\n")
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val rel = matchedRelativePath(url, effectiveBaseUrl) ?: return null
        val match = BOOK_PATH_REGEX.find(rel) ?: return null
        return "/b/${match.groupValues[1]}"
    }

    data class ParsedTocPage(
        val chapters: List<WebNovelChapterRef>,
        val nextPagePath: String?,
    )

    data class ParsedChapterPage(
        val paragraphs: List<String>,
        val nextPagePath: String?,
    )

    fun parseLatest(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
        val heading = doc.selectFirst("#sec-update") ?: return emptyList()
        val parent = heading.parent()
        val section = if (parent?.hasClass("section-head") == true) parent.parent() else parent
        if (section == null) return emptyList()
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        for (li in section.select("ul > li")) {
            val anchor = li.selectFirst("a[href]") ?: continue
            val bookPath = bookPathOf(anchor, baseUrl) ?: continue
            val title = anchor.text().trim().ifEmpty { anchor.attr("title").trim() }
            if (title.isEmpty() || !seen.add(bookPath)) continue
            results += WebNovelSummary(
                sourceId = id,
                bookPath = bookPath,
                title = title,
                author = li.selectFirst("span.max-w-24")?.text()?.trim().orEmpty(),
            )
        }
        return results
    }

    fun parseRanking(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        val anchors = doc.select("ol.grid > li a[href]").ifEmpty { doc.select("ol > li a[href]") }
        for (anchor in anchors) {
            val summary = parseCard(anchor, baseUrl) ?: continue
            if (seen.add(summary.bookPath)) results += summary
        }
        return results
    }

    fun parseSearchResults(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
        if (isCaptchaPage(doc)) return emptyList()
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        val anchors = doc.select("section.card a[href]").ifEmpty { doc.select("main a[href]") }
        for (anchor in anchors) {
            val summary = parseCard(anchor, baseUrl) ?: continue
            if (seen.add(summary.bookPath)) results += summary
        }
        return results
    }

    fun parseBookHeader(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
        val doc = Jsoup.parse(html, baseUrl)
        val header = doc.selectFirst("article") ?: doc
        val title = header.selectFirst("h1")?.text()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val authorParagraph = header.select("p").firstOrNull { containsAuthorLabel(it.text()) }
        val author = authorParagraph?.selectFirst("a")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: authorParagraph?.text()
                ?.substringAfter('：', "")
                ?.ifEmpty { authorParagraph.text().substringAfter(':', "") }
                ?.trim()
                .orEmpty()
        val status = header.select("span.badge")
            .map { it.text().trim() }
            .firstOrNull { it.isNotEmpty() && !it.contains("读") }
        val coverSrc = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            ?: header.selectFirst("img[src]")?.attr("src")?.trim()
        val coverPath = coverSrc
            ?.takeIf { it.isNotEmpty() && !it.contains("/static/default/") }
            ?.let { toRelativePath(it, baseUrl) }
        val description = doc.selectFirst("section[aria-labelledby=sec-intro]")
            ?.select("p")
            ?.joinToString("\n") { it.text().trim() }
            ?.trim()
            .orEmpty()

        return WebNovelDetail(
            sourceId = id,
            bookPath = bookPath,
            title = title,
            author = author,
            coverPath = coverPath,
            status = status,
            description = description,
            chapters = emptyList(),
        )
    }

    fun parseTocPage(
        html: String,
        baseUrl: String,
        pageUrl: String,
        bookBasePath: String,
    ): ParsedTocPage {
        val doc = Jsoup.parse(html, pageUrl)
        val chapterPrefix = "${bookBasePath.trimEnd('/')}/c/"
        val chapters = ArrayList<WebNovelChapterRef>()
        val seen = HashSet<String>()
        for (anchor in doc.select("ol li a[href]")) {
            val chTitle = anchor.text().trim()
            val href = anchor.attr("href").trim()
            if (chTitle.isEmpty() || href.isEmpty()) continue
            val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, href) }.substringBefore('#')
            val chapterPath = toRelativePath(resolved, baseUrl).substringBefore('?')
            if (!chapterPath.startsWith(chapterPrefix)) continue
            if (!seen.add(chapterPath)) continue
            chapters += WebNovelChapterRef(index = chapters.size, chapterPath = chapterPath, title = chTitle)
        }

        val nav = doc.selectFirst("nav[aria-label=\"目录分页\"]")
        val nextAnchor = nav?.select("a[href]")?.firstOrNull { anchor ->
            anchor.attr("rel") == "next" || anchor.text().trim() == "下一页"
        }
        val nextPagePath = nextAnchor?.let { anchor ->
            val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, anchor.attr("href").trim()) }.substringBefore('#')
            val rel = toRelativePath(resolved, baseUrl)
            rel.takeIf { it.startsWith("${bookBasePath.trimEnd('/')}/cs/") }
        }
        return ParsedTocPage(chapters = chapters, nextPagePath = nextPagePath)
    }

    fun parseChapterPage(
        html: String,
        baseUrl: String,
        pageUrl: String,
        chapterBasePath: String = "",
    ): ParsedChapterPage {
        val doc = Jsoup.parse(html, pageUrl)
        val paragraphs = extractChapterParagraphs(doc)

        val nav = doc.selectFirst("nav[aria-label=\"章节翻页\"]")
        val nextAnchor = nav?.select("a[href]")?.firstOrNull { anchor ->
            anchor.attr("rel") == "next" || anchor.text().trim() == "下一页"
        }
        val nextPath = nextAnchor?.let { anchor ->
            val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, anchor.attr("href").trim()) }.substringBefore('#')
            toRelativePath(resolved, baseUrl)
        }?.takeIf { path ->
            val pathOnly = path.substringBefore('?')
            chapterBasePath.isEmpty() || pathOnly == chapterBasePath.substringBefore('?')
        }
        return ParsedChapterPage(paragraphs = paragraphs, nextPagePath = nextPath)
    }

    private fun extractChapterParagraphs(doc: Document): List<String> {
        val content = doc.selectFirst("#booktxt") ?: return emptyList()
        content.select("script, style, canvas, ins, iframe, noscript, .sec-last").remove()
        val paragraphs = content.select("p").map { cleanParagraph(it.text()) }.filter { it.isNotEmpty() }
        if (paragraphs.isNotEmpty()) return paragraphs
        return content.wholeText().lines().map { cleanParagraph(it) }.filter { it.isNotEmpty() }
    }

    private fun parseCard(anchor: Element, baseUrl: String): WebNovelSummary? {
        val bookPath = bookPathOf(anchor, baseUrl) ?: return null
        val title = anchor.selectFirst("h2, h3")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: anchor.attr("title").trim().takeIf { it.isNotEmpty() && anchor.selectFirst("img") != null }
            ?: return null
        val paragraphs = anchor.select("p")
        val description = paragraphs.firstOrNull { it.selectFirst(".badge, time") == null }
            ?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val status = anchor.selectFirst("span.badge")?.text()?.trim()
            ?.takeIf { it.isNotEmpty() && !it.contains("读") }
        val author = paragraphs.lastOrNull { it.selectFirst(".badge") != null }
            ?.children()
            ?.firstOrNull { child ->
                child.tagName() == "span" && !child.hasClass("badge") &&
                    !child.text().contains("读") && child.text().trim().isNotEmpty()
            }
            ?.text()?.trim().orEmpty()
        val coverSrc = anchor.selectFirst("img[src]")?.attr("src")?.trim().orEmpty()
        val coverPath = coverSrc
            .takeIf { it.isNotEmpty() && !it.contains("/static/default/") }
            ?.let { toRelativePath(it, baseUrl) }
        return WebNovelSummary(
            sourceId = id,
            bookPath = bookPath,
            title = title,
            author = author,
            coverPath = coverPath,
            description = description,
            status = status,
        )
    }

    private fun bookPathOf(anchor: Element, baseUrl: String): String? {
        val href = anchor.attr("href").trim()
        if (href.isEmpty()) return null
        val resolved = anchor.absUrl("href").ifBlank { href }
        val rel = toRelativePath(resolved, baseUrl).substringBefore('#').substringBefore('?')
        val match = BOOK_PATH_REGEX.matchEntire(rel) ?: return null
        return "/b/${match.groupValues[1]}"
    }

    private fun isCaptchaPage(doc: Document): Boolean =
        doc.title().contains("搜索验证") ||
            doc.selectFirst("input[name=code]") != null ||
            doc.selectFirst("#captcha-img") != null

    private fun containsAuthorLabel(text: String): Boolean =
        text.contains("作者：") || text.contains("作者:")

    private fun cleanParagraph(raw: String): String {
        val text = raw.replace('\u00A0', ' ').replace('\u3000', ' ').trim()
        if (text.isEmpty()) return ""
        if (text.contains("xszj.org", ignoreCase = true)) return ""
        return text
    }

    private const val MAX_TOC_PAGES = 100
    private const val MAX_SUBPAGES = 20
    private val BOOK_PATH_REGEX = Regex("""^/b/(\d+)(?:/(?:c|cs)/\d+)?/?$""")
}
