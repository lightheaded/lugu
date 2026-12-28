package io.github.lightheaded.lugu.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Play after a playback error loads the same item again, once, at the same place. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class PressPlayTest {

    private class FakePlayer(
        private var playback: Int,
        private val items: Int,
        private var wantsToPlay: Boolean = false,
        private var error: PlaybackException? = null,
    ) : SimpleBasePlayer(android.os.Looper.getMainLooper()) {
        var prepares = 0
        var seeks = 0

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(List(items) { MediaItemData.Builder("item-$it").setDurationUs(600_000_000).build() })
            .setPlaybackState(playback)
            .setPlayWhenReady(wantsToPlay, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlayerError(error)
            .setContentPositionMs(if (items > 0) 42_000L else 0L)
            .build()

        override fun handlePrepare(): ListenableFuture<*> {
            prepares++
            error = null
            playback = if (items > 0) Player.STATE_BUFFERING else Player.STATE_ENDED
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            wantsToPlay = playWhenReady
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            seeks++
            return Futures.immediateVoidFuture()
        }
    }

    private fun failed() = FakePlayer(
        playback = Player.STATE_IDLE,
        items = 1,
        // An error leaves the intent to play as it was.
        wantsToPlay = true,
        error = PlaybackException("no network", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
    )

    @Test
    fun `play after an error prepares the player and keeps the place`() {
        val player = failed()

        pressPlay(player)

        assertThat(player.prepares).isEqualTo(1)
        assertThat(player.seeks).isEqualTo(0)
        assertThat(player.playerError).isNull()
        assertThat(player.playbackState).isEqualTo(Player.STATE_BUFFERING)
        assertThat(player.playWhenReady).isTrue()
        assertThat(player.currentPosition).isEqualTo(42_000L)
    }

    @Test
    fun `the session's own handling of the same press does not load a second time`() {
        val player = failed()

        pressPlay(player)
        Util.handlePlayButtonAction(player)

        assertThat(player.prepares).isEqualTo(1)
    }

    @Test
    fun `an empty player is not prepared, so the resumption still decides`() {
        val player = FakePlayer(playback = Player.STATE_IDLE, items = 0)

        pressPlay(player)

        assertThat(player.prepares).isEqualTo(0)
        assertThat(player.playbackState).isEqualTo(Player.STATE_IDLE)
        assertThat(player.playWhenReady).isTrue()
    }

    @Test
    fun `a paused player only plays`() {
        val player = FakePlayer(playback = Player.STATE_READY, items = 1)

        pressPlay(player)

        assertThat(player.prepares).isEqualTo(0)
        assertThat(player.playWhenReady).isTrue()
    }
}
