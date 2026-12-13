package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.NoteStyle
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.model.ShowNotes
import io.github.lightheaded.lugu.core.model.formatLength
import io.github.lightheaded.lugu.core.model.parseShowNotes
import io.github.lightheaded.lugu.core.sync.BrowseKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One labelled fact in the details view: "Read by" and a name.
 *
 * With a [link] the value is drawn as a link and opens that page: the author, the narrator,
 * the series, or for an episode the podcast.
 */
data class DetailFact(val label: String, val value: String, val link: PlayerLink? = null)

/**
 * What the details view shows instead of the cover.
 *
 * Everything comes from Room, so the view opens with no signal. [description] is the HTML of
 * the feed read the same way the item page reads it, by `parseShowNotes`: words, with bold,
 * italic and links kept as spans, so that a link in a description can be opened.
 */
data class PlayerDetails(
    val facts: List<DetailFact>,
    val description: ShowNotes,
    /** The page the item has: the book page, or the episode page. */
    val pageLink: PlayerLink,
)

/**
 * The details of the item on screen.
 *
 * A book gives its author, narrator, series, year, publisher, genres and length. The author,
 * the narrator and the series link to their pages, as on the item page. An episode gives the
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
            DetailFact("Podcast", item.title, PlayerLink.Item(item.id)),
            episode?.publishedAtMs?.takeIf { it > 0L }?.let { DetailFact("Published", formatDetailDate(it, zone)) },
            episode?.let(::episodeNumberText)?.let { DetailFact("Episode", it) },
            episode?.durationSec?.takeIf { it > 0.0 }?.let { DetailFact("Length", formatLength(it)) },
        )
        return PlayerDetails(list, parseShowNotes(episode?.description), link)
    }
    val list = listOfNotNull(
        item.authorName.clean()?.let { DetailFact("Written by", it, authorLink(item.id, null, it)) },
        item.narratorName.clean()?.let { DetailFact("Read by", it, PlayerLink.Group(BrowseKind.NARRATORS.id, it)) },
        series?.let { DetailFact("Series", it.text, it.link) },
        facts.publishedYear.clean()?.let { DetailFact("Year", it) },
        facts.publisher.clean()?.let { DetailFact("Publisher", it) },
        facts.genres.takeIf { it.isNotEmpty() }?.let { DetailFact("Genres", it.joinToString(", ")) },
        item.durationSec.takeIf { it > 0.0 }?.let { DetailFact("Length", formatLength(it)) },
    )
    return PlayerDetails(list, parseShowNotes(item.description), link)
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

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/**
 * The details view: the facts, the description and a link to the item's page. It is the
 * second page of the carousel at the top of the player, and [modifier] carries the page's
 * size: the full width of the screen, as tall as the cover. The content scrolls up and down
 * inside it. The carousel turns only on a sideways swipe, so the two never fight.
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
            if (details.facts.isNotEmpty()) {
                Column { details.facts.forEach { fact -> FactRow(fact, onOpenLink) } }
            }
            if (!details.description.isEmpty) {
                Text(
                    "About",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                DescriptionText(details.description)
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

/**
 * A label and its value on one line, the label in a fixed column so that the values line up.
 * A value with a link is a [PlayerTextLink], in the accent colour with a chevron, as on the rest
 * of Now playing. It keeps the left edge of the plain values: the link's own padding is taken
 * back, so the words line up and only the tap area is wider. Every row has the same
 * [FACT_ROW_HEIGHT], link or not, so the rows keep one rhythm. It is less than a link line
 * elsewhere on Now playing, because the card holds many rows and a full-width row is still easy
 * to hit. A long value wraps in its own column.
 */
@Composable
private fun FactRow(fact: DetailFact, onOpenLink: (PlayerLink) -> Unit) {
    // One node, so a screen reader says the label and the value together.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = FACT_ROW_HEIGHT)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            fact.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(FACT_LABEL_WIDTH).padding(end = 8.dp),
        )
        val link = fact.link
        if (link == null) {
            Text(fact.value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        } else {
            Box(Modifier.weight(1f)) {
                PlayerTextLink(
                    text = fact.value,
                    onClick = { onOpenLink(link) },
                    minHeight = FACT_ROW_HEIGHT,
                    modifier = Modifier.offset(x = (-8).dp),
                )
            }
        }
    }
}

/** Wide enough for "Written by" and "Published" at the normal font size. */
private val FACT_LABEL_WIDTH = 96.dp

/** The height of one fact row. */
private val FACT_ROW_HEIGHT = 28.dp

/**
 * The description, with its bold, italic and links. A link is underlined as well as coloured:
 * in a paragraph, colour alone does not say that a word can be pressed. Opening one is wrapped,
 * because a phone with no browser throws.
 */
@Composable
private fun DescriptionText(notes: ShowNotes) {
    val uriHandler = LocalUriHandler.current
    val linkStyles = TextLinkStyles(
        style = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    val text = remember(notes, linkStyles, uriHandler) {
        buildAnnotatedString {
            append(notes.text)
            notes.spans.forEach { span ->
                when (span.style) {
                    NoteStyle.BOLD -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), span.start, span.end)
                    NoteStyle.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), span.start, span.end)
                    NoteStyle.LINK -> span.href?.let { href ->
                        addLink(
                            LinkAnnotation.Url(href, linkStyles) { runCatching { uriHandler.openUri(href) } },
                            span.start,
                            span.end,
                        )
                    }
                }
            }
        }
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}
