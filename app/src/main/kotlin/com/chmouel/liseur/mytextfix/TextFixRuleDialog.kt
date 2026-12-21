package com.chmouel.liseur.mytextfix

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.settings.InfoButton
import java.util.regex.PatternSyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The dialog a selection's word-rule action opens. Both fields start with
 * the selected words so the reader edits the replacement to their liking
 * rather than retyping it; [TextFixStore.add] keeps a rule with an empty
 * replacement as a removal.
 *
 * [existing] edits a saved rule instead, as the manager screen does.
 *
 * A rule can be a regular expression, in which case the replacement may
 * name groups (`$1`, `${name}`) and a sample text shows what it would do
 * before saving.
 */
@Composable
fun TextFixRuleDialog(
    initialFind: String,
    bookUrl: String?,
    bookTitle: String? = null,
    existing: TextFixRule? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val store = TextFix.get(context)
    val savedMessage = stringResource(R.string.textfix_rule_saved)
    val cleanedInitial = remember(initialFind) { normalizeRuleInput(initialFind) }
    val bookScopeUrl = bookUrl ?: existing?.bookUrl
    val bookScopeTitle = existing?.bookTitle ?: bookTitle
    var find by rememberSaveable(existing?.id, cleanedInitial) { mutableStateOf(existing?.find ?: cleanedInitial) }
    var replace by rememberSaveable(existing?.id, cleanedInitial) { mutableStateOf(existing?.replace ?: cleanedInitial) }
    var regex by rememberSaveable(existing?.id, cleanedInitial) { mutableStateOf(existing?.regex ?: false) }
    var sample by rememberSaveable(existing?.id) { mutableStateOf("") }
    val previewKey = "$find\u0000$replace\u0000$regex\u0000$sample"
    var previewState by remember { mutableStateOf<Pair<String, PreviewResult>?>(null) }
    var forThisBook by rememberSaveable(existing?.id, cleanedInitial, bookScopeUrl) {
        mutableStateOf(existing?.let { it.bookUrl != null } ?: (bookScopeUrl != null))
    }
    val scopedTo = if (forThisBook) bookScopeUrl else null
    val cleanFind = if (regex) find.trim() else normalizeRuleInput(find)
    val cleanReplace = normalizeReplaceInput(replace)
    val regexError = remember(find, regex) {
        if (!regex || find.isBlank()) {
            null
        } else {
            runCatching { compileRuleRegex(find.trim()) }.exceptionOrNull()?.let { error ->
                (error as? PatternSyntaxException)?.description ?: error.message ?: "invalid"
            }
        }
    }
    val canSave = if (regex) {
        find.isNotBlank() && regexError == null
    } else {
        cleanFind.isNotEmpty() && cleanFind != cleanReplace
    }
    // "Xóa chữ khớp" saves an empty replacement: it still needs a valid pattern and visible text.
    val canRemove = if (regex) find.isNotBlank() && regexError == null else cleanFind.isNotEmpty()
    val disabledHint = when {
        find.isBlank() -> R.string.textfix_find_required
        regex -> null
        cleanFind.isEmpty() -> R.string.textfix_find_required
        cleanFind == cleanReplace -> R.string.textfix_same_find_replace
        else -> null
    }

    LaunchedEffect(previewKey) {
        if (sample.isEmpty() || find.isBlank() || regexError != null) {
            previewState = null
            return@LaunchedEffect
        }
        // Settle while the reader is still typing before compiling and matching off the main thread.
        delay(PREVIEW_DEBOUNCE_MS)
        val computed = withContext(Dispatchers.Default) {
            val engine = TextFixEngine.of(
                listOf(TextFixRule(find = find, replace = replace, regex = regex, updatedAt = 0)),
                null,
            )
            val preview = engine.applyPreview(sample)
            PreviewResult(preview.matches, preview.text)
        }
        previewState = previewKey to computed
    }

    fun save(replacement: String) {
        if (find.isBlank() || (regex && regexError != null) || (!regex && cleanFind.isEmpty())) return
        // A global rule names no book: the manager shows "All books" for it.
        val title = if (scopedTo == null) null else bookScopeTitle
        if (existing != null) {
            store.update(
                existing.copy(
                    find = find,
                    replace = replacement,
                    bookUrl = scopedTo,
                    bookTitle = title,
                    regex = regex,
                ),
            )
        } else {
            store.add(find, replacement, scopedTo, title, regex)
        }
        // Translations change at once, the book's own text on reopening: say so
        // so a saved rule never looks like a dead button.
        Toast.makeText(context, savedMessage, Toast.LENGTH_LONG).show()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.textfix_dialog_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = find,
                    onValueChange = { find = it },
                    label = { Text(stringResource(R.string.textfix_find)) },
                    minLines = 1,
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = replace,
                    onValueChange = { replace = it },
                    label = { Text(stringResource(R.string.textfix_replace)) },
                    supportingText = if (replace.isEmpty()) {
                        { Text(stringResource(R.string.textfix_replace_hint)) }
                    } else {
                        null
                    },
                    minLines = 1,
                    maxLines = 3,
                    trailingIcon = if (replace.isNotEmpty()) {
                        {
                            IconButton(onClick = { replace = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.clear_search))
                            }
                        }
                    } else {
                        null
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = regex, onCheckedChange = { regex = it })
                    Text(
                        stringResource(R.string.textfix_regex),
                        modifier = Modifier.weight(1f),
                    )
                    InfoButton(
                        title = stringResource(R.string.textfix_regex),
                        body = stringResource(R.string.textfix_regex_help),
                    )
                }
                if (regexError != null) {
                    Text(
                        stringResource(R.string.textfix_regex_invalid, regexError),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (bookScopeUrl != null) {
                    SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                        Segment(
                            index = 0,
                            count = 2,
                            selected = !forThisBook,
                            onClick = { forThisBook = false },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.textfix_scope_global)) },
                        )
                        Segment(
                            index = 1,
                            count = 2,
                            selected = forThisBook,
                            onClick = { forThisBook = true },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.textfix_scope_book)) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.textfix_dialog_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = sample,
                    onValueChange = { if (it.length <= MAX_SAMPLE) sample = it },
                    label = { Text(stringResource(R.string.textfix_preview_sample)) },
                    minLines = 2,
                    maxLines = 4,
                )
                val result = previewState?.takeIf { it.first == previewKey }?.second
                when {
                    sample.isEmpty() -> Text(
                        stringResource(R.string.textfix_preview_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    result != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.textfix_preview_matches, result.count),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        if (result.text != sample) {
                            Text(
                                result.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 8,
                            )
                        }
                    }
                }
                if (disabledHint != null) {
                    Text(
                        stringResource(disabledHint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { save("") }, enabled = canRemove) {
                    Text(
                        stringResource(R.string.textfix_remove_it),
                        color = if (canRemove) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(replace) }, enabled = canSave) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private data class PreviewResult(val count: Int, val text: String)

private const val MAX_SAMPLE = 20_000
private const val PREVIEW_DEBOUNCE_MS = 200L
