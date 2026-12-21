package com.chmouel.liseur.reader.chrome

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import com.chmouel.liseur.R
import com.chmouel.liseur.bilingualcolors.BilingualColorPreferences
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.reading.previewFontWeight
import com.chmouel.liseur.ui.reading.previewLetterSpacing

/**
 * Full-screen Focus Reading overlay: dims the blurred underlying book page
 * and centres the active sentence in the reader's own typography and theme,
 * with no cards, borders, or decorative chrome.
 */
@Composable
internal fun FocusReadingOverlay(
    sentence: String,
    theme: ReaderTheme,
    prefs: ReaderPrefs,
    fontFamily: FontFamily?,
    rtl: Boolean,
    scrolling: Boolean,
    tapLayout: TapLayout,
    chromeVisible: Boolean,
    onShowChrome: () -> Unit,
    onHideChrome: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    // Fork hook (MY_CHANGES.md, bilingual-colors): length of the original line in a bilingual sentence.
    originalLength: Int? = null,
) {
    // Fork hook (MY_CHANGES.md, bilingual-colors): the two text colors, unset means the page theme's own.
    val context = LocalContext.current
    val colorPrefs = remember(context) { BilingualColorPreferences(context) }
    val bilingualColors by colorPrefs.colors.collectAsState()
    val originalColor = bilingualColors.original?.let(::Color) ?: theme.foreground
    val translationColor = bilingualColors.translation?.let(::Color) ?: theme.foreground
    val eInk = LocalEInk.current
    val scrimAlpha = when {
        eInk -> EINK_SCRIM_ALPHA
        scrolling -> SCROLL_SCRIM_ALPHA
        else -> LCD_SCRIM_ALPHA
    }
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { SWIPE_THRESHOLD.toPx() }
    val previousLabel = stringResource(R.string.read_aloud_previous_sentence)
    val nextLabel = stringResource(R.string.read_aloud_next_sentence)
    val controlsLabel = stringResource(
        if (chromeVisible) R.string.focus_reading_hide_controls else R.string.focus_reading_show_controls,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.background.copy(alpha = scrimAlpha))
            .pointerInput(chromeVisible, tapLayout, rtl, density.density, onShowChrome, onHideChrome, onPrevious, onNext) {
                detectTapGestures(
                    onTap = { offset ->
                        if (chromeVisible) {
                            onHideChrome()
                            return@detectTapGestures
                        }
                        when (
                            val action = ReaderTapZones.actionAt(
                                x = offset.x,
                                y = offset.y,
                                width = size.width.toFloat(),
                                height = size.height.toFloat(),
                                density = density.density,
                                scrolling = false,
                                layout = tapLayout,
                                rtl = rtl,
                            )
                        ) {
                            ReaderTapZones.Action.Chrome -> onShowChrome()
                            ReaderTapZones.Action.Inert -> Unit
                            is ReaderTapZones.Action.Turn -> if (action.forward) onNext() else onPrevious()
                        }
                    },
                )
            }
            .pointerInput(rtl, onPrevious, onNext) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                    onDragEnd = {
                        if (totalDrag <= -swipeThresholdPx) {
                            if (rtl) onPrevious() else onNext()
                        } else if (totalDrag >= swipeThresholdPx) {
                            if (rtl) onNext() else onPrevious()
                        }
                        totalDrag = 0f
                    },
                    onDragCancel = { totalDrag = 0f },
                )
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(previousLabel) {
                        onPrevious()
                        true
                    },
                    CustomAccessibilityAction(nextLabel) {
                        onNext()
                        true
                    },
                    CustomAccessibilityAction(controlsLabel) {
                        if (chromeVisible) onHideChrome() else onShowChrome()
                        true
                    },
                )
            }
            .safeDrawingPadding()
            // Fork hook (MY_CHANGES.md, focus-translation): bilingual sentences are taller,
            // so the sides give 28dp for 24dp and the bottom opens to 40dp once the chrome hides.
            .padding(horizontal = 24.dp, vertical = if (chromeVisible) 96.dp else 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Hoisted out of the Crossfade so the old and new sentences share one measurer/density.
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        // Fork fix (bilingual-colors): pair the text with its own originalLength so the
        // sentence fading out keeps its colors instead of using the incoming one's split.
        Crossfade(
            targetState = sentence to originalLength,
            animationSpec = if (eInk) snap() else tween(SENTENCE_FADE_MS),
            label = "focus-sentence",
        ) { (text, textOriginalLength) ->
            val scrollState = rememberScrollState()
            LaunchedEffect(text) { scrollState.scrollTo(0) }
            val lineHeightMultiplier = (prefs.lineHeight ?: DEFAULT_LINE_HEIGHT).toFloat().coerceIn(1.25f, 2.2f)
            val letterSpacingEm = previewLetterSpacing(prefs.letterSpacing)
            val fontWeight = previewFontWeight(prefs.fontWeight)
            val baseFontSizeSp = focusSentenceFontSizeSp(prefs.fontSize, text.length)
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                // Fork hook (MY_CHANGES.md, focus-translation): measure the sentence and shrink
                // it until it fits the frame. Deliberate for every page, translated or not: a
                // sentence already fitting keeps its size, so this only ever changes an overflow.
                val measureWidth = if (maxWidth < MAX_MEASURE) maxWidth else MAX_MEASURE
                val widthPx = with(density) { measureWidth.roundToPx() }
                val heightPx = with(density) { maxHeight.roundToPx() }
                val fontSizeSp = remember(
                    text,
                    baseFontSizeSp,
                    widthPx,
                    heightPx,
                    lineHeightMultiplier,
                    letterSpacingEm,
                    fontWeight,
                    fontFamily,
                ) {
                    if (widthPx <= 0 || heightPx <= 0) {
                        baseFontSizeSp
                    } else {
                        fitFocusFontSizeSp(baseFontSizeSp, MIN_FIT_SP) { candidate ->
                            textMeasurer.measure(
                                text = text,
                                style = TextStyle(
                                    fontFamily = fontFamily ?: FontFamily.Serif,
                                    fontWeight = fontWeight,
                                    fontSize = candidate.sp,
                                    lineHeight = (candidate * lineHeightMultiplier).sp,
                                    letterSpacing = letterSpacingEm,
                                    textAlign = TextAlign.Center,
                                    textDirection = TextDirection.Content,
                                ),
                                constraints = Constraints(maxWidth = widthPx),
                            ).size.height <= heightPx
                        }
                    }
                }
                // Fork hook (MY_CHANGES.md, bilingual-colors): paint the two lines of a bilingual
                // sentence in their own colors; any other sentence comes back untouched.
                val styled = remember(text, textOriginalLength, originalColor, translationColor) {
                    focusDisplayText(text, textOriginalLength, originalColor, translationColor)
                }
                Box(
                    modifier = Modifier
                        .widthIn(max = MAX_MEASURE)
                        .heightIn(min = maxHeight)
                        .verticalScroll(scrollState),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = styled,
                        style = TextStyle(
                            color = theme.foreground,
                            fontFamily = fontFamily ?: FontFamily.Serif,
                            fontWeight = fontWeight,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
                            letterSpacing = letterSpacingEm,
                            textAlign = TextAlign.Center,
                            textDirection = TextDirection.Content,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Fork feature (MY_CHANGES.md, bilingual-colors): colors the original line and
 * the translated line of a bilingual Focus Reading sentence separately; a
 * one-language sentence stays as it is.
 */
internal fun focusDisplayText(
    text: String,
    originalLength: Int?,
    originalColor: Color,
    translationColor: Color,
): AnnotatedString {
    val split = originalLength
    if (split != null && split in 1 until text.length && text[split] == '\n') {
        return buildAnnotatedString {
            withStyle(SpanStyle(color = originalColor)) { append(text.substring(0, split)) }
            append('\n')
            withStyle(SpanStyle(color = translationColor)) { append(text.substring(split + 1)) }
        }
    }
    return buildAnnotatedString { append(text) }
}

/**
 * Fork feature (MY_CHANGES.md, focus-translation): the largest size from [baseSp]
 * down to [minSp] (0.5sp steps) whose measurement [fits]; if even [minSp] does not
 * fit, the text falls back to scrolling at [minSp]. Binary search keeps this to
 * about log2(steps) measurements instead of up to 49 per frame.
 */
internal fun fitFocusFontSizeSp(baseSp: Float, minSp: Float, fits: (Float) -> Boolean): Float {
    if (baseSp <= minSp) return minSp
    if (fits(baseSp)) return baseSp
    val steps = ceil((baseSp - minSp) / 0.5f).toInt().coerceAtLeast(1)
    fun sizeAt(step: Int): Float = (baseSp - step * 0.5f).coerceAtLeast(minSp)
    if (!fits(sizeAt(steps))) return minSp
    // Sizes shrink as the step grows: find the smallest step that fits.
    var lo = 1
    var hi = steps
    var best = steps
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (fits(sizeAt(mid))) {
            best = mid
            hi = mid - 1
        } else {
            lo = mid + 1
        }
    }
    return sizeAt(best)
}

/**
 * Scales the reader's font size slightly upward for focal legibility while
 * gently stepping down for unusually long sentences so they fit comfortably
 * across screen sizes.
 */
internal fun focusSentenceFontSizeSp(readerFontSize: Double, charCount: Int): Float {
    val base = (BASE_SP * readerFontSize * FOCUS_SCALE).toFloat()
    val lengthFactor = when {
        charCount > 360 -> 0.82f
        charCount > 220 -> 0.90f
        else -> 1.0f
    }
    return (base * lengthFactor).coerceIn(MIN_SP, MAX_SP)
}

private const val BASE_SP = 18.0
private const val DEFAULT_LINE_HEIGHT = 1.5
private const val FOCUS_SCALE = 1.15
private const val MIN_SP = 16f
private const val MAX_SP = 36f
private const val MIN_FIT_SP = 12f
private const val LCD_SCRIM_ALPHA = 0.62f
private const val SCROLL_SCRIM_ALPHA = 0.82f
private const val EINK_SCRIM_ALPHA = 0.94f
private const val SENTENCE_FADE_MS = 120
private val MAX_MEASURE = 640.dp
private val SWIPE_THRESHOLD = 48.dp
