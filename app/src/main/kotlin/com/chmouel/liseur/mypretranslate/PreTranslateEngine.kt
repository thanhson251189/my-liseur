package com.chmouel.liseur.mypretranslate

import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.PageSentences
import com.chmouel.liseur.translate.PageTranslationCache
import com.chmouel.liseur.translate.SentenceRequests
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.checkTranslationLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Translates all sentences in [sentences] that belong to [targetHref], storing raw
 * translations in [cache] so visible pages and read aloud reuse them immediately.
 *
 * Yields whenever [visiblePageBusy] is true so the page currently on screen
 * keeps priority over background chapters.
 */
internal suspend fun preTranslateChapter(
    sentences: PageSentences,
    targetHref: String,
    translator: SentenceTranslator,
    requests: SentenceRequests,
    cache: PageTranslationCache,
    visiblePageBusy: StateFlow<Boolean>,
    expectedIdentity: String? = null,
    onSentenceDone: (translated: Boolean, cached: Boolean, failed: Boolean) -> Unit = { _, _, _ -> },
): ChapterTranslateStats {
    var translated = 0
    var cached = 0
    var failed = 0
    var previous: PageSentence? = null
    // Pin the identity this chapter started with so a mid-run rebound cannot silently
    // switch providers (e.g., from on-device to cloud while onDeviceOnly is enabled).
    val chapterIdentity = expectedIdentity ?: translator.answering()

    while (true) {
        currentCoroutineContext().ensureActive()
        val sentence = sentences.next() ?: break
        if (sentence.href != targetHref) break
        val prevText = previous?.takeIf { it.href == sentence.href }?.text
        previous = sentence

        var resolved = false
        while (!resolved) {
            currentCoroutineContext().ensureActive()
            val identity = translator.answering()
            if (identity != chapterIdentity) {
                return ChapterTranslateStats(
                    translated = translated,
                    cached = cached,
                    failed = failed,
                    aborted = true,
                )
            }
            val request = requests.prepare(sentence, prevText, identity)
            val lookup = cache.get(request.key)
            when {
                lookup.translation != null -> {
                    cached++
                    onSentenceDone(false, true, false)
                    resolved = true
                }
                lookup.refused -> {
                    failed++
                    onSentenceDone(false, false, true)
                    resolved = true
                }
                else -> {
                    if (visiblePageBusy.value) {
                        visiblePageBusy.first { !it }
                    }
                    currentCoroutineContext().ensureActive()
                    if (translator.answering() != chapterIdentity) {
                        return ChapterTranslateStats(
                            translated = translated,
                            cached = cached,
                            failed = failed,
                            aborted = true,
                        )
                    }
                    val answer = try {
                        cache.request(identity) {
                            if (translator.answering() != chapterIdentity) {
                                null
                            } else {
                                translator.translate(
                                    sentence.text,
                                    request.context,
                                    identity,
                                    request.facts,
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: TranslationError) {
                        if (classifyPreTranslateError(e) == null) {
                            failed++
                            onSentenceDone(false, false, true)
                            resolved = true
                            null
                        } else {
                            throw e
                        }
                    }
                    if (resolved) break
                    if (answer == null) {
                        // ServiceTranslate.openPage() returns null when it rebound to a new
                        // provider/model mid-call: abort so the controller re-checks onDeviceOnly.
                        return ChapterTranslateStats(
                            translated = translated,
                            cached = cached,
                            failed = failed,
                            aborted = true,
                        )
                    }
                    try {
                        checkTranslationLength(sentence.text, answer.text)
                    } catch (_: TranslationError) {
                        failed++
                        onSentenceDone(false, false, true)
                        resolved = true
                        break
                    }
                    if (answer.by == chapterIdentity && translator.answering() == chapterIdentity) {
                        cache.put(request.key, answer.text, lookup.stamp)
                        translated++
                        onSentenceDone(true, false, false)
                        resolved = true
                    } else {
                        // Settings or model changed mid-sentence: abort so controller restarts with the new config.
                        return ChapterTranslateStats(
                            translated = translated,
                            cached = cached,
                            failed = failed,
                            aborted = true,
                        )
                    }
                }
            }
        }
    }

    return ChapterTranslateStats(translated = translated, cached = cached, failed = failed)
}
