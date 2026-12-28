package io.github.lightheaded.lugu.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.ui.Status
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What a touch on the episode list does. The list is the Library tab of a podcast library. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class EpisodesPaneTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val dawn = row("ep_1", "Riverton Dawn")
    private val dusk = row("ep_2", "Riverton Dusk")

    private fun row(id: String, title: String) = AllEpisodesRow(
        row = EpisodeRow(PodcastEpisode(id = id, libraryItemId = "li_pod", title = title), progress = null),
        podcastTitle = "The Tidelands",
    )

    private fun draw(
        state: AllEpisodesUiState = AllEpisodesUiState(
            libraryId = "lib_pods",
            episodes = listOf(dawn, dusk),
            episodeCount = 2,
            loaded = true,
        ),
        libraryStatus: Status? = null,
    ) {
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Surface {
                    EpisodesPane(
                        state = state,
                        queryText = state.query,
                        library = EpisodesLibrary("lib_pods", status = libraryStatus),
                        actions = EpisodesActions(onFilterSelected = { calls += "filter ${it.id}" }),
                        rowActions = EpisodeRowActions(
                            onOpen = { calls += "open ${it.episodeId}" },
                            onPlay = { calls += "play ${it.episodeId}" },
                            onToggle = { calls += "toggle ${it.episodeId}" },
                        ),
                        selection = EpisodeSelectionActions(onClear = { calls += "clear" }),
                        browseLinks = { Text("Podcasts") },
                    )
                }
            }
        }
    }

    @Test
    fun `a tap opens the episode and never plays it`() {
        draw()
        compose.onNodeWithText("Riverton Dawn").performClick()
        assertThat(calls).containsExactly("open ep_1")
    }

    @Test
    fun `each row starts with its podcast's cover, and a tap on it opens the episode`() {
        draw()
        val covers = compose.onAllNodesWithTag(ROW_COVER_TAG, useUnmergedTree = true)
        covers.assertCountEquals(2)
        covers[1].performTouchInput { click() }
        assertThat(calls).containsExactly("open ep_2")
    }

    @Test
    fun `a long press picks the row`() {
        draw()
        compose.onNodeWithText("Riverton Dawn").performTouchInput { longClick() }
        assertThat(calls).containsExactly("toggle ep_1")
    }

    @Test
    fun `a selection covers the links with its bar, and a tap then picks`() {
        draw(
            AllEpisodesUiState(
                libraryId = "lib_pods",
                episodes = listOf(dawn, dusk),
                episodeCount = 2,
                selectionActive = true,
                selectedKeys = setOf(dawn.key),
                loaded = true,
            ),
        )
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Podcasts").assertDoesNotExist()
        compose.onNodeWithText("Riverton Dusk").performClick()
        compose.onNodeWithContentDescription("Leave selection").performClick()
        assertThat(calls).containsExactly("toggle ep_2", "clear").inOrder()
    }

    @Test
    fun `a sync failure shows and leaves the filters in reach`() {
        draw(libraryStatus = Status.Problem("Could not reach the server"))
        compose.onNodeWithText("Could not reach the server").assertIsDisplayed()
        compose.onNodeWithText(ListFilter.ALL.label).performClick()
        assertThat(calls).containsExactly("filter ${ListFilter.ALL.id}")
    }
}
