package io.github.lightheaded.lugu.feature.library

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The primary button's words, which must never offer "Resume" on a finished book. */
class PlayLabelTest {

    private val tenHours = 10 * 3600.0

    @Test
    fun `no progress plays`() {
        assertThat(playLabel(isFinished = false, positionSec = 0.0, durationSec = tenHours)).isEqualTo("Play")
    }

    @Test
    fun `a finished item plays from the start, wherever its position is`() {
        assertThat(playLabel(isFinished = true, positionSec = tenHours, durationSec = tenHours))
            .isEqualTo("Play from the start")
        assertThat(playLabel(isFinished = true, positionSec = 0.0, durationSec = tenHours))
            .isEqualTo("Play from the start")
    }

    @Test
    fun `progress resumes and says the time left`() {
        val position = tenHours - (8 * 3600.0 + 51 * 60.0)
        assertThat(playLabel(isFinished = false, positionSec = position, durationSec = tenHours))
            .isEqualTo("Resume · 8h 51m left")
    }

    @Test
    fun `a finished episode row says it plays from the start`() {
        assertThat(rowPlayDescription("Episode One", isFinished = true)).isEqualTo("Play Episode One from the start")
        assertThat(rowPlayDescription("Episode One", isFinished = false)).isEqualTo("Play Episode One")
    }

    @Test
    fun `a finished item shows the Replay icon`() {
        assertThat(playIcon(isFinished = true)).isEqualTo(Icons.Default.Replay)
        assertThat(playIcon(isFinished = false)).isEqualTo(Icons.Default.PlayArrow)
    }

    @Test
    fun `no duration resumes without a time`() {
        assertThat(playLabel(isFinished = false, positionSec = 120.0, durationSec = 0.0)).isEqualTo("Resume")
    }
}
