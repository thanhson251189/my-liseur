package com.chmouel.liseur.reader.focus

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.ReaderFocusReadingActions
import com.chmouel.liseur.translate.PageTranslation
import org.readium.r2.shared.publication.Locator

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): the text
 * Focus Reading shows while it follows Read aloud. Read aloud already hands
 * over the translated words in [ReadAloudUi.utteranceText] when it reads a
 * translation; in bilingual mode the book's own sentence goes above them.
 */
internal fun focusReadAloudText(ui: ReadAloudUi, bilingual: Boolean): FocusDisplayText {
    val spoken = ui.utteranceText?.trim().orEmpty()
        .ifEmpty { ui.utterance?.text?.highlight?.trim().orEmpty() }
    if (spoken.isEmpty()) return FocusDisplayText("")
    if (bilingual && ui.translated) {
        val original = ui.utterance?.text?.highlight?.trim().orEmpty()
        if (original.isNotEmpty() && original != spoken) {
            return FocusDisplayText("$original\n$spoken", originalLength = original.length)
        }
    }
    return FocusDisplayText(spoken)
}

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): while Focus
 * Reading follows Read aloud, mirror every spoken sentence, its translation
 * and play state. Kept here so ReaderScreen holds a single call.
 */
@Composable
internal fun FocusReadAloudFollowEffect(
    active: Boolean,
    following: Boolean,
    listening: ReadAloudUi?,
    pageTranslated: Boolean,
    pageTranslation: PageTranslation<Locator>?,
    fallbackLocator: Locator?,
    onExit: () -> Unit,
    update: ((String, Locator, Boolean, Int?) -> Unit)?,
) {
    LaunchedEffect(active, following, listening, pageTranslated, pageTranslation) {
        if (!active || !following) return@LaunchedEffect
        val voice = listening
        if (voice == null) {
            onExit()
            return@LaunchedEffect
        }
        val display = focusReadAloudText(
            voice,
            bilingual = pageTranslated && pageTranslation?.translator?.bilingual == true,
        )
        if (display.text.isBlank()) return@LaunchedEffect
        val locator = voice.utterance ?: fallbackLocator ?: return@LaunchedEffect
        update?.invoke(display.text, locator, voice.playing, display.originalLength)
    }
}

/**
 * Fork feature: starts Focus Reading from the current place — on the voice's
 * sentence while Read aloud is playing, on the translated page's text when the
 * page is translated, or on the book's own words otherwise.
 */
internal fun ReaderFocusReadingActions.startFromPlace(
    startLocator: Locator,
    voice: ReadAloudUi?,
    bilingual: Boolean,
    pageTranslation: PageTranslation<Locator>?,
) {
    if (voice != null && startFollowing != null) {
        val display = focusReadAloudText(voice, bilingual)
        // A voice with no text yet (audiobook, or TTS still preparing) would start a
        // blank follow: no sentence, no overlay, no controls. Fall through to the page instead.
        if (display.text.isNotBlank()) {
            startFollowing.invoke(display.text, voice.utterance ?: startLocator, voice.playing, display.originalLength)
            return
        }
    }
    val translator = pageTranslation?.let { PageFocusTranslator(it.translations) }
    val translatedStart = startTranslated
    if (translator != null && translatedStart != null) {
        translatedStart(startLocator, translator)
    } else {
        start(startLocator)
    }
}
