package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.QueueItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The real queue list under a finger. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class QueueDragTest {

    @get:Rule
    val compose = createComposeRule()

    private var items by mutableStateOf<List<QueueItem>>(emptyList())
    private var selecting by mutableStateOf(false)
    private val moves = mutableListOf<Pair<String, List<String>>>()
    private val opened = mutableListOf<String>()
    private val played = mutableListOf<String>()

    private fun item(number: Int) = QueueItem(
        libraryItemId = "b$number",
        episodeId = null,
        title = "Volume $number",
        author = "James T. R. Corven",
        mediaType = MediaType.BOOK,
        durationSec = 3_600.0,
        coverPath = null,
        isDownloaded = false,
        currentTimeSec = 0.0,
        isSuggestion = false,
    )

    private fun show(count: Int) {
        items = (1..count).map(::item)
        compose.setContent {
            MaterialTheme {
                ReorderableQueue(
                    items = items,
                    downloads = emptyMap(),
                    selectionActive = selecting,
                    selectedIds = emptySet(),
                    onOpen = { opened += it.rowKey },
                    onPlay = { played += it.rowKey },
                    onDownload = {},
                    onRemoveDownload = {},
                    onRemove = {},
                    onMove = { key, order -> moves += key to order },
                    onToggleSelection = {},
                    modifier = Modifier.height(400.dp).testTag("list"),
                )
            }
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) = compose.onNodeWithTag("list").performTouchInput(block)

    private fun keys(vararg numbers: Int) = numbers.map { "b$it#" }

    /** The height of one row, from the places of the first two. */
    private fun rowHeight(): Float {
        val tops = compose.onAllNodesWithTag(QUEUE_HANDLE_TAG, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.positionInRoot.y }
        return tops[1] - tops[0]
    }

    @Test
    fun `the handle has a full touch target`() {
        show(2)
        compose.onAllNodesWithTag(QUEUE_HANDLE_TAG, useUnmergedTree = true).onFirst()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `a drag by the handle reorders with no long press, in one write`() {
        show(4)
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row / 2))
            repeat(8) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
            up()
        }
        compose.waitForIdle()
        assertThat(moves).containsExactly("b1#" to keys(2, 3, 1, 4))
        assertThat(opened).isEmpty()
        assertThat(played).isEmpty()
    }

    @Test
    fun `a quick drag beside the handle scrolls, and a long press there reorders`() {
        show(4)
        val row = rowHeight()
        val besideHandle = Offset(with(compose.density) { 150.dp.toPx() }, row / 2)
        touch {
            down(besideHandle)
            repeat(4) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
            up()
        }
        compose.waitForIdle()
        assertThat(moves).isEmpty()

        touch {
            down(besideHandle)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 50)
            repeat(4) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
            up()
        }
        compose.waitForIdle()
        assertThat(moves).containsExactly("b1#" to keys(2, 1, 3, 4))
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a tap on a row opens it, on its handle too, and never plays`() {
        show(3)
        compose.onNodeWithText("Volume 2").performClick()
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row / 2))
            up()
        }
        compose.waitForIdle()
        assertThat(opened).containsExactly("b2#", "b1#").inOrder()
        assertThat(played).isEmpty()
        assertThat(moves).isEmpty()
    }

    @Test
    fun `a finger that holds still at the bottom edge scrolls to the end of the list`() {
        show(30)
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row / 2))
            repeat(10) { moveBy(Offset(0f, (height - row) / 10), delayMillis = 16) }
        }
        // The finger does not move any more. The list stops by itself, or this never ends.
        compose.waitForIdle()
        compose.onNodeWithText("Volume 30").assertExists()
        assertThat(moves).isEmpty()
        touch { up() }
        compose.waitForIdle()
        assertThat(moves).hasSize(1)
        assertThat(moves.single().first).isEqualTo("b1#")
        assertThat(moves.single().second.takeLast(3)).isEqualTo(keys(29, 30, 1))
        assertThat(moves.single().second).hasSize(30)
    }

    @Test
    fun `the first row does not scroll the list just because it is held at the edge`() {
        show(30)
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row / 2))
            moveBy(Offset(0f, row / 3), delayMillis = 16)
            moveBy(Offset(0f, -row / 3), delayMillis = 16)
            up()
        }
        compose.waitForIdle()
        assertThat(moves).isEmpty()
    }

    @Test
    fun `an entry that leaves during a drag does not change which row moves`() {
        show(5)
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row * 2.5f))
            repeat(4) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
        }
        compose.waitForIdle()
        items = items.drop(1)
        compose.waitForIdle()
        touch { up() }
        compose.waitForIdle()
        // The rows moved up by one under the finger, so the held row is over the last place.
        assertThat(moves).containsExactly("b3#" to keys(2, 4, 5, 3))
    }

    @Test
    fun `a cancelled drag, or one whose row left, writes nothing`() {
        show(4)
        val row = rowHeight()
        touch {
            down(Offset(24.dp.toPx(), row / 2))
            repeat(8) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
            cancel()
        }
        compose.waitForIdle()
        assertThat(moves).isEmpty()
        val tops = (1..4).map { compose.onNodeWithText("Volume $it").fetchSemanticsNode().positionInRoot.y }
        assertThat(tops).isInOrder()

        touch {
            down(Offset(24.dp.toPx(), row / 2))
            repeat(4) { moveBy(Offset(0f, row / 4), delayMillis = 16) }
        }
        compose.waitForIdle()
        items = items.drop(1)
        compose.waitForIdle()
        touch { up() }
        compose.waitForIdle()
        assertThat(moves).isEmpty()
        assertThat(opened).isEmpty()
    }

    @Test
    fun `no drag starts in selection mode`() {
        selecting = true
        show(4)
        touch {
            down(Offset(24.dp.toPx(), 30.dp.toPx()))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 50)
            repeat(4) { moveBy(Offset(0f, 30.dp.toPx()), delayMillis = 16) }
            up()
        }
        compose.waitForIdle()
        assertThat(moves).isEmpty()
    }
}
