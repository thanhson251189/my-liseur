package com.chmouel.liseur.myupdate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.settings.ConnectionRow
import com.chmouel.liseur.ui.settings.RowDivider

/**
 * The Settings → About row for this fork's self-update: the current fork
 * version normally, the new tag once a check has found one. Tapping it
 * asks GitHub right away; the daily automatic check needs no tap at all.
 */
@Composable
internal fun MyUpdateSettingsRow() {
    val context = LocalContext.current
    val controller = remember(context) { MyUpdateController.get(context) }
    if (!controller.enabled) return
    val state by controller.state.collectAsStateWithLifecycle()
    val (subtitle, isError) = when (val current = state) {
        is MyUpdateState.Available ->
            stringResource(R.string.myupdate_subtitle_new, current.release.tag) to false

        is MyUpdateState.Checking ->
            stringResource(R.string.myupdate_checking) to false

        is MyUpdateState.Downloading ->
            if (current.percent >= 0) {
                stringResource(R.string.myupdate_downloading, current.percent)
            } else {
                stringResource(R.string.myupdate_downloading_unknown)
            } to false

        is MyUpdateState.ReadyToInstall ->
            stringResource(R.string.myupdate_subtitle_ready) to false

        is MyUpdateState.Failed ->
            stringResource(
                when (current.kind) {
                    MyUpdateState.FailureKind.CHECK -> R.string.myupdate_error_check
                    MyUpdateState.FailureKind.DOWNLOAD -> R.string.myupdate_error_download
                    MyUpdateState.FailureKind.VERIFY -> R.string.myupdate_error_verify
                    MyUpdateState.FailureKind.INSTALL -> R.string.myupdate_error_install
                },
            ) to true

        else ->
            stringResource(R.string.myupdate_current_version, controller.currentLabel) to false
    }
    RowDivider()
    ConnectionRow(
        icon = { Icon(Icons.Outlined.SystemUpdate, contentDescription = null) },
        title = stringResource(R.string.myupdate_title),
        subtitle = subtitle,
        subtitleError = isError,
        onClick = { controller.checkNow() },
    )
}

/**
 * The one dialog of the update feature, hosted by MainActivity: opened when
 * the reader taps the Settings row. Automatic checks stay silent and only
 * update the row's state. The automatic-check switch lives at its foot.
 */
@Composable
internal fun MyUpdateHost() {
    val context = LocalContext.current
    val controller = remember(context) { MyUpdateController.get(context) }
    if (!controller.enabled) return
    val visible by controller.dialogVisible.collectAsStateWithLifecycle()
    val state by controller.state.collectAsStateWithLifecycle()
    val canInstall by controller.canInstall.collectAsStateWithLifecycle()
    val checkMode by controller.preferences.checkMode.collectAsStateWithLifecycle()
    // Refresh unknown-source install permission and run launch/resume update check if eligible.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onAppResume() }
    if (!visible) return

    AlertDialog(
        onDismissRequest = { controller.dismiss() },
        title = {
            Text(
                stringResource(
                    if (state is MyUpdateState.Available ||
                        state is MyUpdateState.ReadyToInstall
                    ) {
                        R.string.myupdate_available_title
                    } else {
                        R.string.myupdate_title
                    },
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MyUpdateStateText(state, controller, canInstall)
                if (state is MyUpdateState.Available ||
                    state is MyUpdateState.ReadyToInstall
                ) {
                    TextButton(onClick = { controller.openReleasePage() }) {
                        Text(stringResource(R.string.myupdate_open_github))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.myupdate_auto_check_mode),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                        val modes = MyUpdateCheckMode.entries
                        modes.forEachIndexed { index, option ->
                            val labelRes = when (option) {
                                MyUpdateCheckMode.OFF -> R.string.myupdate_mode_off
                                MyUpdateCheckMode.DAILY -> R.string.myupdate_mode_daily
                                MyUpdateCheckMode.ON_LAUNCH -> R.string.myupdate_mode_on_launch
                            }
                            Segment(
                                index = index,
                                count = modes.size,
                                selected = checkMode == option,
                                onClick = { controller.preferences.setCheckMode(option) },
                                icon = {},
                                label = {
                                    Text(
                                        text = stringResource(labelRes),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                    val detailRes = when (checkMode) {
                        MyUpdateCheckMode.OFF -> R.string.myupdate_mode_off_detail
                        MyUpdateCheckMode.DAILY -> R.string.myupdate_mode_daily_detail
                        MyUpdateCheckMode.ON_LAUNCH -> R.string.myupdate_mode_on_launch_detail
                    }
                    Text(
                        text = stringResource(detailRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            when (val current = state) {
                is MyUpdateState.Available -> {
                    if (current.asset != null) {
                        Button(onClick = { controller.download() }) {
                            Text(stringResource(R.string.myupdate_download_install))
                        }
                    }
                }

                is MyUpdateState.ReadyToInstall -> {
                    Button(onClick = { controller.install() }) {
                        Text(
                            stringResource(
                                if (canInstall) R.string.myupdate_install
                                else R.string.myupdate_allow_installs,
                            ),
                        )
                    }
                }

                is MyUpdateState.Failed -> {
                    Button(onClick = { controller.retry() }) {
                        Text(stringResource(R.string.myupdate_retry))
                    }
                }

                else -> Unit
            }
        },
        dismissButton = {
            when (state) {
                is MyUpdateState.Downloading -> {
                    TextButton(onClick = { controller.cancelDownload() }) {
                        Text(stringResource(R.string.myupdate_cancel))
                    }
                }

                is MyUpdateState.Checking -> {
                    TextButton(onClick = { controller.dismiss() }) {
                        Text(stringResource(R.string.myupdate_cancel))
                    }
                }

                is MyUpdateState.UpToDate,
                is MyUpdateState.Failed,
                -> {
                    TextButton(onClick = { controller.dismiss() }) {
                        Text(stringResource(R.string.myupdate_close))
                    }
                }

                else -> {
                    TextButton(onClick = { controller.dismiss() }) {
                        Text(stringResource(R.string.myupdate_later))
                    }
                }
            }
        },
    )
}

@Composable
private fun MyUpdateStateText(
    state: MyUpdateState,
    controller: MyUpdateController,
    canInstall: Boolean,
) {
    when (val current = state) {
        is MyUpdateState.Checking -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Text(
                    stringResource(R.string.myupdate_checking),
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }

        is MyUpdateState.UpToDate -> {
            Text(stringResource(R.string.myupdate_up_to_date, controller.currentLabel))
        }

        is MyUpdateState.Available -> {
            Text(
                stringResource(
                    R.string.myupdate_available_body,
                    current.release.version.label,
                    controller.currentLabel,
                ),
            )
            if (current.release.body.isNotBlank()) {
                Text(
                    text = current.release.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            val asset = current.asset
            if (asset != null) {
                val locale = LocalLocale.current.platformLocale
                val sizeMb = remember(asset.sizeBytes, locale) {
                    val mb = asset.sizeBytes / 1_048_576.0
                    val pattern = if (mb < 10.0) "%.1f" else "%.0f"
                    String.format(locale, pattern, mb)
                }
                Text(
                    stringResource(R.string.myupdate_asset_size, asset.name, sizeMb),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                Text(
                    stringResource(R.string.myupdate_no_asset),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        is MyUpdateState.Downloading -> {
            Text(
                if (current.percent >= 0) {
                    stringResource(R.string.myupdate_downloading, current.percent)
                } else {
                    stringResource(R.string.myupdate_downloading_unknown)
                },
            )
            if (current.percent >= 0) {
                LinearProgressIndicator(
                    progress = { current.percent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            } else {
                Spacer(Modifier.padding(top = 4.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
        }

        is MyUpdateState.ReadyToInstall -> {
            if (canInstall) {
                Text(stringResource(R.string.myupdate_ready_install))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.myupdate_allow_installs_body))
                    Text(
                        stringResource(R.string.myupdate_allow_installs_detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        is MyUpdateState.Failed -> {
            Text(
                stringResource(
                    when (current.kind) {
                        MyUpdateState.FailureKind.CHECK -> R.string.myupdate_error_check
                        MyUpdateState.FailureKind.DOWNLOAD -> R.string.myupdate_error_download
                        MyUpdateState.FailureKind.VERIFY -> R.string.myupdate_error_verify
                        MyUpdateState.FailureKind.INSTALL -> R.string.myupdate_error_install
                    },
                ),
            )
        }

        is MyUpdateState.Idle -> {
            Text(stringResource(R.string.myupdate_current_version, controller.currentLabel))
        }
    }
}
