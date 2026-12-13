package io.github.lightheaded.lugu.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Holding a seek button scans through the book. These pin its pace and its edges. */
class ScanPlanTest {

    @Test
    fun `the speeds are 10 seconds, 1 minute and 10 minutes, in that order`() {
        assertThat(ScanSpeed.entries.map(ScanSpeed::stepSec)).isEqualTo(listOf(10.0, 60.0, 600.0))
        assertThat(ScanSpeed.START).isEqualTo(ScanSpeed.TEN_SECONDS)
    }

    @Test
    fun `a slice is long enough to hear a sentence`() {
        assertThat(ScanPlan.SLICE_MS).isAtLeast(1_000L)
    }

    @Test
    fun `a second hold soon after on the same item continues the search`() {
        assertThat(ScanPlan.continuesSearch("a", endedAtMs = 1_000L, itemKey = "a", nowMs = 5_000L)).isTrue()
        assertThat(
            ScanPlan.continuesSearch("a", endedAtMs = 1_000L, itemKey = "a", nowMs = 1_000L + ScanPlan.MERGE_WINDOW_MS),
        ).isTrue()
    }

    @Test
    fun `a hold on another item, or after the window, is a new search`() {
        assertThat(ScanPlan.continuesSearch("a", endedAtMs = 1_000L, itemKey = "b", nowMs = 2_000L)).isFalse()
        assertThat(
            ScanPlan.continuesSearch("a", endedAtMs = 1_000L, itemKey = "a", nowMs = 1_001L + ScanPlan.MERGE_WINDOW_MS),
        ).isFalse()
    }

    @Test
    fun `a scan back moves the whole step from the last target`() {
        assertThat(ScanPlan.nextTarget(100.0, forward = false, stepSec = 15.0, durationSec = 3600.0))
            .isEqualTo(85.0)
    }

    @Test
    fun `a scan back stops at the start`() {
        assertThat(ScanPlan.nextTarget(3.0, forward = false, stepSec = 5.0, durationSec = 3600.0))
            .isEqualTo(0.0)
        assertThat(ScanPlan.nextTarget(0.0, forward = false, stepSec = 5.0, durationSec = 3600.0))
            .isNull()
    }

    @Test
    fun `a scan forward stops short of the end, so the book is never finished by it`() {
        val limit = 3600.0 - ScanPlan.END_MARGIN_SEC

        assertThat(ScanPlan.nextTarget(limit - 10.0, forward = true, stepSec = 60.0, durationSec = 3600.0))
            .isEqualTo(limit)
        assertThat(ScanPlan.nextTarget(limit, forward = true, stepSec = 60.0, durationSec = 3600.0))
            .isNull()
    }

    @Test
    fun `a forward scan in an item shorter than the margin does not move`() {
        assertThat(ScanPlan.nextTarget(0.0, forward = true, stepSec = 5.0, durationSec = 20.0))
            .isNull()
    }

    @Test
    fun `the wait after a jump is what is left of the slice, so the pace stays fixed`() {
        assertThat(ScanPlan.waitAfterJump(jumpAtMs = 10_000L, nowMs = 10_000L)).isEqualTo(ScanPlan.SLICE_MS)
        // A seek that took 200 ms comes out of the slice, not on top of it.
        assertThat(ScanPlan.waitAfterJump(jumpAtMs = 10_000L, nowMs = 10_200L)).isEqualTo(ScanPlan.SLICE_MS - 200L)
    }

    @Test
    fun `a jump that is already late waits for nothing, and a clock that went back waits one slice`() {
        assertThat(ScanPlan.waitAfterJump(jumpAtMs = 10_000L, nowMs = 10_000L + ScanPlan.SLICE_MS + 50L)).isEqualTo(0L)
        assertThat(ScanPlan.waitAfterJump(jumpAtMs = 10_000L, nowMs = 9_000L)).isEqualTo(ScanPlan.SLICE_MS)
    }
}
