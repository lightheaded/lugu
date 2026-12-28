package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.Library
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.ui.CoverKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The start of a selection moves nothing. The row under the finger stays under the finger,
 * and no row changes its height or wraps its title in another way.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class SelectionLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private var selecting by mutableStateOf(false)

    private val calls = mutableListOf<String>()

    private fun draw(content: @Composable () -> Unit) = compose.setContent {
        MaterialTheme(colorScheme = lightColorScheme()) { Surface { content() } }
    }

    private fun assertNothingMoves(tag: String, title: String) {
        fun row() = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        fun text() = compose.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val rowBefore = row()
        val textBefore = text()
        selecting = true
        compose.waitForIdle()
        assertThat(row()).isEqualTo(rowBefore)
        assertThat(text()).isEqualTo(textBefore)
    }

    @Test
    fun `an episode row keeps its place`() {
        val title = "Riverton Dawn, and the long way round the bay to the old lighthouse"
        draw {
            EpisodeRowView(
                row = EpisodeRow(PodcastEpisode(id = "ep_1", libraryItemId = "li_pod", title = title), progress = null),
                selectionActive = selecting,
                isSelected = selecting,
                onOpen = {}, onPlay = {}, onToggle = {}, onDownload = {}, onRemoveDownload = {},
                onPlayNext = {}, onAddToQueue = {}, onSetFinished = {},
                cover = { RowCover(null, "li_pod", CoverKind.PODCAST) },
                modifier = Modifier.testTag("row"),
            )
        }
        assertNothingMoves("row", title)
    }

    private fun download(state: String) = DownloadStatus("li_1", null, "Riverton Dawn", null, state, 0.4f, 4, 10, null)

    @Test
    fun `a downloaded row keeps its place`() {
        draw {
            DownloadRowView(
                download = download(DownloadState.COMPLETED),
                selectionActive = selecting,
                isSelected = selecting,
                onOpen = {}, onToggle = {}, onRemove = {}, onRetry = {}, onExplain = {},
                modifier = Modifier.testTag("row"),
            )
        }
        assertNothingMoves("row", "Riverton Dawn")
    }

    @Test
    fun `a row of the download queue keeps its place, and a tap then picks it`() {
        draw {
            DownloadQueueRowView(
                download = download(DownloadState.WAITING),
                onOpen = { calls += "open" }, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
                handle = { Icon(Icons.Default.DragHandle, null, Modifier.size(40.dp)) },
                selectionActive = selecting,
                isSelected = selecting,
                onToggle = { calls += "toggle" },
                modifier = Modifier.testTag("row"),
            )
        }
        compose.onNodeWithText("Riverton Dawn").performTouchInput { longClick() }
        assertThat(calls).containsExactly("toggle")
        assertNothingMoves("row", "Riverton Dawn")
        compose.onNodeWithText("Riverton Dawn").performClick()
        assertThat(calls).containsExactly("toggle", "toggle")
    }

    @Test
    fun `the grid keeps its place, and the library chips stay in reach`() {
        val book = LibraryRow(
            LibraryItem(id = "li_1", libraryId = "lib_1", mediaType = MediaType.BOOK, title = "Lighthouse Wakes"),
            progress = null,
        )
        draw {
            LibraryContent(
                state = LibraryUiState(
                    libraries = listOf(
                        Library("lib_1", "Books", MediaType.BOOK, 0),
                        Library("lib_2", "More books", MediaType.BOOK, 1),
                    ),
                    selectedLibraryId = "lib_1",
                    items = listOf(book),
                    selectionActive = selecting,
                    selectedIds = if (selecting) setOf("li_1") else emptySet(),
                    loaded = true,
                ),
                queryText = "",
                coverUrlFor = { null },
                controls = LibraryControlActions({ calls += "library $it" }, {}, {}, {}, {}, {}),
                selection = LibrarySelectionActions(
                    onToggle = { calls += "toggle $it" },
                    onClear = {}, onSelectAll = {}, onDownload = {}, onAddToQueue = {}, onSetFinished = {},
                ),
                onOpenItem = { calls += "open $it" },
                onBrowse = { calls += "browse" },
                onOpenCollections = {},
                onOpenEpisodes = {},
                modifier = Modifier.testTag("row"),
            )
        }
        assertNothingMoves("row", "Lighthouse Wakes")
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        // The links are covered: neither a finger nor a screen reader reaches them.
        compose.onNodeWithText("Authors").assertDoesNotExist()
        compose.onNodeWithText("More books").performClick()
        compose.onNodeWithText("Lighthouse Wakes").performClick()
        assertThat(calls).containsExactly("library lib_2", "toggle li_1").inOrder()
    }

    @Test
    fun `the top bar of a selection is as tall as the bar it replaces`() {
        draw {
            if (selecting) {
                SelectionTopBar(1, onClear = {}, actions = emptyList(), modifier = Modifier.testTag("bar"))
            } else {
                PlainTopBar(Modifier.testTag("bar"))
            }
        }
        val before = compose.onNodeWithTag("bar").getUnclippedBoundsInRoot()
        selecting = true
        compose.waitForIdle()
        assertThat(compose.onNodeWithTag("bar").getUnclippedBoundsInRoot()).isEqualTo(before)
        compose.onNodeWithContentDescription("Leave selection").assertIsDisplayed()
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    private fun PlainTopBar(modifier: Modifier) =
        androidx.compose.material3.TopAppBar(title = { androidx.compose.material3.Text("Downloads") }, modifier = modifier)
}
