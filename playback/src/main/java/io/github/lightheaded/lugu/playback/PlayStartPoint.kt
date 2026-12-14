package io.github.lightheaded.lugu.playback

import io.github.lightheaded.lugu.core.model.MediaProgress

/**
 * Where a play request starts an item, and whether that start is a restart.
 *
 * [restartedFromSec] is the stored position of a finished item that plays again from the
 * start. It is null for every other start.
 */
data class PlayStartPoint(val positionSec: Double, val restartedFromSec: Double? = null)

/**
 * The rule for where an item starts: at its stored position, unless it is finished.
 *
 * A finished item sits at its end, or in the last seconds of it. To resume it there plays
 * one second and stops, so the listener could not play a finished episode or book again.
 * A finished item therefore starts at 0. The decision reads the finished mark, not the
 * position, because a finished item need not be exactly at its duration: the tail rule
 * marks it a few seconds before the end, and a server copy can say finished at any place.
 *
 * The decision itself writes nothing. When the item loads, the service saves the position
 * 0 as usual, and the finished mark stays on. The mark goes with the first position that
 * the new listening writes after 0 (see `LuguPlaybackService.persistPosition`), so an item
 * that is only cued — a continuation that the listener declines — stays finished.
 */
object PlayStartPoints {

    /** [fallbackSec] is used when there is no stored progress at all. */
    fun forPlay(progress: MediaProgress?, fallbackSec: Double = 0.0): PlayStartPoint = when {
        progress == null -> PlayStartPoint(fallbackSec)
        progress.isFinished -> PlayStartPoint(positionSec = 0.0, restartedFromSec = progress.currentTimeSec)
        else -> PlayStartPoint(progress.currentTimeSec)
    }
}
