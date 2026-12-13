package io.github.lightheaded.lugu.playback

/**
 * How far each jump of a scan goes. The listener picks it while they hold a seek button,
 * by sliding the finger up the picker that opens above the button.
 *
 * The three steps cover the three distances a listener looks for: a sentence that was missed
 * (10 s), the last few minutes (1 min), and the place where they fell asleep, which can be an
 * hour or more back (10 min).
 */
enum class ScanSpeed(val stepSec: Double, val label: String, val spoken: String) {
    TEN_SECONDS(10.0, "10 s", "10 seconds"),
    ONE_MINUTE(60.0, "1 min", "1 minute"),
    TEN_MINUTES(600.0, "10 min", "10 minutes"),
    ;

    companion object {
        /** Every hold starts here, so a short hold stays a fine search. */
        val START = TEN_SECONDS
    }
}

/**
 * One jump of a scan, for the label that confirms it on screen.
 *
 * [stepSec] is the distance this jump moved, which is less than the picked step at an edge.
 * [totalSec] is signed: how far the scan now is from where the search started, negative
 * behind it. [atEdge] is true when the scan reached the start, or the stop short of the end,
 * and moves no further; [stepSec] is then 0.
 *
 * [atMs] is when the jump was made, on the `SystemClock.elapsedRealtime` clock, and
 * [nextInMs] is how long after [atMs] the next jump is due, or null when no jump follows.
 * The scan loop waits for exactly that moment, and the screen draws its countdown from the
 * same two numbers on the same clock, so the bar is full when the jump lands.
 */
data class ScanJump(
    val forward: Boolean,
    val stepSec: Double,
    val totalSec: Double,
    val atEdge: Boolean = false,
    val atMs: Long = 0L,
    val nextInMs: Long? = null,
)

/**
 * Hold a seek button to scan: the player jumps a step, plays a short slice, and jumps again,
 * so the listener hears where they are and lets go at the place they want.
 *
 * The step is the [ScanSpeed] the listener picked. Each step starts from the last target, not
 * from where the audio got to, so a scan back moves back the whole step and does not lose the
 * slice it just played.
 *
 * Kept apart from the player so the pace can be argued about in a test.
 */
internal object ScanPlan {

    /**
     * How long each slice plays before the next jump. Long enough to hear a sentence, so the
     * listener can tell whether they know it.
     */
    const val SLICE_MS = 1_500L

    /**
     * How close to the end a forward scan stops. Past the service's finished tail (20 s), so
     * a scan never marks a book as finished or ends it into the next one.
     */
    const val END_MARGIN_SEC = 30.0

    /**
     * How long after a scan ends another scan of the same item still counts as the same
     * search. A listener who looks for their place holds, listens, and holds again, often in
     * the other direction. The history gets one entry for the whole search: from where it
     * started to where it ended.
     */
    const val MERGE_WINDOW_MS = 15_000L

    /**
     * How long to wait after a jump made at [jumpAtMs] when it is now [nowMs]: the rest of
     * [SLICE_MS], so the time the seek took is not added to the slice. The jumps then come at
     * a fixed pace, which is the pace the countdown on screen shows.
     */
    fun waitAfterJump(jumpAtMs: Long, nowMs: Long): Long = (jumpAtMs + SLICE_MS - nowMs).coerceIn(0L, SLICE_MS)

    /**
     * The next target from [fromSec], whole-item seconds, or null when the scan is at its
     * edge: the start going back, or [END_MARGIN_SEC] before the end going forward.
     */
    fun nextTarget(fromSec: Double, forward: Boolean, stepSec: Double, durationSec: Double): Double? {
        if (forward) {
            val limit = (durationSec - END_MARGIN_SEC).coerceAtLeast(0.0)
            if (fromSec >= limit) return null
            return minOf(fromSec + stepSec, limit)
        }
        if (fromSec <= 0.0) return null
        return maxOf(fromSec - stepSec, 0.0)
    }

    /**
     * Whether a scan that starts at [nowMs] continues the search that ended at [endedAtMs]
     * on [endedItemKey]. A scan of another item, or one after [MERGE_WINDOW_MS], is a new
     * search.
     */
    fun continuesSearch(endedItemKey: String, endedAtMs: Long, itemKey: String, nowMs: Long): Boolean =
        endedItemKey == itemKey && nowMs - endedAtMs in 0..MERGE_WINDOW_MS
}
