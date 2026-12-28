package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.ui.CoverImage
import io.github.lightheaded.lugu.core.ui.CoverKind

internal const val ROW_COVER_TAG = "row-cover"

/** The kind of a row that can be a book or one episode of a podcast. */
internal fun rowCoverKind(episodeId: String?): CoverKind =
    if (episodeId.isNullOrEmpty()) CoverKind.BOOK else CoverKind.PODCAST

/**
 * The small cover at the start of a list row, the same on every list that mixes shows.
 *
 * An episode has the cover of its podcast: the eye finds a show by its picture before it
 * reads a title. One podcast's own page has none, because every row would repeat the picture
 * at the top of the page.
 *
 * It has no click of its own, so a tap on it is a tap on the row. It has no words, because
 * the row says the title.
 */
@Composable
internal fun RowCover(url: String?, itemId: String, kind: CoverKind, modifier: Modifier = Modifier) {
    CoverImage(
        url = url,
        seed = itemId,
        kind = kind,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier.size(48.dp).testTag(ROW_COVER_TAG),
    )
}
