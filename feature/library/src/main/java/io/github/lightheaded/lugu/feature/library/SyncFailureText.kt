package io.github.lightheaded.lugu.feature.library

import io.github.lightheaded.lugu.core.api.AuthExpiredException
import io.github.lightheaded.lugu.core.download.DownloadQueued

/**
 * What the status line says when a sync could not run because the sign-in ended.
 *
 * The raw message was "Not signed in", which reads as if the library were gone. It is not:
 * the mirror still reads and the downloads still play. The note says so, and says where
 * the sign-in is, because the screen that offered it may already have been dismissed.
 */
internal const val SESSION_ENDED_NOTE =
    "Your session ended. Downloads still play. To sync, sign in again in Settings → Accounts."

/**
 * The same for an action somebody pressed: a download, a change to a collection, a fetch
 * of new episodes. It names no action, because one sentence serves every button, and it
 * says "this" so that it reads as the answer to the press that showed it.
 */
internal const val SESSION_ENDED_ACTION_NOTE =
    "Your session ended. To do this, sign in again in Settings → Accounts. Downloads still play."

/**
 * What a download tap says when the server could not be reached.
 *
 * The tap did not fail: the item is in the queue, and it starts by itself. So the words
 * say "queued" and what it waits for, and never the network stack's own words, such as
 * an unresolved host name.
 */
internal const val QUEUED_OFFLINE_NOTE = "Queued. The download starts when the phone is online again."

/** The same for a tap during a session that ended. */
internal const val QUEUED_SIGN_IN_NOTE =
    "Queued. The download starts after you sign in again in Settings → Accounts."

/** The note for a download tap, or null when the download simply went into the queue. */
internal fun queuedNote(outcome: DownloadQueued): String? = when (outcome) {
    DownloadQueued.QUEUED -> null
    DownloadQueued.WAITING_FOR_NETWORK -> QUEUED_OFFLINE_NOTE
    DownloadQueued.WAITING_FOR_SIGN_IN -> QUEUED_SIGN_IN_NOTE
}

/**
 * What "Refresh cover" says when it could not ask the server. The cover on screen stays, and
 * the words say so, because a listener with no signal must not think it is gone.
 */
internal const val COVER_NOT_REFRESHED_NOTE =
    "Could not reach the server. The cover stays as it is."

/** What "Refresh cover" says when the server answered and the new cover is in place. */
internal const val COVER_REFRESHED_NOTE = "Cover refreshed"

/** The text for a failed "Refresh cover": an ended session, or no server. */
internal fun coverRefreshFailureText(failure: Throwable): String =
    if (failure.isSessionEnded()) SESSION_ENDED_ACTION_NOTE else COVER_NOT_REFRESHED_NOTE

/** The text for a failed sync: the ended session in words, anything else as it came. */
internal fun syncFailureText(failure: Throwable, fallback: String): String =
    if (failure.isSessionEnded()) SESSION_ENDED_NOTE else failure.message ?: fallback

/** The text for an action that failed, by the same rule as [syncFailureText]. */
internal fun actionFailureText(failure: Throwable, fallback: String): String =
    if (failure.isSessionEnded()) SESSION_ENDED_ACTION_NOTE else failure.message ?: fallback

/**
 * Only a real lapse. A sign-in that changed during a refresh is a moment's race, and no
 * account at all is not an ended session: telling either one that "your session ended"
 * would be untrue. Those keep their own words.
 */
private fun Throwable.isSessionEnded(): Boolean = this is AuthExpiredException && isSessionEnded
