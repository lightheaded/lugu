package io.github.lightheaded.lugu.feature.library

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.lightheaded.lugu.core.model.formatLengthCompact

/**
 * What the primary play button says: "Play", "Play from the start", or "Resume · 8h 51m left".
 *
 * Finished comes first, because a finished item sits at its end and "Resume" there would
 * play the last second and stop. A press on a finished item starts it at 0 (see
 * `PlayStartPoints` in the playback module), and the words say so. The time left is in the
 * button so that the page needs no second line to say how far in somebody is. Without a
 * known duration it is plain "Resume", because "0s left" reads as a book about to end.
 */
internal fun playLabel(isFinished: Boolean, positionSec: Double, durationSec: Double): String {
    if (isFinished) return PLAY_FROM_START
    if (positionSec <= 0.0) return "Play"
    val leftSec = durationSec - positionSec
    if (durationSec <= 0.0 || leftSec <= 0.0) return "Resume"
    return "Resume · ${formatLengthCompact(leftSec)} left"
}

/** The play icon: Replay on a finished item, which plays from the start. */
internal fun playIcon(isFinished: Boolean): ImageVector =
    if (isFinished) Icons.Default.Replay else Icons.Default.PlayArrow

/**
 * What a screen reader says for one episode row's play button. Named after the episode, so
 * that a list does not read the same word on every row, and "from the start" on a finished
 * one, which is what the press does.
 */
internal fun rowPlayDescription(title: String, isFinished: Boolean): String =
    if (isFinished) "Play $title from the start" else "Play $title"

internal const val PLAY_FROM_START = "Play from the start"
