package com.chmouel.liseur.mypretranslate

import com.chmouel.liseur.translate.PageTranslationCache
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Stamp-aware in-memory fallback around [delegate] for open-book translation caches.
 *
 * `SavedTranslations.BookCache` drops writes for unimported EPUBs (`content://` or `file://`
 * outside the library database). Wrapping `pageTranslations` with this cache ensures stopping
 * and restarting translation with the same model within an open book reuses already-translated
 * sentences instead of re-decoding from scratch, while clearing immediately whenever [delegate]
 * advances its stamp (for example after `SavedTranslations.clear()`, `clearBook()`, or a model switch).
 */
internal class SessionFallbackPageTranslationCache(
    private val delegate: PageTranslationCache,
    private val capacity: Int = DEFAULT_CAPACITY,
) : PageTranslationCache {
    private val lock = Mutex()
    private var lastStamp: Long? = null
    private val entries = object : LinkedHashMap<String, String>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > capacity
    }

    override suspend fun <T> request(identity: String, work: suspend () -> T): T =
        delegate.request(identity, work)

    override suspend fun get(key: String): PageTranslationCache.Lookup {
        val lookup = delegate.get(key)
        val fallback = lock.withLock {
            if (lookup.stamp != MISSED_STAMP) {
                val current = lastStamp
                if (current == null || lookup.stamp > current) {
                    if (current != null) entries.clear()
                    lastStamp = lookup.stamp
                }
            }
            if (lookup.translation != null || lookup.refused) {
                null
            } else if (lookup.stamp == MISSED_STAMP || lastStamp == null || lookup.stamp >= lastStamp!!) {
                entries[key]
            } else {
                null
            }
        }
        return if (fallback != null) lookup.copy(translation = fallback) else lookup
    }

    override suspend fun put(key: String, value: String, stamp: Long) {
        delegate.put(key, value, stamp)
        if (stamp == MISSED_STAMP) return
        lock.withLock {
            val current = lastStamp
            if (current == null || stamp > current) {
                if (current != null) entries.clear()
                lastStamp = stamp
                entries[key] = value
            } else if (stamp == current) {
                entries[key] = value
            }
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 2_000
        private const val INITIAL_CAPACITY = 64
        private const val LOAD_FACTOR = 0.75f
        private const val MISSED_STAMP = -1L
    }
}
