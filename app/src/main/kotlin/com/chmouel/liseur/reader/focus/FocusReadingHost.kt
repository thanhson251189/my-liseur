package com.chmouel.liseur.reader.focus

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.reader.ReaderFocusReadingActions
import com.chmouel.liseur.reader.chrome.FocusReadingOverlay
import com.chmouel.liseur.reader.progress.ReaderProgress

/**
 * Fork feature (MY_CHANGES.md, focus-translation): the Focus Reading overlay and
 * HUD, kept out of `ReaderScreen` so that composable stays under the JVM's 64 KB
 * method limit. Same calls and callbacks as before.
 */
@Composable
internal fun FocusReadingHost(
    state: FocusReadingState?,
    focusHudVisible: Boolean,
    onFocusHudVisibleChange: (Boolean) -> Unit,
    theme: ReaderTheme,
    prefs: ReaderPrefs,
    fontFamily: FontFamily?,
    rtl: Boolean,
    scrolling: Boolean,
    tapLayout: TapLayout,
    progress: ReaderProgress?,
    bookTitle: String?,
    actions: ReaderFocusReadingActions,
    readAloudFeature: ReadAloudFeature,
    onExitFocus: () -> Unit,
    onOpenTypography: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == null) return
    if (state.sentence.isNotBlank()) {
        FocusReadingOverlay(
            sentence = state.sentence,
            originalLength = state.originalLength,
            theme = theme,
            prefs = prefs,
            fontFamily = fontFamily,
            rtl = rtl,
            scrolling = scrolling,
            tapLayout = tapLayout,
            chromeVisible = focusHudVisible,
            onShowChrome = {
                if (!state.followingReadAloud) actions.pause()
                onFocusHudVisibleChange(true)
            },
            onHideChrome = { onFocusHudVisibleChange(false) },
            onPrevious = {
                if (state.followingReadAloud) readAloudFeature.skipBackward()
                else actions.step(false)
            },
            onNext = {
                if (state.followingReadAloud) readAloudFeature.skipForward()
                else actions.step(true)
            },
        )
    }
    FocusReadingHud(
        visible = focusHudVisible,
        state = state,
        chapterTitle = progress?.chapterTitle ?: state.locator.title,
        bookTitle = bookTitle,
        progressPercent = progress?.percent
            ?: state.locator.locations.totalProgression?.let { (it * 100).toInt().coerceIn(0, 100) },
        theme = theme,
        onExitFocus = onExitFocus,
        onOpenTypography = {
            if (!state.followingReadAloud) actions.pause()
            onOpenTypography()
        },
        onAutoAdvanceChanged = { auto -> actions.setAutoAdvance(auto) },
        onPlay = {
            onFocusHudVisibleChange(false)
            if (state.followingReadAloud) readAloudFeature.resume()
            else actions.play()
        },
        onPause = {
            if (state.followingReadAloud) readAloudFeature.pause()
            else actions.pause()
        },
        onSlower = { actions.stepWpm(-1) },
        onFaster = { actions.stepWpm(1) },
        onPrevious = {
            if (state.followingReadAloud) readAloudFeature.skipBackward()
            else actions.step(false)
        },
        onNext = {
            if (state.followingReadAloud) readAloudFeature.skipForward()
            else actions.step(true)
        },
        modifier = modifier,
    )
}
