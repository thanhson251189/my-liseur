package com.chmouel.liseur.mytextfix

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.settings.PaneBackButton
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.SettingsGroup
import com.chmouel.liseur.ui.settings.SwitchRow
import com.chmouel.liseur.ui.windowWidth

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
    val store = remember { TextFix.get(context.applicationContext) }
    val rules by store.rules.collectAsState()
    val fixReading by store.prefs.fixReading.collectAsState()
    val fixTranslation by store.prefs.fixTranslation.collectAsState()
    val cleanJunk by store.prefs.cleanJunk.collectAsState()
    val skipCopies by store.prefs.skipCopies.collectAsState()
    var editing by remember { mutableStateOf<TextFixRule?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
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
            Column(
                Modifier
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            ) {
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
                        onCheckedChange = store::setSkipCopies,
                    )
                }

                SettingsGroup(stringResource(R.string.textfix_rules)) {
                    if (rules.isEmpty()) {
                        Text(
                            stringResource(R.string.textfix_no_rules),
                            Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    rules.forEach { rule ->
                        TextFixRuleRow(
                            rule = rule,
                            onToggle = { store.setEnabled(rule.id, it) },
                            onEdit = { editing = rule },
                            onDelete = { store.delete(rule.id) },
                        )
                        if (rule != rules.last()) RowDivider()
                    }
                    TextButton(
                        onClick = { adding = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null)
                        Text(
                            stringResource(R.string.textfix_add_rule),
                            modifier = Modifier.padding(start = 12.dp),
                        )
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
            onDismiss = { editing = null },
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
            Text(rule.find, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            Text(
                if (rule.replace.isEmpty()) {
                    stringResource(R.string.textfix_remove_it)
                } else {
                    rule.replace
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
            )
            Text(
                rule.bookTitle ?: stringResource(R.string.textfix_scope_global),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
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
