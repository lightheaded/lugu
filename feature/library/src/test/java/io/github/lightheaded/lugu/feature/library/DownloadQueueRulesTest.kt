package io.github.lightheaded.lugu.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.DownloadWait
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The size of the queue, the rule it waits for, and the room that the words get. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// The width of a Galaxy S25, where the old words were cut.
@Config(sdk = [34], qualifiers = "w360dp-h780dp-480dpi")
class DownloadQueueRulesTest {

    @get:Rule
    val compose = createComposeRule()

    private val mb = 1024L * 1024

    private fun row(
        state: String,
        total: Long = 100 * mb,
        done: Long = 0,
        durationSec: Double = 0.0,
        hasManifest: Boolean = true,
    ) = DownloadStatus(
        libraryItemId = "li_1",
        episodeId = null,
        title = "Lighthouse Wakes",
        author = "James T. R. Corven",
        state = state,
        percent = if (total > 0) done.toFloat() / total else 0f,
        bytesDownloaded = done,
        bytesTotal = total,
        error = null,
        hasManifest = hasManifest,
        durationSec = durationSec,
    )

    private fun rules(
        wait: DownloadWait,
        state: String = DownloadState.QUEUED,
        settings: DownloadSettings = DownloadSettings(),
        downloadsNow: Boolean = false,
    ) = queueRulesOf(listOf(row(state)), wait, settings, downloadsNow)

    @Test
    fun `the size is what is left, and a failed row is not in it`() {
        val size = queueSizeOf(
            listOf(
                row(DownloadState.DOWNLOADING, done = 40 * mb),
                row(DownloadState.WAITING),
                row(DownloadState.PAUSED, done = 10 * mb),
                row(DownloadState.FAILED),
            ),
        )
        assertThat(size).isEqualTo(QueueSize(250 * mb, isEstimate = false))
        assertThat(size.label).isEqualTo("250 MB")
    }

    @Test
    fun `an item with no size yet makes the figure an estimate from its length`() {
        val size = queueSizeOf(listOf(row(DownloadState.WAITING, total = 0, durationSec = 3_600.0, hasManifest = false)))
        assertThat(size).isEqualTo(QueueSize(28_800_000, isEstimate = true))
        assertThat(size.label).startsWith("about ")
        assertThat(queueSizeOf(listOf(row(DownloadState.WAITING, total = 0))).label).isNull()
    }

    @Test
    fun `the line names the one thing that holds the queue`() {
        assertThat(rules(DownloadWait(wifi = true)))
            .isEqualTo(QueueRules("Waiting for Wi-Fi. You are on mobile data.", QueueRules.Action.DOWNLOAD_NOW))
        assertThat(rules(DownloadWait(charger = true)))
            .isEqualTo(QueueRules("Waiting for a charger", QueueRules.Action.DOWNLOAD_NOW))
        assertThat(rules(DownloadWait(wifi = true, charger = true)).line).isEqualTo("Waiting for Wi-Fi and a charger")
    }

    /** No tap can bring a network, so there is no button that promises one. */
    @Test
    fun `with no network there is nothing to lift`() {
        assertThat(rules(DownloadWait(network = true)))
            .isEqualTo(QueueRules("Waiting for a network", QueueRules.Action.NONE))
    }

    @Test
    fun `a paused queue waits for nothing`() {
        assertThat(rules(DownloadWait(wifi = true), state = DownloadState.PAUSED))
            .isEqualTo(QueueRules("Downloads on Wi-Fi only", QueueRules.Action.NONE))
    }

    @Test
    fun `a queue that downloads now can go back to the rules`() {
        assertThat(rules(DownloadWait(), DownloadState.DOWNLOADING, downloadsNow = true).action)
            .isEqualTo(QueueRules.Action.UNDO)
        val noRules = DownloadSettings(wifiOnly = false)
        assertThat(rules(DownloadWait(), DownloadState.DOWNLOADING, noRules, downloadsNow = true).action)
            .isEqualTo(QueueRules.Action.NONE)
    }

    /** Mobile data has no Undo, so the tap says the size first. */
    @Test
    fun `download now asks first, with the size`() {
        var started = 0
        compose.setContent {
            MaterialTheme {
                QueueRulesRow(
                    rules = rules(DownloadWait(wifi = true)),
                    size = QueueSize(250 * mb, isEstimate = false),
                    settings = DownloadSettings(),
                    onDownloadNow = { started++ },
                    onUndo = {},
                )
            }
        }
        compose.onNodeWithText("Download now").performClick()
        compose.onNodeWithText("The queue has 250 MB left.", substring = true).assertExists()
        assertThat(started).isEqualTo(0)
        compose.onNodeWithText("Cancel").performClick()
        assertThat(started).isEqualTo(0)
    }

    private fun assertRowShowsAllOf(download: DownloadStatus, wait: DownloadWait) {
        compose.setContent {
            val density = LocalDensity.current
            // A step above the default, as many people have it.
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.15f)) {
                MaterialTheme {
                    Surface {
                        DownloadQueueRowView(
                            download = download, wait = wait,
                            onOpen = {}, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
                            handle = if (download.isMovable) ({}) else null,
                        )
                    }
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(queueStatusLine(download, wait), useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        assertThat(results.single().isLineEllipsized(0)).isFalse()
    }

    @Test
    fun `the longest wait fits a row of a narrow phone`() =
        assertRowShowsAllOf(row(DownloadState.QUEUED), DownloadWait(wifi = true, charger = true))

    @Test
    fun `a row with no manifest fits too, beside its drag handle`() =
        assertRowShowsAllOf(row(DownloadState.WAITING, total = 0, hasManifest = false), DownloadWait())

    @Test
    fun `a paused row fits beside its drag handle`() =
        assertRowShowsAllOf(row(DownloadState.PAUSED, total = 888 * mb, done = 400 * mb), DownloadWait())

    @Test
    fun `a queued row that has some bytes fits beside its drag handle`() =
        assertRowShowsAllOf(row(DownloadState.WAITING, total = 888 * mb, done = 400 * mb), DownloadWait())

    @Test
    fun `a running row fits`() =
        assertRowShowsAllOf(row(DownloadState.DOWNLOADING, total = 888 * mb, done = 400 * mb), DownloadWait())
}
