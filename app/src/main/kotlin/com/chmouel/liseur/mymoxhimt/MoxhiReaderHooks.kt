package com.chmouel.liseur.mymoxhimt

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.myenmt.EnMtPreferences
import com.chmouel.liseur.myqt.QtPreferences
import com.chmouel.liseur.mytextfix.TextFixStore
import com.chmouel.liseur.translate.PageTranslation
import com.chmouel.liseur.translate.PageTranslationModes
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.readium.r2.shared.publication.Locator

/**
 * Fork hook (MY_CHANGES.md): the live snapshot of every setting that changes
 * translation output or display, kept in one composable so `ReaderScreen`
 * stays under the JVM's 64 KB method limit. Same combine chain and keys as
 * before.
 */
@Composable
internal fun rememberLatestTranslationSettings(
    moxhiSwitches: MoxhiPreferences,
    qtSwitches: QtPreferences,
    textFixStore: TextFixStore,
    appSettingsStore: AppSettingsRepository,
): PageTranslationSettingsSnapshot? {
    val context = LocalContext.current
    val enMtSwitches = remember(context) { EnMtPreferences(context.applicationContext) }
    val latest by remember(moxhiSwitches, qtSwitches, enMtSwitches, textFixStore, appSettingsStore) {
        combine(
            combine(
                moxhiSwitches.bilingual,
                moxhiSwitches.italicDialogue,
                moxhiSwitches.modelChoice,
            ) { bilingual, italic, model -> Triple(bilingual, italic, model) },
            combine(
                moxhiSwitches.contextWindow,
                moxhiSwitches.termsRevision,
                qtSwitches.settingsRevision,
            ) { window, terms, qtRev -> Triple(window, terms, qtRev) },
            combine(
                textFixStore.revision,
                enMtSwitches.displayRevision,
                enMtSwitches.modelRevision,
            ) { textFixRev, enMtDisplayRev, enMtModelRev -> Triple(textFixRev, enMtDisplayRev, enMtModelRev) },
            TranslationSettingsTracker.cacheClearRevision,
            appSettingsStore.settings,
        ) { displayAndModel, contextTermsQt, textFixAndEnMt, clearRev, app ->
            pageTranslationSettingsSnapshot(
                app = app,
                bilingual = displayAndModel.first,
                italicDialogue = displayAndModel.second,
                modelChoice = displayAndModel.third,
                contextWindow = contextTermsQt.first,
                termsRevision = contextTermsQt.second,
                textFixRevision = textFixAndEnMt.first,
                cacheClearRevision = clearRev,
                qtRevision = contextTermsQt.third,
                enMtDisplayRevision = textFixAndEnMt.second,
                enMtModelRevision = textFixAndEnMt.third,
            )
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    return latest
}

/**
 * Fork hook (MY_CHANGES.md): re-runs an active page translation from its
 * live language pair once settings close, kept out of `ReaderScreen` so that
 * composable stays under the JVM's 64 KB method limit. Same effect, same
 * keys as before.
 */
@Composable
internal fun MoxhiRetranslatePageEffect(
    latest: PageTranslationSettingsSnapshot?,
    applied: PageTranslationSettingsSnapshot?,
    translationSettingsOpen: Boolean,
    explicitPageChanges: Int,
    pageTranslated: Boolean,
    pageTranslation: PageTranslation<Locator>?,
    restoringPageTranslation: PageTranslation<Locator>?,
    savedMode: suspend () -> PageTranslationModes.Mode?,
    onChangeTranslation: (String?, String) -> Unit,
) {
    val trackerSettingsOpen by TranslationSettingsTracker.isOpen.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val lifecycleStarted = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val refreshUiLocale by rememberUpdatedState(LocalConfiguration.current.locales[0])
    LaunchedEffect(
        latest,
        applied,
        translationSettingsOpen,
        trackerSettingsOpen,
        explicitPageChanges,
        pageTranslated,
        pageTranslation,
        restoringPageTranslation,
        lifecycleStarted,
    ) {
        if (
            !shouldRetranslatePage(
                applied = applied,
                latest = latest,
                pageActive = pageTranslated || pageTranslation != null,
                settingsOpen = translationSettingsOpen || trackerSettingsOpen,
                explicitChangesInFlight = explicitPageChanges,
                lifecycleStarted = lifecycleStarted,
            )
        ) {
            return@LaunchedEffect
        }
        val mode = activePageTranslationMode(
            activeMode = pageTranslation?.let { PageTranslationModes.Mode(it.translator.source, it.translator.target) },
            restoringMode = restoringPageTranslation?.let { PageTranslationModes.Mode(it.translator.source, it.translator.target) },
            savedMode = savedMode,
        ) ?: return@LaunchedEffect
        val nextMode = resolveRetranslateMode(
            currentMode = mode,
            applied = checkNotNull(applied),
            latest = checkNotNull(latest),
            uiLocale = refreshUiLocale,
        )
        onChangeTranslation(nextMode.source, nextMode.target)
    }
}
