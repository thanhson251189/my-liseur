package com.chmouel.liseur.mywebnovel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNovelModelsTest {

    private fun source(
        id: String = "sudugu520",
        defaultBaseUrl: String = "https://sudugu520.com",
    ): WebNovelSource = object : WebNovelSource {
        override val id = id
        override val name = id
        override val defaultBaseUrl = defaultBaseUrl
        override val contentType = ContentType.TEXT
        override val language = SourceLanguage.ZH
        override val tags: Set<SourceTag> = emptySet()
        override val browseSections: List<WebNovelBrowseSection> = emptyList()
        override suspend fun browse(client: WebNovelHttp, baseUrl: String, sectionId: String, pagePath: String?) =
            WebNovelBrowsePage(emptyList())
        override suspend fun search(client: WebNovelHttp, baseUrl: String, query: String) = emptyList<WebNovelSummary>()
        override suspend fun detail(client: WebNovelHttp, baseUrl: String, bookPath: String) =
            WebNovelDetail(id, bookPath, id, chapters = emptyList())
        override suspend fun chapterContent(client: WebNovelHttp, baseUrl: String, chapterPath: String) = ""
        override fun matchBookPath(url: String, effectiveBaseUrl: String): String? = null
    }

    @Test
    fun `resolveUrl handles protocol relative, root, relative and absolute paths`() {
        val base = "https://sudugu520.com/14/"
        assertEquals("https://cdn.example.org/c.jpg", resolveUrl(base, "//cdn.example.org/c.jpg"))
        assertEquals("https://sudugu520.com/book/12/", resolveUrl(base, "/book/12/"))
        assertEquals("https://sudugu520.com:8443/book/12/", resolveUrl("https://sudugu520.com:8443/", "/book/12/"))
        assertEquals("https://sudugu520.com/14/chapter/3.html", resolveUrl(base, "chapter/3.html"))
        assertEquals("https://other.example/x", resolveUrl(base, "https://other.example/x"))
        assertEquals("https://sudugu520.com/book/12/", resolveUrl(base, "  /book/12/  "))
    }

    @Test
    fun `resolveUrl keeps the scheme of an http base for protocol relative paths`() {
        assertEquals("http://cdn.example.org/c.jpg", resolveUrl("http://sudugu520.com/14", "//cdn.example.org/c.jpg"))
    }

    @Test
    fun `matchedRelativePath accepts effective and default hosts and rejects foreign ones`() {
        val s = source()
        assertEquals(
            "/14/book/1",
            s.matchedRelativePath("https://www.sudugu520.com/14/book/1?from=share#top", "https://sudugu520.com"),
        )
        assertEquals(
            "/14/book/1",
            s.matchedRelativePath("https://mirror.example/14/book/1", "https://mirror.example"),
        )
        assertEquals(
            "/14/book/1",
            s.matchedRelativePath("https://sudugu520.com/14/book/1", "https://mirror.example"),
        )
        assertNull(s.matchedRelativePath("https://evil.example/14/book/1", "https://sudugu520.com"))
        assertNull(s.matchedRelativePath("not a url", "https://sudugu520.com"))
    }

    @Test
    fun `fileSlug is stable, short and separates books`() {
        val key = bookKeyOf("piaotia", "/book/1")
        assertEquals("piaotia|/book/1", key)
        val slug = fileSlugOf(key)
        assertEquals(16, slug.length)
        assertTrue(slug.all { it in "0123456789abcdef" })
        assertEquals(slug, fileSlugOf(bookKeyOf("piaotia", "/book/1")))
        assertNotEquals(slug, fileSlugOf(bookKeyOf("piaotia", "/book/2")))
        assertNotEquals(slug, fileSlugOf(bookKeyOf("sudugu520", "/book/1")))
    }

    @Test
    fun `extractHost lowercases and drops www while extractNormalizedPath drops query and fragment`() {
        assertEquals("example.com", extractHost("https://www.EXAMPLE.com/a"))
        assertNull(extractHost("not a url"))
        assertEquals("/14/p-2.html", extractNormalizedPath("https://x.example/14/p-2.html?from=share#dir"))
        assertNull(extractNormalizedPath("not a url"))
    }
}
