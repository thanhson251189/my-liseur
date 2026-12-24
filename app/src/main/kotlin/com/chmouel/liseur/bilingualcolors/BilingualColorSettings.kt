package com.chmouel.liseur.bilingualcolors

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import java.util.Locale

/**
 * Two color rows shown under the bilingual switch of MoxhiMT and QT
 * Translator. Both services share the same stored colors.
 */
@Composable
internal fun BilingualColorRows() {
    val context = LocalContext.current
    val prefs = remember(context) { BilingualColorPreferences(context) }
    val colors by prefs.colors.collectAsState()
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    val themeColor = MaterialTheme.colorScheme.onSurface

    ColorRow(
        title = stringResource(R.string.bilingual_color_original),
        stored = colors.original,
        fallback = themeColor,
        onClick = { picking = 0 },
    )
    ColorRow(
        title = stringResource(R.string.bilingual_color_translation),
        stored = colors.translation,
        fallback = themeColor,
        onClick = { picking = 1 },
    )

    picking?.let { slot ->
        val stored = if (slot == 0) colors.original else colors.translation
        val initial = stored?.let(::Color) ?: themeColor
        BilingualColorDialog(
            initial = initial,
            onDefault = {
                if (slot == 0) prefs.setOriginal(null) else prefs.setTranslation(null)
                picking = null
            },
            onApply = { argb ->
                if (slot == 0) prefs.setOriginal(argb) else prefs.setTranslation(argb)
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun ColorRow(
    title: String,
    stored: Int?,
    fallback: Color,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = {
            Text(
                text = stored?.let(::bilingualColorHex) ?: stringResource(R.string.bilingual_color_theme),
                style = MaterialTheme.typography.bodySmall,
            )
        },
        trailingContent = {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(stored?.let(::Color) ?: fallback)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            )
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun BilingualColorDialog(
    initial: Color,
    onDefault: () -> Unit,
    onApply: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialArgb = initial.toArgb()
    var red by rememberSaveable(initialArgb) { mutableFloatStateOf((initial.red * 255f).coerceIn(0f, 255f)) }
    var green by rememberSaveable(initialArgb) { mutableFloatStateOf((initial.green * 255f).coerceIn(0f, 255f)) }
    var blue by rememberSaveable(initialArgb) { mutableFloatStateOf((initial.blue * 255f).coerceIn(0f, 255f)) }
    var hex by rememberSaveable(initialArgb) {
        mutableStateOf(hexOf(red.toInt(), green.toInt(), blue.toInt()))
    }
    val color = Color(red / 255f, green / 255f, blue / 255f)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bilingual_color_pick_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Text(
                        text = hex,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ColorChannelSlider(
                    label = "R",
                    value = red,
                    onValueChange = {
                        red = it
                        hex = hexOf(red.toInt(), green.toInt(), blue.toInt())
                    },
                )
                ColorChannelSlider(
                    label = "G",
                    value = green,
                    onValueChange = {
                        green = it
                        hex = hexOf(red.toInt(), green.toInt(), blue.toInt())
                    },
                )
                ColorChannelSlider(
                    label = "B",
                    value = blue,
                    onValueChange = {
                        blue = it
                        hex = hexOf(red.toInt(), green.toInt(), blue.toInt())
                    },
                )
                OutlinedTextField(
                    value = hex,
                    onValueChange = { text ->
                        val trimmed = text.trim().take(7)
                        hex = trimmed
                        parseBilingualHex(trimmed)?.let { parsed ->
                            val parsedColor = Color(parsed)
                            red = parsedColor.red * 255f
                            green = parsedColor.green * 255f
                            blue = parsedColor.blue * 255f
                        }
                    },
                    label = { Text(stringResource(R.string.bilingual_color_hex)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onDefault) {
                    Text(stringResource(R.string.bilingual_color_default))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(color.toArgb()) }) {
                Text(stringResource(R.string.done))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ColorChannelSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..255f,
            modifier = Modifier
                .weight(1f)
                .semantics {
                    contentDescription = label
                    stateDescription = "${value.toInt()} / 255"
                },
        )
        Text(
            value.toInt().toString(),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private fun hexOf(red: Int, green: Int, blue: Int): String =
    String.format(Locale.US, "#%02X%02X%02X", red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
