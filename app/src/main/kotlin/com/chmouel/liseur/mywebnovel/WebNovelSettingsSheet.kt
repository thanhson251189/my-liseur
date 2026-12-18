package com.chmouel.liseur.mywebnovel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.translate.TranslationLanguages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Row rendered inside upstream `SettingsScreen` (under Reading & navigation) to
 * open the web novel browser or toggle the module on/off.
 */
@Composable
fun WebNovelSettingsRow(onClick: () -> Unit) {
    val context = LocalContext.current
    val webNovel = remember(context) { WebNovel.get(context) }
    val enabled by webNovel.prefs.enabled.collectAsState()

    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Icon(Icons.Outlined.Public, contentDescription = null)
        },
        headlineContent = {
            Text(stringResource(R.string.webnovel_title))
        },
        supportingContent = {
            Text(
                text = if (enabled) {
                    stringResource(R.string.webnovel_settings_summary_on)
                } else {
                    stringResource(R.string.webnovel_settings_summary_off)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Switch(
                checked = enabled,
                onCheckedChange = webNovel.prefs::setEnabled,
            )
        },
        modifier = Modifier.clickable(
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        ),
    )
}

@Composable
internal fun WebNovelQuickSettingsDialog(
    webNovel: WebNovel,
    onDismiss: () -> Unit,
    onAllCacheCleared: () -> Unit,
    onOpenTranslationSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val enabled by webNovel.prefs.enabled.collectAsState()
    val hideAdult by webNovel.prefs.hideAdultSources.collectAsState()
    val translateQuery by webNovel.prefs.translateSearchQuery.collectAsState()
    val queryTranslateProvider by webNovel.prefs.queryTranslateProvider.collectAsState()
    val translateDisplay by webNovel.prefs.translateDisplay.collectAsState()
    val displayTargetLang by webNovel.prefs.displayTargetLang.collectAsState()
    val zhDisplayProvider by webNovel.prefs.zhDisplayProvider.collectAsState()
    val otherDisplayProvider by webNovel.prefs.otherDisplayProvider.collectAsState()
    val prefetchCount by webNovel.prefs.onlinePrefetchCount.collectAsState()
    val onlineDelay by webNovel.prefs.onlineDelaySeconds.collectAsState()
    val offlineDelay by webNovel.prefs.offlineDelaySeconds.collectAsState()
    val smartThrottle by webNovel.prefs.offlineSmartThrottle.collectAsState()
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }

    val zhServices = remember(context) { webNovel.displayTranslator.availableZhServices(context) }
    val otherServices = remember(context) { webNovel.displayTranslator.availableOtherServices(context) }
    val uiLocale = LocalLocale.current.platformLocale

    val targetOptions = remember(uiLocale) {
        listOf("" to null) + DISPLAY_TARGET_LANGUAGES.map { tag ->
            tag to TranslationLanguages.name(tag, uiLocale)
        }
    }
    val selectedTargetLabel = targetOptions.firstOrNull { it.first == displayTargetLang }?.second
        ?: stringResource(R.string.webnovel_display_target_app_default)

    val selectedZhLabelRes = zhServices.firstOrNull { it.id == zhDisplayProvider }?.labelRes
    val selectedOtherLabelRes = otherServices.firstOrNull { it.id == otherDisplayProvider }?.labelRes
    val selectedQueryLabelRes = when (queryTranslateProvider) {
        WebNovelPreferences.QUERY_PROVIDER_GOOGLE_WEB -> R.string.webnovel_query_provider_google_web
        WebNovelPreferences.QUERY_PROVIDER_AUTO -> R.string.webnovel_query_provider_auto
        else -> otherServices.firstOrNull { it.id == queryTranslateProvider }?.labelRes
            ?: R.string.webnovel_query_provider_google_web
    }

    if (confirmClearAll) {
        ConfirmClearCacheDialog(
            title = stringResource(R.string.webnovel_clear_all_cache_title),
            body = stringResource(R.string.webnovel_clear_all_cache_body),
            onDismiss = { confirmClearAll = false },
            onConfirm = {
                confirmClearAll = false
                webNovel.scope.launch {
                    webNovel.clearAllCaches()
                    withContext(Dispatchers.Main) {
                        onAllCacheCleared()
                    }
                }
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webnovel_quick_settings_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.webnovel_enable_module),
                    subtitle = stringResource(R.string.webnovel_enable_module_desc),
                    checked = enabled,
                    onCheckedChange = webNovel.prefs::setEnabled,
                )
                SettingSwitchRow(
                    title = stringResource(R.string.webnovel_hide_adult),
                    subtitle = stringResource(R.string.webnovel_hide_adult_desc),
                    checked = hideAdult,
                    onCheckedChange = webNovel.prefs::setHideAdultSources,
                )
                SettingSwitchRow(
                    title = stringResource(R.string.webnovel_translate_query_checkbox),
                    subtitle = stringResource(R.string.webnovel_translate_query_desc),
                    checked = translateQuery,
                    onCheckedChange = webNovel.prefs::setTranslateSearchQuery,
                )
                DropdownSettingRow(
                    title = stringResource(R.string.webnovel_query_provider_label),
                    selectedLabel = stringResource(selectedQueryLabelRes),
                    options = listOf(
                        WebNovelPreferences.QUERY_PROVIDER_GOOGLE_WEB to
                            stringResource(R.string.webnovel_query_provider_google_web),
                    ) + otherServices.map { it.id to stringResource(it.labelRes) } + listOf(
                        WebNovelPreferences.QUERY_PROVIDER_AUTO to
                            stringResource(R.string.webnovel_query_provider_auto),
                    ),
                    onSelect = webNovel.prefs::setQueryTranslateProvider,
                )
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.webnovel_display_translate_section),
                    style = MaterialTheme.typography.titleSmall,
                )
                SettingSwitchRow(
                    title = stringResource(R.string.webnovel_display_translate_toggle),
                    subtitle = stringResource(R.string.webnovel_display_translate_desc),
                    checked = translateDisplay,
                    onCheckedChange = webNovel.prefs::setTranslateDisplay,
                )
                DropdownSettingRow(
                    title = stringResource(R.string.webnovel_display_target_label),
                    selectedLabel = selectedTargetLabel,
                    options = targetOptions.map { (tag, label) ->
                        tag to (label ?: stringResource(R.string.webnovel_display_target_app_default))
                    },
                    onSelect = webNovel.prefs::setDisplayTargetLang,
                )
                DropdownSettingRow(
                    title = stringResource(R.string.webnovel_display_zh_provider_label),
                    selectedLabel = stringResource(
                        selectedZhLabelRes ?: R.string.webnovel_display_zh_provider_auto,
                    ),
                    options = listOf("" to stringResource(R.string.webnovel_display_zh_provider_auto)) +
                        zhServices.map { it.id to stringResource(it.labelRes) },
                    onSelect = webNovel.prefs::setZhDisplayProvider,
                )
                DropdownSettingRow(
                    title = stringResource(R.string.webnovel_display_other_provider_label),
                    selectedLabel = stringResource(
                        selectedOtherLabelRes ?: R.string.webnovel_display_other_provider_auto,
                    ),
                    options = listOf("" to stringResource(R.string.webnovel_display_other_provider_auto)) +
                        otherServices.map { it.id to stringResource(it.labelRes) },
                    onSelect = webNovel.prefs::setOtherDisplayProvider,
                )
                TextButton(
                    onClick = {
                        onDismiss()
                        onOpenTranslationSettings()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.webnovel_open_translation_settings))
                }
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.webnovel_online_section),
                    style = MaterialTheme.typography.titleSmall,
                )
                StepperSettingRow(
                    label = stringResource(R.string.webnovel_prefetch_count_label, prefetchCount),
                    value = prefetchCount,
                    range = 0..WebNovelPreferences.MAX_PREFETCH_COUNT,
                    onValueChange = webNovel.prefs::setOnlinePrefetchCount,
                )
                StepperSettingRow(
                    label = stringResource(R.string.webnovel_online_delay_label, onlineDelay),
                    value = onlineDelay,
                    range = 0..WebNovelPreferences.MAX_DELAY_SEC,
                    onValueChange = webNovel.prefs::setOnlineDelaySeconds,
                )
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.webnovel_offline_section),
                    style = MaterialTheme.typography.titleSmall,
                )
                StepperSettingRow(
                    label = stringResource(R.string.webnovel_offline_delay_label, offlineDelay),
                    value = offlineDelay,
                    range = 0..WebNovelPreferences.MAX_DELAY_SEC,
                    onValueChange = webNovel.prefs::setOfflineDelaySeconds,
                )
                SettingSwitchRow(
                    title = stringResource(R.string.webnovel_smart_throttle_title),
                    subtitle = stringResource(R.string.webnovel_smart_throttle_desc),
                    checked = smartThrottle,
                    onCheckedChange = webNovel.prefs::setOfflineSmartThrottle,
                )
                HorizontalDivider()
                OutlinedButton(
                    onClick = { confirmClearAll = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.webnovel_clear_all_cache_button))
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.webnovel_close))
            }
        },
    )
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DropdownSettingRow(
    title: String,
    selectedLabel: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(text = title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            for ((value, label) in options) {
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}
