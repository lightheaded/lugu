package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListControls
import io.github.lightheaded.lugu.core.model.ListFacts
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.Series
import io.github.lightheaded.lugu.core.model.formatLengthCompact
import io.github.lightheaded.lugu.core.sync.BrowseKind

/**
 * The rows of a page as the database sends them, with when each item was last played.
 *
 * The time is kept beside the rows rather than in [LibraryRow], so that the row keeps the
 * shape every other screen builds it in. The library grid keeps its times the same way.
 */
internal data class GroupRows(
    val rows: List<LibraryRow>,
    val lastPlayed: Map<String, Long>,
    /** The ids of the abridged books. Only a series page asks for them. */
    val abridged: Set<String> = emptySet(),
)

/**
 * What tells apart the books that have the same number in the series [name], by item id:
 * "3h 10m · Abridged". A book that shares its number with no other has no entry, and neither
 * has a book with no number.
 *
 * The narrator is on the card already. Only a missing one is said here, because beside another
 * recording of the same book, silence about the narrator reads as a fault of the page.
 *
 * It takes all rows of the page, before the search and the filter, so that a book does not
 * lose its hint when the filter hides the other copy.
 */
internal fun sameBookHints(rows: List<LibraryRow>, name: String, abridged: Set<String>): Map<String, String> =
    rows.filter { it.item.mediaType == MediaType.BOOK }
        .groupBy { Series.sequenceWithin(it.item.seriesName, name) }
        .filter { (sequence, copies) -> sequence != null && copies.size > 1 }
        .values.flatten()
        .associate { row ->
            row.item.id to listOfNotNull(
                "Narrator unknown".takeIf { narratorLine(row.item) == null },
                row.item.durationSec.takeIf { it > 0 }?.let(::formatLengthCompact),
                "Abridged".takeIf { row.item.id in abridged },
            ).joinToString(" · ")
        }
        .filterValues { it.isNotEmpty() }

/**
 * The rows of an author, series, narrator or collection page after the search, the filter
 * and the sort.
 *
 * [factsOf] gets each row with its index in the list as it arrived, so that
 * [ItemSort.ARRANGED] and the tie-break of [ItemSort.SERIES] can keep that order. The facts
 * are built once per row rather than inside the comparator.
 */
internal fun shapeItemGroup(
    rows: List<LibraryRow>,
    sort: ItemSort,
    filter: ListFilter,
    query: String,
    factsOf: (index: Int, row: LibraryRow) -> ListFacts,
): List<LibraryRow> {
    val facts = rows.mapIndexed { index, row -> row.item.id to factsOf(index, row) }.toMap()
    return ListControls.sortItems(
        rows.filter {
            val known = facts.getValue(it.item.id)
            ListControls.matches(known, filter) && ListControls.matches(known, query)
        },
        sort,
    ) { facts.getValue(it.item.id) }
}

/**
 * What sorting and filtering know about one row of an author, series or narrator page.
 *
 * On a series page, the series is this page's and the number is the one this series gives
 * the book. A book in two series has two numbers, and its first series' number would put it
 * in the wrong place here. On the other pages, the book's first series orders it.
 */
internal fun groupPageFacts(
    kind: BrowseKind,
    name: String,
    index: Int,
    row: LibraryRow,
    lastPlayedAtMs: Long,
): ListFacts {
    val base = row.facts(isDownloaded = row.isDownloaded, lastPlayedAtMs = lastPlayedAtMs)
    val withSeries = if (kind == BrowseKind.SERIES) {
        base.copy(series = name, seriesSequence = Series.sequenceWithin(row.item.seriesName, name))
    } else {
        base
    }
    return withSeries.copy(position = index)
}

/**
 * The orders an author, series or narrator page offers, first the default.
 *
 * Author order is left off an author's page, where every row has the same author and the
 * chip would claim an order that is not there. Series order is left off a page that holds
 * podcasts only, because the server keeps no series for a podcast and every row would tie.
 * Size is the downloads screen's, and the latest episode is the podcast grid's.
 */
internal fun groupSortOptions(kind: BrowseKind, hasBooks: Boolean = true): List<SortOption> = listOfNotNull(
    ItemSort.SERIES.takeIf { hasBooks },
    ItemSort.TITLE,
    ItemSort.AUTHOR.takeIf { kind != BrowseKind.AUTHORS },
    ItemSort.ADDED,
    ItemSort.DURATION,
    ItemSort.PROGRESS,
    ItemSort.RECENTLY_PLAYED,
).map { SortOption(it.id, it.label) }

/**
 * The sort a group page shows: the stored one, or title order where series order cannot
 * apply because the page holds no book.
 */
internal fun effectiveGroupSort(stored: ItemSort, hasBooks: Boolean): ItemSort =
    if (stored == ItemSort.SERIES && !hasBooks) ItemSort.TITLE else stored

/**
 * The orders a collection offers. Its own order comes first and is the default, because
 * somebody arranged it by hand. The other orders only change the view. Nothing is saved
 * back to the server.
 */
internal val COLLECTION_SORT_OPTIONS: List<SortOption> = listOf(
    SortOption(ItemSort.ARRANGED.id, "Collection order"),
    SortOption(ItemSort.SERIES.id, ItemSort.SERIES.label),
    SortOption(ItemSort.TITLE.id, ItemSort.TITLE.label),
    SortOption(ItemSort.AUTHOR.id, ItemSort.AUTHOR.label),
    SortOption(ItemSort.ADDED.id, ItemSort.ADDED.label),
    SortOption(ItemSort.DURATION.id, ItemSort.DURATION.label),
    SortOption(ItemSort.PROGRESS.id, ItemSort.PROGRESS.label),
    SortOption(ItemSort.RECENTLY_PLAYED.id, ItemSort.RECENTLY_PLAYED.label),
)

/**
 * Why the grid is empty: not loaded yet, nothing there at all, the search, or the filter.
 *
 * The last two must not read like the second. A filter that matches nothing on a page that
 * holds twelve books is a different fact from a page with no books, and the fix is the
 * opposite one.
 */
internal fun itemGroupEmptyLine(
    loaded: Boolean,
    total: Int,
    query: String,
    filter: ListFilter,
    nothingThere: String,
): String = when {
    !loaded -> "Loading…"
    total == 0 -> nothingThere
    query.isNotBlank() -> "Nothing here matches “${query.trim()}”."
    filter != ListFilter.ALL -> "Nothing here is “${filter.label}”."
    else -> "Nothing to show."
}

/**
 * The body of a page that is a grid of items under the list controls.
 *
 * Shared by the author, series and narrator pages and by one collection, so the four agree
 * on where the controls sit and what an empty grid says. It takes plain state, so the
 * screenshot tests photograph the real assembly.
 *
 * The controls stay on screen whenever the page holds anything. A filter that matches
 * nothing must leave the chip that set it within reach, or the page is a dead end.
 */
@Composable
internal fun ItemGroupContent(
    rows: List<LibraryRow>,
    total: Int,
    loaded: Boolean,
    queryText: String,
    onQueryChange: (String) -> Unit,
    sortOptions: List<SortOption>,
    selectedSortId: String,
    onSortSelected: (String) -> Unit,
    filter: ListFilter,
    onFilterSelected: (ListFilter) -> Unit,
    nothingThere: String,
    coverUrlFor: (String) -> String?,
    onOpenItem: (String) -> Unit,
    modifier: Modifier = Modifier,
    selection: Selection = Selection(),
    /** A long press on a card, and a tap while a selection runs. */
    onToggleSelection: (String) -> Unit = {},
    /** Off on a narrator's own page, where the line would repeat the page's title. */
    showNarrator: Boolean = true,
    /** A line under one card, such as "Book 2" on a series page. */
    caption: (LibraryRow) -> String? = { null },
    /** What sets one card apart from another copy of the same book. See [sameBookHints]. */
    hint: (LibraryRow) -> String? = { null },
) {
    Column(modifier) {
        if (total > 0) {
            ListControlsBar(
                query = queryText,
                onQueryChange = onQueryChange,
                searchPlaceholder = "Search",
                searchDescription = "Search by title or author",
                sortOptions = sortOptions,
                selectedSortId = selectedSortId,
                onSortSelected = onSortSelected,
                filters = ListFilter.entries,
                selectedFilter = filter,
                onFilterSelected = onFilterSelected,
            )
        }

        if (rows.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = if (total > 0) Alignment.TopCenter else Alignment.Center,
            ) {
                Text(
                    itemGroupEmptyLine(loaded, total, queryText, filter, nothingThere),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Column
        }

        val anyNarrator = showNarrator && remember(rows) { rows.any { narratorLine(it.item) != null } }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 140.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(rows, key = { it.item.id }) { row ->
                Column {
                    ItemCard(
                        row = row,
                        coverUrl = coverUrlFor(row.item.id),
                        onClick = {
                            if (selection.active) onToggleSelection(row.item.id) else onOpenItem(row.item.id)
                        },
                        isSelected = row.item.id in selection.ids,
                        onLongClick = { onToggleSelection(row.item.id) },
                        narrator = if (showNarrator) narratorLine(row.item) else null,
                        reserveNarratorLine = anyNarrator,
                        coverSlot = GRID_SLOT,
                    )
                    // Under the card rather than over it, so that a volume with no number
                    // does not push its cover out of line with the rest of the row.
                    caption(row)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    hint(row)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
