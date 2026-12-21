package com.chmouel.liseur.mymoxhimt

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.BusyIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The fork's model comparison: one selected passage sent to every MoxhiMT
 * set that is whole on the phone, its answers shown one under the other so
 * the reader can see which voice says it best. The button joins the
 * selection sheet's own actions (see the fork hook there); the sets run one
 * after another, never two sessions at once (see [MoxhiTranslationService.translateWith]).
 */
@Composable
internal fun MoxhiCompareAction(service: MoxhiTranslationService, passage: String) {
    // isDownloaded asks the filesystem, so it is asked off the recomposition thread.
    val diskRevision by service.diskRevision.collectAsState()
    val sets by produceState<List<MoxhiModelSet>?>(null, service, diskRevision) {
        value = withContext(Dispatchers.IO) { service.downloadedSets() }
    }
    var open by rememberSaveable { mutableStateOf(false) }
    val loaded = sets ?: return
    val whole = loaded
    if (whole.size < 2) {
        Column(
            modifier = Modifier.padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(onClick = {}, enabled = false) {
                Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.moxhi_compare))
            }
            Text(
                stringResource(R.string.moxhi_compare_needs_two),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.padding(top = 16.dp)) {
        Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.moxhi_compare))
    }
    if (open) {
        val running by service.selected.collectAsState()
        val italicDialogue by service.italicDialogue.collectAsState()
        val results = remember(service, passage) { service.compareCacheFor(passage) }
        var confirmUse by remember { mutableStateOf<MoxhiModelSet?>(null) }
        Dialog(onDismissRequest = { open = false }) {
            Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
                Column(
                    Modifier
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.moxhi_compare_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { open = false }) { Text(stringResource(R.string.close)) }
                    }
                    // The passage, quiet and short: the reader knows what they selected.
                    Text(
                        passage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                    )
                    LaunchedEffect(service, passage, whole) {
                        whole.forEach { set ->
                            val existing = results[set]
                            if (existing is MoxhiCompareOutcome.Done) return@forEach
                            results[set] = MoxhiCompareOutcome.Busy
                            val outcome = try {
                                MoxhiCompareOutcome.Done(service.translateWith(set, passage))
                            } catch (cancelled: CancellationException) {
                                results.remove(set)
                                throw cancelled
                            } catch (_: Exception) {
                                MoxhiCompareOutcome.Failed
                            }
                            results[set] = outcome
                        }
                    }
                    whole.forEach { set ->
                        val outcome = results[set] ?: MoxhiCompareOutcome.Waiting
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(moxhiBrandRes(set)),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (set == running) {
                                    Text(
                                        stringResource(R.string.moxhi_compare_in_use),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else if (outcome is MoxhiCompareOutcome.Done) {
                                    TextButton(onClick = { confirmUse = set }) {
                                        Text(stringResource(R.string.moxhi_use_model))
                                    }
                                }
                            }
                            CompareResult(outcome, italicDialogue = italicDialogue)
                        }
                    }
                }
            }
        }
        confirmUse?.let { wanted ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmUse = null },
                title = { Text(stringResource(R.string.moxhi_switch_title)) },
                text = { Text(stringResource(R.string.moxhi_switch_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmUse = null
                            service.switchModelAsync(wanted)
                            open = false
                        },
                    ) {
                        Text(stringResource(R.string.moxhi_switch_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmUse = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

/** What one set answered for the compared passage. */
internal sealed interface MoxhiCompareOutcome {
    data object Waiting : MoxhiCompareOutcome
    data object Busy : MoxhiCompareOutcome
    data class Done(val text: String) : MoxhiCompareOutcome
    data object Failed : MoxhiCompareOutcome
}

@Composable
private fun CompareResult(outcome: MoxhiCompareOutcome, italicDialogue: Boolean) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    when (outcome) {
        MoxhiCompareOutcome.Waiting -> Text(
            stringResource(R.string.moxhi_waiting),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MoxhiCompareOutcome.Busy -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.heightIn(min = 32.dp),
        ) {
            BusyIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.translation_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is MoxhiCompareOutcome.Done -> Row(verticalAlignment = Alignment.Top) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(
                    text = if (italicDialogue) {
                        MoxhiDialogueText.annotated(outcome.text)
                    } else {
                        AnnotatedString(outcome.text)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            IconButton(
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("MoxhiMT", outcome.text)))
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(context, R.string.translation_copied, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.translation_copy), modifier = Modifier.size(18.dp))
            }
        }
        MoxhiCompareOutcome.Failed -> Box {
            Text(
                stringResource(R.string.moxhi_compare_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
