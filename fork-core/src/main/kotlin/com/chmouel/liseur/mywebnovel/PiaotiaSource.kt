package com.chmouel.liseur.mywebnovel

import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Adapter for 飘天文学 (https://www.piaotia.com).
 * GBK-encoded classic Jieqi novel site: metadata lives on `/bookinfo/a/b.html`,
 * full chapter list on `/html/a/b/`.
 */
object PiaotiaSource : WebNovelSource {
    override val id: String = "piaotia"
    override val name: String = "飘天文学 (piaotia)"
    override val defaultBaseUrl: String = "https://www.piaotia.com"
    override val contentType: ContentType = ContentType.TEXT
    override val language: SourceLanguage = SourceLanguage.ZH
    override val tags: Set<SourceTag> = setOf(SourceTag.RAW)

    private val gbk: Charset = Charset.forName("GBK")

    override val browseSections: List<WebNovelBrowseSection> = listOf(
        WebNovelBrowseSection("ranking", BrowseKind.RANKING),
        WebNovelBrowseSection("latest", BrowseKind.LATEST),
        WebNovelBrowseSection("completed", BrowseKind.COMPLETED),
    )

    override suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
        pagePath: String?,
    ): WebNovelBrowsePage = withContext(Dispatchers.IO) {
        val firstPath = when (sectionId) {
            "latest" -> "/booktoplastupdate/0/1.html"
            "completed" -> "/quanben/index.html"
            else -> "/booktopallvisit/0/1.html"
        }
        val path = pagePath?.takeIf { it.isNotBlank() } ?: firstPath
        val url = resolveUrl(baseUrl, path)
        val resp = client.getHtml(url, charset = gbk)
        parseBrowsePage(resp.html, baseUrl, resp.finalUrl.ifBlank { url })
    }

    fun parseBrowsePage(html: String, baseUrl: String, pageUrl: String = baseUrl): WebNovelBrowsePage {
        val doc = Jsoup.parse(html, pageUrl)
        val nextAnchor = doc.selectFirst("#pagelink a.next")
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
            items = parseGridList(doc, baseUrl),
            nextPagePath = nextPagePath,
        )
    }

    override suspend fun search(
        client: WebNovelHttp,
        baseUrl: String,
        query: String,
    ): List<WebNovelSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val body = "searchtype=articlename&searchkey=${WebNovelHttp.encodeGbk(clean)}&Submit=+%CB%D1+%CB%F7+"
        val resp = client.postForm(
            url = resolveUrl(baseUrl, "/modules/article/search.php"),
            encodedBody = body,
            charset = gbk,
            referer = resolveUrl(baseUrl, "/"),
        )
        if ("/bookinfo/" in resp.finalUrl) {
            val bookPath = toRelativePath(resp.finalUrl, baseUrl)
            listOfNotNull(parseBookInfoSummary(resp.html, baseUrl, bookPath))
        } else {
            parseGridList(resp.html, baseUrl)
        }
    }

    override suspend fun detail(
        client: WebNovelHttp,
        baseUrl: String,
        bookPath: String,
    ): WebNovelDetail = withContext(Dispatchers.IO) {
        val infoResp = client.getHtml(resolveUrl(baseUrl, bookPath), charset = gbk)
        val parsed = parseBookInfo(infoResp.html, baseUrl, bookPath)
        val tocResp = client.getHtml(resolveUrl(baseUrl, parsed.tocPath), charset = gbk)
        val chapters = parseToc(tocResp.html, parsed.tocPath)
        WebNovelDetail(
            sourceId = id,
            bookPath = bookPath,
            title = parsed.title,
            author = parsed.author,
            coverPath = parsed.coverPath,
            status = parsed.status,
            description = parsed.description,
            chapters = chapters,
        )
    }

    override suspend fun chapterContent(
        client: WebNovelHttp,
        baseUrl: String,
        chapterPath: String,
    ): String = withContext(Dispatchers.IO) {
        val resp = client.getHtml(resolveUrl(baseUrl, chapterPath), charset = gbk)
        parseChapterContent(resp.html)
    }

    override fun matchBookPath(url: String, effectiveBaseUrl: String): String? {
        val rel = matchedRelativePath(url, effectiveBaseUrl) ?: return null
        BOOKINFO_PATH_REGEX.find(rel)?.let { return "/bookinfo/${it.groupValues[1]}/${it.groupValues[2]}.html" }
        HTML_PATH_REGEX.find(rel)?.let { return "/bookinfo/${it.groupValues[1]}/${it.groupValues[2]}.html" }
        return null
    }

    data class ParsedBookInfo(
        val title: String,
        val author: String,
        val coverPath: String?,
        val status: String?,
        val description: String,
        val tocPath: String,
    )

    fun parseGridList(html: String, baseUrl: String): List<WebNovelSummary> =
        parseGridList(Jsoup.parse(html, baseUrl), baseUrl)

    private fun parseGridList(doc: Document, baseUrl: String): List<WebNovelSummary> {
        val seen = HashSet<String>()
        val results = mutableListOf<WebNovelSummary>()
        for (row in doc.select("table.grid tr")) {
            val cells = row.select("td")
            if (cells.size < 3) continue
            val bookLink = cells[0].selectFirst("a[href*=/bookinfo/]") ?: continue
            val title = bookLink.text().trim()
            val href = bookLink.attr("href").trim()
            if (title.isEmpty() || href.isEmpty()) continue
            val bookPath = toRelativePath(href, baseUrl)
            if (!seen.add(bookPath)) continue

            val latest = cells.getOrNull(1)?.selectFirst("a")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            val author = cells.getOrNull(2)?.text()?.trim().orEmpty()
            val status = cells.getOrNull(5)?.text()?.trim()?.takeIf { it.isNotEmpty() }
            results += WebNovelSummary(
                sourceId = id,
                bookPath = bookPath,
                title = title,
                author = author,
                latestChapter = latest,
                status = status,
            )
        }
        return results
    }

    fun parseBookInfoSummary(html: String, baseUrl: String, bookPath: String): WebNovelSummary? {
        val info = parseBookInfo(html, baseUrl, bookPath)
        if (info.title.isBlank()) return null
        return WebNovelSummary(
            sourceId = id,
            bookPath = bookPath,
            title = info.title,
            author = info.author,
            coverPath = info.coverPath,
            status = info.status,
            description = info.description.takeIf { it.isNotBlank() },
        )
    }

    fun parseBookInfo(html: String, baseUrl: String, bookPath: String): ParsedBookInfo {
        val doc = Jsoup.parse(html, baseUrl)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        var author = ""
        var status: String? = null
        for (td in doc.select("td")) {
            val compact = td.text().replace("\u00A0", "").replace(" ", "").trim()
            if (compact.startsWith("作者：") && author.isEmpty()) {
                author = compact.removePrefix("作者：").trim()
            } else if (compact.startsWith("文章状态：") && status == null) {
                status = compact.removePrefix("文章状态：").trim().takeIf { it.isNotEmpty() }
            }
        }
        val coverSrc = doc.selectFirst("img[src*=/files/article/image/]")?.attr("src")?.trim().orEmpty()
        val coverPath = coverSrc.takeIf { it.isNotEmpty() }?.let { toRelativePath(it, baseUrl) }

        val descLabel = doc.selectFirst("span.hottext:contains(内容简介)")
        val description = if (descLabel?.parent() != null) {
            extractDescriptionFromParent(descLabel.parent()!!.html())
        } else {
            ""
        }

        val tocHref = doc.select("a[href*=/html/]")
            .firstOrNull { a ->
                val h = a.attr("href").trim()
                h.endsWith("/") || h.endsWith("/index.html")
            }
            ?.attr("href")
            ?.trim()
        val tocPath = if (!tocHref.isNullOrEmpty()) {
            val rel = toRelativePath(tocHref, baseUrl)
            if (rel.endsWith("/index.html")) rel.removeSuffix("index.html") else rel
        } else {
            BOOKINFO_PATH_REGEX.find(bookPath)
                ?.let { "/html/${it.groupValues[1]}/${it.groupValues[2]}/" }
                ?: bookPath
        }

        return ParsedBookInfo(
            title = title,
            author = author,
            coverPath = coverPath,
            status = status,
            description = description,
            tocPath = tocPath,
        )
    }

    private fun extractDescriptionFromParent(parentHtml: String): String {
        val marker = "内容简介："
        val idx = parentHtml.indexOf(marker)
        if (idx < 0) return ""
        val after = parentHtml.substring(idx + marker.length)
            .substringBefore("<table")
            .substringBefore("<div")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
        return Jsoup.parse(after).wholeText()
            .replace('\u00A0', ' ')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun parseToc(html: String, tocPath: String): List<WebNovelChapterRef> {
        val doc = Jsoup.parse(html)
        val baseDir = if (tocPath.endsWith("/")) tocPath else tocPath.substringBeforeLast('/') + "/"
        val seen = HashSet<String>()
        val chapters = mutableListOf<WebNovelChapterRef>()
        for (a in doc.select("li a[href]")) {
            val href = a.attr("href").trim()
            val title = a.text().trim()
            if (title.isEmpty() || !CHAPTER_HREF_REGEX.matches(href)) continue
            val fullPath = if (href.startsWith("/")) href else "$baseDir$href"
            if (!seen.add(fullPath)) continue
            chapters += WebNovelChapterRef(index = chapters.size, chapterPath = fullPath, title = title)
        }
        return chapters
    }

    fun parseChapterContent(html: String): String {
        val doc: Document = Jsoup.parse(html)
        val body = doc.body()
        body.select("script, style, table, #guild, #shop, .toplink, .bottomlink, #feit2, #Commenddiv, h1").remove()
        val rawHtml = body.html()
            .substringBefore("重要声明：")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
        val text = Jsoup.parse(rawHtml).wholeText()
        return text.lines()
            .map { it.replace('\u00A0', ' ').replace('\u3000', ' ').trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.contains("飘天文学") &&
                    !line.contains("www.piaotia") &&
                    !line.contains("章节错误") &&
                    line != "(《》)"
            }
            .map { it.replace("(《》)", "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
    }

    private val BOOKINFO_PATH_REGEX = Regex("""^/bookinfo/(\d+)/(\d+)\.html$""")
    private val HTML_PATH_REGEX = Regex("""^/html/(\d+)/(\d+)/.*$""")
    private val CHAPTER_HREF_REGEX = Regex("""^(?:/html/\d+/\d+/)?\d+\.html$""")
}
