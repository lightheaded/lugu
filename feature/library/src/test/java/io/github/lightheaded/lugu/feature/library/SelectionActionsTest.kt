package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaProgress
import io.github.lightheaded.lugu.core.model.MediaType
import org.junit.Test

/** The actions on a selection have one order and one set of names, whatever the list. */
class SelectionActionsTest {

    private fun row(
        id: String,
        type: MediaType = MediaType.BOOK,
        libraryId: String = "lib_1",
        isDownloaded: Boolean = false,
    ) = LibraryRow(
        LibraryItem(id = id, libraryId = libraryId, mediaType = type, title = "Title $id"),
        progress = null,
        isDownloaded = isDownloaded,
    )

    private fun download(id: String) = DownloadStatus(id, null, "", null, DownloadState.COMPLETED, 1f, 0, 0, null)

    private fun labels(facts: SelectionFacts, download: Boolean, collection: Boolean) = selectionActions(
        facts = facts,
        onSetFinished = {},
        onAddToQueue = {},
        onPlayNext = {},
        onRemoveDownloads = {},
        onDownload = {}.takeIf { download },
        onAddToCollection = {}.takeIf { collection },
    ).map { it.label }

    @Test
    fun `a list that leaves an action out keeps the order of the others`() {
        val facts = SelectionFacts(canAct = true, finishing = true, canRemoveDownloads = true)
        val all = labels(facts, download = true, collection = true)
        assertThat(all).containsExactly(
            "Mark as finished",
            "Download",
            "Add to queue",
            "Play next",
            "Add to collection",
            "Remove download",
        ).inOrder()
        assertThat(labels(facts, download = false, collection = false))
            .isEqualTo(all - setOf("Download", "Add to collection"))
    }

    @Test
    fun `the bar never holds more than four action icons`() {
        assertThat(splitForBar(listOf(1, 2, 3, 4))).isEqualTo(listOf(1, 2, 3, 4) to emptyList<Int>())
        assertThat(splitForBar(listOf(1, 2, 3, 4, 5))).isEqualTo(listOf(1, 2, 3) to listOf(4, 5))
    }

    @Test
    fun `a podcast on its own has nothing to act on`() {
        val facts = itemSelectionFacts(listOf(row("p1", MediaType.PODCAST, isDownloaded = true)))
        assertThat(facts.canAct).isFalse()
        assertThat(facts.canRemoveDownloads).isFalse()
        assertThat(facts.canAddToCollection).isFalse()
    }

    @Test
    fun `books of two libraries have no collection in common`() {
        assertThat(collectionLibraryOf(listOf(row("a"), row("b")))).isEqualTo("lib_1")
        assertThat(collectionLibraryOf(listOf(row("a"), row("b", libraryId = "lib_2")))).isNull()
        assertThat(collectionLibraryOf(emptyList())).isNull()
    }

    @Test
    fun `the downloads offer the mark until every picked one is finished`() {
        val finished = mapOf("a#" to MediaProgress(libraryItemId = "a", isFinished = true))
        assertThat(downloadSelectionFacts(listOf(download("a")), finished).finishing).isFalse()
        assertThat(downloadSelectionFacts(listOf(download("a"), download("b")), finished).finishing).isTrue()
        assertThat(downloadSelectionFacts(emptyList(), finished).canAct).isFalse()
    }
}
