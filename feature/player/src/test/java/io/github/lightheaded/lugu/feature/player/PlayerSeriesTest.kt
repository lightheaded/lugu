package io.github.lightheaded.lugu.feature.player

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.SeriesPosition
import io.github.lightheaded.lugu.core.sync.BrowseKind
import org.junit.Test

/** The series line on the player: what it says, and the page it opens. */
class PlayerSeriesTest {

    @Test
    fun `a numbered book says its number and how many books of the series the library holds`() {
        assertThat(seriesLineText(SeriesPosition("The Breakwater", 2.0, bookCount = 3)))
            .isEqualTo("The Breakwater · Book 2 of 3")
        assertThat(seriesLineText(SeriesPosition("The Breakwater", 3.0, bookCount = 3)))
            .isEqualTo("The Breakwater · Book 3 of 3")
    }

    @Test
    fun `a half number keeps its fraction`() {
        assertThat(seriesLineText(SeriesPosition("Riverton", 1.5, bookCount = 3)))
            .isEqualTo("Riverton · Book 1.5 of 3")
    }

    @Test
    fun `a number above the count gives the number alone, never book 8 of 3`() {
        assertThat(seriesLineText(SeriesPosition("Riverton", 8.0, bookCount = 3))).isEqualTo("Riverton · Book 8")
    }

    @Test
    fun `an unknown count gives the number alone`() {
        assertThat(seriesLineText(SeriesPosition("Riverton", 2.0, bookCount = 0))).isEqualTo("Riverton · Book 2")
    }

    @Test
    fun `a series with no numbers says how many books it holds, and one book says only the name`() {
        assertThat(seriesLineText(SeriesPosition("The Tidelands", null, bookCount = 4)))
            .isEqualTo("The Tidelands · 4 books")
        assertThat(seriesLineText(SeriesPosition("The Tidelands", null, bookCount = 1))).isEqualTo("The Tidelands")
        assertThat(seriesLineText(SeriesPosition("The Tidelands", null, bookCount = 0))).isEqualTo("The Tidelands")
    }

    @Test
    fun `the line opens the series page by its name, and a book in two series shows the first`() {
        val line = seriesLine(
            listOf(SeriesPosition("The Breakwater", 1.0, 2), SeriesPosition("The Tidelands", 3.0, 5)),
            seriesName = "The Breakwater #1, The Tidelands #3",
        )

        assertThat(line).isEqualTo(
            SeriesLine("The Breakwater · Book 1 of 2", PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater")),
        )
    }

    @Test
    fun `with no membership yet, the rendered name stands in, and its number is not part of the link`() {
        val line = seriesLine(emptyList(), seriesName = "The Breakwater #2")

        assertThat(line).isEqualTo(
            SeriesLine("The Breakwater · Book 2", PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater")),
        )
    }

    @Test
    fun `a book in no series has no line`() {
        assertThat(seriesLine(emptyList(), seriesName = null)).isNull()
        assertThat(seriesLine(emptyList(), seriesName = "  ")).isNull()
    }
}
