package io.github.lightheaded.lugu.feature.player

import io.github.lightheaded.lugu.core.model.Series
import io.github.lightheaded.lugu.core.model.SeriesPosition
import io.github.lightheaded.lugu.core.sync.BrowseKind

/**
 * The series line under the author on the player: "The Breakwater · Book 2 of 3", and where a
 * tap on it leads.
 */
data class SeriesLine(val text: String, val link: PlayerLink)

/**
 * The line for a book, or null for a book in no series.
 *
 * A book in several series shows the first one, in the order the item page lists them. The
 * item page has room for all of them, the player has room for one line.
 *
 * [positions] come from the membership table. While it holds nothing for the item (after an
 * upgrade, before the series sync reached it), the rendered [seriesName] stands in, as on the
 * item page. Its count is not known, so the line then says no "of".
 *
 * The link is by the series *name*, never by the rendered string with its number: that string
 * would open a page that holds one book. It is the page "Book 2 of The Breakwater" on the item
 * page opens.
 */
internal fun seriesLine(positions: List<SeriesPosition>, seriesName: String?): SeriesLine? {
    val position = positions.firstOrNull()
        ?: Series.titleOf(seriesName)?.let { SeriesPosition(it, Series.sequenceOf(seriesName), bookCount = 0) }
        ?: return null
    if (position.name.isBlank()) return null
    return SeriesLine(
        text = seriesLineText(position),
        link = PlayerLink.Group(BrowseKind.SERIES.id, position.name),
    )
}

/**
 * "The Breakwater · Book 2 of 3".
 *
 * The count is the number of books of the series in the library, so it can be lower than the
 * book's own number: a library with three books of a long series holds book 8 too. "Book 8 of
 * 3" is nonsense, so the line then gives the number alone. A series with no numbers gives how
 * many books it holds instead, which is what the page behind the link shows.
 */
internal fun seriesLineText(position: SeriesPosition): String {
    val sequence = position.sequence
    val count = position.bookCount
    val detail = when {
        sequence != null && count > 0 && sequence <= count -> "Book ${formatSequence(sequence)} of $count"
        sequence != null -> "Book ${formatSequence(sequence)}"
        count > 1 -> "$count books"
        else -> null
    }
    return if (detail == null) position.name else "${position.name} · $detail"
}

private fun formatSequence(sequence: Double): String =
    if (sequence % 1.0 == 0.0) sequence.toLong().toString() else sequence.toString()
