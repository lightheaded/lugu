package io.github.lightheaded.lugu.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.QueueItem
import io.github.lightheaded.lugu.core.sync.QueueRemoval
import io.github.lightheaded.lugu.core.sync.QueueRepository
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * How a queue entry is named in a selection.
 *
 * The same book can sit in the queue as several episodes, so the item id alone does not
 * identify a row; the pair does, and it is already what the list uses as its key.
 */
internal val QueueItem.rowKey: String get() = "$libraryItemId#${episodeId.orEmpty()}"

/** Where a tap on a queue row goes. A tap never plays: the play button does that. */
internal enum class QueueTap { ITEM, EPISODE, NOTHING }

/** What one queue row lets the listener do, apart from its place in the queue. */
internal data class QueueRowOffers(val tap: QueueTap, val playAndDownload: Boolean)

/**
 * An entry that the library no longer holds comes with no title. There is no page to open
 * and nothing to play or download, so its row can only be moved or removed.
 */
internal fun queueRowOffers(item: QueueItem): QueueRowOffers = when {
    item.title.isBlank() -> QueueRowOffers(QueueTap.NOTHING, playAndDownload = false)
    item.episodeId != null -> QueueRowOffers(QueueTap.EPISODE, playAndDownload = true)
    else -> QueueRowOffers(QueueTap.ITEM, playAndDownload = true)
}

/**
 * The picked entries that a "Download" on the selection bar has work to do for: still in
 * the library, and with no download yet or one that failed.
 */
internal fun entriesToDownload(
    picked: List<QueueItem>,
    downloads: Map<String, DownloadStatus>,
): List<QueueItem> = picked.filter { item ->
    val download = downloads[item.rowKey]
    queueRowOffers(item).playAndDownload && (download == null || download.isFailed)
}

data class QueueUiState(
    val items: List<QueueItem> = emptyList(),
    /** The download of each entry that has one, by its row key. */
    val downloads: Map<String, DownloadStatus> = emptyMap(),
    val selectionActive: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    /** False until Room has answered once, so "Nothing queued" does not flash on the way in. */
    val loaded: Boolean = false,
    /** The server of the account, for the covers. */
    val baseUrl: String? = null,
) {
    /** The grid's width, so a cover the grid already loaded comes from the cache. */
    fun coverUrl(itemId: String): String? = baseUrl?.let { "$it/api/items/$itemId/cover?width=400" }
}

/**
 * A change that has happened and can still be taken back.
 *
 * The queue is the one list in lugu that is built by hand, entry by entry, so losing it to
 * a stray tap costs work no sync can return. Confirming every removal would tax the
 * ordinary case to guard the rare one; this is the other way round — the removal happens at
 * once, and the way back stays open for as long as the notice does.
 */
internal sealed class QueueUndo(val text: String) {
    /** Entries that left the queue. */
    class Entries(val removal: QueueRemoval, text: String) : QueueUndo(text)

    /**
     * A download that was deleted or cancelled. [row] is only marked for deletion until the
     * notice closes, so undo is an exact restore. The entry itself stays in the queue.
     */
    class Download(val account: ActiveAccount, val row: DownloadEntity, text: String) : QueueUndo(text)
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QueueViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val queueRepository: QueueRepository,
    private val downloadRepository: DownloadRepository,
    private val downloadPrefs: DownloadPrefs,
    private val playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    private val selection = MutableStateFlow(Selection())

    private val undoable = MutableStateFlow<QueueUndo?>(null)

    /** The last removal, while it can still be taken back. */
    internal val undo: StateFlow<QueueUndo?> = undoable

    private val note = MutableStateFlow<String?>(null)

    /** What a download tap has to say, for the snackbar. */
    val message: StateFlow<String?> = note

    /** The download settings, for the queue switch. Null until the store has answered. */
    val downloadSettings: StateFlow<DownloadSettings?> = downloadPrefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Read from the source, not from a state flow whose first null means "not known yet":
    // here a null must mean "no account", which is an answer.
    val state: StateFlow<QueueUiState> = authRepository.observeAccount()
        .flatMapLatest { current ->
            if (current == null) {
                flowOf(QueueUiState(loaded = true))
            } else {
                combine(
                    queueRepository.observe(current),
                    downloadRepository.observeAll(current),
                    selection,
                ) { items, downloads, picked ->
                    // Playing through removes rows underneath the selection, so what is
                    // ticked is reconciled against what is still queued on every emission.
                    val keys = items.mapTo(mutableSetOf()) { it.rowKey }
                    val onScreen = picked.retaining(keys)
                    QueueUiState(
                        items = items,
                        downloads = downloads
                            .associateBy { "${it.libraryItemId}#${it.episodeId.orEmpty()}" }
                            .filterKeys { it in keys },
                        selectionActive = onScreen.active,
                        selectedIds = onScreen.ids,
                        loaded = true,
                        baseUrl = current.baseUrl,
                    )
                }
            }
        }
        // A running download writes its row every second, and each write builds this again.
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QueueUiState())

    init {
        // The time of an Undo runs here and not in the screen. A tap on a row opens a page
        // over this screen, and the offer must end, and its files go, while that page shows.
        // The time is the one the player's notices use: one setting for every way back.
        viewModelScope.launch {
            undoable.collectLatest { pending ->
                if (pending == null) return@collectLatest
                delay(noticeMillisOf(playbackPrefs).first())
                dismissUndo(pending)
            }
        }
    }

    fun remove(item: QueueItem) = withAccount { account ->
        queueRepository.remove(account, listOf(item.libraryItemId to item.episodeId))
            ?.let { offerUndo(QueueUndo.Entries(it, "Removed ${item.title.ifBlank { "the entry" }}")) }
    }

    /** Moves the entry [key] to its place in [order], both by [rowKey]. */
    fun move(key: String, order: List<String>) = withAccount { queueRepository.place(it, key, order) }

    fun clear() = withAccount { account ->
        queueRepository.clear(account)
            ?.let { offerUndo(QueueUndo.Entries(it, "Cleared the queue — ${entryCount(it.size)}")) }
    }

    fun setAutoDownloadQueue(enabled: Boolean) {
        viewModelScope.launch { downloadPrefs.setAutoDownloadQueue(enabled) }
    }

    fun download(item: QueueItem) = withAccount { account ->
        downloadRepository.download(account, item.libraryItemId, item.episodeId)
            .onSuccess { outcome -> queuedNote(outcome)?.let { note.value = it } }
            .onFailure { note.value = actionFailureText(it, "Could not start the download") }
    }

    /** Deletes a finished download, or cancels one that is not. The entry stays queued. */
    fun removeDownload(item: QueueItem) {
        val status = state.value.downloads[item.rowKey] ?: return
        withAccount { account ->
            if (status.isComplete) {
                downloadRepository.deferDelete(account, item.libraryItemId, item.episodeId)
                    ?.let { offerUndo(QueueUndo.Download(account, it, "Download removed")) }
            } else {
                downloadRepository.deferCancel(account, item.libraryItemId, item.episodeId)
                    ?.let { offerUndo(QueueUndo.Download(account, it, "Download cancelled")) }
            }
        }
    }

    /**
     * Puts back what [shown] took away, if it is still the pending change. A tap on an old
     * notice after a newer change does nothing, rather than undo the newer one.
     */
    internal fun undo(shown: QueueUndo) {
        if (!undoable.compareAndSet(shown, null)) return
        when (shown) {
            is QueueUndo.Entries -> viewModelScope.launch { queueRepository.restore(shown.removal) }
            is QueueUndo.Download -> viewModelScope.launch {
                downloadRepository.restoreDeferred(shown.account, shown.row)
            }
        }
    }

    internal fun dismissUndo(shown: QueueUndo) {
        if (undoable.compareAndSet(shown, null)) settle(shown)
    }

    fun dismissMessage() {
        note.value = null
    }

    /** The undo dies with the screen, so a deferred delete is due now. */
    override fun onCleared() {
        undoable.getAndUpdate { null }?.let { settle(it) }
    }

    /**
     * A newer change settles the older one first, as a timeout does. Not if both are the
     * download of the same entry (cancelled, asked for again, cancelled again): there is one
     * row for both, and to settle the older one would delete what the newer one can restore.
     */
    private fun offerUndo(next: QueueUndo) {
        val older = undoable.getAndUpdate { next } ?: return
        if (!sameDownload(older, next)) settle(older)
    }

    private fun sameDownload(older: QueueUndo, next: QueueUndo): Boolean =
        older is QueueUndo.Download && next is QueueUndo.Download &&
            older.account.serverId == next.account.serverId && older.account.userId == next.account.userId &&
            older.row.libraryItemId == next.row.libraryItemId && older.row.episodeKey == next.row.episodeKey

    /**
     * Only a removed download has work left: its files are on disk until now. On the
     * repository's own scope, because the last call comes from [onCleared].
     */
    private fun settle(last: QueueUndo) {
        if (last is QueueUndo.Download) downloadRepository.finalizeDeferredLater(last.account, listOf(last.row))
    }

    private fun entryCount(size: Int) = if (size == 1) "1 entry" else "$size entries"

    /**
     * Selection is entered from the app bar here, not by long-press.
     *
     * Long-press on this screen already means "pick this row up and move it", which is
     * the queue's whole reason for existing. Overloading it would make both gestures
     * unreliable, so selecting is a separate, deliberate mode.
     */
    fun enterSelection() {
        selection.value = selection.value.entered()
    }

    fun toggleSelection(key: String) {
        selection.value = selection.value.toggle(key)
    }

    fun selectAll() {
        selection.value = selection.value.selectAll(state.value.items.map { it.rowKey })
    }

    fun clearSelection() {
        selection.value = selection.value.cleared()
    }

    /** Removing several is one step with one Undo, not one press each. */
    fun removeSelected() {
        val chosen = state.value.items.filter { it.rowKey in state.value.selectedIds }
        if (chosen.isEmpty()) return
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            val removal = queueRepository.remove(current, chosen.map { it.libraryItemId to it.episodeId })
            clearSelection()
            removal?.let { offerUndo(QueueUndo.Entries(it, "Removed ${entryCount(it.size)}")) }
        }
    }

    /** Downloads the picked entries, in the order of the queue. What has a download is passed over. */
    fun downloadSelected() {
        val now = state.value
        val picked = now.items.filter { it.rowKey in now.selectedIds }
        if (picked.isEmpty()) return
        val wanted = entriesToDownload(picked, now.downloads)
        clearSelection()
        if (wanted.isEmpty()) {
            note.value = "Nothing to download in the selection"
            return
        }
        withAccount { account ->
            var refusal: String? = null
            var waiting: String? = null
            wanted.forEach { item ->
                downloadRepository.download(account, item.libraryItemId, item.episodeId)
                    .onSuccess { outcome -> waiting = waiting ?: queuedNote(outcome) }
                    .onFailure { failure -> refusal = refusal ?: actionFailureText(failure, "Could not start the download") }
            }
            note.value = refusal ?: waiting ?: "Downloading ${entryCount(wanted.size)}"
        }
    }

    private fun withAccount(block: suspend (ActiveAccount) -> Unit) {
        viewModelScope.launch { authRepository.account()?.let { block(it) } }
    }
}
