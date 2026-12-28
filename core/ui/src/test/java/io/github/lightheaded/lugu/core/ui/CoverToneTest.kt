package io.github.lightheaded.lugu.core.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The tone behind a cover: steady for one item, and different enough across a grid. */
class CoverToneTest {

    @Test
    fun `an item keeps its tone`() {
        // Written out, so that a change of the rule shows here and not as a new colour on
        // every cover of a library.
        assertThat(listOf("a", "b", "c", "d").map(::coverToneIndex)).containsExactly(1, 2, 3, 0).inOrder()
    }

    @Test
    fun `any seed has a tone, also an empty one`() {
        val seeds = listOf("", "polygenelubricants", "li_lighthouse") + (0..200).map { "li_$it" }
        assertThat(seeds.map(::coverToneIndex).toSet()).isEqualTo((0 until TONE_COUNT).toSet())
    }

    @Test
    fun `the tone comes from the theme, and the glyph is not the colour behind it`() {
        for (colors in listOf(lightColorScheme(), darkColorScheme())) {
            val tones = listOf("a", "b", "c", "d").map { coverTone(it, colors) }
            assertThat(tones.map { it.container }).containsExactly(
                colors.secondaryContainer,
                colors.tertiaryContainer,
                colors.surfaceVariant,
                colors.primaryContainer,
            )
            tones.forEach { assertThat(it.glyph).isNotEqualTo(it.container) }
        }
    }
}
