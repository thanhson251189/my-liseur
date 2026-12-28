package com.chmouel.liseur.mymoxhimt

import androidx.annotation.VisibleForTesting
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.ServerTranslationState
import com.chmouel.liseur.data.settings.TranslationContextSize
import com.chmouel.liseur.translate.PageTranslationModes
import com.chmouel.liseur.translate.TranslationLanguages
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks whether any [com.chmouel.liseur.translate.TranslationSettingsScreen]
 * is open and when the user explicitly clears saved translations, so an active
 * translated page waits until settings close before tearing down and re-translating.
 */
internal object TranslationSettingsTracker {
    private val lock = Any()
    private var openCount = 0

    private val _isOpen = MutableStateFlow(false)
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    private val _cacheClearRevision = MutableStateFlow(0)
    val cacheClearRevision: StateFlow<Int> = _cacheClearRevision.asStateFlow()

    fun enterSettings() {
        synchronized(lock) {
            openCount += 1
            _isOpen.value = openCount > 0
        }
    }

    fun exitSettings() {
        synchronized(lock) {
            openCount = (openCount - 1).coerceAtLeast(0)
            _isOpen.value = openCount > 0
        }
    }

    fun notifyCacheCleared() {
        _cacheClearRevision.update { it + 1 }
    }

    @VisibleForTesting
    internal fun resetForTest() {
        synchronized(lock) {
            openCount = 0
            _isOpen.value = false
            _cacheClearRevision.value = 0
        }
    }
}

/**
 * Subset of settings and revisions that determine how a translated reader
 * page is rendered or which translations belong on it.
 */
internal data class PageTranslationSettingsSnapshot(
    val bilingual: Boolean,
    val italicDialogue: Boolean,
    val modelChoice: MoxhiModelSet,
    val contextWindow: Boolean,
    val termsRevision: Int,
    val textFixRevision: Int,
    val cacheClearRevision: Int,
    val qtRevision: Int = 0,
    val enMtDisplayRevision: Int = 0,
    val enMtModelRevision: Int = 0,
    val mlKitDisplayRevision: Int = 0,
    val mlKitModelRevision: Int = 0,
    val provider: String?,
    val server: String?,
    val translationStates: Map<String, ServerTranslationState>,
    val geminiModel: String?,
    val target: String?,
    val context: TranslationContextSize,
    val bookContext: String?,
)

internal fun pageTranslationSettingsSnapshot(
    app: AppSettings,
    bilingual: Boolean,
    italicDialogue: Boolean,
    modelChoice: MoxhiModelSet,
    contextWindow: Boolean,
    termsRevision: Int,
    textFixRevision: Int,
    cacheClearRevision: Int,
    qtRevision: Int = 0,
    enMtDisplayRevision: Int = 0,
    enMtModelRevision: Int = 0,
    mlKitDisplayRevision: Int = 0,
    mlKitModelRevision: Int = 0,
): PageTranslationSettingsSnapshot = PageTranslationSettingsSnapshot(
    bilingual = bilingual,
    italicDialogue = italicDialogue,
    modelChoice = modelChoice,
    contextWindow = contextWindow,
    termsRevision = termsRevision,
    textFixRevision = textFixRevision,
    cacheClearRevision = cacheClearRevision,
    qtRevision = qtRevision,
    enMtDisplayRevision = enMtDisplayRevision,
    enMtModelRevision = enMtModelRevision,
    mlKitDisplayRevision = mlKitDisplayRevision,
    mlKitModelRevision = mlKitModelRevision,
    provider = app.translationProvider,
    server = app.translationServer,
    translationStates = app.translationStates,
    geminiModel = app.translationGeminiModel,
    target = app.translationTarget,
    context = app.translationContext,
    bookContext = app.translationBookContext,
)

/**
 * Resolves the active language pair for a translated page, falling back to [savedMode]
 * only when no run or restoring run exists. Using the live run prevents silent no-ops
 * for unshelved books (such as web novels) whose mode is not stored in the library DB.
 */
internal suspend fun activePageTranslationMode(
    activeMode: PageTranslationModes.Mode?,
    restoringMode: PageTranslationModes.Mode?,
    savedMode: suspend () -> PageTranslationModes.Mode?,
): PageTranslationModes.Mode? = activeMode ?: restoringMode ?: savedMode()

/**
 * Computes the language pair to re-translate with after settings changed.
 * Keeps [currentMode]'s languages unless [AppSettings.translationTarget] itself changed.
 */
internal fun resolveRetranslateMode(
    currentMode: PageTranslationModes.Mode,
    applied: PageTranslationSettingsSnapshot,
    latest: PageTranslationSettingsSnapshot,
    uiLocale: Locale,
): PageTranslationModes.Mode {
    if (latest.target == applied.target) return currentMode
    return currentMode.copy(target = TranslationLanguages.target(latest.target, uiLocale))
}

/**
 * True only when the currently translated reader page is stale with respect to
 * [latest] settings and it is safe to re-translate immediately.
 */
internal fun shouldRetranslatePage(
    applied: PageTranslationSettingsSnapshot?,
    latest: PageTranslationSettingsSnapshot?,
    pageActive: Boolean,
    settingsOpen: Boolean,
    explicitChangesInFlight: Int,
    lifecycleStarted: Boolean,
): Boolean =
    pageActive &&
        !settingsOpen &&
        explicitChangesInFlight == 0 &&
        lifecycleStarted &&
        applied != null &&
        latest != null &&
        latest != applied
