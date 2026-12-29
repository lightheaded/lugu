package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import org.junit.Test

class SameBookHintsTest {

    private fun row(id: String, series: String?, narrator: String? = "Jefferson Vale", hours: Double = 9.5) = LibraryRow(
        LibraryItem(
            id = id,
            libraryId = "lib",
            mediaType = MediaType.BOOK,
            title = "Lighthouse Wakes",
            narratorName = narrator,
            seriesName = series,
            durationSec = hours * 3600,
        ),
        null,
    )

    @Test
    fun `the abridged one of two books with one number gets a hint, and the others get none`() {
        val rows = listOf(
            row("full", "The Breakwater #1"),
            row("short", "The Breakwater #1", hours = 3.0),
            row("second", "The Breakwater #2"),
        )

        assertThat(sameBookHints(rows, "The Breakwater", abridged = setOf("short", "second")))
            .containsExactly("short", "Abridged")
    }

    @Test
    fun `a missing narrator is said beside another copy`() {
        val rows = listOf(row("a", "The Breakwater #1"), row("b", "The Breakwater #1", narrator = " ", hours = 0.0))

        assertThat(sameBookHints(rows, "The Breakwater", emptySet()))
            .containsExactly("b", "Narrator unknown")
    }

    /** Two books with no number are two books nobody numbered, not two copies of one. */
    @Test
    fun `books with no number are not copies`() {
        val rows = listOf(row("a", "The Breakwater"), row("b", "The Breakwater"))

        assertThat(sameBookHints(rows, "The Breakwater", emptySet())).isEmpty()
    }

    @Test
    fun `the number of another series does not count`() {
        val rows = listOf(
            row("a", "The Breakwater #1, The Tidelands #3"),
            row("b", "The Breakwater #2, The Tidelands #3"),
        )

        val abridged = setOf("a", "b")
        assertThat(sameBookHints(rows, "The Breakwater", abridged)).isEmpty()
        assertThat(sameBookHints(rows, "The Tidelands", abridged)).hasSize(2)
    }
}
