package io.github.lightheaded.lugu.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The episode page leads to the podcast's episodes, and to its author when the feed names one (issue #2). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class EpisodePageLinkTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private val openedShows = mutableListOf<String>()

    @Test
    fun `a tap on All episodes opens the podcast, with or without an author`() {
        show(author = null)

        compose.onNodeWithText("All episodes").performClick()

        assertThat(openedShows).containsExactly("li_show")
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a tap on the author opens the author's page`() {
        show(author = "Harbour Radio")

        compose.onNodeWithText("Harbour Radio").performClick()

        assertThat(opened).containsExactly("Harbour Radio")
    }

    @Test
    fun `a podcast with no author has no author line`() {
        show(author = null)

        compose.onAllNodesWithText("Harbour Radio").assertCountEquals(0)
    }

    private fun show(author: String?) {
        val episode = PodcastEpisode(id = "ep_7", libraryItemId = "li_show", title = "The night ferry")
        compose.setContent {
            MaterialTheme {
                EpisodeDetail(
                    state = EpisodeUiState(showItemId = "li_show", showAuthor = author, episode = episode, loaded = true),
                    episode = episode,
                    onPlay = {},
                    onDownload = {},
                    onRemoveDownload = {},
                    onPlayNext = {},
                    onAddToQueue = {},
                    onSetFinished = {},
                    onOpenShow = { openedShows += it },
                    onOpenAuthor = { opened += it },
                )
            }
        }
    }
}
