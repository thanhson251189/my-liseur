package com.chmouel.liseur.mychaptertitles

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import com.chmouel.liseur.myimport.ImportDocumentParser
import com.chmouel.liseur.mytextfix.TextFix
import com.chmouel.liseur.mywebnovel.DisplayTranslateSnapshot
import com.chmouel.liseur.mywebnovel.LocalDisplayTranslateSnapshot
import com.chmouel.liseur.mywebnovel.SourceLanguage
import com.chmouel.liseur.mywebnovel.WebNovel
import com.chmouel.liseur.mywebnovel.rememberDisplayTranslateSnapshot
import com.chmouel.liseur.translate.TranslationLanguages
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.readium.r2.shared.publication.Link

internal class ChapterTitlePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val state = sharedEnabled(prefs)

    val enabled: StateFlow<Boolean> get() = state.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        state.value = value
    }

    private companion object {
        const val PREFS_NAME = "mychaptertitles"
        const val KEY_ENABLED = "translate_chapter_titles"

        @Volatile
        private var shared: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedEnabled(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            shared ?: MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false)).also { shared = it }
    }
}

internal class ChapterTitleTranslation internal constructor(
    internal val context: Context,
    internal val webNovel: WebNovel,
    internal val snapshot: DisplayTranslateSnapshot,
    private val preferences: ChapterTitlePreferences,
    val enabled: Boolean,
    val targetTag: String,
    val bookLanguage: SourceLanguage?,
    internal val textFixRevision: Int,
    internal val correct: (String) -> String,
) {
    fun setEnabled(value: Boolean) = preferences.setEnabled(value)

    fun sourceLanguage(title: String): SourceLanguage? = chapterTitleSourceLanguage(title, bookLanguage)

    fun needsTranslation(title: String): Boolean = chapterTitleNeedsTranslation(title, targetTag, bookLanguage)

    fun hasTranslatableTitles(links: List<Link>): Boolean = links.any { link ->
        needsTranslation(link.title.orEmpty()) || hasTranslatableTitles(link.children)
    }
}

@Composable
internal fun rememberChapterTitleTranslation(bookLanguage: String? = null): ChapterTitleTranslation {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val webNovel = remember(appContext) { WebNovel.get(appContext) }
    val snapshot = LocalDisplayTranslateSnapshot.current ?: rememberDisplayTranslateSnapshot(webNovel)
    val preferences = remember(appContext) { ChapterTitlePreferences(appContext) }
    val textFixStore = remember(appContext) { TextFix.get(appContext) }
    val enabled by preferences.enabled.collectAsState()
    val textFixRevision by textFixStore.revision.collectAsState()
    val locale = LocalLocale.current.platformLocale
    val targetTag = remember(snapshot, locale) { chapterTitleTargetTag(snapshot, locale) }
    val bookSource = remember(bookLanguage) { chapterSourceLanguageTag(bookLanguage) }
    return remember(
        appContext,
        webNovel,
        snapshot,
        preferences,
        enabled,
        targetTag,
        bookSource,
        textFixStore,
        textFixRevision,
    ) {
        ChapterTitleTranslation(
            context = appContext,
            webNovel = webNovel,
            snapshot = snapshot,
            preferences = preferences,
            enabled = enabled,
            targetTag = targetTag,
            bookLanguage = bookSource,
            textFixRevision = textFixRevision,
            correct = { textFixStore.correctTranslation(it, null) },
        )
    }
}

internal fun chapterTitleTargetTag(snapshot: DisplayTranslateSnapshot, locale: Locale): String {
    val stored = snapshot.targetPref.trim()
    if (stored.isNotEmpty()) return TranslationLanguages.of(stored) ?: stored
    return TranslationLanguages.target(snapshot.appTarget, locale)
}

internal fun chapterSourceLanguageTag(tag: String?): SourceLanguage? =
    when (tag?.substringBefore('-')?.lowercase()) {
        "zh" -> SourceLanguage.ZH
        "ja" -> SourceLanguage.JA
        "en" -> SourceLanguage.EN
        "vi" -> SourceLanguage.VI
        null, "" -> null
        else -> SourceLanguage.OTHER
    }

internal fun chapterTitleSourceLanguage(
    title: String,
    bookLanguage: SourceLanguage? = null,
): SourceLanguage? {
    val detected = when (ImportDocumentParser.detectLanguage(title)) {
        "zh" -> SourceLanguage.ZH
        "ja" -> SourceLanguage.JA
        "vi" -> SourceLanguage.VI
        "en" -> SourceLanguage.EN
        "und" -> null
        else -> SourceLanguage.OTHER
    }
    if (detected == null) return null
    if (detected == SourceLanguage.ZH || detected == SourceLanguage.JA || detected == SourceLanguage.VI) {
        return detected
    }
    return bookLanguage ?: detected
}

internal fun chapterTitleNeedsTranslation(
    title: String,
    targetTag: String,
    bookLanguage: SourceLanguage? = null,
): Boolean {
    val source = chapterTitleSourceLanguage(title, bookLanguage) ?: return false
    return !TranslationLanguages.same(source.bcp47, targetTag)
}

@Composable
internal fun rememberTranslatedChapterTitle(
    translation: ChapterTitleTranslation,
    title: String,
): String? {
    if (!translation.enabled || title.isBlank()) return null
    val sourceLang = remember(title, translation.bookLanguage) {
        translation.sourceLanguage(title)
    } ?: return null
    if (TranslationLanguages.same(sourceLang.bcp47, translation.targetTag)) return null
    val sessionKey = remember(title, sourceLang, translation.snapshot) {
        translation.snapshot.sessionKey(title, sourceLang, multiline = false)
    }
    var translated by remember(sessionKey) {
        mutableStateOf(translation.webNovel.displayTranslator.peekSession(sessionKey))
    }
    LaunchedEffect(sessionKey, translation.snapshot.appSettingsLoaded) {
        if (!translation.snapshot.appSettingsLoaded) return@LaunchedEffect
        translated = translation.webNovel.displayTranslator.translate(
            context = translation.context,
            text = title,
            sourceLang = sourceLang,
            multiline = false,
            sessionKey = sessionKey,
        )
    }
    return remember(translated, translation.textFixRevision) {
        translated?.let(translation.correct)
    }
}
