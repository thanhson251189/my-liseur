package com.chmouel.liseur.mywebnovel

/** Registry of built-in web novel sources and direct-URL matching. */
object WebNovelSourceRegistry {
    val sources: List<WebNovelSource> = listOf(
        Sudugu520Source,
        PiaotiaSource,
        Txt520Source,
        XszjSource,
    )

    private val byId: Map<String, WebNovelSource> = sources.associateBy { it.id }

    fun findById(id: String): WebNovelSource? = byId[id]

    data class UrlMatch(
        val source: WebNovelSource,
        val bookPath: String,
    )

    /** Matches a pasted book URL against all known sources (using their effective or default base URLs). */
    fun matchUrl(url: String, effectiveBaseUrlFor: (WebNovelSource) -> String): UrlMatch? {
        for (source in sources) {
            val bookPath = source.matchBookPath(url, effectiveBaseUrlFor(source))
            if (bookPath != null) return UrlMatch(source, bookPath)
        }
        return null
    }
}
