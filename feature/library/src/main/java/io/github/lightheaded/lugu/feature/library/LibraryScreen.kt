package io.github.lightheaded.lugu.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.core.ui.StatusStrip
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the Library tab shows under its chips. */
internal enum class LibraryTabView {
    /** The picker's library is not known yet, so neither list may be drawn. */
    UNDECIDED,
    GRID,
    EPISODES,
}

/**
 * A podcast library opens on its episodes, and shows its podcasts as a grid on request. A
 * book library is always a grid.
 *
 * Undecided is the frame before the libraries are read, and the first sync of an account.
 * Without it, a podcast library would flash the grid's controls before its episodes. An
 * account that is known to have no library is a grid, which then says that it is empty.
 */
internal fun libraryTabView(state: LibraryUiState, showsPodcastGrid: Boolean): LibraryTabView = when {
    state.isPodcastLibrary -> if (showsPodcastGrid) LibraryTabView.GRID else LibraryTabView.EPISODES
    state.libraries.any { it.id == state.selectedLibraryId } -> LibraryTabView.GRID
    state.loaded && state.libraries.isEmpty() -> LibraryTabView.GRID
    else -> LibraryTabView.UNDECIDED
}

/**
 * Everything in one library: a grid of books, or the episodes of a podcast library.
 *
 * A podcast library shows [EpisodesContent] in place of the grid, newest first. Its podcasts
 * stay one tap away, as the same grid, behind the first browse link.
 *
 * The Library tab of [HomeScreen], and only that: the computed shelves that used to sit
 * above this grid now live on the Home tab. This screen answers "show me everything",
 * which is a browsing job and wants a picker, a search box and an ordering — not a row
 * of suggestions in front of it.
 *
 * There is no scaffold here. The shell owns the bars, so that the tab bar and the mini
 * player do not blink out of existence when the tab changes. That is also why the
 * selection bar is inside this screen rather than replacing the shell's top bar: the bar
 * up there belongs to both tabs, and a selection on this one has no business changing it.
 *
 * This function holds the view model and the two behaviours that need it. Everything that
 * is drawn lives in [LibraryContent], which takes plain state and plain callbacks.
 */
@Composable
fun LibraryScreen(
    onOpenItem: (String) -> Unit,
    onBrowse: (kind: String) -> Unit,
    onOpenCollections: () -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    onPlay: (itemId: String, episodeId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(),
    // Hoisted by the tab shell, so the grid keeps its place while the other tab is in
    // front. A caller that owns no such state gets one of its own and loses nothing.
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Straight from the query flow: the grid state is built off the main thread, and a box
    // fed from it would lose keys typed while a sort runs.
    val queryText by viewModel.queryText.collectAsStateWithLifecycle()

    val showsPodcastGrid by viewModel.showsPodcastGrid.collectAsStateWithLifecycle()
    val view = libraryTabView(state, showsPodcastGrid)

    // Getting out of selection mode is the commonest thing to want, and back is where
    // people reach for it first — before they find the cross on the bar. The episodes have a
    // selection and a back handler of their own.
    BackHandler(enabled = state.selectionActive && view == LibraryTabView.GRID) { viewModel.clearSelection() }

    // A batch action changes nothing on screen, so it says what it did and then stops
    // saying it. A note that stays until the next one reads as a state the screen is in.
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(NOTE_MS)
            viewModel.dismissMessage()
        }
    }

    // One host for the tab: the grid and the episodes never show two snackbars at once.
    val snackbarHostState = remember { SnackbarHostState() }
    val pendingUndo by viewModel.undo.collectAsStateWithLifecycle()
    UndoNotice(pendingUndo, snackbarHostState, onUndo = viewModel::undo, onDismiss = viewModel::dismissUndo)

    LibraryContent(
        state = state,
        snackbarHostState = snackbarHostState,
        queryText = queryText,
        coverUrlFor = { viewModel.coverUrl(it) },
        controls = LibraryControlActions(
            onSelectLibrary = viewModel::selectLibrary,
            onQueryChange = viewModel::onQueryChange,
            onSortSelected = viewModel::setSort,
            onFilterSelected = viewModel::setFilter,
            onPullToRefresh = viewModel::pullToRefresh,
            onDismissStatus = viewModel::dismissStatus,
        ),
        selection = LibrarySelectionActions(
            onToggle = viewModel::toggleSelection,
            onClear = viewModel::clearSelection,
            onSelectAll = viewModel::selectAllVisible,
            onDownload = viewModel::downloadSelected,
            onAddToQueue = viewModel::addSelectedToQueue,
            onSetFinished = viewModel::setSelectedFinished,
            onAddToCollection = viewModel::addSelectedToCollection,
            onCollectionPickerOpened = viewModel::refreshCollections,
        ),
        onOpenItem = onOpenItem,
        onBrowse = onBrowse,
        onOpenCollections = onOpenCollections,
        onOpenEpisodes = { viewModel.setShowsPodcastGrid(false) },
        modifier = modifier,
        gridState = gridState,
        view = view,
        onOpenPodcasts = { viewModel.setShowsPodcastGrid(true) },
        episodes = { browseLinks ->
            EpisodesContent(
                library = EpisodesLibrary(
                    id = state.selectedLibraryId,
                    status = state.statusLine(),
                    isSyncing = state.isSyncing,
                    isPulling = state.isPulling,
                ),
                onPullToRefresh = viewModel::pullToRefresh,
                onDismissLibraryStatus = viewModel::dismissStatus,
                onOpenEpisode = onOpenEpisode,
                onPlay = onPlay,
                browseLinks = browseLinks,
                snackbarHostState = snackbarHostState,
            )
        },
    )
}

/**
 * What the controls above the grid can ask for.
 *
 * One class rather than six loose parameters, and grouped the way the screen groups the
 * controls themselves: this is the row that is on screen while no selection runs.
 */
internal data class LibraryControlActions(
    val onSelectLibrary: (String) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onSortSelected: (ItemSort) -> Unit,
    val onFilterSelected: (ListFilter) -> Unit,
    val onPullToRefresh: () -> Unit,
    val onDismissStatus: () -> Unit,
)

/**
 * What a selection can ask for.
 *
 * The counterpart group: the bar that replaces the controls once rows are picked, plus the
 * tap and the long press on a card, which are how a selection grows and shrinks.
 */
internal data class LibrarySelectionActions(
    val onToggle: (String) -> Unit,
    val onClear: () -> Unit,
    val onSelectAll: () -> Unit,
    val onDownload: () -> Unit,
    val onAddToQueue: () -> Unit,
    val onSetFinished: (Boolean) -> Unit,
    /** Puts the selection into the collection with this id. */
    val onAddToCollection: (collectionId: String) -> Unit = {},
    /** The picker has opened, which is the moment to ask the server for its collections. */
    val onCollectionPickerOpened: () -> Unit = {},
)

/**
 * The Library tab as it is drawn, with no view model in it.
 *
 * Split out so that a screenshot test can photograph the real screen. Every view model in
 * this app is a final class over final Room, DataStore and Ktor classes, so no test can
 * give one fabricated state. That used to mean the Library baselines showed the screen's
 * own components in the order the *test* put them in, which cannot catch a change to the
 * order of the blocks in this file. This function is that order, and the test calls it.
 *
 * ## Where the status strip sits, and why
 *
 * Inside the [Box] that wraps the grid, and below the library picker chips in the [Column]
 * — never over them. [StatusStrip] is clickable while it says anything, so it takes every
 * touch under it, and the chips are a fixed control. See the Compose overlay rule in
 * `CLAUDE.md`. `LibraryGridTest` taps a chip and fails if this order moves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryContent(
    state: LibraryUiState,
    /** The search box's text, which must not wait for [state] to catch up. */
    queryText: String,
    coverUrlFor: (String) -> String?,
    controls: LibraryControlActions,
    selection: LibrarySelectionActions,
    onOpenItem: (String) -> Unit,
    onBrowse: (kind: String) -> Unit,
    onOpenCollections: () -> Unit,
    /** From the podcast grid back to the episodes. */
    onOpenEpisodes: () -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    view: LibraryTabView = libraryTabView(state, showsPodcastGrid = true),
    /** From the episodes to the podcast grid. */
    onOpenPodcasts: () -> Unit = {},
    /** Where the grid's Undo is offered. The episode list draws the same host in its place. */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /**
     * The episode list, drawn below the chips in place of all the rest. It gets the browse
     * links, because its own selection bar has to replace them.
     */
    episodes: @Composable (browseLinks: @Composable () -> Unit) -> Unit = {},
) {
    val scope = rememberCoroutineScope()

    // Not saveable, like the item page's collections dialog: it lists what Room holds now,
    // and a rotation that closes it loses nothing but a tap.
    var showCollectionPicker by remember { mutableStateOf(false) }
    // The collections pull is the heaviest request the app makes, so it is tied to opening
    // the picker rather than to entering selection mode.
    LaunchedEffect(showCollectionPicker) {
        if (showCollectionPicker) selection.onCollectionPickerOpened()
    }
    // A picker left open after the selection has gone would add nothing to somewhere.
    LaunchedEffect(state.selectionActive) {
        if (!state.selectionActive) showCollectionPicker = false
    }

    // The rail indexes whatever the grid is ordered by, so the letters come from the field
    // that did the ordering rather than always from the title.
    val letterKeys = remember(state.items, state.sort) {
        state.items.map { it.fastScrollKey(state.sort) }
    }
    val letters = remember(letterKeys) { fastScrollLetters(letterKeys) }
    val showRail = fastScrollEarnsItsPlace(
        itemCount = state.items.size,
        letterCount = letters.size,
        orderedAlphabetically = state.sort.isAlphabetical,
    )
    val currentLetter by remember(letterKeys) {
        derivedStateOf { letterKeys.getOrNull(gridState.firstVisibleItemIndex)?.let(::initialOf) }
    }

    // A new sort makes the old scroll index a random place in the new order, so the grid
    // goes back to the top. Only once the state is loaded, and only on a change: the first
    // sort seen, a restored screen and a filter change keep the place. Saveable, so that a
    // screen restored after the process died does not count its own sort as a change.
    var shownSortId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.loaded, state.sort) {
        if (!state.loaded) return@LaunchedEffect
        val sortId = state.sort.id
        val before = shownSortId
        shownSortId = sortId
        if (before != null && before != sortId) gridState.scrollToItem(0)
    }

    if (view == LibraryTabView.EPISODES) {
        Column(modifier = modifier) {
            LibraryChips(state, controls.onSelectLibrary)
            episodes {
                BrowseLinks(
                    onBrowse = onBrowse,
                    onOpenCollections = onOpenCollections,
                    // Not "Podcasts": the library itself often has that name, one line above.
                    switchLabel = "All podcasts",
                    onSwitch = onOpenPodcasts,
                )
            }
        }
        return
    }

    Column(modifier = modifier) {
        LibraryChips(state, controls.onSelectLibrary)

        if (state.selectionActive) {
            LibrarySelectionBar(
                selected = state.items.filter { it.item.id in state.selectedIds },
                // A podcast library never has collections: the server holds books only in
                // them. The button greys out there instead of going away, so the bar does
                // not change shape between libraries.
                canAddToCollection = !state.isPodcastLibrary,
                onOpenCollectionPicker = { showCollectionPicker = true },
                actions = selection,
            )
        } else {
            BrowseLinks(
                onBrowse = onBrowse,
                onOpenCollections = onOpenCollections,
                // Only a podcast library has episodes to list.
                switchLabel = "Episodes".takeIf { state.isPodcastLibrary },
                onSwitch = onOpenEpisodes,
            )

            // While undecided, these could be the wrong controls: the episodes have their own.
            if (view == LibraryTabView.GRID) ListControlsBar(
                query = queryText,
                onQueryChange = controls.onQueryChange,
                // One word, because this box is the only child of its row that carries a
                // weight: the sort chip takes its natural width first, so "Recently added"
                // leaves the box narrower than "Title" does. The old label listed every
                // field a query reaches and was cut after the first of them, which said
                // the opposite of the truth — a box that looks like it matches titles and
                // nothing else. The fields are now named where there is room to read them:
                // to a screen reader through the search description, and to everybody in
                // the no-matches line, which is the moment the question gets asked.
                searchPlaceholder = "Search",
                searchDescription = SEARCH_FIELDS,
                // Size is offered on the downloads screen, where it means bytes on the
                // phone. The server's own size field counts the ebook and anything flagged
                // excluded, so ordering the library by it would rank books by something
                // nobody fetched.
                // Latest episode is offered only where there are episodes. In a book
                // library every row would tie, and the grid would show title order under a
                // chip that claims a different one.
                // Recently played is offered in both kinds of library: books and episodes
                // both have progress rows to read the time from.
                // Series order is offered only in a book library: a podcast is in no series,
                // so every row would tie. "As arranged" belongs to a list somebody ordered by
                // hand, and the grid's arrival order is only the database's.
                sortOptions = ItemSort.entries
                    .filter { it != ItemSort.SIZE && it != ItemSort.ARRANGED }
                    .filter { it != ItemSort.LATEST_EPISODE || state.isPodcastLibrary }
                    .filter { it != ItemSort.SERIES || !state.isPodcastLibrary }
                    .map { SortOption(it.id, it.label) },
                selectedSortId = state.sort.id,
                onSortSelected = { controls.onSortSelected(ItemSort.fromId(it)) },
                filters = ListFilter.entries,
                selectedFilter = state.filter,
                onFilterSelected = controls.onFilterSelected,
            )
        }

        // What a sync is doing, what a batch action just did and why either failed used to
        // be three lines of text right here, between the controls and the grid. Each of
        // them appeared and disappeared on its own, and every one of those moments pushed
        // the whole grid down or pulled it up — a jump nobody asked for, in the middle of
        // reading. All three are now said in the status line under the top bar, which is
        // drawn over the content and so moves nothing. See [StatusStrip] and [HomeScreen].

        // The grid is fed by the local database, so this gesture re-mirrors from
        // the server rather than being what makes content appear.
        PullToRefreshBox(
            isRefreshing = state.isPulling,
            onRefresh = controls.onPullToRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (view == LibraryTabView.UNDECIDED) {
                    // Nothing but the strip below, which says what the first sync does.
                    LibraryEmptyState(LibraryEmptyContent(""), Modifier.fillMaxSize())
                } else if (state.items.isEmpty()) {
                    // Before Room answers, empty means unknown. Saying "nothing here" then
                    // would be a false claim for the frame before the books appear.
                    if (state.loaded) {
                        LibraryEmptyState(
                            content = libraryEmptyContent(
                                state = state,
                                onClearSearch = { controls.onQueryChange("") },
                                onClearFilter = { controls.onFilterSelected(ListFilter.ALL) },
                            ),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    val anyNarrator = remember(state.items) { state.items.any { narratorLine(it.item) != null } }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 140.dp),
                        // The rail is given its own strip rather than floating over the
                        // covers: an index you have to read through a book jacket is not an
                        // index.
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            top = 16.dp,
                            end = if (showRail) 16.dp + FAST_SCROLL_RAIL_WIDTH else 16.dp,
                            bottom = 16.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.items, key = { it.item.id }) { row ->
                            ItemCard(
                                row = row,
                                coverUrl = coverUrlFor(row.item.id),
                                onClick = {
                                    if (state.selectionActive) {
                                        selection.onToggle(row.item.id)
                                    } else {
                                        onOpenItem(row.item.id)
                                    }
                                },
                                isSelected = row.item.id in state.selectedIds,
                                onLongClick = { selection.onToggle(row.item.id) },
                                narrator = narratorLine(row.item),
                                reserveNarratorLine = anyNarrator,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }

                if (showRail) {
                    FastScrollRail(
                        letters = letters,
                        currentLetter = currentLetter,
                        onLetterSelected = { letter ->
                            val target = firstIndexOfLetter(letterKeys, letter)
                            if (target >= 0) scope.launch { gridState.scrollToItem(target) }
                        },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }

                StatusStrip(
                    status = state.statusLine(),
                    onDismiss = controls.onDismissStatus,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                // At the bottom of the grid, so it covers none of the fixed controls.
                SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    if (showCollectionPicker) {
        CollectionPickerDialog(
            collections = state.collections,
            title = "Add to collection",
            showTicks = false,
            dismissLabel = "Cancel",
            onPick = { choice ->
                showCollectionPicker = false
                selection.onAddToCollection(choice.id)
            },
            onDismiss = { showCollectionPicker = false },
        )
    }
}

/** The library picker, drawn only when there is something to pick. */
@Composable
private fun LibraryChips(state: LibraryUiState, onSelectLibrary: (String) -> Unit) {
    if (state.libraries.size <= 1) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.libraries, key = { it.id }) { library ->
            FilterChip(
                selected = library.id == state.selectedLibraryId,
                onClick = { onSelectLibrary(library.id) },
                label = { Text(library.name) },
            )
        }
    }
}

/** What the empty state says, and what pressing its one button does about it. */
internal data class LibraryEmptyContent(
    val line: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

/**
 * Why the grid has nothing in it, told apart.
 *
 * A first sync, a search that matched nothing and a filter that excludes everything used
 * to draw the same blank space. Search and filter are checked first because they are what
 * the reader just did — a query or a filter chip is the more specific answer to "why is
 * this empty" than a sync that happens to be running at the same moment. Only once neither
 * explains it does a sync in progress get the word, with a truly empty library last: the
 * one cause that offers nothing to undo.
 */
private fun libraryEmptyContent(
    state: LibraryUiState,
    onClearSearch: () -> Unit,
    onClearFilter: () -> Unit,
): LibraryEmptyContent = when {
    state.query.isNotBlank() -> LibraryEmptyContent(
        // The one place the breadth of the search fits and is worth reading. The box is
        // too narrow to name the fields, and this line is the moment somebody wants to
        // know which fields were tried before the grid came back empty.
        line = "No matches for “${state.query}” in titles, authors, narrators, " +
            "series or descriptions.",
        actionLabel = "Clear search",
        onAction = onClearSearch,
    )
    state.filter != ListFilter.ALL -> LibraryEmptyContent(
        line = "No items match “${state.filter.label}”.",
        actionLabel = "Clear filter",
        onAction = onClearFilter,
    )
    state.isSyncing -> LibraryEmptyContent(line = "Syncing your library…")
    else -> LibraryEmptyContent(line = "Nothing in this library yet.")
}

/**
 * The quiet text that stands in for the grid, or the episode list, while it has nothing to
 * show.
 *
 * Lives where the list lives, inside the same [Box] the list and the [StatusStrip] share,
 * so it moves nothing above it and covers no fixed control — see the Compose overlay rule
 * in `CLAUDE.md`.
 */
@Composable
internal fun LibraryEmptyState(content: LibraryEmptyContent, modifier: Modifier = Modifier) {
    // Scrollable, though it never needs to scroll: the pull-to-refresh gesture reaches the
    // box around it only through a scrolling child. The minimum height keeps the text in
    // the middle of the space.
    BoxWithConstraints(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    content.line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                val label = content.actionLabel
                val onAction = content.onAction
                if (label != null && onAction != null) {
                    TextButton(onClick = onAction) { Text(label) }
                }
            }
        }
    }
}

/**
 * The other four ways into a library.
 *
 * Deliberately understated. Title is how this library is browsed by default and the grid
 * behind these is the answer most of the time; author, series, narrator and collections
 * are the other questions people ask of a library, not a rival to the thing already on
 * screen. Above the search box rather than below it, because they leave for another page —
 * putting them between the filters and the grid would read as controls over the grid.
 *
 * Collections sits with the other three rather than above them even though it is the odd
 * one out: the first three group by what the metadata says, and a collection groups by what
 * a person decided. That difference matters to how the list was built and not at all to
 * somebody looking for a way in.
 *
 * In a podcast library the first link switches between the episodes and the podcasts, and
 * names the one that is not on screen ([switchLabel], null in a book library). Five links do
 * not fit across a narrow phone, so the row scrolls sideways.
 */
@Composable
private fun BrowseLinks(
    onBrowse: (kind: String) -> Unit,
    onOpenCollections: () -> Unit,
    switchLabel: String?,
    onSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (switchLabel != null) {
            TextButton(onClick = onSwitch) {
                Text(switchLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
        BrowseKind.entries.forEach { kind ->
            TextButton(onClick = { onBrowse(kind.id) }) {
                Text(kind.label, style = MaterialTheme.typography.labelLarge)
            }
        }
        TextButton(onClick = onOpenCollections) {
            Text("Collections", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * What is worth doing to a handful of books at once.
 *
 * Marking is one button rather than two, as on the episode list, and for the same reason:
 * the bar holds a close button, select-all and four actions, and a fifth action leaves the
 * count no room on a narrow phone. Which way the button marks is decided by
 * [markBooksFinishedTarget], so it is never a button that does nothing.
 *
 * "Add to collection" opens a picker rather than acting at once, because it needs a target.
 * It asks for no confirmation: it removes nothing, and a book added by mistake comes out
 * again from the item page.
 */
@Composable
private fun LibrarySelectionBar(
    selected: List<LibraryRow>,
    canAddToCollection: Boolean,
    onOpenCollectionPicker: () -> Unit,
    actions: LibrarySelectionActions,
) {
    val any = selected.isNotEmpty()
    val finishing = markBooksFinishedTarget(selected)

    SelectionBar(
        selectedCount = selected.size,
        onClear = actions.onClear,
        onSelectAll = actions.onSelectAll,
        actions = listOf(
            SelectionAction("Download", Icons.Default.Download, actions.onDownload, any),
            SelectionAction(
                "Add to queue",
                Icons.AutoMirrored.Filled.PlaylistAdd,
                actions.onAddToQueue,
                any,
            ),
            SelectionAction(
                "Add to collection",
                Icons.Default.LibraryAdd,
                onOpenCollectionPicker,
                any && canAddToCollection,
            ),
            SelectionAction(
                if (finishing) "Mark as finished" else "Mark as not finished",
                if (finishing) Icons.Default.TaskAlt else Icons.Default.RemoveDone,
                { actions.onSetFinished(finishing) },
                // A podcast has no progress of its own to mark, only its episodes have.
                selected.any { it.item.mediaType == MediaType.BOOK },
            ),
        ),
    )
}

/**
 * Whether the bar's one marking action should finish the picked books or un-finish them.
 *
 * The rule of the episode list's [markFinishedTarget]: finishing is the offer unless every
 * book picked is already finished, the only selection where it would do nothing. An empty
 * selection reads as finishing too, because the button is disabled there, and a disabled
 * "Mark as not finished" invites the wrong guess. A podcast row is never finished (see
 * [LibraryRow.isFinished]), so a selection with one in it offers finishing.
 */
internal fun markBooksFinishedTarget(rows: List<LibraryRow>): Boolean =
    rows.isEmpty() || rows.any { !it.isFinished }

/**
 * The text the rail indexes this row by.
 *
 * It has to be the field the ordering used, or the letters run in an order the rows do not.
 * An unattributed book files under the same bucket as everything else without a letter,
 * which is where sorting by author has already put it: last.
 */
private fun LibraryRow.fastScrollKey(sort: ItemSort): String =
    if (sort == ItemSort.AUTHOR) item.authorName.orEmpty() else item.title

/** Long enough to read a short sentence, short enough not to become part of the screen. */
private const val NOTE_MS = 4_000L

/**
 * Which fields a library query reaches, for a reader who cannot see the box.
 *
 * The search box itself says only "Search". This sentence has no width limit, so it can
 * carry the whole list. It must agree with the no-matches line in [libraryEmptyContent]
 * and with the row the search runs against, which `LibraryRepository.toFtsRow` builds from
 * the title, the subtitle, the author, the narrator, the series and the description.
 */
private const val SEARCH_FIELDS = "Search by title, author, narrator, series or description"
