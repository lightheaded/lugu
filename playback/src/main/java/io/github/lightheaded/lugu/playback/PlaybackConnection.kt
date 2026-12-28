package io.github.lightheaded.lugu.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.api.AuthExpiredException
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.core.model.Chapters
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.SleepMode
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.LibraryRepository
import io.github.lightheaded.lugu.core.sync.NotificationPersistence
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import io.github.lightheaded.lugu.core.sync.PlayerSettings
import io.github.lightheaded.lugu.core.sync.SpeedSettings
import io.github.lightheaded.lugu.core.sync.ProgressJump
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.undoesJump
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the player screen renders. Positions are whole-book seconds, never per-track. */
data class PlayerUiState(
    /**
     * Whether the transport shows Pause: the player means to play, or a start is promised.
     *
     * This is intent, not sound. It stays true while a stream stalls for data, so the
     * button keeps saying Pause and a press pauses, which is what the listener sees. The
     * rule is Media3's `Util.shouldShowPlayButton`, inverted, without the suppression case.
     */
    val isPlaying: Boolean = false,
    /** Whether audio is really moving now. False while the player waits for data. */
    val isAudible: Boolean = false,
    val isBuffering: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val speed: Float = 1.0f,
    val chapter: Chapter? = null,
    val chapterIndex: Int = -1,
    val chapterCount: Int = 0,
    /** Position within the current chapter, which is how listeners think about place. */
    val chapterPositionSec: Double = 0.0,
    val chapterDurationSec: Double = 0.0,
    /** One plain sentence for the listener. See [playbackErrorMessage]. */
    val error: String? = null,
    /** The raw cause behind [error], for logs and feedback reports. Never shown. */
    val errorDetail: String? = null,
)

/**
 * One plain sentence for a Media3 playback error code.
 *
 * The listener sees this, not the code: "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED" says
 * nothing they can act on. The code ranges are Media3's own groups: 3xxx parsing,
 * 4xxx decoding, 5xxx audio output.
 */
internal fun playbackErrorMessage(errorCode: Int): String = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> NO_CONNECTION_MESSAGE
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT,
    -> TIMEOUT_MESSAGE
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    -> "The server did not send the audio. Try again later."
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
    in 3000..5999,
    -> FILE_MESSAGE
    else -> "Playback stopped. Try again."
}

/** The same, for a start that failed before the player had anything to play. */
internal fun startErrorMessage(cause: Throwable): String = when {
    cause is java.net.SocketTimeoutException -> TIMEOUT_MESSAGE
    cause is java.io.IOException -> NO_CONNECTION_MESSAGE
    cause is io.github.lightheaded.lugu.core.api.AbsHttpException -> "The server could not start this. Try again later."
    cause is AuthExpiredException -> when (cause.reason) {
        // A downloaded item never reaches this, so the line says what still works.
        AuthExpiredException.Reason.ENDED -> SESSION_ENDED_MESSAGE
        AuthExpiredException.Reason.NO_ACCOUNT -> NO_ACCOUNT_MESSAGE
        // A refresh that raced a switch or a sign-out: the next press reads the new state.
        AuthExpiredException.Reason.CHANGED,
        AuthExpiredException.Reason.REFUSED,
        -> START_FAILED_MESSAGE
    }
    else -> START_FAILED_MESSAGE
}

private const val NO_CONNECTION_MESSAGE = "No connection. Downloaded books still play."
private const val TIMEOUT_MESSAGE = "The server took too long to answer. Try again."
private const val FILE_MESSAGE = "This file could not be played."
private const val START_FAILED_MESSAGE = "Playback could not start. Try again."
internal const val NO_ACCOUNT_MESSAGE = "Sign in to play."
internal const val SESSION_ENDED_MESSAGE = "Your session ended. Sign in again to stream this. Downloads still play."

/**
 * The UI's handle on the playback service.
 *
 * Deliberately thin: it issues transport commands and reports state. Every decision
 * that must hold on *all* surfaces — which file to play, when to persist, how to
 * resolve conflicting progress — lives in the service and the resolver instead, so
 * Android Auto and the notification get the same behaviour for free.
 */
/** One recorded position change, as the recovery UI shows it. */
data class PositionJump(
    val fromSec: Double,
    val toSec: Double,
    val atMs: Long,
    val reason: String,
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Singleton
class PlaybackConnection @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaResolver: MediaResolver,
    private val authRepository: AuthRepository,
    private val libraryRepository: LibraryRepository,
    private val progressRepository: ProgressRepository,
    private val playbackPrefs: PlaybackPrefs,
    private val stateHolder: PlaybackStateHolder,
    private val browseTree: BrowseTree,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectMutex = Mutex()
    private var controller: MediaController? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /**
     * Pending relative seek, in whole-book seconds.
     *
     * Rapid skip presses must accumulate deterministically: three taps of -10s move
     * exactly 30s, never 10 or 20. Each press adds to this offset and updates the
     * displayed position immediately, and a single seek is issued once the flurry
     * settles — reading the player's own position between presses would race, because
     * the player has not finished the previous seek yet.
     */
    private val pendingSeekMutex = Mutex()
    private var pendingSeekTargetSec: Double? = null
    private var seekJob: kotlinx.coroutines.Job? = null

    /**
     * True from the moment play is asked for until the player reports it is playing.
     *
     * Starting an item takes a round trip or two — resolving the session, reading the
     * chapters, buffering the first bytes — and for that whole time the player honestly
     * reports that it is not playing. A transport that reports the same thing invites the
     * listener to press play again, and by the time that second press lands the player
     * has started, so the toggle pauses the playback they were trying to begin.
     *
     * So the transport says "playing" on the player's behalf. That is a promise the UI is
     * making rather than a fact it has observed, and a promise has to be surrendered the
     * moment it is broken: on an error, on an explicit pause, and after [START_PROMISE_MS]
     * if the player never reports anything at all. A promise that is never surrendered
     * stops being optimism and becomes a lie — a play button that cannot be pressed
     * because the UI believes something is already playing.
     */
    @Volatile private var startingPlayback = false
    private var startPromiseJob: kotlinx.coroutines.Job? = null

    val nowPlaying: StateFlow<NowPlaying?> get() = stateHolder.nowPlaying
    val pendingJump get() = stateHolder.pendingJump
    val rewindNotice get() = stateHolder.rewindNotice
    val continuation get() = stateHolder.continuation

    fun dismissRewindNotice(notice: RewindNotice) = stateHolder.clearRewindNotice(notice)

    fun dismissContinuationNotice(notice: ContinuationNotice) = stateHolder.clearContinuationNotice(notice)

    /**
     * Play on the "ready to play" notice. It starts only the item the notice names, and never
     * pauses: the notice can be minutes old, and that item can be playing by now.
     */
    fun playCued(notice: ContinuationNotice) = withController {
        val loaded = stateHolder.nowPlaying.value
        val stillCued = loaded?.libraryItemId == notice.libraryItemId && loaded.episodeId == notice.episodeId
        if (stillCued && !showsPause(it)) pressPlay(it)
        stateHolder.clearContinuationNotice(notice)
    }

    /**
     * Puts away a playback error that has been read.
     *
     * The error itself is cleared again by the next successful start, so this only takes
     * away the report of one that has already happened. Nothing is retried by it.
     */
    fun dismissError() {
        _state.value = _state.value.copy(error = null, errorDetail = null)
    }

    init {
        scope.launch {
            while (true) {
                delay(POLL_MS)
                pushState()
            }
        }
    }

    private suspend fun controller(): MediaController = connectMutex.withLock {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(context, ComponentName(context, LuguPlaybackService::class.java))
        val created = MediaController.Builder(context, token).buildAsync().await()
        created.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    // The player has caught up with the promise, or has stopped without
                    // ever keeping it. Either way it is now the authority.
                    if (isPlaying) clearStartPromise()
                    pushState()
                }

                // A pause or a play from the notification or a headset moves the intent,
                // and the button follows it at once rather than at the next poll.
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    pushState()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                        clearStartPromise()
                    }
                    pushState()
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    clearStartPromise()
                    _state.value = _state.value.copy(
                        error = playbackErrorMessage(error.errorCode),
                        errorDetail = error.errorCodeName,
                    )
                    pushState()
                }
            },
        )
        controller = created
        created
    }

    private fun pushState() {
        val player = controller ?: return
        val context = stateHolder.nowPlaying.value
        val positionSec = if (context != null) {
            AbsoluteTiming.toAbsoluteSec(
                context.tracks,
                player.currentMediaItemIndex,
                player.currentPosition.coerceAtLeast(0),
            )
        } else {
            player.currentPosition / 1000.0
        }
        // While a seek is settling, trust the optimistic target over the player.
        val effectivePosition = pendingSeekTargetSec ?: positionSec
        val chapters = context?.chapters.orEmpty()
        val chapter = Chapters.at(chapters, effectivePosition)
        _state.value = _state.value.copy(
            isPlaying = showsPause(player) || startingPlayback,
            isAudible = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionSec = effectivePosition,
            durationSec = context?.durationSec ?: (player.duration.takeIf { it > 0 }?.div(1000.0) ?: 0.0),
            speed = player.playbackParameters.speed,
            chapter = chapter,
            chapterIndex = Chapters.indexAt(chapters, effectivePosition),
            chapterCount = chapters.size,
            chapterPositionSec = Chapters.offsetInChapter(chapters, effectivePosition),
            chapterDurationSec = chapter?.let { (it.endSec - it.startSec).coerceAtLeast(0.0) } ?: 0.0,
        )
    }

    /**
     * "Play *the dark forest* on lugu", from Assistant or a car.
     *
     * Answered from the same offline index the search box uses, and it plays the first
     * match rather than opening a list: a spoken request is an instruction, and someone
     * who asked out loud is usually not in a position to read a page of results.
     */
    fun playFromSearch(query: String) {
        scope.launch {
            val match = withContext(Dispatchers.IO) { browseTree.search(query) }.firstOrNull() ?: run {
                _state.value = _state.value.copy(error = "Nothing found for \"$query\"")
                return@launch
            }
            val target = BrowseNode.parse(match.mediaId) as? BrowseNode.Playable ?: return@launch
            play(target.itemId, target.episodeId)
        }
    }

    /**
     * Loads the last thing played into the player, paused, so that it is a press away.
     *
     * Called when the app comes to the foreground. Safe to call as often as that happens: it
     * does nothing at all unless the listener has chosen "Always ready to resume", and the
     * service refuses a second arming while one is in flight or anything is already loaded.
     *
     * **It never starts playing.** The whole of the feature is that the notification and the
     * headset button have something to act on; taking the audio over on being opened is the
     * behaviour this is deliberately not.
     *
     * The setting and the account are read here, before the controller is built, so that on
     * the two settings that do not want this nothing is connected and the playback service is
     * not started at all. Everything after that — whether there is anything to arm, whether
     * something is already loaded, what the last thing played was — is the service's to
     * decide, because the service is the only surface that survives the app being killed.
     */
    fun armLastPlayed() {
        scope.launch {
            val settings = withContext(Dispatchers.IO) { playbackPrefs.settings.first() }
            if (settings.notification != NotificationPersistence.ALWAYS_READY) return@launch
            if (authRepository.account() == null) return@launch
            controller().sendCustomCommand(
                SessionCommand(PersistencePolicy.COMMAND_ARM_LAST_PLAYED, Bundle.EMPTY),
                Bundle.EMPTY,
            )
        }
    }

    /**
     * Which play request is the newest, and what it asked for.
     *
     * See [PlayRequests]. The short version: on a bad network an older request can answer
     * after a newer one, and before this existed it was loaded over the newer one.
     *
     * Held by [stateHolder] rather than here, so that the service sees the same requests: a
     * playback resumption that answers while a request is still starting must lose to it.
     */
    private val requests get() = stateHolder.playRequests

    private val starter = PlayStarter(
        requests = requests,
        prepare = ::prepareStart,
        load = ::loadStart,
    )

    /**
     * The item a play request is starting, from the press until it is loaded or has failed.
     *
     * [nowPlaying] keeps reporting what the player holds, which during that time is still the
     * previous item. A screen that opens on the press reads this to show what is coming,
     * rather than the item the listener has just chosen to leave.
     */
    val starting: StateFlow<StartingItem?> get() = requests.starting

    /**
     * Starts an item from wherever the sync engine says it should start.
     *
     * The newest request wins. An earlier one that is still resolving is dropped when its
     * answer arrives, whether that answer is a session or a failure — see [PlayStarter].
     */
    fun play(libraryItemId: String, episodeId: String? = null) {
        scope.launch {
            makeStartPromise()
            // Reported here rather than waiting for the next poll: the press that has to
            // be prevented is the one that arrives in the next half second.
            _state.value = _state.value.copy(isPlaying = true, isBuffering = true, error = null, errorDetail = null)
            if (authRepository.account() == null) {
                clearStartPromise()
                pushState()
                return@launch
            }

            when (val outcome = starter.start(libraryItemId, episodeId)) {
                StartOutcome.Loaded -> pushState()
                // A newer request owns the promise and the state now. Touching either here
                // would undo what that request has just reported.
                StartOutcome.Superseded -> Unit
                is StartOutcome.Failed -> {
                    clearStartPromise()
                    _state.value = _state.value.copy(
                        isBuffering = false,
                        isPlaying = false,
                        error = startErrorMessage(outcome.cause),
                        errorDetail = outcome.cause.toString(),
                    )
                    pushState()
                }
            }
        }
    }

    /**
     * The slow half of a start: everything that may wait on the network or on the service.
     *
     * The controller is connected here, last, so that the load which follows does not
     * suspend at all — see [PlayStarter].
     */
    private suspend fun prepareStart(libraryItemId: String, episodeId: String?): Result<PreparedStart> {
        // Read again rather than passed in: a sign-out can land while an earlier request
        // was resolving, and this is the read that the resolution acts for.
        val account = authRepository.account()
            ?: return Result.failure(AuthExpiredException("No account", AuthExpiredException.Reason.NO_ACCOUNT))

        val resolved = withContext(Dispatchers.IO) {
            mediaResolver.resolve(account, libraryItemId, episodeId)
        }.getOrElse { return Result.failure(it) }

        val chapters = withContext(Dispatchers.IO) {
            runCatching {
                libraryRepository.chapters(account, libraryItemId)
                    .map { Chapter(it.chapterIndex, it.startSec, it.endSec, it.title) }
            }.getOrDefault(emptyList())
        }
        val coverUrl = withContext(Dispatchers.IO) {
            runCatching { libraryRepository.coverUrl(libraryItemId, 600) }.getOrNull()
        }
        val mediaType = if (episodeId != null) MediaType.PODCAST else MediaType.BOOK
        val speed = withContext(Dispatchers.IO) { playbackPrefs.speedFor(libraryItemId, mediaType) }
        val start = AbsoluteTiming.toTrack(resolved.session.tracks, resolved.startPositionSec)
        controller()

        return Result.success(
            PreparedStart(
                nowPlaying = NowPlaying(
                    libraryItemId = libraryItemId,
                    episodeId = episodeId,
                    title = resolved.session.title,
                    author = resolved.session.author,
                    coverUrl = coverUrl,
                    durationSec = resolved.session.durationSec,
                    tracks = resolved.session.tracks,
                    chapters = chapters.ifEmpty { resolved.session.chapters },
                    ledgerId = resolved.ledgerId,
                    isTranscoded = resolved.session.isTranscoded,
                    positionCheck = resolved.positionCheck,
                    restartedFromSec = resolved.restartedFromSec,
                ),
                jump = resolved.jump,
                mediaItems = resolved.mediaItems,
                startTrackIndex = start.trackIndex,
                startPositionMs = start.positionMs,
                speed = speed,
            ),
        )
    }

    /**
     * The fast half: hands a prepared start to the player, with no suspension anywhere.
     *
     * The state holder and the player are told in one step, with nothing that suspends
     * between them, so no other start can come in between and leave the two naming
     * different items.
     */
    private fun loadStart(prepared: PreparedStart) {
        val player = controller ?: return
        stateHolder.set(prepared.nowPlaying)
        stateHolder.setJump(prepared.jump)
        player.setMediaItems(prepared.mediaItems, prepared.startTrackIndex, prepared.startPositionMs)
        player.setPlaybackSpeed(prepared.speed)
        player.prepare()
        player.play()
    }

    /**
     * The transport button, which acts on what the listener can see.
     *
     * While the promise is held the button reads Pause, so a press has to mean pause even
     * though the player may not have started yet — anything else would leave the control
     * doing the opposite of what it says. For the same reason the test is the player's
     * intent, not its sound: a stream that stalls for data still reads Pause.
     */
    fun togglePlayPause() = withController {
        if (showsPause(it) || startingPlayback) {
            clearStartPromise()
            requests.abandon()
            it.pause()
        } else {
            // The press is the answer to the error on screen. If it fails again, the player
            // says so again.
            dismissError()
            pressPlay(it)
        }
    }

    fun pause() = withController {
        clearStartPromise()
        requests.abandon()
        it.pause()
    }

    /**
     * Holds the promise, with a deadline.
     *
     * The deadline is the honest part. A start that never reports anything — a service
     * that failed to come up, a controller that never connected — must not leave the
     * transport claiming to play forever.
     */
    private fun makeStartPromise() {
        startingPlayback = true
        startPromiseJob?.cancel()
        startPromiseJob = scope.launch {
            delay(START_PROMISE_MS)
            if (startingPlayback) {
                startingPlayback = false
                pushState()
            }
        }
    }

    /** Media3's `Util.shouldShowPlayButton`, inverted, without the suppression case. */
    private fun showsPause(player: Player): Boolean =
        player.playWhenReady &&
            player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED

    private fun clearStartPromise() {
        startingPlayback = false
        startPromiseJob?.cancel()
        startPromiseJob = null
    }

    /**
     * Relative seek in whole-book seconds.
     *
     * Presses accumulate into a single pending target rather than each reading the
     * player's current position — three quick taps of -10s therefore move exactly 30s,
     * which is the behaviour that makes skip buttons trustworthy. The displayed
     * position updates instantly; the actual seek is issued once presses stop.
     */
    fun seekBy(deltaSec: Double) {
        scope.launch {
            val duration = maxOf(_state.value.durationSec, 0.0)
            val base = pendingSeekTargetSec ?: _state.value.positionSec
            val target = (base + deltaSec).coerceIn(0.0, duration)

            pendingSeekMutex.withLock { pendingSeekTargetSec = target }
            pushState()

            seekJob?.cancel()
            seekJob = scope.launch {
                delay(SEEK_SETTLE_MS)
                commitPendingSeek()
            }
        }
    }

    private var scanJob: kotlinx.coroutines.Job? = null
    private var scanEndJob: kotlinx.coroutines.Job? = null
    private var scanOriginSec: Double? = null
    private var scanTargetSec: Double? = null

    // One replayed jump: the label starts to listen a frame after the hold, and the first jump
    // can come before that. startScan clears it, so a new scan never shows the last one's.
    private val _scanJumps = MutableSharedFlow<ScanJump>(
        replay = 1,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Every jump of a running scan, so the screen can confirm it. */
    val scanJumps: SharedFlow<ScanJump> = _scanJumps.asSharedFlow()

    /** The step the scan takes now. The picker above a held seek button sets it. */
    @Volatile private var scanSpeed: ScanSpeed = ScanSpeed.START

    /**
     * A search that ended and is not in the history yet. It waits for
     * [ScanPlan.MERGE_WINDOW_MS], because the next hold usually continues it.
     */
    private var pendingSearch: PendingSearch? = null
    private var searchRecordJob: kotlinx.coroutines.Job? = null

    private class PendingSearch(
        val itemId: String,
        val episodeId: String?,
        val originSec: Double,
        val endSec: Double,
        val endedAtMs: Long,
    ) {
        val itemKey get() = scanItemKey(itemId, episodeId)
    }

    /**
     * Scans while a seek button is held: jump a step, play a slice, jump again. See [ScanPlan].
     * Every hold starts at [ScanSpeed.START]; [setScanSpeed] changes the step while it runs.
     *
     * A paused player starts, because the point is to hear where the scan is. It keeps
     * playing after [stopScan]: the listener let go because they found the place.
     */
    fun startScan(forward: Boolean) {
        scanJob?.cancel()
        scanEndJob?.cancel()
        scanSpeed = ScanSpeed.START
        _scanJumps.resetReplayCache()
        scanJob = scope.launch {
            val player = controller()
            val context = stateHolder.nowPlaying.value ?: return@launch
            // A skip still settling is where the scan starts from, not something to apply later.
            seekJob?.cancel()
            val pending = pendingSeekMutex.withLock { pendingSeekTargetSec.also { pendingSeekTargetSec = null } }
            var target = pending ?: playerAbsoluteSec()
            val origin = continuedSearchOrigin(context) ?: target
            scanOriginSec = origin
            scanTargetSec = target
            stateHolder.scanning = true
            if (!player.playWhenReady) player.play()

            while (true) {
                // One clock for the pace and for the countdown on screen: see ScanJump.atMs.
                val jumpAt = android.os.SystemClock.elapsedRealtime()
                val next = ScanPlan.nextTarget(target, forward, scanSpeed.stepSec, context.durationSec)
                if (next == null) {
                    _scanJumps.tryEmit(
                        ScanJump(forward, stepSec = 0.0, totalSec = target - origin, atEdge = true, atMs = jumpAt),
                    )
                    break
                }
                _scanJumps.tryEmit(
                    ScanJump(
                        forward,
                        stepSec = kotlin.math.abs(next - target),
                        totalSec = next - origin,
                        atMs = jumpAt,
                        nextInMs = ScanPlan.SLICE_MS,
                    ),
                )
                target = next
                scanTargetSec = target
                seekPlayer(player, context, target)
                pushState()
                delay(ScanPlan.waitAfterJump(jumpAt, android.os.SystemClock.elapsedRealtime()))
            }
        }
    }

    /** The listener moved the picker of a held seek button. The next jump takes the new step. */
    fun setScanSpeed(speed: ScanSpeed) {
        scanSpeed = speed
    }

    /**
     * The button is let go. The scan goes into the history as one jump, but not at once: a
     * hold that follows within [ScanPlan.MERGE_WINDOW_MS] continues the same search, and the
     * whole search becomes one entry. See [continuedSearchOrigin].
     */
    fun stopScan() {
        val job = scanJob ?: return
        scanJob = null
        job.cancel()
        val origin = scanOriginSec
        val end = scanTargetSec
        scanOriginSec = null
        scanTargetSec = null
        val context = stateHolder.nowPlaying.value
        if (origin != null && end != null && context != null) {
            pendingSearch = PendingSearch(
                itemId = context.libraryItemId,
                episodeId = context.episodeId,
                originSec = origin,
                endSec = end,
                endedAtMs = android.os.SystemClock.elapsedRealtime(),
            )
            searchRecordJob?.cancel()
            searchRecordJob = scope.launch {
                delay(ScanPlan.MERGE_WINDOW_MS)
                recordPendingSearch()
            }
        }
        scanEndJob = scope.launch {
            // The last seek reaches the service through the controller. Wait for it, so the
            // service does not record it as a jump of its own.
            delay(SCAN_SETTLE_MS)
            stateHolder.scanning = false
        }
    }

    /**
     * Where the search started, when this scan continues one that ended moments ago on the
     * same item, or null for a new search. A search that this scan does not continue goes
     * into the history now, so that it is not lost and keeps its order.
     */
    private fun continuedSearchOrigin(context: NowPlaying): Double? {
        val earlier = pendingSearch ?: return null
        val continues = ScanPlan.continuesSearch(
            endedItemKey = earlier.itemKey,
            endedAtMs = earlier.endedAtMs,
            itemKey = scanItemKey(context.libraryItemId, context.episodeId),
            nowMs = android.os.SystemClock.elapsedRealtime(),
        )
        searchRecordJob?.cancel()
        searchRecordJob = null
        if (!continues) {
            recordPendingSearch()
            return null
        }
        pendingSearch = null
        return earlier.originSec
    }

    /**
     * Writes the finished search as one jump, so the history can undo it. The write runs in
     * a coroutine of its own: neither the scan that called it nor the timer can cancel it
     * halfway.
     */
    private fun recordPendingSearch() {
        val search = pendingSearch ?: return
        pendingSearch = null
        scope.launch {
            val account = authRepository.account() ?: return@launch
            withContext(Dispatchers.IO) {
                progressRepository.recordJump(
                    account = account,
                    itemId = search.itemId,
                    episodeId = search.episodeId,
                    fromSec = search.originSec,
                    toSec = search.endSec,
                    reason = if (search.endSec < search.originSec) SeekReasons.SCAN_BACK else SeekReasons.SCAN_FORWARD,
                )
            }
        }
    }

    private fun seekPlayer(player: MediaController, context: NowPlaying?, absoluteSec: Double) {
        if (context == null || context.tracks.size <= 1) {
            player.seekTo((absoluteSec * 1000).toLong())
        } else {
            val position = AbsoluteTiming.toTrack(context.tracks, absoluteSec)
            player.seekTo(position.trackIndex, position.positionMs)
        }
    }

    private suspend fun commitPendingSeek() {
        val target = pendingSeekMutex.withLock { pendingSeekTargetSec } ?: return
        // The direction of the whole flurry of presses, from where the player still is:
        // three backs and a forward is a skip back.
        val reason = if (target < playerAbsoluteSec()) SeekReasons.SKIP_BACK else SeekReasons.SKIP_FORWARD
        applySeek(target, reason)
        // Clear only after the seek is issued, so state keeps reporting the target
        // rather than briefly snapping back to where the player still is.
        pendingSeekMutex.withLock {
            if (pendingSeekTargetSec == target) pendingSeekTargetSec = null
        }
        pushState()
    }

    /** Where the player is now, whole-item seconds, before any pending seek is applied. */
    private suspend fun playerAbsoluteSec(): Double {
        val player = controller()
        val tracks = stateHolder.nowPlaying.value?.tracks.orEmpty()
        return AbsoluteTiming.toAbsoluteSec(
            tracks,
            player.currentMediaItemIndex,
            player.currentPosition.coerceAtLeast(0),
        )
    }

    /**
     * Seeks, and first tells the service why — see [SeekReasons]. The note is written
     * before the command, which reaches the service through the controller afterwards.
     */
    private suspend fun applySeek(absoluteSec: Double, reason: String) {
        val player = controller()
        val context = stateHolder.nowPlaying.value
        stateHolder.seekReasons.expect(reason, absoluteSec)
        seekPlayer(player, context, absoluteSec)
    }

    fun seekTo(absoluteSec: Double) {
        seekFor(absoluteSec, SeekReasons.SEEK)
    }

    private fun seekFor(absoluteSec: Double, reason: String) {
        scope.launch {
            seekJob?.cancel()
            pendingSeekMutex.withLock { pendingSeekTargetSec = null }
            applySeek(absoluteSec, reason)
            pushState()
        }
    }

    /** Restarts the current chapter, or steps back one if we only just entered it. */
    fun previousChapter() {
        val chapters = stateHolder.nowPlaying.value?.chapters.orEmpty()
        val target = Chapters.previousChapterStart(chapters, _state.value.positionSec)
            ?: return seekBy(-SKIP_BACK_FALLBACK_SEC)
        seekFor(target, SeekReasons.CHAPTER_PREVIOUS)
    }

    fun nextChapter() {
        val chapters = stateHolder.nowPlaying.value?.chapters.orEmpty()
        val target = Chapters.nextChapterStart(chapters, _state.value.positionSec)
            ?: return seekBy(SKIP_FORWARD_FALLBACK_SEC)
        seekFor(target, SeekReasons.CHAPTER_NEXT)
    }

    fun hasChapters(): Boolean = (stateHolder.nowPlaying.value?.chapters?.size ?: 0) > 1

    val sleepTimer get() = stateHolder.sleepTimer

    /** Recent large position changes for the loaded item, newest first. */
    fun observePositionHistory(): kotlinx.coroutines.flow.Flow<List<PositionJump>> =
        stateHolder.nowPlaying.flatMapLatest { now ->
            val itemId = now?.libraryItemId
            if (itemId == null) {
                kotlinx.coroutines.flow.flowOf(emptyList())
            } else {
                val account = authRepository.account()
                if (account == null) {
                    kotlinx.coroutines.flow.flowOf(emptyList())
                } else {
                    progressRepository.observeHistory(account, itemId).map { rows ->
                        rows.map { PositionJump(it.fromSec, it.toSec, it.atMs, it.reason) }
                    }
                }
            }
        }

    /** Restores a position from history. An explicit user action, so it may move backwards. */
    fun restorePosition(toSec: Double) {
        scope.launch {
            val account = authRepository.account() ?: return@launch
            val context = stateHolder.nowPlaying.value ?: return@launch
            withContext(Dispatchers.IO) {
                progressRepository.record(
                    account = account,
                    itemId = context.libraryItemId,
                    episodeId = context.episodeId,
                    positionSec = toSec,
                    durationSec = context.durationSec,
                    force = true,
                )
            }
            seekFor(toSec, SeekReasons.RESTORE)
            stateHolder.clearJump()
        }
    }

    /** Arms the sleep timer from the current position. Pass null to cancel. */
    fun setSleepTimer(mode: SleepMode?) {
        stateHolder.armSleepTimer(mode, _state.value.positionSec)
        if (mode == null) {
            scope.launch { controller().volume = 1.0f }
        }
    }

    fun extendSleepTimer(byMinutes: Int) {
        val extended = io.github.lightheaded.lugu.core.model.SleepTimer
            .extend(stateHolder.sleepTimer.value.mode, byMinutes)
        stateHolder.armSleepTimer(extended, _state.value.positionSec)
    }

    /**
     * Sets the speed and remembers it for this item; the server has nowhere to store it.
     * For a podcast the key is the podcast itself, not the episode — the narrator is
     * the same next week.
     */
    fun setSpeed(speed: Float) {
        scope.launch {
            val clamped = speed.coerceIn(SpeedSettings.MIN, SpeedSettings.MAX)

            // Remember the speed before the player takes it, not after.
            //
            // The only signal anything outside lugu has is the media session, and the
            // session reports the new speed the moment the player accepts it. With the
            // store written afterwards, lugu announced a setting as in force while it was
            // still only in memory, and a force stop inside that window lost it. The
            // window was wide rather than narrow, because the write sat behind a
            // dispatcher hop as well. `ProcessDeathResumptionTest` caught this three
            // times: "the remembered speed was lost, expected 1.5".
            //
            // There is no hop now. DataStore runs its own IO and does not block the
            // caller, so the audible change waits for the write to be handed over rather
            // than for a thread to be scheduled twice.
            stateHolder.nowPlaying.value?.let { now ->
                val mediaType = if (now.episodeId != null) MediaType.PODCAST else MediaType.BOOK
                playbackPrefs.setSpeedFor(now.libraryItemId, mediaType, clamped)
            }

            controller().setPlaybackSpeed(clamped)
            pushState()
        }
    }

    /** Live player settings, so the UI lays out the controls the listener asked for. */
    val settings: Flow<PlayerSettings> get() = playbackPrefs.settings

    /**
     * Puts the position back where it was before a jump the listener did not ask for.
     *
     * The revert is addressed to the jump's own item and episode, so it writes the right
     * progress row whatever is loaded by the time the button is pressed. The notice can be
     * shown minutes late, so nothing is written when the position has moved on since then for
     * another cause: see [undoesJump].
     *
     * The *seek* is guarded on the player still holding that same thing, because it is not
     * addressed to anything — it moves whatever is loaded. The notice sits on screen for
     * `noticeSeconds`, which is long enough for the item to change underneath it: an
     * episode that ends during the notice hands over to the next one, and a skip that ends
     * an episode by design does exactly that. Seeking then would drag the *new* episode to
     * a position belonging to the old one, which is the same class of bug as the
     * notification rewind that started all of this — an unasked-for jump, this time caused
     * by the button offered to undo one.
     *
     * Where the item has moved on, restoring the row is still the useful half: the position
     * is right again the next time that episode is opened.
     */
    fun undoJump(jump: ProgressJump) {
        scope.launch {
            val account = authRepository.account() ?: return@launch
            val loaded = stateHolder.nowPlaying.value
            val stillLoaded = loaded != null &&
                loaded.libraryItemId == jump.libraryItemId &&
                loaded.episodeId == jump.episodeId
            if (!stillLoaded) {
                withContext(Dispatchers.IO) { progressRepository.revertJumpIfUnmoved(account, jump) }
            } else if (undoesJump(jump, playerAbsoluteSec(), System.currentTimeMillis())) {
                withContext(Dispatchers.IO) { progressRepository.revertJump(account, jump, loaded.durationSec) }
                seekFor(jump.fromSec, SeekReasons.RESTORE)
            }
            stateHolder.clearJump(jump)
        }
    }

    fun dismissJump(jump: ProgressJump) = stateHolder.clearJump(jump)

    private fun withController(block: (MediaController) -> Unit) {
        scope.launch {
            block(controller())
            pushState()
        }
    }

    private companion object {
        const val POLL_MS = 500L

        /**
         * How long the transport will claim to be playing on the player's behalf.
         *
         * Long enough for a cold service start and a slow first byte over a poor
         * connection, short enough that a start which is never going to happen corrects
         * itself while the listener is still looking at the screen.
         */
        const val START_PROMISE_MS = 20_000L

        /** How long presses are allowed to accumulate before a seek is issued. */
        const val SEEK_SETTLE_MS = 350L

        /** How long the service ignores seeks after a scan ends. See [stopScan]. */
        const val SCAN_SETTLE_MS = 1_000L

        /** Chapter buttons fall back to a plain skip when an item has no chapters. */
        const val SKIP_BACK_FALLBACK_SEC = 30.0
        const val SKIP_FORWARD_FALLBACK_SEC = 30.0
    }
}

private fun scanItemKey(itemId: String, episodeId: String?) = "$itemId/${episodeId.orEmpty()}"
