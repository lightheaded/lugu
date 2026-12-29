package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.formatLengthCompact

/**
 * "Jupiter Broadcasting · 1h 31m": the line under a title in every list, shelf and grid.
 *
 * The length is a text of its own, and the row measures it first. Thus a long author gives
 * way, and the length is never cut. In one string the ellipsis falls on the end, which is
 * where the length is.
 *
 * With no length the line is [text] alone, and with neither it draws nothing.
 */
@Composable
internal fun LengthLine(
    text: String?,
    length: String?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
) {
    val lead = text?.takeIf { it.isNotBlank() }
    if (lead == null && length == null) return
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier) {
        if (lead != null) {
            Text(
                lead,
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (length != null) {
            Text(
                if (lead != null) " · $length" else length,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** The length as a list says it, or null when the server gave none. */
internal fun lengthLabel(seconds: Double): String? = seconds.takeIf { it > 0 }?.let(::formatLengthCompact)

/** The length of a book. A podcast has none: only its episodes are something to play. */
internal val LibraryItem.lengthLabel: String?
    get() = if (mediaType == MediaType.BOOK) lengthLabel(durationSec) else null
