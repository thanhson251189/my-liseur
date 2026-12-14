package com.chmouel.liseur.mymoxhimt

import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.ServerTranslationState
import com.chmouel.liseur.data.settings.TranslationContextSize
import com.chmouel.liseur.translate.PageTranslationModes
import com.chmouel.liseur.translate.TranslationLanguages
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PageTranslationRefreshTest {

    @Before
    fun setUp() {
        TranslationSettingsTracker.resetForTest()
    }

    @After
    fun tearDown() {
        TranslationSettingsTracker.resetForTest()
    }

    private fun baseSnapshot(
        bilingual: Boolean = false,
        italicDialogue: Boolean = false,
        modelChoice: MoxhiModelSet = MoxhiModelSet.MOXHI60,
        contextWindow: Boolean = false,
        termsRevision: Int = 0,
        textFixRevision: Int = 0,
        cacheClearRevision: Int = 0,
        app: AppSettings = AppSettings(translationProvider = "moxhi"),
    ): PageTranslationSettingsSnapshot = pageTranslationSettingsSnapshot(
        app = app,
        bilingual = bilingual,
        italicDialogue = italicDialogue,
        modelChoice = modelChoice,
        contextWindow = contextWindow,
        termsRevision = termsRevision,
        textFixRevision = textFixRevision,
        cacheClearRevision = cacheClearRevision,
    )

    @Test
    fun `tracker handles nested settings and clamps extra exits at zero`() {
        assertFalse(TranslationSettingsTracker.isOpen.value)
        TranslationSettingsTracker.enterSettings()
        assertTrue(TranslationSettingsTracker.isOpen.value)
        TranslationSettingsTracker.enterSettings()
        assertTrue(TranslationSettingsTracker.isOpen.value)

        TranslationSettingsTracker.exitSettings()
        assertTrue(TranslationSettingsTracker.isOpen.value)
        TranslationSettingsTracker.exitSettings()
        assertFalse(TranslationSettingsTracker.isOpen.value)

        // Extra exit calls must not push the counter negative and break the next enter.
        TranslationSettingsTracker.exitSettings()
        assertFalse(TranslationSettingsTracker.isOpen.value)
        TranslationSettingsTracker.enterSettings()
        assertTrue(TranslationSettingsTracker.isOpen.value)
    }

    @Test
    fun `tracker increments cache clear revision`() {
        assertEquals(0, TranslationSettingsTracker.cacheClearRevision.value)
        TranslationSettingsTracker.notifyCacheCleared()
        assertEquals(1, TranslationSettingsTracker.cacheClearRevision.value)
        TranslationSettingsTracker.notifyCacheCleared()
        assertEquals(2, TranslationSettingsTracker.cacheClearRevision.value)
    }

    @Test
    fun `activePageTranslationMode works for unshelved web novel with null saved mode`() = runBlocking {
        val liveMode = PageTranslationModes.Mode("zh", "vi")
        val resolved = activePageTranslationMode(
            activeMode = liveMode,
            restoringMode = null,
            savedMode = { null },
        )
        assertEquals(liveMode, resolved)

        val restoringMode = PageTranslationModes.Mode("ja", "vi")
        assertEquals(
            restoringMode,
            activePageTranslationMode(activeMode = null, restoringMode = restoringMode, savedMode = { null }),
        )

        val saved = PageTranslationModes.Mode("en", "fr")
        assertEquals(
            saved,
            activePageTranslationMode(activeMode = null, restoringMode = null, savedMode = { saved }),
        )
    }

    @Test
    fun `shouldRetranslatePage defers while settings are open and fires on close for any change`() {
        val base = baseSnapshot()
        val variants = listOf(
            base.copy(bilingual = true),
            base.copy(italicDialogue = true),
            base.copy(modelChoice = MoxhiModelSet.HACHIMI60),
            base.copy(contextWindow = true),
            base.copy(termsRevision = 1),
            base.copy(textFixRevision = 1),
            base.copy(cacheClearRevision = 1),
            base.copy(provider = "server"),
            base.copy(server = "srv-2"),
            base.copy(translationStates = mapOf("srv-1" to ServerTranslationState(model = "gpt-5"))),
            base.copy(geminiModel = "gemini-2.5-flash"),
            base.copy(target = "en"),
            base.copy(context = TranslationContextSize.SMALL),
            base.copy(bookContext = "custom book context"),
        )

        for (changed in variants) {
            assertFalse(
                "Must wait while settings screen is open",
                shouldRetranslatePage(
                    applied = base,
                    latest = changed,
                    pageActive = true,
                    settingsOpen = true,
                    explicitChangesInFlight = 0,
                    lifecycleStarted = true,
                ),
            )
            assertTrue(
                "Must retranslate once settings close for $changed",
                shouldRetranslatePage(
                    applied = base,
                    latest = changed,
                    pageActive = true,
                    settingsOpen = false,
                    explicitChangesInFlight = 0,
                    lifecycleStarted = true,
                ),
            )
        }
    }

    @Test
    fun `shouldRetranslatePage respects guards and ignores reverted toggles`() {
        val base = baseSnapshot()
        val changed = base.copy(bilingual = true)

        assertFalse(shouldRetranslatePage(base, base, pageActive = true, settingsOpen = false, explicitChangesInFlight = 0, lifecycleStarted = true))
        assertFalse(shouldRetranslatePage(base, changed, pageActive = false, settingsOpen = false, explicitChangesInFlight = 0, lifecycleStarted = true))
        assertFalse(shouldRetranslatePage(base, changed, pageActive = true, settingsOpen = false, explicitChangesInFlight = 1, lifecycleStarted = true))
        assertFalse(shouldRetranslatePage(base, changed, pageActive = true, settingsOpen = false, explicitChangesInFlight = 0, lifecycleStarted = false))
        assertFalse(shouldRetranslatePage(null, changed, pageActive = true, settingsOpen = false, explicitChangesInFlight = 0, lifecycleStarted = true))
        assertFalse(shouldRetranslatePage(base, null, pageActive = true, settingsOpen = false, explicitChangesInFlight = 0, lifecycleStarted = true))
    }

    @Test
    fun `resolveRetranslateMode keeps languages unless translationTarget changed`() {
        val uiLocale = Locale.forLanguageTag("vi-VN")
        val applied = baseSnapshot(app = AppSettings(translationTarget = "en"))
        val unchangedTarget = applied.copy(bilingual = true)
        val current = PageTranslationModes.Mode("zh", "fr")

        assertEquals(
            current,
            resolveRetranslateMode(current, applied, unchangedTarget, uiLocale),
        )

        val changedToExplicit = applied.copy(target = "vi")
        assertEquals(
            PageTranslationModes.Mode("zh", "vi"),
            resolveRetranslateMode(current, applied, changedToExplicit, uiLocale),
        )

        val changedToFollowApp = applied.copy(target = null)
        assertEquals(
            PageTranslationModes.Mode("zh", TranslationLanguages.target(null, uiLocale)),
            resolveRetranslateMode(current, applied, changedToFollowApp, uiLocale),
        )
    }
}
