package io.github.lightheaded.lugu.feature.player

import android.view.HapticFeedbackConstants
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The bar over the scan picker fills from one jump to the next, and each jump ticks.
 *
 * The bar reads the jump's own time and interval, which the scan loop also waits on, so these
 * pin the arithmetic: empty at the jump, full when the next one is due, never past either end.
 */
class ScanCountdownTest {

    private val slice = 1_500L

    @Test
    fun `the bar is empty at the jump and full when the next jump is due`() {
        assertThat(scanCountdown(nowMs = 10_000L, atMs = 10_000L, intervalMs = slice)).isEqualTo(0f)
        assertThat(scanCountdown(nowMs = 10_750L, atMs = 10_000L, intervalMs = slice)).isWithin(1e-6f).of(0.5f)
        assertThat(scanCountdown(nowMs = 11_500L, atMs = 10_000L, intervalMs = slice)).isEqualTo(1f)
    }

    @Test
    fun `a late frame keeps the bar full, and a frame before the jump keeps it empty`() {
        assertThat(scanCountdown(nowMs = 13_000L, atMs = 10_000L, intervalMs = slice)).isEqualTo(1f)
        assertThat(scanCountdown(nowMs = 9_000L, atMs = 10_000L, intervalMs = slice)).isEqualTo(0f)
    }

    @Test
    fun `no interval reads as full rather than dividing by zero`() {
        assertThat(scanCountdown(nowMs = 10_000L, atMs = 10_000L, intervalMs = 0L)).isEqualTo(1f)
    }

    @Test
    fun `a jump ticks with the segment tick on Android 14 and the clock tick before it`() {
        assertThat(scanTickFeedback(34)).isEqualTo(HapticFeedbackConstants.SEGMENT_TICK)
        assertThat(scanTickFeedback(36)).isEqualTo(HapticFeedbackConstants.SEGMENT_TICK)
        assertThat(scanTickFeedback(33)).isEqualTo(HapticFeedbackConstants.CLOCK_TICK)
        assertThat(scanTickFeedback(26)).isEqualTo(HapticFeedbackConstants.CLOCK_TICK)
    }
}
