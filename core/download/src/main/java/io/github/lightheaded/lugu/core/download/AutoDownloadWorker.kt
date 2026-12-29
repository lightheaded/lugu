package io.github.lightheaded.lugu.core.download

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import io.github.lightheaded.lugu.core.db.EpisodeDao
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.NewEpisode
import io.github.lightheaded.lugu.core.sync.PodcastRefresher
import io.github.lightheaded.lugu.core.sync.SyncRetry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * The periodic pass that keeps ahead of the listener.
 *
 * Refreshing podcasts and applying the download rules are one job because they are one
 * thought: an episode that arrived is exactly the thing a rule would want to fetch, and
 * splitting them would mean waiting up to another six hours between finding out and
 * acting on it.
 *
 * It does nothing at all unless something has been switched on. Every rule and the
 * notification are off by default, so an untouched install schedules a worker that
 * returns immediately — cheaper than deciding whether to schedule it at each change.
 */
@HiltWorker
class AutoDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authRepository: AuthRepository,
    private val downloadPrefs: DownloadPrefs,
    private val podcastRefresher: PodcastRefresher,
    private val autoDownloader: AutoDownloader,
    private val notifier: NewEpisodeNotifier,
    private val episodeDao: EpisodeDao,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = downloadPrefs.current()
        val wantsFollowed = settings.notifyNewEpisodes || settings.autoDownloadLatestEpisodes > 0
        if (!settings.hasAutoDownloadRule && !settings.notifyNewEpisodes) return Result.success()

        val account = authRepository.account() ?: return Result.success()
        // Nothing here can reach the server without a token: every feed refresh and every
        // download would fail one by one. The pass ends instead. The sign-in that ends the
        // lapse runs it again at once (DownloadScheduler.runNow), so new episodes do not
        // wait for the next period. See SyncRetry.
        if (authRepository.lapsedAccount() != null) return Result.success()

        val chosen = downloadPrefs.observeNewEpisodeRules(account.serverId, account.userId).first().keys
        if (wantsFollowed || chosen.isNotEmpty()) {
            val new = runCatching { podcastRefresher.refresh(account, wantsFollowed, chosen) }
                .getOrElse { return retryUnlessLapsed(it) }
            if (settings.notifyNewEpisodes) notifier.notify(account, new, descriptionsOf(account, new))
        }

        runCatching { autoDownloader.run(account) }.getOrElse { return retryUnlessLapsed(it) }
        return Result.success()
    }

    /** The session can also end during the pass, when the server refuses a refresh. */
    private fun retryUnlessLapsed(error: Throwable): Result =
        if (SyncRetry.worthRetrying(error)) Result.retry() else Result.success()

    /**
     * The feed descriptions for the snippet, read from the rows the refresh just wrote.
     *
     * Read here rather than carried on [NewEpisode], which is the refresher's answer to
     * "what is new" and has no use for the text. A row that cannot be read costs that one
     * notification its snippet and nothing else.
     */
    private suspend fun descriptionsOf(
        account: ActiveAccount,
        episodes: List<NewEpisode>,
    ): Map<String, String?> = episodes.take(NewEpisodeNotifier.MAX_ROWS).associate { episode ->
        episode.episodeId to runCatching {
            episodeDao.byId(account.serverId, account.userId, episode.episodeId)?.description
        }.getOrNull()
    }
}

/**
 * Runs the download queue once the phone is online.
 *
 * A download tap with no network puts the item into the queue with no manifest. This job
 * waits for a network, asks the server for the manifests in queue order, and starts the
 * first item. WorkManager keeps the job across a restart of the app or of the phone, so the
 * queue does not depend on a screen that is open.
 */
@HiltWorker
class DownloadQueueWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val downloadRepository: DownloadRepository,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        when (runCatching { downloadRepository.pumpQueue() }.getOrNull()) {
            // The network is up and the server still does not answer: try again later. The
            // pump asks for this job again when it needs it, so a retry is all it needs.
            PumpResult.WAITING_FOR_NETWORK, null -> Result.retry()
            PumpResult.DONE -> Result.success()
        }
}

object DownloadScheduler {
    private const val AUTO_DOWNLOAD_WORK = "lugu-auto-download"
    private const val AUTO_DOWNLOAD_NOW_WORK = "lugu-auto-download-now"
    private const val QUEUE_WORK = "lugu-download-queue"
    private const val FETCH_QUEUED_WORK = "lugu-fetch-queued"
    private const val FETCH_NEW_EPISODES_WORK = "lugu-fetch-new-episodes"

    /**
     * Runs the download queue when a network is there, also after a restart.
     *
     * Any network, whatever the Wi-Fi-only setting says: this asks the server for a small
     * description of each item. The bytes themselves follow the setting, because Media3
     * applies it. `KEEP`, so that many taps with no network make one job and not many.
     */
    fun resumeQueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<DownloadQueueWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // Best effort, and never a reason for a tap to fail: the row is in Room already, and
        // the next start of the app runs the queue too.
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(QUEUE_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }

    /**
     * Unmetered and idle-friendly regardless of the Wi-Fi-only setting.
     *
     * The setting governs downloads someone asked for; this is lugu deciding on its own,
     * and deciding on its own to spend mobile data is not a thing it should ever do.
     */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<AutoDownloadWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(AUTO_DOWNLOAD_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * One pass now, because a sign-in has just made the server reachable.
     *
     * A pass during a lapse ends without a retry, and the periodic one keeps `KEEP`, so
     * without this a new episode waited up to six hours after the sign-in. The constraints
     * are the periodic pass's own, for the reason [schedulePeriodic] gives. A pass with
     * nothing switched on returns at once, so this costs nothing on an untouched install.
     */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(AUTO_DOWNLOAD_NOW_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Downloads what is new in the play queue, now or as soon as there is unmetered Wi-Fi.
     *
     * Unmetered for the reason [schedulePeriodic] gives. No battery constraint: somebody
     * has just queued the item, and expects to see it arrive.
     *
     * `REPLACE`, with a name of its own. A pass reads the whole queue, so the new pass also
     * does what the replaced one had left, and an entry added while a pass runs is not lost.
     * `KEEP` would lose it, and an appended job would leave one waiting job for each entry
     * that is queued away from Wi-Fi.
     */
    fun fetchQueued(context: Context) {
        val request = OneTimeWorkRequestBuilder<QueueDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(FETCH_QUEUED_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Downloads the new episodes that the mirror already holds, for the podcasts whose switch
     * is on. The constraint and the policy are those of [fetchQueued], for the same reasons.
     */
    fun fetchNewEpisodes(context: Context) {
        val request = OneTimeWorkRequestBuilder<NewEpisodeDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(FETCH_NEW_EPISODES_WORK, ExistingWorkPolicy.REPLACE, request)
    }
}
