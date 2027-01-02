package io.github.lightheaded.lugu.core.sync

import io.github.lightheaded.lugu.core.db.EpisodeDao
import io.github.lightheaded.lugu.core.db.EpisodeEntity
import io.github.lightheaded.lugu.core.db.ItemSeriesDao
import io.github.lightheaded.lugu.core.db.LibraryItemDao
import io.github.lightheaded.lugu.core.db.QueueDao
import io.github.lightheaded.lugu.core.db.QueueEntity
import io.github.lightheaded.lugu.core.db.QueueRow
import io.github.lightheaded.lugu.core.db.QueueSource
import io.github.lightheaded.lugu.core.db.episodeKeyOf
import io.github.lightheaded.lugu.core.db.key
import io.github.lightheaded.lugu.core.db.toEpisodeIdOrNull
import io.github.lightheaded.lugu.core.model.MediaType
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What one removal took out of the queue, held only long enough for an undo to use it.
 *
 * Opaque on purpose: it carries stored rows, which are the database's business and not a
 * screen's. A caller can say how many there were and hand it back, and nothing else.
 */
class QueueRemoval internal constructor(
    internal val account: ActiveAccount,
    /** The whole queue from before, for the old places. */
    internal val before: List<QueueEntity>,
    /** The entries that this removal took out, by [QueueEntity.key]. */
    internal val removed: Set<String>,
    /** The ones among them that the queue download rule had settled. */
    internal val settled: Set<String>,
) {
    /**
     * Queued again since, by hand. The listener has dealt with these, and they can have
     * played or gone again by the time of the undo, so the undo leaves them alone.
     */
    internal val queuedAgain: MutableSet<String> = ConcurrentHashMap.newKeySet()

    val size: Int get() = removed.size
}

/** One thing waiting to be played. */
data class QueueItem(
    val libraryItemId: String,
    val episodeId: String?,
    val title: String,
    val author: String?,
    val mediaType: MediaType,
    val durationSec: Double,
    val coverPath: String?,
    val isDownloaded: Boolean,
    val currentTimeSec: Double,
    /** True when a continuation rule suggested it rather than the listener adding it. */
    val isSuggestion: Boolean,
)

/**
 * Which way round a podcast runs.
 *
 * Kept pure and apart from the queue because it is the whole of the disagreement upstream
 * has two open threads about (app#473 and server#1321): continuation always walked forwards
 * in publication order, which is right for a serial being worked through and wrong for a
 * news show, where the thing to play after this morning's episode is yesterday's, not next
 * week's. No client can tell the two apart from the feed, so it is a setting — and being a
 * setting, it is worth being able to hold it to a test rather than to a database ordering.
 */
object PodcastOrder {

    /**
     * The episode to play after the one that has just finished, or null at the end of the
     * road in whichever direction is being travelled.
     *
     * [candidates] is every unfinished episode of the one podcast, in any order — as
     * `EpisodeDao.latestUnfinished` returns them. Oldest-first listening moves up that list
     * to the earliest episode published after the one just heard; newest-first moves down it
     * to the latest episode published before it. Both comparisons are strict, so two
     * episodes sharing a publication instant cannot follow each other round in a circle.
     */
    fun nextEpisode(
        candidates: List<EpisodeEntity>,
        afterPublishedAtMs: Long,
        oldestFirst: Boolean,
    ): EpisodeEntity? = episodesAfter(candidates, afterPublishedAtMs, oldestFirst).firstOrNull()

    /** Every episode still to come in the direction being travelled, the next one first. */
    fun episodesAfter(
        candidates: List<EpisodeEntity>,
        afterPublishedAtMs: Long,
        oldestFirst: Boolean,
    ): List<EpisodeEntity> = if (oldestFirst) {
        candidates.filter { it.publishedAtMs > afterPublishedAtMs }.sortedBy { it.publishedAtMs }
    } else {
        candidates.filter { it.publishedAtMs < afterPublishedAtMs }.sortedByDescending { it.publishedAtMs }
    }

    /** What the notice says, which differs because one direction goes back through the archive. */
    fun reasonFor(oldestFirst: Boolean): String = if (oldestFirst) "Next episode" else "Earlier episode"
}

/** Where the next thing to play came from, which decides whether it starts unasked. */
sealed interface NextUp {
    /** The listener put it there. Plays without ceremony. */
    data class Queued(val item: QueueItem) : NextUp

    /** A rule worked it out. Subject to the "ask first" setting. */
    data class Suggested(val item: QueueItem, val reason: String) : NextUp
}

/**
 * The play queue, and what happens when a book ends.
 *
 * The queue is deliberately device-local. Audiobookshelf has no queue concept to sync
 * against — the nearest thing is a playlist, which is a different idea with a different
 * lifetime — so mirroring one to the server is an option to offer later, not a
 * foundation to build on. Everything here works offline and survives process death,
 * because a car is exactly where both of those are tested.
 */
@Singleton
class QueueRepository @Inject constructor(
    private val queueDao: QueueDao,
    private val itemDao: LibraryItemDao,
    private val seriesDao: ItemSeriesDao,
    private val episodeDao: EpisodeDao,
    private val queuePrefs: QueuePrefs,
    private val downloadPrefs: DownloadPrefs,
    private val clock: Clock,
) {
    /** The removal that an undo can still ask for. One screen offers it, one at a time. */
    @Volatile private var lastRemoval: QueueRemoval? = null

    fun observe(account: ActiveAccount): Flow<List<QueueItem>> =
        queueDao.observeRows(account.serverId, account.userId).map { rows -> rows.map { it.toItem() } }

    suspend fun contains(account: ActiveAccount, itemId: String, episodeId: String?): Boolean =
        queueDao.count(account.serverId, account.userId, itemId, episodeKeyOf(episodeId)) > 0

    suspend fun addLast(account: ActiveAccount, itemId: String, episodeId: String?) {
        queueDao.addLast(entry(account, itemId, episodeId, QueueSource.USER))
    }

    suspend fun addNext(account: ActiveAccount, itemId: String, episodeId: String?) {
        queueDao.addFirst(entry(account, itemId, episodeId, QueueSource.USER))
    }

    /**
     * Takes [entries] out in one step, each an item id and an episode id. Returns what an
     * undo needs, or null if none of them was queued any more.
     */
    suspend fun remove(account: ActiveAccount, entries: List<Pair<String, String?>>): QueueRemoval? =
        takeOut(account, entries.mapTo(mutableSetOf()) { (itemId, episodeId) -> "$itemId#${episodeKeyOf(episodeId)}" })

    /** Takes everything out. Returns what an undo needs, or null if the queue was empty. */
    suspend fun clear(account: ActiveAccount): QueueRemoval? =
        takeOut(account, queueDao.all(account.serverId, account.userId).mapTo(mutableSetOf()) { it.key })

    private suspend fun takeOut(account: ActiveAccount, keys: Set<String>): QueueRemoval? {
        // Before the entries go: the queue watch forgets them soon after.
        val settled = downloadPrefs.settledQueueKeys()
        val before = queueDao.takeOut(account.serverId, account.userId, keys)
        val removed = before.map { it.key }.filterTo(mutableSetOf()) { it in keys }
        if (removed.isEmpty()) return null
        return QueueRemoval(
            account = account,
            before = before,
            removed = removed,
            settled = removed.filterTo(mutableSetOf()) { settledKey(account, it) in settled },
        ).also { lastRemoval = it }
    }

    /**
     * Moves one entry to its place in [order]. An entry is named `itemId#episodeId`, with
     * nothing after the `#` for a book. By name and not by index, because the queue can
     * change between the drop and this write.
     */
    suspend fun place(account: ActiveAccount, key: String, order: List<String>) {
        queueDao.place(account.serverId, account.userId, key, order)
    }

    /**
     * Puts back what [removal] took out, and nothing else. What was queued since stays, and
     * what played or was removed since stays away.
     *
     * The stored rows go back, so the time each entry was added and whether a continuation
     * rule put it there survive. So does the mark of the queue download rule: a download
     * that was deleted by hand must not come back because its entry does. The marks go
     * first, so a download pass that sees an entry also sees its mark.
     */
    suspend fun restore(removal: QueueRemoval) = withContext(NonCancellable) {
        val account = removal.account
        val keys = removal.removed - removal.queuedAgain
        if (keys.isEmpty()) return@withContext
        downloadPrefs.settledQueueLock.withLock {
            val settled = removal.settled.intersect(keys).map { settledKey(account, it) }
            // With the setting off the rule has no memory, so that it starts afresh.
            if (settled.isNotEmpty() && downloadPrefs.current().autoDownloadQueue) {
                downloadPrefs.updateSettledQueueKeys { it + settled }
            }
            queueDao.putBack(account.serverId, account.userId, removal.before, keys)
        }
    }

    private fun settledKey(account: ActiveAccount, entryKey: String): String =
        SettledQueueKey.prefix(account.serverId, account.userId) + entryKey

    /**
     * What to play now that something has finished, and whether it was asked for.
     *
     * The queue wins over a guess, because an entry there is an instruction. Only when the
     * queue is empty do the continuation rules run, and what they return is marked as a
     * suggestion so the caller can honour "ask first".
     *
     * One thing outranks the queue: a podcast that was started from its own list in the car.
     * That is a later instruction than the queue, and the queue is often one person's
     * reading list while others in the car listen too. It waits, untouched, until the podcast has
     * no unfinished episode left. See [QueuePrefs.podcastRun].
     */
    suspend fun next(account: ActiveAccount, finishedItemId: String, finishedEpisodeId: String?): NextUp? {
        // A car starts a queued item and leaves it in the queue. Without this, the item that
        // just ended is still the head, and it plays a second time.
        queueDao.removeAndRenumber(
            account.serverId,
            account.userId,
            finishedItemId,
            episodeKeyOf(finishedEpisodeId),
        )

        if (finishedEpisodeId != null && queuePrefs.podcastRun() == finishedItemId) {
            nextInPodcast(account, finishedItemId, finishedEpisodeId)?.let { return it }
        }

        queueDao.takeHead(account.serverId, account.userId)?.let { head ->
            return NextUp.Queued(resolve(account, head.libraryItemId, head.episodeKey.toEpisodeIdOrNull(), false))
        }

        if (finishedEpisodeId != null) return nextInPodcast(account, finishedItemId, finishedEpisodeId)

        if (!queuePrefs.current().continueSeries) return null
        // Every series this book is in, not just one of them. A book can end two series at
        // once — the second Breakwater book is also the first Riverton one — and the item's
        // own series columns can only name one, so asking them meant the other series
        // silently stopped continuing. Memberships come back with the numbered ones first,
        // so the series with a known position gets the first say.
        seriesDao.forItem(account.serverId, account.userId, finishedItemId).forEach { membership ->
            val sequence = membership.sequence ?: return@forEach
            val next = itemDao.nextInSeriesAfter(
                account.serverId,
                account.userId,
                membership.seriesName,
                sequence,
            ) ?: return@forEach
            return NextUp.Suggested(
                resolve(account, next.id, null, true),
                reason = "Next in ${membership.seriesName}",
            )
        }
        return null
    }

    private suspend fun nextInPodcast(account: ActiveAccount, podcastId: String, finishedEpisodeId: String): NextUp? {
        if (!queuePrefs.current().continuePodcast) return null
        val next = episodesAfter(account, podcastId, finishedEpisodeId).firstOrNull() ?: return null
        return NextUp.Suggested(
            resolve(account, podcastId, next.id, true),
            reason = PodcastOrder.reasonFor(runsForward(podcastId)),
        )
    }

    /**
     * The unfinished episodes that follow one episode, the next one first.
     *
     * Unbounded on purpose: the episode to play next can be anywhere in the backlog, and a
     * window would quietly answer with the wrong one for anybody working through an archive.
     * The list is one podcast's unfinished episodes, which the feed itself keeps to a size
     * worth holding.
     */
    suspend fun episodesAfter(account: ActiveAccount, podcastId: String, episodeId: String): List<EpisodeEntity> {
        val finished = episodeDao.byId(account.serverId, account.userId, episodeId) ?: return emptyList()
        val candidates = episodeDao.latestUnfinished(account.serverId, account.userId, podcastId, Int.MAX_VALUE)
        return PodcastOrder.episodesAfter(candidates, finished.publishedAtMs, runsForward(podcastId))
    }

    /**
     * Whether the next episode is a newer one. A podcast started in the car always runs from
     * older to newer (maintainer, 1 January 2027). Everywhere else its own setting decides.
     */
    private suspend fun runsForward(podcastId: String): Boolean =
        queuePrefs.podcastRun() == podcastId || queuePrefs.podcastOldestFirst(podcastId)

    /**
     * Puts a suggestion at the head of the queue so a "start it?" prompt has something
     * to point at, and so dismissing the prompt does not lose the answer.
     */
    suspend fun offer(account: ActiveAccount, item: QueueItem) {
        queueDao.addFirst(entry(account, item.libraryItemId, item.episodeId, QueueSource.AUTO))
    }

    private suspend fun resolve(
        account: ActiveAccount,
        itemId: String,
        episodeId: String?,
        isSuggestion: Boolean,
    ): QueueItem {
        val item = itemDao.byId(account.serverId, account.userId, itemId)
        val episode = episodeId?.let { episodeDao.byId(account.serverId, account.userId, it) }
        return QueueItem(
            libraryItemId = itemId,
            episodeId = episodeId,
            title = episode?.title?.takeIf { it.isNotBlank() } ?: item?.title.orEmpty(),
            author = item?.authorName,
            mediaType = if (episodeId != null) MediaType.PODCAST else MediaType.BOOK,
            durationSec = episode?.durationSec ?: item?.durationSec ?: 0.0,
            coverPath = item?.coverPath,
            isDownloaded = false,
            currentTimeSec = 0.0,
            isSuggestion = isSuggestion,
        )
    }

    /** A row to add. Every way into the queue comes through here, so a pending undo hears of it. */
    private fun entry(account: ActiveAccount, itemId: String, episodeId: String?, source: String): QueueEntity {
        val entry = QueueEntity(
            serverId = account.serverId,
            userId = account.userId,
            libraryItemId = itemId,
            episodeKey = episodeKeyOf(episodeId),
            position = 0,
            addedAtMs = clock.nowMs(),
            source = source,
        )
        lastRemoval?.queuedAgain?.add(entry.key)
        return entry
    }

    private fun QueueRow.toItem() = QueueItem(
        libraryItemId = libraryItemId,
        episodeId = episodeKey.toEpisodeIdOrNull(),
        title = title,
        author = author,
        mediaType = if (episodeKey.isNotEmpty()) MediaType.PODCAST else MediaType.fromWire(mediaType),
        durationSec = durationSec,
        coverPath = coverPath,
        isDownloaded = isDownloaded,
        currentTimeSec = currentTimeSec,
        isSuggestion = source == QueueSource.AUTO,
    )
}
