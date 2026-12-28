package io.github.lightheaded.lugu.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.sync.ProgressJump
import io.github.lightheaded.lugu.playback.ContinuationNotice
import io.github.lightheaded.lugu.playback.RewindNotice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The notices about playback, which the shell shows on every screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlaybackNoticesTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = 10_000_000L
    private var jump by mutableStateOf<ProgressJump?>(null)
    private var rewind by mutableStateOf<RewindNotice?>(null)
    private var continuation by mutableStateOf<ContinuationNotice?>(null)
    private val undone = mutableListOf<ProgressJump>()
    private val played = mutableListOf<ContinuationNotice>()

    private fun show() = compose.setContent {
        MaterialTheme {
            val host = remember { SnackbarHostState() }
            SnackbarHost(host)
            PlaybackNotices(
                snackbarHostState = host,
                noticeMillis = 5_000L,
                jump = jump,
                rewind = rewind,
                continuation = continuation,
                onUndoJump = { undone += it; jump = null },
                onJumpGone = { jump = null },
                onRewindGone = { rewind = null },
                onPlayCued = { played += it; continuation = null },
                onContinuationGone = { continuation = null },
                nowMs = { now },
            )
        }
    }

    private fun gone(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    @Test
    fun `a rewind shows, and goes after its time`() {
        rewind = RewindNotice("Rewound 12s", now)
        show()
        compose.onNodeWithText("Rewound 12s").assertIsDisplayed()

        compose.mainClock.advanceTimeBy(6_000L)
        gone("Rewound 12s")
        assertThat(rewind).isNull()
    }

    @Test
    fun `a notice that shows late says when it happened`() {
        rewind = RewindNotice("Rewound 12s", now - 130_000L)
        show()
        compose.onNodeWithText("Rewound 12s · 2 min ago").assertIsDisplayed()
    }

    @Test
    fun `two notices at once each get their full time`() {
        jump = ProgressJump("book", null, fromSec = 10.0, toSec = 200.0, atMs = now)
        rewind = RewindNotice("Rewound 12s", now)
        show()
        compose.onNodeWithText("Jumped from 0:10 to 3:20").assertIsDisplayed()
        gone("Rewound 12s")

        compose.mainClock.advanceTimeBy(5_500L)
        compose.onNodeWithText("Rewound 12s").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(3_000L)
        compose.onNodeWithText("Rewound 12s").assertIsDisplayed()
    }

    @Test
    fun `undo is for the jump on screen`() {
        val shown = ProgressJump("book", null, fromSec = 10.0, toSec = 200.0, reason = "Skipped the intro", atMs = now)
        jump = shown
        show()
        compose.onNodeWithText("Skipped the intro from 0:10 to 3:20").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertThat(undone).containsExactly(shown)
    }

    @Test
    fun `a cued item offers play, and one that started gives only its reason`() {
        val cued = ContinuationNotice("next", null, "Next in the series", cued = true, atMs = now)
        continuation = cued
        show()
        compose.onNodeWithText("Next in the series — ready to play").assertIsDisplayed()
        compose.onNodeWithText("Play").performClick()
        compose.waitForIdle()
        assertThat(played).containsExactly(cued)

        assertThat(continuationText(cued.copy(cued = false))).isEqualTo("Next in the series")
        assertThat(continuationText(cued.copy(cued = false, reason = null))).isNull()
        assertThat(continuationText(cued.copy(reason = null))).isEqualTo("Ready to play")
    }

    @Test
    fun `the age is in the largest unit that fits`() {
        fun age(ms: Long) = noticeText("Rewound 12s", now, now + ms)
        assertThat(age(59_000L)).isEqualTo("Rewound 12s")
        assertThat(age(60_000L)).isEqualTo("Rewound 12s · 1 min ago")
        assertThat(age(3 * 3_600_000L)).isEqualTo("Rewound 12s · 3 h ago")
        assertThat(age(30 * 3_600_000L)).isEqualTo("Rewound 12s · 1 day ago")
        assertThat(age(72 * 3_600_000L)).isEqualTo("Rewound 12s · 3 days ago")
    }
}
