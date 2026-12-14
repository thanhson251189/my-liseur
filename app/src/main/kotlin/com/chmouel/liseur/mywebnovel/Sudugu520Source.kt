package com.chmouel.liseur.mywebnovel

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
    override val tags: Set<SourceTag> = setOf(SourceTag.RAW)

    override val browseSections: List<WebNovelBrowseSection> = listOf(
        WebNovelBrowseSection("latest", BrowseKind.LATEST),
        WebNovelBrowseSection("ranking", BrowseKind.RANKING),
        WebNovelBrowseSection("completed", BrowseKind.COMPLETED),
    )

    override suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
    ): List<WebNovelSummary> {
        val path = when (sectionId) {
            "ranking" -> "/paihang/"
            "completed" -> "/wanjie/"
            else -> "/zuixin/"
        }
        val resp = client.getHtml(resolveUrl(baseUrl, path))
        return parseList(resp.html, baseUrl)
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val url = resolveUrl(baseUrl, "/i/sor.aspx?key=${WebNovelHttp.encodeUtf8(clean)}")
        val resp = client.getHtml(url, referer = resolveUrl(baseUrl, "/i/so.aspx"))
        return parseList(resp.html, baseUrl)
    }

    override suspend fun detail(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelDetail {
        val resp = client.getHtml(resolveUrl(baseUrl, bookPath))
        return parseDetail(resp.html, baseUrl, bookPath)
    }

    override suspend fun chapterContent(
        client: WebNovelHttp,
        baseUrl: String,
        chapterPath: String,
    ): String {
        val paragraphs = mutableListOf<String>()
        val visited = HashSet<String>()
        var currentPath: String? = chapterPath
        var steps = 0
        while (currentPath != null && currentPath !in visited && steps < MAX_SUBPAGES) {
            visited += currentPath
            steps++
            val resp = client.getHtml(resolveUrl(baseUrl, currentPath))
            val page = parseChapterPage(resp.html, baseUrl)
            paragraphs += page.paragraphs
            currentPath = page.nextPagePath
        }
        return paragraphs.joinToString("\n\n")
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val trimmed = url.trim()
        val host = extractHost(trimmed) ?: return null
        val knownHosts = setOfNotNull(extractHost(effectiveBaseUrl), extractHost(defaultBaseUrl))
        if (host !in knownHosts) return null
        val rel = toRelativePath(trimmed, effectiveBaseUrl)
        val match = BOOK_OR_CHAPTER_PATH_REGEX.find(rel) ?: return null
        return "/${match.groupValues[1]}/"
    }

    internal data class ParsedChapterPage(
        val paragraphs: List<String>,
        val nextPagePath: String?,
    )

    internal fun parseList(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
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

    internal fun parseDetail(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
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

        val chapters = doc.select("#list ul li a").mapIndexedNotNull { _, anchor ->
            val chTitle = anchor.text().trim()
            val chHref = anchor.attr("href").trim()
            if (chTitle.isEmpty() || chHref.isEmpty()) return@mapIndexedNotNull null
            WebNovelChapterRef(
                index = 0,
                chapterPath = toRelativePath(chHref, baseUrl),
                title = chTitle,
            )
        }.mapIndexed { idx, ref -> ref.copy(index = idx) }

        return WebNovelDetail(
            sourceId = id,
            bookPath = bookPath,
            title = title,
            author = author,
            coverPath = coverPath,
            status = status,
            description = description,
            chapters = chapters,
        )
    }

    internal fun parseChapterPage(html: String, baseUrl: String): ParsedChapterPage {
        val doc = Jsoup.parse(html, baseUrl)
        val con = doc.selectFirst(".con")
        val rawParagraphs = if (con != null) {
            val ps = con.select("p").map { cleanParagraph(it.text()) }.filter { it.isNotEmpty() }
            if (ps.isNotEmpty()) ps else con.wholeText().lines().map { cleanParagraph(it) }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        val nextHref = doc.select(".prenext a")
            .firstOrNull { it.text().trim() == "下一页" }
            ?.attr("href")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith("javascript", ignoreCase = true) }
            ?.let { toRelativePath(it, baseUrl) }

        return ParsedChapterPage(paragraphs = rawParagraphs, nextPagePath = nextHref)
    }

    private fun cleanParagraph(raw: String): String {
        val text = raw.replace('\u00A0', ' ').replace('\u3000', ' ').trim()
        if (text.isEmpty()) return ""
        if (NOISE_LINE_REGEX.matches(text)) return ""
        return text
    }

    private const val MAX_SUBPAGES = 15
    private val BOOK_OR_CHAPTER_PATH_REGEX = Regex("""^/(\d+)(?:/(?:\d+(?:-\d+)?\.html)?)?$""")
    private val NOISE_LINE_REGEX = Regex("""^[,，.。?？!！\d\s]{1,8}$""")
}
