package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.QueueItem
import io.github.lightheaded.lugu.core.sync.ShelfEntry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A long author gives way to the length, in the rows and on the cards.
 *
 * Native graphics, because the legacy mode of Robolectric draws each character 1 px wide, and
 * then no text is ever too long for its line.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class LengthLineTest {

    @get:Rule
    val compose = createComposeRule()

    private val author = "Benjamin Quillfeather, Anthony Marrowstone and the whole company"
    private val seconds = 22 * 3600.0 + 35 * 60

    private fun draw(fontScale: Float = 1f, content: @Composable () -> Unit) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MaterialTheme { Surface { content() } }
        }
    }

    /** The width a text got on the screen, less the width it needs. Below zero, it is cut. */
    private fun spareWidthOf(text: String): Float {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return node.boundsInRoot.width - results.single().multiParagraph.intrinsics.maxIntrinsicWidth
    }

    private fun assertOnlyTheAuthorIsCut() {
        assertThat(spareWidthOf(" · 22h 35m")).isAtLeast(0f)
        assertThat(spareWidthOf(author)).isLessThan(0f)
    }

    @Test
    fun `a card keeps the length`() {
        val book = LibraryItem(
            id = "li_1", libraryId = "lib_1", mediaType = MediaType.BOOK,
            title = "Riverton Dawn", authorName = author, durationSec = seconds,
        )
        draw { ItemCard(LibraryRow(book, null), null, onClick = {}, modifier = Modifier.width(140.dp)) }
        assertOnlyTheAuthorIsCut()
    }

    @Test
    fun `a queue row keeps the length`() {
        val item = QueueItem(
            libraryItemId = "li_1", episodeId = null, title = "Riverton Dawn", author = author,
            mediaType = MediaType.BOOK, durationSec = seconds, coverPath = null,
            isDownloaded = false, currentTimeSec = 0.0, isSuggestion = false,
        )
        draw {
            QueueRowView(
                item = item, download = null, position = 1, onTap = {}, onPlay = {}, onDownload = {},
                onRemoveDownload = {}, onRemove = {}, onMoveUp = null, onMoveDown = null,
            )
        }
        assertOnlyTheAuthorIsCut()
    }

    private val download = DownloadStatus(
        "li_1", null, "Riverton Dawn", author, DownloadState.COMPLETED, 1f, 10, 10, null, durationSec = seconds,
    )

    @Composable
    private fun Downloaded() = DownloadRowView(
        download = download, selectionActive = false, isSelected = false,
        onOpen = {}, onToggle = {}, onRemove = {}, onRetry = {}, onExplain = {},
    )

    @Test
    fun `a downloaded row keeps the length`() {
        draw { Downloaded() }
        assertOnlyTheAuthorIsCut()
    }

    @Test
    fun `the length survives the largest font`() {
        draw(fontScale = 2f) { Downloaded() }
        assertOnlyTheAuthorIsCut()
    }

    @Test
    fun `a podcast has no length, and only its episodes do`() {
        val show = LibraryItem(
            id = "p1", libraryId = "lib_1", mediaType = MediaType.PODCAST, title = "Night Shift Radio", durationSec = seconds,
        )
        assertThat(show.lengthLabel).isNull()
        val card = ShelfCard(ShelfEntry(show, episodeId = "e1", episodeTitle = "One", playedDurationSec = 1800.0), null)
        assertThat(card.length).isEqualTo("30m")
    }
}
