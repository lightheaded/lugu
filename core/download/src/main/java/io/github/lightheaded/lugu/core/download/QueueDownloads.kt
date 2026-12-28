package io.github.lightheaded.lugu.core.download

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.db.QueueDao
import io.github.lightheaded.lugu.core.db.QueueEntity
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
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
import kotlinx.coroutines.sync.withLock

/**
 * Starts a download pass when the queue gains an entry, or when the setting goes on.
 *
 * It watches the queue table and not the screens. So an entry counts whoever adds it: a
 * list, the car, or a continuation rule. With the setting off it does not read the queue at
 * all, and with nothing new in the queue it starts no job.
 */
@Singleton
class QueueDownloadWatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val downloadPrefs: DownloadPrefs,
    private val queueDao: QueueDao,
) {
    /** The queue of one account, or [queued] null while the setting is off. */
    private data class Watched(val account: ActiveAccount, val queued: Set<String>?)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    fun start(scope: CoroutineScope) {
        val watched: Flow<Watched?> = combine(
            authRepository.observeAccount().distinctUntilChanged(),
            downloadPrefs.settings.map { it.autoDownloadQueue }.distinctUntilChanged(),
        ) { account, enabled -> account to enabled }
            .flatMapLatest { (account, enabled) ->
                when {
                    account == null -> flowOf(null)
                    !enabled -> flowOf(Watched(account, queued = null))
                    else -> queueDao.observeQueue(account.serverId, account.userId).map { rows ->
                        Watched(account, keysOf(account, rows))
                    }
                }
            }
        scope.launch {
            watched
                // A set, so a new order of the same entries is not a change.
                .distinctUntilChanged()
                // Several entries added together make one pass. Nothing is lost if the
                // process ends inside the wait: the next start finds the same new entries.
                .debounce(SETTLE_MS)
                // The periodic pass still applies the rule if this watch ends.
                .catch { Log.w(TAG, "The queue watch ended", it) }
                .collect { state -> if (state != null) runCatching { onQueue(state) } }
        }
    }

    private suspend fun onQueue(state: Watched) = downloadPrefs.settledQueueLock.withLock {
        // Read first: most looks at the queue change nothing, and then nothing is written.
        val before = downloadPrefs.settledQueueKeys()
        // Read again and not taken from the event, which is a second old: an Undo can have
        // put entries back since, and their marks must not go.
        val queued = if (state.queued == null) emptySet() else keysOf(state.account, all(state.account))
        if (QueueDownloadRule.retained(before, state.account, queued) != before) {
            downloadPrefs.updateSettledQueueKeys { QueueDownloadRule.retained(it, state.account, queued) }
        }
        if (QueueDownloadRule.fresh(queued, before).isNotEmpty()) DownloadScheduler.fetchQueued(context)
    }

    private suspend fun all(account: ActiveAccount) = queueDao.all(account.serverId, account.userId)

    private fun keysOf(account: ActiveAccount, rows: List<QueueEntity>): Set<String> =
        rows.mapTo(mutableSetOf()) { QueueDownloadRule.key(account, it.libraryItemId, it.episodeKey) }

    private companion object {
        const val TAG = "QueueDownloads"
        const val SETTLE_MS = 1_000L
    }
}

/** One pass of the queue rule only. See [DownloadScheduler.fetchQueued]. */
@HiltWorker
class QueueDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authRepository: AuthRepository,
    private val autoDownloader: AutoDownloader,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val account = authRepository.account() ?: return Result.success()
        // As in AutoDownloadWorker: nothing works without a token, and the sign-in that ends
        // the lapse runs every rule again, this one included.
        if (authRepository.lapsedAccount() != null) return Result.success()
        return runCatching { autoDownloader.runQueueRule(account) }.fold(
            onSuccess = { Result.success() },
            onFailure = { if (SyncRetry.worthRetrying(it)) Result.retry() else Result.success() },
        )
    }
}
