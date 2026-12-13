package io.github.lightheaded.lugu.feature.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SettingsFormatTest {

    @Test
    fun `seconds carry a space before the unit`() {
        assertThat(formatSeconds(5)).isEqualTo("5 s")
        assertThat(formatSeconds(30)).isEqualTo("30 s")
    }

    @Test
    fun `whole minutes read as minutes`() {
        assertThat(formatSeconds(60)).isEqualTo("1 min")
        assertThat(formatSeconds(120)).isEqualTo("2 min")
        assertThat(formatSeconds(300)).isEqualTo("5 min")
    }

    /** "1.5 min" would be a figure to work out; ninety seconds is not. */
    @Test
    fun `minutes that do not divide evenly stay in seconds`() {
        assertThat(formatSeconds(45)).isEqualTo("45 s")
        assertThat(formatSeconds(90)).isEqualTo("90 s")
    }

    @Test
    fun `milliseconds show fractions under a second, with no trailing zero`() {
        assertThat(formatMillis(250)).isEqualTo("0.25 s")
        assertThat(formatMillis(500)).isEqualTo("0.5 s")
        assertThat(formatMillis(750)).isEqualTo("0.75 s")
        assertThat(formatMillis(1_000)).isEqualTo("1 s")
        assertThat(formatMillis(30_000)).isEqualTo("30 s")
        assertThat(formatMillis(120_000)).isEqualTo("2 min")
    }

    @Test
    fun `a typed amount snaps and clamps, and text that is not a number is refused`() {
        val range = 0..600_000
        assertThat(readTypedAmount("0,5", range)).isEqualTo(500)
        assertThat(readTypedAmount("0.257", range)).isEqualTo(260)
        assertThat(readTypedAmount("1.5", range)).isEqualTo(2_000)
        assertThat(readTypedAmount("9000", range)).isEqualTo(600_000)
        assertThat(readTypedAmount("0.05", 100..60_000)).isEqualTo(100)
        assertThat(readTypedAmount("two", range)).isNull()
        assertThat(readTypedAmount("", range)).isNull()
        assertThat(readTypedAmount("-1", range)).isNull()
    }
}
