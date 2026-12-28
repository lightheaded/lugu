package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * One cover, with what it is under it.
 *
 * [title] and [subtitle] default to the item's own, which is what a grid of items wants.
 * The continue shelf overrides them because what is being continued there may be one
 * episode of a podcast, and a card headed with the name of the show would be the same card
 * three times over for somebody with three episodes on the go.
 *
 * [playsOnTap] is the caller saying that a tap on this card starts audio, and the card
 * saying so back to the reader as a play badge on the cover. Two cards side by side on a
 * shelf used to do different things — one resumed, one opened a page — with nothing on
 * either to say which; audio with no warning is a surprise, and a page where a play was
 * expected is a broken promise. The badge is the warning, and the click label says the
 * same thing to TalkBack, which cannot see a badge.
 *
 * [isDownloaded] puts a small badge in the top corner: the item plays without a network.
 * It defaults to the row's own flag, which only the Library grid fills in today.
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
    playsOnTap: Boolean = false,
    isDownloaded: Boolean = row.isDownloaded,
) {
    Column(
        modifier = modifier.combinedClickable(
            onClickLabel = if (playsOnTap) "play" else "open",
            onLongClick = onLongClick,
            onClick = onClick,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = coverUrl,
                // Kept, although TalkBack then reads the title two times. The card is one
                // node for a screen reader, and this description is how the harness and
                // other tools find a title in it. Without it the harness tests found no
                // title on both emulators. A merged description for the whole card is
                // the better form, and it is in the issue on reading order.
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (row.isFinished) {
                // A finished book gets a tick, not a bar: a full bar and a 97% bar look
                // the same at this size. Bottom start, clear of the play badge.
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
            if (playsOnTap) {
                // Above the progress strip rather than over it: both facts are drawn at
                // the bottom edge, and the badge covering the bar would hide the very
                // progress that makes this card resume. The icon is decorative to
                // TalkBack — the click label already says "play" where it matters.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = 9.dp)
                        .size(28.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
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
