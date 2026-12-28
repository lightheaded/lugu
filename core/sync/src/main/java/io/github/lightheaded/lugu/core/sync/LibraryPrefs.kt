package io.github.lightheaded.lugu.core.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.GroupSort
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.libraryPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "lugu_library")

/**
 * How the library is shaped for this listener.
 *
 * [hiddenMediaTypes] is the honest answer to "why am I seeing this": someone who keeps no
 * podcasts, or keeps them and does not want them here, should not have to explain the
 * tab away — it should not exist. Hiding is by media *type* rather than by library,
 * because that is how people describe it, and because a server can hold several libraries
 * of the same kind.
 *
 * The sort and filter are remembered rather than reset on every visit. A list someone has
 * ordered by length is a decision, and making them take it again on each return is the
 * sort of small friction that adds up to not using the feature.
 */
/** Which of the two tabs opens when lugu does. */
enum class StartTab(val id: String, val label: String) {
    HOME("home", "Home"),
    LIBRARY("library", "Library"),
    ;

    companion object {
        fun fromId(id: String?): StartTab = entries.firstOrNull { it.id == id } ?: HOME
    }
}

data class LibrarySettings(
    val hiddenMediaTypes: Set<MediaType> = emptySet(),
    val startTab: StartTab = StartTab.HOME,
    /**
     * The order shelves appear in, and which of them appear at all.
     *
     * Stored as a list of names rather than as positions, so a shelf added in a later
     * version simply is not in the stored list. Such a shelf goes in after the shelf it is
     * declared after, see [withUnplacedShelves]. Empty means the declared order. Anything in
     * [hiddenShelves] is not shown at all.
     *
     * Worth the storage because the alternative is scrolling past five rows to reach the
     * one you always want, every session (upstream app#743).
     */
    val shelfOrder: List<String> = emptyList(),
    val hiddenShelves: Set<String> = emptySet(),
    /**
     * The library in view.
     *
     * Kept here rather than in a view model because two screens depend on it — the browse
     * grid it filters, and the shelves it scopes. Holding it in one of them and pushing it
     * to the other leaves a frame where the two disagree, which is visible as shelves that
     * briefly span every library before settling.
     */
    val selectedLibraryId: String? = null,
    /**
     * Whether the computed shelves follow the library picker.
     *
     * On by default, because a picker that visibly filters half a screen and silently
     * ignores the other half reads as broken. Off is a real preference — "continue
     * listening" arguably spans everything someone is part-way through — so it is a
     * switch rather than a hardcoded answer.
     */
    val shelvesFollowLibrary: Boolean = true,
    /** The grid's ordering in a book library. */
    val itemSort: ItemSort = ItemSort.TITLE,
    /**
     * The grid's ordering in a podcast library, kept apart from [itemSort].
     *
     * One key for both used to mean that a sort chosen among the books also re-ordered the
     * podcasts. The two want different orders: "Latest episode" means nothing for a book,
     * and is the order a feed reader expects for podcasts.
     */
    val podcastSort: ItemSort = ItemSort.TITLE,
    val itemFilter: ListFilter = ListFilter.ALL,
    /**
     * The episodes view's own ordering and filter, kept apart from each podcast's. Those are
     * not here, because there is a pair for each show: see [LibraryPrefs.observeEpisodeList].
     *
     * Somebody who works through one show oldest-first does not want the episodes of every
     * show listed oldest-first too.
     */
    val allEpisodesSort: EpisodeSort = EpisodeSort.NEWEST,
    val allEpisodesFilter: ListFilter = ListFilter.ALL,
    /**
     * The downloads screen's own ordering, kept apart from the grid's.
     *
     * Its own keys rather than a share of [itemSort] and [itemFilter], because that screen
     * sorts over bytes and download times that the library's ordering knows nothing about
     * — and because borrowing them would mean re-ordering the grid by visiting Downloads.
     */
    val downloadSort: ItemSort = ItemSort.ADDED,
    val downloadFilter: ListFilter = ListFilter.ALL,
    /**
     * The ordering and the filter of the pages of one author, one series and one narrator.
     *
     * One pair for each kind of page, shared by every page of that kind: somebody who reads
     * an author's books by length wants the next author's books by length too, and does not
     * want a series page to change because of it. A kind with nothing stored reads
     * [defaultGroupSort].
     */
    val groupSorts: Map<BrowseKind, ItemSort> = emptyMap(),
    val groupFilters: Map<BrowseKind, ListFilter> = emptyMap(),
    /** The ordering of the list of all authors, all series or all narrators. */
    val groupListSorts: Map<BrowseKind, GroupSort> = emptyMap(),
    /** One collection's ordering. The collection's own order until somebody picks another. */
    val collectionSort: ItemSort = ItemSort.ARRANGED,
    val collectionFilter: ListFilter = ListFilter.ALL,
    /** The ordering of the list of collections. */
    val collectionListSort: GroupSort = GroupSort.NAME,
) {
    fun groupSort(kind: BrowseKind): ItemSort = groupSorts[kind] ?: defaultGroupSort(kind)

    fun groupFilter(kind: BrowseKind): ListFilter = groupFilters[kind] ?: ListFilter.ALL

    fun groupListSort(kind: BrowseKind): GroupSort = groupListSorts[kind] ?: GroupSort.NAME

    fun isVisible(mediaType: MediaType): Boolean = mediaType !in hiddenMediaTypes

    /**
     * Applies the stored order and the hidden set to shelves as declared.
     *
     * A shelf that the stored list has never heard of goes in after its nearest declared
     * predecessor, or first if it has none. At the end of the list, a shelf added in a later
     * version is one that nobody who arranged their shelves ever finds.
     *
     * The places are given out before the hidden shelves are taken away. A hidden shelf thus
     * keeps its place, and a switch of one shelf never moves another.
     */
    fun <T> arrangeShelves(declared: List<T>, nameOf: (T) -> String): List<T> {
        val order = withUnplacedShelves(shelfOrder, declared.map(nameOf))
        return declared
            .filter { nameOf(it) !in hiddenShelves }
            .sortedBy { order.indexOf(nameOf(it)) }
    }
}

/**
 * The [stored] shelf order with each shelf of [declared] that it does not name put in.
 *
 * An unplaced shelf goes in directly after the shelf declared before it, or first if it is
 * the first one declared. The walk is in declared order, so that shelf always has a place
 * by then. Stored names that are no longer declared stay where they are and do no harm.
 */
internal fun withUnplacedShelves(stored: List<String>, declared: List<String>): List<String> {
    val order = stored.toMutableList()
    declared.forEachIndexed { index, name ->
        if (name !in order) {
            order.add(if (index == 0) 0 else order.indexOf(declared[index - 1]) + 1, name)
        }
    }
    return order
}

/**
 * What a page of one author, series or narrator is in before somebody picks an order.
 *
 * Series order on all three. On a series page it is the reading order, which is the reason
 * the page exists. On an author's page it keeps each series together and in sequence, and
 * puts the books in no series after them by title. A publication year would be the other
 * candidate, and lugu does not keep one. A narrator's page is the same kind of shelf as an
 * author's, so it starts the same way.
 */
fun defaultGroupSort(kind: BrowseKind): ItemSort = when (kind) {
    BrowseKind.AUTHORS, BrowseKind.SERIES, BrowseKind.NARRATORS -> ItemSort.SERIES
}

/**
 * The grid's ordering for a podcast library, from the stored keys.
 *
 * Before the podcast key existed, one key held the choice for every library. A phone that
 * stored a sort there, "Latest episode" included, finds it again in its podcast library.
 * Once the podcast key is written, it wins.
 */
internal fun storedPodcastSort(own: String?, shared: String?): ItemSort = ItemSort.fromId(own ?: shared)

/** How one podcast's page orders and filters its episodes. */
data class EpisodeListChoice(
    val sort: EpisodeSort = EpisodeSort.NEWEST,
    val filter: ListFilter = ListFilter.ALL,
)

/**
 * One podcast's sort and filter, keyed on the podcast as its trim is.
 *
 * Every show used to share one pair, so a filter left on one show hid the episodes of the
 * next. The old shared sort is still what a show with no choice of its own starts from. The
 * old shared filter is not read any more.
 */
internal object EpisodeListKeys {
    val SHARED_SORT = stringPreferencesKey("episode_sort")
    val OLD_SHARED_FILTER = stringPreferencesKey("episode_filter")

    fun sort(podcastId: String) = stringPreferencesKey("episode_sort_$podcastId")
    fun filter(podcastId: String) = stringPreferencesKey("episode_filter_$podcastId")
}

internal fun Preferences.episodeListOf(podcastId: String) = EpisodeListChoice(
    sort = EpisodeSort.fromId(this[EpisodeListKeys.sort(podcastId)] ?: this[EpisodeListKeys.SHARED_SORT]),
    filter = ListFilter.fromId(this[EpisodeListKeys.filter(podcastId)]),
)

/** A show set back to the start value keeps no key, so the store holds only real choices. */
internal fun MutablePreferences.putEpisodeSort(podcastId: String, sort: EpisodeSort) {
    val key = EpisodeListKeys.sort(podcastId)
    if (sort == EpisodeSort.fromId(this[EpisodeListKeys.SHARED_SORT])) remove(key) else this[key] = sort.id
}

/** "All" is the start value of every show, so it keeps no key. */
internal fun MutablePreferences.putEpisodeFilter(podcastId: String, filter: ListFilter) {
    remove(EpisodeListKeys.OLD_SHARED_FILTER)
    val key = EpisodeListKeys.filter(podcastId)
    if (filter == ListFilter.ALL) remove(key) else this[key] = filter.id
}

@Singleton
class LibraryPrefs @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store = context.libraryPrefsStore

    val settings: Flow<LibrarySettings> = store.data.map { it.toSettings() }

    suspend fun current(): LibrarySettings = settings.first()

    /**
     * Hiding every type would leave an app with nothing in it, which is not a preference
     * anyone means — so the last visible type stays visible.
     */
    suspend fun setMediaTypeHidden(mediaType: MediaType, hidden: Boolean) {
        val wanted = if (hidden) {
            (current().hiddenMediaTypes + mediaType).takeIf { it.size < MediaType.entries.size }
                ?: return
        } else {
            current().hiddenMediaTypes - mediaType
        }
        store.edit { prefs -> prefs[HIDDEN_TYPES] = wanted.joinToString(",") { it.name } }
    }

    suspend fun setStartTab(tab: StartTab) {
        store.edit { it[START_TAB] = tab.id }
    }

    suspend fun setShelfOrder(order: List<String>) {
        store.edit { prefs -> prefs[SHELF_ORDER] = order.distinct().joinToString(",") }
    }

    suspend fun setShelfHidden(name: String, hidden: Boolean) {
        val wanted = if (hidden) current().hiddenShelves + name else current().hiddenShelves - name
        store.edit { prefs -> prefs[HIDDEN_SHELVES] = wanted.joinToString(",") }
    }

    suspend fun setSelectedLibraryId(libraryId: String?) {
        store.edit { prefs ->
            if (libraryId == null) prefs.remove(SELECTED_LIBRARY) else prefs[SELECTED_LIBRARY] = libraryId
        }
    }

    suspend fun setShelvesFollowLibrary(enabled: Boolean) {
        store.edit { it[SHELVES_FOLLOW_LIBRARY] = enabled }
    }

    suspend fun setItemSort(sort: ItemSort) {
        store.edit { it[ITEM_SORT] = sort.id }
    }

    suspend fun setPodcastSort(sort: ItemSort) {
        store.edit { it[PODCAST_SORT] = sort.id }
    }

    /** Stores [sort] as the grid's ordering for the libraries that hold [mediaType]. */
    suspend fun setItemSortFor(mediaType: MediaType?, sort: ItemSort) {
        if (mediaType == MediaType.PODCAST) setPodcastSort(sort) else setItemSort(sort)
    }

    suspend fun setItemFilter(filter: ListFilter) {
        store.edit { it[ITEM_FILTER] = filter.id }
    }

    /** How [podcastId]'s page shows its episodes: its own choice, or the start value. */
    fun observeEpisodeList(podcastId: String): Flow<EpisodeListChoice> =
        store.data.map { it.episodeListOf(podcastId) }.distinctUntilChanged()

    suspend fun setEpisodeSort(podcastId: String, sort: EpisodeSort) {
        store.edit { it.putEpisodeSort(podcastId, sort) }
    }

    suspend fun setEpisodeFilter(podcastId: String, filter: ListFilter) {
        store.edit { it.putEpisodeFilter(podcastId, filter) }
    }

    suspend fun setAllEpisodesSort(sort: EpisodeSort) {
        store.edit { it[ALL_EPISODES_SORT] = sort.id }
    }

    suspend fun setAllEpisodesFilter(filter: ListFilter) {
        store.edit { it[ALL_EPISODES_FILTER] = filter.id }
    }

    suspend fun setDownloadSort(sort: ItemSort) {
        store.edit { it[DOWNLOAD_SORT] = sort.id }
    }

    suspend fun setDownloadFilter(filter: ListFilter) {
        store.edit { it[DOWNLOAD_FILTER] = filter.id }
    }

    suspend fun setGroupSort(kind: BrowseKind, sort: ItemSort) {
        store.edit { it[groupSortKey(kind)] = sort.id }
    }

    suspend fun setGroupFilter(kind: BrowseKind, filter: ListFilter) {
        store.edit { it[groupFilterKey(kind)] = filter.id }
    }

    suspend fun setGroupListSort(kind: BrowseKind, sort: GroupSort) {
        store.edit { it[groupListSortKey(kind)] = sort.id }
    }

    suspend fun setCollectionSort(sort: ItemSort) {
        store.edit { it[COLLECTION_SORT] = sort.id }
    }

    suspend fun setCollectionFilter(filter: ListFilter) {
        store.edit { it[COLLECTION_FILTER] = filter.id }
    }

    suspend fun setCollectionListSort(sort: GroupSort) {
        store.edit { it[COLLECTION_LIST_SORT] = sort.id }
    }

    private fun Preferences.toSettings(): LibrarySettings = LibrarySettings(
        hiddenMediaTypes = this[HIDDEN_TYPES]?.toMediaTypes() ?: emptySet(),
        selectedLibraryId = this[SELECTED_LIBRARY],
        startTab = StartTab.fromId(this[START_TAB]),
        // Completed here, against every shelf there is. Home arranges only the shelves that
        // have something on them, and Settings arranges and moves all of them. With gaps in
        // the order, the two could give a new shelf two different places.
        shelfOrder = this[SHELF_ORDER]?.toNames().orEmpty().let { stored ->
            if (stored.isEmpty()) stored else withUnplacedShelves(stored, ShelfKind.entries.map { it.name })
        },
        hiddenShelves = this[HIDDEN_SHELVES]?.toNames()?.toSet().orEmpty(),
        shelvesFollowLibrary = this[SHELVES_FOLLOW_LIBRARY] ?: true,
        itemSort = ItemSort.fromId(this[ITEM_SORT]),
        podcastSort = storedPodcastSort(own = this[PODCAST_SORT], shared = this[ITEM_SORT]),
        itemFilter = ListFilter.fromId(this[ITEM_FILTER]),
        allEpisodesSort = EpisodeSort.fromId(this[ALL_EPISODES_SORT]),
        allEpisodesFilter = ListFilter.fromId(this[ALL_EPISODES_FILTER]),
        // Nothing stored means the declared default rather than [ItemSort.fromId]'s, which
        // is the library grid's answer and not this screen's.
        downloadSort = this[DOWNLOAD_SORT]?.let { ItemSort.fromId(it) } ?: ItemSort.ADDED,
        downloadFilter = ListFilter.fromId(this[DOWNLOAD_FILTER]),
        // Only what is stored goes into the maps, so that a kind with nothing stored reads
        // its own default rather than [ItemSort.fromId]'s, which is the grid's.
        groupSorts = BrowseKind.entries.mapNotNull { kind ->
            this[groupSortKey(kind)]?.let { kind to ItemSort.fromId(it, defaultGroupSort(kind)) }
        }.toMap(),
        groupFilters = BrowseKind.entries.mapNotNull { kind ->
            this[groupFilterKey(kind)]?.let { kind to ListFilter.fromId(it) }
        }.toMap(),
        groupListSorts = BrowseKind.entries.mapNotNull { kind ->
            this[groupListSortKey(kind)]?.let { kind to GroupSort.fromId(it) }
        }.toMap(),
        collectionSort = ItemSort.fromId(this[COLLECTION_SORT], ItemSort.ARRANGED),
        collectionFilter = ListFilter.fromId(this[COLLECTION_FILTER]),
        collectionListSort = GroupSort.fromId(this[COLLECTION_LIST_SORT]),
    )

    private fun String.toNames(): List<String> =
        split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun String.toMediaTypes(): Set<MediaType> =
        split(',').mapNotNull { name -> MediaType.entries.firstOrNull { it.name == name.trim() } }.toSet()

    private companion object {
        val HIDDEN_TYPES = stringPreferencesKey("hidden_media_types")
        val SELECTED_LIBRARY = stringPreferencesKey("selected_library_id")
        val START_TAB = stringPreferencesKey("start_tab")
        val SHELF_ORDER = stringPreferencesKey("shelf_order")
        val HIDDEN_SHELVES = stringPreferencesKey("hidden_shelves")
        val SHELVES_FOLLOW_LIBRARY = booleanPreferencesKey("shelves_follow_library")
        val ITEM_SORT = stringPreferencesKey("item_sort")
        val PODCAST_SORT = stringPreferencesKey("podcast_sort")
        val ITEM_FILTER = stringPreferencesKey("item_filter")
        val ALL_EPISODES_SORT = stringPreferencesKey("all_episodes_sort")
        val ALL_EPISODES_FILTER = stringPreferencesKey("all_episodes_filter")
        val DOWNLOAD_SORT = stringPreferencesKey("download_sort")
        val DOWNLOAD_FILTER = stringPreferencesKey("download_filter")
        val COLLECTION_SORT = stringPreferencesKey("collection_sort")
        val COLLECTION_FILTER = stringPreferencesKey("collection_filter")
        val COLLECTION_LIST_SORT = stringPreferencesKey("collection_list_sort")

        fun groupSortKey(kind: BrowseKind) = stringPreferencesKey("group_sort_${kind.id}")
        fun groupFilterKey(kind: BrowseKind) = stringPreferencesKey("group_filter_${kind.id}")
        fun groupListSortKey(kind: BrowseKind) = stringPreferencesKey("group_list_sort_${kind.id}")
    }
}
