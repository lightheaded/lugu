package io.github.lightheaded.lugu.playback

import io.github.lightheaded.lugu.core.model.AudioTrack
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.core.model.SleepMode
import io.github.lightheaded.lugu.core.model.SleepTimerState
import io.github.lightheaded.lugu.core.sync.ProgressJump
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What is loaded in the player right now, shared between the service and the UI. */
data class NowPlaying(
    val libraryItemId: String,
    val episodeId: String?,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val durationSec: Double,
    val tracks: List<AudioTrack>,
    val chapters: List<Chapter>,
    val ledgerId: String,
    val isTranscoded: Boolean,
    /** Set when the item started before the server was asked about its position. */
    val positionCheck: PositionCheck? = null,
    /**
     * Set when a finished item started again from 0: its stored position before the
     * restart. The first position this session writes clears the finished mark and records
     * the jump in the history. See [PlayStartPoints].
     */
    val restartedFromSec: Double? = null,
)

/** Why the player is holding something the listener did not pick. */
data class ContinuationNotice(val reason: String?, val cued: Boolean)

/**
 * Playback context that outlives any single MediaItem.
 *
 * ExoPlayer knows about a playlist of files; it does not know which book that is,
 * which session is recording the listening, or where the chapter boundaries fall.
 * That lives here, in one process-wide place both the service and the UI read.
 */
@Singleton
class PlaybackStateHolder @Inject constructor() {
    /** The play request in flight, which the service's resumption must not overwrite. */
    internal val playRequests = PlayRequests()

    /** Why the next seek happens, so the position history can say more than "seek". */
    internal val seekReasons = SeekReasons()

    /**
     * True while a seek button is held and the player scans, and for a moment after.
     *
     * A scan seeks every slice. The service must not record each of those as a jump, save
     * the position each time, or rewind on resume when the scan starts a paused player. The
     * connection records the whole scan as one jump instead.
     */
    @Volatile var scanning: Boolean = false

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _sleepTimer = MutableStateFlow(SleepTimerState())

    /** The sleep timer lives app-side, not in the audio pipeline, so it also works when casting. */
    val sleepTimer: StateFlow<SleepTimerState> = _sleepTimer.asStateFlow()

    /** Whole-book position at which the timer was armed; a duration counts from here. */
    @Volatile var sleepArmedAtPositionSec: Double = 0.0
        private set

    private val _rewindNotice = MutableStateFlow<String?>(null)

    /** "Rewound 12s" after a resume, so an automatic correction is never invisible. */
    val rewindNotice: StateFlow<String?> = _rewindNotice.asStateFlow()

    private val _pendingJump = MutableStateFlow<ProgressJump?>(null)

    /** A position adopted from another device, waiting to be shown to the user with an undo. */
    val pendingJump: StateFlow<ProgressJump?> = _pendingJump.asStateFlow()

    private val _continuation = MutableStateFlow<ContinuationNotice?>(null)

    /**
     * What lugu moved on to at the end of a book, and whether it started it.
     *
     * Something loaded into the player that the listener did not choose has to say so.
     * The alternative is a book they never picked playing in a dark car with no
     * explanation of where it came from.
     */
    val continuation: StateFlow<ContinuationNotice?> = _continuation.asStateFlow()

    fun set(nowPlaying: NowPlaying?) {
        _nowPlaying.value = nowPlaying
    }

    /**
     * A large seek the listener may not have meant — including one from a notification
     * button. Offered as an undo rather than silently applied.
     */
    fun setUndoableJump(jump: ProgressJump) {
        _pendingJump.value = jump
    }

    fun setJump(jump: ProgressJump?) {
        _pendingJump.value = jump
    }

    fun clearJump() {
        _pendingJump.update { null }
    }

    fun armSleepTimer(mode: SleepMode?, atPositionSec: Double) {
        sleepArmedAtPositionSec = atPositionSec
        _sleepTimer.value = SleepTimerState(mode = mode)
    }

    fun updateSleepTimer(remainingSec: Double?, isFading: Boolean) {
        val current = _sleepTimer.value
        if (current.remainingSec == remainingSec && current.isFading == isFading) return
        _sleepTimer.value = current.copy(remainingSec = remainingSec, isFading = isFading)
    }

    fun clearSleepTimer() {
        _sleepTimer.value = SleepTimerState()
    }

    /**
     * @param reason why this followed the last thing, or null when the queue said so
     *   plainly and no explanation is owed.
     * @param cued true when it is loaded but waiting to be started.
     */
    fun setContinuationNotice(reason: String?, cued: Boolean) {
        _continuation.value = ContinuationNotice(reason = reason, cued = cued)
    }

    fun clearContinuationNotice() {
        _continuation.value = null
    }

    fun setRewindNotice(text: String?) {
        _rewindNotice.value = text
    }

    fun clearRewindNotice() {
        _rewindNotice.value = null
    }
}
