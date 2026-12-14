package com.chmouel.liseur.mytts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.tts.SpeechReadAloud
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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

    /** The slowest offered speed; the playback stall budget is scaled by it. */
    fun minimum(): Float = STEPS.first()

    /** The offered speed nearest [stored], so a value from an older or edited backup still plays. */
    fun of(stored: Float): Float =
        if (stored.isNaN()) 1f else STEPS.minBy { abs(it - stored) }

    /** "1", "1.3" or "0,5": the number as [locale] writes it, without trailing zeros. */
    fun number(speed: Float, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(speed)

    /** The next step after [current], wrapping at the ends: what the media-key cycle sends. */
    fun next(current: Float): Float {
        val snapped = of(current)
        val index = STEPS.indexOf(snapped)
        return STEPS[(index + 1) % STEPS.size]
    }

    /** "1.3×" for the media-session display name. */
    fun commandLabel(speed: Float, locale: Locale = Locale.getDefault()): String =
        number(of(speed), locale) + "×"
}

/** Fork hook: the read-aloud speed control, a slider from 0.5x to 3x in 0.1 steps. */
@Composable
internal fun MySpeedButton(feature: SpeechReadAloud) {
    val scope = rememberCoroutineScope()
    val speed by feature.speed.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val description = stringResource(R.string.read_aloud_speed)
    var open by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: speed
    Box {
        MyTextControlButton(description, { open = true }) {
            Text(
                stringResource(
                    R.string.read_aloud_speed_value,
                    MyReadAloudSpeed.number(speed, locale),
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = {
                open = false
                dragging = null
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(
                        R.string.read_aloud_speed_value,
                        MyReadAloudSpeed.number(shown, locale),
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = (shown * 10).roundToInt().toFloat(),
                    onValueChange = { dragging = it.roundToInt() / 10f },
                    onValueChangeFinished = {
                        dragging?.let { chosen ->
                            dragging = null
                            scope.launch { feature.setSpeed(chosen) }
                        }
                    },
                    valueRange = 5f..30f,
                    steps = 24,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(1f, 1.5f, 2f).forEach { preset ->
                        TextButton(
                            onClick = {
                                dragging = null
                                scope.launch { feature.setSpeed(preset) }
                            },
                        ) {
                            Text(
                                stringResource(
                                    R.string.read_aloud_speed_value,
                                    MyReadAloudSpeed.number(preset, locale),
                                ),
                            )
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
