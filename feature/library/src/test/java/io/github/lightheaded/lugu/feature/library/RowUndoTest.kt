package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import org.junit.Test

/** What an Undo offer still holds after something newer happened to a part of it. */
class RowUndoTest {

    private val account = account("user")

    private fun account(userId: String) = ActiveAccount(
        serverId = "https://books.example#$userId",
        baseUrl = "https://books.example",
        userId = userId,
        username = "tester",
        defaultLibraryId = null,
    )

    private fun change(id: String) = ProgressChange("li_pod", id, before = null, after = 1L)

    private fun removed(id: String) = RemovedDownload("li_pod", id, download(id))

    private fun offer(vararg removed: RemovedDownload, by: ActiveAccount = account) =
        RowUndo.Download(by, removed.toList(), "Removed")

    private fun download(id: String) = DownloadEntity(
        serverId = account.serverId,
        userId = account.userId,
        libraryItemId = "li_pod",
        episodeKey = id,
        title = "Riverton Dawn",
        author = null,
        mediaType = "PODCAST",
        state = DownloadState.DOWNLOADING,
        tracksJson = "[]",
        durationSec = 60.0,
        bytesTotal = 10L,
        bytesDownloaded = 5L,
        percent = 50f,
        requestedAtMs = 1L,
        completedAtMs = 0L,
        error = null,
    )

    @Test
    fun `playing one episode leaves the rest of the batch on offer, and the text counts it`() {
        val batch = RowUndo.Progress(listOf(change("a"), change("b"), change("c")), true, markedLine(listOf("a", "b", "c"), true))
        val left = checkNotNull(batch.without("li_pod", "b"))
        assertThat(left.changes.map { it.episodeId }).containsExactly("a", "c").inOrder()
        assertThat(left.text).isEqualTo("Marked 2 episodes as finished")
        assertThat(left.without("li_pod", "a")?.text).isEqualTo("Marked 1 episode as finished")
    }

    @Test
    fun `the text names books, episodes, or both`() {
        assertThat(markedLine(listOf(null), true)).isEqualTo("Marked 1 book as finished")
        assertThat(markedLine(listOf(null, null), false)).isEqualTo("Marked 2 books as not finished")
        assertThat(markedLine(listOf(null, "a"), true)).isEqualTo("Marked 2 items as finished")
    }

    @Test
    fun `playing one book leaves the other books on offer`() {
        val books = listOf("li_1", "li_2").map { ProgressChange(it, null, before = null, after = 1L) }
        val left = RowUndo.Progress(books, true, "Marked 2 books as finished").without("li_1", null)
        assertThat(left?.changes?.map { it.itemId }).containsExactly("li_2")
        assertThat(left?.text).isEqualTo("Marked 1 book as finished")
    }

    @Test
    fun `an offer with nothing left goes away`() {
        val single = RowUndo.Progress(listOf(change("a")), false, "Marked as not finished")
        assertThat(single.without("li_pod", "a")).isNull()
        assertThat(single.without("li_pod", null)).isNull()
    }

    @Test
    fun `playing something else changes nothing`() {
        val single = RowUndo.Progress(listOf(change("a")), true, "Marked as finished")
        assertThat(single.without("li_pod", "b")).isSameInstanceAs(single)
        assertThat(single.without("li_other", "a")).isSameInstanceAs(single)
    }

    @Test
    fun `a row that the newer offer holds too is not deleted`() {
        val older = offer(removed("a"), removed("b"))
        assertThat(rowsToSettle(older, offer(removed("a"))).map { it.episodeKey }).containsExactly("b")
    }

    @Test
    fun `an offer that just ends settles every row`() {
        val older = offer(removed("a"), RemovedDownload("li_pod", "b", deferred = null))
        assertThat(rowsToSettle(older, next = null).map { it.episodeKey }).containsExactly("a")
    }

    @Test
    fun `another account or another kind of change keeps nothing back`() {
        val older = offer(removed("a"))
        val marked = RowUndo.Progress(listOf(change("a")), true, "Marked as finished")
        assertThat(rowsToSettle(older, offer(removed("a"), by = account("other")))).hasSize(1)
        assertThat(rowsToSettle(older, marked)).hasSize(1)
        assertThat(rowsToSettle(marked, older)).isEmpty()
    }
}
