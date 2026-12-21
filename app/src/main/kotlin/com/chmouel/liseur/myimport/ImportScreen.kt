package com.chmouel.liseur.myimport

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.settings.InfoButton
import com.chmouel.liseur.ui.settings.PaneBackButton
import com.chmouel.liseur.ui.windowWidth

/** Opens the text import from Settings, with its on/off switch. */
@Composable
fun ImportSettingsRow(onClick: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { MyImport.get(context) }
    val enabled by controller.prefs.enabled.collectAsState()
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.LibraryAdd, contentDescription = null) },
        headlineContent = { Text(stringResource(R.string.myimport_title)) },
        supportingContent = {
            Text(
                stringResource(R.string.myimport_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Switch(checked = enabled, onCheckedChange = controller.prefs::setEnabled)
        },
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

/**
 * Picks a TXT, Markdown or HTML file, shows how it was decoded and split, and
 * files the result on the shelf as an EPUB.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { MyImport.get(context) }
    val state by controller.state.collectAsState()
    val cleanOptions by controller.prefs.cleanOptions.collectAsState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.preview(uri)
    }
    LaunchedEffect(cleanOptions) {
        controller.reclean()
    }
    // A rotation keeps the preview (the controller is a singleton); leaving the screen drops it.
    val activity = context.findActivity()
    DisposableEffect(Unit) {
        onDispose {
            if (activity?.isChangingConfigurations != true) controller.releasePreview()
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.myimport_title)) },
                navigationIcon = { PaneBackButton(onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .imePadding(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "file") {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.myimport_supported),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = {
                                runCatching { picker.launch(arrayOf("*/*")) }
                                    .onFailure { android.util.Log.w("MyImport", "No document picker available", it) }
                            }) {
                                Text(stringResource(R.string.myimport_choose_file))
                            }
                        }
                    }
                }

                item(key = "cleanup") {
                    CleanupCard(options = cleanOptions, prefs = controller.prefs)
                }

                when (val current = state) {
                    ImportState.Idle -> Unit

                    is ImportState.Working -> item(key = "working") {
                        ProgressCard(current.step, onCancel = controller::cancel)
                    }

                    is ImportState.Preview -> {
                        item(key = "preview_header") {
                            PreviewHeader(
                                preview = current,
                                onReparse = { charset, pattern -> controller.preview(current.uri, charset, pattern) },
                            )
                        }
                        item(key = "preview_meta") {
                            PreviewMetadata(preview = current, onImport = { title, author, language ->
                                controller.importNow(title, author, language)
                            })
                        }
                        item(key = "preview_chapters") {
                            ChapterList(current.chapters)
                        }
                    }

                    is ImportState.Importing -> item(key = "importing") {
                        ProgressCard(current.step, onCancel = controller::cancel)
                    }

                    is ImportState.Done -> item(key = "done") {
                        ResultCard(
                            success = true,
                            title = stringResource(R.string.myimport_done, current.title),
                            detail = null,
                            action = stringResource(R.string.done),
                            onAction = {
                                controller.reset()
                                onBack()
                            },
                        )
                    }

                    is ImportState.Failed -> item(key = "failed") {
                        val message = failureText(current.error, current.detail)
                        ResultCard(
                            success = false,
                            title = stringResource(R.string.myimport_failed),
                            detail = message,
                            action = stringResource(R.string.catalog_retry),
                            onAction = { controller.retry() },
                            secondaryAction = stringResource(R.string.myimport_choose_other_file),
                            onSecondaryAction = { picker.launch(arrayOf("*/*")) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressCard(step: ImportStep, onCancel: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stepText(step), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun stepText(step: ImportStep): String = when (step) {
    ImportStep.READING -> stringResource(R.string.myimport_step_reading)
    ImportStep.PARSING -> stringResource(R.string.myimport_step_parsing)
    ImportStep.BUILDING -> stringResource(R.string.myimport_step_building)
    ImportStep.SHELVING -> stringResource(R.string.myimport_step_shelving)
}

@Composable
private fun failureText(error: ImportError, detail: String?): String = when (error) {
    ImportError.EMPTY -> stringResource(R.string.myimport_error_empty)
    ImportError.TOO_LARGE -> stringResource(R.string.myimport_error_too_large)
    ImportError.UNREADABLE -> if (detail.isNullOrBlank()) {
        stringResource(R.string.myimport_error_unreadable)
    } else {
        stringResource(R.string.myimport_error_unreadable_detail, detail)
    }
    ImportError.NO_TEXT -> stringResource(R.string.myimport_error_no_text)
    ImportError.UNSUPPORTED -> if (detail.isNullOrBlank()) {
        stringResource(R.string.myimport_error_unsupported)
    } else {
        stringResource(R.string.myimport_error_unsupported_named, detail)
    }
    ImportError.BAD_PATTERN -> stringResource(R.string.myimport_error_bad_pattern, detail.orEmpty())
    ImportError.TOO_MANY_CHAPTERS -> stringResource(R.string.myimport_error_too_many_chapters, detail.orEmpty())
    ImportError.FAILED -> if (detail.isNullOrBlank()) {
        stringResource(R.string.myimport_failed)
    } else {
        stringResource(R.string.myimport_error_failed_detail, detail)
    }
}

@Composable
private fun PreviewHeader(preview: ImportState.Preview, onReparse: (String?, String) -> Unit) {
    val charset = preview.requestedCharset
    var pattern by rememberSaveable(preview.uri) { mutableStateOf(preview.chapterPattern) }
    var showAdvanced by rememberSaveable(preview.uri) {
        mutableStateOf(preview.chapterPattern.isNotBlank() || preview.patternError != null)
    }
    LaunchedEffect(preview.patternError) {
        if (preview.patternError != null) showAdvanced = true
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(preview.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.myimport_encoding_detected, preview.charset),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!preview.cleanStats.isEmpty) {
                Text(
                    stringResource(
                        R.string.myimport_clean_summary,
                        preview.cleanStats.removedChapters,
                        preview.cleanStats.removedTitleLines,
                        preview.cleanStats.removedAdLines,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Icon(
                    imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.myimport_advanced))
            }
            // Local copy: patternError lives in :fork-core, so it cannot smart-cast across modules.
            val patternError = preview.patternError
            if (patternError != null) {
                Text(
                    stringResource(R.string.myimport_error_bad_pattern, patternError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (showAdvanced) {
                Text(stringResource(R.string.myimport_encoding), style = MaterialTheme.typography.labelLarge)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = charset == null,
                        onClick = { onReparse(null, pattern) },
                        label = { Text(stringResource(R.string.myimport_charset_auto)) },
                    )
                    for (name in ImportTextDecoder.offered) {
                        FilterChip(
                            selected = charset == name,
                            onClick = { onReparse(name, pattern) },
                            label = { Text(name) },
                        )
                    }
                }
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text(stringResource(R.string.myimport_chapter_pattern)) },
                    supportingText = { Text(stringResource(R.string.myimport_chapter_pattern_hint)) },
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { onReparse(charset, pattern) }) {
                    Text(stringResource(R.string.myimport_reapply))
                }
            }
        }
    }
}

@Composable
private fun PreviewMetadata(preview: ImportState.Preview, onImport: (String, String, String) -> Unit) {
    var title by rememberSaveable(preview.uri, preview.charset) { mutableStateOf(preview.detectedTitle) }
    var author by rememberSaveable(preview.uri, preview.charset) { mutableStateOf(preview.detectedAuthor.orEmpty()) }
    var language by rememberSaveable(preview.uri, preview.charset) { mutableStateOf(preview.detectedLanguage) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.myimport_title_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = author,
                onValueChange = { author = it },
                label = { Text(stringResource(R.string.myimport_author_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = language,
                onValueChange = { language = it },
                label = { Text(stringResource(R.string.myimport_language_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { onImport(title, author, language) },
                enabled = title.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.myimport_import))
            }
        }
    }
}

@Composable
private fun CleanupCard(options: ImportCleanOptions, prefs: ImportPreferences) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Switch) { prefs.setCleanEnabled(!options.enabled) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.myimport_clean_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                InfoButton(
                    title = stringResource(R.string.myimport_clean_title),
                    body = stringResource(R.string.myimport_clean_help),
                )
                Switch(checked = options.enabled, onCheckedChange = prefs::setCleanEnabled)
            }
            if (options.enabled) {
                CleanupOptionRow(
                    label = stringResource(R.string.myimport_clean_duplicates),
                    checked = options.duplicates,
                    onCheckedChange = prefs::setCleanDuplicates,
                )
                CleanupOptionRow(
                    label = stringResource(R.string.myimport_clean_title_echo),
                    checked = options.titleEcho,
                    onCheckedChange = prefs::setCleanTitleEcho,
                )
                CleanupOptionRow(
                    label = stringResource(R.string.myimport_clean_ads_pattern),
                    checked = options.adsByPattern,
                    onCheckedChange = prefs::setCleanAdsByPattern,
                )
                CleanupOptionRow(
                    label = stringResource(R.string.myimport_clean_ads_repeated),
                    checked = options.adsRepeated,
                    onCheckedChange = prefs::setCleanAdsRepeated,
                )
            }
        }
    }
}

@Composable
private fun CleanupOptionRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Checkbox) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChapterList(chapters: List<SplitChapter>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.myimport_chapters_found, chapters.size),
                style = MaterialTheme.typography.titleSmall,
            )
            chapters.take(PREVIEW_CHAPTERS).forEachIndexed { index, chapter ->
                Text(
                    "${index + 1}. ${chapter.title.ifBlank { "…" }}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (chapters.size > PREVIEW_CHAPTERS) {
                Text(
                    stringResource(R.string.myimport_more_chapters, chapters.size - PREVIEW_CHAPTERS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ResultCard(
    success: Boolean,
    title: String,
    detail: String?,
    action: String,
    onAction: () -> Unit,
    secondaryAction: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (success) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column {
                TextButton(onClick = onAction) { Text(action) }
                if (secondaryAction != null && onSecondaryAction != null) {
                    TextButton(onClick = onSecondaryAction) { Text(secondaryAction) }
                }
            }
        }
    }
}

private const val PREVIEW_CHAPTERS = 8

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
