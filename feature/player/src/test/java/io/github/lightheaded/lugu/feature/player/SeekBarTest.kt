package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.Chapter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The seek bar keeps its size, whatever it draws. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SeekBarTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `chapter ticks do not change the height of the seek bar`() {
        var chapters by mutableStateOf(emptyList<Chapter>())
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(320.dp).testTag(BAR)) {
                    SeekBar(
                        scrubbing = null,
                        positionSec = 130.0,
                        durationSec = 400.0,
                        onScrub = {},
                        onScrubFinished = {},
                        chapters = chapters,
                    )
                }
            }
        }
        val plain = compose.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height
        chapters = List(4) { Chapter(it, it * 100.0, (it + 1) * 100.0, "Part ${it + 1}") }
        compose.waitForIdle()

        assertThat(compose.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height).isEqualTo(plain)
    }

    private companion object {
        const val BAR = "bar"
    }
}
