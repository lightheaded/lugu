package io.github.lightheaded.lugu.core.model

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * How far to jump back when playback resumes after a pause.
 *
 * Two rules, both aimed at the official app's headset complaints (app #1147, #1048,
 * #622, #230, #578):
 *
 *  1. The rewind is computed **once, at resume**, from how long the pause actually
 *     lasted — not applied at pause time. Rewinding on pause is what makes a position
 *     drift backwards a little on every pause until a book is minutes out of place.
 *  2. Every pause costs a little. Even a short pause breaks the thread of a sentence,
 *     and the listener wants the start of that sentence again. A pause under [FLOOR_SEC]
 *     gets [Settings.shortPauseRewindSec], one second by default: too small to lose a
 *     place, and enough to hear the last word again. The floor is there for the headset
 *     blips: some headsets send a pause and a play in the same moment, and the listener
 *     never noticed a pause. Those get the short rewind and no more, never the curve below.
 *     Each blip costs that one second, so a headset that blips often moves the place back
 *     by a second each time. The listener can set the short rewind to zero for such a
 *     headset (maintainer's decision, 13 December 2026, after "even a short pause should
 *     have a scrollback").
 *
 * From [FLOOR_SEC] on, the rewind starts at [Settings.minRewindSec] and grows with the
 * logarithm of the pause, to [Settings.maxRewindSec] at [Settings.fullRewindAfterSec]. With
 * the defaults: 3 s after a pause of 2 s, about 13 s after 30 s, about 21 s after 5 minutes,
 * and 30 s after an hour or more. There is no cliff edge: the curve starts at the minimum.
 *
 * All four amounts are settings. [rewindSeconds] reads them through [Settings.normalized],
 * so a stored value that makes no sense (a minimum above the maximum, a negative number)
 * cannot make the rewind jump forwards or run backwards.
 */
object SmartRewind {

    /** Pauses shorter than this are "short": they get the fixed short-pause rewind. */
    const val FLOOR_SEC = 2

    data class Settings(
        val enabled: Boolean = true,
        /** The rewind after a pause under [FLOOR_SEC]. Zero rewinds nothing for these. */
        val shortPauseRewindSec: Int = 1,
        /** The rewind after a pause of exactly [FLOOR_SEC]: where the curve starts. */
        val minRewindSec: Int = 3,
        /** The rewind after a pause of [fullRewindAfterSec] or more. */
        val maxRewindSec: Int = 30,
        /** Pause length at which the full [maxRewindSec] applies. */
        val fullRewindAfterSec: Int = 3_600,
    ) {
        /**
         * The same settings, made consistent: nothing negative, the maximum at least the
         * minimum, the short-pause rewind at most the minimum, and the full rewind after
         * the floor. Each one keeps the rewind growing with the pause.
         */
        fun normalized(): Settings {
            val min = minRewindSec.coerceAtLeast(0)
            return copy(
                minRewindSec = min,
                maxRewindSec = maxRewindSec.coerceAtLeast(min),
                shortPauseRewindSec = shortPauseRewindSec.coerceIn(0, min),
                fullRewindAfterSec = fullRewindAfterSec.coerceAtLeast(FLOOR_SEC + 1),
            )
        }

        companion object {
            /** One-tap choices for each setting, as in the other settings rows. */
            val SHORT_PAUSE_CHOICES = listOf(0, 1, 2, 3)
            val MIN_CHOICES = listOf(1, 2, 3, 5, 10)
            val MAX_CHOICES = listOf(10, 15, 20, 30, 45, 60, 90, 120)
            val FULL_AFTER_CHOICES = listOf(5 * 60, 15 * 60, 30 * 60, 60 * 60, 2 * 60 * 60, 4 * 60 * 60)
        }
    }

    /**
     * Seconds to rewind after a pause of [pausedForMs]. Always in [0, maxRewindSec], zero
     * for no pause, and never smaller for a longer pause.
     */
    fun rewindSeconds(pausedForMs: Long, settings: Settings = Settings()): Double {
        if (!settings.enabled || pausedForMs <= 0) return 0.0
        val s = settings.normalized()

        val pausedSec = pausedForMs / 1000.0
        if (pausedSec < FLOOR_SEC) return s.shortPauseRewindSec.toDouble()
        if (pausedSec >= s.fullRewindAfterSec) return s.maxRewindSec.toDouble()

        // Logarithmic from the floor: most of the useful resolution is in the first few
        // minutes, which is where real interruptions land.
        val fraction = ln(pausedSec / FLOOR_SEC) / ln(s.fullRewindAfterSec.toDouble() / FLOOR_SEC)
        val span = (s.maxRewindSec - s.minRewindSec).toDouble()
        return (s.minRewindSec + span * fraction).coerceIn(0.0, s.maxRewindSec.toDouble())
    }

    /**
     * The new position after resuming, clamped so a rewind can never run past the
     * start of the book.
     */
    fun resumePosition(
        currentSec: Double,
        pausedForMs: Long,
        settings: Settings = Settings(),
    ): Double = (currentSec - rewindSeconds(pausedForMs, settings)).coerceAtLeast(0.0)

    /**
     * Wording for the "Rewound 12s" notice. Null when nothing moved, so the UI stays quiet.
     *
     * Also null after a short pause. Its rewind is a second or so: the listener hears it
     * as the last word again, not as a lost place. A notice there would come up after every
     * short pause, and the notices that matter would be lost among them.
     */
    fun describe(pausedForMs: Long, settings: Settings = Settings()): String? {
        if (pausedForMs < FLOOR_SEC * 1000L) return null
        val seconds = rewindSeconds(pausedForMs, settings).roundToInt()
        return if (seconds <= 0) null else "Rewound ${seconds}s"
    }
}
