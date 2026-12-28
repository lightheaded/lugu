package io.github.lightheaded.lugu.feature.player

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.playback.PlayerUiState
import org.junit.Test

/** The mini player's bar answers for the thing its second line names. */
class MiniProgressTest {

    private val whole = PlayerUiState(positionSec = 100.0, durationSec = 1_000.0)

    @Test
    fun `with a chapter the bar shows the chapter`() {
        val state = whole.copy(
            chapter = Chapter(1, startSec = 50.0, endSec = 150.0, title = "Part 2"),
            chapterPositionSec = 50.0,
            chapterDurationSec = 100.0,
        )
        assertThat(miniProgress(state)).isEqualTo(0.5f)
        // A position a moment past the end of the chapter does not overfill it.
        assertThat(miniProgress(state.copy(chapterPositionSec = 101.0))).isEqualTo(1f)
    }

    @Test
    fun `with no chapter it shows the whole item`() {
        assertThat(miniProgress(whole)).isEqualTo(0.1f)
        assertThat(miniProgress(PlayerUiState())).isEqualTo(0f)
    }
}
