package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * What a swipe down does to the screen. The screen only reads the finger. Whoever shows the
 * screen moves it, because only they have the screen under it.
 *
 * After [start] comes one [close] or one [stay], always.
 */
interface SwipeDownHandler {
    /** Whether a swipe may begin now: not while the screen is still on its way in or out. */
    fun canStart(): Boolean

    fun start()

    /** How far the finger is from where the swipe began, as a share of the screen's height. */
    fun move(fraction: Float)

    fun close()

    fun stay()
}

/**
 * Closes the screen with a swipe down that starts anywhere the finger has no other use.
 *
 * What is inside comes first. A child that takes the movement keeps it: the carousel turns its
 * page, the details scroll, a held seek button picks its speed. The seek bar takes only
 * sideways drags, and a scrub that begins a little steep must not close the player, so it opts
 * out as a whole with [blocksSwipeDown]. A sheet is a window of its own, and no touch in it
 * comes here.
 */
@Composable
internal fun Modifier.swipeDownToClose(gate: SwipeDownGate, handler: SwipeDownHandler?): Modifier {
    val current by rememberUpdatedState(handler)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    if (handler == null) return this
    return onGloballyPositioned { place[0] = it }.pointerInput(gate) {
        // The screen moves under the finger, so a position in the screen says nothing about
        // how far the finger went. The window stands still.
        fun PointerInputChange.inWindow(): Offset =
            place[0]?.takeIf { it.isAttached }?.localToWindow(position) ?: position

        awaitEachGesture {
            gate.blocked = false
            val down = awaitFirstDown(requireUnconsumed = false)
            // The seek bar has set this by now: a child sees the touch before its parent.
            if (gate.blocked) return@awaitEachGesture
            val target = current?.takeIf { it.canStart() } ?: return@awaitEachGesture

            val from = down.inWindow()
            val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, from) }
            var begun: Offset? = null
            var closes = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val at = change.inWindow()
                    velocity.addPosition(change.uptimeMillis, at)
                    val start = begun
                    if (start == null) {
                        if (!change.pressed || change.isConsumed) break
                        when (swipeIntent(at - from, viewConfiguration.touchSlop)) {
                            SwipeIntent.UNDECIDED -> Unit
                            SwipeIntent.OTHER -> break
                            SwipeIntent.DOWN -> {
                                begun = at
                                target.start()
                                change.consume()
                            }
                        }
                    } else {
                        val fraction = ((at.y - start.y) / size.height).coerceIn(0f, 1f)
                        val isLost = change.isConsumed
                        change.consume()
                        if (!change.pressed) {
                            closes = !isLost && closesOnRelease(fraction, velocity.calculateVelocity().y, this)
                            break
                        }
                        target.move(fraction)
                    }
                }
            } finally {
                // Also when the screen goes away under the finger.
                if (begun != null) if (closes) target.close() else target.stay()
            }
        }
    }
}

/** Set by a control that wants no swipe to begin on it. Read by [swipeDownToClose]. */
internal class SwipeDownGate {
    var blocked = false
}

internal val LocalSwipeDownGate = staticCompositionLocalOf { SwipeDownGate() }

/** A touch that begins here never closes the screen. */
@Composable
internal fun Modifier.blocksSwipeDown(): Modifier {
    val gate = LocalSwipeDownGate.current
    return pointerInput(gate) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            gate.blocked = true
        }
    }
}

internal enum class SwipeIntent { UNDECIDED, DOWN, OTHER }

/** What a finger that has [moved] this far means. Only a clear movement down is a swipe down. */
internal fun swipeIntent(moved: Offset, slop: Float): SwipeIntent = when {
    abs(moved.x) <= slop && abs(moved.y) <= slop -> SwipeIntent.UNDECIDED
    moved.y > slop && moved.y > abs(moved.x) * STEEPNESS -> SwipeIntent.DOWN
    else -> SwipeIntent.OTHER
}

/**
 * Whether the screen closes when the finger lifts [fraction] of the way down, at [velocityY].
 *
 * A finger on its way back up means "no", from however far. Otherwise a short flick closes, or
 * a slow drag of more than a quarter of the screen.
 */
internal fun closesOnRelease(fraction: Float, velocityY: Float, density: Density): Boolean = with(density) {
    when {
        velocityY <= -RETURN_SPEED.toPx() -> false
        velocityY >= FLICK_SPEED.toPx() -> fraction > 0f
        else -> fraction >= CLOSE_FRACTION
    }
}

private const val STEEPNESS = 1.5f
private const val CLOSE_FRACTION = 0.25f

/** Per second. */
private val RETURN_SPEED = 100.dp
private val FLICK_SPEED = 700.dp
