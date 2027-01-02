package io.github.lightheaded.lugu.playback

import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.NextUp
import io.github.lightheaded.lugu.core.sync.QueueItem
import io.github.lightheaded.lugu.core.sync.QueuePrefs
import io.github.lightheaded.lugu.core.sync.QueueRepository
import javax.inject.Inject
import javax.inject.Singleton

/** What follows the thing that just ended, and whether to start it. */
data class Continuation(
    val resumption: Resumption,
    val reason: String?,
    /** False when the listener asked to be consulted before something new begins. */
    val autoStart: Boolean,
)

/** Injected so the service does not need to know what a queue is. */
interface ContinuationResolver {
    suspend fun resolveNext(finishedItemId: String, finishedEpisodeId: String?): Continuation?
}

/**
 * End of book, and no UI necessarily alive to decide what happens next.
 *
 * This runs in the playback service for the same reason resumption does: the moment it
 * matters most is in a car, where the app is not on screen and may not be in memory.
 * What comes next is decided entirely from Room — the queue, the series, the episode
 * list — so the decision itself is made offline, and only the playable URLs may need the
 * network.
 */
@Singleton
class DefaultContinuationResolver @Inject constructor(
    private val authRepository: AuthRepository,
    private val queueRepository: QueueRepository,
    private val queuePrefs: QueuePrefs,
    private val resumptionResolver: ResumptionResolver,
    private val downloadRepository: DownloadRepository,
    private val stateHolder: PlaybackStateHolder,
) : ContinuationResolver {

    override suspend fun resolveNext(finishedItemId: String, finishedEpisodeId: String?): Continuation? {
        val account = authRepository.account() ?: return null
        val next = queueRepository.next(account, finishedItemId, finishedEpisodeId) ?: return null

        val (planned, reason, isSuggestion) = when (next) {
            is NextUp.Queued -> Triple(next.item, null, false)
            is NextUp.Suggested -> Triple(next.item, next.reason, true)
        }

        var item = planned
        val resumption = resumptionResolver.resolve(item.libraryItemId, item.episodeId)
            ?: run {
                // The next episode is not on the phone and the server did not answer. On a
                // road with no signal, a later episode that is downloaded beats silence.
                if (!isSuggestion || finishedEpisodeId == null) return null
                item = downloadedAfter(account, finishedItemId, finishedEpisodeId, planned) ?: return null
                resumptionResolver.resolve(item.libraryItemId, item.episodeId) ?: return null
            }
        val askFirst = isSuggestion && queuePrefs.current().askBeforeSuggestion

        // A suggestion that is only being cued goes back to the head of the queue, so
        // declining the prompt does not throw the answer away and the queue screen shows
        // what lugu was about to do.
        if (askFirst) queueRepository.offer(account, item)
        stateHolder.setContinuationNotice(item.libraryItemId, item.episodeId, reason, cued = askFirst)

        return Continuation(resumption = resumption, reason = reason, autoStart = !askFirst)
    }

    private suspend fun downloadedAfter(
        account: ActiveAccount,
        podcastId: String,
        finishedEpisodeId: String,
        planned: QueueItem,
    ): QueueItem? = queueRepository.episodesAfter(account, podcastId, finishedEpisodeId)
        .firstOrNull { downloadRepository.completedRow(account, podcastId, it.id) != null }
        ?.let { planned.copy(episodeId = it.id, title = it.title, durationSec = it.durationSec) }
}
