package com.chmouel.liseur.reader.focus

import com.chmouel.liseur.readaloud.ReadAloudUi

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): the text
 * Focus Reading shows while it follows Read aloud. Read aloud already hands
 * over the translated words in [ReadAloudUi.utteranceText] when it reads a
 * translation; in bilingual mode the book's own sentence goes above them.
 */
internal fun focusReadAloudText(ui: ReadAloudUi, bilingual: Boolean): String {
    val spoken = ui.utteranceText?.trim().orEmpty()
        .ifEmpty { ui.utterance?.text?.highlight?.trim().orEmpty() }
    if (spoken.isEmpty()) return ""
    if (bilingual && ui.translated) {
        val original = ui.utterance?.text?.highlight?.trim().orEmpty()
        if (original.isNotEmpty() && original != spoken) return "$original\n$spoken"
    }
    return spoken
}
