package io.github.lightheaded.lugu.core.model

import java.math.BigDecimal
import java.math.RoundingMode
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
 *     and the listener wants the start of that sentence again. A pause under
 *     [Settings.shortPauseUnderMs] (2 s by default) gets [Settings.shortPauseRewindMs],
 *     one second by default: too small to lose a place, and enough to hear the last word
 *     again. The short-pause length is there for the headset
 *     blips: some headsets send a pause and a play in the same moment, and the listener
 *     never noticed a pause. Those get the short rewind and no more, never the curve below.
 *     Each blip costs that one second, so a headset that blips often moves the place back
 *     by a second each time. The listener can set the short rewind to zero for such a
 *     headset (maintainer's decision, 13 December 2026, after "even a short pause should
 *     have a scrollback").
 *
 * From [Settings.shortPauseUnderMs] on, the rewind starts at [Settings.minRewindMs] and grows
 * with the logarithm of the pause, to [Settings.maxRewindMs] at [Settings.fullRewindAfterMs]. With
 * the defaults: 3 s after a pause of 2 s, about 13 s after 30 s, about 21 s after 5 minutes,
 * and 30 s after an hour or more. There is no cliff edge: the curve starts at the minimum.
 *
 * All five amounts are settings, kept in milliseconds. Under one second they take fractions
 * (0.25 s, 0.5 s); from one second up they are whole seconds (see [snapMs]). The maintainer
 * asked for fractions on 13 December 2026, for the short rewinds and the short-pause length.
 * [rewindSeconds] reads the settings through [Settings.normalized], so a stored value that makes no sense (a minimum above the maximum, a negative number)
 * cannot make the rewind jump forwards or run backwards.
 */
object SmartRewind {

    /** The shortest "short pause" a setting may ask for. The curve divides by it. */
    const val MIN_SHORT_PAUSE_UNDER_MS = 100

    /** The longest "short pause" a setting may ask for. */
    const val MAX_SHORT_PAUSE_UNDER_MS = 60_000

    data class Settings(
        val enabled: Boolean = true,
        /** The rewind after a pause under [shortPauseUnderMs]. Zero rewinds nothing for these. */
        val shortPauseRewindMs: Int = 1_000,
        /** The rewind after a pause of exactly [shortPauseUnderMs]: where the curve starts. */
        val minRewindMs: Int = 3_000,
        /** The rewind after a pause of [fullRewindAfterMs] or more. */
        val maxRewindMs: Int = 30_000,
        /** Pauses shorter than this are "short": they get the fixed [shortPauseRewindMs]. */
        val shortPauseUnderMs: Int = 2_000,
        /** Pause length at which the full [maxRewindMs] applies. */
        val fullRewindAfterMs: Int = 3_600_000,
    ) {
        /**
         * The same settings, made consistent: nothing negative, the maximum at least the
         * minimum, the short-pause rewind at most the minimum, a short-pause length above
         * zero, and the full rewind at least a second after it. Each one keeps the rewind
         * growing with the pause, and keeps the curve away from a division by zero.
         */
        fun normalized(): Settings {
            val min = minRewindMs.coerceAtLeast(0)
            val under = shortPauseUnderMs.coerceIn(MIN_SHORT_PAUSE_UNDER_MS, MAX_SHORT_PAUSE_UNDER_MS)
            return copy(
                minRewindMs = min,
                maxRewindMs = maxRewindMs.coerceAtLeast(min),
                shortPauseRewindMs = shortPauseRewindMs.coerceIn(0, min),
                shortPauseUnderMs = under,
                fullRewindAfterMs = fullRewindAfterMs.coerceAtLeast(under + 1_000),
            )
        }

        companion object {
            /**
             * One-tap choices for each setting, as in the other settings rows. Fractions only
             * under a second, as [snapMs] allows. A typed value can be anything else in range,
             * and a value that no chip matches shows in the field with no chip selected.
             */
            val SHORT_PAUSE_CHOICES = listOf(0, 250, 500, 750, 1_000, 2_000, 3_000, 5_000)
            val MIN_CHOICES = listOf(500, 1_000, 2_000, 3_000, 5_000, 10_000)
            val MAX_CHOICES = listOf(10, 15, 20, 30, 45, 60, 90, 120).map { it * 1_000 }
            val SHORT_PAUSE_UNDER_CHOICES = listOf(500, 1_000, 2_000, 3_000, 5_000)
            val FULL_AFTER_CHOICES =
                listOf(5 * 60, 15 * 60, 30 * 60, 60 * 60, 2 * 60 * 60, 4 * 60 * 60).map { it * 1_000 }
        }
    }

    /**
     * Seconds to rewind after a pause of [pausedForMs]. Always in [0, maxRewindMs], zero
     * for no pause, and never smaller for a longer pause. Not rounded: the seek uses the
     * amount to the millisecond.
     */
    fun rewindSeconds(pausedForMs: Long, settings: Settings = Settings()): Double {
        if (!settings.enabled || pausedForMs <= 0) return 0.0
        val s = settings.normalized()

        if (pausedForMs < s.shortPauseUnderMs) return s.shortPauseRewindMs / 1000.0
        if (pausedForMs >= s.fullRewindAfterMs) return s.maxRewindMs / 1000.0

        // Logarithmic from the short-pause length: most of the useful resolution is in the
        // first few minutes, which is where real interruptions land.
        val fraction = ln(pausedForMs.toDouble() / s.shortPauseUnderMs) /
            ln(s.fullRewindAfterMs.toDouble() / s.shortPauseUnderMs)
        val span = (s.maxRewindMs - s.minRewindMs).toDouble()
        return ((s.minRewindMs + span * fraction) / 1000.0).coerceIn(0.0, s.maxRewindMs / 1000.0)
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
     * The amount is written by the rule of [snapMs]: "Rewound 0.5s", "Rewound 3s".
     *
     * Also null after a short pause. Its rewind is a second or so: the listener hears it
     * as the last word again, not as a lost place. A notice there would come up after every
     * short pause, and the notices that matter would be lost among them.
     */
    fun describe(pausedForMs: Long, settings: Settings = Settings()): String? {
        if (pausedForMs < settings.normalized().shortPauseUnderMs) return null
        return describeSeconds(rewindSeconds(pausedForMs, settings))
    }

    /** "Rewound 0.75s", "Rewound 13s", or null when the amount rounds to nothing. */
    fun describeSeconds(seconds: Double): String? {
        val ms = snapMs((seconds * 1000).roundToInt())
        return if (ms <= 0) null else "Rewound ${formatSecondsText(ms)}s"
    }

    /**
     * The one rule for an amount: under one second, steps of 0.01 s; from one second up,
     * whole seconds. 0.257 s is 0.26 s, 0.996 s is 1 s, 1.5 s is 2 s. Every setter and the
     * text field use it, so no path stores 1.5 s.
     */
    fun snapMs(ms: Int): Int {
        if (ms <= 0) return 0
        val hundredths = (ms + 5) / 10 * 10
        return if (hundredths < 1_000) hundredths else (ms + 500) / 1_000 * 1_000
    }

    /**
     * The number part of an amount, without the unit: "0.25", "0.5", "1", "30". No trailing
     * zeros, and always a point: the text does not change with the phone's language.
     */
    fun formatSecondsText(ms: Int): String =
        BigDecimal(ms).movePointLeft(3).stripTrailingZeros().toPlainString()

    /**
     * Reads a typed amount in seconds: "0.5", "0,5", ".5", "2", "2." with spaces around it.
     * Returns the milliseconds after [snapMs], or null for anything that is not a plain
     * positive number (letters, a sign, two separators, an exponent, nothing at all). The
     * caller clamps the range; this only reads the number.
     */
    fun parseSecondsInput(text: String): Int? {
        val trimmed = text.trim().replace(',', '.')
        if (!INPUT.matches(trimmed)) return null
        val normalized = when {
            trimmed.startsWith(".") -> "0$trimmed"
            trimmed.endsWith(".") -> trimmed.dropLast(1)
            else -> trimmed
        }
        val seconds = normalized.toBigDecimalOrNull() ?: return null
        // A day is far beyond any setting; above it the number is only noise to clamp.
        if (seconds > BigDecimal(86_400)) return snapMs(86_400_000)
        val ms = seconds.movePointRight(3).setScale(0, RoundingMode.HALF_UP).toInt()
        return snapMs(ms)
    }

    private val INPUT = Regex("""^(\d+(\.\d*)?|\.\d+)$""")
}
