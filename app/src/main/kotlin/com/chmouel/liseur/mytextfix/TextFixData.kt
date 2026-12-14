package com.chmouel.liseur.mytextfix

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One word rule of this fork: [find] is what the reader saw, [replace]
 * is what they want shown instead; an empty [replace] removes it.
 * A rule with no [bookUrl] stands for every book, one with it only for
 * that book. [bookTitle] is kept for the manager to name the book.
 *
 * Kept in its own database file so an upstream schema bump never has to
 * know it exists, and removing the fork is removing the file.
 */
@Entity(tableName = "text_fix_rules", indices = [Index("book_url")])
data class TextFixRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val find: String,
    val replace: String,
    @ColumnInfo(name = "book_url") val bookUrl: String? = null,
    @ColumnInfo(name = "book_title") val bookTitle: String? = null,
    val enabled: Boolean = true,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface TextFixRuleDao {
    @Query("SELECT * FROM text_fix_rules ORDER BY updated_at DESC, id DESC")
    fun observe(): Flow<List<TextFixRule>>

    @Query("SELECT * FROM text_fix_rules ORDER BY updated_at DESC, id DESC")
    suspend fun all(): List<TextFixRule>

    @Upsert
    suspend fun upsert(rule: TextFixRule): Long

    @Query("UPDATE text_fix_rules SET enabled = :enabled, updated_at = :at WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, at: Long)

    @Query("DELETE FROM text_fix_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM text_fix_rules WHERE book_url = :bookUrl")
    suspend fun deleteBook(bookUrl: String)
}

@Database(entities = [TextFixRule::class], version = 1, exportSchema = true)
abstract class TextFixDatabase : RoomDatabase() {
    abstract fun rules(): TextFixRuleDao

    companion object {
        const val NAME = "mytextfix.db"
    }
}
