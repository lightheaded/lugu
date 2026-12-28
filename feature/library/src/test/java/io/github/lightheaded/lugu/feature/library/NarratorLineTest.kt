package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.ShelfEntry
import org.junit.Test

class NarratorLineTest {

    private val book = LibraryItem(
        id = "b1",
        libraryId = "lib",
        mediaType = MediaType.BOOK,
        title = "The Lighthouse Wakes",
        authorName = "James T. R. Corven",
        narratorName = "Jefferson Vale",
    )

    private fun download(episodeId: String? = null, author: String? = "James T. R. Corven") =
        DownloadStatus("b1", episodeId, "The Lighthouse Wakes", author, "completed", 1f, 0, 0, null)

    @Test
    fun `a book names its narrator`() {
        assertThat(narratorLine(book)).isEqualTo("Read by Jefferson Vale")
    }

    @Test
    fun `a missing or blank narrator gives no line`() {
        assertThat(narratorLine(book.copy(narratorName = null))).isNull()
        assertThat(narratorLine(book.copy(narratorName = "  "))).isNull()
    }

    @Test
    fun `a podcast and an episode never have the line`() {
        val podcast = book.copy(mediaType = MediaType.PODCAST)

        assertThat(narratorLine(podcast)).isNull()
        assertThat(ShelfCard(ShelfEntry(podcast, episodeId = "e1", episodeTitle = "One"), null).narrator).isNull()
        assertThat(ShelfCard(ShelfEntry(book), null).narrator).isEqualTo("Read by Jefferson Vale")
    }

    @Test
    fun `a download names the author and the narrator, and an episode the author only`() {
        val narrators = mapOf("b1" to "Jefferson Vale")

        assertThat(downloadCredit(download(), narrators)).isEqualTo("James T. R. Corven · Read by Jefferson Vale")
        assertThat(downloadCredit(download(author = null), narrators)).isEqualTo("Read by Jefferson Vale")
        assertThat(downloadCredit(download(), emptyMap())).isEqualTo("James T. R. Corven")
        assertThat(downloadCredit(download(episodeId = "e1"), narrators)).isEqualTo("James T. R. Corven")
        assertThat(downloadCredit(download(author = " "), emptyMap())).isNull()
    }
}
