package io.github.lightheaded.lugu.core.download

import io.github.lightheaded.lugu.core.db.DownloadDao
import io.github.lightheaded.lugu.core.db.EpisodeDao
import io.github.lightheaded.lugu.core.db.LibraryItemDao
import io.github.lightheaded.lugu.core.db.ProgressDao
import io.github.lightheaded.lugu.core.db.QueueDao
import io.github.lightheaded.lugu.core.db.episodeKeyOf
import io.github.lightheaded.lugu.core.db.toEpisodeIdOrNull
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one pass of the rules did, so the caller can say so rather than guess. */
data class AutoDownloadResult(val queued: Int, val refused: Int)

/**
 * Downloading ahead of being asked.
 *
 * Every rule here is off by default and each is separately switchable, because this is
 * the app spending someone's storage and data on a prediction. The prediction is only
 * ever about things already chosen: what is in the queue, the next volume of a series
 * being read, the newest episodes of a podcast being listened to, the new episodes of a
 * podcast whose own switch is on. Nothing is ever
 * fetched because it looked interesting.
 *
 * The storage cap is not special-cased. A rule that hits it is refused exactly as a
 * button press would be, and refusals are counted rather than retried — an automatic
 * download hammering a full cap would drain a battery to no effect.
 */
@Singleton
class AutoDownloader @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val downloadPrefs: DownloadPrefs,
    private val queueDao: QueueDao,
    private val itemDao: LibraryItemDao,
    private val episodeDao: EpisodeDao,
    private val progressDao: ProgressDao,
    private val downloadDao: DownloadDao,
) {
    suspend fun run(account: ActiveAccount): AutoDownloadResult {
        val settings = downloadPrefs.current()
        if (!settings.hasAutoDownloadRule) return AutoDownloadResult(queued = 0, refused = 0)

        val queue = if (settings.autoDownloadQueue) fromQueue(account) else emptyList()
        val wanted = buildList {
            addAll(queue)
            if (settings.autoDownloadNextInSeries > 0) addAll(fromSeries(account, settings))
            if (settings.autoDownloadLatestEpisodes > 0) addAll(fromPodcasts(account, settings))
        }.distinct()
        val result = fetch(account, wanted, queue.toSet())
        val new = fetchNewEpisodes(account)
        return AutoDownloadResult(result.queued + new.queued, result.refused + new.refused)
    }

    /** The new-episode rule alone, for the pass that follows a new episode in the mirror. */
    suspend fun runNewEpisodeRule(account: ActiveAccount): AutoDownloadResult {
        val result = fetchNewEpisodes(account)
        // For the reason that runQueueRule gives.
        runCatching { downloadRepository.pumpQueue() }
        return result
    }

    /**
     * Every new episode of each podcast whose own switch is on, oldest first.
     *
     * An episode is settled once it is in the queue, once it is finished, or if it can never
     * be downloaded. One that does not fit under the storage cap stays open, so it comes when
     * there is room. The lock is there because the periodic pass and the pass at once can meet.
     */
    private suspend fun fetchNewEpisodes(account: ActiveAccount): AutoDownloadResult = newEpisodesLock.withLock {
        var queued = 0
        var refused = 0
        val rules = downloadPrefs.observeNewEpisodeRules(account.serverId, account.userId).first()
        for ((itemId, rule) in rules) {
            val fresh = episodeDao
                .observeIdsPublishedAfter(account.serverId, account.userId, itemId, rule.sinceMs)
                .first()
                .filterNot { it in rule.settledIds }
            if (fresh.isEmpty()) continue
            val (done, wanted) = fresh.partition { hasRow(account, Target(itemId, it)) || isFinished(account, itemId, it) }
            downloadPrefs.settleNewEpisodes(account.serverId, account.userId, itemId, done)
            if (wanted.isEmpty()) continue
            // One podcast that fails must not stop the others.
            downloadRepository.downloadEpisodes(account, itemId, wanted)
                .onSuccess { batch ->
                    queued += batch.queued.size
                    refused += batch.refused.size + batch.noRoom.size
                    downloadPrefs.settleNewEpisodes(
                        account.serverId,
                        account.userId,
                        itemId,
                        batch.queued + batch.alreadyThere + batch.refused,
                    )
                }
                .onFailure { refused += wanted.size }
        }
        AutoDownloadResult(queued, refused)
    }

    private val newEpisodesLock = Mutex()

    private suspend fun isFinished(account: ActiveAccount, itemId: String, episodeId: String): Boolean =
        progressDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId))?.isFinished == true

    /** The queue rule alone, for the pass that follows a change of the queue at once. */
    suspend fun runQueueRule(account: ActiveAccount): AutoDownloadResult {
        if (!downloadPrefs.current().autoDownloadQueue) return AutoDownloadResult(queued = 0, refused = 0)
        val queue = fromQueue(account)
        val result = fetch(account, queue, queue.toSet())
        // A newer pass can replace this one between the row of a download and its start. The
        // newer pass sees the row and asks for nothing, so it starts what waits.
        runCatching { downloadRepository.pumpQueue() }
        return result
    }

    private suspend fun fetch(account: ActiveAccount, wanted: List<Target>, queue: Set<Target>): AutoDownloadResult {
        var queued = 0
        var refused = 0
        for (target in wanted) {
            // Settled since this pass read the queue: the listener cancelled it meanwhile.
            if (target in queue && keyOf(account, target) in downloadPrefs.settledQueueKeys()) continue
            val settled = if (hasRow(account, target)) {
                true
            } else {
                downloadRepository.download(account, target.itemId, target.episodeId)
                    .onSuccess { queued += 1 }
                    .onFailure { refused += 1 }
                    .fold(onSuccess = { true }, onFailure = QueueDownloadRule::isFinalRefusal)
            }
            // Written one at a time, so a pass that stops half way keeps what it did.
            // Not for an entry that has left the queue: it must count as new if it returns.
            if (settled && target in queue && isQueued(account, target)) {
                downloadPrefs.updateSettledQueueKeys { it + keyOf(account, target) }
            }
        }
        return AutoDownloadResult(queued, refused)
    }

    /**
     * What is queued and not settled yet, because the queue is a statement about what
     * happens next. See [QueueDownloadRule] for why a settled entry is left alone.
     */
    private suspend fun fromQueue(account: ActiveAccount): List<Target> {
        // The queue first: an Undo writes the marks before the entries, so whoever sees a
        // restored entry in this order also sees its mark.
        val queued = queueDao.all(account.serverId, account.userId)
            .map { Target(it.libraryItemId, it.episodeKey.toEpisodeIdOrNull()) }
        val settled = downloadPrefs.settledQueueKeys()
        return queued.filterNot { keyOf(account, it) in settled }
    }

    private suspend fun isQueued(account: ActiveAccount, target: Target): Boolean =
        queueDao.count(account.serverId, account.userId, target.itemId, episodeKeyOf(target.episodeId)) > 0

    private fun keyOf(account: ActiveAccount, target: Target): String =
        QueueDownloadRule.key(account, target.itemId, episodeKeyOf(target.episodeId))

    /**
     * The next unstarted volumes of every series already being read.
     *
     * Ordered by sequence, like everything else that touches a series, and taken from
     * after the last volume with any progress — so finishing book two fetches book
     * three, and a series nobody has started fetches nothing.
     */
    private suspend fun fromSeries(account: ActiveAccount, settings: DownloadSettings): List<Target> =
        itemDao.seriesTitles(account.serverId, account.userId).flatMap { title ->
            // Numbered by *this* series, asked of the join table rather than of the item's
            // own `seriesSequence` column. That column is re-derived for the primary series
            // only, so for a book in two series it was the other series' number — which
            // dropped books that this series numbers and kept books that it does not.
            val volumes = itemDao.bySeriesNumbered(account.serverId, account.userId, title)
            val lastStarted = volumes.indexOfLast { hasProgress(account, it.id) }
            if (lastStarted < 0) {
                emptyList()
            } else {
                volumes.drop(lastStarted + 1)
                    .filterNot { hasProgress(account, it.id) }
                    .take(settings.autoDownloadNextInSeries)
                    .map { Target(it.id, null) }
            }
        }

    private suspend fun fromPodcasts(account: ActiveAccount, settings: DownloadSettings): List<Target> =
        itemDao.followedPodcasts(account.serverId, account.userId).flatMap { podcast ->
            episodeDao.latestUnfinished(
                account.serverId,
                account.userId,
                podcast.id,
                settings.autoDownloadLatestEpisodes,
            ).map { Target(podcast.id, it.id) }
        }

    private suspend fun hasProgress(account: ActiveAccount, itemId: String): Boolean {
        val row = progressDao.get(account.serverId, account.userId, itemId, "") ?: return false
        return row.currentTimeSec > 0 || row.isFinished
    }

    /**
     * Anything with a row already — completed, in flight, or failed — is left alone.
     *
     * Failed included, deliberately: a rule that retried a failing download every six
     * hours forever would be indistinguishable from a bug, and the failure is already
     * visible on the Downloads screen with a retry button next to it.
     */
    private suspend fun hasRow(account: ActiveAccount, target: Target): Boolean =
        downloadDao.get(
            account.serverId,
            account.userId,
            target.itemId,
            episodeKeyOf(target.episodeId),
        ) != null

    private data class Target(val itemId: String, val episodeId: String?)
}
