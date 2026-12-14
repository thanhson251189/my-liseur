package com.chmouel.liseur.mywebnovel

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.resource.Resource

/**
 * Entry hook called from `ReaderViewModel` when opening a publication.
 * Returns null immediately for any regular book (or when the module is disabled)
 * so upstream reading behavior stays completely untouched.
 */
class WebNovelFeature(context: Context) {
    private val webNovel = WebNovel.get(context)

    fun wrap(container: Container<Resource>, bookId: String): WebNovelContainer? {
        if (!webNovel.prefs.enabled.value) return null
        val path = resolveFilePath(bookId) ?: return null
        if (!path.contains("/${WebNovel.EPUB_DIR}/") && !path.contains("\\${WebNovel.EPUB_DIR}\\")) {
            return null
        }
        val book = runBlocking { webNovel.dao.getBookByEpubPath(path) } ?: return null
        return WebNovelContainer(container, book.bookKey, webNovel)
    }

    private fun resolveFilePath(bookId: String): String? {
        if (bookId.startsWith("file://", ignoreCase = true)) {
            return runCatching { Uri.parse(bookId).path }.getOrNull()
        }
        return bookId.takeIf { it.isNotBlank() }
    }
}
