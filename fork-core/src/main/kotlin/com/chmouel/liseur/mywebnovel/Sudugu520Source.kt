package com.chmouel.liseur.mywebnovel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

/**
 * Adapter for 速读谷 (https://www.sudugu520.com).
 * UTF-8 static HTML, clean book/chapter layout, with multi-page chapters (`-2.html`, `-3.html`).
 */
object Sudugu520Source : WebNovelSource {
    override val id: String = "sudugu520"
    override val name: String = "速读谷 (sudugu520)"
    override val defaultBaseUrl: String = "https://www.sudugu520.com"
    override val contentType: ContentType = ContentType.TEXT
    override val language: SourceLanguage = SourceLanguage.ZH
    override val tags: Set<SourceTag> = setOf(SourceTag.RAW, SourceTag.TXT_DOWNLOAD)

    override val browseSections: List<WebNovelBrowseSection> = listOf(
        WebNovelBrowseSection("latest", BrowseKind.LATEST),
        WebNovelBrowseSection("ranking", BrowseKind.RANKING),
        WebNovelBrowseSection("completed", BrowseKind.COMPLETED),
    )

    override suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
        pagePath: String?,
    ): WebNovelBrowsePage = withContext(Dispatchers.IO) {
        val firstPath = when (sectionId) {
            "ranking" -> "/paihang/"
            "completed" -> "/wanjie/"
            else -> "/zuixin/"
        }
        val path = pagePath?.takeIf { it.isNotBlank() } ?: firstPath
        val url = resolveUrl(baseUrl, path)
        val resp = client.getHtml(url)
        parseBrowsePage(resp.html, baseUrl, resp.finalUrl.ifBlank { url })
    }

    fun parseBrowsePage(html: String, baseUrl: String, pageUrl: String = baseUrl): WebNovelBrowsePage {
        val doc = Jsoup.parse(html, pageUrl)
        val nextAnchor = doc.select(".page a").firstOrNull { it.text().trim() == "下一页" }
        val nextPagePath = nextAnchor?.let { anchor ->
            val raw = anchor.attr("href").trim()
            if (raw.isEmpty() || raw.startsWith("javascript", ignoreCase = true) || raw.startsWith("#")) {
                null
            } else {
                val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, raw) }
                toRelativePath(resolved.substringBefore('#'), baseUrl)
            }
        }
        return WebNovelBrowsePage(
            items = parseList(doc, baseUrl),
            nextPagePath = nextPagePath,
        )
    }

    override suspend fun txtDownload(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelTxtDownload? = withContext(Dispatchers.IO) {
        val pageUrl = resolveUrl(baseUrl, bookPath.trimEnd('/') + "/txt.html")
        val resp = client.getHtml(pageUrl, referer = resolveUrl(baseUrl, bookPath))
        val bookId = bookPath.trim('/').substringBefore('/').takeIf { it.isNotEmpty() }
        parseTxtDownload(resp.html, baseUrl, resp.finalUrl.ifBlank { pageUrl }, bookId = bookId)
    }

    fun parseTxtDownload(
        html: String,
        baseUrl: String,
        pageUrl: String,
        bookId: String? = null,
    ): WebNovelTxtDownload? {
        val doc = Jsoup.parse(html, pageUrl)
        val idFilter = bookId?.let { Regex("""[?&]id=${Regex.escape(it)}(?:&|$)""") }
        val parts = LinkedHashSet<String>()
        for (anchor in doc.select("a[href]")) {
            val raw = anchor.attr("href").trim()
            if (raw.isEmpty()) continue
            val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, raw) }
            if (!resolved.contains("/txt/?", ignoreCase = true)) continue
            if (idFilter != null && !idFilter.containsMatchIn(resolved)) continue
            parts += toRelativePath(resolved, baseUrl)
        }
        if (parts.isEmpty()) return null
        val referer = toRelativePath(pageUrl, baseUrl)
        return WebNovelTxtDownload(
            parts = parts.map { WebNovelTxtPart(url = it, referer = referer) },
        )
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val url = resolveUrl(baseUrl, "/i/sor.aspx?key=${WebNovelHttp.encodeUtf8(clean)}")
        val resp = client.getHtml(url, referer = resolveUrl(baseUrl, "/i/so.aspx"))
        parseList(resp.html, baseUrl)
    }

    override suspend fun detail(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelDetail = withContext(Dispatchers.IO) {
        val initialUrl = resolveUrl(baseUrl, bookPath)
        val firstResp = client.getHtml(initialUrl)
        val firstPageUrl = firstResp.finalUrl.ifBlank { initialUrl }
        val baseDetail = parseDetailHeader(firstResp.html, baseUrl, bookPath)
        val firstToc = parseTocPage(firstResp.html, baseUrl, firstPageUrl)

        val allChapters = ArrayList<WebNovelChapterRef>(firstToc.chapters.size)
        val seenPaths = HashSet<String>(firstToc.chapters.size)
        for (ch in firstToc.chapters) {
            if (seenPaths.add(ch.chapterPath)) {
                allChapters += ch.copy(index = allChapters.size)
            }
        }

        val visited = HashSet<String>()
        visited += toRelativePath(firstPageUrl, baseUrl).substringBefore('#')
        var previousPageUrl = firstPageUrl
        var nextPath = firstToc.nextPagePath
        var pages = 1
        while (nextPath != null && nextPath !in visited && pages < MAX_TOC_PAGES) {
            visited += nextPath
            pages++
            val pageUrl = resolveUrl(baseUrl, nextPath)
            val resp = client.getHtml(pageUrl, referer = previousPageUrl)
            val effectiveUrl = resp.finalUrl.ifBlank { pageUrl }
            val tocPage = parseTocPage(resp.html, baseUrl, effectiveUrl)
            for (ch in tocPage.chapters) {
                if (seenPaths.add(ch.chapterPath)) {
                    allChapters += ch.copy(index = allChapters.size)
                }
            }
            previousPageUrl = effectiveUrl
            nextPath = tocPage.nextPagePath
        }

        baseDetail.copy(chapters = allChapters)
    }

    override suspend fun chapterContent(
        client: WebNovelHttp,
        baseUrl: String,
        chapterPath: String,
    ): String = withContext(Dispatchers.IO) {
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
            val page = parseChapterPage(resp.html, baseUrl, pageUrl = pageUrl)
            paragraphs += page.paragraphs
            currentPath = page.nextPagePath
        }
        paragraphs.joinToString("\n\n")
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val rel = matchedRelativePath(url, effectiveBaseUrl) ?: return null
        val match = BOOK_OR_CHAPTER_PATH_REGEX.find(rel) ?: return null
        return "/${match.groupValues[1]}/"
    }

    data class ParsedTocPage(
        val chapters: List<WebNovelChapterRef>,
        val nextPagePath: String?,
    )

    data class ParsedChapterPage(
        val paragraphs: List<String>,
        val nextPagePath: String?,
    )

    fun parseList(html: String, baseUrl: String): List<WebNovelSummary> =
        parseList(Jsoup.parse(html, baseUrl), baseUrl)

    private fun parseList(doc: org.jsoup.nodes.Document, baseUrl: String): List<WebNovelSummary> {
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        for (item in doc.select(".container .item")) {
            val titleAnchor = item.selectFirst(".itemtxt h1 a, .itemtxt h3 a") ?: continue
            val title = titleAnchor.text().trim()
            val href = titleAnchor.attr("href").trim()
            if (title.isEmpty() || href.isEmpty()) continue
            val bookPath = toRelativePath(href, baseUrl).substringBefore('#')
            if (!seen.add(bookPath)) continue

            val coverSrc = item.selectFirst("img")?.attr("src")?.trim().orEmpty()
            val coverPath = coverSrc.takeIf { it.isNotEmpty() }?.let { toRelativePath(it, baseUrl) }

            val paragraphs = item.select(".itemtxt p")
            val status = paragraphs.firstOrNull()?.selectFirst("span")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            val author = paragraphs
                .map { it.text().trim() }
                .firstOrNull { it.startsWith("作者：") || it.startsWith("作者:") }
                ?.substringAfter('：')
                ?.substringAfter(':')
                ?.trim()
                .orEmpty()
            val latest = item.selectFirst(".itemtxt ul li a")?.text()?.trim()?.takeIf { it.isNotEmpty() }

            results += WebNovelSummary(
                sourceId = id,
                bookPath = bookPath,
                title = title,
                author = author,
                coverPath = coverPath,
                latestChapter = latest,
                status = status,
            )
        }
        return results
    }

    fun parseDetail(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
        val header = parseDetailHeader(html, baseUrl, bookPath)
        val chapters = parseTocPage(html, baseUrl, resolveUrl(baseUrl, bookPath)).chapters
        return header.copy(chapters = chapters)
    }

    private fun parseDetailHeader(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
        val doc = Jsoup.parse(html, baseUrl)
        val title = doc.selectFirst(".itemtxt h1 a")?.text()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: doc.selectFirst(".itemtxt h1")?.ownText()?.trim().orEmpty()
        val coverSrc = doc.selectFirst(".item > a > img, .item img")?.attr("src")?.trim().orEmpty()
        val coverPath = coverSrc.takeIf { it.isNotEmpty() }?.let { toRelativePath(it, baseUrl) }
        val paragraphs = doc.select(".itemtxt p")
        val status = paragraphs.firstOrNull()?.selectFirst("span")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val author = paragraphs
            .map { it.text().trim() }
            .firstOrNull { it.startsWith("作者：") || it.startsWith("作者:") }
            ?.substringAfter('：')
            ?.substringAfter(':')
            ?.trim()
            .orEmpty()
        val description = doc.select(".des p").joinToString("\n\n") { it.text().trim() }
            .ifBlank { doc.selectFirst(".des")?.text()?.trim().orEmpty() }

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

    fun parseTocPage(html: String, baseUrl: String, pageUrl: String): ParsedTocPage {
        val effectivePageUrl = normalizeDirectoryPageUrl(pageUrl)
        val doc = Jsoup.parse(html, effectivePageUrl)
        val chapters = doc.select("#list ul li a").mapIndexedNotNull { _, anchor ->
            val chTitle = anchor.text().trim()
            val rawHref = anchor.attr("href").trim()
            if (chTitle.isEmpty() || rawHref.isEmpty()) return@mapIndexedNotNull null
            val resolved = anchor.absUrl("href").ifBlank { rawHref }.substringBefore('#')
            WebNovelChapterRef(
                index = 0,
                chapterPath = toRelativePath(resolved, baseUrl),
                title = chTitle,
            )
        }.mapIndexed { idx, ref -> ref.copy(index = idx) }

        val nextAnchor = doc.select("#pages a, .pages a")
            .firstOrNull { it.text().trim() == "下一页" }
        val rawNextHref = nextAnchor?.attr("href")?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith("javascript", ignoreCase = true) }
        val nextPagePath = rawNextHref?.let { raw ->
            val parentDir = effectivePageUrl.substringBeforeLast('/') + "/"
            val resolved = nextAnchor.absUrl("href").ifBlank { resolveUrl(parentDir, raw) }.substringBefore('#')
            toRelativePath(resolved, baseUrl)
        }

        return ParsedTocPage(chapters = chapters, nextPagePath = nextPagePath)
    }

    private fun normalizeDirectoryPageUrl(pageUrl: String): String {
        val clean = pageUrl.substringBefore('#').trim()
        if (clean.endsWith("/")) return clean
        val lastSegment = clean.substringAfterLast('/')
        return if ('.' in lastSegment) clean else "$clean/"
    }

    fun parseChapterPage(
        html: String,
        baseUrl: String,
        pageUrl: String = baseUrl,
    ): ParsedChapterPage {
        val effectiveUrl = pageUrl.substringBefore('#').ifBlank { baseUrl }
        val doc = Jsoup.parse(html, effectiveUrl)
        val con = doc.selectFirst(".con")
        val rawParagraphs = if (con != null) {
            val ps = con.select("p").map { cleanParagraph(it.text()) }.filter { it.isNotEmpty() }
            if (ps.isNotEmpty()) ps else con.wholeText().lines().map { cleanParagraph(it) }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        val nextAnchor = doc.select(".prenext a")
            .firstOrNull { it.text().trim() == "下一页" }
        val rawNextHref = nextAnchor?.attr("href")?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith("javascript", ignoreCase = true) }
        val nextHref = rawNextHref?.let { raw ->
            val parentDir = effectiveUrl.substringBeforeLast('/') + "/"
            val resolved = nextAnchor.absUrl("href").ifBlank { resolveUrl(parentDir, raw) }.substringBefore('#')
            toRelativePath(resolved, baseUrl)
        }

        return ParsedChapterPage(paragraphs = rawParagraphs, nextPagePath = nextHref)
    }

    private fun cleanParagraph(raw: String): String {
        val text = raw.replace('\u00A0', ' ').replace('\u3000', ' ').trim()
        if (text.isEmpty()) return ""
        if (NOISE_LINE_REGEX.matches(text)) return ""
        return text
    }

    private const val MAX_TOC_PAGES = 50
    private const val MAX_SUBPAGES = 15
    private val BOOK_OR_CHAPTER_PATH_REGEX = Regex("""^/(\d+)(?:/(?:(?:\d+(?:-\d+)?|p-\d+)\.html)?)?$""")
    private val NOISE_LINE_REGEX = Regex("""^[,，.。?？!！\d\s]{1,8}$""")
}
