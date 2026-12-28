package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.ui.CoverImage
import io.github.lightheaded.lugu.core.ui.CoverKind
import io.github.lightheaded.lugu.core.ui.coverLeaves
import io.github.lightheaded.lugu.core.ui.rememberCoverDeparture
import io.github.lightheaded.lugu.core.ui.reservedSpace

/**
 * One cover, with what it is under it.
 *
 * [title] and [subtitle] default to the item's own, which is what a grid of items wants.
 * The continue shelf overrides them because what is being continued there may be one
 * episode of a podcast, and a card headed with the name of the show would be the same card
 * three times over for somebody with three episodes on the go.
 *
 * A tap on the card opens a page and never starts audio. Audio starts only from a button
 * that says so. [onPlayPause] puts that button on the cover, and null leaves it out.
 * [isPlaying] means that this card is what the player has loaded and that it runs, so the
 * button shows Pause. The caller decides that, because it needs the episode id too.
 *
 * [narrator] is the last line, below the author and not beside it: two names on one line of a
 * 140 dp card always cut the second, and the second is what tells two recordings apart.
 * [reserveNarratorLine] keeps the space of that line on a card with no narrator. A grid or a
 * shelf sets it when any of its cards has one, so that the cards of one row stay equally tall
 * and what is under them stays in line. A screen with no narrators at all keeps no space.
 *
 * [isDownloaded] puts a small badge in the top corner: the item plays without a network.
 * It defaults to the row's own flag, which only the Library grid fills in today.
 *
 * [coverSlot] names the place of the card on its screen, and lets the cover travel to the book
 * page (see `CoverTravelHost`). Null for a card that opens an episode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ItemCard(
    row: LibraryRow,
    coverUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    title: String = row.item.title,
    subtitle: String? = row.item.authorName,
    onLongClick: (() -> Unit)? = null,
    onPlayPause: (() -> Unit)? = null,
    isPlaying: Boolean = false,
    isDownloaded: Boolean = row.isDownloaded,
    narrator: String? = null,
    reserveNarratorLine: Boolean = false,
    coverSlot: String? = null,
) {
    val departs = rememberCoverDeparture(coverSlot, row.item.id)
    Column(
        modifier = modifier.combinedClickable(
            onClickLabel = "open",
            onLongClick = onLongClick,
            onClick = {
                departs()
                onClick()
            },
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            CoverImage(
                url = coverUrl,
                seed = row.item.id,
                kind = row.item.coverKind,
                shape = RoundedCornerShape(8.dp),
                // Kept, although TalkBack then reads the title two times. The card is one
                // node for a screen reader, and this description is how the harness and
                // other tools find a title in it. Without it the harness tests found no
                // title on both emulators. A merged description for the whole card is
                // the better form, and it is in the issue on reading order.
                contentDescription = title,
                modifier = Modifier.fillMaxSize().coverLeaves(coverSlot, row.item.id),
            )
            if (row.isFinished) {
                // A finished book gets a tick, not a bar: a full bar and a 97% bar look
                // the same at this size. Bottom start, clear of the play button.
                CoverBadge(
                    icon = Icons.Default.Check,
                    description = row.progressDescription,
                    background = MaterialTheme.colorScheme.primary,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                )
            } else if (row.progressFraction > 0f) {
                // Three device-independent pixels of colour is the whole of what a sighted
                // reader gets, and TalkBack got nothing at all — a bar with no description
                // is skipped, so the one fact that distinguishes a part-heard book from an
                // untouched one was unavailable to anyone using a screen reader.
                LinearProgressIndicator(
                    progress = { row.progressFraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .semantics { contentDescription = row.progressDescription },
                )
            }
            if (isDownloaded) {
                // A scrim behind the glyph, so it reads on a light cover and a dark one.
                CoverBadge(
                    icon = Icons.Default.DownloadDone,
                    description = "Downloaded",
                    background = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
            if (onPlayPause != null) {
                CoverPlayButton(
                    title = title,
                    isPlaying = isPlaying,
                    isFinished = row.isFinished,
                    onClick = onPlayPause,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
            if (isSelected) {
                // A scrim over the whole cover and a tick in the middle of it. An outline
                // was the first instinct and the wrong one: these are 140dp of somebody
                // else's artwork, and a two-pixel border against a busy jacket is invisible
                // at arm's length — which on a grid means acting on the wrong eight books.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)),
                )
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.onPrimary, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        subtitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (narrator != null || reserveNarratorLine) {
            Text(
                narrator ?: " ",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (narrator == null) Modifier.reservedSpace(visible = false) else Modifier,
            )
        }
    }
}

/**
 * The play button in the bottom corner of a cover.
 *
 * The touch target is 48dp and the disc in it is 28dp: a finger needs the first, and a
 * cover this size has no room for the second to be larger. The disc sits above the
 * progress strip, because both are at the bottom edge and a covered strip hides how far
 * in the listener is. The ripple is drawn on the disc only, for the same reason.
 *
 * It is a clickable of its own inside the clickable card. Compose does not merge such a
 * node into its parent, so TalkBack stops on the button separately, and the card's own
 * description stays the bare title that the harness looks for.
 */
@Composable
private fun CoverPlayButton(
    title: String,
    isPlaying: Boolean,
    isFinished: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Box(
            modifier = Modifier
                .padding(end = 6.dp, bottom = 9.dp)
                .size(28.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .indication(interactionSource, ripple(bounded = false, radius = 14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (isPlaying) Icons.Default.Pause else playIcon(isFinished),
                contentDescription = when {
                    isPlaying -> "Pause $title"
                    // A finished item starts again at 0, so "Resume" is not true for it.
                    isFinished -> rowPlayDescription(title, isFinished = true)
                    else -> "Resume $title"
                },
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** A small round mark in a corner of a cover. */
@Composable
private fun CoverBadge(
    icon: ImageVector,
    description: String,
    background: Color,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(24.dp)
            .background(background, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(16.dp))
    }
}

/** The glyph for an item whose cover is missing. */
internal val LibraryItem.coverKind: CoverKind
    get() = if (mediaType == MediaType.PODCAST) CoverKind.PODCAST else CoverKind.BOOK

/** The [ItemCard] slot of a grid. A screen has one grid, so one name is enough. */
internal const val GRID_SLOT = "grid"
