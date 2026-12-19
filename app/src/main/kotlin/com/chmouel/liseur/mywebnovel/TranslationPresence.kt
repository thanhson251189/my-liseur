package com.chmouel.liseur.mywebnovel

import android.content.Context
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.mypretranslate.isWebNovelEpubPath
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fork feature (MY_CHANGES.md, docs/fork/mywebnovel.md and docs/fork/mypretranslate.md):
 * which of the asked-for book addresses a translation cache may keep.
 *
 * A cache drops what is no longer on a shelf, but web novels are read without
 * ever being shelved: their EPUBs live under [WebNovel.EPUB_DIR] and their
 * cached sentences would be thrown away on the next opening. A web-novel file
 * that still stands on disk therefore counts as present. The disk check runs on
 * [Dispatchers.IO] because it stats one file per address.
 */
internal fun translationPresentUrls(context: Context, books: BookDao): suspend (List<String>) -> List<String> =
    { urls ->
        val library = books.presentUrls(urls)
        val missing = urls.filterNot { it in library }
        if (missing.isEmpty()) {
            library
        } else {
            val webDir = File(context.filesDir, WebNovel.EPUB_DIR)
            val web = withContext(Dispatchers.IO) {
                missing.filter { u ->
                    isWebNovelEpubPath(android.net.Uri.parse(u).takeIf { it.scheme == "file" }?.path, webDir)
                }
            }
            library + web
        }
    }
