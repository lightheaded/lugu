package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadQueued
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.DownloadWait
import org.junit.Test

/**
 * The words of a queue row, and of a download tap that went into the queue.
 *
 * A bar at 0% looks the same for "waits its turn", "waits for the network" and "paused",
 * so the line has to name the state. A tap with no network must say "queued" and never the
 * network stack's own words.
 */
class DownloadQueueLineTest {

    private fun download(
        state: String,
        percent: Float = 0f,
        bytesTotal: Long = 0,
        hasManifest: Boolean = true,
    ) = DownloadStatus(
        libraryItemId = "li_1",
        episodeId = null,
        title = "Lighthouse Wakes",
        author = "James T. R. Corven",
        state = state,
        percent = percent,
        bytesDownloaded = (bytesTotal * percent).toLong(),
        bytesTotal = bytesTotal,
        error = null,
        hasManifest = hasManifest,
    )

    @Test
    fun `a running download says how far it got and of how much`() {
        assertThat(queueStatusLine(download(DownloadState.DOWNLOADING, 0.35f, 300L * 1024 * 1024)))
            .isEqualTo("35% of 300 MB")
    }

    @Test
    fun `a row queued with no network says what it waits for`() {
        assertThat(queueStatusLine(download(DownloadState.WAITING, hasManifest = false)))
            .isEqualTo("Waiting for a network")
    }

    @Test
    fun `a row that waits its turn says queued and its size`() {
        assertThat(queueStatusLine(download(DownloadState.WAITING, bytesTotal = 2L * 1024 * 1024 * 1024)))
            .isEqualTo("Queued · 2.0 GB")
        assertThat(queueStatusLine(download(DownloadState.WAITING))).isEqualTo("Queued")
    }

    @Test
    fun `a paused row says paused and keeps its progress`() {
        assertThat(queueStatusLine(download(DownloadState.PAUSED, 0.5f, 100L * 1024 * 1024)))
            .isEqualTo("Paused · 50%")
        assertThat(queueStatusLine(download(DownloadState.PAUSED))).isEqualTo("Paused")
    }

    @Test
    fun `a row that Media3 holds and has not started names the one thing it waits for`() {
        val held = download(DownloadState.QUEUED)
        assertThat(queueStatusLine(held, DownloadWait(wifi = true))).isEqualTo("Waiting for Wi-Fi")
        assertThat(queueStatusLine(held, DownloadWait(charger = true))).isEqualTo("Waiting for a charger")
        assertThat(queueStatusLine(held, DownloadWait(network = true))).isEqualTo("Waiting for a network")
        assertThat(queueStatusLine(held, DownloadWait(wifi = true, charger = true)))
            .isEqualTo("Waiting for Wi-Fi, charger")
        assertThat(queueStatusLine(held)).isEqualTo("Starting")
    }

    @Test
    fun `only rows that wait their turn can move`() {
        assertThat(download(DownloadState.WAITING).isMovable).isTrue()
        assertThat(download(DownloadState.PAUSED).isMovable).isTrue()
        assertThat(download(DownloadState.FAILED).isMovable).isTrue()
        assertThat(download(DownloadState.DOWNLOADING).isMovable).isFalse()
        assertThat(download(DownloadState.QUEUED).isMovable).isFalse()
        assertThat(download(DownloadState.COMPLETED).isMovable).isFalse()
    }

    @Test
    fun `a tap with no network says queued, and never the host`() {
        val note = queuedNote(DownloadQueued.WAITING_FOR_NETWORK)

        assertThat(note).isEqualTo(QUEUED_OFFLINE_NOTE)
        assertThat(note).startsWith("Queued")
        assertThat(note!!.lowercase()).doesNotContain("host")
    }

    @Test
    fun `a tap in an ended session says when it starts`() {
        assertThat(queuedNote(DownloadQueued.WAITING_FOR_SIGN_IN)).isEqualTo(QUEUED_SIGN_IN_NOTE)
    }

    @Test
    fun `a tap that queued with its manifest says nothing more`() {
        assertThat(queuedNote(DownloadQueued.QUEUED)).isNull()
    }

    @Test
    fun `the queued control says its state before what a tap does`() {
        assertThat(queuedButtonDescription(download(DownloadState.WAITING, hasManifest = false)))
            .isEqualTo("Queued, waits for the network. Cancel download")
        assertThat(queuedButtonDescription(download(DownloadState.PAUSED))).isEqualTo("Download paused. Cancel download")
    }
}

/**
 * The "Series order" sort of the downloaded list: the shared [ItemSort.SERIES], fed with each
 * book's series from the library on the phone. The comparator itself is tested in
 * `ListControlsTest`. These cases cover what the Downloads screen adds: where the series
 * comes from, and that an episode goes after the books.
 */
class DownloadSeriesOrderTest {

    private val places = mapOf(
        "falls" to io.github.lightheaded.lugu.core.db.DownloadSeriesPlace("falls", "The Breakwater", 2.0),
        "wakes" to io.github.lightheaded.lugu.core.db.DownloadSeriesPlace("wakes", "The Breakwater", 1.0),
        "pod" to io.github.lightheaded.lugu.core.db.DownloadSeriesPlace("pod", "Riverton", 1.0),
    )

    private fun download(itemId: String, title: String, episodeId: String? = null) = DownloadStatus(
        libraryItemId = itemId,
        episodeId = episodeId,
        title = title,
        author = null,
        state = DownloadState.COMPLETED,
        percent = 1f,
        bytesDownloaded = 0,
        bytesTotal = 0,
        error = null,
    )

    private fun order(rows: List<DownloadStatus>): List<String> =
        io.github.lightheaded.lugu.core.model.ListControls.sortItems(
            rows,
            io.github.lightheaded.lugu.core.model.ItemSort.SERIES,
        ) {
            val place = seriesPlaceOf(it, places)
            io.github.lightheaded.lugu.core.model.ListFacts(
                title = it.title,
                series = place?.seriesTitle,
                seriesSequence = place?.seriesSequence,
            )
        }.map { it.title }

    @Test
    fun `books go by their series and number, and the rest after them by title`() {
        val rows = listOf(
            download("tide", "The Tidelands"),
            download("falls", "Lighthouse Falls"),
            download("alone", "A Book With No Series"),
            download("wakes", "Lighthouse Wakes"),
        )

        assertThat(order(rows))
            .containsExactly("Lighthouse Wakes", "Lighthouse Falls", "A Book With No Series", "The Tidelands")
            .inOrder()
    }

    /** An episode has no series, even when its show's item id has a place in the mirror. */
    @Test
    fun `a podcast episode goes after the books`() {
        val rows = listOf(download("pod", "Episode One", episodeId = "ep_1"), download("wakes", "Lighthouse Wakes"))

        assertThat(seriesPlaceOf(rows[0], places)).isNull()
        assertThat(order(rows)).containsExactly("Lighthouse Wakes", "Episode One").inOrder()
    }

    @Test
    fun `the downloaded list offers the shared series order`() {
        assertThat(DOWNLOAD_SORTS.map { it.id }).contains(io.github.lightheaded.lugu.core.model.ItemSort.SERIES.id)
    }
}
