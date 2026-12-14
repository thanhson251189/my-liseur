package com.chmouel.liseur.mywebnovel

import org.jsoup.Jsoup

/**
 * Adapter for txt520 (https://txt520.com).
 * UTF-8 EmpireCMS site with Traditional/Simplified Chinese content.
 */
object Txt520Source : WebNovelSource {
    override val id: String = "txt520"
    override val name: String = "txt520"
    override val defaultBaseUrl: String = "https://txt520.com"
    override val contentType: ContentType = ContentType.TEXT
    override val language: SourceLanguage = SourceLanguage.ZH
    override val tags: Set<SourceTag> = setOf(SourceTag.RAW, SourceTag.TXT_DOWNLOAD)

    override val browseSections: List<WebNovelBrowseSection> = listOf(
        WebNovelBrowseSection("ranking", BrowseKind.RANKING),
        WebNovelBrowseSection("latest", BrowseKind.LATEST),
    )

    override suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
    ): List<WebNovelSummary> {
        return if (sectionId == "latest") {
            val resp = client.getHtml(resolveUrl(baseUrl, "/"))
            parseHomeLatest(resp.html, baseUrl)
        } else {
            val resp = client.getHtml(resolveUrl(baseUrl, "/ranking/"))
            parseRankingOrSearch(resp.html, baseUrl)
        }
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val body = "show=${WebNovelHttp.encodeUtf8("title,fantitle")}&classid=0&keyboard=${WebNovelHttp.encodeUtf8(clean)}"
        val resp = client.postForm(
            url = resolveUrl(baseUrl, "/e/search/index.php"),
            encodedBody = body,
            referer = resolveUrl(baseUrl, "/"),
        )
        return parseRankingOrSearch(resp.html, baseUrl)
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
        val resp = client.getHtml(resolveUrl(baseUrl, chapterPath))
        return parseChapterContent(resp.html)
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val trimmed = url.trim()
        val host = extractHost(trimmed) ?: return null
        val knownHosts = setOfNotNull(extractHost(effectiveBaseUrl), extractHost(defaultBaseUrl))
        if (host !in knownHosts) return null
        val rel = extractNormalizedPath(trimmed) ?: toRelativePath(trimmed, effectiveBaseUrl)
        return BOOK_PATH_REGEX.find(rel)?.value
    }

    internal fun parseRankingOrSearch(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        for (li in doc.select(".box ul.list li")) {
            val anchor = li.selectFirst("a.title") ?: continue
            val href = anchor.attr("href").trim()
            if (href.isEmpty()) continue
            val bookPath = toRelativePath(href, baseUrl)
            if (!seen.add(bookPath)) continue

            val titleEl = anchor.selectFirst("b")?.clone()
            titleEl?.select("label")?.remove()
            val title = (titleEl?.text() ?: anchor.text()).trim()
            if (title.isEmpty()) continue

            val writerSpans = li.select(".bookWriter span")
            val author = writerSpans.firstOrNull()?.text()
                ?.removePrefix("作者:")
                ?.removePrefix("作者：")
                ?.trim()
                .orEmpty()
            val desc = li.selectFirst("p.desc")?.text()?.trim()?.takeIf { it.isNotEmpty() }

            results += WebNovelSummary(
                sourceId = id,
                bookPath = bookPath,
                title = title,
                author = author,
                description = desc,
            )
        }
        return results
    }

    internal fun parseHomeLatest(html: String, baseUrl: String): List<WebNovelSummary> {
        val doc = Jsoup.parse(html, baseUrl)
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        for (a in doc.select("a[href]")) {
            val href = a.attr("href").trim()
            val rel = toRelativePath(href, baseUrl)
            if (!BOOK_PATH_REGEX.matches(rel)) continue
            if (!seen.add(rel)) continue
            val title = a.text().trim().replace(CATEGORY_PREFIX_REGEX, "").trim()
            if (title.isEmpty()) continue
            val author = a.parent()?.selectFirst("label")?.text()?.trim()
                ?.takeUnless { DATE_ONLY_REGEX.matches(it) }
                .orEmpty()
            results += WebNovelSummary(
                sourceId = id,
                bookPath = rel,
                title = title,
                author = author,
            )
            if (results.size >= MAX_HOME_ITEMS) break
        }
        return results
    }

    internal fun parseDetail(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
        val pageUrl = resolveUrl(baseUrl, bookPath)
        val doc = Jsoup.parse(html, pageUrl)
        val title = doc.selectFirst(".nav_name h1")?.text()?.trim().orEmpty()
        val authorEl = doc.selectFirst(".nav_autor")?.clone()
        authorEl?.select("label")?.remove()
        val author = authorEl?.text()?.trim().orEmpty()
        val description = doc.selectFirst(".main_content .desc")?.wholeText()
            ?.replace('\u00A0', ' ')
            ?.lines()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString("\n")
            .orEmpty()

        val seen = HashSet<String>()
        val chapters = mutableListOf<WebNovelChapterRef>()
        for (a in doc.select(".main_content .list li a[href]")) {
            val chTitle = a.text().trim()
            val rawHref = a.attr("href").trim()
            if (chTitle.isEmpty() || rawHref.isEmpty()) continue
            val resolved = a.absUrl("href").ifBlank { rawHref }.substringBefore('#')
            val chPath = toRelativePath(resolved, baseUrl)
            if (!seen.add(chPath)) continue
            chapters += WebNovelChapterRef(index = chapters.size, chapterPath = chPath, title = chTitle)
        }

        return WebNovelDetail(
            sourceId = id,
            bookPath = bookPath,
            title = title,
            author = author,
            description = description,
            chapters = chapters,
        )
    }

    internal fun parseChapterContent(html: String): String {
        val doc = Jsoup.parse(html)
        val content = doc.selectFirst(".box-artic .content, .content") ?: return ""
        content.select("script, style, ins").remove()
        content.select("br").after("\n")
        val paragraphs = content.select("p")
        val lines = if (paragraphs.isNotEmpty()) {
            paragraphs.flatMap { p -> p.wholeText().lines() }
        } else {
            content.wholeText().lines()
        }
        return lines
            .map { cleanLine(it) }
            .filter { isUsefulLine(it) }
            .joinToString("\n\n")
    }

    private fun cleanLine(raw: String): String =
        raw.replace('\u00A0', ' ').replace('\u3000', ' ').trim()

    private fun isUsefulLine(line: String): Boolean =
        line.isNotEmpty() && !line.contains("txt520.com", ignoreCase = true)

    private const val MAX_HOME_ITEMS = 60
    private val BOOK_PATH_REGEX = Regex("""^/(?!view/|e/)[a-zA-Z0-9_-]+/\d+\.html$""")
    private val CATEGORY_PREFIX_REGEX = Regex("""^\[[^\]]+\]\s*""")
    private val DATE_ONLY_REGEX = Regex("""^\d{2}-\d{2}$""")
}
