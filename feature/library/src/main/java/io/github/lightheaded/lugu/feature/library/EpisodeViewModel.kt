package io.github.lightheaded.lugu.feature.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.MediaProgress
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.LibraryRepository
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.QueueRepository
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EpisodeUiState(
    val showTitle: String = "",
    /**
     * The show this episode belongs to. Known from the route, so the way to the show works
     * before the episode has loaded and after a feed has withdrawn it.
     */
    val showItemId: String? = null,
    /** Who makes the show, as the mirror holds the name. Null when the feed names nobody. */
    val showAuthor: String? = null,
    val episode: PodcastEpisode? = null,
    /** The show's cover. Coil's cache serves it offline once it has been seen. */
    val coverUrl: String? = null,
    val progressFraction: Float = 0f,
    val positionSec: Double = 0.0,
    val isFinished: Boolean = false,
    val download: DownloadStatus? = null,
    /**
     * False until the sync attempt has ended. A missing episode is only said to be gone
     * after that: before it, the row may simply not have arrived yet.
     */
    val loaded: Boolean = false,
    val message: String? = null,
)

/**
 * A change to one episode, or to a selection, that has happened and can still be taken back.
 *
 * [Download] holds the downloads that were taken away. See [RemovedDownload].
 *
 * [Progress] keeps the progress from before a finished mark, so undo puts the position
 * back too, not only the flag. See [ProgressChange].
 */
internal sealed class RowUndo(val text: String) {
    class Download(
        val account: ActiveAccount,
        val removed: List<RemovedDownload>,
        text: String,
    ) : RowUndo(text)

    class Progress(
        val changes: List<ProgressChange>,
        val isFinished: Boolean,
        text: String,
    ) : RowUndo(text) {
        /**
         * This offer without the episode that now plays, or null when nothing is left of it.
         * The text counts again, because it names how many rows an Undo puts back. A null
         * [episodeId] means every episode of the item.
         */
        fun without(itemId: String, episodeId: String?): Progress? {
            val left = changes.filterNot { it.itemId == itemId && (episodeId == null || it.episodeId == episodeId) }
            return when (left.size) {
                0 -> null
                changes.size -> this
                else -> Progress(left, isFinished, markedLine(left.map { it.episodeId }, isFinished))
            }
        }
    }
}

/** The receipt for a finished mark on a selection, whose rows are named by [episodeIds]. */
internal fun markedLine(episodeIds: List<String?>, isFinished: Boolean): String =
    "Marked ${countOfRows(episodeIds)} as ${if (isFinished) "finished" else "not finished"}"

/**
 * "3 books", "3 episodes", or "3 items" for a mix of the two. A null id is a book, because
 * only an episode has one.
 */
internal fun countOfRows(episodeIds: List<String?>): String {
    val noun = when {
        episodeIds.all { it == null } -> "book"
        episodeIds.none { it == null } -> "episode"
        else -> "item"
    }
    return if (episodeIds.size == 1) "1 $noun" else "${episodeIds.size} ${noun}s"
}

/**
 * The marked rows to delete for good when [next] takes the place of [older], or when [older]
 * just ends and [next] is null.
 *
 * Not the ones that [next] holds too (cancelled, asked for again, cancelled again): there is
 * one row for both, and to delete it would leave the newer Undo with nothing to restore.
 */
internal fun rowsToSettle(older: RowUndo, next: RowUndo?): List<DownloadEntity> {
    if (older !is RowUndo.Download) return emptyList()
    val kept = (next as? RowUndo.Download)
        ?.takeIf {
            it.account.serverId == older.account.serverId && it.account.userId == older.account.userId
        }
        ?.removed.orEmpty()
        .map { it.itemId to it.episodeId }
        .toSet()
    return older.removed.filterNot { (it.itemId to it.episodeId) in kept }.mapNotNull { it.deferred }
}

/**
 * One download that was taken away.
 *
 * With a [deferred] row it is only marked for deletion: nothing has left disk, so undo is an
 * exact restore. With no row it was cancelled at once, and undo asks for it again.
 */
internal data class RemovedDownload(
    val itemId: String,
    val episodeId: String?,
    val deferred: DownloadEntity?,
)

/**
 * One book's or episode's progress from [before] a finished mark. [after] is the row's `lastUpdateMs`
 * right after the mark: undo applies only while nothing newer (playback, a sync) has written
 * the row.
 */
internal data class ProgressChange(
    val itemId: String,
    val episodeId: String?,
    val before: MediaProgress?,
    val after: Long?,
)

/** One download that a batch takes away. A download that is not complete is cancelled. */
internal data class DownloadToRemove(val itemId: String, val episodeId: String?, val isComplete: Boolean)

internal fun DownloadStatus.toRemove() = DownloadToRemove(libraryItemId, episodeId, isComplete)

/** The receipt for a batch of downloads that had not ended. */
internal fun cancelledDownloadsLine(count: Int): String =
    if (count == 1) "Download cancelled" else "Cancelled $count downloads"

/**
 * One book or episode that a finished mark is about, with the length to use when nothing is
 * stored. A book has no [episodeId].
 */
internal data class RowToMark(val itemId: String, val episodeId: String?, val durationSec: Double)

/**
 * The undo offer for a screen of rows: one change at a time, as on the podcast page.
 *
 * Shared by the episode page and by the lists of the Library tab, so all keep the same
 * promise. A newer change settles the older one first, as a timeout would.
 */
internal class RowUndos(
    private val scope: CoroutineScope,
    private val authRepository: AuthRepository,
    private val downloadRepository: DownloadRepository,
    private val progressRepository: ProgressRepository,
    /** Where a refusal goes when an undo cannot ask for a download again. */
    private val onMessage: (String) -> Unit,
) {
    private val pending = MutableStateFlow<RowUndo?>(null)

    val current: StateFlow<RowUndo?> = pending

    /** Deletes a completed download, or cancels one still running, and offers Undo. */
    suspend fun removeDownload(
        account: ActiveAccount,
        itemId: String,
        episodeId: String?,
        download: DownloadStatus?,
    ) {
        if (download == null) return
        val removed = if (download.isComplete) {
            val row = downloadRepository.deferDelete(account, itemId, episodeId) ?: return
            RemovedDownload(itemId, episodeId, row)
        } else {
            cancel(account, itemId, episodeId)
        }
        val text = if (download.isComplete) "Download removed" else "Download cancelled"
        offer(RowUndo.Download(account, listOf(removed), text))
    }

    /** The batch form: all of [downloads], behind one Undo. */
    suspend fun removeDownloads(account: ActiveAccount, downloads: List<DownloadToRemove>) = withContext(NonCancellable) {
        val removed = downloads.mapNotNull {
            if (it.isComplete) {
                // Null when the row went away since it was drawn: nothing is left to remove.
                downloadRepository.deferDelete(account, it.itemId, it.episodeId)
                    ?.let { row -> RemovedDownload(it.itemId, it.episodeId, row) }
            } else {
                cancel(account, it.itemId, it.episodeId)
            }
        }
        if (removed.isEmpty()) return@withContext
        val text = if (downloads.none { it.isComplete }) {
            cancelledDownloadsLine(removed.size)
        } else {
            removedDownloadsLine(removed.size)
        }
        offer(RowUndo.Download(account, removed, text))
    }

    /**
     * Only marked, as a delete is: Undo puts it back in its place in the queue, and it
     * continues from the bytes it has.
     */
    private suspend fun cancel(account: ActiveAccount, itemId: String, episodeId: String?): RemovedDownload {
        // A download can end between the drawing of the row and the tap. It is then a delete.
        val row = downloadRepository.deferCancel(account, itemId, episodeId)
            ?: downloadRepository.deferDelete(account, itemId, episodeId)
        if (row == null) downloadRepository.remove(account, itemId, episodeId)
        return RemovedDownload(itemId, episodeId, row)
    }

    /** Sets the finished mark, keeping the progress from before it for Undo. */
    suspend fun setFinished(
        account: ActiveAccount,
        itemId: String,
        episodeId: String,
        isFinished: Boolean,
        durationSec: Double,
    ): Unit = mark(
        account,
        listOf(RowToMark(itemId, episodeId, durationSec)),
        isFinished,
        if (isFinished) "Marked as finished" else "Marked as not finished",
    )

    /** The batch form: one direction for all of [rows], behind one Undo. */
    suspend fun setFinished(
        account: ActiveAccount,
        rows: List<RowToMark>,
        isFinished: Boolean,
    ): Unit = mark(account, rows, isFinished, markedLine(rows.map { it.episodeId }, isFinished))

    private suspend fun mark(
        account: ActiveAccount,
        rows: List<RowToMark>,
        isFinished: Boolean,
        text: String,
    ) {
        if (rows.isEmpty()) return
        val changes = rows.map {
            val before = progressRepository.snapshot(account, it.itemId, it.episodeId)
            progressRepository.setFinished(account, it.itemId, it.episodeId, isFinished, it.durationSec)
            val after = progressRepository.snapshot(account, it.itemId, it.episodeId)?.lastUpdateMs
            ProgressChange(it.itemId, it.episodeId, before, after)
        }
        offer(RowUndo.Progress(changes, isFinished, text))
    }

    /** Swaps the offer first, so an Undo tap on the old notice cannot win while it settles. */
    private fun offer(next: RowUndo) {
        if (!scope.isActive) {
            // The screen closed while the batch ran. Nobody can undo it, so it stands.
            settle(next, next = null)
            return
        }
        val older = pending.getAndUpdate { next }
        older?.let { settle(it, next) }
    }

    /**
     * Puts back exactly what [shown] took away, if it is still the pending change. A tap on
     * an old notice after a newer change does nothing, rather than undo the newer one.
     */
    fun undo(shown: RowUndo) {
        if (!pending.compareAndSet(shown, null)) return
        scope.launch {
            // To the end, also when the screen closes: a row that is not put back yet is still
            // marked for deletion, and the next start of the app would delete its files.
            withContext(NonCancellable) { putBack(shown) }
        }
    }

    private suspend fun putBack(shown: RowUndo) {
        val account = authRepository.account() ?: return
        when (shown) {
            is RowUndo.Download -> {
                // Only the first refusal is said: the rest give the same answer.
                var refusal: String? = null
                shown.removed.forEach { removed ->
                    if (removed.deferred != null) {
                        downloadRepository.restoreDeferred(account, removed.deferred)
                    } else {
                        downloadRepository.download(account, removed.itemId, removed.episodeId)
                            .onFailure {
                                refusal = refusal ?: actionFailureText(it, "Could not start the download")
                            }
                    }
                }
                refusal?.let(onMessage)
            }

            // Newer listening keeps its position. See [ProgressRepository.restore].
            is RowUndo.Progress -> shown.changes.forEach {
                progressRepository.restore(
                    account,
                    it.itemId,
                    it.episodeId,
                    it.before,
                    ifUnchangedSince = it.after,
                )
            }
        }
    }

    /** Lets [shown] stand once its notice closes with no undo. */
    fun dismiss(shown: RowUndo) {
        if (!pending.compareAndSet(shown, null)) return
        settle(shown, next = null)
    }

    /**
     * Playback of this item started here, so a finished-mark undo would fight it. Only what
     * plays leaves the offer: the rest of a selection can still be taken back.
     */
    fun dropProgressUndo(itemId: String, episodeId: String?) {
        val last = pending.value as? RowUndo.Progress ?: return
        pending.compareAndSet(last, last.without(itemId, episodeId))
    }

    /**
     * Ends each offer when its time is up, for as long as the caller runs this.
     *
     * For a list whose view model outlives the screen: the tab can leave with an Undo on
     * offer, and a deferred delete must still free its files when the time is up.
     */
    suspend fun endOffersAfter(noticeMillis: Flow<Long>) {
        pending.collectLatest { shown ->
            if (shown == null) return@collectLatest
            delay(noticeMillis.first())
            dismiss(shown)
        }
    }

    /**
     * The screen is going away with an undo still on offer: the change stands, and a
     * deferred delete is finished on a scope that outlives the view model.
     */
    fun settleOnClose() {
        val last = pending.getAndUpdate { null } as? RowUndo.Download ?: return
        downloadRepository.finalizeDeferredLater(last.account, last.removed.mapNotNull { it.deferred })
    }

    /** Only a deferred delete has work left: its files are still on disk until now. */
    private fun settle(last: RowUndo, next: RowUndo?) {
        val rows = rowsToSettle(last, next)
        if (last !is RowUndo.Download || rows.isEmpty()) return
        // On a scope that outlives the screen, so that leaving it cannot stop this halfway.
        downloadRepository.finalizeDeferredLater(last.account, rows)
    }
}

/** How long an Undo stays offered: the same setting as the player's own notices. */
internal fun noticeMillisOf(playbackPrefs: PlaybackPrefs) =
    playbackPrefs.settings.map { it.noticeSeconds.coerceAtLeast(1) * 1_000L }

/**
 * One episode, and everything needed to decide whether to hear it.
 *
 * Reads from the mirror like every other page, so an episode named in a notification opens
 * with its show notes on a phone with no signal — the sync that found the episode wrote its
 * description at the same time.
 *
 * The episode itself is read once rather than observed. A description does not change while
 * somebody is reading it, and the two facts that do move — the position and the download —
 * arrive as flows of their own. The one-shot read is taken again when the detail sync
 * finishes, which covers the only case where the row is not there yet: a link followed into
 * a podcast this phone has never opened.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EpisodeViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val libraryRepository: LibraryRepository,
    private val progressRepository: ProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val queueRepository: QueueRepository,
    playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    private val itemId: String = checkNotNull(savedStateHandle["itemId"])

    private val episodeId: String = checkNotNull(savedStateHandle["episodeId"])

    private val episode = MutableStateFlow<PodcastEpisode?>(null)

    private val loaded = MutableStateFlow(false)

    private val message = MutableStateFlow<String?>(null)

    private val undos = RowUndos(
        viewModelScope,
        authRepository,
        downloadRepository,
        progressRepository,
        onMessage = { message.value = it },
    )

    /** The last change that can be taken back, while it still can. */
    internal val undo: StateFlow<RowUndo?> = undos.current

    internal val noticeMillis: StateFlow<Long> = noticeMillisOf(playbackPrefs)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 10_000L)

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<EpisodeUiState> = account
        .flatMapLatest { current ->
            if (current == null) {
                loaded.map { EpisodeUiState(showItemId = itemId, loaded = it) }
            } else {
                combine(
                    libraryRepository.observeItem(current, itemId),
                    episode,
                    progressRepository.observeAll(current),
                    downloadRepository.observeForItem(current, itemId),
                    combine(loaded, message) { isLoaded, note -> isLoaded to note },
                ) { item, row, progress, downloads, (isLoaded, note) ->
                    val own = progress.firstOrNull {
                        it.libraryItemId == itemId && it.episodeId == episodeId
                    }
                    EpisodeUiState(
                        showTitle = item?.title.orEmpty(),
                        showItemId = itemId,
                        showAuthor = item?.authorName?.takeIf { it.isNotBlank() },
                        episode = row,
                        coverUrl = "${current.baseUrl}/api/items/$itemId/cover?width=400",
                        progressFraction = own?.progress?.toFloat()?.coerceIn(0f, 1f) ?: 0f,
                        positionSec = own?.currentTimeSec ?: 0.0,
                        isFinished = own?.isFinished == true,
                        download = downloads.firstOrNull { it.episodeId == episodeId },
                        loaded = isLoaded,
                        message = note,
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EpisodeUiState(showItemId = itemId))

    fun download() {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.download(current, itemId, episodeId)
                .onSuccess { outcome -> queuedNote(outcome)?.let { message.value = it } }
                .onFailure { message.value = actionFailureText(it, "Could not start the download") }
        }
    }

    /** Takes the download away at once; the snackbar offers it back. */
    fun removeDownload() {
        val row = state.value.download
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            undos.removeDownload(current, itemId, episodeId, row)
        }
    }

    fun playNext() {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            queueRepository.addNext(current, itemId, episodeId)
            message.value = "Playing next"
        }
    }

    fun addToQueue() {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            queueRepository.addLast(current, itemId, episodeId)
            message.value = "Added to the queue"
        }
    }

    /**
     * The same mark the episode list sets, with the duration as the fallback it needs.
     * Undo in the snackbar puts the position back, so a mistaken mark costs nobody their place.
     */
    fun setFinished(isFinished: Boolean) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            val duration = state.value.episode?.durationSec ?: 0.0
            undos.setFinished(current, itemId, episodeId, isFinished, duration)
        }
    }

    internal fun undo(shown: RowUndo) = undos.undo(shown)

    internal fun dismissUndo(shown: RowUndo) = undos.dismiss(shown)

    /** Starting playback here settles a finished-mark undo for this episode. */
    fun onPlayStarted() = undos.dropProgressUndo(itemId, episodeId)

    override fun onCleared() {
        undos.settleOnClose()
    }

    fun dismissMessage() {
        message.value = null
    }

    private suspend fun read(current: ActiveAccount) {
        episode.value = libraryRepository.episode(current, episodeId)
    }

    init {
        viewModelScope.launch {
            try {
                // Inside the try, so that no account still ends the wait.
                val current = authRepository.account() ?: return@launch
                read(current)
                // The mirror is drawn first and the sync is a top-up, exactly as on the item
                // page. It matters more here: this page can be opened from a notification, and
                // waiting on the network before drawing show notes that are already on the
                // phone would make an offline tap look like a broken page.
                libraryRepository.syncItemDetail(current, itemId)
                read(current)
            } finally {
                // Only now is a missing row really missing. Set in finally so that a sync
                // that throws still ends the wait.
                loaded.value = true
            }
        }
    }
}
