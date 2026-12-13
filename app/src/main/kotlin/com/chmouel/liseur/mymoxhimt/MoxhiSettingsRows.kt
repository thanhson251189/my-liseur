package com.chmouel.liseur.mymoxhimt

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Brand label of one model set; brand names are not translated. */
internal fun moxhiBrandRes(set: MoxhiModelSet): Int = when (set) {
    MoxhiModelSet.MOXHI60 -> R.string.moxhi_model_60
    MoxhiModelSet.MOXHI30 -> R.string.moxhi_model_30
    MoxhiModelSet.HACHIMI30 -> R.string.moxhi_model_hachimi
    MoxhiModelSet.HACHIMI60 -> R.string.moxhi_model_hachimi60
}

/** One-line description of what picking [set] means. */
internal fun moxhiDetailRes(set: MoxhiModelSet): Int = when (set) {
    MoxhiModelSet.MOXHI60 -> R.string.moxhi_model_60_detail
    MoxhiModelSet.MOXHI30 -> R.string.moxhi_model_30_detail
    MoxhiModelSet.HACHIMI30 -> R.string.moxhi_model_hachimi_detail
    MoxhiModelSet.HACHIMI60 -> R.string.moxhi_model_hachimi60_detail
}

/** The model's rows on the Translation settings page: the model picker, download, updates, the switches. */
@Composable
internal fun MoxhiSettingsRows(service: MoxhiTranslationService) {
    val set by service.selected.collectAsState()
    val downloaded by service.configured.collectAsState(initial = false)
    val bilingual by service.bilingual.collectAsState()
    val simplifyReading by service.preferences.simplifyReading.collectAsState()
    val italicDialogue by service.preferences.italicDialogue.collectAsState()
    val contextWindow by service.preferences.contextWindow.collectAsState()
    val scope = rememberCoroutineScope()
    var updateState by remember(set) { mutableStateOf<Boolean?>(null) }
    var benchmarking by remember(set) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        // Fork-only model picker: which downloadable set translates now.
        // A dropdown rather than a segmented row: four brand names do not
        // fit side by side once translations are considered.
        var menuOpen by remember { mutableStateOf(false) }
        var pendingSwitch by remember { mutableStateOf<MoxhiModelSet?>(null) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.moxhi_model),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Box {
                OutlinedButton(onClick = { menuOpen = true }) {
                    Text(stringResource(moxhiBrandRes(set)))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MoxhiModelSet.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(moxhiBrandRes(option))) },
                            onClick = {
                                menuOpen = false
                                if (option != set) pendingSwitch = option
                            },
                        )
                    }
                }
            }
        }
        // Fork: switching models re-translates, so the reader says it on purpose, not by accident.
        pendingSwitch?.let { wanted ->
            AlertDialog(
                onDismissRequest = { pendingSwitch = null },
                title = { Text(stringResource(R.string.moxhi_switch_title)) },
                text = { Text(stringResource(R.string.moxhi_switch_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingSwitch = null
                            scope.launch(Dispatchers.IO) { service.switchModel(wanted) }
                        },
                    ) {
                        Text(stringResource(R.string.moxhi_switch_confirm))
                    }
                },
                dismissButton = { TextButton(onClick = { pendingSwitch = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        Text(
            text = stringResource(moxhiDetailRes(set)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            text = stringResource(if (downloaded) R.string.moxhi_downloaded else R.string.moxhi_not_downloaded),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        MoxhiDownloadControls(service) { updateState = null }
        if (downloaded) {
            Row {
                TextButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) { updateState = service.updateAvailable() }
                    },
                ) {
                    Text(stringResource(R.string.moxhi_check_updates))
                }
                TextButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) { service.deleteModel() }
                        updateState = null
                    },
                ) {
                    Text(stringResource(R.string.moxhi_delete))
                }
            }
            // Its own row: three buttons side by side do not survive translated
            // labels at a large font scale.
            TextButton(onClick = { benchmarking = true }) {
                Text(stringResource(R.string.moxhi_benchmark))
            }
            when (updateState) {
                true -> Text(
                    stringResource(R.string.moxhi_update_available),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                false -> Text(
                    stringResource(R.string.moxhi_up_to_date),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                null -> Unit
            }
            if (benchmarking) {
                MoxhiBenchmarkDialog(service) { benchmarking = false }
            }
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.moxhi_bilingual)) },
            supportingContent = { Text(stringResource(R.string.moxhi_bilingual_detail)) },
            trailingContent = {
                Switch(
                    checked = bilingual,
                    onCheckedChange = { service.preferences.setBilingual(it) },
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.moxhi_simplify)) },
            supportingContent = { Text(stringResource(R.string.moxhi_simplify_detail)) },
            trailingContent = {
                Switch(
                    checked = simplifyReading,
                    onCheckedChange = { service.preferences.setSimplifyReading(it) },
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.moxhi_italic)) },
            supportingContent = { Text(stringResource(R.string.moxhi_italic_detail)) },
            trailingContent = {
                Switch(
                    checked = italicDialogue,
                    onCheckedChange = { service.preferences.setItalicDialogue(it) },
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.moxhi_context)) },
            supportingContent = { Text(stringResource(R.string.moxhi_context_detail)) },
            trailingContent = {
                Switch(
                    checked = contextWindow,
                    onCheckedChange = { service.preferences.setContextWindow(it) },
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        MoxhiTermsSection(service)
        Text(
            text = stringResource(R.string.moxhi_credit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The sheet's download offer, with progress while the model arrives. */
@Composable
internal fun MoxhiDownloadDialog(service: MoxhiTranslationService, onReady: () -> Unit, onDismiss: () -> Unit) {
    val downloaded by service.configured.collectAsState(initial = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.moxhi_download)) },
        text = {
            Column {
                Text(stringResource(if (downloaded) R.string.moxhi_downloaded else R.string.moxhi_not_downloaded))
                if (!downloaded) {
                    MoxhiDownloadControls(service) { onReady() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = if (downloaded) onReady else onDismiss) {
                Text(stringResource(if (downloaded) android.R.string.ok else android.R.string.cancel))
            }
        },
    )
}

/**
 * One download run for the chosen model set: a button, then progress in MB.
 * [onDownloaded] fires once, when the set is whole. A file that will not
 * match its pin is reported apart from a network failure: the second says
 * try again, the first says the repo is not what this app was built for.
 */
@Composable
private fun MoxhiDownloadControls(service: MoxhiTranslationService, onDownloaded: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(MoxhiDownloadOutcome.None) }
    var downloadedMb by remember { mutableLongStateOf(0L) }
    var totalMb by remember { mutableLongStateOf(-1L) }
    if (busy) {
        LinearProgressIndicator(
            progress = { if (totalMb > 0) downloadedMb.toFloat() / totalMb else 0f },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.moxhi_downloading, downloadedMb))
    } else {
        Button(
            onClick = {
                busy = true
                failed = MoxhiDownloadOutcome.None
                scope.launch(Dispatchers.IO) {
                    try {
                        service.downloadModel { downloaded, total ->
                            downloadedMb = downloaded / 1_000_000L
                            totalMb = if (total > 0) total / 1_000_000L else -1L
                        }
                        busy = false
                        onDownloaded()
                    } catch (cancelled: CancellationException) {
                        busy = false
                        throw cancelled
                    } catch (_: MoxhiChecksumMismatch) {
                        busy = false
                        failed = MoxhiDownloadOutcome.Integrity
                    } catch (_: Exception) {
                        busy = false
                        failed = MoxhiDownloadOutcome.Network
                    }
                }
            },
        ) {
            Text(stringResource(R.string.moxhi_download))
        }
    }
    when (failed) {
        MoxhiDownloadOutcome.None -> Unit
        MoxhiDownloadOutcome.Integrity -> MoxhiDownloadError(R.string.moxhi_checksum_failed)
        MoxhiDownloadOutcome.Network -> MoxhiDownloadError(R.string.moxhi_failed)
    }
}

/** How a download run ended: only that it did, never the file or the digest. */
private enum class MoxhiDownloadOutcome { None, Network, Integrity }

@Composable
private fun MoxhiDownloadError(text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * The reader's own term list: a name or a word from the book, and how they want it
 * written. Adding one costs a single model run — the app asks the model what it
 * itself writes for that word, so the swap later on targets a form that really
 * appears in the answers rather than one the app guessed (see [MoxhiGlossary]).
 */
@Composable
private fun MoxhiTermsSection(service: MoxhiTranslationService) {
    val terms by service.preferences.terms.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var wanted by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Text(
        text = stringResource(R.string.moxhi_terms),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
    Text(
        text = stringResource(R.string.moxhi_terms_detail),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    terms.forEach { term ->
        ListItem(
            headlineContent = { Text("${term.wanted} ← ${term.source}") },
            supportingContent = term.found.takeIf { it.isNotBlank() && it != term.wanted }
                ?.let { found -> { Text(stringResource(R.string.moxhi_term_found, found)) } },
            trailingContent = {
                TextButton(onClick = { service.preferences.removeTerm(term) }) {
                    Text(stringResource(R.string.remove))
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    TextButton(onClick = { adding = true }, enabled = !busy) {
        Text(stringResource(R.string.moxhi_term_add))
    }
    if (adding) {
        AlertDialog(
            onDismissRequest = { if (!busy) adding = false },
            title = { Text(stringResource(R.string.moxhi_term_add)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = source,
                        onValueChange = { source = it },
                        label = { Text(stringResource(R.string.moxhi_term_source)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wanted,
                        onValueChange = { wanted = it },
                        label = { Text(stringResource(R.string.moxhi_term_wanted)) },
                        singleLine = true,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
                    )
                    if (busy) {
                        LinearProgressIndicator(modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && source.isNotBlank() && wanted.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch(Dispatchers.IO) {
                            service.learnTerm(source, wanted)
                            busy = false
                            adding = false
                            source = ""
                            wanted = ""
                        }
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
