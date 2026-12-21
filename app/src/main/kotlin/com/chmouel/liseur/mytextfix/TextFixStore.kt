package com.chmouel.liseur.mytextfix

import android.content.Context
import android.os.Looper
import androidx.room.Room
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The reader's word rules, one per process. [TextFix.get] hands out the
 * shared store; nothing else builds the database.
 *
 * The rules are seeded synchronously once when the caller may block
 * (book opening runs off the main thread): rules arriving a moment after
 * a book opened would silently not be in it, and the reader who just
 * wrote one expects to see the page change on reopening.
 */
class TextFixStore internal constructor(context: Context) {
    private val appContext = context.applicationContext
    internal val prefs = TextFixPreferences(appContext)
    private val db by lazy {
        Room.databaseBuilder(appContext, TextFixDatabase::class.java, TextFixDatabase.NAME)
            .addMigrations(TextFixDatabase.MIGRATION_1_2)
            .build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mutableRules = MutableStateFlow<List<TextFixRule>>(emptyList())

    /** Every rule, global and per-book, newest change first. */
    val rules: StateFlow<List<TextFixRule>> = mutableRules.asStateFlow()

    private val mutableRevision = MutableStateFlow(0)

    /** Counts rule and translation-switch changes the reader should react to, such as re-running a page translation. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    private val cachedEngines = ConcurrentHashMap<String, TextFixEngine>()
    private val writeMutex = Mutex()

    @Volatile
    private var loaded = false

    @Volatile
    private var seededFromDb = false

    /** Reads the kept rules, then follows the table; safe to call repeatedly. */
    internal fun start() {
        if (loaded) return
        loaded = true
        scope.launch {
            db.rules().observe().collect {
                seededFromDb = true
                // The first emission repeats the seed; only real changes should stir the reader.
                if (it != mutableRules.value) {
                    // Publish the new rules before dropping engines: the other order lets a
                    // caller pin an engine built from the old rules after the cache was cleared.
                    mutableRules.value = it
                    cachedEngines.clear()
                    mutableRevision.update { rev -> rev + 1 }
                }
            }
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runBlocking(Dispatchers.IO) {
                mutableRules.value = db.rules().all()
                cachedEngines.clear()
                seededFromDb = true
            }
        }
    }

    /**
     * Blocks until the rules are in memory. Holders that must not miss a
     * rule — the opening container, which snapshots them once per book —
     * call this off the main thread; on the main thread the collector
     * fills in a moment later, which a screen can wait for.
     */
    internal fun awaitLoaded() {
        if (seededFromDb || Looper.myLooper() == Looper.getMainLooper()) return
        runBlocking(Dispatchers.IO) {
            if (!seededFromDb) {
                mutableRules.value = db.rules().all()
                cachedEngines.clear()
                seededFromDb = true
            }
        }
    }

    /** The engine for one book: global rules and its own, cached per book until rules change. */
    internal fun engineFor(bookUrl: String?): TextFixEngine =
        cachedEngines.getOrPut(bookUrl.orEmpty()) { TextFixEngine.of(mutableRules.value, bookUrl) }

    /** Word rules applied to a translation about to be shown or spoken. */
    fun correctTranslation(text: String, bookUrl: String?): String {
        if (text.isEmpty() || !prefs.fixTranslation.value || mutableRules.value.isEmpty()) return text
        return engineFor(bookUrl).apply(text)
    }

    /** Remembers [find] becoming [replace] for every book or just [bookUrl]; an empty [replace] removes it. */
    fun add(find: String, replace: String, bookUrl: String?, bookTitle: String?, regex: Boolean = false) {
        val cleanFind = if (regex) find.trim() else normalizeRuleInput(find)
        val cleanReplace = normalizeReplaceInput(replace)
        if (cleanFind.isEmpty()) return
        val now = System.currentTimeMillis()
        scope.launch {
            writeMutex.withLock {
                val existing = db.rules().all().firstOrNull { sameKey(it, cleanFind, regex, bookUrl) }
                val rule = existing?.copy(
                    find = cleanFind,
                    replace = cleanReplace,
                    regex = regex,
                    bookTitle = bookTitle ?: existing.bookTitle,
                    enabled = true,
                    updatedAt = now,
                ) ?: TextFixRule(
                    find = cleanFind,
                    replace = cleanReplace,
                    regex = regex,
                    bookUrl = bookUrl,
                    bookTitle = bookTitle,
                    updatedAt = now,
                )
                db.rules().upsert(rule)
            }
        }
    }

    /** Restores a previously deleted rule (used for Undo in the manager screen). */
    internal fun restore(rule: TextFixRule) {
        scope.launch {
            writeMutex.withLock {
                val cleaned = rule.copy(
                    id = 0,
                    find = if (rule.regex) rule.find.trim() else normalizeRuleInput(rule.find),
                    replace = normalizeReplaceInput(rule.replace),
                    updatedAt = System.currentTimeMillis(),
                )
                if (cleaned.find.isEmpty()) return@withLock
                // One rule per (scope, kind, find): a rule added while this one was deleted gives way.
                db.rules().all()
                    .filter { sameKey(it, cleaned.find, cleaned.regex, cleaned.bookUrl) }
                    .forEach { db.rules().delete(it.id) }
                db.rules().upsert(cleaned)
            }
        }
    }

    fun update(rule: TextFixRule) {
        val changed = rule.copy(
            find = if (rule.regex) rule.find.trim() else normalizeRuleInput(rule.find),
            replace = normalizeReplaceInput(rule.replace),
            updatedAt = System.currentTimeMillis(),
        )
        if (changed.find.isEmpty()) return
        scope.launch {
            writeMutex.withLock {
                // Editing a rule into another rule's key replaces that other rule instead of duplicating it.
                db.rules().all()
                    .filter { it.id != changed.id && sameKey(it, changed.find, changed.regex, changed.bookUrl) }
                    .forEach { db.rules().delete(it.id) }
                db.rules().upsert(changed)
            }
        }
    }

    private fun sameKey(rule: TextFixRule, find: String, regex: Boolean, bookUrl: String?): Boolean {
        if (rule.bookUrl != bookUrl || rule.regex != regex) return false
        return if (regex) rule.find.trim() == find else normalizeRuleInput(rule.find).equals(find, ignoreCase = true)
    }

    /** Merges rules read from a file into the kept ones; returns what changed. */
    internal suspend fun importRules(incoming: List<TextFixRule>): TextFixTransfer.MergeResult = writeMutex.withLock {
        val merged = TextFixTransfer.merge(db.rules().all(), incoming, System.currentTimeMillis())
        if (merged.toWrite.isNotEmpty()) db.rules().upsertAll(merged.toWrite)
        merged
    }

    fun delete(id: Long) {
        scope.launch { writeMutex.withLock { db.rules().delete(id) } }
    }

    fun deleteBook(bookUrl: String) {
        scope.launch { writeMutex.withLock { db.rules().deleteBook(bookUrl) } }
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        scope.launch {
            writeMutex.withLock {
                db.rules().setEnabled(id, enabled, System.currentTimeMillis())
            }
        }
    }

    fun setFixReading(value: Boolean) {
        prefs.setFixReading(value)
    }

    fun setFixTranslation(value: Boolean) {
        prefs.setFixTranslation(value)
        mutableRevision.update { rev -> rev + 1 }
    }

    fun setCleanJunk(value: Boolean) {
        prefs.setCleanJunk(value)
    }

    fun setSkipCopies(value: Boolean) {
        prefs.setSkipCopies(value)
    }
}

/** The process-wide [TextFixStore]. */
object TextFix {
    @Volatile
    private var store: TextFixStore? = null

    /** The shared store, reading the kept rules the first time it is asked for. */
    fun get(context: Context): TextFixStore {
        store?.let { return it }
        synchronized(this) {
            store?.let { return it }
            return TextFixStore(context.applicationContext).also {
                it.start()
                store = it
            }
        }
    }
}
