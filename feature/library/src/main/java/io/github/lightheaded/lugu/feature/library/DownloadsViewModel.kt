package io.github.lightheaded.lugu.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.db.DownloadSeriesPlace
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.DownloadWait
import io.github.lightheaded.lugu.core.download.formatBytes
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListControls
import io.github.lightheaded.lugu.core.model.ListFacts
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaProgress
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.LibraryPrefs
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.QueueRepository
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** An item and an episode together name a download; the item alone does not. */
internal val DownloadStatus.rowKey: String get() = "$libraryItemId#${episodeId.orEmpty()}"

/**
 * A queue row that waits its turn, and so can move. A row that Media3 holds already runs,
 * and a move does not stop it. Matches the rows that `DownloadRepository.moveInQueue` counts.
 */
internal val DownloadStatus.isMovable: Boolean get() = !isActive && !isComplete

/** The least progress a queued row reports to the filters, so that "Downloading" shows it. */
private const val QUEUED_FRACTION = 0.0001f

/**
 * What one row says about its own download, decided here rather than in the drawing.
 *
 * The three states are exclusive and the row draws exactly one of them, in one line of
 * space that the row keeps in every state. See `DownloadRowView` for the layout, and for
 * why the two mechanisms of the `StatusStrip` rule do not fit a list row.
 *
 * Kept apart from the drawing because both decisions are testable this way: which state a
 * row is in, and how much of a long failure a single line carries.
 */
internal sealed interface RowStatus {

    /** The download is complete. The row reports what it costs on the phone. */
    data class Size(val bytes: Long) : RowStatus

    /** The download runs, or it waits its turn. The row reports how far it got. */
    data class Progress(val fraction: Float) : RowStatus

    /**
     * The download failed.
     *
     * @param line what the row shows: one line, cut to fit beside the retry button.
     * @param full the whole message, with all white space collapsed to single spaces.
     * @param hasMore true if [line] holds less than [full]. The row is tappable only then,
     *   because a tap that repeats a line already on screen reads as a broken tap.
     */
    data class Failure(val line: String, val full: String, val hasMore: Boolean) : RowStatus
}

/**
 * The word for this state is "failed", because the rest of the app already uses it.
 *
 * `DownloadRefusalTest` in `:core:download` asserts that a refusal never says "failed", on
 * the grounds that this screen owns the word for a download that broke part way through.
 */
private const val FAILED_WITH_NO_REASON = "Failed. Tap the arrow to try again."

/**
 * About as many characters of `labelSmall` as a phone row holds beside the retry button.
 *
 * The cut is made here, in text, and not left to `TextOverflow.Ellipsis` alone. A screen
 * reader reads the whole string of a text, and not the part the eye can see, so a line that
 * only looks short still reads out four sentences. The ellipsis stays as the safety net for
 * a large font scale.
 */
private const val FAILURE_LINE_CHARS = 48

/** A full stop, a question mark or an exclamation mark that ends a sentence. */
private val SENTENCE_END = Regex("""[.!?](\s|$)""")

private val WHITE_SPACE = Regex("""\s+""")

/**
 * The one line that a queue row says about its download.
 *
 * A failure is not here: a failed row draws [failureOf], in the error colour, as on the
 * downloaded list. Every other state names itself in words, because a bar at 0% looks the
 * same for "waits its turn", "waits for the network" and "paused".
 */
internal fun queueStatusLine(download: DownloadStatus, wait: DownloadWait = DownloadWait()): String {
    val percent = (download.percent.coerceIn(0f, 1f) * 100).toInt()
    val ofSize = if (download.bytesTotal > 0) " of ${formatBytes(download.bytesTotal)}" else ""
    return when {
        // No word for the state: this is the one row whose bar moves, and with the word the
        // size was cut off on a narrow phone.
        download.state == DownloadState.DOWNLOADING ->
            if (ofSize.isEmpty()) "Downloading · $percent%" else "$percent%$ofSize"
        // Media3 holds it and has not started. Its turn has come, so what it waits for is a
        // requirement, and the line names the one. With none, it is about to start.
        download.state == DownloadState.QUEUED -> wait.line ?: "Starting"
        // The next two share the row with a drag handle, so there is no room for the size as
        // well. The header of the queue counts what is left.
        download.isPaused -> if (percent > 0) "Paused · $percent%" else "Paused"
        download.waitsForNetwork -> "Waiting for a network"
        percent > 0 -> "Queued · $percent%"
        else -> if (ofSize.isEmpty()) "Queued" else "Queued · ${formatBytes(download.bytesTotal)}"
    }
}

/**
 * The series of one download, for [ItemSort.SERIES]: the book's first series and its number
 * in it, from the library on the phone. A podcast episode has no series, so it goes after
 * the books, as every row in no series does.
 */
internal fun seriesPlaceOf(
    download: DownloadStatus,
    places: Map<String, DownloadSeriesPlace>,
): DownloadSeriesPlace? = if (download.episodeId == null) places[download.libraryItemId] else null

/**
 * "Read by …" for one download, or null when nobody is known. An episode never has it: a
 * podcast's feed names no narrator.
 */
internal fun downloadNarrator(download: DownloadStatus, narrators: Map<String, String>): String? =
    if (download.episodeId == null) readBy(narrators[download.libraryItemId]) else null

/** Which of the three things a row draws, and with which words. */
internal fun rowStatusOf(download: DownloadStatus): RowStatus = when {
    // A complete download is complete even if the server reported an error on the way.
    download.isComplete -> RowStatus.Size(download.bytesDownloaded)
    download.isFailed -> failureOf(download.error)
    else -> RowStatus.Progress(download.percent.coerceIn(0f, 1f))
}

/**
 * How much of the server's words one row carries.
 *
 * The row takes the first sentence, because the first sentence names the failure and the
 * later ones qualify it. The storage-cap message is the example to hold in mind: "Stopped:
 * downloads have reached the 8 GB cap, with 7.6 GB used." is the part that identifies the
 * problem, and three more sentences name the fix. The fix must not be lost, so the whole
 * message goes to the screen's message channel, which a tap on the row opens.
 *
 * A message with no reason in it gets [FAILED_WITH_NO_REASON], which names the failure and
 * the retry together. Media3 gives an exception message, and an exception message can be
 * absent.
 */
internal fun failureOf(error: String?): RowStatus.Failure {
    val full = error?.replace(WHITE_SPACE, " ")?.trim().orEmpty()
    if (full.isEmpty()) {
        return RowStatus.Failure(FAILED_WITH_NO_REASON, FAILED_WITH_NO_REASON, hasMore = false)
    }
    val line = shortenFailure(full)
    return RowStatus.Failure(line = line, full = full, hasMore = line != full)
}

/**
 * The first sentence, and no more of it than one line holds.
 *
 * The ellipsis at the end is the only mark that says more text exists, so it is added
 * whenever anything was cut — a dropped second sentence counts as a cut. A cut lands on a
 * word boundary if the line has one after its half-way point. A long address has no space
 * in it, and a hard cut of one is better than three characters of it.
 */
internal fun shortenFailure(message: String): String {
    val end = SENTENCE_END.find(message)
    val sentence = if (end == null) message else message.take(end.range.first + 1)
    if (sentence == message && sentence.length <= FAILURE_LINE_CHARS) return sentence
    val head = sentence.take(FAILURE_LINE_CHARS)
    val lastSpace = head.lastIndexOf(' ')
    val cut = if (head.length < sentence.length && lastSpace > FAILURE_LINE_CHARS / 2) {
        head.take(lastSpace)
    } else {
        head
    }
    return cut.trimEnd { !it.isLetterOrDigit() } + "…"
}

data class DownloadsUiState(
    val downloads: List<DownloadStatus> = emptyList(),
    /**
     * Everything that is not downloaded yet, in the order it starts: what Media3 holds first,
     * then what waits, paused and failed rows in their places.
     */
    val queue: List<DownloadStatus> = emptyList(),
    /**
     * The queue after the search and the filter. Never sorted: the queue's order is the
     * order the downloads start in, and the listener sets it by hand.
     */
    val visibleQueue: List<DownloadStatus> = emptyList(),
    /** The downloaded items after the search, the filter and the sort — what the list draws. */
    val visible: List<DownloadStatus> = emptyList(),
    val bytesUsed: Long = 0,
    /**
     * Bytes held by audio that was streamed rather than downloaded.
     *
     * Shown apart from [bytesUsed] and never added to it. A download was asked for and is
     * never evicted; retained streamed audio is disposable and drops oldest-first at its
     * own bound. Adding them would put a figure beside the cap that the cap does not
     * govern.
     */
    val retainedStreamBytes: Long = 0,
    /**
     * The listening progress of each row, by [rowKey]: when it was last played, for the
     * recently-played sort, and whether it is finished, for the "Not finished" filter.
     */
    val progressByRow: Map<String, MediaProgress> = emptyMap(),
    val settings: DownloadSettings = DownloadSettings(),
    /** What the network and power rules hold the queue for now. */
    val wait: DownloadWait = DownloadWait(),
    /** True while an item in the queue may pass those rules one time. */
    val downloadsNow: Boolean = false,
    val query: String = "",
    val sort: ItemSort = ItemSort.ADDED,
    /** Each downloaded book's place in its series, by item id, for [ItemSort.SERIES]. */
    val seriesPlaces: Map<String, DownloadSeriesPlace> = emptyMap(),
    /** Who reads each downloaded or queued book, by item id. */
    val narrators: Map<String, String> = emptyMap(),
    val filter: ListFilter = ListFilter.ALL,
    val selectionActive: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    /** Why something this screen was asked to do did not happen. */
    val message: String? = null,
    /**
     * False until the mirror has answered, so the first frame does not say "Nothing
     * downloaded yet" over a list that is about to appear.
     */
    val loaded: Boolean = false,
) {
    val active: List<DownloadStatus> get() = downloads.filter { it.isActive }
    val complete: List<DownloadStatus> get() = downloads.filter { it.isComplete }
    val failed: List<DownloadStatus> get() = downloads.filter { it.isFailed }

    /** The picked rows of both sections, in the order on the screen. */
    val selected: List<DownloadStatus> get() = (visibleQueue + visible).filter { it.rowKey in selectedIds }

    val fractionOfCap: Float
        get() = if (settings.storageCapBytes > 0) {
            (bytesUsed.toDouble() / settings.storageCapBytes).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val downloadRepository: DownloadRepository,
    private val queueRepository: QueueRepository,
    private val libraryPrefs: LibraryPrefs,
    progressRepository: ProgressRepository,
    private val downloadPrefs: DownloadPrefs,
    playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    private val query = MutableStateFlow("")

    // Remembered between visits, under this screen's own two keys. Borrowing the grid's
    // would have tied two unrelated screens together — sorting downloads by size would
    // re-order the library — which is why they were held in memory at first, and holding
    // them in memory meant re-picking the ordering on every visit instead.
    //
    // The search box is deliberately *not* remembered. An ordering is a decision about how
    // a list is read; a search is a thing being looked for, and returning to a screen
    // showing three of forty downloads with a stale word in the box reads as lost data.
    //
    // Read as one pair rather than as two flows because `combine` tops out at five, and
    // they arrive together from one store anyway.
    private val listPrefs = libraryPrefs.settings.map { it.downloadSort to it.downloadFilter }

    private val message = MutableStateFlow<String?>(null)

    private val undos = RowUndos(
        viewModelScope,
        authRepository,
        downloadRepository,
        progressRepository,
        onMessage = { message.value = it },
    )

    /** The last delete, cancel or finished mark, while it can still be taken back. */
    internal val undo: StateFlow<RowUndo?> = undos.current

    private val selection = MutableStateFlow(Selection())

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The grid's width, so a cover the grid already loaded comes from the cache. */
    fun coverUrl(itemId: String): String? =
        account.value?.let { "${it.baseUrl}/api/items/$itemId/cover?width=400" }

    private val content: Flow<DownloadsUiState> = account
        .flatMapLatest { current ->
            if (current == null) {
                flowOf(DownloadsUiState())
            } else {
                combine(
                    combine(
                        downloadRepository.observeAll(current),
                        downloadRepository.observeQueue(current),
                        combine(
                            downloadRepository.observeSeriesPlaces(current),
                            downloadRepository.observeNarrators(current),
                            ::Pair,
                        ),
                        ::Triple,
                    ),
                    downloadRepository.observeBytesUsed(current),
                    downloadPrefs.settings,
                    progressRepository.observeAll(current),
                    combine(downloadRepository.wait, downloadRepository.observeDownloadsNow(current), ::Pair),
                ) { (downloads, queue, fromMirror), bytes, settings, progress, (wait, downloadsNow) ->
                    val (series, narrators) = fromMirror
                    DownloadsUiState(
                        downloads = downloads,
                        queue = queue,
                        seriesPlaces = series,
                        narrators = narrators,
                        bytesUsed = bytes,
                        settings = settings,
                        wait = wait,
                        downloadsNow = downloadsNow,
                        // Keyed like a row: a book's own progress, or one episode's.
                        progressByRow = progress.associateBy {
                            "${it.libraryItemId}#${it.episodeId.orEmpty()}"
                        },
                        loaded = true,
                    )
                }.map { it.copy(retainedStreamBytes = downloadRepository.retainedStreamBytes()) }
            }
        }

    val state: StateFlow<DownloadsUiState> =
        combine(content, query, listPrefs, message, selection) { base, search, prefs, note, picked ->
            val (order, chosenFilter) = prefs
            val facts = base.downloads.factsByKey(base.progressByRow, base.seriesPlaces)
            // The search and the filter act on both sections; the sort on the downloaded
            // list only. A queue row that observeAll has not caught up with yet is shown.
            fun shown(status: DownloadStatus): Boolean {
                val row = facts[status.rowKey] ?: return true
                return ListControls.matches(row, chosenFilter) && ListControls.matches(row, search)
            }
            val downloaded = base.downloads.filter { it.isComplete && shown(it) }
            val visible = ListControls.sortItems(downloaded, order) { facts.getValue(it.rowKey) }
            val visibleQueue = base.queue.filter(::shown)
            // Both sections: a picked row that completes moves down and stays picked.
            val onScreen = picked.retaining((visibleQueue + visible).map { it.rowKey })
            base.copy(
                visibleQueue = visibleQueue,
                visible = visible,
                query = search,
                sort = order,
                filter = chosenFilter,
                selectionActive = onScreen.active,
                selectedIds = onScreen.ids,
                message = note,
            )
        }
            // Off the main thread: progress writes reshape the lists every few seconds.
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(value: ItemSort) {
        viewModelScope.launch { libraryPrefs.setDownloadSort(value) }
    }


    fun setFilter(value: ListFilter) {
        viewModelScope.launch { libraryPrefs.setDownloadFilter(value) }
    }

    /** The same setting as in Settings. A lower cap deletes nothing. */
    fun setStorageCap(bytes: Long) {
        viewModelScope.launch { downloadPrefs.setStorageCapBytes(bytes) }
    }

    /** Lets the queue pass the Wi-Fi and the charging rule one time. The settings stay. */
    fun downloadNow() {
        viewModelScope.launch { authRepository.account()?.let { downloadRepository.downloadNow(it) } }
    }

    fun followRulesAgain() {
        viewModelScope.launch { authRepository.account()?.let { downloadRepository.followRulesAgain(it) } }
    }

    fun toggleSelection(key: String) {
        selection.value = selection.value.toggle(key)
    }

    fun selectAllVisible() {
        selection.value = selection.value.selectAll(state.value.let { it.visibleQueue + it.visible }.map { it.rowKey })
    }

    fun clearSelection() {
        selection.value = selection.value.cleared()
    }

    /**
     * Clearing space is the reason anyone opens this screen. The delete happens at once and
     * offers Undo, the same as the item page.
     *
     * A finished download is only marked for deletion, so Undo can put it back exactly; its
     * files go when the notice closes. A download in the queue is cancelled the same way:
     * Media3 stops it, its partial bytes stay until the notice closes, and Undo puts it back
     * in its old place in the queue, where it continues from those bytes.
     */
    fun remove(status: DownloadStatus) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            undos.removeDownload(current, status.libraryItemId, status.episodeId, status)
        }
    }

    /** Clearing space is rarely one book. One Undo covers the whole selection. */
    fun removeSelected() = onSelected { current, chosen ->
        undos.removeDownloads(current, chosen.map { it.toRemove() })
    }

    /** One direction for the whole selection, as in every list, and one Undo for it. */
    fun setSelectedFinished(isFinished: Boolean) = onSelected { current, chosen ->
        undos.setFinished(
            current,
            chosen.map { RowToMark(it.libraryItemId, it.episodeId, it.durationSec) },
            isFinished,
        )
    }

    fun addSelectedToQueue() = onSelected { current, chosen ->
        chosen.forEach { queueRepository.addLast(current, it.libraryItemId, it.episodeId) }
        message.value = "Added ${countOfRows(chosen.map { it.episodeId })} to the queue"
    }

    /** Added back to front, because each one goes to the head of the queue. */
    fun playSelectedNext() = onSelected { current, chosen ->
        chosen.reversed().forEach { queueRepository.addNext(current, it.libraryItemId, it.episodeId) }
        message.value = "Playing ${countOfRows(chosen.map { it.episodeId })} next"
    }

    /** Leaves the selection, and runs [act] on the picked rows that are on screen. */
    private fun onSelected(act: suspend (ActiveAccount, List<DownloadStatus>) -> Unit) {
        val chosen = state.value.selected
        if (chosen.isEmpty()) return
        // First, so that a second tap finds nothing picked: a batch that ran twice would
        // lose the Undo of the first run.
        clearSelection()
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            act(current, chosen)
        }
    }

    internal fun undo(shown: RowUndo) = undos.undo(shown)

    /** The listener closed the notice before its time was up. */
    internal fun dismissUndo(shown: RowUndo) = undos.dismiss(shown)

    /** The screen closed inside the undo window: the change stands, and the files go now. */
    override fun onCleared() = undos.settleOnClose()

    init {
        viewModelScope.launch { undos.endOffersAfter(noticeMillisOf(playbackPrefs)) }
    }

    /** Pauses one item of the queue. The next item starts, and the bytes stay. */
    fun pause(status: DownloadStatus) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.pause(current, status.libraryItemId, status.episodeId)
        }
    }

    /** Puts a paused item back in its place in the queue. */
    fun resume(status: DownloadStatus) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.resume(current, status.libraryItemId, status.episodeId)
        }
    }

    /** Cancels one item of the queue, with Undo, the same way a delete offers it. */
    fun cancel(status: DownloadStatus) = remove(status)

    /**
     * Moves the queue row [fromKey] to the place of the row [toKey].
     *
     * By key and not by index, because the search or the filter can hide rows of the queue,
     * and an index on the screen is then not an index in the queue.
     */
    fun moveInQueue(fromKey: String, toKey: String) {
        val movable = state.value.queue.filter { it.isMovable }
        val from = movable.indexOfFirst { it.rowKey == fromKey }
        val to = movable.indexOfFirst { it.rowKey == toKey }
        if (from < 0 || to < 0 || from == to) return
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.moveInQueue(current, from, to)
        }
    }

    /**
     * Starts a failed download again, and says so when it will not start.
     *
     * The refusal was thrown away here, which made the commonest failure on this screen
     * invisible: a download stopped by the storage cap keeps the ordinary retry button, and
     * pressing it hits the same cap and is refused before anything is enqueued. Nothing
     * changed on screen, so the button read as broken rather than as the cap holding. The
     * refusal states its own arithmetic — "Needs 56 MB, and 7.6 GB of the 8 GB cap is
     * already used" — which is the sentence that says what to change first.
     */
    fun retry(status: DownloadStatus) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.download(current, status.libraryItemId, status.episodeId)
                .onSuccess { outcome -> queuedNote(outcome)?.let { message.value = it } }
                .onFailure { failure ->
                    message.value = actionFailureText(failure, "That download could not be started again")
                }
        }
    }

    /**
     * Puts the whole of a failure where a whole message fits.
     *
     * A row holds one line, so the rest of the words need a home. They go to the channel
     * this screen already uses for the outcome of a tap, which is the same channel a
     * refused retry uses. That keeps one place on this screen for long words, and it keeps
     * the row the same height in every state.
     */
    fun explain(status: DownloadStatus) {
        val failure = rowStatusOf(status) as? RowStatus.Failure ?: return
        message.value = failure.full
    }

    fun dismissMessage() {
        message.value = null
    }

    /**
     * Downloads described in the shared vocabulary.
     *
     * Recency goes in as a rank rather than a timestamp, because a [DownloadStatus] does
     * not carry one — the repository already returns rows newest first, so position in
     * that list is the only ordering information there is. Size is a real field, so it
     * needs no such trick.
     */
    private fun List<DownloadStatus>.factsByKey(
        listened: Map<String, MediaProgress>,
        series: Map<String, DownloadSeriesPlace>,
    ): Map<String, ListFacts> =
        withIndex().associate { (index, status) ->
            val place = seriesPlaceOf(status, series)
            status.rowKey to ListFacts(
                title = status.title,
                secondary = status.author,
                addedAtMs = (size - index).toLong(),
                sizeBytes = maxOf(status.bytesTotal, status.bytesDownloaded),
                // A finished download is not "in progress", whatever its percentage says.
                // An item in the queue counts as downloading for the "Downloading" filter, also
                // before its first byte: it is on its way.
                progressFraction = when {
                    status.isComplete -> 0f
                    status.isQueued -> status.percent.coerceIn(QUEUED_FRACTION, 1f)
                    else -> status.percent.coerceIn(0f, 1f)
                },
                isDownloaded = status.isComplete,
                lastPlayedAtMs = listened[status.rowKey]?.lastUpdateMs ?: 0L,
                // The listening flag, not the download's: "Not finished" here means
                // downloaded and not yet heard to the end.
                isFinished = listened[status.rowKey]?.isFinished == true,
                series = place?.seriesTitle,
                seriesSequence = place?.seriesSequence,
            )
        }
}

/** What the bar has to know about a selection of downloads. */
internal fun downloadSelectionFacts(
    chosen: List<DownloadStatus>,
    progressByRow: Map<String, MediaProgress>,
) = SelectionFacts(
    canAct = chosen.isNotEmpty(),
    finishing = chosen.isEmpty() || chosen.any { progressByRow[it.rowKey]?.isFinished != true },
    canRemoveDownloads = chosen.isNotEmpty(),
)
