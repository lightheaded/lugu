package io.github.lightheaded.lugu.playback

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.MediaProgress
import org.junit.Test

/** Where a press of Play starts an item. See [PlayStartPoints]. */
class PlayStartPointsTest {

    @Test
    fun `an item in progress resumes where it stopped`() {
        val start = PlayStartPoints.forPlay(progress(currentTimeSec = 842.5, isFinished = false))

        assertThat(start).isEqualTo(PlayStartPoint(positionSec = 842.5, restartedFromSec = null))
    }

    @Test
    fun `a finished item starts again from 0`() {
        val start = PlayStartPoints.forPlay(progress(currentTimeSec = 1_800.0, isFinished = true))

        assertThat(start).isEqualTo(PlayStartPoint(positionSec = 0.0, restartedFromSec = 1_800.0))
    }

    /** The tail rule marks an item finished a few seconds before its end. */
    @Test
    fun `a finished item short of its end also starts from 0`() {
        val start = PlayStartPoints.forPlay(progress(currentTimeSec = 1_797.0, isFinished = true))

        assertThat(start.positionSec).isEqualTo(0.0)
        assertThat(start.restartedFromSec).isEqualTo(1_797.0)
    }

    /** Position alone never decides: an unfinished item at its very end is not restarted. */
    @Test
    fun `an unfinished item at its end is not a restart`() {
        val start = PlayStartPoints.forPlay(progress(currentTimeSec = 1_800.0, isFinished = false))

        assertThat(start).isEqualTo(PlayStartPoint(positionSec = 1_800.0, restartedFromSec = null))
    }

    @Test
    fun `no progress starts at the fallback`() {
        assertThat(PlayStartPoints.forPlay(null)).isEqualTo(PlayStartPoint(0.0))
        assertThat(PlayStartPoints.forPlay(null, fallbackSec = 120.0)).isEqualTo(PlayStartPoint(120.0))
    }

    private fun progress(currentTimeSec: Double, isFinished: Boolean) = MediaProgress(
        libraryItemId = "item-1",
        currentTimeSec = currentTimeSec,
        durationSec = 1_800.0,
        progress = currentTimeSec / 1_800.0,
        isFinished = isFinished,
    )
}
