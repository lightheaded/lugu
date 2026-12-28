package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.download.formatBytes
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.formatLength
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** One row of the details. [narrator] is the name whose page the row opens, or null. */
data class BookDetail(val label: String, val value: String, val narrator: String? = null)

/**
 * The rows under "Details" on a book page, each only when the server sent the field.
 *
 * The narrators have a row only when there are several. One narrator is already in full beside
 * the cover, but the link there stops after two lines, and a full cast is longer than that.
 */
internal fun bookDetails(
    item: LibraryItem,
    facts: ItemFacts,
    zone: ZoneId = ZoneId.systemDefault(),
): List<BookDetail> = listOfNotNull(
    item.narratorName?.takeIf { "," in it }?.let { BookDetail("Read by", it.trim(), narrator = it) },
    item.durationSec.takeIf { it > 0 }?.let { BookDetail("Length", formatLength(it)) },
    BookDetail("Edition", "Abridged").takeIf { facts.isAbridged },
    facts.publishedYear?.let { BookDetail("Published", it) },
    facts.publisher?.let { BookDetail("Publisher", it) },
    facts.language?.let { BookDetail("Language", it) },
    facts.genres.takeIf { it.isNotEmpty() }?.let { BookDetail("Genres", it.joinToString(", ")) },
    facts.tags.takeIf { it.isNotEmpty() }?.let { BookDetail("Tags", it.joinToString(", ")) },
    facts.isbn?.let { BookDetail("ISBN", it) },
    facts.asin?.let { BookDetail("ASIN", it) },
    audioLine(facts)?.let { BookDetail("Audio", it) },
    item.sizeBytes.takeIf { it > 0 }?.let { BookDetail("Size", formatBytes(it)) },
    item.addedAtMs.takeIf { it > 0 }?.let {
        BookDetail("Added", ADDED_DATE.format(Instant.ofEpochMilli(it).atZone(zone)))
    },
)

/** "12 files · MP3 · 64–128 kbps", with the parts that are known. */
internal fun audioLine(facts: ItemFacts): String? = listOfNotNull(
    facts.audioFileCount.takeIf { it > 0 }?.let { if (it == 1) "1 file" else "$it files" },
    // A codec is a short code and reads as one in capitals. A container name has words in it.
    facts.audioCodecs.takeIf { it.isNotEmpty() }
        ?.joinToString(", ") { if (' ' in it) it else it.uppercase(Locale.ROOT) },
    facts.audioBitRates?.let { rates ->
        val low = kbps(rates.first)
        val high = kbps(rates.last)
        if (low == high) "$low kbps" else "$low–$high kbps"
    },
).joinToString(" · ").ifEmpty { null }

private fun kbps(bitsPerSecond: Long): Long = (bitsPerSecond / 1000.0).roundToLong().coerceAtLeast(1)

@Composable
internal fun BookDetailsSection(
    details: List<BookDetail>,
    onOpenNarrator: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            "Details",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
        )
        details.forEach { detail ->
            val narrator = detail.narrator
            // One node, so a screen reader says the label and the value together.
            Row(
                verticalAlignment = if (narrator != null) Alignment.CenterVertically else Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (narrator != null) {
                            Modifier.clickable { onOpenNarrator(narrator) }.heightIn(min = 48.dp)
                        } else {
                            Modifier.semantics(mergeDescendants = true) {}
                        },
                    )
                    .padding(vertical = 4.dp),
            ) {
                Text(
                    detail.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(96.dp).padding(end = 8.dp),
                )
                Text(
                    detail.value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (narrator != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

// British ordering and a fixed language, as the other dates on the page.
private val ADDED_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
