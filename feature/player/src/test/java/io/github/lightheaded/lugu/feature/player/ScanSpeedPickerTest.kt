package io.github.lightheaded.lugu.feature.player

import com.google.common.truth.Truth.assertThat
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
}
