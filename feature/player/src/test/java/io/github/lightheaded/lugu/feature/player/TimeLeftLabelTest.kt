package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.sync.TimeLabel
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The time at the end of the seek bar, and what a tap on it does. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TimeLeftLabelTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a tap goes through the three answers and back`() {
        assertThat(nextTimeLabel(TimeLabel.REMAINING, 1.5f)).isEqualTo(TimeLabel.REMAINING_AT_SPEED)
        assertThat(nextTimeLabel(TimeLabel.REMAINING_AT_SPEED, 1.5f)).isEqualTo(TimeLabel.END_TIME)
        assertThat(nextTimeLabel(TimeLabel.END_TIME, 1.5f)).isEqualTo(TimeLabel.REMAINING)
    }

    @Test
    fun `at normal speed the time at the speed is skipped`() {
        assertThat(nextTimeLabel(TimeLabel.REMAINING, 1f)).isEqualTo(TimeLabel.END_TIME)
        // The choice was made at another speed. The label says the same time once, not twice.
        assertThat(shownTimeLabel(TimeLabel.REMAINING_AT_SPEED, 1f)).isEqualTo(TimeLabel.REMAINING)
        assertThat(shownTimeLabel(TimeLabel.REMAINING_AT_SPEED, 1.2f)).isEqualTo(TimeLabel.REMAINING_AT_SPEED)
    }

    @Test
    fun `an end on another day names the day`() {
        Locale.setDefault(Locale.US)
        fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val clock = { _: Long -> "1:00" }

        assertThat(endTimeText(at(28, 23), at(28, 20), ZoneOffset.UTC, clock)).isEqualTo("1:00")
        assertThat(endTimeText(at(29, 1), at(28, 20), ZoneOffset.UTC, clock)).isEqualTo("Tue 1:00")
    }

    @Test
    fun `the end time stands still until the end really moves`() {
        assertThat(steadyEndMs(null, 60_000L)).isEqualTo(60_000L)
        assertThat(steadyEndMs(60_000L, 59_600L)).isEqualTo(60_000L)
        assertThat(steadyEndMs(60_000L, 75_000L)).isEqualTo(75_000L)
    }

    @Test
    fun `the bar keeps its height through every answer, and each one is spoken`() {
        var label by mutableStateOf(TimeLabel.REMAINING)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(320.dp).testTag(BAR)) {
                    SeekBar(
                        scrubbing = null,
                        positionSec = 0.0,
                        durationSec = 5_400.0,
                        onScrub = {},
                        onScrubFinished = {},
                        speed = 1.5f,
                        timeLabel = label,
                        onTimeLabel = { label = it },
                    )
                }
            }
        }
        val height = compose.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height
        compose.onNodeWithContentDescription("1 h 30 min left").performClick()
        compose.onNodeWithText("-1:00:00 at 1.5x").assertIsDisplayed()
        assertThat(compose.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height).isEqualTo(height)

        compose.onNodeWithContentDescription("1 h left at 1.5 times speed").performClick()
        compose.onNodeWithText("Ends ", substring = true).assertIsDisplayed()
        assertThat(compose.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height).isEqualTo(height)

        compose.onNodeWithContentDescription("Ends at ", substring = true).performClick()
        compose.onNodeWithText("-1:30:00").assertIsDisplayed()
    }

    private companion object {
        const val BAR = "bar"
    }
}
