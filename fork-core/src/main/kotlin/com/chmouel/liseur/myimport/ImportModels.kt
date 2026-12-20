package com.chmouel.liseur.myimport

import android.net.Uri

/** One chapter of a file being imported, already plain text. */
data class SplitChapter(val title: String, val text: String)

enum class ImportFormat { TXT, MARKDOWN, HTML }

/** A picked file decoded and converted to the plain text the splitter reads. */
data class ParsedDocument(
    val text: String,
    val charsetName: String,
    val format: ImportFormat,
    val titleFromFile: String,
    val titleFromContent: String?,
)

enum class ImportError {
    EMPTY,
    TOO_LARGE,
    UNREADABLE,
    NO_TEXT,
    UNSUPPORTED,
    BAD_PATTERN,
    TOO_MANY_CHAPTERS,
    FAILED,
}

class ImportException(
    val error: ImportError,
    val detail: String? = null,
    cause: Throwable? = null,
) : Exception(detail, cause)

enum class ImportStep { READING, PARSING, BUILDING, SHELVING }

/**
 * What the import screen shows. It lives in a process-wide controller so a
 * rotation does not lose a running parse or a finished preview.
 */
sealed interface ImportState {
    data object Idle : ImportState

    data class Working(val step: ImportStep) : ImportState

    data class Preview(
        val uri: Uri,
        val fileName: String,
        val charset: String,
        val detectedTitle: String,
        val detectedAuthor: String?,
        val detectedLanguage: String,
        val chapters: List<SplitChapter>,
        val chapterPattern: String = "",
        val requestedCharset: String? = null,
        val patternError: String? = null,
        val cleanStats: ImportCleanStats = ImportCleanStats(),
    ) : ImportState

    data class Importing(val step: ImportStep) : ImportState

    data class Done(val title: String) : ImportState

    data class Failed(val error: ImportError, val detail: String? = null) : ImportState
}
