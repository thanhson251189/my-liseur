package com.chmouel.liseur.mywebnovel

import java.net.URI
import java.security.MessageDigest

/** High-level medium of a web novel source. */
enum class ContentType {
    TEXT,
    COMIC,
}

/** Primary language served by a web novel source. */
enum class SourceLanguage(val bcp47: String) {
    ZH("zh-Hans"),
    EN("en"),
    VI("vi"),
    JA("ja"),
    OTHER("und"),
}

/** Descriptive capabilities or content markers attached to a source. */
enum class SourceTag {
    ADULT_18,
    RAW,
    TRANSLATED,
    TXT_DOWNLOAD,
}

/**
 * Filter applied across both the source list and federated search:
 * empty sets mean "no filter on this axis"; selections within an axis
 * combine with OR, across axes with AND.
 */
data class SourceFilter(
    val contentTypes: Set<ContentType> = emptySet(),
    val languages: Set<SourceLanguage> = emptySet(),
    val tags: Set<SourceTag> = emptySet(),
) {
    val isEmpty: Boolean
        get() = contentTypes.isEmpty() && languages.isEmpty() && tags.isEmpty()

    fun matches(source: WebNovelSource, hideAdult: Boolean): Boolean {
        if (hideAdult && SourceTag.ADULT_18 in source.tags) return false
        if (contentTypes.isNotEmpty() && source.contentType !in contentTypes) return false
        if (languages.isNotEmpty() && source.language !in languages) return false
        if (tags.isNotEmpty() && source.tags.none { it in tags }) return false
        return true
    }

    fun toggleContentType(type: ContentType): SourceFilter =
        copy(contentTypes = if (type in contentTypes) contentTypes - type else contentTypes + type)

    fun toggleLanguage(language: SourceLanguage): SourceFilter =
        copy(languages = if (language in languages) languages - language else languages + language)

    fun toggleTag(tag: SourceTag): SourceFilter =
        copy(tags = if (tag in tags) tags - tag else tags + tag)
}

/** Lightweight book summary returned by browse or search. */
data class WebNovelSummary(
    val sourceId: String,
    val bookPath: String,
    val title: String,
    val author: String = "",
    val coverPath: String? = null,
    val latestChapter: String? = null,
    val status: String? = null,
    val description: String? = null,
)

/** One page of a source's browse listing; [nextPagePath] is relative to the source base URL. */
data class WebNovelBrowsePage(
    val items: List<WebNovelSummary>,
    val nextPagePath: String? = null,
)

/** One downloadable plain-text part of a book, with the page that must be sent as its Referer. */
data class WebNovelTxtPart(
    val url: String,
    val referer: String? = null,
)

/** A downloadable plain-text edition found on the book's page. */
data class WebNovelTxtDownload(
    val parts: List<WebNovelTxtPart>,
    val fileName: String? = null,
)

/** Chapter entry inside [WebNovelDetail]; [chapterPath] is relative to the source base URL. */
data class WebNovelChapterRef(
    val index: Int,
    val chapterPath: String,
    val title: String,
)

/** Full book metadata and ordered table of contents. */
data class WebNovelDetail(
    val sourceId: String,
    val bookPath: String,
    val title: String,
    val author: String = "",
    val coverPath: String? = null,
    val status: String? = null,
    val description: String = "",
    val chapters: List<WebNovelChapterRef>,
)

/** Browse category exposed by a source (e.g. Latest, Ranking, Completed). */
data class WebNovelBrowseSection(
    val id: String,
    val kind: BrowseKind,
)

enum class BrowseKind {
    LATEST,
    RANKING,
    COMPLETED,
}

/** Contract implemented by every built-in (and future rule-based) web novel source. */
interface WebNovelSource {
    val id: String
    val name: String
    val defaultBaseUrl: String
    val contentType: ContentType
    val language: SourceLanguage
    val tags: Set<SourceTag>
    val browseSections: List<WebNovelBrowseSection>

    suspend fun browse(
        client: WebNovelHttp,
        baseUrl: String,
        sectionId: String,
        pagePath: String? = null,
    ): WebNovelBrowsePage

    suspend fun search(client: WebNovelHttp, baseUrl: String, query: String): List<WebNovelSummary>

    suspend fun detail(client: WebNovelHttp, baseUrl: String, bookPath: String): WebNovelDetail

    suspend fun chapterContent(client: WebNovelHttp, baseUrl: String, chapterPath: String): String

    /** Finds the book's plain-text download parts, or null when the source offers none. */
    suspend fun txtDownload(client: WebNovelHttp, baseUrl: String, bookPath: String): WebNovelTxtDownload? = null

    /** Extracts a relative [bookPath] when a pasted URL targets this source; null otherwise. */
    fun matchBookPath(url: String, effectiveBaseUrl: String): String?
}

fun bookKeyOf(sourceId: String, bookPath: String): String = "$sourceId|$bookPath"

fun fileSlugOf(bookKey: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bookKey.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { "%02x".format(it) }
}

/**
 * Normalizes a user-edited base URL: accepts http/https only, trims whitespace
 * and trailing slashes, and rejects blank or hostless inputs.
 */
fun normalizeBaseUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    val parsed = runCatching { URI(withScheme) }.getOrNull() ?: return null
    val scheme = parsed.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = parsed.host?.takeIf { it.isNotBlank() } ?: return null
    val port = if (parsed.port > 0) ":${parsed.port}" else ""
    val path = parsed.rawPath?.trimEnd('/').orEmpty()
    return "$scheme://$host$port$path"
}

/** Resolves a relative path, protocol-relative URL, or absolute URL against [baseUrl]. */
fun resolveUrl(baseUrl: String, pathOrUrl: String): String {
    val cleanBase = baseUrl.trimEnd('/')
    val clean = pathOrUrl.trim()
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        return clean
    }
    if (clean.startsWith("//")) {
        val scheme = cleanBase.substringBefore("://", "https")
        return "$scheme:$clean"
    }
    if (clean.startsWith("/")) {
        val origin = runCatching {
            val uri = URI(cleanBase)
            val port = if (uri.port > 0) ":${uri.port}" else ""
            "${uri.scheme}://${uri.host}$port"
        }.getOrElse { cleanBase }
        return "$origin$clean"
    }
    return "$cleanBase/$clean"
}

/** Strips origin when [urlOrPath] shares host with [baseUrl]; keeps cross-host URLs (e.g. CDN covers) intact. */
fun toRelativePath(urlOrPath: String, baseUrl: String): String {
    val trimmed = urlOrPath.trim()
    if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
    val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return trimmed
    val sameHost = uri.host.equals(baseUri.host, ignoreCase = true) ||
        extractHost(trimmed) == extractHost(baseUrl)
    if (!sameHost) {
        return trimmed
    }
    val q = uri.rawQuery?.let { "?$it" }.orEmpty()
    return (uri.rawPath?.ifEmpty { "/" } ?: "/") + q
}

fun extractNormalizedPath(url: String): String? =
    runCatching { URI(url.trim()).rawPath?.substringBefore('#')?.substringBefore('?') }.getOrNull()

fun extractHost(url: String): String? =
    runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull()

/** Returns the normalized relative path when [url] matches [effectiveBaseUrl] or [defaultBaseUrl], else null. */
fun WebNovelSource.matchedRelativePath(url: String, effectiveBaseUrl: String): String? {
    val trimmed = url.trim()
    val host = extractHost(trimmed) ?: return null
    val knownHosts = setOfNotNull(extractHost(effectiveBaseUrl), extractHost(defaultBaseUrl))
    if (host !in knownHosts) return null
    return extractNormalizedPath(trimmed) ?: toRelativePath(trimmed, effectiveBaseUrl).substringBefore('#')
}
