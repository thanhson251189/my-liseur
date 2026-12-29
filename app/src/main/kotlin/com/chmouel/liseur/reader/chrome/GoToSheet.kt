package com.chmouel.liseur.reader.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.mychaptertitles.rememberChapterTitleTranslation
import com.chmouel.liseur.mychaptertitles.rememberTranslatedChapterTitle
import com.chmouel.liseur.myqt.QtTranslationService
import com.chmouel.liseur.mywebnovel.SourceLanguage
import com.chmouel.liseur.reader.progress.BookChapter
import com.chmouel.liseur.reader.progress.GoToDestination
import com.chmouel.liseur.reader.progress.GoToQuestions
import com.chmouel.liseur.reader.progress.PageNumbering
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** What opened the go-to sheet, which decides what it starts with. */
enum class GoToOpening {
    /** The page readout or the Go to button: the field holds the page. */
    PAGE,

    /** The percentage readout: the field holds the percentage. */
    PERCENT,

    /** A long press on a chapter button: the list, with no keyboard over it. */
    CHAPTERS,
}

/**
 * One place to say where to go: a page, a percentage, a move of so many
 * pages, or a chapter, picked from the list or named in the same field.
 *
 * The field opens on where the reader is, selected, so the first key
 * typed replaces it and confirming it untouched goes nowhere; the number
 * being moved from is still in front of a reader moving relative to it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoToSheet(
    opening: GoToOpening,
    questions: GoToQuestions,
    onConfirm: (GoToDestination) -> Unit,
    onDismiss: () -> Unit,
) {
    var chaptersTab by rememberSaveable { mutableStateOf(opening == GoToOpening.CHAPTERS) }
    // Held here rather than in each tab, which leaves composition while
    // the other is shown and would take what was typed with it.
    var query by rememberSaveable { mutableStateOf("") }
    // Seeded once and deliberately not keyed on the place: the reader's
    // position can settle under the sheet, and a key would take the
    // half-typed answer with it.
    var answer by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val start = if (opening == GoToOpening.PERCENT) "${questions.currentPercent}%" else questions.prompt.currentLabel
        mutableStateOf(TextFieldValue(start, TextRange(0, start.length)))
    }

    LiseurModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.go_to_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close))
                }
            }
            SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                Segment(index = 0, count = 2, selected = chaptersTab, onClick = { chaptersTab = true }) {
                    Text(stringResource(R.string.go_to_chapters))
                }
                Segment(index = 1, count = 2, selected = !chaptersTab, onClick = { chaptersTab = false }) {
                    Text(stringResource(R.string.go_to_position))
                }
            }
            if (chaptersTab) {
                ChaptersTab(questions, query, { query = it }, onConfirm)
            } else {
                // Scrolls so a short window with the keyboard up can still
                // reach the landing line and its Go button.
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PositionTab(questions, answer, { answer = it }, onConfirm)
                }
            }
        }
    }
}

/**
 * Every chapter the book names, with a search over their titles. Nothing
 * takes the focus, so the list is not hidden under a keyboard.
 */
@Composable
private fun ColumnScope.ChaptersTab(
    questions: GoToQuestions,
    query: String,
    onQuery: (String) -> Unit,
    onConfirm: (GoToDestination) -> Unit,
) {
    val allChapters = remember(questions) { questions.chaptersFor("") }
    // Fork hook (MY_CHANGES.md, mychaptertitles): translate chapter titles lazily and search both titles.
    val chapterTitles = rememberChapterTitleTranslation(questions.bookLanguage)
    // Local per-session map so long books keep their searchable titles past the shared translator cache limit.
    val searchTitles = remember(allChapters, chapterTitles.snapshot, chapterTitles.textFixRevision) {
        HashMap<Int, String>()
    }
    var searchRevision by remember { mutableIntStateOf(0) }
    val hasForeignTitles = remember(allChapters, chapterTitles) {
        allChapters.any { chapterTitles.needsTranslation(it.title.orEmpty()) }
    }
    val queryTrimmed = query.trim()
    val chapters = remember(
        allChapters,
        queryTrimmed,
        chapterTitles.enabled,
        chapterTitles.snapshot,
        chapterTitles.textFixRevision,
        searchTitles,
        searchRevision,
    ) {
        if (queryTrimmed.isEmpty()) {
            allChapters
        } else {
            allChapters.filter { chapter ->
                val title = chapter.title.orEmpty()
                if (title.contains(queryTrimmed, ignoreCase = true)) return@filter true
                if (!chapterTitles.enabled) return@filter false
                val translated = searchTitles[chapter.firstPosition]
                if (translated != null) return@filter translated.contains(queryTrimmed, ignoreCase = true)
                val source = chapterTitles.sourceInfo(title) ?: return@filter false
                val key = chapterTitles.snapshot.sessionKey(
                    text = title,
                    sourceLang = source.bucket,
                    multiline = false,
                    sourceTagOverride = source.bcp47,
                )
                chapterTitles.webNovel.displayTranslator.peekSession(key)
                    ?.let(chapterTitles.correct)
                    ?.contains(queryTrimmed, ignoreCase = true) == true
            }
        }
    }
    LaunchedEffect(
        chapterTitles.enabled,
        queryTrimmed,
        allChapters,
        chapterTitles.snapshot,
        chapterTitles.textFixRevision,
    ) {
        if (!chapterTitles.enabled || queryTrimmed.length < 2 || !chapterTitles.snapshot.appSettingsLoaded) {
            return@LaunchedEffect
        }
        // Only an instant on-device engine (Quick Translator) may translate the whole TOC in the
        // background; paid APIs and ONNX models stay lazy on the rows the reader scrolls to.
        val service = chapterTitles.webNovel.displayTranslator.effectiveService(
            chapterTitles.context,
            SourceLanguage.ZH,
        )
        if (service?.id != QtTranslationService.ID) return@LaunchedEffect
        delay(250)
        var processed = 0
        for (chapter in allChapters) {
            currentCoroutineContext().ensureActive()
            if (searchTitles.containsKey(chapter.firstPosition)) continue
            val title = chapter.title.orEmpty()
            val source = chapterTitles.sourceInfo(title) ?: continue
            if (source.bucket != SourceLanguage.ZH) continue
            val key = chapterTitles.snapshot.sessionKey(
                text = title,
                sourceLang = source.bucket,
                multiline = false,
                sourceTagOverride = source.bcp47,
            )
            val result = chapterTitles.webNovel.displayTranslator.translate(
                context = chapterTitles.context,
                text = title,
                sourceLang = source.bucket,
                multiline = false,
                sessionKey = key,
                sourceTagOverride = source.bcp47,
            ) ?: continue
            searchTitles[chapter.firstPosition] = chapterTitles.correct(result)
            processed++
            if (processed % 16 == 0) searchRevision++
        }
        searchRevision++
    }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) {
        val current = chapters.indexOfLast { it.firstPosition <= questions.currentPosition }
        if (current > 0) list.scrollToItem(current - 1)
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.go_to_search_chapters)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
    if (hasForeignTitles) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = chapterTitles.enabled,
                onClick = { chapterTitles.setEnabled(!chapterTitles.enabled) },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(stringResource(R.string.mychaptertitles_toggle)) },
            )
        }
    }
    LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false)) {
        itemsIndexed(chapters, key = { _, chapter -> chapter.firstPosition }) { _, chapter ->
            val originalTitle = chapter.title.orEmpty()
            val translatedTitle = rememberTranslatedChapterTitle(chapterTitles, originalTitle)
            LaunchedEffect(translatedTitle, queryTrimmed, searchTitles) {
                if (translatedTitle == null) return@LaunchedEffect
                val previous = searchTitles.put(chapter.firstPosition, translatedTitle)
                if (previous != translatedTitle && queryTrimmed.isNotEmpty()) searchRevision++
            }
            ChapterRow(
                title = translatedTitle ?: originalTitle,
                originalTitle = originalTitle.takeIf { translatedTitle != null && translatedTitle != originalTitle },
                page = questions.pageLabelAt(chapter.firstPosition),
                current = questions.currentPosition in chapter.firstPosition..chapter.lastPosition,
                onClick = { questions.chapterDestination(chapter)?.let(onConfirm) },
            )
        }
    }
}

@Composable
private fun PositionTab(
    questions: GoToQuestions,
    answer: TextFieldValue,
    onAnswer: (TextFieldValue) -> Unit,
    onConfirm: (GoToDestination) -> Unit,
) {
    val prompt = questions.prompt
    val destination = questions.resolve(answer.text)
    val invalid = answer.text.isNotBlank() && destination == null
    val submit: () -> Unit = { destination?.let(onConfirm) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    OutlinedTextField(
        value = answer,
        onValueChange = onAnswer,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus),
        label = { Text(stringResource(R.string.go_to_field_label)) },
        supportingText = {
            Text(
                if (invalid) {
                    stringResource(R.string.go_to_invalid)
                } else {
                    stringResource(
                        if (prompt.numbering == PageNumbering.PRINTED) {
                            R.string.go_to_printed_page_range
                        } else {
                            R.string.go_to_page_position_range
                        },
                        prompt.firstLabel,
                        prompt.lastLabel,
                    )
                },
            )
        },
        isError = invalid,
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        // Text rather than numbers: a percent sign, a plus, a
        // printed "iv" and a chapter's name all have to fit.
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { submit() }),
    )
    Text(
        text = stringResource(R.string.go_to_relative_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Place,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = destination?.let { landing(it, questions.totalPositions) }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(onClick = submit, enabled = destination != null) {
            Text(stringResource(R.string.go_to_page_confirm))
        }
    }
}

@Composable
private fun landing(destination: GoToDestination, total: Int): String {
    val page = destination.position?.let { stringResource(R.string.footer_page, it, total) }
    val chapter = destination.chapterTitle
    return when {
        page != null && chapter != null -> stringResource(R.string.go_to_landing, page, chapter)
        else -> page ?: chapter.orEmpty()
    }
}

@Composable
private fun ChapterRow(
    title: String,
    originalTitle: String?,
    page: String,
    current: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (current) {
                    Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = current }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (current) FontWeight.SemiBold else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!originalTitle.isNullOrBlank()) {
                Text(
                    text = originalTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = page,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (current) {
            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}
