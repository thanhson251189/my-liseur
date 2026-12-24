package com.chmouel.liseur.mywebnovel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        pagePath: String?,
    ): WebNovelBrowsePage = withContext(Dispatchers.IO) {
        val firstPath = if (sectionId == "latest") "/latest/" else "/ranking/"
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
            items = parseRankingOrSearch(doc, baseUrl),
            nextPagePath = nextPagePath,
        )
    }

    override suspend fun txtDownload(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelTxtDownload? = withContext(Dispatchers.IO) {
        val detailUrl = resolveUrl(baseUrl, bookPath)
        val detailResp = client.getHtml(detailUrl)
        val detailPageUrl = detailResp.finalUrl.ifBlank { detailUrl }
        val detailDoc = Jsoup.parse(detailResp.html, detailPageUrl)
        val downloadAnchor = detailDoc.select("a[href]").firstOrNull { anchor ->
            val href = anchor.attr("href")
            href.contains("DownSys", ignoreCase = true) ||
                (anchor.text().contains("txt", ignoreCase = true) &&
                    (anchor.text().contains("下载") || anchor.text().contains("下載")))
        } ?: return@withContext null
        val downloadPageUrl = downloadAnchor.absUrl("href").ifBlank {
            resolveUrl(detailPageUrl, downloadAnchor.attr("href").trim())
        }
        val downloadResp = client.getHtml(downloadPageUrl, referer = detailUrl)
        val downloadHtmlPageUrl = downloadResp.finalUrl.ifBlank { downloadPageUrl }
        parseTxtDownload(downloadResp.html, baseUrl, downloadHtmlPageUrl, referer = downloadHtmlPageUrl)
    }

    fun parseTxtDownload(
        html: String,
        baseUrl: String,
        pageUrl: String,
        referer: String = pageUrl,
    ): WebNovelTxtDownload? {
        val doc = Jsoup.parse(html, pageUrl)
        val anchor = doc.selectFirst("a#downurl")
            ?: doc.select("a[href]").firstOrNull { it.attr("href").contains("DownSoft", ignoreCase = true) }
            ?: return null
        val raw = anchor.attr("href").trim()
        if (raw.isEmpty()) return null
        val resolved = anchor.absUrl("href").ifBlank { resolveUrl(pageUrl, raw) }
        val fileName = anchor.attr("download").trim()
            .substringAfterLast('/')
            .takeIf { it.isNotBlank() }
        return WebNovelTxtDownload(
            parts = listOf(
                WebNovelTxtPart(
                    url = toRelativePath(resolved, baseUrl),
                    referer = toRelativePath(referer, baseUrl),
                ),
            ),
            fileName = fileName,
        )
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val body = "show=${WebNovelHttp.encodeUtf8("title,fantitle")}&classid=0&keyboard=${WebNovelHttp.encodeUtf8(clean)}"
        val resp = client.postForm(
            url = resolveUrl(baseUrl, "/e/search/index.php"),
            encodedBody = body,
            referer = resolveUrl(baseUrl, "/"),
        )
        parseRankingOrSearch(resp.html, baseUrl)
    }

    override suspend fun detail(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelDetail = withContext(Dispatchers.IO) {
        val resp = client.getHtml(resolveUrl(baseUrl, bookPath))
        parseDetail(resp.html, baseUrl, bookPath)
    }

    override suspend fun chapterContent(
        client: WebNovelHttp,
        baseUrl: String,
        chapterPath: String,
    ): String = withContext(Dispatchers.IO) {
        val resp = client.getHtml(resolveUrl(baseUrl, chapterPath))
        parseChapterContent(resp.html)
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val rel = matchedRelativePath(url, effectiveBaseUrl) ?: return null
        return BOOK_PATH_REGEX.find(rel)?.value
    }

    fun parseRankingOrSearch(html: String, baseUrl: String): List<WebNovelSummary> =
        parseRankingOrSearch(Jsoup.parse(html, baseUrl), baseUrl)

    private fun parseRankingOrSearch(doc: org.jsoup.nodes.Document, baseUrl: String): List<WebNovelSummary> {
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

    fun parseHomeLatest(html: String, baseUrl: String): List<WebNovelSummary> {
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

    fun parseDetail(html: String, baseUrl: String, bookPath: String): WebNovelDetail {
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

    fun parseChapterContent(html: String): String {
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
