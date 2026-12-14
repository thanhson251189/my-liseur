package com.chmouel.liseur.mytextfix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.Segment

/**
 * The dialog a selection's word-rule action opens. Both fields start with
 * the selected words so the reader edits the replacement to their liking
 * rather than retyping it; [TextFixStore.add] keeps a rule with an empty
 * replacement as a removal.
 *
 * [existing] edits a saved rule instead, as the manager screen does.
 */
@Composable
fun TextFixRuleDialog(
    initialFind: String,
    bookUrl: String?,
    bookTitle: String? = null,
    existing: TextFixRule? = null,
    onDismiss: () -> Unit,
) {
    val store = TextFix.get(LocalContext.current)
    val cleanedInitial = remember(initialFind) { normalizeRuleInput(initialFind) }
    val bookScopeUrl = bookUrl ?: existing?.bookUrl
    val bookScopeTitle = existing?.bookTitle ?: bookTitle
    var find by rememberSaveable(existing?.id, cleanedInitial) { mutableStateOf(existing?.find ?: cleanedInitial) }
    var replace by rememberSaveable(existing?.id, cleanedInitial) { mutableStateOf(existing?.replace ?: cleanedInitial) }
    var forThisBook by rememberSaveable(existing?.id, cleanedInitial, bookScopeUrl) {
        mutableStateOf(existing?.let { it.bookUrl != null } ?: (bookScopeUrl != null))
    }
    val scopedTo = if (forThisBook) bookScopeUrl else null
    val cleanFind = normalizeRuleInput(find)
    val cleanReplace = normalizeReplaceInput(replace)
    val canSave = cleanFind.isNotEmpty() && cleanFind != cleanReplace

    fun save(replacement: String) {
        if (cleanFind.isEmpty()) return
        // A global rule names no book: the manager shows "All books" for it.
        val title = if (scopedTo == null) null else bookScopeTitle
        if (existing != null) {
            store.update(existing.copy(find = find, replace = replacement, bookUrl = scopedTo, bookTitle = title))
        } else {
            store.add(find, replacement, scopedTo, title)
        }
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
                if (bookScopeUrl != null) {
                    SegmentedChoiceRow {
                        Segment(
                            index = 0,
                            count = 2,
                            selected = !forThisBook,
                            onClick = { forThisBook = false },
                            label = { Text(stringResource(R.string.textfix_scope_global)) },
                        )
                        Segment(
                            index = 1,
                            count = 2,
                            selected = forThisBook,
                            onClick = { forThisBook = true },
                            label = { Text(stringResource(R.string.textfix_scope_book)) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.textfix_dialog_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { save("") }, enabled = cleanFind.isNotEmpty()) {
                    Text(
                        stringResource(R.string.textfix_remove_it),
                        color = if (cleanFind.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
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
