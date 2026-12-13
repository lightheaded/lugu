package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadQueued
import io.github.lightheaded.lugu.core.download.DownloadStatus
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
            .isEqualTo("Downloading · 35% of 300 MB")
    }

    @Test
    fun `a row queued with no network says what it waits for`() {
        assertThat(queueStatusLine(download(DownloadState.WAITING, hasManifest = false)))
            .isEqualTo("Queued · waits for the network")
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
            .isEqualTo("Paused · 50% of 100 MB")
        assertThat(queueStatusLine(download(DownloadState.PAUSED))).isEqualTo("Paused")
    }

    @Test
    fun `a row that Media3 holds and has not started names the requirements`() {
        assertThat(queueStatusLine(download(DownloadState.QUEUED))).isEqualTo("Waiting for the network or power")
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

/** The "Series order" sort of the downloaded list. */
class DownloadSeriesOrderTest {

    private data class Row(val id: String, val title: String)

    private fun place(id: String, series: String, number: Double?) =
        io.github.lightheaded.lugu.core.db.DownloadSeriesPlace(id, series, number)

    private fun order(rows: List<Row>, places: Map<String, io.github.lightheaded.lugu.core.db.DownloadSeriesPlace>) =
        sortBySeriesOrder(rows, place = { places[it.id] }, title = { it.title }).map { it.title }

    @Test
    fun `books go by series, then by their number in it, and the rest go after by title`() {
        val rows = listOf(
            Row("tide", "The Tidelands"),
            Row("dusk", "Riverton Dusk"),
            Row("falls", "Lighthouse Falls"),
            Row("dawn", "Riverton Dawn"),
            Row("wakes", "Lighthouse Wakes"),
            Row("alone", "A Book With No Series"),
        )
        val places = mapOf(
            "falls" to place("falls", "The Breakwater", 2.0),
            "wakes" to place("wakes", "The Breakwater", 1.0),
            "dusk" to place("dusk", "Riverton", 2.0),
            "dawn" to place("dawn", "Riverton", 1.0),
        )

        assertThat(order(rows, places)).containsExactly(
            "Riverton Dawn",
            "Riverton Dusk",
            "Lighthouse Wakes",
            "Lighthouse Falls",
            "A Book With No Series",
            "The Tidelands",
        ).inOrder()
    }

    @Test
    fun `the number compares as a number, so book 10 comes after book 2`() {
        val rows = listOf(Row("ten", "Volume Ten"), Row("two", "Volume Two"))
        val places = mapOf("ten" to place("ten", "Riverton", 10.0), "two" to place("two", "Riverton", 2.0))

        assertThat(order(rows, places)).containsExactly("Volume Two", "Volume Ten").inOrder()
    }

    @Test
    fun `a book of a series with no number comes after the numbered ones, by title`() {
        val rows = listOf(Row("b", "B unnumbered"), Row("one", "Riverton Dawn"), Row("a", "A unnumbered"))
        val places = mapOf(
            "b" to place("b", "Riverton", null),
            "a" to place("a", "Riverton", null),
            "one" to place("one", "Riverton", 1.0),
        )

        assertThat(order(rows, places)).containsExactly("Riverton Dawn", "A unnumbered", "B unnumbered").inOrder()
    }

    @Test
    fun `the downloaded list offers series order`() {
        assertThat(DOWNLOAD_SORTS.map { it.id }).contains(SERIES_ORDER_ID)
        assertThat(DOWNLOAD_SORTS.first { it.id == SERIES_ORDER_ID }.label).isEqualTo("Series order")
    }
}
