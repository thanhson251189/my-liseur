package com.chmouel.liseur.myhyllm

import android.content.Context
import android.util.Log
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

/** The model's rows on the Translation settings page: download, status, delete. */
@Composable
internal fun HySettingsRows(service: HyTranslationService) {
    val ready by service.configured.collectAsState(initial = false)
    val xianxia by service.preferences.xianxiaStyle.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var downloadedMb by remember { mutableLongStateOf(0L) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(if (ready) R.string.hy_ready else R.string.hy_not_downloaded),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ready) {
            if (busy) {
                LinearProgressIndicator(
                    progress = { (downloadedMb.toFloat() / TOTAL_MB).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.hy_downloading, downloadedMb))
            } else {
                Button(
                    onClick = {
                        busy = true
                        failed = false
                        downloadedMb = 0L
                        scope.launch(Dispatchers.IO) {
                            try {
                                service.downloadAll { done, _ -> downloadedMb = done / 1_000_000L }
                                busy = false
                            } catch (cancelled: CancellationException) {
                                busy = false
                                throw cancelled
                            } catch (error: Exception) {
                                Log.e("liseur-hy", "download failed", error)
                                busy = false
                                failed = true
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.hy_download))
                }
            }
            if (failed) {
                Text(
                    text = stringResource(R.string.hy_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (ready) {
            Row {
                TextButton(
                    onClick = { scope.launch(Dispatchers.IO) { service.stopEngine() } },
                ) {
                    Text(stringResource(R.string.hy_stop))
                }
                TextButton(
                    onClick = { scope.launch(Dispatchers.IO) { service.deleteFiles() } },
                ) {
                    Text(stringResource(R.string.hy_delete))
                }
            }
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.hy_style)) },
            supportingContent = { Text(stringResource(R.string.hy_style_detail)) },
            trailingContent = {
                Switch(
                    checked = xianxia,
                    onCheckedChange = { service.preferences.setXianxiaStyle(it) },
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        Text(
            text = stringResource(R.string.hy_license),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The sheet's download offer before the first translation. */
@Composable
internal fun HyDownloadDialog(service: HyTranslationService, onReady: () -> Unit, onDismiss: () -> Unit) {
    val ready by service.configured.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var downloadedMb by remember { mutableLongStateOf(0L) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hy_download)) },
        text = {
            Column {
                Text(stringResource(if (ready) R.string.hy_ready else R.string.hy_not_downloaded))
                if (!ready) {
                    if (busy) {
                        LinearProgressIndicator(
                            progress = { (downloadedMb.toFloat() / TOTAL_MB).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(stringResource(R.string.hy_downloading, downloadedMb))
                    } else {
                        Button(
                            onClick = {
                                busy = true
                                failed = false
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        service.downloadAll { done, _ -> downloadedMb = done / 1_000_000L }
                                        busy = false
                                        onReady()
                                    } catch (cancelled: CancellationException) {
                                        busy = false
                                        throw cancelled
                                    } catch (error: Exception) {
                                        Log.e("liseur-hy", "download failed", error)
                                        busy = false
                                        failed = true
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.hy_download))
                        }
                    }
                    if (failed) {
                        Text(stringResource(R.string.hy_failed), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = if (ready) onReady else onDismiss) {
                Text(stringResource(if (ready) android.R.string.ok else android.R.string.cancel))
            }
        },
    )
}

/** The model download, in MB, for the progress fraction. */
private const val TOTAL_MB = HyFiles.MODEL_SIZE / 1_000_000L
