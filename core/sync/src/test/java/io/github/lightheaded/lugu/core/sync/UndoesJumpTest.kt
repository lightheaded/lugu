package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.MediaProgress
import org.junit.Test

/** An Undo that comes late must not write over newer listening. */
class UndoesJumpTest {

    private val at = 1_000_000L
    private val jump = ProgressJump("book", null, fromSec = 500.0, toSec = 2_000.0, atMs = at)

    private fun row(positionSec: Double, finished: Boolean = false, writtenAt: Long = at) =
        MediaProgress("book", currentTimeSec = positionSec, durationSec = 9_000.0, isFinished = finished, lastUpdateMs = writtenAt)

    @Test
    fun `it applies where the jump landed, and as far on as playback can have come`() {
        assertThat(undoesJump(jump, 2_000.0, at + 1_000L)).isTrue()
        assertThat(undoesJump(jump, 2_600.0, at + 600_000L)).isTrue()
        // A small skip back after the jump is still the same listening.
        assertThat(undoesJump(jump, 1_970.0, at + 5_000L)).isTrue()
    }

    @Test
    fun `it does not apply to a position that playback cannot explain`() {
        assertThat(undoesJump(jump, 7_000.0, at + 60_000L)).isFalse()
        assertThat(undoesJump(jump, 900.0, at + 60_000L)).isFalse()
    }

    @Test
    fun `a skip that ended the episode can be undone, and a later finished mark stays`() {
        assertThat(undoesJump(jump, row(9_000.0, finished = true, writtenAt = at + 2_000L), at + 300_000L)).isTrue()
        assertThat(undoesJump(jump, row(9_000.0, finished = true, writtenAt = at + 200_000L), at + 300_000L)).isFalse()
        assertThat(undoesJump(jump, row(2_100.0), at + 300_000L)).isTrue()
    }
}
