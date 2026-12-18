package com.chmouel.liseur.reader.focus

import com.chmouel.liseur.readaloud.ReadAloudUi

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
