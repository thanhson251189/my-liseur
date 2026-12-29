package com.chmouel.liseur.myenmt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import com.chmouel.liseur.ui.settings.InfoButton
import com.chmouel.liseur.ui.settings.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun enMtPairBrandRes(pair: EnMtPair): Int = when (pair) {
    EnMtPair.ZH_EN -> R.string.myenmt_pair_zh_en_brand
    EnMtPair.VI_EN -> R.string.myenmt_pair_vi_en_brand
}

internal fun enMtPairDetailRes(pair: EnMtPair): Int = when (pair) {
    EnMtPair.ZH_EN -> R.string.myenmt_pair_zh_en_detail
    EnMtPair.VI_EN -> R.string.myenmt_pair_vi_en_detail
}

private enum class EnMtUpdateCheckState { Idle, Checking, Available, UpToDate, Failed }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EnMtSettingsRows(service: EnMtTranslationService) {
    val diskRevision by service.diskRevision.collectAsState()
    val downloadedSizes by produceState<Map<EnMtPair, Int>>(emptyMap(), service, diskRevision) {
        value = withContext(Dispatchers.IO) {
            EnMtPair.entries.mapNotNull { pair ->
                val store = service.storeFor(pair)
                if (store.isDownloaded()) {
                    pair to ((store.downloadedBytes() + 500_000L) / 1_000_000L).toInt().coerceAtLeast(1)
                } else {
                    null
                }
            }.toMap()
        }
    }
    val bilingual by service.bilingual.collectAsState()
    val italicDialogue by service.preferences.italicDialogue.collectAsState()
    val contextWindow by service.preferences.contextWindow.collectAsState()
    val splitLongChinese by service.preferences.splitLongChinese.collectAsState()
    val scope = rememberCoroutineScope()
    val updateStates = remember { mutableStateMapOf<EnMtPair, EnMtUpdateCheckState>() }
    var benchmarking by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteName by rememberSaveable { mutableStateOf<String?>(null) }
    val confirmDelete = confirmDeleteName?.let { name -> EnMtPair.entries.firstOrNull { it.name == name } }
    val anyDownloaded = downloadedSizes.isNotEmpty()

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        EnMtPair.entries.forEach { pair ->
            val sizeMb = downloadedSizes[pair]
            val isDownloaded = sizeMb != null
            val updateState = updateStates[pair] ?: EnMtUpdateCheckState.Idle

            Column(Modifier.padding(bottom = 12.dp)) {
                Text(
                    text = stringResource(enMtPairBrandRes(pair)),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(enMtPairDetailRes(pair)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    text = if (sizeMb != null) {
                        stringResource(R.string.moxhi_downloaded_size, sizeMb)
                    } else {
                        stringResource(R.string.moxhi_not_downloaded)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isDownloaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!isDownloaded) {
                    EnMtDownloadControls(service, pair)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = updateState != EnMtUpdateCheckState.Checking,
                            onClick = {
                                scope.launch {
                                    updateStates[pair] = EnMtUpdateCheckState.Checking
                                    val available = withContext(Dispatchers.IO) { service.updateAvailable(pair) }
                                    updateStates[pair] = when (available) {
                                        true -> EnMtUpdateCheckState.Available
                                        false -> EnMtUpdateCheckState.UpToDate
                                        null -> EnMtUpdateCheckState.Failed
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.moxhi_check_updates))
                        }
                        TextButton(onClick = { confirmDeleteName = pair.name }) {
                            Text(stringResource(R.string.moxhi_delete))
                        }
                    }
                    when (updateState) {
                        EnMtUpdateCheckState.Checking -> LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                        EnMtUpdateCheckState.Available -> Text(
                            stringResource(R.string.moxhi_update_available),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        EnMtUpdateCheckState.UpToDate -> Text(
                            stringResource(R.string.moxhi_up_to_date),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        EnMtUpdateCheckState.Failed -> Text(
                            stringResource(R.string.moxhi_update_check_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        EnMtUpdateCheckState.Idle -> Unit
                    }
                }
            }
        }

        if (anyDownloaded) {
            TextButton(onClick = { benchmarking = true }) {
                Text(stringResource(R.string.moxhi_benchmark))
            }
            Text(
                text = stringResource(R.string.myenmt_benchmark_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (benchmarking) {
                EnMtBenchmarkDialog(service) { benchmarking = false }
            }
        }

        confirmDelete?.let { targetPair ->
            val targetSize = downloadedSizes[targetPair]
            AlertDialog(
                onDismissRequest = { confirmDeleteName = null },
                title = { Text(stringResource(R.string.moxhi_delete)) },
                text = {
                    Text(
                        if (targetSize != null) {
                            stringResource(
                                R.string.moxhi_delete_confirm_with_size,
                                stringResource(enMtPairBrandRes(targetPair)),
                                targetSize,
                            )
                        } else {
                            stringResource(R.string.moxhi_delete_confirm, stringResource(enMtPairBrandRes(targetPair)))
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDeleteName = null
                            updateStates[targetPair] = EnMtUpdateCheckState.Idle
                            service.deleteModelAsync(targetPair)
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
            subtitle = stringResource(R.string.myenmt_bilingual_detail),
            checked = bilingual,
            onCheckedChange = service.preferences::setBilingual,
        )
        if (bilingual) BilingualColorRows()
        SwitchRow(
            title = stringResource(R.string.moxhi_italic),
            subtitle = stringResource(R.string.moxhi_italic_detail),
            checked = italicDialogue,
            onCheckedChange = service.preferences::setItalicDialogue,
        )
        SwitchRow(
            title = stringResource(R.string.moxhi_context),
            subtitle = stringResource(R.string.myenmt_context_detail),
            checked = contextWindow,
            onCheckedChange = service.preferences::setContextWindow,
            info = {
                InfoButton(
                    title = stringResource(R.string.moxhi_context),
                    body = stringResource(R.string.myenmt_context_help),
                )
            },
        )
        SwitchRow(
            title = stringResource(R.string.myenmt_split_long_zh),
            subtitle = stringResource(R.string.myenmt_split_long_zh_detail),
            checked = splitLongChinese,
            onCheckedChange = service.preferences::setSplitLongChinese,
            info = {
                InfoButton(
                    title = stringResource(R.string.myenmt_split_long_zh),
                    body = stringResource(R.string.myenmt_split_long_zh_help),
                )
            },
        )
        EnMtTermsSection(service, anyDownloaded)
        Text(
            text = stringResource(R.string.myenmt_credit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
internal fun EnMtDownloadDialog(
    service: EnMtTranslationService,
    source: String?,
    onReady: () -> Unit,
    onDismiss: () -> Unit,
) {
    val targetPair = source?.let(EnMtTranslationService::pairForSource)
    val pairsToShow = if (targetPair != null) listOf(targetPair) else EnMtPair.entries
    val diskRevision by service.diskRevision.collectAsState()
    val downloaded by produceState<Boolean?>(null, service, targetPair, diskRevision) {
        value = withContext(Dispatchers.IO) {
            if (targetPair != null) {
                service.storeFor(targetPair).isDownloaded()
            } else {
                service.downloadedPairs().isNotEmpty()
            }
        }
    }
    val downloadState by service.downloadState.collectAsState()
    val runningShown = (downloadState as? EnMtDownloadState.Running)?.pair in pairsToShow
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
        title = { Text(stringResource(R.string.myenmt_download)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (downloaded) {
                    null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    true -> Text(stringResource(R.string.moxhi_downloaded))
                    false -> {
                        Text(stringResource(R.string.moxhi_not_downloaded))
                        pairsToShow.forEach { pair ->
                            Column {
                                Text(
                                    text = stringResource(enMtPairBrandRes(pair)),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                EnMtDownloadControls(service, pair)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                downloaded == true -> TextButton(onClick = onReady) {
                    Text(stringResource(android.R.string.ok))
                }
                runningShown -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.moxhi_hide_download))
                }
                else -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            }
        },
        dismissButton = null,
    )
}

@Composable
private fun EnMtDownloadControls(service: EnMtTranslationService, pair: EnMtPair) {
    val downloadState by service.downloadState.collectAsState()
    val running = downloadState as? EnMtDownloadState.Running
    val runningThisPair = running?.takeIf { it.pair == pair }
    val failedThisPair = (downloadState as? EnMtDownloadState.Failed)?.takeIf { it.pair == pair }

    if (runningThisPair != null) {
        val progress = if (runningThisPair.totalBytes > 0L) {
            (runningThisPair.downloadedBytes.toFloat() / runningThisPair.totalBytes).coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        val statusText = if (runningThisPair.totalBytes > 0L) {
            val totalMb = ((runningThisPair.totalBytes + 500_000L) / 1_000_000L).coerceAtLeast(1L)
            val downloadedMb = ((runningThisPair.downloadedBytes + 500_000L) / 1_000_000L).coerceAtMost(totalMb)
            val percent = (runningThisPair.downloadedBytes * 100L / runningThisPair.totalBytes).toInt().coerceIn(0, 100)
            stringResource(R.string.moxhi_downloading_progress, downloadedMb, totalMb, percent)
        } else {
            val downloadedMb = (runningThisPair.downloadedBytes + 500_000L) / 1_000_000L
            stringResource(R.string.moxhi_downloading, downloadedMb)
        }
        Text(statusText, modifier = Modifier.padding(top = 6.dp))
        TextButton(onClick = { service.cancelDownload() }) {
            Text(stringResource(R.string.moxhi_cancel_download))
        }
    } else {
        if (running != null) {
            Text(
                text = stringResource(R.string.moxhi_downloading_other, stringResource(enMtPairBrandRes(running.pair))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            TextButton(onClick = { service.cancelDownload() }) {
                Text(stringResource(R.string.moxhi_cancel_download))
            }
        }
        Button(
            enabled = running == null,
            onClick = { service.startDownload(pair) },
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Text(stringResource(R.string.moxhi_download_size, EnMtModelFiles.approxSizeMb(pair)))
        }
    }
    if (failedThisPair != null) {
        Text(
            text = stringResource(if (failedThisPair.integrity) R.string.moxhi_checksum_failed else R.string.moxhi_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun EnMtTermsSection(service: EnMtTranslationService, anyDownloaded: Boolean) {
    val terms by service.preferences.terms.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var wanted by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var learnFailed by remember { mutableStateOf(false) }
    var learnJob by remember { mutableStateOf<Job?>(null) }
    var pendingRemove by remember { mutableStateOf<MoxhiTerm?>(null) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.moxhi_terms),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        InfoButton(
            title = stringResource(R.string.moxhi_terms),
            body = stringResource(R.string.myenmt_terms_help),
        )
    }
    Text(
        text = stringResource(R.string.myenmt_terms_detail),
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
                Text(stringResource(R.string.moxhi_term_delete_body, term.wanted, term.source))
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
        enabled = anyDownloaded && !busy,
    ) {
        Text(stringResource(R.string.moxhi_term_add))
    }
    if (!anyDownloaded) {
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
                        label = { Text(stringResource(R.string.myenmt_term_source)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wanted,
                        onValueChange = { wanted = it },
                        label = { Text(stringResource(R.string.myenmt_term_wanted)) },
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
                    enabled = anyDownloaded && !busy && source.isNotBlank() && wanted.isNotBlank(),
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
