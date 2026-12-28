package io.github.lightheaded.lugu.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.formatLengthCompact
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.QueueItem

/**
 * What plays after this.
 *
 * The queue is the one list in the app the listener composes themselves, so it is the
 * one list that must not reorder itself: rows sit exactly where they were dropped, and
 * nothing is added or removed except by an explicit action or by playing through.
 *
 * A tap on a row opens its page and never plays. Somebody who wants to look at an entry,
 * or to download it, must not lose what is playing now. Only the play button plays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    onPlay: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: QueueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val undo by viewModel.undo.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val downloadSettings by viewModel.downloadSettings.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(enabled = state.selectionActive) { viewModel.clearSelection() }

    LaunchedEffect(message) {
        val note = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(note)
        viewModel.dismissMessage()
    }

    // The removal has already happened; this is the way back, offered for as long as the
    // notice setting says and no longer. The view model keeps the time, because this effect
    // ends when a page opens over the screen. When the time is up the offer goes to null,
    // which ends this effect and takes the notice away.
    LaunchedEffect(undo) {
        val pending = undo ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = pending.text,
            actionLabel = "Undo",
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undo(pending) else viewModel.dismissUndo(pending)
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.selectionActive) {
                SelectionBar(
                    selectedCount = state.selectedIds.size,
                    onClear = viewModel::clearSelection,
                    onSelectAll = viewModel::selectAll,
                    actions = listOf(
                        SelectionAction(
                            "Download",
                            Icons.Default.Download,
                            viewModel::downloadSelected,
                            state.selectedIds.isNotEmpty(),
                        ),
                        SelectionAction(
                            "Remove from queue",
                            Icons.Default.Delete,
                            viewModel::removeSelected,
                            state.selectedIds.isNotEmpty(),
                        ),
                    ),
                )
            } else {
                TopAppBar(
                    title = { Text("Up next") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (state.items.isNotEmpty()) {
                            IconButton(onClick = viewModel::enterSelection) {
                                Icon(Icons.Default.Checklist, contentDescription = "Select entries")
                            }
                            TextButton(onClick = viewModel::clear) { Text("Clear") }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Above the list and not in it: it does not scroll away, and a drag cannot
            // count it as a row. There with an empty queue too, because that is a good
            // moment to find it.
            QueueDownloadSwitch(settings = downloadSettings, onChange = viewModel::setAutoDownloadQueue)
            HorizontalDivider()
            when {
                // Nothing until Room has answered: an empty list before then is not news.
                !state.loaded -> Unit

                state.items.isEmpty() -> Box(
                    Modifier.fillMaxWidth().weight(1f).padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Nothing queued.\n\nAdd a book or an episode from its menu, and it plays " +
                            "after the one that is playing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                else -> ReorderableQueue(
                    items = state.items,
                    downloads = state.downloads,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onOpen = { item ->
                        when (queueRowOffers(item).tap) {
                            QueueTap.EPISODE -> item.episodeId?.let { onOpenEpisode(item.libraryItemId, it) }
                            QueueTap.ITEM -> onOpenItem(item.libraryItemId)
                            QueueTap.NOTHING -> Unit
                        }
                    },
                    onPlay = { onPlay(it.libraryItemId, it.episodeId) },
                    onDownload = viewModel::download,
                    onRemoveDownload = viewModel::removeDownload,
                    onRemove = viewModel::remove,
                    onMove = viewModel::move,
                    selectionActive = state.selectionActive,
                    selectedIds = state.selectedIds,
                    onToggleSelection = viewModel::toggleSelection,
                )
            }
        }
    }
}

/** The queue rule's own switch, the same setting as in Settings → Downloads. */
@Composable
internal fun QueueDownloadSwitch(settings: DownloadSettings?, onChange: (Boolean) -> Unit) {
    // The defaults until the store answers, so that the row has its height from the start.
    val shown = settings ?: DownloadSettings()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = shown.autoDownloadQueue,
                enabled = settings != null,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(DownloadSettings.AUTO_DOWNLOAD_QUEUE_TITLE, style = MaterialTheme.typography.bodyLarge)
            Text(
                shown.autoDownloadQueueNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = shown.autoDownloadQueue,
            onCheckedChange = null,
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
    }
}

/**
 * Long-press and drag to reorder.
 *
 * The reordering is done locally while the finger is down and committed once on release,
 * so a drag across five rows is one database write rather than five, and the list cannot
 * fight the drag by re-emitting underneath it.
 *
 * In selection mode the drag detector is not installed at all, rather than installed and
 * ignoring its callbacks: two long-press handlers competing for the same press is how a
 * list ends up doing neither thing reliably.
 */
@Composable
private fun ReorderableQueue(
    items: List<QueueItem>,
    downloads: Map<String, DownloadStatus>,
    selectionActive: Boolean,
    selectedIds: Set<String>,
    onOpen: (QueueItem) -> Unit,
    onPlay: (QueueItem) -> Unit,
    onDownload: (QueueItem) -> Unit,
    onRemoveDownload: (QueueItem) -> Unit,
    onRemove: (QueueItem) -> Unit,
    onMove: (Int, Int) -> Unit,
    onToggleSelection: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current

    // Keyed on what is queued and in which order, so an external change (playing through, a
    // removal) replaces the working copy. Not on the items: a download that completes or a
    // position that moves changes an item, and must not end a drag.
    val queued = items.map { it.rowKey }
    val byKey = items.associateBy { it.rowKey }
    var order by remember(queued) { mutableStateOf(queued) }
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragTo by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    fun reset() {
        dragFrom = null
        dragTo = null
        dragOffset = 0f
    }

    val dragging = if (selectionActive) {
        Modifier
    } else {
        Modifier.pointerInput(queued) {
            detectDragGesturesAfterLongPress(
                onDragStart = { offset ->
                    val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                        offset.y.toInt() in it.offset..(it.offset + it.size)
                    }
                    dragFrom = hit?.index
                    dragTo = hit?.index
                    dragOffset = 0f
                    // Felt, so the finger knows the row is held before it moves.
                    if (hit != null) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onDrag = { change, amount ->
                    change.consume()
                    val current = dragTo ?: return@detectDragGesturesAfterLongPress
                    dragOffset += amount.y

                    val dragged = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
                        ?: return@detectDragGesturesAfterLongPress
                    val centre = dragged.offset + dragged.size / 2 + dragOffset
                    val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { candidate ->
                        candidate.index != current && centre.toInt() in candidate.offset..(candidate.offset + candidate.size)
                    } ?: return@detectDragGesturesAfterLongPress

                    order = order.toMutableList().apply { add(target.index, removeAt(current)) }
                    // Keep the row under the finger after the list reflows around it.
                    dragOffset -= (target.offset - dragged.offset)
                    dragTo = target.index
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                },
                onDragEnd = {
                    val from = dragFrom
                    val to = dragTo
                    if (from != null && to != null && from != to) onMove(from, to)
                    reset()
                },
                onDragCancel = {
                    order = queued
                    reset()
                },
            )
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 32.dp),
        modifier = modifier.then(dragging),
    ) {
        // Wide enough for the largest ordinal in the list, so every row starts its title at
        // the same place.
        val widestOrdinal = "0".repeat(order.size.toString().length)
        itemsIndexed(order, key = { _, key -> key }) { index, key ->
            val item = byKey[key] ?: return@itemsIndexed
            val isDragging = index == dragTo
            // TalkBack cannot drag, so each row also offers the moves one step at a time.
            val moves = if (selectionActive) {
                emptyList<CustomAccessibilityAction>()
            } else {
                listOfNotNull(
                    CustomAccessibilityAction("Move up") { onMove(index, index - 1); true }
                        .takeIf { index > 0 },
                    CustomAccessibilityAction("Move down") { onMove(index, index + 1); true }
                        .takeIf { index < order.lastIndex },
                )
            }
            QueueRowView(
                item = item,
                download = downloads[key],
                position = index + 1,
                onTap = { if (selectionActive) onToggleSelection(key) else onOpen(item) },
                onPlay = { onPlay(item) },
                onDownload = { onDownload(item) },
                onRemoveDownload = { onRemoveDownload(item) },
                onRemove = { onRemove(item) },
                onMoveUp = { onMove(index, index - 1) }.takeIf { index > 0 },
                onMoveDown = { onMove(index, index + 1) }.takeIf { index < order.lastIndex },
                modifier = Modifier
                    // The held row follows the finger through its own offset; a placement
                    // animation on it would pull it away from the finger at each swap.
                    .then(if (isDragging) Modifier else Modifier.animateItem())
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) dragOffset else 0f },
                moves = moves,
                widestOrdinal = widestOrdinal,
                isDragging = isDragging,
                selectionActive = selectionActive,
                isSelected = key in selectedIds,
            )
        }
    }
}

@Composable
internal fun QueueRowView(
    item: QueueItem,
    download: DownloadStatus?,
    position: Int,
    onTap: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onRemove: () -> Unit,
    /** Null for the first row, which has no place above it. */
    onMoveUp: (() -> Unit)?,
    /** Null for the last row. */
    onMoveDown: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** "Move up" and "Move down" for TalkBack, on the node it focuses. */
    moves: List<CustomAccessibilityAction> = emptyList(),
    widestOrdinal: String = "00",
    isDragging: Boolean = false,
    selectionActive: Boolean = false,
    isSelected: Boolean = false,
) {
    val offers = queueRowOffers(item)
    val tap = when {
        selectionActive -> Modifier.clickable(onClickLabel = "Select", onClick = onTap)
        offers.tap != QueueTap.NOTHING -> Modifier.clickable(onClickLabel = "Open", onClick = onTap)
        else -> Modifier
    }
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
                .then(tap)
                // Merged, so a row with no tap is still one node that holds the moves.
                .semantics(mergeDescendants = true) { customActions = moves }
                .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The position gives way to the tick: both are the row's left-hand marker, and
            // while several rows are being picked out the ordinal is not what is being read.
            if (selectionActive) {
                Checkbox(checked = isSelected, onCheckedChange = null)
            } else {
                // The sign that rows can be held and moved. No words: TalkBack cannot drag,
                // and it has the moves as actions of the row.
                Icon(
                    Icons.Default.DragHandle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                // An invisible copy of the widest number sets the width, so it follows the
                // font size and no row shifts against the next.
                Box(Modifier.widthIn(min = 20.dp), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        widestOrdinal,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier.alpha(0f).clearAndSetSemantics {},
                    )
                    Text(
                        "$position",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    item.title.ifBlank { "Not in this library any more" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val detail = buildString {
                        item.author?.takeIf { it.isNotBlank() }?.let { append(it).append(" · ") }
                        // A queued entry the library no longer holds has no duration to
                        // print, and the dash says so without pretending it is a length.
                        append(item.durationSec.takeIf { it > 0 }?.let(::formatLengthCompact) ?: "—")
                        if (item.isSuggestion) append(" · suggested")
                    }
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // Only while the controls are away: otherwise the download control says it.
                    if (selectionActive && item.isDownloaded) {
                        Icon(
                            Icons.Default.DownloadDone,
                            contentDescription = "Downloaded",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // The trailing controls are about one row, and none of them means anything while
            // the bar above is acting on several.
            if (!selectionActive) {
                Row {
                    if (offers.playAndDownload) {
                        // The order of the episode rows: play, download, more.
                        IconButton(onClick = onPlay, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = rowPlayDescription(item.title, isFinished = false),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        DownloadButton(
                            download = download,
                            onDownload = onDownload,
                            onRemove = onRemoveDownload,
                            compact = true,
                        )
                    }
                    QueueRowMenu(onRemove = onRemove, onMoveUp = onMoveUp, onMoveDown = onMoveDown)
                }
            }
        }
    }
}

/** What changes the queue itself: the two moves, one step at a time, and the removal. */
@Composable
private fun QueueRowMenu(onRemove: () -> Unit, onMoveUp: (() -> Unit)?, onMoveDown: (() -> Unit)?) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.MoreVert, contentDescription = "More")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Move up") },
                enabled = onMoveUp != null,
                onClick = {
                    expanded = false
                    onMoveUp?.invoke()
                },
                leadingIcon = { Icon(Icons.Default.KeyboardArrowUp, contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text("Move down") },
                enabled = onMoveDown != null,
                onClick = {
                    expanded = false
                    onMoveDown?.invoke()
                },
                leadingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Remove from queue") },
                onClick = {
                    expanded = false
                    onRemove()
                },
                leadingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
            )
        }
    }
}
