package io.github.lightheaded.lugu.feature.library

import android.util.Base64
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.db.BrowseGroup
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.model.GroupSort
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.Library
import io.github.lightheaded.lugu.core.model.ListControls
import io.github.lightheaded.lugu.core.model.ListFacts
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.core.sync.LibraryPrefs
import io.github.lightheaded.lugu.core.sync.LibraryRepository
import io.github.lightheaded.lugu.core.sync.CollectionRepository
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.QueueRepository
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.defaultGroupSort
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

data class BrowseUiState(
    val kind: BrowseKind = BrowseKind.AUTHORS,
    /** Groups after the search box has been applied — exactly what the screen draws. */
    val groups: List<BrowseGroup> = emptyList(),
    /**
     * How many groups the library holds before the search box.
     *
     * Kept so the empty screen can tell the two emptinesses apart: a library that has no
     * series at all needs different words from a search that matched none of them.
     */
    val totalGroups: Int = 0,
    val query: String = "",
    val sort: GroupSort = GroupSort.NAME,
    /** What the library holds, so a count can say "12 books" or "12 podcasts" honestly. */
    val mediaType: MediaType = MediaType.BOOK,
    /**
     * False until the mirror has answered, so the first frame does not claim the library
     * has no authors. The initial value of the state is not an answer.
     */
    val loaded: Boolean = false,
)

/**
 * The authors, series or narrators of the library in view.
 *
 * One view model for all three because they differ only in which column the mirror is
 * grouped on; three of these would be the same code with a different query in it, and the
 * screen would still have to choose between them from the same nav argument.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BrowseViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    authRepository: AuthRepository,
    private val libraryRepository: LibraryRepository,
    private val libraryPrefs: LibraryPrefs,
) : ViewModel() {

    private val kind: BrowseKind = BrowseKind.fromId(savedStateHandle["kind"])

    // Not persisted, unlike the sort: a search is a question about right now, and a box
    // still holding last week's word looks like a broken list.
    private val query = MutableStateFlow("")

    /**
     * The search box's own text, straight from the source. [state] is built off the main
     * thread, and a text field fed from an async copy drops keystrokes.
     */
    internal val queryText: StateFlow<String> = query

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val selectedLibraryId: Flow<String?> = libraryPrefs.settings.map { it.selectedLibraryId }

    /**
     * Scoped to the library the picker is on, so this list answers the same question the
     * grid does. A null id means nothing has been chosen yet — on that one frame the
     * repository spans every library, which is a fuller answer rather than a wrong one.
     */
    // Null while no account is known yet: that is "not asked", not "none".
    private val groups: Flow<List<BrowseGroup>?> =
        combine(account, selectedLibraryId) { current, libraryId -> current to libraryId }
            .flatMapLatest { (current, libraryId) ->
                if (current == null) {
                    flowOf(null)
                } else {
                    libraryRepository.observeGroups(current, kind, libraryId)
                }
            }

    private val selectedLibrary: Flow<Library?> = combine(
        account.flatMapLatest { current ->
            if (current == null) flowOf(emptyList()) else libraryRepository.observeLibraries(current)
        },
        selectedLibraryId,
    ) { libraries, id ->
        libraries.firstOrNull { it.id == id } ?: libraries.firstOrNull()
    }

    val state: StateFlow<BrowseUiState> =
        combine(groups, query, selectedLibrary, libraryPrefs.settings) { answer, text, library, settings ->
            val all = answer.orEmpty()
            val sort = settings.groupListSort(kind)
            BrowseUiState(
                kind = kind,
                // Sorted here rather than left to the query's alphabetical ordering: a
                // series called "Riverton 10" belongs after "Riverton 2", and SQLite's
                // collation cannot know that.
                groups = ListControls.sortGroups(
                    all.filter { ListControls.matches(ListFacts(title = it.name), text) },
                    sort,
                    name = { it.name },
                    count = { it.itemCount },
                ),
                totalGroups = all.size,
                query = text,
                sort = sort,
                mediaType = library?.mediaType ?: MediaType.BOOK,
                loaded = answer != null,
            )
        }
            // Several hundred names, re-sorted on each keystroke: not the main thread's work.
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowseUiState(kind = kind))

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(sort: GroupSort) {
        viewModelScope.launch { libraryPrefs.setGroupListSort(kind, sort) }
    }
}

data class BrowseGroupUiState(
    val kind: BrowseKind = BrowseKind.AUTHORS,
    val name: String = "",
    /** Rows after the search, the filter and the sort — exactly what the screen draws. */
    val rows: List<LibraryRow> = emptyList(),
    /** How many items the page holds before the search and the filter. */
    val total: Int = 0,
    val query: String = "",
    val sort: ItemSort = defaultGroupSort(kind),
    val filter: ListFilter = ListFilter.ALL,
    /**
     * Whether the page holds a book. A podcast author's page holds podcasts only, and a
     * podcast is in no series, so that page has no series order to offer.
     */
    val hasBooks: Boolean = true,
    /** On a series page, what tells two books with the same number apart. See [sameBookHints]. */
    val hints: Map<String, String> = emptyMap(),
    /** False only until the first emission, so an empty page does not flash "nothing here". */
    val loaded: Boolean = false,
    /** The picked rows that are on screen. */
    val selection: Selection = Selection(),
) {
    val selected: List<LibraryRow> get() = rows.filter { it.item.id in selection.ids }
}

/**
 * Everything by one author, in one series, or read by one narrator.
 *
 * The page opens in series order (see [defaultGroupSort]), which is the order the
 * repository already sends. The reader can pick any other order and a filter, and each kind
 * of page remembers its own choice in [LibraryPrefs].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BrowseGroupViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val libraryRepository: LibraryRepository,
    private val progressRepository: ProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val queueRepository: QueueRepository,
    private val collectionRepository: CollectionRepository,
    private val libraryPrefs: LibraryPrefs,
    playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    private val kind: BrowseKind = BrowseKind.fromId(savedStateHandle["kind"])

    /**
     * The route carries the name as URL-safe base64, not as percent-encoded text.
     *
     * A series called "Who?" or an author with a slash in their name has to survive being
     * a path segment, and percent-encoding leaves the question of who decodes it: Navigation
     * decodes path arguments itself, on some versions, so decoding again here would mangle
     * any name containing a literal percent sign. Base64 has no character Navigation treats
     * as special, so there is exactly one decode and it is this one.
     */
    private val name: String =
        Base64.decode(checkNotNull<String>(savedStateHandle["name"]), Base64.URL_SAFE)
            .toString(Charsets.UTF_8)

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

    /** The page's rows as the repository sends them, in series order. Null until known. */
    private val mirrored: Flow<GroupRows?> = account
        .flatMapLatest { current ->
            if (current == null) {
                flowOf(null)
            } else {
                combine(
                    libraryRepository.observeGroupItems(current, kind, name),
                    progressRepository.observeAll(current),
                    downloadRepository.observeAll(current),
                    if (kind == BrowseKind.SERIES) {
                        libraryRepository.observeAbridgedInSeries(current, name)
                    } else {
                        flowOf(emptySet())
                    },
                ) { items, progress, downloads, abridged ->
                    val byItem = ItemProgress.byItem(progress)
                    val lastPlayed = ItemProgress.lastPlayedByItem(progress)
                    val downloaded = ItemProgress.downloadedItemIds(downloads)
                    GroupRows(
                        rows = items.map { LibraryRow(it, byItem[it.id], isDownloaded = it.id in downloaded) },
                        lastPlayed = lastPlayed,
                        abridged = abridged,
                    )
                }
            }
        }

    val state: StateFlow<BrowseGroupUiState> =
        combine(mirrored, query, libraryPrefs.settings, batch.selection) { answer, search, settings, picked ->
            val all = answer?.rows.orEmpty()
            val lastPlayed = answer?.lastPlayed.orEmpty()
            // Before the answer, assume books, so the chip does not flicker to "Title".
            val hasBooks = answer == null || all.any { it.item.mediaType == MediaType.BOOK }
            val sort = effectiveGroupSort(settings.groupSort(kind), hasBooks)
            val filter = settings.groupFilter(kind)
            val rows = shapeItemGroup(all, sort, filter, search) { index, row ->
                groupPageFacts(kind, name, index, row, lastPlayed[row.item.id] ?: 0L)
            }
            BrowseGroupUiState(
                kind = kind,
                name = name,
                rows = rows,
                selection = picked.retaining(rows.map { it.item.id }),
                total = all.size,
                query = search,
                sort = sort,
                filter = filter,
                hasBooks = hasBooks,
                hints = if (kind == BrowseKind.SERIES) {
                    sameBookHints(all, name, answer?.abridged.orEmpty())
                } else {
                    emptyMap()
                },
                loaded = answer != null,
            )
        }
            // Every progress write re-shapes the page, so the work stays off the main thread.
            .flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                BrowseGroupUiState(kind = kind, name = name),
            )

    /** The collections that can take the picked books. */
    internal val collections: StateFlow<List<CollectionChoice>> =
        batch.collectionsOf(account, state.map { collectionLibraryOf(it.selected) })
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(sort: ItemSort) {
        viewModelScope.launch { libraryPrefs.setGroupSort(kind, sort) }
    }

    fun setFilter(filter: ListFilter) {
        viewModelScope.launch { libraryPrefs.setGroupFilter(kind, filter) }
    }

    /** Plain server URLs; the shared OkHttp interceptor attaches auth for Coil. */
    fun coverUrl(itemId: String, width: Int = 400): String? =
        account.value?.let { "${it.baseUrl}/api/items/$itemId/cover?width=$width" }

    init {
        viewModelScope.launch { batch.endOffersAfter(noticeMillisOf(playbackPrefs)) }
    }

    override fun onCleared() = batch.settleOnClose()
}
