package io.github.lightheaded.lugu.core.model

import com.google.common.truth.Truth.assertThat
import kotlin.random.Random
import org.junit.Test

class SmartRewindTest {

    private val settings = SmartRewind.Settings()
    private val max = settings.maxRewindMs / 1000.0

    @Test
    fun `no pause rewinds nothing`() {
        assertThat(SmartRewind.rewindSeconds(0)).isEqualTo(0.0)
        assertThat(SmartRewind.rewindSeconds(-5_000)).isEqualTo(0.0)
    }

    @Test
    fun `a pause under two seconds rewinds one second`() {
        assertThat(SmartRewind.rewindSeconds(100)).isEqualTo(1.0)
        assertThat(SmartRewind.rewindSeconds(1_000)).isEqualTo(1.0)
        assertThat(SmartRewind.rewindSeconds(1_999)).isEqualTo(1.0)
    }

    @Test
    fun `a pause of two seconds rewinds three, with no cliff after it`() {
        assertThat(SmartRewind.rewindSeconds(2_000)).isEqualTo(3.0)
        assertThat(SmartRewind.rewindSeconds(2_100)).isIn(com.google.common.collect.Range.open(3.0, 3.5))
    }

    @Test
    fun `half a minute away costs about thirteen seconds`() {
        assertThat(SmartRewind.rewindSeconds(30_000)).isWithin(0.1).of(12.75)
    }

    @Test
    fun `an hour away rewinds the full thirty seconds, and longer does not rewind more`() {
        assertThat(SmartRewind.rewindSeconds(3_600_000)).isEqualTo(30.0)
        assertThat(SmartRewind.rewindSeconds(48 * 3_600_000L)).isEqualTo(30.0)
    }

    /** Longer away must never mean less rewind — the curve has to be monotonic. */
    @Test
    fun `rewind never decreases as the pause lengthens`() {
        assertMonotonic(settings)
    }

    @Test
    fun `rewind stays within bounds for any input`() {
        val random = Random(seed = 99)
        repeat(5_000) {
            val pause = random.nextLong(-10_000, 100L * 3_600_000)
            val rewind = SmartRewind.rewindSeconds(pause)
            assertThat(rewind).isAtLeast(0.0)
            assertThat(rewind).isAtMost(max)
        }
    }

    @Test
    fun `the listener's own amounts shape the curve`() {
        val own = SmartRewind.Settings(
            shortPauseRewindMs = 2_000,
            minRewindMs = 5_000,
            maxRewindMs = 60_000,
            fullRewindAfterMs = 15 * 60_000,
        )

        assertThat(SmartRewind.rewindSeconds(1_000, own)).isEqualTo(2.0)
        assertThat(SmartRewind.rewindSeconds(2_000, own)).isEqualTo(5.0)
        assertThat(SmartRewind.rewindSeconds(15 * 60_000L, own)).isEqualTo(60.0)
        assertThat(SmartRewind.rewindSeconds(3_600_000, own)).isEqualTo(60.0)
        // Halfway along the logarithm, halfway between the two amounts.
        val halfway = (2.0 * Math.sqrt(450.0) * 1000).toLong()
        assertThat(SmartRewind.rewindSeconds(halfway, own)).isWithin(0.1).of(32.5)
        assertMonotonic(own)
    }

    @Test
    fun `a short-pause rewind of zero leaves a short pause where it was`() {
        val off = SmartRewind.Settings(shortPauseRewindMs = 0)
        assertThat(SmartRewind.rewindSeconds(1_500, off)).isEqualTo(0.0)
        assertThat(SmartRewind.rewindSeconds(2_000, off)).isEqualTo(3.0)
    }

    @Test
    fun `settings that make no sense are made consistent, never a rewind that runs backwards`() {
        val odd = SmartRewind.Settings(
            shortPauseRewindMs = 10_000,
            minRewindMs = 20_000,
            maxRewindMs = 5_000,
            fullRewindAfterMs = 1_000,
        )
        val fixed = odd.normalized()

        assertThat(fixed.maxRewindMs).isAtLeast(fixed.minRewindMs)
        assertThat(fixed.shortPauseRewindMs).isAtMost(fixed.minRewindMs)
        assertThat(fixed.fullRewindAfterMs).isGreaterThan(fixed.shortPauseUnderMs)
        assertMonotonic(odd)

        val negative = SmartRewind.Settings(shortPauseRewindMs = -1, minRewindMs = -3, maxRewindMs = -30)
        assertThat(SmartRewind.rewindSeconds(1_000, negative)).isEqualTo(0.0)
        assertThat(SmartRewind.rewindSeconds(3_600_000, negative)).isEqualTo(0.0)
    }

    @Test
    fun `resuming near the start never seeks before zero`() {
        assertThat(SmartRewind.resumePosition(currentSec = 3.0, pausedForMs = 24 * 3_600_000L))
            .isEqualTo(0.0)
        assertThat(SmartRewind.resumePosition(currentSec = 0.0, pausedForMs = 24 * 3_600_000L))
            .isEqualTo(0.0)
    }

    @Test
    fun `disabling the feature rewinds nothing however long the pause`() {
        val off = SmartRewind.Settings(enabled = false)
        assertThat(SmartRewind.rewindSeconds(1_000, off)).isEqualTo(0.0)
        assertThat(SmartRewind.rewindSeconds(24 * 3_600_000L, off)).isEqualTo(0.0)
    }

    @Test
    fun `the notice stays quiet after a short pause and when nothing moved`() {
        assertThat(SmartRewind.describe(1_000)).isNull()
        assertThat(SmartRewind.describe(2_000)).isEqualTo("Rewound 3s")
        assertThat(SmartRewind.describe(3_600_000)).isEqualTo("Rewound 30s")
        assertThat(SmartRewind.describe(3_600_000, SmartRewind.Settings(enabled = false))).isNull()
    }

    @Test
    fun `fractional amounts shape the curve to the millisecond`() {
        val fine = SmartRewind.Settings(
            shortPauseRewindMs = 250,
            minRewindMs = 750,
            maxRewindMs = 20_000,
            shortPauseUnderMs = 500,
        )

        assertThat(SmartRewind.rewindSeconds(100, fine)).isEqualTo(0.25)
        assertThat(SmartRewind.rewindSeconds(499, fine)).isEqualTo(0.25)
        assertThat(SmartRewind.rewindSeconds(500, fine)).isEqualTo(0.75)
        assertThat(SmartRewind.rewindSeconds(600, fine)).isIn(com.google.common.collect.Range.open(0.75, 1.5))
        assertThat(SmartRewind.rewindSeconds(3_600_000, fine)).isEqualTo(20.0)
        // The seek gets the amount itself, not one rounded to a second.
        assertThat(SmartRewind.resumePosition(currentSec = 10.0, pausedForMs = 200, settings = fine))
            .isEqualTo(9.75)
        assertMonotonic(fine)
    }

    @Test
    fun `a short-pause length of zero, or the full rewind at it, never breaks the curve`() {
        val zero = SmartRewind.Settings(shortPauseUnderMs = 0)
        assertThat(zero.normalized().shortPauseUnderMs).isEqualTo(SmartRewind.MIN_SHORT_PAUSE_UNDER_MS)
        assertMonotonic(zero)

        val same = SmartRewind.Settings(shortPauseUnderMs = 5_000, fullRewindAfterMs = 5_000)
        assertThat(same.normalized().fullRewindAfterMs).isEqualTo(6_000)
        repeat(100) { step ->
            val rewind = SmartRewind.rewindSeconds(step * 100L, same)
            assertThat(rewind.isNaN()).isFalse()
            assertThat(rewind).isAtMost(30.0)
        }
        assertMonotonic(same)
    }

    @Test
    fun `the notice writes fractions under a second and whole seconds above`() {
        val fine = SmartRewind.Settings(minRewindMs = 500, shortPauseUnderMs = 500)
        assertThat(SmartRewind.describe(400, fine)).isNull()
        assertThat(SmartRewind.describe(500, fine)).isEqualTo("Rewound 0.5s")
        assertThat(SmartRewind.describe(30_000)).isEqualTo("Rewound 13s")
        assertThat(SmartRewind.describeSeconds(2.5)).isEqualTo("Rewound 3s")
        assertThat(SmartRewind.describeSeconds(0.75)).isEqualTo("Rewound 0.75s")
        assertThat(SmartRewind.describeSeconds(0.004)).isNull()
        assertThat(SmartRewind.describeSeconds(0.0)).isNull()
    }

    @Test
    fun `amounts snap to hundredths under a second and to whole seconds above`() {
        assertThat(SmartRewind.snapMs(-5)).isEqualTo(0)
        assertThat(SmartRewind.snapMs(0)).isEqualTo(0)
        assertThat(SmartRewind.snapMs(250)).isEqualTo(250)
        assertThat(SmartRewind.snapMs(257)).isEqualTo(260)
        assertThat(SmartRewind.snapMs(994)).isEqualTo(990)
        assertThat(SmartRewind.snapMs(995)).isEqualTo(1_000)
        assertThat(SmartRewind.snapMs(1_499)).isEqualTo(1_000)
        assertThat(SmartRewind.snapMs(1_500)).isEqualTo(2_000)
        assertThat(SmartRewind.snapMs(30_000)).isEqualTo(30_000)
    }

    @Test
    fun `typed amounts take a point or a comma and nothing that is not a number`() {
        assertThat(SmartRewind.parseSecondsInput("0.5")).isEqualTo(500)
        assertThat(SmartRewind.parseSecondsInput("0,25")).isEqualTo(250)
        assertThat(SmartRewind.parseSecondsInput(" .75 ")).isEqualTo(750)
        assertThat(SmartRewind.parseSecondsInput("2.")).isEqualTo(2_000)
        assertThat(SmartRewind.parseSecondsInput("3")).isEqualTo(3_000)
        assertThat(SmartRewind.parseSecondsInput("0")).isEqualTo(0)
        assertThat(SmartRewind.parseSecondsInput("0.333")).isEqualTo(330)
        assertThat(SmartRewind.parseSecondsInput("1,5")).isEqualTo(2_000)
        assertThat(SmartRewind.parseSecondsInput("1.4")).isEqualTo(1_000)
        assertThat(SmartRewind.parseSecondsInput("99999999999")).isEqualTo(86_400_000)

        listOf("", " ", ".", ",", "abc", "-1", "+1", "1.2.3", "1,2,3", "1e3", "0x10", "1 5", "NaN")
            .forEach { assertThat(SmartRewind.parseSecondsInput(it)).isNull() }
    }

    @Test
    fun `amounts are written without trailing zeros and with a point`() {
        assertThat(SmartRewind.formatSecondsText(250)).isEqualTo("0.25")
        assertThat(SmartRewind.formatSecondsText(500)).isEqualTo("0.5")
        assertThat(SmartRewind.formatSecondsText(1_000)).isEqualTo("1")
        assertThat(SmartRewind.formatSecondsText(30_000)).isEqualTo("30")
        assertThat(SmartRewind.formatSecondsText(0)).isEqualTo("0")
    }

    @Test
    fun `each preset is a snapped value`() {
        val presets = with(SmartRewind.Settings) {
            SHORT_PAUSE_CHOICES + MIN_CHOICES + MAX_CHOICES + SHORT_PAUSE_UNDER_CHOICES
        }
        presets.forEach { assertThat(SmartRewind.snapMs(it)).isEqualTo(it) }
    }

    private fun assertMonotonic(settings: SmartRewind.Settings) {
        var previous = 0.0
        var pauseMs = 0L
        while (pauseMs < 8 * 3_600_000L) {
            val current = SmartRewind.rewindSeconds(pauseMs, settings)
            assertThat(current).isAtLeast(previous)
            previous = current
            pauseMs += if (pauseMs < 10_000) 100 else 5_000
        }
    }
}

class MediaButtonClassifierTest {

    @Test
    fun `a pause followed immediately by play is a glitch, not a real pause`() {
        val classifier = MediaButtonClassifier()

        assertThat(classifier.classify(MediaButton.PAUSE, atMs = 1_000, isPlaying = true))
            .isEqualTo(MediaIntent.Pause)
        // The headset stuttered; the listener never paused.
        assertThat(classifier.classify(MediaButton.PLAY, atMs = 1_120, isPlaying = false))
            .isEqualTo(MediaIntent.PauseGlitch)
    }

    @Test
    fun `a genuine pause and later resume is a real play`() {
        val classifier = MediaButtonClassifier()

        classifier.classify(MediaButton.PAUSE, atMs = 1_000, isPlaying = true)
        assertThat(classifier.classify(MediaButton.PLAY, atMs = 40_000, isPlaying = false))
            .isEqualTo(MediaIntent.Play)
    }

    @Test
    fun `a repeated identical event from one physical press is dropped`() {
        val classifier = MediaButtonClassifier()

        assertThat(classifier.classify(MediaButton.NEXT, atMs = 500, isPlaying = true))
            .isEqualTo(MediaIntent.SkipForward)
        assertThat(classifier.classify(MediaButton.NEXT, atMs = 520, isPlaying = true))
            .isEqualTo(MediaIntent.Duplicate)
        // Far enough apart to be a deliberate second press.
        assertThat(classifier.classify(MediaButton.NEXT, atMs = 1_200, isPlaying = true))
            .isEqualTo(MediaIntent.SkipForward)
    }

    @Test
    fun `play pause resolves against the current playback state`() {
        val classifier = MediaButtonClassifier()

        assertThat(classifier.classify(MediaButton.PLAY_PAUSE, atMs = 0, isPlaying = true))
            .isEqualTo(MediaIntent.Pause)
        assertThat(classifier.classify(MediaButton.PLAY_PAUSE, atMs = 30_000, isPlaying = false))
            .isEqualTo(MediaIntent.Play)
    }

    @Test
    fun `the classifier tracks how long the pause has lasted`() {
        val classifier = MediaButtonClassifier()

        assertThat(classifier.pausedForMs(1_000)).isNull()
        classifier.classify(MediaButton.PAUSE, atMs = 1_000, isPlaying = true)
        assertThat(classifier.isPaused).isTrue()
        assertThat(classifier.pausedForMs(61_000)).isEqualTo(60_000)

        classifier.classify(MediaButton.PLAY, atMs = 61_000, isPlaying = false)
        assertThat(classifier.isPaused).isFalse()
        assertThat(classifier.pausedForMs(62_000)).isNull()
    }

    /**
     * A stream of glitch pairs. Headset play and pause reach the player directly, so each
     * pair is a real pause of a fraction of a second. Each costs the short-pause rewind and
     * no more: never the curve, and never a long pause made of many short ones. With the
     * short-pause rewind set to zero, a storm moves nothing.
     */
    @Test
    fun `a storm of glitch pairs costs the short rewind each, and nothing when it is off`() {
        val classifier = MediaButtonClassifier()
        var withDefault = 0.0
        var withOff = 0.0
        val off = SmartRewind.Settings(shortPauseRewindMs = 0)
        var now = 0L

        repeat(50) {
            classifier.classify(MediaButton.PAUSE, atMs = now, isPlaying = true)
            now += 100
            val intent = classifier.classify(MediaButton.PLAY, atMs = now, isPlaying = false)
            assertThat(intent).isEqualTo(MediaIntent.PauseGlitch)
            withDefault += SmartRewind.rewindSeconds(100)
            withOff += SmartRewind.rewindSeconds(100, off)
            now += 5_000
        }

        assertThat(withDefault).isEqualTo(50.0)
        assertThat(withOff).isEqualTo(0.0)
    }
}
