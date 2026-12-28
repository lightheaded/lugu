package io.github.lightheaded.lugu.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.lightheaded.lugu.core.model.Bookmark
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.BookmarkRepository
import io.github.lightheaded.lugu.core.sync.LibraryRepository
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.TimeLabel
import io.github.lightheaded.lugu.playback.NowPlaying
import io.github.lightheaded.lugu.playback.PlaybackConnection
import io.github.lightheaded.lugu.playback.ScanJump
import io.github.lightheaded.lugu.playback.ScanSpeed
import io.github.lightheaded.lugu.playback.StartingItem
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/**
 * Thin adapter over [PlaybackConnection].
 *
 * The player screen and the mini player share one instance of the connection, so both
 * report the same position and the same now-playing item — and neither of them owns
 * playback state, which keeps the service authoritative even while no UI is alive.
 *
 * Bookmarks are the one thing here that does not come from the connection. They are a
 * property of the item and the account rather than of playback, so the repository is
 * injected directly and the list is read from Room: the sheet then opens with no signal,
 * and a bookmark made in a tunnel is in it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val connection: PlaybackConnection,
    private val authRepository: AuthRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val libraryRepository: LibraryRepository,
    private val transcodingDismissals: TranscodingNoticeDismissals,
    private val playbackPrefs: PlaybackPrefs,
) : ViewModel() {

    /**
     * The page of the carousel at the top of the player that was on screen last: 0 for the
     * cover, 1 for the details. Null until the prefs answer, so the carousel is made at the
     * right page and does not show the cover first and then jump.
     */
    val playerPage: StateFlow<Int?> = playbackPrefs.playerPage
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setPlayerPage(page: Int) {
        viewModelScope.launch { playbackPrefs.setPlayerPage(page) }
    }

    /** What the time at the end of the seek bar says. A tap on it changes the answer. */
    val timeLabel: StateFlow<TimeLabel> = playbackPrefs.timeLabel
        .stateIn(viewModelScope, SharingStarted.Eagerly, TimeLabel.REMAINING)

    fun setTimeLabel(label: TimeLabel) {
        viewModelScope.launch { playbackPrefs.setTimeLabel(label) }
    }

    val state = connection.state
    val nowPlaying = connection.nowPlaying
    val pendingJump = connection.pendingJump
    val rewindNotice = connection.rewindNotice
    val continuation = connection.continuation
    val sleepTimer = connection.sleepTimer
    val positionHistory = connection.observePositionHistory()
    val settings = connection.settings

    /** The item a play request is starting, until it has loaded or failed. */
    val starting = connection.starting

    /**
     * Whether the listener has put away the transcoding note for the loaded item.
     *
     * Read from [TranscodingNoticeDismissals] and not held here, because this view model
     * ends with each visit to the player, and the note must not come back on the next one.
     */
    val transcodingNoticeGone: StateFlow<Boolean> =
        combine(nowPlaying, transcodingDismissals.keys) { now, keys -> transcodingNoticeGone(now, keys) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                transcodingNoticeGone(nowPlaying.value, transcodingDismissals.keys.value),
            )

    private val account: StateFlow<ActiveAccount?> =
        authRepository.observeAccount().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Whether this item can be bookmarked at all.
     *
     * Audiobookshelf has no bookmark for a podcast episode, so the control is absent for
     * one rather than present and failing.
     */
    val canBookmark: StateFlow<Boolean> = nowPlaying
        .map { it != null && it.episodeId == null }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Bookmarks for the loaded book, earliest first, from Room. */
    val bookmarks: StateFlow<List<Bookmark>> = combine(account, nowPlaying) { active, now -> active to now }
        .flatMapLatest { (active, now) ->
            if (active == null || now == null || now.episodeId != null) {
                flowOf(emptyList())
            } else {
                bookmarkRepository.observe(active, now.libraryItemId)
                    .map { list -> list.sortedBy(Bookmark::timeSec) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Title, cover and length of the item that [starting] names, from Room.
     *
     * Null while nothing is starting, or while the request is for the item already loaded:
     * then the loaded item is what the screen shows. See [playerHeader] for the choice.
     */
    val startingDetails: StateFlow<StartingDetails?> =
        combine(account, starting, nowPlaying) { active, request, now ->
            active to request?.takeIf { startsSomethingElse(now, it) }
        }
            .distinctUntilChanged()
            .flatMapLatest { (active, request) ->
                when {
                    request == null -> flowOf(null)
                    active == null -> flowOf(StartingDetails(request.libraryItemId, request.episodeId, null, null, 0.0))
                    else -> observeStartingDetails(active, request)
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The item the title area shows: the one a play request is starting, or else the loaded
     * one. What Room adds to the header (the series line, the details) follows this, so a
     * starting book never shows the series of the book it replaces.
     */
    private val shownItem: Flow<ShownItem?> = combine(nowPlaying, starting) { now, request ->
        when {
            request != null && startsSomethingElse(now, request) -> ShownItem(request.libraryItemId, request.episodeId)
            now != null -> ShownItem(now.libraryItemId, now.episodeId)
            else -> null
        }
    }.distinctUntilChanged()

    /**
     * The line under the credit, from Room, so it is there with no signal. For a book it is
     * the series, "The Breakwater · Book 2 of 3", and null for a book in no series. For an
     * episode it is the podcast's title, which opens the podcast page, and null while the
     * mirror does not hold the podcast. See [podcastLine].
     */
    val seriesLine: StateFlow<SeriesLine?> = combine(account, shownItem) { active, shown -> active to shown }
        .distinctUntilChanged()
        .flatMapLatest { (active, shown) ->
            if (active == null || shown == null) {
                flowOf(null)
            } else if (shown.episodeId != null) {
                libraryRepository.observeItem(active, shown.itemId).map { item -> podcastLine(shown.itemId, item?.title) }
            } else {
                combine(
                    libraryRepository.observeSeriesPositions(active, shown.itemId),
                    libraryRepository.observeItem(active, shown.itemId),
                ) { positions, item ->
                    if (item?.mediaType == MediaType.PODCAST) null else seriesLine(positions, item?.seriesName)
                }
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The narrator of the book on screen, from Room. Null until Room has answered, and the
     * credit line waits for that answer (see [PlayerHeader.creditPending]). With no account
     * there is no mirror to ask, so after a short wait the answer is "no narrator", and the
     * author is shown alone.
     */
    val narrator: StateFlow<ItemNarrator?> = combine(account, shownItem) { active, shown -> active to shown }
        .distinctUntilChanged()
        .flatMapLatest { (active, shown) ->
            when {
                shown == null || shown.episodeId != null -> flowOf(null)
                active == null -> flow {
                    emit(null)
                    delay(NO_ACCOUNT_WAIT_MS)
                    emit(ItemNarrator(shown.itemId, null))
                }
                else -> libraryRepository.observeItem(active, shown.itemId)
                    .map { item -> ItemNarrator(shown.itemId, item?.narratorName) }
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * What the details view shows for the item on screen, from Room. Null until Room has
     * answered, and while nothing is on screen. See [playerDetails].
     */
    val details: StateFlow<PlayerDetails?> = combine(account, shownItem) { active, shown -> active to shown }
        .distinctUntilChanged()
        .flatMapLatest { (active, shown) ->
            if (active == null || shown == null) {
                flowOf(null)
            } else {
                val episodeId = shown.episodeId
                val episode: Flow<PodcastEpisode?> = if (episodeId == null) {
                    flowOf(null)
                } else {
                    libraryRepository.observeEpisodes(active, shown.itemId)
                        .map { list -> list.firstOrNull { it.id == episodeId } }
                }
                combine(
                    libraryRepository.observeItem(active, shown.itemId),
                    libraryRepository.observeItemFacts(active, shown.itemId),
                    episode,
                    seriesLine,
                ) { item, facts, row, series -> playerDetails(item, facts, row, episodeId, series) }
            }
        }
        // Reading the HTML of a long description is real work, and none of it needs the main thread.
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun observeStartingDetails(active: ActiveAccount, request: StartingItem): Flow<StartingDetails> {
        val itemId = request.libraryItemId
        val episodeId = request.episodeId
        val episode: Flow<PodcastEpisode?> = if (episodeId == null) {
            flowOf(null)
        } else {
            libraryRepository.observeEpisodes(active, itemId).map { list -> list.firstOrNull { it.id == episodeId } }
        }
        // The same width the connection asks for, so the cover is the one Coil already
        // holds once the item has loaded, and the image does not flicker at that moment.
        val cover = flow { emit(runCatching { libraryRepository.coverUrl(itemId, 600) }.getOrNull()) }
            .flowOn(Dispatchers.IO)
        return combine(libraryRepository.observeItem(active, itemId), episode, cover) { item, row, coverUrl ->
            StartingDetails(
                libraryItemId = itemId,
                episodeId = episodeId,
                title = row?.title ?: item?.title,
                coverUrl = coverUrl,
                durationSec = row?.durationSec ?: item?.durationSec ?: 0.0,
            )
        }
    }

    init {
        /*
         * Opening an item is the moment its bookmarks matter, so that is when they are
         * refreshed. It is a refresh and not a load: the sheet is already rendering from
         * Room, so a failure here costs nothing visible, and one made on the web appears
         * without the listener having to go looking for a sync button.
         */
        viewModelScope.launch {
            nowPlaying
                .map { it?.takeIf { playing -> playing.episodeId == null }?.libraryItemId }
                .distinctUntilChanged()
                .collect { itemId ->
                    if (itemId == null) return@collect
                    val active = authRepository.account() ?: return@collect
                    withContext(Dispatchers.IO) { bookmarkRepository.sync(active) }
                }
        }
    }

    fun play(itemId: String, episodeId: String?) = connection.play(itemId, episodeId)

    fun togglePlayPause() = connection.togglePlayPause()

    fun seekBy(deltaSec: Double) = connection.seekBy(deltaSec)

    fun seekTo(absoluteSec: Double) = connection.seekTo(absoluteSec)

    fun startScan(forward: Boolean) = connection.startScan(forward)

    fun setScanSpeed(speed: ScanSpeed) = connection.setScanSpeed(speed)

    /** Every jump of a running scan. See [PlaybackConnection.scanJumps]. */
    val scanJumps: Flow<ScanJump> = connection.scanJumps

    fun stopScan() = connection.stopScan()

    fun setSpeed(speed: Float) = connection.setSpeed(speed)

    fun previousChapter() = connection.previousChapter()

    fun nextChapter() = connection.nextChapter()

    fun setSleepTimer(mode: io.github.lightheaded.lugu.core.model.SleepMode?) =
        connection.setSleepTimer(mode)

    fun extendSleepTimer(minutes: Int) = connection.extendSleepTimer(minutes)

    fun restorePosition(toSec: Double) = connection.restorePosition(toSec)

    val sleepPresets = io.github.lightheaded.lugu.core.model.SleepTimer.PRESET_MINUTES

    /**
     * Chapter counts offered as one-tap options.
     *
     * Separate from [sleepPresets] rather than folded into it because the two are not the
     * same measurement: five here is five chapters of this book, which is a different
     * amount of evening in every book.
     */
    val sleepChapterPresets = io.github.lightheaded.lugu.core.model.SleepTimer.PRESET_CHAPTERS

    /**
     * Marks the current position.
     *
     * The title is left blank on purpose: the repository names an unnamed bookmark after
     * its position, and naming it here as well would give the same bookmark two names
     * depending on where it was made.
     *
     * Returns the whole second the bookmark is stored at, so the screen can offer to name
     * that bookmark at once. It is worked out here, before the write, because the write
     * also waits for the server.
     */
    fun addBookmark(title: String = ""): Long {
        val timeSec = state.value.positionSec.coerceAtLeast(0.0).roundToLong()
        withBookmarkableItem { active, itemId ->
            bookmarkRepository.add(active, itemId, timeSec.toDouble(), title)
        }
        return timeSec
    }

    fun renameBookmark(timeSec: Long, title: String) = withBookmarkableItem { active, itemId ->
        bookmarkRepository.rename(active, itemId, timeSec, title)
    }

    fun removeBookmark(timeSec: Long) = withBookmarkableItem { active, itemId ->
        bookmarkRepository.remove(active, itemId, timeSec)
    }

    /** Undo of a delete: the same time and the same title come back. */
    fun restoreBookmark(bookmark: Bookmark) = withBookmarkableItem { active, itemId ->
        if (bookmark.libraryItemId != itemId) return@withBookmarkableItem
        bookmarkRepository.add(active, itemId, bookmark.timeSec.toDouble(), bookmark.title)
    }

    fun undoJump() = connection.undoJump()

    fun dismissJump() = connection.dismissJump()

    fun dismissRewindNotice() = connection.dismissRewindNotice()

    fun dismissContinuationNotice() = connection.dismissContinuationNotice()

    fun dismissError() = connection.dismissError()

    fun dismissTranscodingNotice() {
        val now = nowPlaying.value ?: return
        transcodingDismissals.dismiss(now.libraryItemId, now.episodeId)
    }

    /**
     * One bookmark write at a time. A delete waits for the server, and an Undo pressed
     * during that wait must not run beside it: the delete would then remove the row the
     * Undo just wrote back.
     */
    private val bookmarkWrites = Mutex()

    private fun withBookmarkableItem(block: suspend (ActiveAccount, String) -> Unit) {
        viewModelScope.launch {
            val now = nowPlaying.value ?: return@launch
            if (now.episodeId != null) return@launch
            val active = authRepository.account() ?: return@launch
            bookmarkWrites.withLock {
                withContext(Dispatchers.IO) { block(active, now.libraryItemId) }
            }
        }
    }
}

/** How long the credit line waits for an account before it shows the author alone. */
private const val NO_ACCOUNT_WAIT_MS = 500L

/** Whether the transcoding note of [now] is one the listener has put away. */
internal fun transcodingNoticeGone(
    now: NowPlaying?,
    dismissed: Set<TranscodingNoticeDismissals.Key>,
): Boolean = now != null && TranscodingNoticeDismissals.Key(now.libraryItemId, now.episodeId) in dismissed

/** Which item the title area shows. See [PlayerViewModel.seriesLine]. */
internal data class ShownItem(val itemId: String, val episodeId: String?)
