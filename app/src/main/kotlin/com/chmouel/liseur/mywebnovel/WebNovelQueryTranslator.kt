package com.chmouel.liseur.mywebnovel

import android.content.Context
import com.chmouel.liseur.container
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

internal sealed interface QueryTranslateResult {
    data class Success(val translated: String, val serviceLabelRes: Int) : QueryTranslateResult
    data object NeedsLanguagePack : QueryTranslateResult
    data object Unavailable : QueryTranslateResult
    data class Failed(val message: String?) : QueryTranslateResult
}

/**
 * Pure check deciding whether [query] should be translated before searching
 * a source whose language is [target].
 */
internal fun needsQueryTranslation(query: String, target: SourceLanguage): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return false
    return when (target) {
        SourceLanguage.VI, SourceLanguage.OTHER -> false
        SourceLanguage.ZH -> !containsHanCharacters(trimmed)
        SourceLanguage.JA -> !containsJapaneseCharacters(trimmed) && !containsHanCharacters(trimmed)
        SourceLanguage.EN -> !isPureAsciiLatin(trimmed)
    }
}

private fun containsHanCharacters(text: String): Boolean =
    text.any { ch ->
        val code = ch.code
        code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
    }

private fun containsJapaneseCharacters(text: String): Boolean =
    text.any { ch ->
        val code = ch.code
        code in 0x3040..0x309F || code in 0x30A0..0x30FF
    }

private fun isPureAsciiLatin(text: String): Boolean =
    text.all { ch -> ch.code in 0x20..0x7E }

internal fun inferQuerySourceTag(query: String, locale: Locale = Locale.getDefault()): String {
    if (query.any { it in VIETNAMESE_SPECIFIC_CHARS || it.code in 0x1EA0..0x1EF9 }) {
        return "vi"
    }
    return locale.language.takeIf { it.isNotBlank() && it != "und" } ?: "en"
}

private val VIETNAMESE_SPECIFIC_CHARS = setOf(
    'ă', 'Ă', 'â', 'Â', 'đ', 'Đ', 'ê', 'Ê', 'ô', 'Ô', 'ơ', 'Ơ', 'ư', 'Ư',
)

/**
 * Translates a search keyword into [target] using the app's configured
 * multi-directional translation service (skipping MoxhiMT since it only
 * translates Chinese -> Vietnamese).
 */
internal object WebNovelQueryTranslator {
    private const val TIMEOUT_MS = 8_000L

    suspend fun translate(
        context: Context,
        query: String,
        target: SourceLanguage,
    ): QueryTranslateResult {
        val feature = context.container.translate as? ServiceTranslate
            ?: return QueryTranslateResult.Unavailable
        val settings = context.container.appSettings.settings.first()
        val services = feature.services.filter { it.id != MoxhiTranslationService.ID }
        if (services.isEmpty()) return QueryTranslateResult.Unavailable

        val trimmedQuery = query.trim()
        val inferredSource = inferQuerySourceTag(trimmedQuery)

        // Prefer the user's selected provider when it supports this pair; otherwise fall back.
        val chosenId = settings.translationProvider
        val ordered = if (chosenId != null && chosenId != MoxhiTranslationService.ID) {
            services.sortedBy { if (it.id == chosenId) 0 else 1 }
        } else {
            services
        }

        var sawNeedsDownload = false
        for (service in ordered) {
            val ready = runCatching { service.configured.first() }.getOrDefault(false)
            if (!ready) continue
            val pairState = pairStateFor(service, inferredSource, target.bcp47)
            when (pairState) {
                PairState.Ready -> {
                    return try {
                        val raw = withTimeout(TIMEOUT_MS) {
                            feature.translate(
                                service = service,
                                passage = trimmedQuery,
                                source = if (service.detectsLanguage) null else inferredSource,
                                target = target.bcp47,
                            )
                        }
                        val cleaned = raw.trim().trim('"', '“', '”', '《', '》', '「', '」')
                        if (cleaned.isEmpty()) {
                            QueryTranslateResult.Failed(null)
                        } else {
                            QueryTranslateResult.Success(cleaned, service.label)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        QueryTranslateResult.Failed(e.message)
                    }
                }
                PairState.NeedsDownload -> sawNeedsDownload = true
                PairState.Unsupported -> continue
            }
        }

        return if (sawNeedsDownload) {
            QueryTranslateResult.NeedsLanguagePack
        } else {
            QueryTranslateResult.Unavailable
        }
    }

    private suspend fun pairStateFor(
        service: TranslationService,
        sourceTag: String,
        targetTag: String,
    ): PairState {
        val map = runCatching { service.targets(sourceTag) }.getOrNull() ?: return PairState.Ready
        map.entries.firstOrNull { (k, _) -> TranslationLanguages.same(k, targetTag) }?.let {
            return it.value
        }
        return PairState.Unsupported
    }
}
