package com.chmouel.liseur.mywebnovel

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Saved web novel metadata stored in `mywebnovel.db` (isolated from `liseur.db`).
 * Paths are stored relative to the source base URL so domain updates keep every
 * book and chapter intact.
 */
@Entity(
    tableName = "web_books",
    indices = [
        Index(value = ["epub_path"]),
        Index(value = ["last_opened_at"]),
    ],
)
data class WebBookEntity(
    @PrimaryKey @ColumnInfo(name = "book_key") val bookKey: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "book_path") val bookPath: String,
    @ColumnInfo(name = "file_slug") val fileSlug: String,
    val title: String,
    val author: String,
    @ColumnInfo(name = "cover_path") val coverPath: String? = null,
    @ColumnInfo(name = "local_cover_path") val localCoverPath: String? = null,
    val status: String? = null,
    val description: String = "",
    @ColumnInfo(name = "total_chapters") val totalChapters: Int = 0,
    @ColumnInfo(name = "downloaded_chapters") val downloadedChapters: Int = 0,
    @ColumnInfo(name = "epub_path") val epubPath: String? = null,
    val shelved: Boolean = false,
    @ColumnInfo(name = "favorite", defaultValue = "0") val favorite: Boolean = false,
    @ColumnInfo(name = "last_opened_at") val lastOpenedAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

@Entity(
    tableName = "web_chapters",
    primaryKeys = ["book_key", "chapter_index"],
    indices = [Index(value = ["book_key"])],
)
data class WebChapterEntity(
    @ColumnInfo(name = "book_key") val bookKey: String,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "chapter_path") val chapterPath: String,
    val title: String,
    @ColumnInfo(name = "content_text") val contentText: String? = null,
    @ColumnInfo(name = "downloaded_at") val downloadedAt: Long? = null,
)

@Entity(tableName = "web_translations")
data class WebTranslationEntity(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    @ColumnInfo(name = "translated_text") val translatedText: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

data class WebChapterStatusRow(
    @ColumnInfo(name = "book_key") val bookKey: String,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "chapter_path") val chapterPath: String,
    val title: String,
    @ColumnInfo(name = "is_downloaded") val isDownloaded: Boolean,
)

@Dao
interface WebNovelDao {
    @Query("SELECT * FROM web_books ORDER BY updated_at DESC")
    fun observeBooks(): Flow<List<WebBookEntity>>

    @Query("SELECT * FROM web_books WHERE favorite = 1 ORDER BY updated_at DESC")
    fun observeFavoriteBooks(): Flow<List<WebBookEntity>>

    @Query("SELECT * FROM web_books")
    suspend fun getAllBooks(): List<WebBookEntity>

    @Query("SELECT * FROM web_books WHERE book_key = :bookKey LIMIT 1")
    fun observeBook(bookKey: String): Flow<WebBookEntity?>

    @Query("SELECT * FROM web_books WHERE book_key = :bookKey LIMIT 1")
    suspend fun getBook(bookKey: String): WebBookEntity?

    @Query("SELECT * FROM web_books WHERE epub_path = :epubPath LIMIT 1")
    suspend fun getBookByEpubPath(epubPath: String): WebBookEntity?

    @Upsert
    suspend fun upsertBook(book: WebBookEntity)

    @Query("UPDATE web_books SET last_opened_at = :at, updated_at = :at WHERE book_key = :bookKey")
    suspend fun markOpened(bookKey: String, at: Long)

    @Query("UPDATE web_books SET shelved = :shelved, updated_at = :at WHERE book_key = :bookKey")
    suspend fun setShelved(bookKey: String, shelved: Boolean, at: Long)

    @Query("UPDATE web_books SET favorite = :favorite, updated_at = :at WHERE book_key = :bookKey")
    suspend fun setFavorite(bookKey: String, favorite: Boolean, at: Long)

    @Query("UPDATE web_books SET epub_path = :epubPath, updated_at = :at WHERE book_key = :bookKey")
    suspend fun setEpubPath(bookKey: String, epubPath: String?, at: Long)

    @Query("UPDATE web_books SET local_cover_path = :path WHERE book_key = :bookKey")
    suspend fun setLocalCoverPath(bookKey: String, path: String?)

    @Query(
        "SELECT book_key, chapter_index, chapter_path, title, (content_text IS NOT NULL) AS is_downloaded " +
            "FROM web_chapters WHERE book_key = :bookKey ORDER BY chapter_index ASC",
    )
    fun observeChapterStatuses(bookKey: String): Flow<List<WebChapterStatusRow>>

    @Query("SELECT * FROM web_chapters WHERE book_key = :bookKey ORDER BY chapter_index ASC")
    suspend fun getChapters(bookKey: String): List<WebChapterEntity>

    @Query("SELECT * FROM web_chapters WHERE book_key = :bookKey AND chapter_index = :index LIMIT 1")
    suspend fun getChapter(bookKey: String, index: Int): WebChapterEntity?

    @Query(
        "SELECT content_text IS NOT NULL FROM web_chapters " +
            "WHERE book_key = :bookKey AND chapter_index = :index LIMIT 1",
    )
    suspend fun hasChapterContent(bookKey: String, index: Int): Boolean?

    @Upsert
    suspend fun upsertChapters(chapters: List<WebChapterEntity>)

    @Query(
        "UPDATE web_chapters SET content_text = :content, downloaded_at = :at " +
            "WHERE book_key = :bookKey AND chapter_index = :index",
    )
    suspend fun setChapterContent(bookKey: String, index: Int, content: String, at: Long)

    @Query("SELECT COUNT(*) FROM web_chapters WHERE book_key = :bookKey AND content_text IS NOT NULL")
    suspend fun countDownloaded(bookKey: String): Int

    @Query("UPDATE web_books SET downloaded_chapters = :count, updated_at = :at WHERE book_key = :bookKey")
    suspend fun updateDownloadedCount(bookKey: String, count: Int, at: Long)

    @Transaction
    suspend fun saveBookAndMergeChapters(
        bookKey: String,
        sourceId: String,
        bookPath: String,
        detail: WebNovelDetail,
        now: Long,
        fallbackTitle: String,
    ): Pair<WebBookEntity, Boolean> {
        val existing = getBook(bookKey)
        val existingChapters = getChapters(bookKey)
        val mergedChapters = mergeChaptersList(bookKey, existingChapters, detail.chapters)
        val downloadedCount = mergedChapters.count { it.contentText != null }
        val book = WebBookEntity(
            bookKey = bookKey,
            sourceId = sourceId,
            bookPath = bookPath,
            fileSlug = existing?.fileSlug ?: fileSlugOf(bookKey),
            title = detail.title.trim().ifBlank { existing?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle },
            author = detail.author.ifBlank { existing?.author.orEmpty() },
            coverPath = detail.coverPath ?: existing?.coverPath,
            localCoverPath = existing?.localCoverPath,
            status = detail.status ?: existing?.status,
            description = detail.description.ifBlank { existing?.description.orEmpty() },
            totalChapters = mergedChapters.size,
            downloadedChapters = downloadedCount,
            epubPath = existing?.epubPath,
            shelved = existing?.shelved ?: false,
            favorite = existing?.favorite ?: false,
            lastOpenedAt = existing?.lastOpenedAt ?: 0L,
            updatedAt = now,
        )
        upsertBook(book)
        if (mergedChapters.isNotEmpty()) {
            upsertChapters(mergedChapters)
        }
        val needsEpubRebuild = existing?.epubPath != null && mergedChapters.size > existing.totalChapters
        return book to needsEpubRebuild
    }

    @Transaction
    suspend fun saveChapterAndUpdateCount(bookKey: String, index: Int, content: String, at: Long): Int {
        setChapterContent(bookKey, index, content, at)
        val count = countDownloaded(bookKey)
        updateDownloadedCount(bookKey, count, at)
        return count
    }

    @Transaction
    suspend fun clearBookCache(bookKey: String, at: Long) {
        clearBookChapters(bookKey)
        updateDownloadedCount(bookKey, 0, at)
    }

    @Query("UPDATE web_chapters SET content_text = NULL, downloaded_at = NULL WHERE book_key = :bookKey")
    suspend fun clearBookChapters(bookKey: String)

    @Transaction
    suspend fun clearAllCaches(at: Long) {
        clearAllChapterContents()
        resetAllDownloadedCounts(at)
    }

    @Query("UPDATE web_chapters SET content_text = NULL, downloaded_at = NULL")
    suspend fun clearAllChapterContents()

    @Query("UPDATE web_books SET downloaded_chapters = 0, updated_at = :at")
    suspend fun resetAllDownloadedCounts(at: Long)

    @Transaction
    suspend fun deleteBookAndChapters(bookKey: String) {
        deleteChaptersOf(bookKey)
        deleteBook(bookKey)
    }

    @Query("DELETE FROM web_chapters WHERE book_key = :bookKey")
    suspend fun deleteChaptersOf(bookKey: String)

    @Query("DELETE FROM web_books WHERE book_key = :bookKey")
    suspend fun deleteBook(bookKey: String)

    @Query("SELECT translated_text FROM web_translations WHERE cache_key = :cacheKey LIMIT 1")
    suspend fun getTranslation(cacheKey: String): String?

    @Upsert
    suspend fun upsertTranslation(entry: WebTranslationEntity)

    @Query("DELETE FROM web_translations")
    suspend fun clearTranslations()

    @Query(
        "DELETE FROM web_translations WHERE cache_key NOT IN (" +
            "SELECT cache_key FROM web_translations ORDER BY updated_at DESC LIMIT :maxRows" +
            ")",
    )
    suspend fun pruneTranslations(maxRows: Int)
}

internal fun mergeChaptersList(
    bookKey: String,
    existingChapters: List<WebChapterEntity>,
    remoteChapters: List<WebNovelChapterRef>,
): List<WebChapterEntity> {
    if (existingChapters.isEmpty()) {
        return remoteChapters.mapIndexed { idx, ref ->
            WebChapterEntity(
                bookKey = bookKey,
                chapterIndex = idx,
                chapterPath = ref.chapterPath,
                title = ref.title,
            )
        }
    }
    val sortedOld = existingChapters.sortedBy { it.chapterIndex }
    val result = ArrayList<WebChapterEntity>(maxOf(sortedOld.size, remoteChapters.size))
    val pathToIndex = HashMap<String, Int>(maxOf(sortedOld.size, remoteChapters.size) * 2)
    for (old in sortedOld) {
        pathToIndex[old.chapterPath] = result.size
        result += old
    }
    for (ref in remoteChapters) {
        val idx = pathToIndex[ref.chapterPath]
        if (idx == null) {
            val nextIndex = result.size
            pathToIndex[ref.chapterPath] = nextIndex
            result += WebChapterEntity(
                bookKey = bookKey,
                chapterIndex = nextIndex,
                chapterPath = ref.chapterPath,
                title = ref.title,
            )
        } else if (ref.title.isNotBlank() && result[idx].title != ref.title) {
            result[idx] = result[idx].copy(title = ref.title)
        }
    }
    return result
}

@Database(
    entities = [WebBookEntity::class, WebChapterEntity::class, WebTranslationEntity::class],
    version = 3,
    exportSchema = true,
)
abstract class WebNovelDatabase : RoomDatabase() {
    abstract fun dao(): WebNovelDao

    companion object {
        const val NAME = "mywebnovel.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `web_translations` (" +
                        "`cache_key` TEXT NOT NULL, " +
                        "`translated_text` TEXT NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`cache_key`))",
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `web_books` ADD COLUMN `favorite` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }
    }
}
