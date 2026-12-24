package com.chmouel.liseur.mymoxhimt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import com.chmouel.liseur.bilingualcolors.BilingualColorRows
import com.chmouel.liseur.ui.settings.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** Approximate download size of [set] in MB, from the pinned file list. */
internal fun moxhiApproxSizeMb(set: MoxhiModelSet): Int =
    (MoxhiModelFiles.filesFor(set).sumOf { it.size } / 1_000_000L).toInt().coerceAtLeast(1)

/** Credit line matching the chosen model set. */
private fun moxhiCreditRes(set: MoxhiModelSet): Int = when (set) {
    MoxhiModelSet.MOXHI60, MoxhiModelSet.MOXHI30 -> R.string.moxhi_credit
    MoxhiModelSet.HACHIMI30 -> R.string.moxhi_credit_hachimi30
    MoxhiModelSet.HACHIMI60 -> R.string.moxhi_credit_hachimi60
}

/** The model's rows on the Translation settings page: the model picker, download, updates, the switches. */
@Composable
internal fun MoxhiSettingsRows(service: MoxhiTranslationService) {
    val set by service.selected.collectAsState()
    val diskRevision by service.diskRevision.collectAsState()
    val downloaded by service.configured.collectAsState(initial = false)
    val downloadedSizes by produceState<Map<MoxhiModelSet, Int>>(emptyMap(), service, diskRevision) {
        value = withContext(Dispatchers.IO) {
            MoxhiModelSet.entries.mapNotNull { candidate ->
                val store = service.storeFor(candidate)
                if (store.isDownloaded()) {
                    candidate to (store.downloadedBytes() / 1_000_000L).toInt().coerceAtLeast(1)
                } else {
                    null
                }
            }.toMap()
        }
    }
    val bilingual by service.bilingual.collectAsState()
    val simplifyReading by service.preferences.simplifyReading.collectAsState()
    val italicDialogue by service.preferences.italicDialogue.collectAsState()
    val contextWindow by service.preferences.contextWindow.collectAsState()
    val scope = rememberCoroutineScope()
    var updateState by remember(set) { mutableStateOf<MoxhiUpdateCheckState>(MoxhiUpdateCheckState.Idle) }
    var benchmarking by rememberSaveable(set) { mutableStateOf(false) }
    var confirmDeleteName by rememberSaveable(set) { mutableStateOf<String?>(null) }
    val confirmDelete = confirmDeleteName?.let { name -> MoxhiModelSet.entries.firstOrNull { it.name == name } }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        // Fork-only model picker: which downloadable set translates now.
        // A dropdown rather than a segmented row: four brand names do not
        // fit side by side once translations are considered.
        var menuOpen by rememberSaveable { mutableStateOf(false) }
        var pendingSwitchName by rememberSaveable { mutableStateOf<String?>(null) }
        val pendingSwitch = pendingSwitchName?.let { name -> MoxhiModelSet.entries.firstOrNull { it.name == name } }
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
                        val sizeMb = downloadedSizes[option]
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(stringResource(moxhiBrandRes(option)))
                                    if (sizeMb != null) {
                                        Text(
                                            text = stringResource(R.string.moxhi_downloaded_size, sizeMb),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                menuOpen = false
                                if (option != set) {
                                    if (downloadedSizes.isEmpty()) {
                                        service.switchModelAsync(option)
                                    } else {
                                        pendingSwitchName = option.name
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        // Fork: switching models re-translates, so the reader says it on purpose, not by accident.
        pendingSwitch?.let { wanted ->
            AlertDialog(
                onDismissRequest = { pendingSwitchName = null },
                title = { Text(stringResource(R.string.moxhi_switch_title)) },
                text = { Text(stringResource(R.string.moxhi_switch_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingSwitchName = null
                            service.switchModelAsync(wanted)
                        },
                    ) {
                        Text(stringResource(R.string.moxhi_switch_confirm))
                    }
                },
                dismissButton = { TextButton(onClick = { pendingSwitchName = null }) { Text(stringResource(R.string.cancel)) } },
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
        LaunchedEffect(downloaded) {
            if (downloaded) updateState = MoxhiUpdateCheckState.Idle
        }
        if (!downloaded) {
            key(set) {
                MoxhiDownloadControls(service)
            }
        }
        if (downloaded) {
            Row {
                TextButton(
                    enabled = updateState != MoxhiUpdateCheckState.Checking,
                    onClick = {
                        scope.launch {
                            updateState = MoxhiUpdateCheckState.Checking
                            val available = withContext(Dispatchers.IO) { service.updateAvailable() }
                            updateState = when (available) {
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
                    onClick = { confirmDeleteName = set.name },
                ) {
                    Text(stringResource(R.string.moxhi_delete))
                }
            }
            // Its own row: three buttons side by side do not survive translated
            // labels at a large font scale.
            TextButton(onClick = { benchmarking = true }) {
                Text(stringResource(R.string.moxhi_benchmark))
            }
            Text(
                text = stringResource(R.string.moxhi_benchmark_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
        val otherDownloaded = downloadedSizes.entries.filter { it.key != set }
        if (otherDownloaded.isNotEmpty()) {
            otherDownloaded.forEach { (otherSet, sizeMb) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${stringResource(moxhiBrandRes(otherSet))} · ${stringResource(R.string.moxhi_downloaded_size, sizeMb)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { confirmDeleteName = otherSet.name }) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.moxhi_delete),
                        )
                    }
                }
            }
        }
        confirmDelete?.let { targetSet ->
            val targetSize = downloadedSizes[targetSet]
            AlertDialog(
                onDismissRequest = { confirmDeleteName = null },
                title = { Text(stringResource(R.string.moxhi_delete)) },
                text = {
                    Text(
                        if (targetSize != null) {
                            stringResource(
                                R.string.moxhi_delete_confirm_with_size,
                                stringResource(moxhiBrandRes(targetSet)),
                                targetSize,
                            )
                        } else {
                            stringResource(R.string.moxhi_delete_confirm, stringResource(moxhiBrandRes(targetSet)))
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDeleteName = null
                            if (targetSet == set) updateState = MoxhiUpdateCheckState.Idle
                            service.deleteModelAsync(targetSet)
                        },
                    ) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDeleteName = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
        SwitchRow(
            title = stringResource(R.string.moxhi_bilingual),
            subtitle = stringResource(R.string.moxhi_bilingual_detail),
            checked = bilingual,
            onCheckedChange = service.preferences::setBilingual,
        )
        // Fork hook (MY_CHANGES.md, bilingual-colors): shared original/translation colors under bilingual.
        if (bilingual) BilingualColorRows()
        SwitchRow(
            title = stringResource(R.string.moxhi_simplify),
            subtitle = stringResource(R.string.moxhi_simplify_detail),
            checked = simplifyReading,
            onCheckedChange = service.preferences::setSimplifyReading,
        )
        SwitchRow(
            title = stringResource(R.string.moxhi_italic),
            subtitle = stringResource(R.string.moxhi_italic_detail),
            checked = italicDialogue,
            onCheckedChange = service.preferences::setItalicDialogue,
        )
        SwitchRow(
            title = stringResource(R.string.moxhi_context),
            subtitle = stringResource(R.string.moxhi_context_detail),
            checked = contextWindow,
            onCheckedChange = service.preferences::setContextWindow,
        )
        MoxhiTermsSection(service, downloaded)
        Text(
            text = stringResource(moxhiCreditRes(set)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class MoxhiUpdateCheckState { Idle, Checking, Available, UpToDate, Failed }

/** The sheet's download offer, with progress while the model arrives. */
@Composable
internal fun MoxhiDownloadDialog(service: MoxhiTranslationService, onReady: () -> Unit, onDismiss: () -> Unit) {
    val downloaded by service.configured.collectAsState(initial = null)
    val set by service.selected.collectAsState()
    val downloadState by service.downloadState.collectAsState()
    val runningThisSet = (downloadState as? MoxhiDownloadState.Running)?.set == set
    var wasNotDownloaded by remember { mutableStateOf(false) }
    LaunchedEffect(downloaded) {
        if (downloaded == false) {
            wasNotDownloaded = true
        } else if (downloaded == true && wasNotDownloaded) {
            wasNotDownloaded = false
            onReady()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.moxhi_download)) },
        text = {
            Column {
                when (downloaded) {
                    null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    true -> Text(stringResource(R.string.moxhi_downloaded))
                    false -> {
                        Text(stringResource(R.string.moxhi_not_downloaded))
                        MoxhiDownloadControls(service)
                    }
                }
            }
        },
        confirmButton = {
            when {
                downloaded == true -> TextButton(onClick = onReady) {
                    Text(stringResource(android.R.string.ok))
                }
                runningThisSet -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.moxhi_hide_download))
                }
                else -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            }
        },
        // While downloading, the Cancel button inside MoxhiDownloadControls is the only one:
        // a dismissButton with the same label showed two "Cancel download" buttons.
        dismissButton = null,
    )
}

/**
 * One download run for the chosen model set: a button, then progress in MB
 * observed from [MoxhiTranslationService.downloadState] so leaving the screen
 * or switching apps never cancels the transfer.
 */
@Composable
private fun MoxhiDownloadControls(service: MoxhiTranslationService) {
    val set by service.selected.collectAsState()
    val downloadState by service.downloadState.collectAsState()
    val running = downloadState as? MoxhiDownloadState.Running
    val runningThisSet = running?.takeIf { it.set == set }
    val failedThisSet = (downloadState as? MoxhiDownloadState.Failed)?.takeIf { it.set == set }
    if (runningThisSet != null) {
        val progress = if (runningThisSet.totalBytes > 0L) {
            (runningThisSet.downloadedBytes.toFloat() / runningThisSet.totalBytes).coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        val downloadedMb = runningThisSet.downloadedBytes / 1_000_000L
        val statusText = if (runningThisSet.totalBytes > 0L) {
            val totalMb = (runningThisSet.totalBytes / 1_000_000L).coerceAtLeast(1L)
            val percent = (runningThisSet.downloadedBytes * 100L / runningThisSet.totalBytes).toInt().coerceIn(0, 100)
            stringResource(R.string.moxhi_downloading_progress, downloadedMb, totalMb, percent)
        } else {
            stringResource(R.string.moxhi_downloading, downloadedMb)
        }
        Text(statusText, modifier = Modifier.padding(top = 6.dp))
        TextButton(onClick = { service.cancelDownload() }) {
            Text(stringResource(R.string.moxhi_cancel_download))
        }
    } else {
        if (running != null) {
            Text(
                text = stringResource(R.string.moxhi_downloading_other, stringResource(moxhiBrandRes(running.set))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = { service.cancelDownload() }) {
                Text(stringResource(R.string.moxhi_cancel_download))
            }
        }
        Button(
            enabled = running == null,
            onClick = { service.startDownload(set) },
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Text(stringResource(R.string.moxhi_download_size, moxhiApproxSizeMb(set)))
        }
    }
    if (failedThisSet != null) {
        MoxhiDownloadError(if (failedThisSet.integrity) R.string.moxhi_checksum_failed else R.string.moxhi_failed)
    }
}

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
    var adding by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var wanted by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var learnFailed by remember { mutableStateOf(false) }
    var learnJob by remember { mutableStateOf<Job?>(null) }
    var pendingRemove by remember { mutableStateOf<MoxhiTerm?>(null) }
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
                TextButton(onClick = { pendingRemove = term }) {
                    Text(stringResource(R.string.remove))
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    pendingRemove?.let { term ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.moxhi_term_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.moxhi_term_delete_body,
                        term.wanted,
                        term.source,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        service.preferences.removeTerm(term)
                        pendingRemove = null
                    },
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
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
            text = stringResource(R.string.moxhi_term_requires_model),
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
                    Text(
                        text = stringResource(R.string.moxhi_term_add_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (busy) {
                        LinearProgressIndicator(modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
                    }
                    if (learnFailed) {
                        Text(
                            text = stringResource(R.string.moxhi_term_learn_failed),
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
                        learnJob = scope.launch {
                            val myJob = currentCoroutineContext()[Job]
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
                                if (learnJob === myJob) {
                                    busy = false
                                    learnJob = null
                                }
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
