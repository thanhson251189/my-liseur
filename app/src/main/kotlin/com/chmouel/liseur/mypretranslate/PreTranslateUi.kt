package com.chmouel.liseur.mypretranslate

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.chrome.ChromeCard
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.SettingsGroup
import com.chmouel.liseur.ui.settings.SwitchRow

/**
 * Settings card inside Translation Settings letting the reader choose between
 * off, rolling N-chapter pre-translation (default 5), and whole-book FGS mode,
 * along with an on-device-only safeguard and live job controls.
 */
@Composable
internal fun PreTranslateSettingsGroup() {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { PreTranslate.get(context) }
    val mode by controller.prefs.mode.collectAsState()
    val aheadChapters by controller.prefs.aheadChapters.collectAsState()
    val onDeviceOnly by controller.prefs.onDeviceOnly.collectAsState()
    val runState by controller.state.collectAsState()

    SettingsGroup(stringResource(R.string.pretranslate_title)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            SegmentedChoiceRow(Modifier.fillMaxWidth()) {
                val modes = PreTranslateMode.entries
                modes.forEachIndexed { index, option ->
                    val labelRes = when (option) {
                        PreTranslateMode.OFF -> R.string.pretranslate_mode_off
                        PreTranslateMode.AHEAD_CHAPTERS -> R.string.pretranslate_mode_ahead
                        PreTranslateMode.WHOLE_BOOK -> R.string.pretranslate_mode_whole
                    }
                    Segment(
                        index = index,
                        count = modes.size,
                        selected = mode == option,
                        onClick = {
                            controller.prefs.setMode(option)
                            controller.onModeChanged(option)
                        },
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
            val detailRes = when (mode) {
                PreTranslateMode.OFF -> R.string.pretranslate_mode_off_detail
                PreTranslateMode.AHEAD_CHAPTERS -> R.string.pretranslate_mode_ahead_detail
                PreTranslateMode.WHOLE_BOOK -> R.string.pretranslate_mode_whole_detail
            }
            Text(
                text = stringResource(detailRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (mode == PreTranslateMode.AHEAD_CHAPTERS) {
            RowDivider()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = stringResource(R.string.pretranslate_ahead_chapters),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.pretranslate_ahead_chapters_detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    enabled = aheadChapters > PreTranslatePreferences.MIN_AHEAD_CHAPTERS,
                    onClick = {
                        controller.prefs.setAheadChapters(aheadChapters - 1)
                        controller.onAheadChaptersChanged()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Remove,
                        contentDescription = stringResource(R.string.pretranslate_decrease_chapters),
                    )
                }
                Text(
                    text = aheadChapters.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.widthIn(min = 28.dp).padding(horizontal = 4.dp),
                )
                IconButton(
                    enabled = aheadChapters < PreTranslatePreferences.MAX_AHEAD_CHAPTERS,
                    onClick = {
                        controller.prefs.setAheadChapters(aheadChapters + 1)
                        controller.onAheadChaptersChanged()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.pretranslate_increase_chapters),
                    )
                }
            }
        }

        if (mode != PreTranslateMode.OFF) {
            RowDivider()
            SwitchRow(
                title = stringResource(R.string.pretranslate_on_device_only),
                subtitle = stringResource(R.string.pretranslate_on_device_only_detail),
                checked = onDeviceOnly,
                onCheckedChange = {
                    controller.prefs.setOnDeviceOnly(it)
                    controller.onOnDeviceOnlyChanged(it)
                },
            )
        }

        if (runState !is PreTranslateState.Idle) {
            RowDivider()
            PreTranslateStatusCard(
                state = runState,
                onPause = controller::pause,
                onResume = controller::resume,
                onStop = { controller.stop() },
                onCloseCompleted = { controller.stop(suppressCurrentBook = false) },
            )
        }
    }
}

@Composable
private fun PreTranslateStatusCard(
    state: PreTranslateState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onCloseCompleted: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val title = when (state) {
            is PreTranslateState.Running -> state.bookTitle
            is PreTranslateState.Paused -> state.bookTitle
            is PreTranslateState.Completed -> state.bookTitle
            PreTranslateState.Idle -> null
        }
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (state) {
            is PreTranslateState.Running -> {
                if (state.totalChapters > 0) {
                    val progress = (state.completedChapters.toFloat() / state.totalChapters).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(
                            R.string.pretranslate_progress,
                            state.completedChapters,
                            state.totalChapters,
                            state.translatedSentences,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onPause) { Text(stringResource(R.string.pretranslate_pause)) }
                    TextButton(onClick = onStop) { Text(stringResource(R.string.pretranslate_stop)) }
                }
            }
            is PreTranslateState.Paused -> {
                Text(
                    text = stringResource(
                        R.string.pretranslate_paused,
                        state.completedChapters,
                        state.totalChapters,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                (state.reason as? PreTranslatePauseReason.Error)?.let { err ->
                    Text(
                        text = stringResource(pauseErrorRes(err.kind)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onResume) { Text(stringResource(R.string.pretranslate_resume)) }
                    TextButton(onClick = onStop) { Text(stringResource(R.string.pretranslate_stop)) }
                }
            }
            is PreTranslateState.Completed -> {
                Text(
                    text = stringResource(
                        R.string.pretranslate_completed,
                        state.completedChapters,
                        state.translatedSentences,
                        state.cachedSentences,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.skippedChapters > 0) {
                    Text(
                        text = stringResource(R.string.pretranslate_skipped_chapters, state.skippedChapters),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onCloseCompleted) { Text(stringResource(R.string.close)) }
            }
            PreTranslateState.Idle -> Unit
        }
    }
}

/**
 * Compact status pill shown above the reader's PageBar while controls are up and
 * background pre-translation is active or paused for the book being read.
 */
@Composable
internal fun PreTranslateReaderStrip(
    bookUrl: String?,
    theme: ReaderTheme,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (bookUrl == null) return
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { PreTranslate.get(context) }
    val runState by controller.state.collectAsState()
    val eInk = LocalEInk.current

    val matchingState = when (val s = runState) {
        is PreTranslateState.Running -> s.takeIf { it.bookUrl == bookUrl }
        is PreTranslateState.Paused -> s.takeIf { it.bookUrl == bookUrl }
        else -> null
    }

    AnimatedVisibility(
        visible = visible && matchingState != null,
        enter = if (eInk) EnterTransition.None else fadeIn(),
        exit = if (eInk) ExitTransition.None else fadeOut(),
        modifier = modifier,
    ) {
        val active = matchingState ?: return@AnimatedVisibility
        ChromeCard(theme = theme) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            ) {
                val label = when (active) {
                    is PreTranslateState.Running -> if (active.totalChapters > 0) {
                        stringResource(
                            R.string.pretranslate_reader_running,
                            active.completedChapters,
                            active.totalChapters,
                            active.translatedSentences,
                        )
                    } else {
                        stringResource(R.string.translation_loading)
                    }
                    is PreTranslateState.Paused -> {
                        val base = stringResource(
                            R.string.pretranslate_reader_paused,
                            active.completedChapters,
                            active.totalChapters,
                        )
                        val err = (active.reason as? PreTranslatePauseReason.Error)?.let {
                            stringResource(pauseErrorRes(it.kind))
                        }
                        if (err != null) "$base · $err" else base
                    }
                    else -> ""
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = if (eInk) 1f else 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when (active) {
                    is PreTranslateState.Running -> {
                        IconButton(onClick = controller::pause) {
                            Icon(Icons.Filled.Pause, contentDescription = stringResource(R.string.pretranslate_pause))
                        }
                    }
                    is PreTranslateState.Paused -> {
                        IconButton(onClick = controller::resume) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.pretranslate_resume))
                        }
                    }
                    else -> Unit
                }
                IconButton(onClick = controller::stop) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pretranslate_stop))
                }
            }
        }
    }
}

private fun pauseErrorRes(kind: PreTranslateErrorKind): Int = when (kind) {
    PreTranslateErrorKind.Network -> R.string.pretranslate_error_network
    PreTranslateErrorKind.NotDownloaded -> R.string.pretranslate_error_not_downloaded
    PreTranslateErrorKind.NotSetUp -> R.string.pretranslate_error_not_set_up
    PreTranslateErrorKind.RateLimited -> R.string.pretranslate_error_rate_limited
    PreTranslateErrorKind.OnDeviceOnly -> R.string.pretranslate_error_on_device_only
    PreTranslateErrorKind.Other -> R.string.pretranslate_error_other
}
