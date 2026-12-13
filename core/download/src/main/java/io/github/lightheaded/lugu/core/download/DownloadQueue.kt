package io.github.lightheaded.lugu.core.download

import io.github.lightheaded.lugu.core.api.AbsHttpException
import io.github.lightheaded.lugu.core.api.AuthExpiredException
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState

/**
 * The rules of the download queue, apart from Room and Media3 so that a unit test can reach
 * them.
 *
 * ## Why lugu keeps its own queue
 *
 * Media3's `DownloadManager` starts files in the order it got them, and it has no call that
 * changes that order. So lugu holds the order itself, in `DownloadEntity.queuePosition`,
 * and gives Media3 one item at a time: the first waiting row, when no row that Media3 holds
 * is still unfinished. The files of that one item still download three at a time.
 *
 * The cost: two short podcast episodes no longer download side by side. The gain: the
 * order that the listener sets is the order in which the items arrive, and a paused or
 * cancelled item makes room for the next one at once.
 */
object DownloadQueue {

    /** What the pump does next. */
    sealed interface Step {
        /** Nothing to start: Media3 still holds an unfinished item, or nothing waits. */
        data object Idle : Step

        /** This row waits with no manifest, so ask the server for it first. */
        data class Resolve(val row: DownloadEntity) : Step

        /** This row has its manifest. Give its files to Media3. */
        data class Start(val row: DownloadEntity) : Step
    }

    /**
     * The next thing to do, from the queue of the whole device in its order.
     *
     * @param canResolve true for the rows of an account that can ask the server now (the
     *   active account, with a session that has not ended). A row of another account that
     *   still needs its manifest is passed over, and not waited for: it cannot be resolved
     *   until somebody signs in to that account, and it must not hold up the rest.
     */
    fun nextStep(queue: List<DownloadEntity>, canResolve: (DownloadEntity) -> Boolean): Step {
        if (queue.any { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING }) {
            return Step.Idle
        }
        val next = queue.firstOrNull { it.state == DownloadState.WAITING && (it.hasManifest || canResolve(it)) }
            ?: return Step.Idle
        return if (next.hasManifest) Step.Start(next) else Step.Resolve(next)
    }

    /**
     * True if [error] says only that the server could not be reached now.
     *
     * Then a download tap goes into the queue and waits for the network, and does not show
     * the network stack's words. Everything else keeps its own words: a refusal names what
     * to change, and an ended session has its own message. A failed TLS check is also an
     * `IOException`, but no wait repairs it, so it is not a network wait.
     */
    fun isWaitForNetwork(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.take(MAX_CAUSES).toList()
        if (chain.any { it is DownloadRefusedException || it is AuthExpiredException }) return false
        if (chain.any { it is javax.net.ssl.SSLException || it is java.net.UnknownServiceException }) return false
        if (chain.any { it is AbsHttpException && it.status in UNAVAILABLE_STATUSES }) return true
        return chain.any {
            it is java.io.IOException || it.javaClass.simpleName.contains("Timeout")
        }
    }

    /**
     * True if [error] is a session that ended. The tap is queued too: the row waits until
     * the next sign-in, and the downloads that are on the phone still play.
     */
    fun isSessionEnded(error: Throwable): Boolean =
        error is AuthExpiredException && error.reason == AuthExpiredException.Reason.ENDED

    /**
     * Moves the row at [from] to [to] in [rows], and returns only the rows whose position
     * changed, with their new positions.
     *
     * [rows] is the part of the queue that can be reordered, in its order. The positions
     * that these rows already hold are given out again in the new order. So a move changes
     * nothing outside this part of the queue: a row of another account, or a row that Media3
     * already holds, keeps its place. If two rows hold the same number, which an upgrade can
     * leave, the positions are counted up from the lowest one instead.
     *
     * An index out of range, or a move to the same place, changes nothing.
     */
    fun reorder(rows: List<DownloadEntity>, from: Int, to: Int): List<DownloadEntity> {
        if (from !in rows.indices || to !in rows.indices || from == to) return emptyList()
        val moved = rows.toMutableList().apply { add(to, removeAt(from)) }
        val sorted = rows.map { it.queuePosition }.sorted()
        val positions = if (sorted.distinct().size == sorted.size) {
            sorted
        } else {
            sorted.indices.map { sorted.first() + it }
        }
        return moved.mapIndexedNotNull { index, row ->
            val position = positions[index]
            if (row.queuePosition == position) null else row.copy(queuePosition = position)
        }
    }

    /**
     * The state a cancelled row gets back when its cancel is undone.
     *
     * A row that Media3 held was stopped at the cancel, so it goes back to the queue as
     * waiting, in its old place, and the pump gives it to Media3 again when its turn comes.
     * Its partial bytes are still on disk, so it continues from them. Every other state is
     * put back as it was.
     */
    fun restoredState(snapshotState: String): String = when (snapshotState) {
        DownloadState.QUEUED, DownloadState.DOWNLOADING -> DownloadState.WAITING
        else -> snapshotState
    }

    /** States from which the listener can pause a row. */
    fun canPause(state: String): Boolean =
        state == DownloadState.WAITING || state == DownloadState.QUEUED || state == DownloadState.DOWNLOADING

    /** Bad gateway, unavailable and gateway timeout: the server is not there now, so wait. */
    private val UNAVAILABLE_STATUSES = setOf(502, 503, 504)

    private const val MAX_CAUSES = 8
}
