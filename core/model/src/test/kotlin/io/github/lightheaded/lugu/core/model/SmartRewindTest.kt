package io.github.lightheaded.lugu.core.model

import com.google.common.truth.Truth.assertThat
import kotlin.random.Random
import org.junit.Test

class SmartRewindTest {

    private val settings = SmartRewind.Settings()
    private val max = settings.maxRewindSec.toDouble()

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
            shortPauseRewindSec = 2,
            minRewindSec = 5,
            maxRewindSec = 60,
            fullRewindAfterSec = 15 * 60,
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
        val off = SmartRewind.Settings(shortPauseRewindSec = 0)
        assertThat(SmartRewind.rewindSeconds(1_500, off)).isEqualTo(0.0)
        assertThat(SmartRewind.rewindSeconds(2_000, off)).isEqualTo(3.0)
    }

    @Test
    fun `settings that make no sense are made consistent, never a rewind that runs backwards`() {
        val odd = SmartRewind.Settings(
            shortPauseRewindSec = 10,
            minRewindSec = 20,
            maxRewindSec = 5,
            fullRewindAfterSec = 1,
        )
        val fixed = odd.normalized()

        assertThat(fixed.maxRewindSec).isAtLeast(fixed.minRewindSec)
        assertThat(fixed.shortPauseRewindSec).isAtMost(fixed.minRewindSec)
        assertThat(fixed.fullRewindAfterSec).isGreaterThan(SmartRewind.FLOOR_SEC)
        assertMonotonic(odd)

        val negative = SmartRewind.Settings(shortPauseRewindSec = -1, minRewindSec = -3, maxRewindSec = -30)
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
        val off = SmartRewind.Settings(shortPauseRewindSec = 0)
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
