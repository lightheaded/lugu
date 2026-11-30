package io.github.lightheaded.lugu.feature.player

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.playback.ScanJump
import io.github.lightheaded.lugu.playback.ScanSpeed
import org.junit.Test

/** The finger picks the scan speed by how far it moved up from where it pressed. */
class ScanSpeedPickerTest {

    private val step = 100f

    @Test
    fun `the finger where it pressed scans in 10 second steps`() {
        assertThat(speedForRise(0f, step)).isEqualTo(ScanSpeed.TEN_SECONDS)
        assertThat(speedForRise(49f, step)).isEqualTo(ScanSpeed.TEN_SECONDS)
    }

    @Test
    fun `each row up is the next speed, and the nearest row wins`() {
        assertThat(speedForRise(51f, step)).isEqualTo(ScanSpeed.ONE_MINUTE)
        assertThat(speedForRise(100f, step)).isEqualTo(ScanSpeed.ONE_MINUTE)
        assertThat(speedForRise(151f, step)).isEqualTo(ScanSpeed.TEN_MINUTES)
    }

    @Test
    fun `a finger past either end keeps the speed at that end`() {
        assertThat(speedForRise(-400f, step)).isEqualTo(ScanSpeed.TEN_SECONDS)
        assertThat(speedForRise(1_000f, step)).isEqualTo(ScanSpeed.TEN_MINUTES)
    }

    @Test
    fun `a jump says which way it went and how far`() {
        assertThat(scanJumpText(ScanJump(forward = false, stepSec = 60.0, totalSec = -60.0))).isEqualTo("Rewound 1 min")
        assertThat(scanJumpText(ScanJump(forward = true, stepSec = 10.0, totalSec = 10.0))).isEqualTo("Skipped 10 s")
        assertThat(scanJumpText(ScanJump(forward = false, stepSec = 600.0, totalSec = -600.0))).isEqualTo("Rewound 10 min")
        // Cut short at an edge.
        assertThat(scanJumpText(ScanJump(forward = false, stepSec = 90.0, totalSec = -90.0))).isEqualTo("Rewound 1 min 30 s")
    }

    @Test
    fun `a scan at an edge says so`() {
        assertThat(scanJumpText(ScanJump(forward = false, stepSec = 0.0, totalSec = -300.0, atEdge = true)))
            .isEqualTo("At the start")
        assertThat(scanJumpText(ScanJump(forward = true, stepSec = 0.0, totalSec = 300.0, atEdge = true)))
            .isEqualTo("Near the end")
    }

    @Test
    fun `the total is the distance from where the search started`() {
        assertThat(scanTotalText(ScanJump(forward = false, stepSec = 60.0, totalSec = -720.0))).isEqualTo("12 min back")
        assertThat(scanTotalText(ScanJump(forward = true, stepSec = 10.0, totalSec = 30.0))).isEqualTo("30 s ahead")
        assertThat(scanTotalText(ScanJump(forward = true, stepSec = 600.0, totalSec = 4_200.0))).isEqualTo("1 h 10 min ahead")
        assertThat(scanTotalText(ScanJump(forward = true, stepSec = 10.0, totalSec = 0.0))).isEqualTo("Where you started")
    }
}
