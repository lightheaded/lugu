package io.github.lightheaded.lugu

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import io.github.lightheaded.lugu.feature.player.SwipeDownHandler

/**
 * Turns a swipe down on [entry]'s screen into the system's own predictive back.
 *
 * The `NavHost` already answers that gesture: it draws the screen under this one, plays the
 * pop animation as far as the gesture has come, and finishes or returns when it ends. The
 * swipe is one more source of the same events, so there is one way out and one animation.
 *
 * [easing] is the one the pop animation runs on. The host turns progress into animation time,
 * and the easing bends time into distance, so the bend is taken out here (see [timeFor]).
 * Without that the screen would run ahead of the finger.
 */
@Composable
internal fun rememberSwipeBack(entry: NavBackStackEntry, easing: Easing): SwipeDownHandler? {
    val dispatcher = (LocalActivity.current as? NavigationEventDispatcherOwner)?.navigationEventDispatcher ?: return null
    val input = remember(dispatcher) { DirectNavigationEventInput() }
    DisposableEffect(dispatcher, input) {
        dispatcher.addInput(input)
        onDispose { dispatcher.removeInput(input) }
    }
    return remember(entry, input, easing) {
        object : SwipeDownHandler {
            // Only a settled screen. A second swipe while the first one closes the player
            // would go back once more, from the screen under it.
            override fun canStart() = entry.lifecycle.currentState == Lifecycle.State.RESUMED

            override fun start() = input.backStarted(event(0f))

            override fun move(fraction: Float) = input.backProgressed(event(easing.timeFor(fraction)))

            override fun close() = input.backCompleted()

            override fun stay() = input.backCancelled()
        }
    }
}

private fun event(progress: Float) = NavigationEvent(swipeEdge = NavigationEvent.EDGE_NONE, progress = progress)

/** The time at which this easing has come [distance] of the way: the easing, read backwards. */
internal fun Easing.timeFor(distance: Float): Float {
    if (distance <= 0f) return 0f
    if (distance >= 1f) return 1f
    var low = 0f
    var high = 1f
    repeat(16) {
        val middle = (low + high) / 2
        if (transform(middle) < distance) low = middle else high = middle
    }
    return (low + high) / 2
}
