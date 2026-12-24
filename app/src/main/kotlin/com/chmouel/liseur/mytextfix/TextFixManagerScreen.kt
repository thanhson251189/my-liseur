package com.chmouel.liseur.mytextfix

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.settings.InfoButton
import com.chmouel.liseur.ui.settings.PaneBackButton
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.SettingsGroup
import com.chmouel.liseur.ui.settings.SwitchRow
import com.chmouel.liseur.ui.windowWidth
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "TextFixManager"

/**
 * This fork's manager for the word rules: the four switches, every rule
 * global and per-book, and adding one by hand. The reader creates rules
 * faster by selecting words in a book; this is where they are corrected
 * or dropped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextFixManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = remember { TextFix.get(context.applicationContext) }
    val rules by store.rules.collectAsState()
    val fixReading by store.prefs.fixReading.collectAsState()
    val fixTranslation by store.prefs.fixTranslation.collectAsState()
    val cleanJunk by store.prefs.cleanJunk.collectAsState()
    val skipCopies by store.prefs.skipCopies.collectAsState()
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editing = editingId?.let { id -> rules.firstOrNull { it.id == id } }
    var adding by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val message = try {
                    val bytes = withContext(Dispatchers.IO) { readTransferFile(context, uri) }
                    val parsed = TextFixTransfer.decode(String(bytes, Charsets.UTF_8))
                    val merged = store.importRules(parsed)
                    resources.getString(R.string.textfix_imported, merged.added, merged.updated, merged.skipped)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Rule import failed", error)
                    if ((error as? TransferException)?.error == TransferError.TOO_MANY) {
                        resources.getString(R.string.textfix_transfer_too_many)
                    } else {
                        resources.getString(R.string.textfix_transfer_failed)
                    }
                }
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            output.write(TextFixTransfer.encode(rules).toByteArray(Charsets.UTF_8))
                        } != null
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Rule export failed", error)
                    false
                }
                snackbarHostState.showSnackbar(
                    resources.getString(if (ok) R.string.textfix_exported else R.string.textfix_transfer_failed),
                )
            }
        }
    }

    val filteredRules = remember(rules, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            rules
        } else {
            rules.filter { rule ->
                rule.find.contains(q, ignoreCase = true) ||
                    rule.replace.contains(q, ignoreCase = true) ||
                    (rule.bookTitle?.contains(q, ignoreCase = true) == true)
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.textfix_title)) },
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "switches") {
                    SettingsGroup(stringResource(R.string.textfix_switches)) {
                        SwitchRow(
                            title = stringResource(R.string.textfix_reading),
                            subtitle = stringResource(R.string.textfix_reading_detail),
                            checked = fixReading,
                            onCheckedChange = store::setFixReading,
                        )
                        RowDivider()
                        SwitchRow(
                            title = stringResource(R.string.textfix_translation),
                            subtitle = null,
                            checked = fixTranslation,
                            onCheckedChange = store::setFixTranslation,
                            info = {
                                InfoButton(
                                    title = stringResource(R.string.textfix_translation),
                                    body = stringResource(R.string.textfix_translation_help),
                                )
                            },
                        )
                        RowDivider()
                        SwitchRow(
                            title = stringResource(R.string.textfix_junk),
                            subtitle = stringResource(R.string.textfix_junk_detail),
                            checked = cleanJunk,
                            onCheckedChange = store::setCleanJunk,
                        )
                        RowDivider()
                        SwitchRow(
                            title = stringResource(R.string.textfix_skip_copies),
                            subtitle = stringResource(R.string.textfix_skip_copies_detail),
                            checked = skipCopies,
                            enabled = cleanJunk,
                            onCheckedChange = store::setSkipCopies,
                        )
                    }
                }

                item(key = "rules_header") {
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.textfix_rules),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            TextButton(onClick = { adding = true }) {
                                Icon(Icons.Outlined.Add, contentDescription = null)
                                Text(
                                    stringResource(R.string.textfix_add_rule),
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    runCatching { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                                        .onFailure { Log.w(TAG, "No document picker available", it) }
                                },
                            ) {
                                Text(stringResource(R.string.textfix_import))
                            }
                            TextButton(
                                onClick = {
                                    runCatching { exportLauncher.launch("textfix-rules.json") }
                                        .onFailure { Log.w(TAG, "No document creator available", it) }
                                },
                                enabled = rules.isNotEmpty(),
                            ) {
                                Text(stringResource(R.string.textfix_export))
                            }
                        }
                        if (rules.isNotEmpty()) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text(stringResource(R.string.textfix_search_hint)) },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                trailingIcon = if (searchQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.clear_search))
                                        }
                                    }
                                } else {
                                    null
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                        }
                    }
                }

                if (filteredRules.isEmpty()) {
                    item(key = "empty") {
                        Card(Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.textfix_no_rules),
                                Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(filteredRules, key = { it.id }) { rule ->
                        Card(Modifier.fillMaxWidth()) {
                            TextFixRuleRow(
                                rule = rule,
                                onToggle = { store.setEnabled(rule.id, it) },
                                onEdit = { editingId = rule.id },
                                onDelete = {
                                    store.delete(rule.id)
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val result = snackbarHostState.showSnackbar(
                                            message = resources.getString(R.string.textfix_rule_deleted, rule.find),
                                            actionLabel = resources.getString(R.string.undo),
                                            duration = SnackbarDuration.Short,
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            store.restore(rule)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    editing?.let { rule ->
        TextFixRuleDialog(
            initialFind = rule.find,
            bookUrl = rule.bookUrl,
            bookTitle = rule.bookTitle,
            existing = rule,
            onDismiss = { editingId = null },
        )
    }
    if (adding) {
        TextFixRuleDialog(
            initialFind = "",
            bookUrl = null,
            onDismiss = { adding = false },
        )
    }
}

/** One rule: what it finds, what it becomes, which books it belongs to, on or off. */
@Composable
private fun TextFixRuleRow(
    rule: TextFixRule,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                rule.find,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (rule.replace.isEmpty()) {
                    stringResource(R.string.textfix_remove_it)
                } else {
                    rule.replace
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val scopeLabel = if (rule.bookUrl == null) {
                stringResource(R.string.textfix_scope_global)
            } else {
                rule.bookTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.textfix_scope_book)
            }
            Text(
                if (rule.regex) "$scopeLabel · ${stringResource(R.string.textfix_regex_badge)}" else scopeLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(checked = rule.enabled, onCheckedChange = onToggle)
        IconButton(onClick = onEdit) {
            Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.textfix_edit))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.annotation_delete))
        }
    }
}

private const val MAX_TRANSFER_BYTES = 5 * 1024 * 1024

/** Reads a rules file with a size limit, so a huge pick cannot exhaust memory. */
private fun readTransferFile(context: Context, uri: Uri): ByteArray {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_TRANSFER_BYTES) throw IllegalStateException("rules file too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
    throw IllegalStateException("rules file unreadable")
}
