package com.chmouel.liseur.mymlkit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.LiseurApplication
import com.chmouel.liseur.R
import com.chmouel.liseur.bilingualcolors.BilingualColorRows
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import com.chmouel.liseur.translate.MlKitLanguages
import com.chmouel.liseur.translate.MlKitTranslationService
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.ui.settings.InfoButton
import com.chmouel.liseur.ui.settings.SwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Play-only fork options for Google ML Kit on-device translation:
 * bilingual paragraph display + shared colors, dialogue italics, punctuation
 * polish, script guard, and glossary.
 */
@Composable
internal fun MlKitForkSettingsRows(service: MlKitTranslationService) {
    val prefs = service.preferences ?: return
    val bilingual by prefs.bilingual.collectAsState()
    val italicDialogue by prefs.italicDialogue.collectAsState()
    val polish by prefs.polish.collectAsState()
    val scriptGuard by prefs.scriptGuard.collectAsState()
    val have by service.models.collectAsState()

    val polishTitle = stringResource(R.string.mymlkit_polish)
    val polishInfo = stringResource(R.string.mymlkit_polish_info)
    val guardTitle = stringResource(R.string.mymlkit_script_guard)
    val guardInfo = stringResource(R.string.mymlkit_script_guard_info)

    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        SwitchRow(
            title = stringResource(R.string.moxhi_bilingual),
            subtitle = stringResource(R.string.mymlkit_bilingual_detail),
            checked = bilingual,
            onCheckedChange = prefs::setBilingual,
        )
        if (bilingual) BilingualColorRows()
        SwitchRow(
            title = stringResource(R.string.moxhi_italic),
            subtitle = stringResource(R.string.moxhi_italic_detail),
            checked = italicDialogue,
            onCheckedChange = prefs::setItalicDialogue,
        )
        SwitchRow(
            title = polishTitle,
            subtitle = null,
            checked = polish,
            onCheckedChange = prefs::setPolish,
            info = { InfoButton(title = polishTitle, body = polishInfo) },
        )
        SwitchRow(
            title = guardTitle,
            subtitle = null,
            checked = scriptGuard,
            onCheckedChange = prefs::setScriptGuard,
            info = { InfoButton(title = guardTitle, body = guardInfo) },
        )
        MlKitTermsSection(
            service = service,
            prefs = prefs,
            downloaded = have.orEmpty(),
        )
    }
}

@Composable
private fun MlKitTermsSection(
    service: MlKitTranslationService,
    prefs: MlKitForkPreferences,
    downloaded: Set<String>,
) {
    val terms by prefs.terms.collectAsState()
    val context = LocalContext.current
    val uiLocale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    val hasTwoModels = downloaded.size >= 2
    var adding by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var wanted by rememberSaveable { mutableStateOf("") }
    var fromCode by rememberSaveable { mutableStateOf("") }
    var toCode by rememberSaveable { mutableStateOf("") }
    var codesSeeded by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var learnFailed by remember { mutableStateOf(false) }
    var learnJob by remember { mutableStateOf<Job?>(null) }
    var pendingRemove by remember { mutableStateOf<MoxhiTerm?>(null) }

    val options = remember(downloaded, uiLocale) {
        downloaded.sortedBy { TranslationLanguages.name(MlKitLanguages.tag(it), uiLocale) }
    }

    LaunchedEffect(adding, options) {
        if (adding && options.size >= 2 && (!codesSeeded || fromCode !in options || toCode !in options)) {
            if (!codesSeeded || toCode !in options) {
                val targetTag = try {
                    val appSettings = (context.applicationContext as LiseurApplication).container.appSettings.settings.first()
                    TranslationLanguages.target(appSettings.translationTarget, uiLocale)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                toCode = targetTag?.let { MlKitLanguages.code(it, service.codes) }?.takeIf { it in options }
                    ?: options.first()
            }
            if (!codesSeeded || fromCode !in options || fromCode == toCode) {
                fromCode = options.firstOrNull { it != toCode } ?: options.first()
            }
            codesSeeded = true
        }
    }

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
            body = stringResource(R.string.mymlkit_terms_help),
        )
    }
    Text(
        text = stringResource(R.string.mymlkit_terms_detail),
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
                        prefs.removeTerm(term)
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
        enabled = hasTwoModels && !busy,
    ) {
        Text(stringResource(R.string.moxhi_term_add))
    }
    if (!hasTwoModels) {
        Text(
            text = stringResource(R.string.mymlkit_terms_requires_models),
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
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MlKitCodePicker(
                        label = stringResource(R.string.translation_picker_source),
                        selected = fromCode,
                        options = options,
                        onSelect = { fromCode = it },
                    )
                    MlKitCodePicker(
                        label = stringResource(R.string.translation_settings_target),
                        selected = toCode,
                        options = options,
                        onSelect = { toCode = it },
                    )
                    OutlinedTextField(
                        value = source,
                        onValueChange = { source = it },
                        label = { Text(stringResource(R.string.mymlkit_term_source)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = wanted,
                        onValueChange = { wanted = it },
                        label = { Text(stringResource(R.string.mymlkit_term_wanted)) },
                        singleLine = true,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.mymlkit_terms_add_note),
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
                    enabled = hasTwoModels && !busy && source.isNotBlank() && wanted.isNotBlank() &&
                        fromCode.isNotBlank() && toCode.isNotBlank() && fromCode != toCode,
                    onClick = {
                        busy = true
                        learnFailed = false
                        learnJob = scope.launch {
                            val myJob = currentCoroutineContext()[Job]
                            try {
                                val added = service.learnTerm(source, wanted, fromCode, toCode)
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

@Composable
private fun MlKitCodePicker(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    val ui = LocalConfiguration.current.locales[0]
    var open by remember { mutableStateOf(false) }
    fun nameOf(code: String): String =
        if (code.isBlank()) "—" else TranslationLanguages.name(MlKitLanguages.tag(code), ui)

    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        ListItem(
            modifier = Modifier.clickable(enabled = options.isNotEmpty()) { open = true },
            headlineContent = { Text(label, style = MaterialTheme.typography.labelMedium) },
            supportingContent = { Text(nameOf(selected)) },
            trailingContent = { Icon(Icons.Outlined.ArrowDropDown, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { code ->
                DropdownMenuItem(
                    text = { Text(nameOf(code)) },
                    onClick = {
                        onSelect(code)
                        open = false
                    },
                )
            }
        }
    }
}
