package io.github.lightheaded.lugu.core.download

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.db.EpisodeDao
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.NewEpisodeRule
import io.github.lightheaded.lugu.core.sync.SyncRetry
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Starts a download pass when the mirror gains a new episode of a podcast whose switch is on.
 *
 * The periodic pass looks every six hours. Without this watch, an episode that is on the
 * podcast's page already, from a sync or a visit, would sit there and wait for it. With no
 * switch on, it reads no episodes at all.
 */
@Singleton
class NewEpisodeDownloadWatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val downloadPrefs: DownloadPrefs,
    private val episodeDao: EpisodeDao,
) {
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    fun start(scope: CoroutineScope) {
        val fresh: Flow<Set<String>> = authRepository.observeAccount().distinctUntilChanged()
            .flatMapLatest { account ->
                if (account == null) {
                    flowOf(emptySet())
                } else {
                    downloadPrefs.observeNewEpisodeRules(account.serverId, account.userId)
                        .flatMapLatest { rules -> freshOf(account, rules) }
                }
            }
        scope.launch {
            fresh
                // An episode that does not fit under the cap stays fresh, and must not start
                // a pass on every write to the table.
                .distinctUntilChanged()
                .debounce(SETTLE_MS)
                // The periodic pass still applies the rule if this watch ends.
                .catch { Log.w(TAG, "The new-episode watch ended", it) }
                .collect { if (it.isNotEmpty()) runCatching { DownloadScheduler.fetchNewEpisodes(context) } }
        }
    }

    private fun freshOf(account: ActiveAccount, rules: Map<String, NewEpisodeRule>): Flow<Set<String>> {
        if (rules.isEmpty()) return flowOf(emptySet())
        val perPodcast = rules.map { (itemId, rule) ->
            episodeDao.observeIdsPublishedAfter(account.serverId, account.userId, itemId, rule.sinceMs)
                .map { ids -> ids.filterNot { it in rule.settledIds } }
        }
        return combine(perPodcast) { lists -> lists.flatMapTo(mutableSetOf()) { it } }
    }

    private companion object {
        const val TAG = "NewEpisodeDownloads"
        const val SETTLE_MS = 1_000L
    }
}

/** One pass of the new-episode rule only. See [DownloadScheduler.fetchNewEpisodes]. */
@HiltWorker
class NewEpisodeDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authRepository: AuthRepository,
    private val autoDownloader: AutoDownloader,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val account = authRepository.account() ?: return Result.success()
        // As in QueueDownloadWorker: the sign-in that ends the lapse runs every rule again.
        if (authRepository.lapsedAccount() != null) return Result.success()
        return runCatching { autoDownloader.runNewEpisodeRule(account) }.fold(
            onSuccess = { Result.success() },
            onFailure = { if (SyncRetry.worthRetrying(it)) Result.retry() else Result.success() },
        )
    }
}
