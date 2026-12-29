package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/**
 * One shelf.
 *
 * The handlers take the whole card rather than an id, because a card can be one episode of
 * a podcast, and the item id alone does not say which. A tap on a card opens its page.
 * [onPlayPauseCard] is the button on the cover, which only a card with
 * [ShelfCard.hasPlayButton] has.
 *
 * Keyed on [ShelfCard.key] rather than on the item id: the continue shelf lists episodes,
 * so one podcast can be on it several times, and a duplicate key is a crash in Compose
 * rather than a card that merely looks wrong.
 *
 * [onMore] is where the rest of this shelf lives — the Library tab, filtered to the same
 * kind of thing. It is reachable from the header at one end and, when [hasMore] says the
 * row was cut short, from a "See all" tile at the other: the header is where somebody
 * decides to see more before scrolling, and the end of the row is where they find out
 * they want to.
 *
 * [showNarrator] adds who reads each book. Only "Continue listening" has it. There, two
 * recordings of one book are two places to go on from, and the listener picks one from the
 * card. The other shelves suggest a book, and a tap opens the page that names the narrator,
 * so a third line on six shelves would only push the last ones off the screen.
 */
@Composable
internal fun ShelfRowView(
    title: String,
    cards: List<ShelfCard>,
    coverUrlFor: (String) -> String?,
    onOpenCard: (ShelfCard) -> Unit,
    onPlayPauseCard: (ShelfCard) -> Unit,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
    hasMore: Boolean = false,
    playingNow: PlayingNow? = null,
    showNarrator: Boolean = false,
) {
    if (cards.isEmpty()) return
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onMore != null) {
                        Modifier.clickable(onClickLabel = "show all in the Library tab", onClick = onMore)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (onMore != null) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val anyNarrator = showNarrator && cards.any { it.narrator != null }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(cards, key = { it.key }) { card ->
                ItemCard(
                    row = card.row,
                    coverUrl = coverUrlFor(card.itemId),
                    onClick = { onOpenCard(card) },
                    title = card.title,
                    subtitle = card.secondary,
                    length = card.length,
                    onPlayPause = if (card.hasPlayButton) ({ onPlayPauseCard(card) }) else null,
                    isPlaying = playingNow?.isLoaded(card) == true && playingNow.isPlaying,
                    narrator = if (showNarrator) card.narrator else null,
                    reserveNarratorLine = anyNarrator,
                    // An episode card opens the episode page, and one podcast can have
                    // several of them on this shelf.
                    coverSlot = title.takeIf { card.episodeId == null },
                    modifier = Modifier.width(140.dp),
                )
            }
            if (hasMore && onMore != null) {
                item(key = "see-all") {
                    SeeAllCard(onClick = onMore, modifier = Modifier.width(140.dp))
                }
            }
        }
    }
}

/**
 * The tile after the last card, for the moment the row runs out and the appetite has not.
 *
 * Cover-sized and cover-shaped so the row ends with a full member of itself rather than
 * with a small link hanging in space — and so the reader's thumb, already in the rhythm
 * of the row, lands on it the same way it landed on the covers.
 */
@Composable
private fun SeeAllCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClickLabel = "show all in the Library tab", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "See all",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
