package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.formatLengthCompact
import io.github.lightheaded.lugu.core.sync.ShelfKind
import io.github.lightheaded.lugu.core.sync.StartTab
import io.github.lightheaded.lugu.core.ui.CoverImage
import io.github.lightheaded.lugu.core.ui.Status
import io.github.lightheaded.lugu.core.ui.StatusStrip
import io.github.lightheaded.lugu.core.ui.coverLeaves
import io.github.lightheaded.lugu.core.ui.rememberCoverDeparture
import kotlinx.coroutines.launch

/**
 * The buttons at the end of Home's top bar, in one place so that the screenshot test
 * draws these and not a copy of them.
 *
 * Nothing conditional belongs in here. A top bar's actions are a right-aligned row, so a
 * spinner that came and went at the end of it slid these buttons sideways and back every
 * time a sync started and finished — including the sync that runs by itself on launch, so
 * the app twitched before anyone had touched it. What it was trying to say is now said
 * under the bar, where saying it moves nothing.
 *
 * Search comes first: it is the one way to anything in the library from here.
 */
@Composable
internal fun HomeTopBarActions(
    onOpenSearch: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    /** A dot on Settings, and no more: the words and the link are in Settings, under About. */
    hasNewVersion: Boolean = false,
) {
    IconButton(onClick = onOpenSearch) {
        Icon(Icons.Default.Search, contentDescription = "Search")
    }
    IconButton(onClick = onOpenQueue) {
        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Up next")
    }
    IconButton(onClick = onOpenDownloads) {
        Icon(Icons.Default.Download, contentDescription = "Downloads")
    }
    IconButton(onClick = onOpenSettings) {
        // The badge is drawn over the icon, so nothing in the bar moves when it appears.
        BadgedBox(badge = { if (hasNewVersion) Badge() }) {
            Icon(
                Icons.Default.Settings,
                contentDescription = if (hasNewVersion) "Settings, a new version is out" else "Settings",
            )
        }
    }
}

/** The two jobs the signed-in app does, in the order they are wanted. */
private enum class HomeTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    LIBRARY("Library", Icons.AutoMirrored.Filled.LibraryBooks),
}

/**
 * The signed-in shell.
 *
 * Home and Library are two questions — "what should I play now" and "show me
 * everything" — that were being answered by one screen, with the shelves for the first
 * stacked on top of the grid for the second. They are separate tabs now.
 *
 * The tab lives in local state rather than in the back stack. Switching tabs is not
 * navigation anyone wants to press Back through, and putting it there would mean Back
 * out of the Library tab lands on Home instead of leaving the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenItem: (String) -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenQueue: () -> Unit,
    onBrowse: (kind: String) -> Unit,
    onOpenCollections: () -> Unit,
    onPlay: (itemId: String, episodeId: String?) -> Unit,
    /**
     * The bottom of the screen, drawn by the shell around the tab bar this screen hands in.
     *
     * Home has a tab bar and every other route does not, which is the only reason the
     * mini player used to be composed twice — once by the shell for the other routes and
     * once here through a slot. So the tab bar travels out through this slot instead, and
     * the shell puts the mini player above it with one call. Home now knows neither that
     * the mini player exists nor which of the two sits lower.
     *
     * What Home does keep is the floor: the tab bar is the last thing in the slot, so it
     * stays the lowest thing on the screen and takes the gesture inset itself, the way
     * `NavigationBar` does by default.
     */
    bottomBar: @Composable (tabBar: @Composable () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
    /**
     * The shell's snackbar host. Placed in this Scaffold's slot, a shell snackbar sits above
     * the tab bar and the mini player instead of under them.
     */
    snackbarHost: @Composable () -> Unit = {},
    hasNewVersion: Boolean = false,
) {
    // The Library tab's view model is resolved here as well as inside LibraryScreen, and is
    // the same instance: both resolve against the destination that hosts them. The shell
    // needs it only to show that a sync is running, which is a property of the whole screen
    // rather than of one tab. The selected library is *not* passed this way — it lives in
    // LibraryPrefs, so both tabs read one value instead of one telling the other.
    val libraryViewModel: LibraryViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val libraryState by libraryViewModel.state.collectAsStateWithLifecycle()
    val startTab by viewModel.startTab.collectAsStateWithLifecycle()
    val playingNow by viewModel.playingNow.collectAsStateWithLifecycle()

    // The stored preference only ever answers "which tab does lugu open on", so it is
    // consulted exactly once — while nobody has chosen a tab in this instance. Seeding the
    // saveable with it instead would let it win again after a rotation, and being sent back
    // to the start tab halfway through browsing is worse than never honouring it at all.
    var chosen by rememberSaveable { mutableStateOf<HomeTab?>(null) }
    val tab = chosen ?: startTab?.toHomeTab()

    // Hoisted above the `when` below, because the tab that is not in front leaves
    // composition and takes any state it owns with it. Held here, each tab keeps the place
    // it was left at — a glance at the other tab no longer costs a position deep in a long
    // grid. Both remember across a rotation, which is what rememberLazy*State already does.
    val homeListState = rememberLazyListState()
    val libraryGridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = { Text("lugu") },
                actions = {
                    HomeTopBarActions(
                        onOpenSearch = onOpenSearch,
                        onOpenQueue = onOpenQueue,
                        onOpenDownloads = onOpenDownloads,
                        onOpenSettings = onOpenSettings,
                        hasNewVersion = hasNewVersion,
                    )
                },
            )
        },
        bottomBar = {
            // The tabs are the floor of the screen, where every other media app puts them,
            // and whatever the shell draws above them is the shell's business. Handing the
            // tab bar out rather than composing the shell's bar in here is what keeps one
            // mini player for the whole app: see the [bottomBar] parameter.
            bottomBar {
                NavigationBar {
                    HomeTab.entries.forEach { entry ->
                        NavigationBarItem(
                            selected = tab == entry,
                            onClick = { chosen = entry },
                            icon = { Icon(entry.icon, contentDescription = null) },
                            label = { Text(entry.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        when (tab) {
            null -> Unit

            HomeTab.HOME -> Box(Modifier.fillMaxSize()) {
                // The same gesture and the same sync as the Library tab. Home is read from
                // the same mirror, so a pull here was the one place it did nothing.
                PullToRefreshBox(
                    isRefreshing = libraryState.isPulling,
                    onRefresh = libraryViewModel::pullToRefresh,
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) {
                    HomeTabContent(
                        state = state,
                        playingNow = playingNow,
                        coverUrlFor = { viewModel.coverUrl(it) },
                        onOpenItem = onOpenItem,
                        onOpenEpisode = onOpenEpisode,
                        onPlay = onPlay,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onOpenShelf = { kind ->
                            // "See all" lands on the shelf's kind of thing and nothing else:
                            // an old search would narrow it without saying so, and an old
                            // scroll position would start it in the middle. A shelf holds
                            // items, so a podcast library shows its grid and not its
                            // episode list.
                            libraryViewModel.onQueryChange("")
                            libraryViewModel.setShowsPodcastGrid(true)
                            libraryViewModel.setFilter(kind.libraryFilter())
                            kind.librarySort()?.let(libraryViewModel::setSort)
                            scope.launch { libraryGridState.scrollToItem(0) }
                            chosen = HomeTab.LIBRARY
                        },
                        listState = homeListState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                StatusStrip(
                    status = libraryState.statusLine(),
                    onDismiss = libraryViewModel::dismissStatus,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = padding.calculateTopPadding()),
                )
            }

            HomeTab.LIBRARY -> LibraryScreen(
                onOpenItem = onOpenItem,
                onBrowse = onBrowse,
                onOpenCollections = onOpenCollections,
                onOpenEpisode = onOpenEpisode,
                onPlay = { itemId, episodeId -> onPlay(itemId, episodeId) },
                modifier = Modifier.fillMaxSize().padding(padding),
                viewModel = libraryViewModel,
                gridState = libraryGridState,
            )
        }
    }
}

/**
 * The one thing worth saying right now, of everything the library screen tracks.
 *
 * Ordered by what a person needs first. A failure outranks a confirmation, because a batch
 * action that succeeded and a sync that then failed is a screen where the failure is the
 * news. A confirmation outranks work in progress, because it is the reply to something just
 * pressed and the sync will still be running a moment later to say so.
 */
internal fun LibraryUiState.statusLine(): Status? = when {
    error != null -> Status.Problem(error)
    message != null -> Status.Done(message)
    isSyncing -> Status.Working(syncNote?.text ?: "Syncing", syncNote?.fraction)
    else -> null
}

/** The stored preference names one of the two tabs; this is that name, as a tab. */
private fun StartTab.toHomeTab(): HomeTab = when (this) {
    StartTab.HOME -> HomeTab.HOME
    StartTab.LIBRARY -> HomeTab.LIBRARY
}

/**
 * The Library filter nearest to what a shelf is a preview of.
 *
 * The grid cannot ask every question a shelf asks — it has no filter for "next in a
 * series you started" or "short enough for a sitting" — so each shelf maps to the
 * filter that *contains* it: a superset, never a different answer. The jump means
 * "show me more of this", and more of it is exactly what a superset shows. Note also
 * that shelves set to span every library land in a grid scoped to the selected one,
 * which is the grid's standing rule rather than something the jump changes.
 */
internal fun ShelfKind.libraryFilter(): ListFilter = when (this) {
    ShelfKind.CONTINUE, ShelfKind.ALMOST_FINISHED, ShelfKind.PICK_IT_BACK_UP -> ListFilter.IN_PROGRESS
    ShelfKind.RECENTLY_ADDED -> ListFilter.ALL
    ShelfKind.DOWNLOADED -> ListFilter.DOWNLOADED
    ShelfKind.NEXT_IN_SERIES, ShelfKind.SHORT_LISTENS -> ListFilter.UNPLAYED
}

/**
 * The Library sort that a shelf needs to be recognised there, or null to keep the current one.
 *
 * "Recently added" is an order and not a filter, so without its sort "See all" is only the
 * whole library. The other shelves are filters, and the sort is the listener's own choice.
 */
internal fun ShelfKind.librarySort(): ItemSort? = when (this) {
    ShelfKind.RECENTLY_ADDED -> ItemSort.ADDED
    ShelfKind.CONTINUE,
    ShelfKind.NEXT_IN_SERIES,
    ShelfKind.ALMOST_FINISHED,
    ShelfKind.DOWNLOADED,
    ShelfKind.PICK_IT_BACK_UP,
    ShelfKind.SHORT_LISTENS,
    -> null
}

/**
 * The shelves, and the one thing most likely to be wanted.
 *
 * Resuming is the commonest thing anyone does here and used to cost four steps — open,
 * find, scroll, tap, play — so the most recently played item gets the top of the screen
 * and a play button of its own.
 */
@Composable
private fun HomeTabContent(
    state: HomeUiState,
    playingNow: PlayingNow?,
    coverUrlFor: (String) -> String?,
    onOpenItem: (String) -> Unit,
    onOpenEpisode: (itemId: String, episodeId: String) -> Unit,
    onPlay: (itemId: String, episodeId: String?) -> Unit,
    onTogglePlayPause: () -> Unit,
    onOpenShelf: (ShelfKind) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    // A tap on a card opens a page and never starts audio, whatever the card is and however
    // far in the listener is. The same tap used to play one card and open the next, and
    // nobody could tell which. The episode id comes from the card, so an episode opens its
    // own page and not the show.
    val onOpenCard: (ShelfCard) -> Unit = { card ->
        val episodeId = card.episodeId
        if (episodeId != null) onOpenEpisode(card.itemId, episodeId) else onOpenItem(card.itemId)
    }

    // The one place on Home that starts audio, and only a play button calls it. A card that
    // is already loaded gets the transport; anything else gets a start. A start sent to what
    // is already playing would resolve the session again and buffer from the resume point.
    val onPlayPauseCard: (ShelfCard) -> Unit = { card ->
        if (playingNow?.isLoaded(card) == true) onTogglePlayPause() else onPlay(card.itemId, card.episodeId)
    }

    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        state.continueCard?.let { card ->
            item {
                // Whether this card is the thing in the player is a question about the
                // pair, not about the item: several episodes of one show can be on this
                // shelf at once, and matching on the item alone would have all of them
                // claiming to be playing together.
                val loaded = playingNow?.takeIf { it.isLoaded(card) }
                ContinueCard(
                    card = card,
                    coverUrl = coverUrlFor(card.itemId),
                    isPlaying = loaded?.isPlaying == true,
                    onOpen = { onOpenCard(card) },
                    onPlayPause = { onPlayPauseCard(card) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        if (state.shelvesSpanEverything) {
            // Said out loud rather than left to be inferred. Shelves that quietly ignored
            // the library picker were the original complaint, and a silent answer either
            // way is the part that made it a bug rather than a preference.
            item {
                Text(
                    "Shelves are showing every library.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        items(state.shelves, key = { it.kind.name }) { shelf ->
            ShelfRowView(
                modifier = Modifier.animateItem(),
                title = shelf.kind.label,
                cards = shelf.cards,
                coverUrlFor = coverUrlFor,
                onOpenCard = onOpenCard,
                onPlayPauseCard = onPlayPauseCard,
                onMore = { onOpenShelf(shelf.kind) },
                hasMore = shelf.hasMore,
                playingNow = playingNow,
                showNarrator = shelf.kind == ShelfKind.CONTINUE,
            )
        }

        // Not before the shelves have answered: the first frame is empty because nothing has
        // been read yet, and saying "nothing to pick up" then is a false claim.
        if (state.loaded && state.continueCard == null && state.shelves.isEmpty()) {
            item {
                Text(
                    // Two different emptinesses, and pointing at the Library tab is only
                    // useful for one of them. A minute after signing in that tab is empty
                    // too, and sending somebody to it makes the app look broken at the one
                    // moment they have nothing else to judge it by.
                    if (state.libraryHasArrived) {
                        "Nothing to pick up yet. The Library tab has everything on the server."
                    } else {
                        "Getting your library from the server. This happens once — " +
                            "what you have listened to will show up here."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/**
 * The way back into whatever was last playing, with a play button of its own.
 *
 * Deliberately larger than a shelf card and above the shelves: it is a single thing rather
 * than a list because the answer to "where was I" is singular, and anything that makes
 * the reader choose between candidates has already lost the argument. For a podcast that
 * thing is an episode, so the episode is the title and the show is the line under it.
 *
 * [isPlaying] means "this card is what the player has loaded, and it is running" — the
 * caller decides that, because deciding it needs the episode id as well as the item id.
 * The button is the only part that plays or pauses. A tap anywhere else is [onOpen], which
 * opens the page of the episode or the book, whether or not it is already playing.
 */
@Composable
internal fun ContinueCard(
    card: ShelfCard,
    coverUrl: String?,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val slot = CONTINUE_SLOT.takeIf { card.episodeId == null }
    val departs = rememberCoverDeparture(slot, card.itemId)
    val open = {
        departs()
        onOpen()
    }
    Card(modifier = modifier.fillMaxWidth().clickable(onClickLabel = "open", onClick = open)) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverImage(
                url = coverUrl,
                seed = card.itemId,
                kind = card.row.item.coverKind,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(88.dp).coverLeaves(slot, card.itemId),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Continue listening",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    card.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                card.secondary?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                card.narrator?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { card.progressFraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    // Nothing reaches this card unless it is part-heard, so the dash is for
                    // the one case left: a mirror with no duration to subtract from. "0s
                    // left" there would read as a book about to finish.
                    card.remainingSec.takeIf { it > 0 }
                        ?.let { "${formatLengthCompact(it)} left" } ?: "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(56.dp)) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription =
                        if (isPlaying) "Pause ${card.title}" else "Resume ${card.title}",
                )
            }
        }
    }
}

/** Where the cover of the [ContinueCard] travels from. The same book is on the first shelf too. */
private const val CONTINUE_SLOT = "continue-card"
