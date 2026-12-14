package com.chmouel.liseur.myupdate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.settings.ConnectionRow
import com.chmouel.liseur.ui.settings.RowDivider
import java.util.Locale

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
            stringResource(R.string.myupdate_ready_install) to false

        is MyUpdateState.Failed ->
            stringResource(
                when (current.kind) {
                    MyUpdateState.FailureKind.CHECK -> R.string.myupdate_error_check
                    MyUpdateState.FailureKind.DOWNLOAD -> R.string.myupdate_error_download
                    MyUpdateState.FailureKind.VERIFY -> R.string.myupdate_error_verify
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
 * The one dialog of the update feature, hosted by MainActivity: shown by
 * the daily check when it finds a release nobody waved away, and by the
 * Settings row any time. The automatic-check switch lives at its foot, so
 * the reader who met the feature through the popup can also refuse it
 * there.
 */
@Composable
internal fun MyUpdateHost() {
    val context = LocalContext.current
    val controller = remember(context) { MyUpdateController.get(context) }
    if (!controller.enabled) return
    val visible by controller.dialogVisible.collectAsStateWithLifecycle()
    val state by controller.state.collectAsStateWithLifecycle()
    val canInstall by controller.canInstall.collectAsStateWithLifecycle()
    val autoCheck by controller.preferences.autoCheck.collectAsStateWithLifecycle()
    // Returning from Android's install-permission page must flip the
    // dialog's Install button without anyone tapping anything first.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.refreshCanInstall() }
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
            Column {
                MyUpdateStateText(state, controller, canInstall)
                if (state is MyUpdateState.Available ||
                    state is MyUpdateState.ReadyToInstall
                ) {
                    TextButton(onClick = { controller.openReleasePage() }) {
                        Text(stringResource(R.string.myupdate_open_github))
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.myupdate_auto_check))
                        Text(
                            stringResource(R.string.myupdate_auto_check_detail),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoCheck,
                        onCheckedChange = { controller.preferences.setAutoCheck(it) },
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

                is MyUpdateState.UpToDate -> {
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
            val asset = current.asset
            if (asset != null) {
                val sizeMb = remember(asset.sizeBytes) {
                    String.format(Locale.US, "%.0f", asset.sizeBytes / 1_048_576.0)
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
            Text(
                stringResource(
                    if (canInstall) R.string.myupdate_ready_install
                    else R.string.myupdate_allow_installs_body,
                ),
            )
        }

        is MyUpdateState.Failed -> {
            Text(
                stringResource(
                    when (current.kind) {
                        MyUpdateState.FailureKind.CHECK -> R.string.myupdate_error_check
                        MyUpdateState.FailureKind.DOWNLOAD -> R.string.myupdate_error_download
                        MyUpdateState.FailureKind.VERIFY -> R.string.myupdate_error_verify
                    },
                ),
            )
        }

        is MyUpdateState.Idle -> {
            Text(stringResource(R.string.myupdate_current_version, controller.currentLabel))
        }
    }
}
