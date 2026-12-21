package com.chmouel.liseur.mytts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.tts.SpeechReadAloud
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork module: how fast reading aloud plays.
 *
 * Replaces the upstream six-step list (0.75x..2x) with a fine 0.1-step
 * range from 0.5x to 3x, picked with a slider instead of a long list.
 * Everything the app needs about speed comes from here once the Fork
 * hooks are in place; the upstream `ReadAloudSpeed` object stays
 * untouched and unused.
 */
object MyReadAloudSpeed {
    /** 0.5 to 3.0 in 0.1 steps, built from integers so every value is exact. */
    val STEPS: List<Float> = (5..30).map { it / 10f }

    /** Practical steps for the notification / headset media-key cycle. */
    val CYCLE_STEPS: List<Float> = listOf(0.8f, 1f, 1.2f, 1.5f, 1.8f, 2f, 2.5f)

    /** The slowest offered speed; the playback stall budget is scaled by it. */
    fun minimum(): Float = STEPS.first()

    /** The offered speed nearest [stored], so a value from an older or edited backup still plays. */
    fun of(stored: Float): Float =
        if (!stored.isFinite()) 1f else STEPS.minBy { abs(it - stored) }

    /** "1", "1.3" or "0,5": the number as [locale] writes it, without trailing zeros. */
    fun number(speed: Float, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(speed)

    /** The next step after [current] in [CYCLE_STEPS], wrapping at the ends: what the media-key cycle sends. */
    fun next(current: Float): Float {
        val snapped = of(current)
        return CYCLE_STEPS.firstOrNull { it > snapped + 0.01f } ?: CYCLE_STEPS.first()
    }

    /** "1.3×" for the media-session display name. */
    fun commandLabel(speed: Float, locale: Locale = Locale.getDefault()): String =
        number(of(speed), locale) + "×"
}

/** Fork hook: the read-aloud speed control, a slider from 0.5x to 3x in 0.1 steps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MySpeedButton(feature: SpeechReadAloud, audiobook: Boolean = false) {
    val speed by feature.speed.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
    val description = stringResource(if (audiobook) R.string.audiobook_speed else R.string.read_aloud_speed)
    val slowerLabel = stringResource(R.string.focus_reading_slower)
    val fasterLabel = stringResource(R.string.focus_reading_faster)
    var open by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: speed
    val speedLabel = stringResource(
        R.string.read_aloud_speed_value,
        MyReadAloudSpeed.number(speed, locale),
    )
    val controlDescription = stringResource(R.string.read_aloud_speed_button, speedLabel)
    val shownLabel = stringResource(
        R.string.read_aloud_speed_value,
        MyReadAloudSpeed.number(shown, locale),
    )
    Box {
        MyTextControlButton(controlDescription, { open = true }) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Outlined.Speed,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    speedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = {
                open = false
                dragging?.let { chosen ->
                    dragging = null
                    feature.setSpeed(chosen)
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 280.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        enabled = MyReadAloudSpeed.of(shown) > MyReadAloudSpeed.STEPS.first(),
                        onClick = {
                            val idx = MyReadAloudSpeed.STEPS.indexOf(MyReadAloudSpeed.of(shown))
                            if (idx > 0) {
                                dragging = null
                                feature.setSpeed(MyReadAloudSpeed.STEPS[idx - 1])
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.Remove, contentDescription = slowerLabel)
                    }
                    Text(
                        shownLabel,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        enabled = MyReadAloudSpeed.of(shown) < MyReadAloudSpeed.STEPS.last(),
                        onClick = {
                            val idx = MyReadAloudSpeed.STEPS.indexOf(MyReadAloudSpeed.of(shown))
                            if (idx in 0 until MyReadAloudSpeed.STEPS.lastIndex) {
                                dragging = null
                                feature.setSpeed(MyReadAloudSpeed.STEPS[idx + 1])
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = fasterLabel)
                    }
                }
                Slider(
                    value = (shown * 10).roundToInt().toFloat(),
                    onValueChange = { dragging = it.roundToInt() / 10f },
                    onValueChangeFinished = {
                        dragging?.let { chosen ->
                            dragging = null
                            feature.setSpeed(chosen)
                        }
                    },
                    valueRange = 5f..30f,
                    steps = 24,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = description
                            stateDescription = shownLabel
                        },
                )
                // FlowRow, so the four presets wrap instead of overflowing at large font scales.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    listOf(0.8f, 1f, 1.5f, 2f).forEach { preset ->
                        val label = stringResource(
                            R.string.read_aloud_speed_value,
                            MyReadAloudSpeed.number(preset, locale),
                        )
                        val selected = abs(MyReadAloudSpeed.of(shown) - preset) < 0.01f
                        if (selected) {
                            FilledTonalButton(
                                onClick = {
                                    dragging = null
                                    feature.setSpeed(preset)
                                },
                            ) {
                                Text(label, maxLines = 1)
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    dragging = null
                                    feature.setSpeed(preset)
                                },
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A control showing text, which an icon-sized button would clip (the player's private twin). */
@Composable
private fun MyTextControlButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp),
    ) {
        content()
    }
}
