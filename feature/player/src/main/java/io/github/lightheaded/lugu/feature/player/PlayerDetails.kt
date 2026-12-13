package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.model.formatLength
import io.github.lightheaded.lugu.core.model.parseShowNotes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One labelled fact in the details view: "Read by" and a name. */
data class DetailFact(val label: String, val value: String)

/**
 * What the details view shows instead of the cover.
 *
 * Everything comes from Room, so the view opens with no signal. [description] is plain text:
 * the HTML of a feed is read the same way the item page reads it, by `parseShowNotes`.
 */
data class PlayerDetails(
    val facts: List<DetailFact>,
    val description: String,
    /** The page the item has: the book page, or the episode page. */
    val pageLink: PlayerLink,
)

/**
 * The details of the item on screen.
 *
 * A book gives its narrator, series, year, publisher, genres and length. An episode gives the
 * name of its podcast, the date it came out, its season and number, and its length, and its own
 * description rather than the show's. A fact that is not known is left out, never shown as a
 * dash. With no [item] in the mirror there is nothing to say, so the result is null.
 */
internal fun playerDetails(
    item: LibraryItem?,
    facts: ItemFacts,
    episode: PodcastEpisode?,
    episodeId: String?,
    series: SeriesLine?,
    zone: ZoneId = ZoneId.systemDefault(),
): PlayerDetails? {
    if (item == null) return null
    val link = titleLink(item.id, episodeId)
    if (episodeId != null) {
        val list = listOfNotNull(
            DetailFact("Podcast", item.title),
            episode?.publishedAtMs?.takeIf { it > 0L }?.let { DetailFact("Published", formatDetailDate(it, zone)) },
            episode?.let(::episodeNumberText)?.let { DetailFact("Episode", it) },
            episode?.durationSec?.takeIf { it > 0.0 }?.let { DetailFact("Length", formatLength(it)) },
        )
        return PlayerDetails(list, plainText(episode?.description), link)
    }
    val list = listOfNotNull(
        item.narratorName.clean()?.let { DetailFact("Read by", it) },
        series?.let { DetailFact("Series", it.text) },
        facts.publishedYear.clean()?.let { DetailFact("Year", it) },
        facts.publisher.clean()?.let { DetailFact("Publisher", it) },
        facts.genres.takeIf { it.isNotEmpty() }?.let { DetailFact("Genres", it.joinToString(", ")) },
        item.durationSec.takeIf { it > 0.0 }?.let { DetailFact("Length", formatLength(it)) },
    )
    return PlayerDetails(list, plainText(item.description), link)
}

/** "Season 2, episode 5", "Episode 5", or null when the feed numbers neither. */
internal fun episodeNumberText(episode: PodcastEpisode): String? {
    val season = episode.season.clean()
    val number = episode.episodeNumber.clean()
    return when {
        season != null && number != null -> "Season $season, episode $number"
        number != null -> number
        season != null -> "Season $season"
        else -> null
    }
}

/** "12 Mar 2026", in the phone's time zone. */
internal fun formatDetailDate(epochMs: Long, zone: ZoneId): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK).format(Instant.ofEpochMilli(epochMs).atZone(zone))

private fun plainText(html: String?): String = parseShowNotes(html).text.trim()

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/**
 * The details view: the facts, the description and a link to the item's page, in the space
 * the cover takes. [modifier] carries that space, so a swap moves nothing else on the screen.
 * The content scrolls inside it.
 *
 * Null [details] means Room has not answered yet, and the view then stays blank rather than
 * saying that there is nothing to show.
 */
@Composable
internal fun PlayerDetailsPane(
    details: PlayerDetails?,
    onOpenLink: (PlayerLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier,
    ) {
        if (details == null) return@Surface
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            details.facts.forEach { fact -> FactRow(fact) }
            if (details.description.isNotEmpty()) {
                Text(
                    "About",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                Text(details.description, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "No description",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PlayerTextLink(
                text = itemPageLabel(details.pageLink),
                onClick = { onOpenLink(details.pageLink) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun FactRow(fact: DetailFact) {
    // One node, so a screen reader says the label and the value together.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            fact.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(fact.value, style = MaterialTheme.typography.bodyMedium)
    }
}
