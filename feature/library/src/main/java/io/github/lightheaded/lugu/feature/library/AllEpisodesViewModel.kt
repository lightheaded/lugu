package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.Library
import io.github.lightheaded.lugu.core.model.ListControls
import io.github.lightheaded.lugu.core.model.ListFacts
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.LibraryPrefs
import io.github.lightheaded.lugu.core.sync.LibraryRepository
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.QueueRepository
import io.github.lightheaded.lugu.core.ui.Status
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** One episode in the list that spans podcasts, and the podcast it belongs to. */
data class AllEpisodesRow(
    val row: EpisodeRow,
    val podcastTitle: String,
    /** The address of the podcast's cover. */
    val coverUrl: String? = null,
) {
    val itemId: String get() = row.episode.libraryItemId
    val episodeId: String get() = row.episode.id

    /** Unique across podcasts, so the list can key on it. */
    val key: String get() = "$itemId#$episodeId"

    /**
     * The episode's own facts, with the podcast as the secondary field.
     *
     * The podcast title is what a search box over many shows is asked for most, so the
     * search reaches it here. One podcast's page uses the subtitle instead, because there
     * every row has the same podcast.
     */
    internal val facts: ListFacts
        get() = row.facts.copy(secondary = podcastTitle)
}

data class AllEpisodesUiState(
    /** The library these rows belong to. See [forLibrary]. */
    val libraryId: String? = null,
    /** Episodes after the search, the filter and the sort — exactly what the screen draws. */
    val episodes: List<AllEpisodesRow> = emptyList(),
    /** How many episodes the mirror holds for this library, before the search and filter. */
    val episodeCount: Int = 0,
    val query: String = "",
    val sort: EpisodeSort = EpisodeSort.NEWEST,
    val filter: ListFilter = ListFilter.ALL,
    /** What the episode fetch does, or why it failed. The library sync has its own line. */
    val status: Status? = null,
    /** A fetch runs, or the first one for this library has not ended yet. */
    val isFetching: Boolean = false,
    /** The last fetch left podcasts out, so the list is known to be incomplete. */
    val fetchFailed: Boolean = false,
    val selectionActive: Boolean = false,
    /** The [AllEpisodesRow.key] of each picked row that is on screen. */
    val selectedKeys: Set<String> = emptySet(),
    /** False only until the first emission, so an empty list does not flash "nothing here". */
    val loaded: Boolean = false,
) {
    val selected: List<AllEpisodesRow> get() = episodes.filter { it.key in selectedKeys }
}

/**
 * This state, if it is about the library on screen, and an unanswered one if it is not.
 *
 * The picker moves at once and the rows follow from Room, so for a moment the newest state
 * still holds the episodes of the library before. They must not show under the new chip.
 * The sort and the filter stay, because every podcast library shares them.
 */
internal fun AllEpisodesUiState.forLibrary(shownLibraryId: String?): AllEpisodesUiState =
    if (libraryId == shownLibraryId) {
        this
    } else {
        AllEpisodesUiState(libraryId = shownLibraryId, query = query, sort = sort, filter = filter)
    }

/**
 * A selection, and the library it was made in.
 *
 * The view model lives as long as Home does, so a selection can outlive the list it was
 * made on. Picked rows of a library that is no longer on screen must never be acted on, and
 * must not come back with the library either.
 */
internal data class EpisodeSelection(
    val libraryId: String? = null,
    val picked: Selection = Selection(),
) {
    /** The selection as [shownLibraryId] sees it: its own, or none. */
    fun inLibrary(shownLibraryId: String?): Selection =
        if (libraryId == shownLibraryId) picked else Selection()

    fun toggle(shownLibraryId: String?, key: String): EpisodeSelection =
        EpisodeSelection(shownLibraryId, inLibrary(shownLibraryId).toggle(key))

    /** Drops the selection for good when the library changes. */
    fun movedTo(shownLibraryId: String?): EpisodeSelection =
        if (libraryId == shownLibraryId) this else EpisodeSelection(shownLibraryId)
}

/** What decides the top row of the list: whose episodes, in which order, and the first one. */
internal data class EpisodeListHead(val libraryId: String?, val sort: EpisodeSort, val firstKey: String?)

/**
 * Whether the list goes to its top for [now].
 *
 * A new sort or another library makes the old place a random one. In the same list, a new
 * first row matters only to somebody [atTop]: the list keeps the row it showed first, so
 * without this a new episode arrives above the edge of the screen and nobody sees it. A
 * reader further down keeps the place.
 */
internal fun goesToTop(before: EpisodeListHead?, now: EpisodeListHead, atTop: Boolean): Boolean = when {
    before == null || before == now -> false
    before.libraryId != now.libraryId || before.sort != now.sort -> true
    else -> atTop
}

/**
 * The episodes of every podcast in the library in view, in one list: what the Library tab
 * shows for a podcast library.
 *
 * The same sort and filter as one podcast's page, applied across all of them, so "newest
 * first" here answers "what came out lately, from anything I follow".
 *
 * The mirror holds the episodes only of the podcasts that somebody opened, or that the
 * latest-episode sort fetched. So [fetchWhileShown] fetches the rest while the list is on
 * screen, with the same pass that sort uses. The pass skips every podcast whose episode
 * count already matches the server's, so after the first time it costs a request only per
 * podcast that gained episodes.
 *
 * This lives as long as Home does and not as long as the list. So the rows are built only
 * while somebody collects [state], and nothing here assumes that the library stays the same.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AllEpisodesViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val libraryRepository: LibraryRepository,
    private val progressRepository: ProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val queueRepository: QueueRepository,
    private val libraryPrefs: LibraryPrefs,
    private val playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    // Not persisted, unlike the sort and the filter: a search is a question about right now.
    private val query = MutableStateFlow("")

    /**
     * The search box's own text, straight from the source. [state] is built off the main
     * thread, and a text field fed from an async copy drops keystrokes.
     */
    internal val queryText: StateFlow<String> = query

    private val fetch = MutableStateFlow(EpisodeFetch())

    /** Counts the library syncs that ended, each of which is a reason to look again. */
    private val librarySyncs = MutableStateFlow(0)

    private val selection = MutableStateFlow(EpisodeSelection())

    /**
     * Where the list is scrolled to. Held here because the tab that is not in front leaves
     * composition, and would take a state of its own with it.
     */
    internal val listState = LazyListState()

    /** The head of the list as last drawn. Beside [listState], because it is about it. */
    internal var shownHead: EpisodeListHead? = null

    private val note = MutableStateFlow<String?>(null)

    /** A short confirmation for the snackbar, which shows it over the list. */
    internal val message: StateFlow<String?> = note

    private val undos = RowUndos(
        viewModelScope,
        authRepository,
        downloadRepository,
        progressRepository,
        onMessage = { note.value = it },
    )

    /** The last change that can be taken back, while it still can. */
    internal val undo: StateFlow<RowUndo?> = undos.current

    private val account: Flow<ActiveAccount?> = authRepository.observeAccount().distinctUntilChanged()

    /**
     * The podcast library that the picker is on, or null while it is on anything else.
     *
     * No fallback to another podcast library: the list would then show episodes that do not
     * belong to the chip above it, and would fetch for a library nobody looks at.
     */
    private val library: Flow<Library?> = combine(
        account.flatMapLatest { current ->
            if (current == null) flowOf(emptyList()) else libraryRepository.observeLibraries(current)
        },
        libraryPrefs.settings.map { it.selectedLibraryId }.distinctUntilChanged(),
    ) { libraries, selected -> podcastLibraryOf(libraries, selected) }.distinctUntilChanged()

    private val rows: Flow<Pair<Library?, List<AllEpisodesRow>>> =
        combine(account, library) { current, lib -> current to lib }
            .flatMapLatest { (current, lib) ->
                if (current == null || lib == null) {
                    flowOf(lib to emptyList())
                } else {
                    combine(
                        libraryRepository.observeLibraryEpisodes(current, lib.id),
                        progressRepository.observeAll(current),
                        downloadRepository.observeAll(current),
                    ) { episodes, progress, downloads ->
                        val progressByKey = progress.associateBy { "${it.libraryItemId}#${it.episodeId.orEmpty()}" }
                        val downloadByKey = downloads.associateBy { "${it.libraryItemId}#${it.episodeId.orEmpty()}" }
                        lib to episodes.map { found ->
                            val key = "${found.episode.libraryItemId}#${found.episode.id}"
                            AllEpisodesRow(
                                row = EpisodeRow(found.episode, progressByKey[key], downloadByKey[key]),
                                podcastTitle = found.podcastTitle,
                                // The grid's width, so a cover it already loaded comes from the cache.
                                coverUrl = "${current.baseUrl}/api/items/${found.episode.libraryItemId}/cover?width=400",
                            )
                        }
                    }
                }
            }

    val state: StateFlow<AllEpisodesUiState> = combine(
        rows,
        query,
        libraryPrefs.settings,
        fetch,
        selection,
    ) { mirrored, search, settings, fetching, picked ->
        val (lib, all) = mirrored
        val visible = ListControls.sortEpisodes(
            all.filter {
                ListControls.matches(it.facts, settings.allEpisodesFilter) &&
                    ListControls.matches(it.facts, search)
            },
            settings.allEpisodesSort,
        ) { it.facts }
        val onScreen = picked.inLibrary(lib?.id).retaining(visible.map { it.key })
        AllEpisodesUiState(
            libraryId = lib?.id,
            episodes = visible,
            episodeCount = all.size,
            query = search,
            sort = settings.allEpisodesSort,
            filter = settings.allEpisodesFilter,
            status = fetching.problem?.let { Status.Problem(it) } ?: fetching.working,
            isFetching = fetching.working != null || (lib != null && fetching.endedFor != lib.id),
            fetchFailed = lib != null && fetching.endedFor == lib.id && !fetching.complete,
            selectionActive = onScreen.active,
            selectedKeys = onScreen.ids,
            loaded = true,
        )
    }
        // Filtering and sorting a whole library's episodes is too much work for the main
        // thread on every keystroke.
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AllEpisodesUiState())

    init {
        viewModelScope.launch {
            library.map { it?.id }.distinctUntilChanged().collect { id -> selection.update { it.movedTo(id) } }
        }
        // The time of an Undo runs here and not in the screen. The tab can leave the screen
        // with an Undo on offer, and its files must still go when the time is up.
        viewModelScope.launch { undos.endOffersAfter(noticeMillisOf(playbackPrefs)) }
    }

    /**
     * Keeps the episodes of the library in view complete, for as long as the caller runs it.
     *
     * The list calls it while it is on screen. So nothing is fetched while a book library or
     * the podcast grid shows, and another library stops the pass of the one before.
     *
     * One pass runs when the list appears, one when a sync brings another episode count for a
     * podcast, and one when a sync ends, because a pass can fail while the counts stay the
     * same. Changes that arrive during a pass wait for its end and then cost one more pass. To
     * stop the pass for each of them would start it again and again while the first sync runs.
     */
    internal suspend fun fetchWhileShown() {
        combine(account, library) { current, lib -> current to lib }.collectLatest { (current, lib) ->
            if (current == null || lib == null) return@collectLatest
            val counts = libraryRepository.observeItems(current, lib.id)
                .map { podcasts -> podcasts.associate { it.id to it.numEpisodes } }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
            combine(counts, librarySyncs) { _, _ -> }
                .conflate()
                .collect { fetchMissingEpisodes(current, lib) }
        }
    }

    /** A library sync has ended. See [fetchWhileShown]. */
    internal fun onLibrarySynced() = librarySyncs.update { it + 1 }

    /**
     * Fetches the episodes of each podcast that the mirror holds only in part.
     *
     * The list shows what the mirror holds at once and grows as the pass goes. A failure
     * leaves the rows that came in, and says that some are missing. It is not tried again by
     * itself: the next pull, sync or visit to the list does that.
     */
    private suspend fun fetchMissingEpisodes(current: ActiveAccount, lib: Library) {
        // A library that was complete stays so meanwhile, and does not flash "Fetching".
        fetch.update { it.copy(problem = null, endedFor = it.endedFor.takeIf { _ -> it.complete }) }
        try {
            // Zero is "nothing is missing" and also "another pass runs". That one can be the
            // search screen's, which ends when the screen closes and leaves the rest undone.
            // A second look costs one query on the phone when nothing is missing.
            var fetched = runPass(current, lib)
            if (fetched == 0) {
                delay(SECOND_LOOK_MS)
                fetched = runPass(current, lib)
            }
            currentCoroutineContext().ensureActive()
            fetch.update { it.copy(endedFor = lib.id, complete = fetched != null) }
        } finally {
            fetch.update { it.copy(working = null) }
        }
    }

    /** How many podcasts one pass fetched, or null when it failed for any of them. */
    private suspend fun runPass(current: ActiveAccount, lib: Library): Int? {
        val job = currentCoroutineContext().job
        return libraryRepository.fillEpisodeDates(current, lib.id) { done, total ->
            // A stopped pass must not report progress for a library that is no longer shown.
            job.ensureActive()
            val line = Status.Working("Fetching episodes — $done of $total", done.toFloat() / total)
            fetch.update { it.copy(working = line) }
        }.onFailure { failure ->
            job.ensureActive()
            fetch.update { it.copy(problem = syncFailureText(failure, "Could not fetch all the episodes")) }
        }.getOrNull()
    }

    fun setQuery(value: String) {
        query.value = value
    }

    /** Stored apart from one podcast's choice. See [LibraryPrefs] for why. */
    fun setSort(sort: EpisodeSort) {
        viewModelScope.launch { libraryPrefs.setAllEpisodesSort(sort) }
    }

    fun setFilter(filter: ListFilter) {
        viewModelScope.launch { libraryPrefs.setAllEpisodesFilter(filter) }
    }

    fun download(row: AllEpisodesRow) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            downloadRepository.download(current, row.itemId, row.episodeId)
                .onSuccess { outcome -> queuedNote(outcome)?.let { note.value = it } }
                .onFailure { note.value = actionFailureText(it, "Could not start the download") }
        }
    }

    /** Takes the download away at once, as on the podcast page; the snackbar offers it back. */
    fun removeDownload(row: AllEpisodesRow) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            undos.removeDownload(current, row.itemId, row.episodeId, row.row.download)
        }
    }

    fun playNext(row: AllEpisodesRow) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            queueRepository.addNext(current, row.itemId, row.episodeId)
            note.value = "Playing next"
        }
    }

    fun addToQueue(row: AllEpisodesRow) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            queueRepository.addLast(current, row.itemId, row.episodeId)
            note.value = "Added to the queue"
        }
    }

    /** Undo in the snackbar puts the position back too, not only the mark. */
    fun setFinished(row: AllEpisodesRow, isFinished: Boolean) {
        viewModelScope.launch {
            val current = authRepository.account() ?: return@launch
            undos.setFinished(current, row.itemId, row.episodeId, isFinished, row.row.episode.durationSec)
        }
    }

    fun toggleSelection(row: AllEpisodesRow) {
        // The library the row is drawn for, which the selection then belongs to.
        val shown = state.value.libraryId
        selection.update { it.toggle(shown, row.key) }
    }

    fun selectAllVisible() {
        val shown = state.value
        selection.value = EpisodeSelection(shown.libraryId, Selection().selectAll(shown.episodes.map { it.key }))
    }

    fun clearSelection() {
        selection.update { it.copy(picked = it.picked.cleared()) }
    }

    /** One direction for the whole selection, as on the podcast page, and one Undo for it. */
    fun setSelectedFinished(isFinished: Boolean) = onSelected { current, chosen ->
        undos.setFinished(
            current,
            chosen.map { RowToMark(it.itemId, it.episodeId, it.row.episode.durationSec) },
            isFinished,
        )
    }

    /** Only the first refusal is reported: once the cap is reached, the rest give the same one. */
    fun downloadSelected() = onSelected { current, chosen ->
        var refusal: String? = null
        var waiting: String? = null
        chosen.forEach { row ->
            downloadRepository.download(current, row.itemId, row.episodeId)
                .onSuccess { outcome -> waiting = waiting ?: queuedNote(outcome) }
                .onFailure { refusal = refusal ?: actionFailureText(it, "Could not start the download") }
        }
        note.value = refusal ?: waiting ?: "Downloading ${countOf(chosen.size)}"
    }

    fun removeSelectedDownloads() = onSelected { current, chosen ->
        undos.removeDownloads(current, chosen.mapNotNull { it.row.download?.toRemove() })
    }

    fun addSelectedToQueue() = onSelected { current, chosen ->
        chosen.forEach { queueRepository.addLast(current, it.itemId, it.episodeId) }
        note.value = "Added ${countOf(chosen.size)} to the queue"
    }

    /** Added back to front, because each one goes to the head of the queue. */
    fun playSelectedNext() = onSelected { current, chosen ->
        chosen.reversed().forEach { queueRepository.addNext(current, it.itemId, it.episodeId) }
        note.value = "Playing ${countOf(chosen.size)} next"
    }

    /** Leaves the selection, and runs [act] on the picked rows that are on screen. */
    private fun onSelected(act: suspend (ActiveAccount, List<AllEpisodesRow>) -> Unit) {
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

    private fun countOf(count: Int): String = if (count == 1) "1 episode" else "$count episodes"

    internal fun undo(shown: RowUndo) = undos.undo(shown)

    /** The listener closed the notice before its time was up. */
    internal fun dismissUndo(shown: RowUndo) = undos.dismiss(shown)

    /** Starting an episode here settles a finished-mark undo for it. */
    fun onPlayStarted(row: AllEpisodesRow) = undos.dropProgressUndo(row.itemId, row.episodeId)

    override fun onCleared() {
        undos.settleOnClose()
    }

    fun dismissMessage() {
        note.value = null
    }

    fun dismissStatus() {
        fetch.update { it.copy(problem = null) }
    }

    private companion object {
        /** Long enough for a pass that was stopped to let go. */
        const val SECOND_LOOK_MS = 1_000L
    }
}

/** What the episode fetch does, in the words the status strip needs. */
private data class EpisodeFetch(
    val working: Status.Working? = null,
    val problem: String? = null,
    /** The library whose last pass ran to its end. */
    val endedFor: String? = null,
    /** Whether that pass got every podcast. Only then can "no episodes" be believed. */
    val complete: Boolean = false,
)

/** The selected library if it holds podcasts, and null for a book library or no choice yet. */
internal fun podcastLibraryOf(libraries: List<Library>, selectedId: String?): Library? =
    libraries.firstOrNull { it.id == selectedId && it.mediaType == MediaType.PODCAST }
