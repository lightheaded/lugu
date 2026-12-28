package io.github.lightheaded.lugu.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.ui.Status
import io.github.lightheaded.lugu.core.ui.StatusStrip

/**
 * What the episode list needs to know about the library sync, which another view model runs.
 */
internal data class EpisodesLibrary(
    val id: String?,
    /** What the library sync has to say. The strip here is the only place that says it. */
    val status: Status? = null,
    val isSyncing: Boolean = false,
    /** True only for a sync that a pull asked for. See [LibraryUiState.isPulling]. */
    val isPulling: Boolean = false,
)

/**
 * The episodes of every podcast in the library, in one list: the Library tab of a podcast
 * library.
 *
 * It has no scaffold, because the shell owns the bars. Its snackbars go to
 * [snackbarHostState], which the Library tab owns, so that the grid and this list share one
 * host. The shell's host belongs to the player.
 *
 * This function holds the view model. Everything that is drawn is in [EpisodesPane].
 */
@Composable
internal fun EpisodesContent(
    library: EpisodesLibrary,
    onPullToRefresh: () -> Unit,
    onDismissLibraryStatus: () -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    onPlay: (itemId: String, episodeId: String) -> Unit,
    browseLinks: @Composable () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    viewModel: AllEpisodesViewModel = hiltViewModel(),
) {
    val latest by viewModel.state.collectAsStateWithLifecycle()
    val state = remember(latest, library.id) { latest.forLibrary(library.id) }
    val queryText by viewModel.queryText.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val pendingUndo by viewModel.undo.collectAsStateWithLifecycle()

    // Back leaves the selection first, as in the grid and on the podcast page.
    BackHandler(enabled = state.selectionActive) { viewModel.clearSelection() }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.fetchWhileShown() }
    }

    // The library sync mirrors the podcasts and not their episodes, so its end is the moment
    // to look for new ones. This is what makes a pull bring episodes.
    var wasSyncing by remember { mutableStateOf(library.isSyncing) }
    LaunchedEffect(library.isSyncing) {
        if (wasSyncing && !library.isSyncing) viewModel.onLibrarySynced()
        wasSyncing = library.isSyncing
    }

    LaunchedEffect(message) {
        val note = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(note)
        viewModel.dismissMessage()
    }

    UndoNotice(pendingUndo, snackbarHostState, onUndo = viewModel::undo, onDismiss = viewModel::dismissUndo)

    // After the composition and before the list is measured, so the list never draws the new
    // rows at the old place first.
    SideEffect {
        if (!state.loaded) return@SideEffect
        val listState = viewModel.listState
        val head = EpisodeListHead(state.libraryId, state.sort, state.episodes.firstOrNull()?.key)
        val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        if (goesToTop(viewModel.shownHead, head, atTop)) listState.requestScrollToItem(0)
        viewModel.shownHead = head
    }

    EpisodesPane(
        state = state,
        queryText = queryText,
        library = library,
        actions = EpisodesActions(
            onQueryChange = viewModel::setQuery,
            onSortSelected = viewModel::setSort,
            onFilterSelected = viewModel::setFilter,
            onPullToRefresh = onPullToRefresh,
            onDismissLibraryStatus = onDismissLibraryStatus,
            onDismissStatus = viewModel::dismissStatus,
        ),
        rowActions = EpisodeRowActions(
            onOpen = { onOpenEpisode(it.itemId, it.episodeId) },
            onPlay = {
                viewModel.onPlayStarted(it)
                onPlay(it.itemId, it.episodeId)
            },
            onToggle = viewModel::toggleSelection,
            onDownload = viewModel::download,
            onRemoveDownload = viewModel::removeDownload,
            onPlayNext = viewModel::playNext,
            onAddToQueue = viewModel::addToQueue,
            onSetFinished = viewModel::setFinished,
        ),
        selection = EpisodeSelectionActions(
            onClear = viewModel::clearSelection,
            onSelectAll = viewModel::selectAllVisible,
            onSetFinished = viewModel::setSelectedFinished,
            onDownload = viewModel::downloadSelected,
            onAddToQueue = viewModel::addSelectedToQueue,
            onPlayNext = viewModel::playSelectedNext,
            onRemoveDownloads = viewModel::removeSelectedDownloads,
        ),
        browseLinks = browseLinks,
        modifier = modifier,
        listState = viewModel.listState,
        snackbarHostState = snackbarHostState,
    )
}

/**
 * Offers [pending] back in a snackbar. The change has already happened; this is the way back.
 *
 * The view model ends the offer when its time is up, and the snackbar goes with it.
 */
@Composable
internal fun UndoNotice(
    pending: RowUndo?,
    snackbarHostState: SnackbarHostState,
    onUndo: (RowUndo) -> Unit,
    onDismiss: (RowUndo) -> Unit,
) {
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = pending.text,
            actionLabel = "Undo",
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite,
        )
        if (result == SnackbarResult.ActionPerformed) onUndo(pending) else onDismiss(pending)
    }
}

/** What the controls above the list, the pull and the strip can ask for. */
internal data class EpisodesActions(
    val onQueryChange: (String) -> Unit = {},
    val onSortSelected: (EpisodeSort) -> Unit = {},
    val onFilterSelected: (ListFilter) -> Unit = {},
    val onPullToRefresh: () -> Unit = {},
    val onDismissLibraryStatus: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
)

/** What one row can ask for. */
internal data class EpisodeRowActions(
    val onOpen: (AllEpisodesRow) -> Unit = {},
    val onPlay: (AllEpisodesRow) -> Unit = {},
    val onToggle: (AllEpisodesRow) -> Unit = {},
    val onDownload: (AllEpisodesRow) -> Unit = {},
    val onRemoveDownload: (AllEpisodesRow) -> Unit = {},
    val onPlayNext: (AllEpisodesRow) -> Unit = {},
    val onAddToQueue: (AllEpisodesRow) -> Unit = {},
    val onSetFinished: (AllEpisodesRow, Boolean) -> Unit = { _, _ -> },
)

/** What a selection can ask for. */
internal data class EpisodeSelectionActions(
    val onClear: () -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onSetFinished: (Boolean) -> Unit = {},
    val onDownload: () -> Unit = {},
    val onAddToQueue: () -> Unit = {},
    val onPlayNext: () -> Unit = {},
    val onRemoveDownloads: () -> Unit = {},
)

/**
 * The episode list as it is drawn, with no view model in it, so that a test can draw it.
 *
 * The controls are the ones of one podcast's page, so the list sorts and filters the same
 * way. Each row names its podcast above the episode title, because here the rows come from
 * many shows.
 *
 * The status strip sits in the [Box] that wraps the list, below the links, the search and
 * the chips, never over them. See the Compose overlay rule in `CLAUDE.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodesPane(
    state: AllEpisodesUiState,
    /** The search box's text, which must not wait for [state] to catch up. */
    queryText: String,
    library: EpisodesLibrary,
    actions: EpisodesActions,
    rowActions: EpisodeRowActions,
    selection: EpisodeSelectionActions,
    browseLinks: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Column(modifier = modifier) {
        if (state.selectionActive) {
            EpisodesSelectionBar(state.selected, selection)
        } else {
            browseLinks()
            ListControlsBar(
                query = queryText,
                onQueryChange = actions.onQueryChange,
                searchPlaceholder = "Search",
                searchDescription = "Search by episode title or podcast",
                sortOptions = EpisodeSort.entries.map { SortOption(it.id, it.label) },
                selectedSortId = state.sort.id,
                onSortSelected = { actions.onSortSelected(EpisodeSort.fromId(it)) },
                filters = ListFilter.entries,
                selectedFilter = state.filter,
                onFilterSelected = actions.onFilterSelected,
            )
        }
        // Always drawn, empty until there is a count, so the list does not move down
        // when the count arrives.
        Text(
            if (state.episodeCount > 0) episodeCountLine(state.episodes.size, state.episodeCount) else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        PullToRefreshBox(
            isRefreshing = library.isPulling,
            onRefresh = actions.onPullToRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (state.episodes.isNotEmpty()) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.episodes, key = { it.key }) { entry ->
                            EpisodeRowView(
                                row = entry.row,
                                podcastTitle = entry.podcastTitle,
                                selectionActive = state.selectionActive,
                                isSelected = entry.key in state.selectedKeys,
                                onOpen = { rowActions.onOpen(entry) },
                                onPlay = { rowActions.onPlay(entry) },
                                onToggle = { rowActions.onToggle(entry) },
                                onDownload = { rowActions.onDownload(entry) },
                                onRemoveDownload = { rowActions.onRemoveDownload(entry) },
                                onPlayNext = { rowActions.onPlayNext(entry) },
                                onAddToQueue = { rowActions.onAddToQueue(entry) },
                                onSetFinished = { rowActions.onSetFinished(entry, it) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                } else if (state.loaded) {
                    // Only after Room answered: before that, empty means unknown.
                    LibraryEmptyState(
                        content = episodesEmptyContent(
                            state = state,
                            isLibrarySyncing = library.isSyncing,
                            onClearSearch = { actions.onQueryChange("") },
                            onClearFilter = { actions.onFilterSelected(ListFilter.ALL) },
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                val line = episodesStatusLine(library.status, state.status)
                StatusStrip(
                    status = line?.status,
                    onDismiss = {
                        if (line?.isLibrarys == true) actions.onDismissLibraryStatus() else actions.onDismissStatus()
                    },
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/** The bar of one podcast's page, with the same actions in the same order. */
@Composable
private fun EpisodesSelectionBar(chosen: List<AllEpisodesRow>, actions: EpisodeSelectionActions) {
    val any = chosen.isNotEmpty()
    val finishing = markFinishedTarget(chosen.map { it.row })

    SelectionBar(
        selectedCount = chosen.size,
        onClear = actions.onClear,
        onSelectAll = actions.onSelectAll,
        actions = listOf(
            SelectionAction(
                if (finishing) "Mark as finished" else "Mark as not finished",
                if (finishing) Icons.Default.DoneAll else Icons.Default.RemoveDone,
                { actions.onSetFinished(finishing) },
                any,
            ),
            SelectionAction("Download", Icons.Default.Download, actions.onDownload, any),
            SelectionAction("Add to queue", Icons.AutoMirrored.Filled.PlaylistAdd, actions.onAddToQueue, any),
            SelectionAction("Play next", Icons.AutoMirrored.Filled.PlaylistPlay, actions.onPlayNext, any),
            SelectionAction(
                "Remove download",
                Icons.Default.Delete,
                actions.onRemoveDownloads,
                chosen.any { it.row.download != null },
            ),
        ),
    )
}

/** The one line the strip shows, and whose it is, so that a dismissal reaches its owner. */
internal data class EpisodesStatusLine(val status: Status, val isLibrarys: Boolean)

/**
 * Which of the two sources speaks: the library sync or the episode fetch.
 *
 * A failure goes before everything else, and the library's before the fetch's: if the server
 * is out of reach, the fetch fails for the same reason. The other failure is not lost. It
 * shows when the first one is dismissed. Work comes last, the library's first, because the
 * fetch follows the sync.
 */
internal fun episodesStatusLine(library: Status?, episodes: Status?): EpisodesStatusLine? {
    val lines = listOfNotNull(
        library?.let { EpisodesStatusLine(it, isLibrarys = true) },
        episodes?.let { EpisodesStatusLine(it, isLibrarys = false) },
    )
    // The first of equals wins, which is the library's.
    return lines.minByOrNull {
        when (it.status) {
            is Status.Problem -> 0
            is Status.Done, is Status.Note -> 1
            is Status.Working -> 2
        }
    }
}

/**
 * Why the list is empty: nothing in the library yet, the search, or the filter.
 *
 * With no episode in the mirror, a search or a filter hides nothing, so neither is blamed.
 */
internal fun episodesEmptyContent(
    state: AllEpisodesUiState,
    isLibrarySyncing: Boolean,
    onClearSearch: () -> Unit = {},
    onClearFilter: () -> Unit = {},
): LibraryEmptyContent = when {
    state.episodeCount == 0 && (state.isFetching || isLibrarySyncing) -> LibraryEmptyContent("Fetching episodes…")
    // Not "no episodes": nobody knows that. The strip gives the reason, and can be dismissed.
    state.episodeCount == 0 && state.fetchFailed ->
        LibraryEmptyContent("The episodes could not be fetched. Pull down to try again.")
    state.episodeCount == 0 -> LibraryEmptyContent("No episodes in this library yet.")
    state.query.isNotBlank() ->
        LibraryEmptyContent(noMatchingEpisodesLine(state.query, state.filter), "Clear search", onClearSearch)
    else -> LibraryEmptyContent(noMatchingEpisodesLine(state.query, state.filter), "Clear filter", onClearFilter)
}
