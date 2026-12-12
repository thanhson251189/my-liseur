package com.chmouel.liseur.mymoxhimt

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The model's rows on the Translation settings page: download, updates, the bilingual switch. */
@Composable
internal fun MoxhiSettingsRows(service: MoxhiTranslationService) {
    val downloaded by service.configured.collectAsState(initial = false)
    val bilingual by service.bilingual.collectAsState()
    val simplifyReading by service.preferences.simplifyReading.collectAsState()
    val italicDialogue by service.preferences.italicDialogue.collectAsState()
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<Boolean?>(null) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(if (downloaded) R.string.moxhi_downloaded else R.string.moxhi_not_downloaded),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        service.deleteModel()
                        updateState = null
                    },
                ) {
                    Text(stringResource(R.string.moxhi_delete))
                }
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

/** One download run: a button, then progress in MB. [onDownloaded] fires once, when the set is whole. */
@Composable
private fun MoxhiDownloadControls(service: MoxhiTranslationService, onDownloaded: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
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
                failed = false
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
                    } catch (_: Exception) {
                        busy = false
                        failed = true
                    }
                }
            },
        ) {
            Text(stringResource(R.string.moxhi_download))
        }
    }
    if (failed) {
        Text(
            text = stringResource(R.string.moxhi_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
