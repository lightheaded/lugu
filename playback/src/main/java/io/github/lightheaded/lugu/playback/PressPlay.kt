package io.github.lightheaded.lugu.playback

import androidx.media3.common.Player

/**
 * One press on Play, as the app sends it.
 *
 * After a playback error the player is idle. It still holds the item and the place, but it
 * does nothing until somebody prepares it. So a press on an idle player that holds an item
 * prepares it first. Through a `MediaController` that also takes the old error away at once,
 * and the button shows Pause while the audio loads.
 *
 * It cannot load twice. The session prepares an idle player on a play command as well, and by
 * then this prepare has already moved the player out of idle. A retry that comes later finds
 * the same, and `prepare` does nothing on a player that is not idle.
 *
 * An empty player is left alone. The play command is then the question that starts a playback
 * resumption, and [ResumptionGate] decides what goes in.
 */
internal fun pressPlay(player: Player) {
    if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
    player.play()
}
