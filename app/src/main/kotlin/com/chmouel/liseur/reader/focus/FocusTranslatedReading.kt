package com.chmouel.liseur.reader.focus

import android.util.Log
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.tts.SpeechKey
import kotlinx.coroutines.CancellationException
import org.readium.r2.shared.publication.Locator

private const val TAG = "FocusTranslated"

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): the text
 * Focus Reading shows while the page is translated, plus the original line's
 * length when it is bilingual (null for one language).
 */
data class FocusDisplayText(
    val text: String,
    val originalLength: Int? = null,
)

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): what Focus
 * Reading asks for the text it shows when the page is translated.
 *
 * The sentence still comes from [FocusReadingCursor] in the book's language,
 * so its [Locator] stays the original one and page sync, progress and exit
 * keep working on a translated page. Only the displayed words change.
 */
interface FocusSentenceTranslator {
    /** Whether the page translation shows the original above its translation. */
    val bilingual: Boolean

    /** The text Focus Reading shows for the book's sentence [original] at [locator]. */
    suspend fun display(original: String, locator: Locator): FocusDisplayText

    /** Holds the shared translations open for the whole Focus session; false when already closed. */
    fun acquire(): Boolean = true

    /** Lets go of the hold taken by [acquire]. */
    fun release() = Unit
}

/**
 * Translates through the running page translation's [SentenceTranslations],
 * so Focus Reading uses the same service, model, settings and sentence cache
 * as the page, including TextFix word rules. A failed sentence falls back to
 * the book's own words instead of stopping Focus Reading.
 */
internal class PageFocusTranslator(
    private val translations: SentenceTranslations,
) : FocusSentenceTranslator {
    override val bilingual: Boolean
        get() = translations.translator.bilingual

    // The page run may stop while Focus is open; this hold keeps the translator from closing under it.
    override fun acquire(): Boolean = translations.acquire()

    override fun release() = translations.release()

    override suspend fun display(original: String, locator: Locator): FocusDisplayText {
        val trimmed = original.trim()
        val sentence = SpeechKey.sentenceAt(trimmed, locator)
        val translated = try {
            translations.resolve(sentence, null).text.trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Focus sentence translation failed; showing the original", e)
            return FocusDisplayText(original)
        }
        if (translated.isEmpty()) return FocusDisplayText(original)
        return if (bilingual) {
            if (translated == trimmed) {
                FocusDisplayText(original)
            } else {
                FocusDisplayText("$trimmed\n$translated", originalLength = trimmed.length)
            }
        } else {
            FocusDisplayText(translated)
        }
    }
}

/** The cursor operations Focus Reading steps through, original or translated. */
internal interface FocusSentenceSource {
    fun current(): FocusSentence?
    suspend fun next(): FocusSentence?
    suspend fun previous(): FocusSentence?
}

/** The book's own sentences, unchanged (the original Focus Reading). */
internal class PlainFocusSource(private val cursor: FocusReadingCursor) : FocusSentenceSource {
    override fun current(): FocusSentence? = cursor.current()

    override suspend fun next(): FocusSentence? = cursor.next()

    override suspend fun previous(): FocusSentence? = cursor.previous()
}

/**
 * Walks the book's original sentences with [FocusReadingCursor] and asks
 * [translator] for what to show. A failed translation keeps the original
 * sentence; cancellation still stops the step.
 */
internal class TranslatedFocusSource private constructor(
    private val base: FocusReadingCursor,
    private val translator: FocusSentenceTranslator,
) : FocusSentenceSource {
    private var shown: FocusSentence? = null

    override fun current(): FocusSentence? = shown

    override suspend fun next(): FocusSentence? {
        val moved = base.next() ?: return null
        return show(moved)
    }

    override suspend fun previous(): FocusSentence? {
        val moved = base.previous() ?: return null
        return show(moved)
    }

    private suspend fun show(sentence: FocusSentence): FocusSentence {
        val display = try {
            translator.display(sentence.text, sentence.locator)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Focus sentence translation failed; showing the original", e)
            FocusDisplayText(sentence.text)
        }
        return sentence.copy(text = display.text, originalLength = display.originalLength).also { shown = it }
    }

    companion object {
        suspend fun open(base: FocusReadingCursor, translator: FocusSentenceTranslator): TranslatedFocusSource? {
            val first = base.current() ?: return null
            val source = TranslatedFocusSource(base, translator)
            source.show(first)
            return source
        }
    }
}
