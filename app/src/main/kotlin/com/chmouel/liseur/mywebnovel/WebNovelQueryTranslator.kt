package com.chmouel.liseur.mywebnovel

import android.content.Context
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.myqt.QtTranslationService
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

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
        SourceLanguage.VI -> containsHanCharacters(trimmed) || containsJapaneseCharacters(trimmed)
        SourceLanguage.OTHER -> false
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
    if (query.any { it in VIETNAMESE_ACCENTED_CHARS || it.code in 0x1EA0..0x1EF9 }) {
        return "vi"
    }
    // Kana wins over Han: Japanese text usually mixes kanji with kana.
    if (containsJapaneseCharacters(query)) return "ja"
    if (containsHanCharacters(query)) return "zh-Hans"
    return locale.language.takeIf { it.isNotBlank() && it != "und" } ?: "en"
}

private val VIETNAMESE_ACCENTED_CHARS = setOf(
    'à', 'á', 'ã', 'è', 'é', 'ì', 'í', 'ò', 'ó', 'õ', 'ù', 'ú', 'ý',
    'À', 'Á', 'Ã', 'È', 'É', 'Ì', 'Í', 'Ò', 'Ó', 'Õ', 'Ù', 'Ú', 'Ý',
    'ă', 'Ă', 'â', 'Â', 'đ', 'Đ', 'ê', 'Ê', 'ô', 'Ô', 'ơ', 'Ơ', 'ư', 'Ư',
)

internal fun googleTranslateTargetTag(target: SourceLanguage): String = when (target) {
    SourceLanguage.ZH -> "zh-CN"
    SourceLanguage.EN -> "en"
    SourceLanguage.VI -> "vi"
    SourceLanguage.JA -> "ja"
    SourceLanguage.OTHER -> "en"
}

internal fun parseGoogleTranslateResponse(json: String): String? {
    val root = runCatching { JSONArray(json) }.getOrNull() ?: return null
    val segments = root.optJSONArray(0) ?: return null
    val out = StringBuilder()
    for (i in 0 until segments.length()) {
        val seg = segments.optJSONArray(i) ?: continue
        if (seg.isNull(0)) continue
        val piece = seg.optString(0)
        if (piece.isNotEmpty()) out.append(piece)
    }
    return cleanTranslatedQuery(out.toString()).ifEmpty { null }
}

private fun cleanTranslatedQuery(raw: String): String =
    raw.trim().trim('"', '“', '”', '《', '》', '「', '」')

/**
 * Translates a search keyword into [target] using a dedicated query translator setting
 * (defaulting to Google Translate online with automatic source detection, falling back
 * cleanly to multi-directional app translators without coupling to the reading model).
 */
internal object WebNovelQueryTranslator {
    private const val TIMEOUT_MS = 8_000L
    private const val GOOGLE_TRANSLATE_BASE_URL = "https://translate.googleapis.com/translate_a/single"

    private val APP_FALLBACK_ORDER = listOf(
        "mlkit",
        ServerSettings.DEVICE_TRANSLATION_PROVIDER,
        "gemini",
        ServerSettings.SERVER_PROVIDER,
    )

    internal suspend fun translateViaGoogleWeb(
        http: WebNovelHttp,
        query: String,
        target: SourceLanguage,
        baseUrl: String = GOOGLE_TRANSLATE_BASE_URL,
    ): String? {
        val url = "$baseUrl?client=gtx&sl=auto&tl=${googleTranslateTargetTag(target)}&dt=t&q=${WebNovelHttp.encodeUtf8(query.trim())}"
        val body = http.getText(url)
        return parseGoogleTranslateResponse(body)
    }

    suspend fun translate(
        context: Context,
        webNovel: WebNovel,
        query: String,
        target: SourceLanguage,
    ): QueryTranslateResult {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return QueryTranslateResult.Failed(null)

        return when (val chosenProvider = webNovel.prefs.queryTranslateProvider.value) {
            WebNovelPreferences.QUERY_PROVIDER_GOOGLE_WEB -> {
                var googleErr: Exception? = null
                val webResult = try {
                    withTimeout(TIMEOUT_MS) {
                        translateViaGoogleWeb(webNovel.http, trimmedQuery, target)
                    }
                } catch (e: TimeoutCancellationException) {
                    // A timeout is a failure of this provider, not cancellation of the search.
                    googleErr = e
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    googleErr = e
                    null
                }
                if (!webResult.isNullOrBlank()) {
                    QueryTranslateResult.Success(webResult, R.string.webnovel_query_provider_google_web)
                } else {
                    val fallback = translateViaAppServices(context, trimmedQuery, target, explicitProviderId = null)
                    if (fallback is QueryTranslateResult.Success) {
                        fallback
                    } else if (googleErr != null) {
                        QueryTranslateResult.Failed(googleErr.message)
                    } else {
                        fallback
                    }
                }
            }
            WebNovelPreferences.QUERY_PROVIDER_AUTO ->
                translateViaAppServices(context, trimmedQuery, target, explicitProviderId = null)
            else ->
                translateViaAppServices(context, trimmedQuery, target, explicitProviderId = chosenProvider)
        }
    }

    private suspend fun translateViaAppServices(
        context: Context,
        trimmedQuery: String,
        target: SourceLanguage,
        explicitProviderId: String?,
    ): QueryTranslateResult {
        val feature = context.container.translate as? ServiceTranslate
            ?: return QueryTranslateResult.Unavailable
        val services = feature.services.filter {
            it.id != MoxhiTranslationService.ID && it.id != QtTranslationService.ID
        }
        if (services.isEmpty()) return QueryTranslateResult.Unavailable

        val ordered = if (explicitProviderId != null) {
            services.filter { it.id == explicitProviderId }
        } else {
            services.sortedBy { svc ->
                val rank = APP_FALLBACK_ORDER.indexOf(svc.id)
                if (rank >= 0) rank else APP_FALLBACK_ORDER.size
            }
        }
        if (ordered.isEmpty()) return QueryTranslateResult.Unavailable

        val inferredSource = inferQuerySourceTag(trimmedQuery)
        var sawNeedsDownload = false
        var lastFailure: String? = null
        for (service in ordered) {
            val ready = try {
                service.configured.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ready) continue
            val pairState = resolvePairState(service, inferredSource, target.bcp47)
            when (pairState) {
                PairState.Ready -> {
                    try {
                        val raw = withTimeout(TIMEOUT_MS) {
                            feature.translate(
                                service = service,
                                passage = trimmedQuery,
                                source = if (service.detectsLanguage) null else inferredSource,
                                target = target.bcp47,
                            )
                        }
                        val cleaned = cleanTranslatedQuery(raw)
                        if (cleaned.isNotEmpty()) {
                            return QueryTranslateResult.Success(cleaned, service.label)
                        }
                        lastFailure = null
                    } catch (e: TimeoutCancellationException) {
                        // Try the next fallback service instead of cancelling the whole search.
                        lastFailure = e.message
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastFailure = e.message
                    }
                }
                PairState.NeedsDownload -> sawNeedsDownload = true
                PairState.Unsupported -> continue
            }
        }

        return when {
            sawNeedsDownload -> QueryTranslateResult.NeedsLanguagePack
            lastFailure != null -> QueryTranslateResult.Failed(lastFailure)
            else -> QueryTranslateResult.Unavailable
        }
    }
}
