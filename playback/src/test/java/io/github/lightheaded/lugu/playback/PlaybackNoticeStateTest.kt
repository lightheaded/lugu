package io.github.lightheaded.lugu.playback

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.sync.ProgressJump
import org.junit.Test

/** Which notices are still true by the time somebody sees them. */
class PlaybackNoticeStateTest {

    private val holder = PlaybackStateHolder()

    private fun item(id: String) = NowPlaying(
        libraryItemId = id, episodeId = null, title = id, author = null, coverUrl = null, durationSec = 100.0,
        tracks = emptyList(), chapters = emptyList(), ledgerId = id, isTranscoded = false,
    )

    @Test
    fun `a notice goes when another item is loaded`() {
        holder.set(item("first"))
        holder.setRewindNotice("Rewound 12s")
        holder.setContinuationNotice("second", null, "Next in the series", cued = true)
        holder.set(item("second"))
        assertThat(holder.rewindNotice.value).isNull()
        assertThat(holder.continuation.value).isNotNull()

        holder.set(item("third"))
        assertThat(holder.continuation.value).isNull()
    }

    @Test
    fun `ready to play goes when it plays, and a reason stays`() {
        holder.setContinuationNotice("second", null, "Next in the series", cued = true)
        holder.clearCuedNotice()
        assertThat(holder.continuation.value).isNull()

        holder.setContinuationNotice("second", null, "Next in the series", cued = false)
        holder.clearCuedNotice()
        assertThat(holder.continuation.value).isNotNull()
    }

    @Test
    fun `putting one notice away leaves the newer one`() {
        val old = ProgressJump("book", null, 1.0, 200.0, atMs = 5L)
        val newer = ProgressJump("book", null, 300.0, 900.0, atMs = 6L)
        holder.setJump(newer)
        holder.clearJump(old)
        assertThat(holder.pendingJump.value).isEqualTo(newer)
    }

    @Test
    fun `a jump is stamped when it is announced`() {
        holder.setJump(ProgressJump("book", null, 1.0, 200.0))
        assertThat(holder.pendingJump.value!!.atMs).isGreaterThan(0L)
    }
}
