package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaProgress
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.BrowseKind
import org.junit.Test

/**
 * The sort, filter and search of the author, series, narrator and collection pages.
 *
 * The rules themselves are pinned in `ListControlsTest`. These pin what each page feeds
 * them: the number a series page reads, and the arrival order a collection keeps.
 */
class ItemGroupShapeTest {

    private fun row(
        id: String,
        title: String,
        series: String? = null,
        seriesTitle: String? = null,
        sequence: Double? = null,
        author: String? = null,
        finished: Boolean = false,
    ) = LibraryRow(
        item = LibraryItem(
            id = id,
            libraryId = "lib_books",
            mediaType = MediaType.BOOK,
            title = title,
            authorName = author,
            seriesName = series,
            seriesTitle = seriesTitle,
            seriesSequence = sequence,
        ),
        progress = if (finished) {
            MediaProgress(libraryItemId = id, progress = 1.0, isFinished = true)
        } else {
            null
        },
    )

    private fun seriesPage(name: String, rows: List<LibraryRow>, sort: ItemSort = ItemSort.SERIES) =
        shapeItemGroup(rows, sort, ListFilter.ALL, "") { index, row ->
            groupPageFacts(BrowseKind.SERIES, name, index, row, lastPlayedAtMs = 0L)
        }.map { it.item.title }

    @Test
    fun `a series page orders by the number this series gives the book`() {
        // The shared book is #1 of The Breakwater and #3 of The Tidelands. Its first series'
        // number would put it first on The Tidelands' page.
        val rows = listOf(
            row("a", "Shared Volume", series = "The Breakwater #1, The Tidelands #3"),
            row("b", "Tidelands Two", series = "The Tidelands #2"),
            row("c", "Tidelands Four", series = "The Tidelands #4"),
        )

        assertThat(seriesPage("The Tidelands", rows))
            .containsExactly("Tidelands Two", "Shared Volume", "Tidelands Four").inOrder()
    }

    @Test
    fun `a series page puts a half volume between its neighbours and the unnumbered last`() {
        val rows = listOf(
            row("x", "Riverton Stories", series = "Riverton"),
            row("b", "Riverton Dusk", series = "Riverton #2"),
            row("h", "Riverton Interlude", series = "Riverton #1.5"),
            row("a", "Riverton Dawn", series = "Riverton #1"),
        )

        assertThat(seriesPage("Riverton", rows))
            .containsExactly("Riverton Dawn", "Riverton Interlude", "Riverton Dusk", "Riverton Stories")
            .inOrder()
    }

    @Test
    fun `an author page groups by the first series and ends with the books in none`() {
        val rows = listOf(
            row("s", "A Standalone", author = "James T. R. Corven"),
            row("w", "Lighthouse Wakes", seriesTitle = "The Breakwater", sequence = 1.0),
            row("f", "Lighthouse Falls", seriesTitle = "The Breakwater", sequence = 2.0),
        )

        val order = shapeItemGroup(rows.reversed(), ItemSort.SERIES, ListFilter.ALL, "") { index, row ->
            groupPageFacts(BrowseKind.AUTHORS, "James T. R. Corven", index, row, lastPlayedAtMs = 0L)
        }.map { it.item.title }

        assertThat(order).containsExactly("Lighthouse Wakes", "Lighthouse Falls", "A Standalone").inOrder()
    }

    @Test
    fun `the filter and the search apply on a group page too`() {
        val rows = listOf(
            row("w", "Lighthouse Wakes", seriesTitle = "The Breakwater", sequence = 1.0, finished = true),
            row("f", "Lighthouse Falls", seriesTitle = "The Breakwater", sequence = 2.0),
        )
        val facts = { index: Int, r: LibraryRow ->
            groupPageFacts(BrowseKind.NARRATORS, "Jefferson Vale", index, r, lastPlayedAtMs = 0L)
        }

        assertThat(shapeItemGroup(rows, ItemSort.SERIES, ListFilter.FINISHED, "", facts).map { it.item.id })
            .containsExactly("w")
        assertThat(shapeItemGroup(rows, ItemSort.SERIES, ListFilter.ALL, "falls", facts).map { it.item.id })
            .containsExactly("f")
    }

    @Test
    fun `a collection keeps its own order until another is picked`() {
        val rows = listOf(row("c", "Charlie"), row("a", "Alpha"), row("b", "Bravo"))
        val facts = { index: Int, r: LibraryRow ->
            r.facts(isDownloaded = false, lastPlayedAtMs = 0L).copy(position = index)
        }

        assertThat(shapeItemGroup(rows, ItemSort.ARRANGED, ListFilter.ALL, "", facts).map { it.item.title })
            .containsExactly("Charlie", "Alpha", "Bravo").inOrder()
        assertThat(shapeItemGroup(rows, ItemSort.TITLE, ListFilter.ALL, "", facts).map { it.item.title })
            .containsExactly("Alpha", "Bravo", "Charlie").inOrder()
    }

    @Test
    fun `an author page does not offer to sort by author`() {
        assertThat(groupSortOptions(BrowseKind.AUTHORS).map { it.id }).doesNotContain(ItemSort.AUTHOR.id)
        assertThat(groupSortOptions(BrowseKind.SERIES).map { it.id }).contains(ItemSort.AUTHOR.id)
        // The default is first, so the menu reads from the order the page opens in.
        assertThat(groupSortOptions(BrowseKind.NARRATORS).first().id).isEqualTo(ItemSort.SERIES.id)
        assertThat(COLLECTION_SORT_OPTIONS.first().id).isEqualTo(ItemSort.ARRANGED.id)
    }

    @Test
    fun `an empty group page says why`() {
        assertThat(itemGroupEmptyLine(false, 0, "", ListFilter.ALL, "None")).isEqualTo("Loading…")
        assertThat(itemGroupEmptyLine(true, 0, "", ListFilter.ALL, "None")).isEqualTo("None")
        assertThat(itemGroupEmptyLine(true, 4, " dusk ", ListFilter.ALL, "None"))
            .isEqualTo("Nothing here matches “dusk”.")
        assertThat(itemGroupEmptyLine(true, 4, "", ListFilter.FINISHED, "None"))
            .isEqualTo("Nothing here is “Finished”.")
    }

    @Test
    fun `a page of podcasts only does not claim a series order`() {
        // A podcast is in no series, so every row would tie under a chip that says otherwise.
        assertThat(groupSortOptions(BrowseKind.AUTHORS, hasBooks = false).map { it.id })
            .doesNotContain(ItemSort.SERIES.id)
        assertThat(effectiveGroupSort(ItemSort.SERIES, hasBooks = false)).isEqualTo(ItemSort.TITLE)
        assertThat(effectiveGroupSort(ItemSort.SERIES, hasBooks = true)).isEqualTo(ItemSort.SERIES)
        assertThat(effectiveGroupSort(ItemSort.DURATION, hasBooks = false)).isEqualTo(ItemSort.DURATION)
    }
}
