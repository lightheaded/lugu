package io.github.lightheaded.lugu.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.model.formatClock
import io.github.lightheaded.lugu.core.sync.PlayerSettings
import io.github.lightheaded.lugu.core.sync.ProgressJump
import io.github.lightheaded.lugu.playback.ContinuationNotice
import io.github.lightheaded.lugu.playback.PlaybackConnection
import io.github.lightheaded.lugu.playback.RewindNotice
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** What playback has to tell the listener, on whatever screen they are. */
@Composable
internal fun PlaybackNotices(snackbarHostState: SnackbarHostState, playback: PlaybackConnection) {
    val jump by playback.pendingJump.collectAsStateWithLifecycle()
    val rewind by playback.rewindNotice.collectAsStateWithLifecycle()
    val continuation by playback.continuation.collectAsStateWithLifecycle()
    val settings by playback.settings.collectAsStateWithLifecycle(initialValue = PlayerSettings())
    PlaybackNotices(
        snackbarHostState = snackbarHostState,
        noticeMillis = settings.noticeSeconds.coerceAtLeast(1) * 1000L,
        jump = jump,
        rewind = rewind,
        continuation = continuation,
        onUndoJump = playback::undoJump,
        onJumpGone = playback::dismissJump,
        onRewindGone = playback::dismissRewindNotice,
        onPlayCued = playback::playCued,
        onContinuationGone = playback::dismissContinuationNotice,
    )
}

/**
 * The three notices, with no player attached.
 *
 * A snackbar takes no layout space, so none of them moves the screen. The host shows one at a
 * time, and two can come together: a resume can rewind and adopt a position in one moment. The
 * second waits for its turn, and its time on screen starts only then. If the clock ran while
 * it waited, it would be gone before anybody saw it.
 *
 * Nothing is collected while the app is off the screen, so a notice from that time shows when
 * the listener comes back, and says how long ago it was (see [noticeText]).
 */
@Composable
internal fun PlaybackNotices(
    snackbarHostState: SnackbarHostState,
    noticeMillis: Long,
    jump: ProgressJump?,
    rewind: RewindNotice?,
    continuation: ContinuationNotice?,
    onUndoJump: (ProgressJump) -> Unit,
    onJumpGone: (ProgressJump) -> Unit,
    onRewindGone: (RewindNotice) -> Unit,
    onPlayCued: (ContinuationNotice) -> Unit,
    onContinuationGone: (ContinuationNotice) -> Unit,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    val turn = remember { Mutex() }

    /** True when the listener pressed the action. */
    suspend fun show(what: String, atMs: Long, action: String?): Boolean = turn.withLock {
        // The crash offer waits for an answer, and these notices cannot wait behind it.
        snackbarHostState.yieldCrashPrompt()
        withTimeoutOrNull(noticeMillis) {
            snackbarHostState.showSnackbar(
                message = noticeText(what, atMs, nowMs()),
                actionLabel = action,
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        } == SnackbarResult.ActionPerformed
    }

    LaunchedEffect(jump, noticeMillis) {
        val notice = jump ?: return@LaunchedEffect
        val what = "${notice.reason ?: "Jumped"} from ${formatClock(notice.fromSec)} to ${formatClock(notice.toSec)}"
        if (show(what, notice.atMs, "Undo")) onUndoJump(notice) else onJumpGone(notice)
    }

    LaunchedEffect(rewind, noticeMillis) {
        val notice = rewind ?: return@LaunchedEffect
        show(notice.text, notice.atMs, action = null)
        onRewindGone(notice)
    }

    /*
     * Something the listener did not choose is loaded, and it says so. A cued suggestion has
     * a Play button, because a book that waits in silence looks the same as playback that
     * stopped for no reason. One that started on its own gives only its reason: the transport
     * already offers the way to stop it.
     */
    LaunchedEffect(continuation, noticeMillis) {
        val notice = continuation ?: return@LaunchedEffect
        val what = continuationText(notice)
        val play = what != null && show(what, notice.atMs, "Play".takeIf { notice.cued })
        if (play) onPlayCued(notice) else onContinuationGone(notice)
    }
}

/** What a continuation says, or null when the queue already said it and nothing is owed. */
internal fun continuationText(notice: ContinuationNotice): String? = when {
    notice.cued -> notice.reason?.let { "$it — ready to play" } ?: "Ready to play"
    else -> notice.reason
}

/** The message, with its age when it shows late: "Rewound 12s · 2 min ago". */
internal fun noticeText(what: String, atMs: Long, nowMs: Long): String {
    val minutes = (nowMs - atMs) / 60_000L
    val age = when {
        minutes < 1 -> return what
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        minutes < 48 * 60 -> "1 day ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
    return "$what · $age"
}
