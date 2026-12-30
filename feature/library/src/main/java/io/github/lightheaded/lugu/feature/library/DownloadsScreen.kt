package io.github.lightheaded.lugu.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.DownloadWait
import io.github.lightheaded.lugu.core.download.formatBytes
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.ui.reservedSpace
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Long enough to read a refusal that quotes two byte figures, and no longer.
 *
 * Deliberately longer than the grid's batch note: that one confirms something that
 * happened, this one explains why nothing did. It is now the floor rather than the whole
 * rule, because this channel also carries a whole download failure, and the storage-cap
 * message is four sentences long.
 */
private const val SHORTEST_READ_MS = 8_000L

/** Nobody reads for half a minute, and the note has a dismiss button of its own. */
private const val LONGEST_READ_MS = 24_000L

/** Slower than a reader of the language, because a reader of a second language reads it. */
private const val PER_WORD_MS = 500L

/**
 * A row opens the thing it lists. Rows are one per episode, so an episode row opens the
 * episode page; a book row opens the book. The show page made the listener find the
 * episode again in the show's list.
 */
internal fun openDownload(
    download: DownloadStatus,
    onOpenItem: (String) -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
) {
    val episodeId = download.episodeId
    if (episodeId.isNullOrEmpty()) {
        onOpenItem(download.libraryItemId)
    } else {
        onOpenEpisode(download.libraryItemId, episodeId)
    }
}

/**
 * How long one message stays on screen.
 *
 * A fixed time fits one length of message. This channel now carries two: a refusal of two
 * lines, and the whole reason a download failed, which the server writes and which can run
 * to four sentences. A note cut off in the middle is the fault this replaces.
 */
internal fun readingTimeMs(message: String): Long {
    val words = message.split(' ', '\n', '\t').count { it.isNotBlank() }
    return (words * PER_WORD_MS).coerceIn(SHORTEST_READ_MS, LONGEST_READ_MS)
}

/**
 * What is on the phone, and how much room it is taking.
 *
 * The storage readout is at the top rather than buried in settings because the cap is
 * the thing that will eventually refuse a download, and someone who hits it should be
 * able to see why and fix it in the same place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Every download setting, drawn in a sheet from the top bar. The app hands it in, because
     * the settings live in `:feature:settings` and one feature does not depend on another.
     */
    settings: @Composable () -> Unit = {},
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Text(
                    "Download settings",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                )
                settings()
            }
        }
    }

    BackHandler(enabled = state.selectionActive) { viewModel.clearSelection() }

    val snackbarHostState = remember { SnackbarHostState() }

    // A snackbar rather than a line in the list. The refusal explains a tap that has just
    // happened, and a tap can happen on the fortieth row — where a note pinned above the
    // rows is off-screen, which is indistinguishable from the button doing nothing, which
    // is the complaint being fixed. `Indefinite` plus an explicit timeout because Material
    // offers four and ten seconds and this one quotes two byte figures.
    //
    // It carries a second thing now: the whole reason a download failed, which a tap on a
    // failed row asks for. One channel for the long words of this screen, and it takes no
    // layout space, so no row moves when it appears.
    LaunchedEffect(state.message) {
        state.message?.let { note ->
            withTimeoutOrNull(readingTimeMs(note)) {
                snackbarHostState.showSnackbar(
                    message = note,
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            viewModel.dismissMessage()
        }
    }

    // A delete has already happened; this is the way back, for as long as the notice
    // setting says. Letting it time out keeps the delete, and only then do the files go.
    // The same shape as the queue and the item page.
    val undo by viewModel.undo.collectAsStateWithLifecycle()
    UndoNotice(undo, snackbarHostState, onUndo = viewModel::undo, onDismiss = viewModel::dismissUndo)

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.selectionActive) {
                SelectionTopBar(
                    selectedCount = state.selectedIds.size,
                    onClear = viewModel::clearSelection,
                    onSelectAll = viewModel::selectAllVisible,
                    // No "Download": every row is a download already.
                    actions = selectionActions(
                        facts = downloadSelectionFacts(state.selected, state.progressByRow),
                        onSetFinished = viewModel::setSelectedFinished,
                        onAddToQueue = viewModel::addSelectedToQueue,
                        onPlayNext = viewModel::playSelectedNext,
                        onRemoveDownloads = viewModel::removeSelected,
                    ),
                )
            } else {
                TopAppBar(
                    title = { Text("Downloads") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Download settings")
                        }
                    },
                )
            }
        },
    ) { padding ->
        if (state.downloads.isEmpty()) {
            // Before the mirror answers, empty means unknown, not "nothing downloaded".
            if (state.loaded) {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    StorageHeader(state, onSetCap = viewModel::setStorageCap)
                    Box(
                        Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Nothing downloaded yet.\n\nDownload a book from its page and it will play " +
                                "with no connection at all.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            return@Scaffold
        }

        val listState = rememberLazyListState()
        val drag = remember(listState) { QueueDrag(listState) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                StorageHeader(state, onSetCap = viewModel::setStorageCap)
                HorizontalDivider()
                ListControlsBar(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    // One short word, so the box never cuts it. The spoken name says more.
                    searchPlaceholder = "Search",
                    searchDescription = "Search downloads",
                    sortOptions = DOWNLOAD_SORTS,
                    selectedSortId = state.sort.id,
                    onSortSelected = { viewModel.setSort(ItemSort.fromId(it)) },
                    filters = DOWNLOAD_FILTERS,
                    selectedFilter = state.filter,
                    onFilterSelected = viewModel::setFilter,
                    labelFor = ::downloadFilterLabel,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }

            queueSection(
                state = state,
                drag = drag,
                coverUrlFor = viewModel::coverUrl,
                onOpen = { openDownload(it, onOpenItem, onOpenEpisode) },
                onPause = viewModel::pause,
                onResume = viewModel::resume,
                onRetry = viewModel::retry,
                onCancel = viewModel::cancel,
                onExplain = viewModel::explain,
                onMove = viewModel::moveInQueue,
                onToggle = { viewModel.toggleSelection(it.rowKey) },
                onDownloadNow = viewModel::downloadNow,
                onFollowRules = viewModel::followRulesAgain,
            )

            if (state.visibleQueue.isNotEmpty() || state.queue.isNotEmpty()) {
                item(key = "downloaded-header") {
                    SectionHeader("Downloaded", state.complete.size, Modifier.animateItem())
                }
            }

            if (state.visible.isEmpty() && state.visibleQueue.isEmpty()) {
                item {
                    // Names what hides the rows, and gives one way out of both, like the
                    // Library grid's empty state does.
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(
                            downloadsNoMatchLine(state.query, state.filter),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                viewModel.setQuery("")
                                viewModel.setFilter(ListFilter.ALL)
                            },
                        ) { Text("Show all") }
                    }
                }
            }

            items(state.visible, key = { it.rowKey }) { download ->
                DownloadRowView(
                    download = download,
                    selectionActive = state.selectionActive,
                    isSelected = download.rowKey in state.selectedIds,
                    onOpen = { openDownload(download, onOpenItem, onOpenEpisode) },
                    onToggle = { viewModel.toggleSelection(download.rowKey) },
                    onRemove = { viewModel.remove(download) },
                    onRetry = { viewModel.retry(download) },
                    onExplain = { viewModel.explain(download) },
                    narrator = downloadNarrator(download, state.narrators),
                    coverUrl = viewModel.coverUrl(download.libraryItemId),
                    // A deleted row slides out, and an undone one slides back, so the eye
                    // sees which row it was.
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

/**
 * A downloaded thing, and the space it is costing.
 *
 * Long-press opens selection, matching the episode list: the two lists are deleted from
 * in the same way and should not be learned twice.
 *
 * ## Why the row keeps one line of space it does not always fill
 *
 * The `StatusStrip` rule holds here — a message may appear, and nothing else may move —
 * but neither of its two mechanisms fits a list row.
 *
 * An overlay under the top bar cannot say which of forty rows failed, and the row that
 * failed can be off screen while the overlay is not. Reserved space beside an input is the
 * other mechanism, and a row is not an input: it has no field to sit under, and forty rows
 * would reserve forty empty lines.
 *
 * The third form keeps the principle of both. The row already draws one line about the
 * download in every state, so that line becomes a slot of exactly one line, held in every
 * state. A complete download reports its bytes there. A download in flight draws its bar
 * there. A failure writes one line of words there. Nothing is added and nothing is
 * removed, so no row below moves, and the row a finger reaches for stays where the eye
 * found it.
 *
 * The line is one line of `labelSmall` and not a count of dp, so it grows with the font
 * scale and stays equal across the three states at every scale.
 *
 * The words are cut to fit by `shortenFailure`, and the whole message goes to the screen's
 * message channel, which a tap on the row opens. `failureOf` holds the reasons for both.
 */
/**
 * One row of the downloads list.
 *
 * `internal` rather than private so that [DownloadRowHeightTest] can measure it. The row
 * promises that a failure changes no height, and only a measurement of the real row proves
 * that promise.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadRowView(
    download: DownloadStatus,
    selectionActive: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    onExplain: () -> Unit,
    modifier: Modifier = Modifier,
    /** On its own line under the author. See [downloadNarrator]. */
    narrator: String? = null,
    coverUrl: String? = null,
) {
    val status = rowStatusOf(download)
    val failure = status as? RowStatus.Failure
    // A tap on a failed row asks for the words the line could not hold, and only if the
    // line dropped any. If it dropped none, the tap keeps its usual job and opens the item.
    // The cost is the item page, which this one row no longer opens. It is paid because the
    // next step after a failure is the retry button beside the words, and because every
    // other list in the app still opens the item.
    val explains = !selectionActive && failure?.hasMore == true
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
            )
            .combinedClickable(
                onClick = {
                    when {
                        selectionActive -> onToggle()
                        explains -> onExplain()
                        else -> onOpen()
                    }
                },
                onClickLabel = if (explains) "Read why the download failed" else null,
                onLongClick = onToggle,
            )
            // A failure must name the item, because "Failed" alone names nothing in a list
            // of forty. The row is one node to a screen reader — the title, the author and
            // the line about the download read as one — so the row is the live region and
            // the line inside it is not. It is polite, so a reader in the middle of a
            // title finishes the title first.
            .then(
                if (failure != null) {
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RowCover(coverUrl, download.libraryItemId, rowCoverKind(download.episodeId))
        Column(Modifier.weight(1f)) {
            Text(
                download.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LengthLine(download.author, lengthLabel(download.durationSec))
            narrator?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // One line about the download, and one line of space for it in every state.
            // The reasons are in this function's doc comment.
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                // The space itself: one line of the style that fills it, drawn as nothing
                // and hidden from a screen reader, so that kept space is never read out as
                // an empty line.
                Text(
                    " ",
                    style = MaterialTheme.typography.labelSmall,
                    minLines = 1,
                    maxLines = 1,
                    modifier = Modifier.reservedSpace(visible = false),
                )
                when (status) {
                    is RowStatus.Size -> Text(
                        formatBytes(status.bytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )

                    is RowStatus.Failure -> Text(
                        status.line,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        // The words were already cut to a character count. This is the net
                        // for a font scale that no character count can predict.
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    is RowStatus.Progress -> LinearProgressIndicator(
                        progress = { status.fraction },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                    )
                }
            }
        }
        RowTrailingSlot(selectionActive, isSelected, DpSize(40.dp, 40.dp)) {
            DownloadButton(
                download = download,
                onDownload = onRetry,
                onRemove = onRemove,
                compact = true,
            )
        }
    }
}

/** The key of a queue row in the list, apart from the keys of the downloaded rows. */
private fun queueKey(rowKey: String) = "queue:$rowKey"

private fun queueKey(download: DownloadStatus) = queueKey(download.rowKey)

/**
 * The drag of one queue row by its handle.
 *
 * The order is changed here while the finger is down, and written once at the release, as
 * in the play queue: a drag across five rows is one write, and the list cannot fight the
 * drag by sending a new order under it. While no row is held, the screen draws the order
 * from the database, so this holds no copy that can go stale.
 */
@Stable
internal class QueueDrag(private val listState: LazyListState) {
    /** The working order during a drag. Empty while no row is held. */
    var order by mutableStateOf<List<DownloadStatus>>(emptyList())
        private set
    var draggingKey by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    /** The order when the drag started, to name the row whose place the held row takes. */
    private var before: List<DownloadStatus> = emptyList()

    fun start(download: DownloadStatus, current: List<DownloadStatus>) {
        before = current
        order = current
        draggingKey = download.rowKey
        offset = 0f
    }

    /** Returns true when the held row passed another one, for the haptic tick. */
    fun dragBy(amount: Float): Boolean {
        val key = draggingKey ?: return false
        offset += amount
        val items = listState.layoutInfo.visibleItemsInfo
        val dragged = items.firstOrNull { it.key == queueKey(key) } ?: return false
        val centre = dragged.offset + dragged.size / 2 + offset
        val movableKeys = order.map { queueKey(it.rowKey) }.toSet()
        val target = items.firstOrNull { candidate ->
            candidate.key != dragged.key && candidate.key in movableKeys &&
                centre.toInt() in candidate.offset..(candidate.offset + candidate.size)
        } ?: return false
        val from = order.indexOfFirst { it.rowKey == key }
        val to = order.indexOfFirst { queueKey(it.rowKey) == target.key }
        if (from < 0 || to < 0) return false
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        // Keep the row under the finger after the list moves the others around it.
        offset -= (target.offset - dragged.offset)
        return true
    }

    /**
     * Ends the drag. Returns the move to write, as the held row and the row whose place it
     * took, or null if the row is back where it started.
     */
    fun end(): Pair<String, String>? {
        val key = draggingKey
        val startIndex = before.indexOfFirst { it.rowKey == key }
        val endIndex = order.indexOfFirst { it.rowKey == key }
        val move = if (key != null && startIndex >= 0 && endIndex >= 0 && endIndex != startIndex) {
            before.getOrNull(endIndex)?.let { key to it.rowKey }
        } else {
            null
        }
        cancel()
        return move
    }

    fun cancel() {
        draggingKey = null
        order = emptyList()
        before = emptyList()
        offset = 0f
    }
}

/**
 * The queue: what downloads now, then what waits, in the order it starts.
 *
 * Above the downloaded list, because it is what changes while the screen is open. The rows
 * that Media3 holds come first and do not move. The rows after them have a handle to drag,
 * and "Move up" and "Move down" for a screen reader, which cannot drag.
 *
 * The search and the filter act on this section too, so that one set of controls governs
 * the whole screen. There is no sort here, on purpose: the order of the queue is the order
 * the downloads start in, and the listener sets it by hand.
 */
private fun LazyListScope.queueSection(
    state: DownloadsUiState,
    drag: QueueDrag,
    coverUrlFor: (itemId: String) -> String?,
    onOpen: (DownloadStatus) -> Unit,
    onPause: (DownloadStatus) -> Unit,
    onResume: (DownloadStatus) -> Unit,
    onRetry: (DownloadStatus) -> Unit,
    onCancel: (DownloadStatus) -> Unit,
    onExplain: (DownloadStatus) -> Unit,
    onMove: (fromKey: String, toKey: String) -> Unit,
    onToggle: (DownloadStatus) -> Unit,
    onDownloadNow: () -> Unit,
    onFollowRules: () -> Unit,
) {
    if (state.visibleQueue.isEmpty()) return
    // The whole queue, not the part that the search leaves: the rules act on all of it.
    val size = queueSizeOf(state.queue)
    item(key = "queue-header") {
        SectionHeader("Queue", state.queue.size, Modifier.animateItem(), detail = size.label?.let { "$it left" })
    }
    item(key = "queue-rules") {
        QueueRulesRow(
            rules = queueRulesOf(state.queue, state.wait, state.settings, state.downloadsNow),
            size = size,
            settings = state.settings,
            onDownloadNow = onDownloadNow,
            onUndo = onFollowRules,
            modifier = Modifier.animateItem(),
        )
    }
    val running = state.visibleQueue.filter { !it.isMovable }
    items(running, key = ::queueKey) { download ->
        DownloadQueueRowView(
            download = download,
            onOpen = { onOpen(download) },
            onPause = { onPause(download) },
            onResume = { onResume(download) },
            onRetry = { onRetry(download) },
            onCancel = { onCancel(download) },
            onExplain = { onExplain(download) },
            narrator = downloadNarrator(download, state.narrators),
            coverUrl = coverUrlFor(download.libraryItemId),
            selectionActive = state.selectionActive,
            isSelected = download.rowKey in state.selectedIds,
            onToggle = { onToggle(download) },
            wait = state.wait,
            modifier = Modifier.animateItem(),
        )
    }
    val live = state.visibleQueue.filter { it.isMovable }
    // During a drag the working order, but only with rows that are still movable: a row
    // that started meanwhile is drawn above, and one key must not be in the list twice.
    val waiting = if (drag.draggingKey == null) {
        live
    } else {
        val liveKeys = live.map { it.rowKey }.toSet()
        drag.order.filter { it.rowKey in liveKeys }
    }
    itemsIndexed(waiting, key = { _, it -> queueKey(it) }) { index, download ->
        val isDragging = drag.draggingKey == download.rowKey
        val moves = listOfNotNull(
            CustomAccessibilityAction("Move up") {
                onMove(download.rowKey, waiting[index - 1].rowKey)
                true
            }.takeIf { index > 0 },
            CustomAccessibilityAction("Move down") {
                onMove(download.rowKey, waiting[index + 1].rowKey)
                true
            }.takeIf { index < waiting.lastIndex },
        )
        DownloadQueueRowView(
            download = download,
            onOpen = { onOpen(download) },
            onPause = { onPause(download) },
            onResume = { onResume(download) },
            onRetry = { onRetry(download) },
            onCancel = { onCancel(download) },
            onExplain = { onExplain(download) },
            narrator = downloadNarrator(download, state.narrators),
            coverUrl = coverUrlFor(download.libraryItemId),
            selectionActive = state.selectionActive,
            isSelected = download.rowKey in state.selectedIds,
            onToggle = { onToggle(download) },
            wait = state.wait,
            handle = { QueueDragHandle(download, live, drag, onMove) },
            moves = moves,
            isDragging = isDragging,
            modifier = Modifier
                // The held row follows the finger by its own offset. A placement animation
                // on it would pull it away from the finger at each swap.
                .then(if (isDragging) Modifier else Modifier.animateItem())
                .zIndex(if (isDragging) 1f else 0f)
                .graphicsLayer { translationY = if (isDragging) drag.offset else 0f },
        )
    }
}

@Composable
private fun QueueDragHandle(
    download: DownloadStatus,
    movable: List<DownloadStatus>,
    drag: QueueDrag,
    onMove: (fromKey: String, toKey: String) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // Read at the start of a drag, and not when the gesture was set up, so that a drag
    // starts from the queue as it is then.
    val currentMovable by rememberUpdatedState(movable)
    val currentOnMove by rememberUpdatedState(onMove)
    Icon(
        Icons.Default.DragHandle,
        // The moves themselves are custom actions on the row, which a screen reader offers.
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .size(40.dp)
            .padding(8.dp)
            .pointerInput(download.rowKey) {
                detectDragGestures(
                    onDragStart = {
                        drag.start(download, currentMovable)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        if (drag.dragBy(amount.y)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    },
                    onDragEnd = { drag.end()?.let { (from, to) -> currentOnMove(from, to) } },
                    onDragCancel = { drag.cancel() },
                )
            },
    )
}

/** A section title with its count, and a detail if it has one: "Queue 3 · 1.2 GB left". */
@Composable
internal fun SectionHeader(title: String, count: Int, modifier: Modifier = Modifier, detail: String? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            if (detail == null) "$count" else "$count · $detail",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One row of the download queue.
 *
 * The same shape as a downloaded row, with the same one line about the download, so that
 * an item that completes moves to the list below with no jump in height. The line says
 * the state in words ([queueStatusLine]), and a bar under it shows the bytes. A failure
 * writes its first sentence in the error colour, and a tap reads the rest, as below.
 *
 * The controls act on this row only: pause or resume (retry for a failed row), and cancel,
 * which offers Undo. A row that waits its turn also has a handle to drag. The drag starts on
 * the handle only, so a long press on the row picks it, as in every list.
 *
 * `internal` so that the screenshot test can draw each state.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadQueueRowView(
    download: DownloadStatus,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onExplain: () -> Unit,
    modifier: Modifier = Modifier,
    handle: (@Composable () -> Unit)? = null,
    moves: List<CustomAccessibilityAction> = emptyList(),
    isDragging: Boolean = false,
    /** On its own line, as on a downloaded row. */
    narrator: String? = null,
    coverUrl: String? = null,
    selectionActive: Boolean = false,
    isSelected: Boolean = false,
    onToggle: () -> Unit = {},
    /** What holds a row that Media3 has and has not started. */
    wait: DownloadWait = DownloadWait(),
) {
    val failure = if (download.isFailed) failureOf(download.error) else null
    val explains = !selectionActive && failure?.hasMore == true
    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = if (isDragging) 6.dp else 0.dp,
        color = when {
            isDragging -> MaterialTheme.colorScheme.surfaceVariant
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surface
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (explains) "Read why the download failed" else null,
                    onLongClick = onToggle,
                    onClick = when {
                        selectionActive -> onToggle
                        explains -> onExplain
                        else -> onOpen
                    },
                )
                .semantics { customActions = if (selectionActive) emptyList() else moves }
                .then(if (failure != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                .padding(start = 24.dp, end = if (handle != null) 4.dp else 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RowCover(coverUrl, download.libraryItemId, rowCoverKind(download.episodeId))
            Column(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp)) {
                Text(
                    download.title.ifBlank { "Not in this library any more" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                LengthLine(download.author, lengthLabel(download.durationSec))
                narrator?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    failure?.line ?: queueStatusLine(download, wait),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Space for the bar in every state, so no row changes height when it starts.
                Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp)) {
                    if (failure == null && (download.isActive || download.percent > 0f)) {
                        LinearProgressIndicator(
                            progress = { download.percent.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            RowTrailingSlot(
                selectionActive = selectionActive,
                isSelected = isSelected,
                // Two buttons, and the handle on a row that can move, 4 dp apart.
                size = DpSize(if (handle != null) 128.dp else 84.dp, 40.dp),
            ) {
                when {
                    download.isFailed -> IconButton(onClick = onRetry, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Retry download", tint = MaterialTheme.colorScheme.error)
                    }
                    download.isPaused -> IconButton(onClick = onResume, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Resume download")
                    }
                    else -> IconButton(onClick = onPause, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Pause, contentDescription = "Pause download")
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onCancel, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel download")
                }
                if (handle != null) {
                    Spacer(Modifier.width(4.dp))
                    handle()
                }
            }
        }
    }
}

/** On this screen the question is about bytes, not about listening. */
internal fun downloadFilterLabel(filter: ListFilter): String =
    if (filter == ListFilter.IN_PROGRESS) "Downloading" else filter.label

/**
 * Why no download is on the list: the search, the filter, or both.
 *
 * A bare "nothing matches" does not say which control to undo.
 */
internal fun downloadsNoMatchLine(query: String, filter: ListFilter): String {
    val words = query.trim()
    val filtered = filter != ListFilter.ALL
    return when {
        words.isNotEmpty() && filtered ->
            "No downloads match “$words” in “${downloadFilterLabel(filter)}”."
        words.isNotEmpty() -> "No downloads match “$words”."
        filtered -> "No downloads in “${downloadFilterLabel(filter)}”."
        else -> "Nothing here matches that."
    }
}

/**
 * Five orderings, because the questions asked of a downloads list are which one is this,
 * what is taking the space, what did I fetch last, what was I listening to, and which book
 * of the series comes next. They order the downloaded section only: the queue keeps the
 * order in which its downloads start.
 */
internal val DOWNLOAD_SORTS = listOf(
    SortOption(ItemSort.TITLE.id, "Title"),
    SortOption(ItemSort.SERIES.id, ItemSort.SERIES.label),
    SortOption(ItemSort.SIZE.id, ItemSort.SIZE.label),
    SortOption(ItemSort.ADDED.id, "Recently added"),
    SortOption(ItemSort.RECENTLY_PLAYED.id, ItemSort.RECENTLY_PLAYED.label),
)

/**
 * The two states a download can be in, plus "Not finished".
 *
 * "In progress" here means downloading, because a row's progress fraction is the
 * download's own. The other listening filters stay out for that reason. "Not finished"
 * reads only the listening flag, so it means the same as everywhere else: downloaded and
 * not yet heard to the end.
 */
private val DOWNLOAD_FILTERS = listOf(
    ListFilter.ALL,
    ListFilter.NOT_FINISHED,
    ListFilter.IN_PROGRESS,
    ListFilter.DOWNLOADED,
)
