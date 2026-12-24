package com.chmouel.liseur.mywebnovel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import kotlinx.coroutines.launch

@Composable
internal fun EditSourceUrlDialog(
    source: WebNovelSource,
    webNovel: WebNovel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val currentEffective = remember(source.id) { webNovel.effectiveBaseUrl(source) }
    var urlInput by rememberSaveable(source.id) { mutableStateOf(currentEffective) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testError by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var invalidUrlError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webnovel_edit_source_title, source.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.webnovel_default_url_hint, source.defaultBaseUrl),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        invalidUrlError = false
                        testResult = null
                    },
                    label = { Text(stringResource(R.string.webnovel_source_url_label)) },
                    singleLine = true,
                    isError = invalidUrlError,
                    supportingText = if (invalidUrlError) {
                        { Text(stringResource(R.string.webnovel_invalid_url)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            val normalized = normalizeBaseUrl(urlInput)
                            if (normalized == null) {
                                invalidUrlError = true
                                return@OutlinedButton
                            }
                            testing = true
                            testResult = null
                            testError = false
                            scope.launch {
                                val res = webNovel.http.ping(normalized)
                                testing = false
                                res.onSuccess { code ->
                                    testError = false
                                    testResult = resources.getString(R.string.webnovel_ping_ok, code)
                                }.onFailure { err ->
                                    testError = true
                                    testResult = resources.getString(
                                        R.string.webnovel_ping_fail,
                                        err.message ?: "Error",
                                    )
                                }
                            }
                        },
                    ) {
                        if (testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.webnovel_test_connection))
                    }
                    TextButton(
                        onClick = {
                            urlInput = source.defaultBaseUrl
                            invalidUrlError = false
                            testResult = null
                        },
                    ) {
                        Text(stringResource(R.string.webnovel_restore_default))
                    }
                }
                testResult?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!webNovel.prefs.setCustomBaseUrl(source, urlInput)) {
                        invalidUrlError = true
                        return@Button
                    }
                    onSaved()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
    )
}

@Composable
internal fun PasteLinkDialog(
    webNovel: WebNovel,
    onDismiss: () -> Unit,
    onMatched: (WebNovelSource, String) -> Unit,
) {
    var linkInput by rememberSaveable { mutableStateOf("") }
    var noMatchError by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webnovel_paste_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.webnovel_paste_link_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = linkInput,
                    onValueChange = {
                        linkInput = it
                        noMatchError = false
                    },
                    label = { Text(stringResource(R.string.webnovel_book_url_label)) },
                    singleLine = true,
                    isError = noMatchError,
                    supportingText = if (noMatchError) {
                        { Text(stringResource(R.string.webnovel_paste_link_no_match)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val match = WebNovelSourceRegistry.matchUrl(linkInput) { src ->
                        webNovel.effectiveBaseUrl(src)
                    }
                    if (match == null) {
                        noMatchError = true
                    } else {
                        onDismiss()
                        onMatched(match.source, match.bookPath)
                    }
                },
            ) {
                Text(stringResource(R.string.webnovel_open_book))
            }
        },
    )
}

@Composable
internal fun ConfirmResetSourcesDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webnovel_reset_sources_title)) },
        text = { Text(stringResource(R.string.webnovel_reset_sources_body)) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(R.string.webnovel_reset_confirm))
            }
        },
    )
}

@Composable
internal fun ConfirmClearCacheDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(R.string.webnovel_clear_confirm))
            }
        },
    )
}

@Composable
internal fun DownloadRangeDialog(
    totalChapters: Int,
    downloadedCount: Int,
    firstUndownloadedIndex: Int,
    webNovel: WebNovel,
    onDismiss: () -> Unit,
    onStartRange: (IntRange) -> Unit,
) {
    val offlineDelay by webNovel.prefs.offlineDelaySeconds.collectAsState()
    val smartThrottle by webNovel.prefs.offlineSmartThrottle.collectAsState()
    val defaultFrom = (firstUndownloadedIndex + 1).coerceIn(1, maxOf(1, totalChapters))
    var fromText by rememberSaveable(totalChapters, firstUndownloadedIndex) { mutableStateOf(defaultFrom.toString()) }
    var toText by rememberSaveable(totalChapters, firstUndownloadedIndex) {
        mutableStateOf(totalChapters.coerceAtLeast(1).toString())
    }
    var rangeError by remember { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webnovel_download_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.webnovel_download_summary,
                        totalChapters,
                        downloadedCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val nextEnd = (firstUndownloadedIndex + 50).coerceAtMost(totalChapters)
                if (firstUndownloadedIndex < totalChapters) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onStartRange(firstUndownloadedIndex until nextEnd)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val count = nextEnd - firstUndownloadedIndex
                        Text(
                            stringResource(
                                R.string.webnovel_download_next_n,
                                count,
                                firstUndownloadedIndex + 1,
                                nextEnd,
                            ),
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        if (totalChapters > 0) onStartRange(0 until totalChapters)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.webnovel_download_all, totalChapters))
                }
                Text(
                    text = stringResource(R.string.webnovel_download_custom_range),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = fromText,
                        onValueChange = {
                            fromText = it.filter(Char::isDigit)
                            rangeError = false
                        },
                        label = { Text(stringResource(R.string.webnovel_range_from)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = toText,
                        onValueChange = {
                            toText = it.filter(Char::isDigit)
                            rangeError = false
                        },
                        label = { Text(stringResource(R.string.webnovel_range_to)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rangeError) {
                    Text(
                        text = stringResource(R.string.webnovel_range_invalid, totalChapters),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Icon(
                        imageVector = if (showAdvanced) {
                            Icons.Outlined.ExpandLess
                        } else {
                            Icons.Outlined.ExpandMore
                        },
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.webnovel_download_advanced))
                }
                if (showAdvanced) {
                    StepperSettingRow(
                        label = stringResource(R.string.webnovel_offline_delay_label, offlineDelay),
                        value = offlineDelay,
                        range = 0..WebNovelPreferences.MAX_DELAY_SEC,
                        onValueChange = webNovel.prefs::setOfflineDelaySeconds,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.webnovel_smart_throttle_title),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.webnovel_smart_throttle_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = smartThrottle,
                            onCheckedChange = webNovel.prefs::setOfflineSmartThrottle,
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val from = fromText.toIntOrNull()
                    val to = toText.toIntOrNull()
                    if (from == null || to == null || from < 1 || to < from || to > totalChapters) {
                        rangeError = true
                        return@Button
                    }
                    onDismiss()
                    onStartRange((from - 1)..(to - 1))
                },
            ) {
                Text(stringResource(R.string.webnovel_download_start_range))
            }
        },
    )
}

@Composable
internal fun StepperSettingRow(
    label: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
) {
    var localValue by remember(value) { mutableIntStateOf(value) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            enabled = localValue > range.first,
            onClick = {
                val next = (localValue - 1).coerceIn(range)
                localValue = next
                onValueChange(next)
            },
        ) {
            Text("-")
        }
        OutlinedButton(
            enabled = localValue < range.last,
            onClick = {
                val next = (localValue + 1).coerceIn(range)
                localValue = next
                onValueChange(next)
            },
        ) {
            Text("+")
        }
    }
}
