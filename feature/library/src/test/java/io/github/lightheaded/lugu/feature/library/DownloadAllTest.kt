package io.github.lightheaded.lugu.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadQueued
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.EpisodeBatch
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** "Download all episodes" and "Download new episodes" on a podcast's page. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DownloadAllTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the offer is what is not here yet, in the order of the list, and failed ones count`() {
        val rows = listOf(
            row("old", publishedAtMs = 1),
            row("here", publishedAtMs = 2, state = DownloadState.COMPLETED),
            row("waits", publishedAtMs = 3, state = DownloadState.WAITING),
            row("failed", publishedAtMs = 4, state = DownloadState.FAILED),
        )

        assertThat(downloadAllOffer(rows, EpisodeSort.NEWEST).episodeIds).containsExactly("failed", "old").inOrder()
        assertThat(downloadAllOffer(rows, EpisodeSort.OLDEST).episodeIds).containsExactly("old", "failed").inOrder()
    }

    @Test
    fun `the button asks first, and only the answer downloads`() {
        val offer = DownloadAllOffer(listOf("a", "b"), durationSec = 7_200.0)
        val asked = mutableListOf<DownloadAllOffer>()
        compose.setContent { MaterialTheme { DownloadAllRow(offer = offer, onDownloadAll = { asked += it }) } }

        compose.onNodeWithText("Download all episodes").performClick()
        assertThat(asked).isEmpty()
        compose.onNodeWithText("2 episodes are not on this phone yet (2h 0m)", substring = true).assertExists()

        compose.onNodeWithText("Download").performClick()
        assertThat(asked).containsExactly(offer)
    }

    @Test
    fun `with nothing left the button says so and does nothing`() {
        compose.setContent { MaterialTheme { DownloadAllRow(offer = DownloadAllOffer(), onDownloadAll = {}) } }

        compose.onNodeWithText("All episodes downloaded or queued").assertIsNotEnabled()
    }

    @Test
    fun `the switch waits for the store, then a tap on its words turns it on`() {
        val changes = mutableListOf<Boolean>()
        compose.setContent { MaterialTheme { DownloadNewEpisodesSwitch(enabled = false, onChange = { changes += it }) } }

        compose.onNodeWithText("Download new episodes").performClick()

        assertThat(changes).containsExactly(true)
    }

    @Test
    fun `the message says what the storage limit left out`() {
        val cap = 8L * 1024 * 1024 * 1024
        val some = downloadAllLine(EpisodeBatch(queued = listOf("a", "b"), noRoom = listOf("c"), capBytes = cap))
        val none = downloadAllLine(EpisodeBatch(queued = emptyList(), noRoom = listOf("c"), capBytes = cap))
        val offline = downloadAllLine(EpisodeBatch(queued = listOf("a"), outcome = DownloadQueued.WAITING_FOR_NETWORK))

        assertThat(some).startsWith("Downloading 2 episodes. 1 episode left out by the 8")
        assertThat(none).startsWith("No room under the 8")
        assertThat(offline).isEqualTo(QUEUED_OFFLINE_NOTE)
    }

    private fun row(id: String, publishedAtMs: Long, state: String? = null) = EpisodeRow(
        PodcastEpisode(id = id, libraryItemId = "li_show", title = id, publishedAtMs = publishedAtMs),
        null,
        state?.let {
            DownloadStatus(
                libraryItemId = "li_show",
                episodeId = id,
                title = id,
                author = null,
                state = it,
                percent = 0f,
                bytesDownloaded = 0,
                bytesTotal = 0,
                error = null,
            )
        },
    )
}
