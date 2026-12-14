package com.chmouel.liseur.mytextfix

import android.content.Context
import android.os.Looper
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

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
        Room.databaseBuilder(appContext, TextFixDatabase::class.java, TextFixDatabase.NAME).build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mutableRules = MutableStateFlow<List<TextFixRule>>(emptyList())

    /** Every rule, global and per-book, newest change first. */
    val rules: StateFlow<List<TextFixRule>> = mutableRules.asStateFlow()

    private val mutableRevision = MutableStateFlow(0)

    /** Counts rule and switch changes the reader should react to, such as re-running a page translation. */
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    /** Reads the kept rules, then follows the table; safe to call repeatedly. */
    internal fun start() {
        if (loaded) return
        loaded = true
        scope.launch {
            db.rules().observe().collect {
                // The first emission repeats the seed; only real changes should stir the reader.
                if (it != mutableRules.value) {
                    mutableRules.value = it
                    mutableRevision.value++
                }
            }
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runBlocking(Dispatchers.IO) {
                mutableRules.value = db.rules().all()
            }
        }
    }

    @Volatile
    private var loaded = false

    /**
     * Blocks until the rules are in memory. Holders that must not miss a
     * rule — the opening container, which snapshots them once per book —
     * call this off the main thread; on the main thread the collector
     * fills in a moment later, which a screen can wait for.
     */
    internal fun awaitLoaded() {
        if (Looper.myLooper() == Looper.getMainLooper()) return
        runBlocking(Dispatchers.IO) {
            if (mutableRules.value.isEmpty()) mutableRules.value = db.rules().all()
        }
    }

    /** The engine for one book: global rules and its own, if [TextFixPreferences.fixReading] allows anything. */
    internal fun engineFor(bookUrl: String?): TextFixEngine = TextFixEngine.of(mutableRules.value, bookUrl)

    /** Word rules applied to a translation about to be shown or spoken. */
    fun correctTranslation(text: String, bookUrl: String?): String {
        if (text.isEmpty() || !prefs.fixTranslation.value || mutableRules.value.isEmpty()) return text
        return engineFor(bookUrl).apply(text)
    }

    /** Remembers [find] becoming [replace] for every book or just [bookUrl]; an empty [replace] removes it. */
    fun add(find: String, replace: String, bookUrl: String?, bookTitle: String?) {
        val rule = TextFixRule(
            find = normalizeRuleInput(find),
            replace = normalizeRuleInput(replace),
            bookUrl = bookUrl,
            bookTitle = bookTitle,
            updatedAt = System.currentTimeMillis(),
        )
        if (rule.find.isEmpty()) return
        scope.launch { db.rules().upsert(rule) }
    }

    fun update(rule: TextFixRule) {
        val changed = rule.copy(
            find = normalizeRuleInput(rule.find),
            replace = normalizeRuleInput(rule.replace),
            updatedAt = System.currentTimeMillis(),
        )
        if (changed.find.isEmpty()) return
        scope.launch { db.rules().upsert(changed) }
    }

    fun delete(id: Long) {
        scope.launch { db.rules().delete(id) }
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        scope.launch { db.rules().setEnabled(id, enabled, System.currentTimeMillis()) }
    }

    fun setFixReading(value: Boolean) {
        prefs.setFixReading(value)
        mutableRevision.value++
    }

    fun setFixTranslation(value: Boolean) {
        prefs.setFixTranslation(value)
        mutableRevision.value++
    }

    fun setCleanJunk(value: Boolean) {
        prefs.setCleanJunk(value)
        mutableRevision.value++
    }

    fun setSkipCopies(value: Boolean) {
        prefs.setSkipCopies(value)
        mutableRevision.value++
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
