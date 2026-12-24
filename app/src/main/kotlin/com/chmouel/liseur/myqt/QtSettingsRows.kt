package com.chmouel.liseur.myqt

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.bilingualcolors.BilingualColorRows
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.settings.InfoButton
import com.chmouel.liseur.ui.settings.SwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class QtImportError { READ, EMPTY, TOO_LARGE }

private sealed interface QtImportStatus {
    data class Imported(val kind: QtOverrideKind, val count: Int) : QtImportStatus
    data class Failed(val error: QtImportError) : QtImportStatus
}

@Composable
internal fun QtSettingsRows(service: QtTranslationService) {
    val mode by service.preferences.mode.collectAsState()
    val style by service.preferences.style.collectAsState()
    val useExtendedNames by service.preferences.useExtendedNames.collectAsState()
    val dropParticles by service.preferences.dropParticles.collectAsState()
    val bilingual by service.preferences.bilingual.collectAsState()
    val italicDialogue by service.preferences.italicDialogue.collectAsState()
    val overrideRevision by service.preferences.overrideRevision.collectAsState()

    val overrideCounts by produceState(emptyMap<QtOverrideKind, Int>(), service, overrideRevision) {
        value = withContext(Dispatchers.IO) {
            QtOverrideKind.entries.associateWith { kind -> service.store.overrideCount(kind) }
        }
    }

    val scope = rememberCoroutineScope()
    var pendingKindName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingClearName by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingClear = pendingClearName?.let { name -> runCatching { QtOverrideKind.valueOf(name) }.getOrNull() }
    var importStatus by remember { mutableStateOf<QtImportStatus?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pendingKindName?.let { name ->
            runCatching { QtOverrideKind.valueOf(name) }.getOrNull()
        }
        pendingKindName = null
        if (uri == null || kind == null) return@rememberLauncherForActivityResult
        scope.launch {
            importStatus = try {
                val count = service.importOverride(kind, uri)
                QtImportStatus.Imported(kind, count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: QtOverrideTooLargeException) {
                QtImportStatus.Failed(QtImportError.TOO_LARGE)
            } catch (_: QtOverrideEmptyException) {
                QtImportStatus.Failed(QtImportError.EMPTY)
            } catch (_: Throwable) {
                QtImportStatus.Failed(QtImportError.READ)
            }
        }
    }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.myqt_mode),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            InfoButton(
                title = stringResource(R.string.myqt_mode),
                body = stringResource(R.string.myqt_mode_help),
            )
        }
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            Segment(
                index = 0,
                count = 2,
                selected = mode == QtMode.VIETPHRASE,
                onClick = { service.preferences.setMode(QtMode.VIETPHRASE) },
            ) {
                Text(stringResource(R.string.myqt_mode_vietphrase))
            }
            Segment(
                index = 1,
                count = 2,
                selected = mode == QtMode.HAN_VIET,
                onClick = { service.preferences.setMode(QtMode.HAN_VIET) },
            ) {
                Text(stringResource(R.string.myqt_mode_hanviet))
            }
        }

        if (mode == QtMode.VIETPHRASE) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.myqt_style),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                InfoButton(
                    title = stringResource(R.string.myqt_style),
                    body = stringResource(R.string.myqt_style_help),
                )
            }
            SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                Segment(
                    index = 0,
                    count = 2,
                    selected = style == QtStyle.CLASSIC,
                    onClick = { service.preferences.setStyle(QtStyle.CLASSIC) },
                ) {
                    Text(stringResource(R.string.myqt_style_classic))
                }
                Segment(
                    index = 1,
                    count = 2,
                    selected = style == QtStyle.MODERN,
                    onClick = { service.preferences.setStyle(QtStyle.MODERN) },
                ) {
                    Text(stringResource(R.string.myqt_style_modern))
                }
            }

            SwitchRow(
                title = stringResource(R.string.myqt_extended_names),
                subtitle = stringResource(R.string.myqt_extended_names_detail),
                checked = useExtendedNames,
                onCheckedChange = service.preferences::setUseExtendedNames,
            )
            SwitchRow(
                title = stringResource(R.string.myqt_drop_particles),
                subtitle = stringResource(R.string.myqt_drop_particles_detail),
                checked = dropParticles,
                onCheckedChange = service.preferences::setDropParticles,
            )
        }

        SwitchRow(
            title = stringResource(R.string.myqt_bilingual),
            subtitle = stringResource(R.string.myqt_bilingual_detail),
            checked = bilingual,
            onCheckedChange = service.preferences::setBilingual,
        )
        // Fork hook (MY_CHANGES.md, bilingual-colors): shared original/translation colors under bilingual.
        if (bilingual) BilingualColorRows()
        SwitchRow(
            title = stringResource(R.string.myqt_italic),
            subtitle = stringResource(R.string.myqt_italic_detail),
            checked = italicDialogue,
            onCheckedChange = service.preferences::setItalicDialogue,
        )

        Text(
            text = stringResource(R.string.myqt_overrides_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        Text(
            text = stringResource(R.string.myqt_overrides_detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Text(
            text = stringResource(R.string.myqt_override_format_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )

        QtOverrideKind.entries.forEach { kind ->
            val count = overrideCounts[kind] ?: 0
            QtOverrideRow(
                kind = kind,
                count = count,
                onImport = {
                    pendingKindName = kind.name
                    val launched = runCatching {
                        picker.launch(arrayOf("text/plain", "text/*"))
                    }.isSuccess
                    if (!launched) {
                        pendingKindName = null
                        importStatus = QtImportStatus.Failed(QtImportError.READ)
                    }
                },
                onClear = { pendingClearName = kind.name },
            )
        }

        pendingClear?.let { kind ->
            val count = overrideCounts[kind] ?: 0
            AlertDialog(
                onDismissRequest = { pendingClearName = null },
                title = {
                    Text(
                        stringResource(
                            R.string.myqt_override_clear_title,
                            stringResource(overrideKindLabelRes(kind)),
                        ),
                    )
                },
                text = { Text(stringResource(R.string.myqt_override_clear_body, count)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingClearName = null
                            scope.launch {
                                service.clearOverride(kind)
                                if (importStatus is QtImportStatus.Imported &&
                                    (importStatus as QtImportStatus.Imported).kind == kind
                                ) {
                                    importStatus = null
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingClearName = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }

        when (val status = importStatus) {
            is QtImportStatus.Imported -> Text(
                text = stringResource(
                    R.string.myqt_override_imported,
                    stringResource(overrideKindLabelRes(status.kind)),
                    status.count,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp),
            )
            is QtImportStatus.Failed -> Text(
                text = stringResource(
                    when (status.error) {
                        QtImportError.READ -> R.string.myqt_override_import_failed
                        QtImportError.EMPTY -> R.string.myqt_override_import_empty
                        QtImportError.TOO_LARGE -> R.string.myqt_override_import_oversize
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp),
            )
            null -> Unit
        }

        val meta = service.store.meta
        if (meta.vietPhraseCount > 0) {
            Text(
                text = stringResource(
                    R.string.myqt_dict_summary,
                    meta.vietPhraseCount,
                    meta.namesCoreCount + meta.namesExtCount,
                    meta.luatNhanCount + meta.rulesNumberCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun QtOverrideRow(
    kind: QtOverrideKind,
    count: Int,
    onImport: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(overrideKindLabelRes(kind)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(overrideKindDescRes(kind)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (count > 0) {
                    stringResource(R.string.myqt_override_count, count)
                } else {
                    stringResource(R.string.myqt_override_empty)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = onImport) {
            Icon(
                Icons.Outlined.UploadFile,
                contentDescription = null,
                modifier = Modifier.padding(end = 6.dp),
            )
            Text(stringResource(R.string.myqt_override_import))
        }
        if (count > 0) {
            IconButton(onClick = onClear) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.myqt_override_clear),
                )
            }
        }
    }
}

private fun overrideKindLabelRes(kind: QtOverrideKind): Int = when (kind) {
    QtOverrideKind.NAMES -> R.string.myqt_override_names
    QtOverrideKind.VIETPHRASE -> R.string.myqt_override_vietphrase
    QtOverrideKind.LUAT_NHAN -> R.string.myqt_override_luatnhan
}

private fun overrideKindDescRes(kind: QtOverrideKind): Int = when (kind) {
    QtOverrideKind.NAMES -> R.string.myqt_override_names_desc
    QtOverrideKind.VIETPHRASE -> R.string.myqt_override_vietphrase_desc
    QtOverrideKind.LUAT_NHAN -> R.string.myqt_override_luatnhan_desc
}
