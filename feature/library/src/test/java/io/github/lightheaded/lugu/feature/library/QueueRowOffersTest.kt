package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.QueueItem
import org.junit.Test

/** What a row of Up next does on a tap, and what it offers. */
class QueueRowOffersTest {

    @Test
    fun `a tap on a book opens the book, and a tap on an episode opens the episode`() {
        assertThat(queueRowOffers(item("li_1"))).isEqualTo(QueueRowOffers(QueueTap.ITEM, playAndDownload = true))
        assertThat(queueRowOffers(item("li_pod", "ep_1")))
            .isEqualTo(QueueRowOffers(QueueTap.EPISODE, playAndDownload = true))
    }

    @Test
    fun `an entry that the library no longer holds offers no page, no play and no download`() {
        val gone = QueueRowOffers(QueueTap.NOTHING, playAndDownload = false)

        assertThat(queueRowOffers(item("li_1", title = ""))).isEqualTo(gone)
        assertThat(queueRowOffers(item("li_pod", "ep_1", title = ""))).isEqualTo(gone)
    }

    @Test
    fun `a batch download passes over what has a download, and tries a failed one again`() {
        val absent = item("li_1")
        val complete = item("li_2")
        val waiting = item("li_3")
        val failed = item("li_4")
        val gone = item("li_5", title = "")
        val downloads = listOf(
            status("li_2", DownloadState.COMPLETED),
            status("li_3", DownloadState.WAITING),
            status("li_4", DownloadState.FAILED),
        ).associateBy { "${it.libraryItemId}#" }

        assertThat(entriesToDownload(listOf(absent, complete, waiting, failed, gone), downloads))
            .containsExactly(absent, failed)
            .inOrder()
    }

    private fun item(itemId: String, episodeId: String? = null, title: String = "Lighthouse Wakes") = QueueItem(
        libraryItemId = itemId,
        episodeId = episodeId,
        title = title,
        author = "James T. R. Corven",
        mediaType = if (episodeId != null) MediaType.PODCAST else MediaType.BOOK,
        durationSec = 3_600.0,
        coverPath = null,
        isDownloaded = false,
        currentTimeSec = 0.0,
        isSuggestion = false,
    )

    private fun status(itemId: String, state: String) = DownloadStatus(
        libraryItemId = itemId,
        episodeId = null,
        title = "Lighthouse Wakes",
        author = "James T. R. Corven",
        state = state,
        percent = 0f,
        bytesDownloaded = 0,
        bytesTotal = 0,
        error = null,
    )
}
