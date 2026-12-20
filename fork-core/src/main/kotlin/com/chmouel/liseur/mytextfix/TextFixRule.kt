package com.chmouel.liseur.mytextfix

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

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
    @ColumnInfo(name = "is_regex", defaultValue = "0") val regex: Boolean = false,
    @ColumnInfo(name = "book_url") val bookUrl: String? = null,
    @ColumnInfo(name = "book_title") val bookTitle: String? = null,
    val enabled: Boolean = true,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
