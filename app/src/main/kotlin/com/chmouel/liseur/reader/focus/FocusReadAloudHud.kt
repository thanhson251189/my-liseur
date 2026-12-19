package com.chmouel.liseur.reader.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.chrome.ChromeCard

/**
 * Fork feature (MY_CHANGES.md, docs/fork/focus-translation.md): the bottom pill
 * while Focus Reading follows Read aloud. The voice owns the sentence, so only
 * previous / play-pause / next remain; speed and manual-auto switching stay in
 * the read-aloud controls so the two surfaces cannot disagree about who is
 * speaking.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusReadAloudPill(
    state: FocusReadingState,
    theme: ReaderTheme,
    eInk: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    ChromeCard(
        theme = theme,
        modifier = Modifier.widthIn(max = 420.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FocusControlButton(onClick = onPrevious) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.read_aloud_previous_sentence),
                    )
                }
                FocusPlayPauseButton(
                    playing = state.playing,
                    theme = theme,
                    eInk = eInk,
                    onPlay = onPlay,
                    onPause = onPause,
                )
                FocusControlButton(onClick = onNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.read_aloud_next_sentence),
                    )
                }
            }
        }
    }
}
