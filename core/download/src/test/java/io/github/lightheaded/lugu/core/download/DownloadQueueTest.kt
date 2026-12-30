package io.github.lightheaded.lugu.core.download

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsHttpException
import io.github.lightheaded.lugu.core.api.AuthExpiredException
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import org.junit.Test

/**
 * The order of the download queue, the tap with no network, and what starts when the
 * network comes back.
 *
 * The repository that applies these rules needs Media3 and a `Context`, so the rules are
 * tested here, where they are plain values.
 */
class DownloadQueueTest {

    // region what starts next

    @Test
    fun `nothing starts while Media3 still holds an unfinished item`() {
        val queue = listOf(
            row("a", DownloadState.DOWNLOADING, position = 2),
            row("b", DownloadState.WAITING, position = 1),
        )

        assertThat(DownloadQueue.nextStep(queue) { true }).isEqualTo(DownloadQueue.Step.Idle)
    }

    @Test
    fun `an item that waits for the network or for power also holds the queue`() {
        val queue = listOf(row("a", DownloadState.QUEUED), row("b", DownloadState.WAITING, position = 1))

        assertThat(DownloadQueue.nextStep(queue) { true }).isEqualTo(DownloadQueue.Step.Idle)
    }

    @Test
    fun `the first waiting row in queue order starts`() {
        val first = row("first", DownloadState.WAITING, position = 1)
        val queue = listOf(first, row("second", DownloadState.WAITING, position = 2))

        assertThat(DownloadQueue.nextStep(queue) { true }).isEqualTo(DownloadQueue.Step.Start(first))
    }

    @Test
    fun `paused and failed rows are passed over`() {
        val next = row("c", DownloadState.WAITING, position = 3)
        val queue = listOf(
            row("a", DownloadState.PAUSED, position = 1),
            row("b", DownloadState.FAILED, position = 2),
            next,
        )

        assertThat(DownloadQueue.nextStep(queue) { true }).isEqualTo(DownloadQueue.Step.Start(next))
    }

    @Test
    fun `a row queued with no network asks for its manifest before it starts`() {
        val offline = row("a", DownloadState.WAITING, position = 1, manifest = false)
        val queue = listOf(offline, row("b", DownloadState.WAITING, position = 2))

        assertThat(DownloadQueue.nextStep(queue) { true }).isEqualTo(DownloadQueue.Step.Resolve(offline))
    }

    /**
     * A row of an account that cannot ask the server now (another account, or a session that
     * ended) must not hold up the rows behind it that can already start.
     */
    @Test
    fun `a row that cannot ask the server now does not hold up the rest`() {
        val other = row("a", DownloadState.WAITING, position = 1, manifest = false)
        val ready = row("b", DownloadState.WAITING, position = 2)

        assertThat(DownloadQueue.nextStep(listOf(other, ready)) { false }).isEqualTo(DownloadQueue.Step.Start(ready))
    }

    @Test
    fun `an empty queue is idle`() {
        assertThat(DownloadQueue.nextStep(emptyList()) { true }).isEqualTo(DownloadQueue.Step.Idle)
    }

    // endregion

    // region a tap with no network

    @Test
    fun `an unresolved host waits for the network`() {
        assertThat(
            DownloadQueue.isWaitForNetwork(
                UnknownHostException("Unable to resolve host \"abs.example\": No address associated with hostname"),
            ),
        ).isTrue()
    }

    @Test
    fun `a refused connection, a timeout and a wrapped one all wait for the network`() {
        assertThat(DownloadQueue.isWaitForNetwork(ConnectException("Failed to connect"))).isTrue()
        assertThat(DownloadQueue.isWaitForNetwork(SocketTimeoutException("timeout"))).isTrue()
        assertThat(DownloadQueue.isWaitForNetwork(IllegalStateException("wrapped", IOException("reset")))).isTrue()
    }

    @Test
    fun `a server that is not there now waits, and one that answers does not`() {
        assertThat(DownloadQueue.isWaitForNetwork(AbsHttpException(503, "unavailable"))).isTrue()
        assertThat(DownloadQueue.isWaitForNetwork(AbsHttpException(404, "not found"))).isFalse()
    }

    /** No wait repairs a certificate, so its own words must reach the listener. */
    @Test
    fun `a failed secure connection is not a network wait`() {
        assertThat(DownloadQueue.isWaitForNetwork(SSLHandshakeException("handshake"))).isFalse()
    }

    @Test
    fun `a refusal keeps its own words`() {
        assertThat(DownloadQueue.isWaitForNetwork(DownloadRefusedException(DownloadRefusal.NoAudioFiles))).isFalse()
    }

    @Test
    fun `only an ended session is queued, and it is not a network wait`() {
        val ended = AuthExpiredException("ended", AuthExpiredException.Reason.ENDED)
        val changed = AuthExpiredException("changed", AuthExpiredException.Reason.CHANGED)

        assertThat(DownloadQueue.isWaitForNetwork(ended)).isFalse()
        assertThat(DownloadQueue.isSessionEnded(ended)).isTrue()
        assertThat(DownloadQueue.isSessionEnded(changed)).isFalse()
    }

    // endregion

    // region order

    @Test
    fun `a move gives the held positions out again in the new order`() {
        val rows = listOf(
            row("a", DownloadState.WAITING, position = 10),
            row("b", DownloadState.WAITING, position = 20),
            row("c", DownloadState.WAITING, position = 30),
        )

        val changed = DownloadQueue.reorder(rows, from = 2, to = 0)

        assertThat(changed.associate { it.libraryItemId to it.queuePosition })
            .containsExactly("c", 10L, "a", 20L, "b", 30L)
    }

    @Test
    fun `a move writes only the rows that changed place`() {
        val rows = listOf(
            row("a", DownloadState.WAITING, position = 1),
            row("b", DownloadState.WAITING, position = 2),
            row("c", DownloadState.WAITING, position = 3),
        )

        val changed = DownloadQueue.reorder(rows, from = 0, to = 1)

        assertThat(changed.map { it.libraryItemId }).containsExactly("a", "b")
    }

    @Test
    fun `positions that tie are counted up from the lowest`() {
        val rows = listOf(
            row("a", DownloadState.WAITING, position = 5),
            row("b", DownloadState.WAITING, position = 5),
            row("c", DownloadState.WAITING, position = 9),
        )

        val changed = DownloadQueue.reorder(rows, from = 2, to = 0)
        val order = (changed + rows.filter { r -> changed.none { it.libraryItemId == r.libraryItemId } })
            .sortedBy { it.queuePosition }
            .map { it.libraryItemId }

        assertThat(order).containsExactly("c", "a", "b").inOrder()
    }

    @Test
    fun `a move out of range or to the same place changes nothing`() {
        val rows = listOf(row("a", DownloadState.WAITING, position = 1), row("b", DownloadState.WAITING, position = 2))

        assertThat(DownloadQueue.reorder(rows, from = 0, to = 0)).isEmpty()
        assertThat(DownloadQueue.reorder(rows, from = 0, to = 5)).isEmpty()
        assertThat(DownloadQueue.reorder(rows, from = -1, to = 1)).isEmpty()
    }

    /** The pump starts the lowest position, so a moved row is the next to start. */
    @Test
    fun `after a move the pump starts the row that was moved to the top`() {
        val rows = listOf(
            row("a", DownloadState.WAITING, position = 1),
            row("b", DownloadState.WAITING, position = 2),
        )
        val changed = DownloadQueue.reorder(rows, from = 1, to = 0).associateBy { it.libraryItemId }
        val queue = rows.map { changed[it.libraryItemId] ?: it }.sortedBy { it.queuePosition }

        val step = DownloadQueue.nextStep(queue) { true }

        assertThat((step as DownloadQueue.Step.Start).row.libraryItemId).isEqualTo("b")
    }

    // endregion

    // region undo and pause

    @Test
    fun `a cancelled row that Media3 held comes back as waiting`() {
        assertThat(DownloadQueue.restoredState(DownloadState.DOWNLOADING)).isEqualTo(DownloadState.WAITING)
        assertThat(DownloadQueue.restoredState(DownloadState.QUEUED)).isEqualTo(DownloadState.WAITING)
    }

    @Test
    fun `every other cancelled row comes back as it was`() {
        assertThat(DownloadQueue.restoredState(DownloadState.PAUSED)).isEqualTo(DownloadState.PAUSED)
        assertThat(DownloadQueue.restoredState(DownloadState.FAILED)).isEqualTo(DownloadState.FAILED)
        assertThat(DownloadQueue.restoredState(DownloadState.COMPLETED)).isEqualTo(DownloadState.COMPLETED)
        assertThat(DownloadQueue.restoredState(DownloadState.WAITING)).isEqualTo(DownloadState.WAITING)
    }

    @Test
    fun `only a row in the queue can pause`() {
        assertThat(DownloadQueue.canPause(DownloadState.WAITING)).isTrue()
        assertThat(DownloadQueue.canPause(DownloadState.QUEUED)).isTrue()
        assertThat(DownloadQueue.canPause(DownloadState.DOWNLOADING)).isTrue()
        assertThat(DownloadQueue.canPause(DownloadState.PAUSED)).isFalse()
        assertThat(DownloadQueue.canPause(DownloadState.FAILED)).isFalse()
        assertThat(DownloadQueue.canPause(DownloadState.COMPLETED)).isFalse()
    }

    // endregion

    // region Download now

    @Test
    fun `download now lifts the rules for its own items only`() {
        val settings = DownloadSettings(wifiOnly = true, requiresCharging = true)
        val chosen = row("a", DownloadState.QUEUED)
        val later = row("b", DownloadState.WAITING)
        val once = setOf(DownloadOnce.key(chosen))

        val lifted = DownloadOnce.effective(settings, listOf(chosen, later), once)
        assertThat(lifted.wifiOnly).isFalse()
        assertThat(lifted.requiresCharging).isFalse()

        // Its turn comes, and it was not in the queue at the tap.
        val next = listOf(later.copy(state = DownloadState.QUEUED))
        assertThat(DownloadOnce.effective(settings, next, once)).isEqualTo(settings)
    }

    @Test
    fun `one item with no permission keeps the rules for all that Media3 holds`() {
        val settings = DownloadSettings()
        val chosen = row("a", DownloadState.DOWNLOADING)
        val other = row("b", DownloadState.QUEUED)
        assertThat(DownloadOnce.effective(settings, listOf(chosen, other), setOf(DownloadOnce.key(chosen))))
            .isEqualTo(settings)
        assertThat(DownloadOnce.effective(settings, emptyList(), setOf(DownloadOnce.key(chosen)))).isEqualTo(settings)
    }

    // endregion

    private fun row(
        itemId: String,
        state: String,
        position: Long = 0,
        manifest: Boolean = true,
    ) = DownloadEntity(
        serverId = "s",
        userId = "u",
        libraryItemId = itemId,
        episodeKey = "",
        title = "Lighthouse Wakes",
        author = "James T. R. Corven",
        mediaType = "BOOK",
        state = state,
        tracksJson = if (manifest) """{"tracks":[]}""" else "",
        durationSec = 60.0,
        bytesTotal = 0,
        bytesDownloaded = 0,
        percent = 0f,
        requestedAtMs = 0,
        completedAtMs = 0,
        error = null,
        queuePosition = position,
    )
}
