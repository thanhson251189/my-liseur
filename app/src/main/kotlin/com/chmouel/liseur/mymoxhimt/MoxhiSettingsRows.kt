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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    var updateState by remember(set) { mutableStateOf<MoxhiUpdateCheckState>(MoxhiUpdateCheckState.Idle) }
    var benchmarking by rememberSaveable(set) { mutableStateOf(false) }
    var confirmDelete by remember(set) { mutableStateOf(false) }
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
                            service.switchModelAsync(wanted)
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
        if (!downloaded) {
            key(set) {
                MoxhiDownloadControls(service) { updateState = MoxhiUpdateCheckState.Idle }
            }
        }
        if (downloaded) {
            Row {
                TextButton(
                    enabled = updateState != MoxhiUpdateCheckState.Checking,
                    onClick = {
                        updateState = MoxhiUpdateCheckState.Checking
                        scope.launch(Dispatchers.IO) {
                            updateState = when (service.updateAvailable()) {
                                true -> MoxhiUpdateCheckState.Available
                                false -> MoxhiUpdateCheckState.UpToDate
                                null -> MoxhiUpdateCheckState.Failed
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.moxhi_check_updates))
                }
                TextButton(
                    onClick = { confirmDelete = true },
                ) {
                    Text(stringResource(R.string.moxhi_delete))
                }
            }
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text(stringResource(R.string.moxhi_delete)) },
                    text = { Text(stringResource(moxhiBrandRes(set))) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmDelete = false
                                updateState = MoxhiUpdateCheckState.Idle
                                service.deleteModelAsync()
                            },
                        ) {
                            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDelete = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    },
                )
            }
            // Its own row: three buttons side by side do not survive translated
            // labels at a large font scale.
            TextButton(onClick = { benchmarking = true }) {
                Text(stringResource(R.string.moxhi_benchmark))
            }
            when (updateState) {
                MoxhiUpdateCheckState.Checking -> LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
                MoxhiUpdateCheckState.Available -> Text(
                    stringResource(R.string.moxhi_update_available),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MoxhiUpdateCheckState.UpToDate -> Text(
                    stringResource(R.string.moxhi_up_to_date),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MoxhiUpdateCheckState.Failed -> Text(
                    stringResource(R.string.moxhi_update_check_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                MoxhiUpdateCheckState.Idle -> Unit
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
        MoxhiTermsSection(service, downloaded)
        Text(
            text = stringResource(R.string.moxhi_credit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class MoxhiUpdateCheckState { Idle, Checking, Available, UpToDate, Failed }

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
private fun MoxhiTermsSection(service: MoxhiTranslationService, downloaded: Boolean) {
    val terms by service.preferences.terms.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var wanted by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var learnFailed by remember { mutableStateOf(false) }
    var learnJob by remember { mutableStateOf<Job?>(null) }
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
    TextButton(
        onClick = {
            learnFailed = false
            adding = true
        },
        enabled = downloaded && !busy,
    ) {
        Text(stringResource(R.string.moxhi_term_add))
    }
    if (!downloaded) {
        Text(
            text = stringResource(R.string.moxhi_not_downloaded),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (adding) {
        val cancelAdding = {
            learnJob?.cancel()
            learnJob = null
            busy = false
            learnFailed = false
            adding = false
        }
        AlertDialog(
            onDismissRequest = cancelAdding,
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
                    if (learnFailed) {
                        Text(
                            text = stringResource(R.string.moxhi_compare_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = downloaded && !busy && source.isNotBlank() && wanted.isNotBlank(),
                    onClick = {
                        busy = true
                        learnFailed = false
                        learnJob = scope.launch(Dispatchers.IO) {
                            try {
                                val added = service.learnTerm(source, wanted)
                                if (added) {
                                    adding = false
                                    source = ""
                                    wanted = ""
                                } else {
                                    learnFailed = true
                                }
                            } finally {
                                busy = false
                                learnJob = null
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton(onClick = cancelAdding) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
