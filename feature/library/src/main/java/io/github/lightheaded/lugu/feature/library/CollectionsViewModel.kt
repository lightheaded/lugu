package io.github.lightheaded.lugu.feature.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.db.CollectionSummary
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.model.GroupSort
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListControls
import io.github.lightheaded.lugu.core.model.ListFacts
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.CollectionRepository
import io.github.lightheaded.lugu.core.sync.LibraryPrefs
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.QueueRepository
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import java.util.Locale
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

data class CollectionsUiState(
    /** Collections after the search box has been applied — exactly what the screen draws. */
    val collections: List<CollectionSummary> = emptyList(),
    /**
     * How many the library holds before the search box.
     *
     * Both emptinesses need different words, and it is also what decides whether the search
     * box is offered at all — see [searchEarnsItsPlace].
     */
    val total: Int = 0,
    val query: String = "",
    val sort: GroupSort = GroupSort.NAME,
    val isSyncing: Boolean = false,
    /** Why the list may be out of date; the list itself renders from Room regardless. */
    val error: String? = null,
)

/**
 * The collections of the library in view.
 *
 * Scoped to the library the picker is on, exactly like the author and series pages, so that
 * every way into a library answers the same question. Reads come from Room, and the pull
 * from the server is a background refresh of what is already on screen rather than the
 * thing that makes it appear.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CollectionsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val collectionRepository: CollectionRepository,
    private val libraryPrefs: LibraryPrefs,
) : ViewModel() {

    // Not persisted, unlike the sort: a search is a question about right now, and a box
    // still holding last week's word looks like a broken list.
    private val query = MutableStateFlow("")

    /**
     * The search box's own text, straight from the source. [state] is built off the main
     * thread, and a text field fed from an async copy drops keystrokes.
     */
    internal val queryText: StateFlow<String> = query

    private val syncing = MutableStateFlow(false)

    private val error = MutableStateFlow<String?>(null)

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val selectedLibraryId: Flow<String?> = libraryPrefs.settings.map { it.selectedLibraryId }

    private val collections: Flow<List<CollectionSummary>> =
        combine(account, selectedLibraryId) { current, libraryId -> current to libraryId }
            .flatMapLatest { (current, libraryId) ->
                if (current == null) {
                    flowOf(emptyList())
                } else {
                    collectionRepository.observeCollections(current, libraryId)
                }
            }

    val state: StateFlow<CollectionsUiState> =
        combine(
            collections,
            query,
            syncing,
            error,
            libraryPrefs.settings.map { it.collectionListSort },
        ) { all, text, isSyncing, failure, sort ->
            CollectionsUiState(
                // Sorted here rather than left to SQLite's collation, so that a collection
                // called "Winter 10" lands after "Winter 2" the way a reader expects.
                collections = ListControls.sortGroups(
                    all.filter { ListControls.matches(ListFacts(title = it.name), text) },
                    sort,
                    name = { it.name },
                    count = { it.itemCount },
                ),
                total = all.size,
                query = text,
                sort = sort,
                isSyncing = isSyncing,
                error = failure,
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CollectionsUiState())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(sort: GroupSort) {
        viewModelScope.launch { libraryPrefs.setCollectionListSort(sort) }
    }

    /**
     * Re-mirrors the collections of every library.
     *
     * Nothing on screen waits for it: the list is already rendering from Room, so a failure
     * here is a line of text rather than an empty page. [force] is what the refresh button
     * passes — the repository declines a pass it has just made, and somebody who has pressed
     * the button is entitled to say they meant it.
     */
    fun refresh(force: Boolean = false) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            syncing.value = true
            error.value = null
            collectionRepository.sync(current, force)
                .onFailure { error.value = syncFailureText(it, "Could not reach the server") }
            syncing.value = false
        }
    }

    /** Dismisses a failure that has been read; the list itself was never affected by it. */
    fun dismissError() {
        error.value = null
    }

    init {
        refresh()
    }
}

data class CollectionUiState(
    val name: String = "",
    /** Rows after the search, the filter and the sort — exactly what the screen draws. */
    val rows: List<LibraryRow> = emptyList(),
    /** How many items the collection holds before the search and the filter. */
    val total: Int = 0,
    val query: String = "",
    val sort: ItemSort = ItemSort.ARRANGED,
    val filter: ListFilter = ListFilter.ALL,
    /** False only until the first emission, so an empty page does not flash "nothing here". */
    val loaded: Boolean = false,
    /** The picked rows that are on screen. */
    val selection: Selection = Selection(),
) {
    val selected: List<LibraryRow> get() = rows.filter { it.item.id in selection.ids }
}

/**
 * One collection, and the items in it.
 *
 * The page opens in the collection's own order, which somebody arranged by hand: that order
 * is the whole difference between a collection and a search. The other orders and the
 * filters are views of it, kept on the phone. None of them is saved back to the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CollectionViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val collectionRepository: CollectionRepository,
    progressRepository: ProgressRepository,
    downloadRepository: DownloadRepository,
    queueRepository: QueueRepository,
    private val libraryPrefs: LibraryPrefs,
    playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    private val collectionId: String = checkNotNull(savedStateHandle["collectionId"])

    // Not persisted, unlike the sort and the filter: a search is a question about right now.
    private val query = MutableStateFlow("")

    /**
     * The search box's own text, straight from the source. [state] is built off the main
     * thread, and a text field fed from an async copy drops keystrokes.
     */
    internal val queryText: StateFlow<String> = query

    /** The page's selection and its actions, the same as in the Library grid. */
    internal val batch = ItemBatch(
        viewModelScope,
        authRepository,
        progressRepository,
        downloadRepository,
        queueRepository,
        collectionRepository,
        chosenRows = { state.value.selected },
    )

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The collection's name and rows in its own order. Null until the mirror answered. */
    private val mirrored: Flow<Pair<String, GroupRows>?> = account
        .flatMapLatest { current ->
            if (current == null) {
                flowOf(null)
            } else {
                combine(
                    collectionRepository.observeItems(current, collectionId),
                    progressRepository.observeAll(current),
                    // The name comes from the same mirrored list the previous screen drew,
                    // so a rename made on the server reaches the title bar on the next sync
                    // without a fetch of its own.
                    collectionRepository.observeCollections(current),
                    downloadRepository.observeAll(current),
                ) { items, progress, collections, downloads ->
                    val byItem = ItemProgress.byItem(progress)
                    val downloaded = ItemProgress.downloadedItemIds(downloads)
                    collections.firstOrNull { it.id == collectionId }?.name.orEmpty() to GroupRows(
                        rows = items.map { LibraryRow(it, byItem[it.id], isDownloaded = it.id in downloaded) },
                        lastPlayed = ItemProgress.lastPlayedByItem(progress),
                    )
                }
            }
        }

    val state: StateFlow<CollectionUiState> =
        combine(mirrored, query, libraryPrefs.settings, batch.selection) { answer, search, settings, picked ->
            val all = answer?.second?.rows.orEmpty()
            val lastPlayed = answer?.second?.lastPlayed.orEmpty()
            val rows = shapeItemGroup(all, settings.collectionSort, settings.collectionFilter, search) { index, row ->
                row.facts(isDownloaded = row.isDownloaded, lastPlayedAtMs = lastPlayed[row.item.id] ?: 0L)
                    .copy(position = index)
            }
            CollectionUiState(
                name = answer?.first.orEmpty(),
                rows = rows,
                selection = picked.retaining(rows.map { it.item.id }),
                total = all.size,
                query = search,
                sort = settings.collectionSort,
                filter = settings.collectionFilter,
                loaded = answer != null,
            )
        }
            // Every progress write re-shapes the page, so the work stays off the main thread.
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CollectionUiState())

    /** The collections that can take the picked books. */
    internal val collections: StateFlow<List<CollectionChoice>> =
        batch.collectionsOf(account, state.map { collectionLibraryOf(it.selected) })
            // Every picked book is in this one already.
            .map { choices -> choices.filter { it.id != collectionId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(sort: ItemSort) {
        viewModelScope.launch { libraryPrefs.setCollectionSort(sort) }
    }

    fun setFilter(filter: ListFilter) {
        viewModelScope.launch { libraryPrefs.setCollectionFilter(filter) }
    }

    /** Plain server URLs; the shared OkHttp interceptor attaches auth for Coil. */
    fun coverUrl(itemId: String, width: Int = 400): String? =
        account.value?.let { "${it.baseUrl}/api/items/$itemId/cover?width=$width" }

    override fun onCleared() = batch.settleOnClose()

    init {
        viewModelScope.launch { batch.endOffersAfter(noticeMillisOf(playbackPrefs)) }
        // Opening a collection is the moment its membership matters most, and it is the one
        // list in the app somebody else can have changed since the last sync. Just this one
        // is pulled, not the whole set: the single-collection endpoint is a fraction of the
        // size, and it is the one that respects what this reader is allowed to see.
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            collectionRepository.refresh(current, collectionId)
        }
    }
}

/**
 * "12 books", "1 book", or "Empty".
 *
 * A count is what makes a list of collections usable — it separates one worth opening from
 * one somebody started and abandoned — and an empty collection is worth naming outright
 * rather than reporting as "0 books", which reads as a failure to load.
 *
 * The noun is fixed rather than following the library's media type because the server keeps
 * collections for book libraries only; a collection of podcasts is not a thing that exists.
 */
internal fun collectionCountLine(count: Int): String = when {
    count <= 0 -> "Empty"
    count == 1 -> "1 book"
    else -> "%,d books".format(Locale.UK, count)
}

/**
 * Why the list is empty, told apart.
 *
 * A server with no collections on it and a search that matched none of them look identical
 * on screen, and the fix for each is the opposite of the fix for the other. The first case
 * also has to say where collections come from: this app can add a book to one but cannot
 * make one, so somebody looking at an empty page needs to be told where to go.
 */
internal fun emptyCollectionsLine(total: Int, query: String): String = when {
    total == 0 -> "No collections in this library yet. They are made on the server, and " +
        "appear here once they exist."
    query.isBlank() -> "Nothing to show."
    else -> "No collections match that."
}

/**
 * Whether a search box is worth the room it takes.
 *
 * Most libraries have a handful of collections, and a box above four rows is furniture: it
 * costs a line of the screen and answers a question nobody was going to ask. Measured
 * against the unfiltered total so that typing can never make the box disappear underneath
 * the fingers holding it.
 */
internal fun searchEarnsItsPlace(total: Int): Boolean = total > SEARCH_EARNS_ITS_PLACE

/** About a screenful. Past this, finding one by eye stops being quicker than typing. */
private const val SEARCH_EARNS_ITS_PLACE = 8
