package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.model.ShowNotes
import io.github.lightheaded.lugu.core.model.parseShowNotes
import io.github.lightheaded.lugu.core.sync.BrowseKind
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The details view of the player: what it says for a book and an episode, and how it acts. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlayerDetailsTest {

    @get:Rule
    val compose = createComposeRule()

    private val book = LibraryItem(
        id = "li_falls",
        libraryId = "lib",
        mediaType = MediaType.BOOK,
        title = "Lighthouse Falls",
        authorName = "James T. R. Corven",
        narratorName = "Jefferson Vale",
        description = "<p>The keeper <b>returns</b>.</p>",
        durationSec = 36_000.0,
    )

    private val series = SeriesLine("The Breakwater · Book 2 of 3", PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater"))

    @Test
    fun `a book lists its facts in order, and its description as plain text`() {
        val details = playerDetails(
            item = book,
            facts = ItemFacts(publishedYear = "2019", publisher = "Harbour Press", genres = listOf("Mystery", "Sea stories")),
            episode = null,
            episodeId = null,
            series = series,
        )!!

        assertThat(details.facts.map { it.label })
            .containsExactly("Written by", "Read by", "Series", "Year", "Publisher", "Genres", "Length").inOrder()
        assertThat(details.facts.first { it.label == "Genres" }.value).isEqualTo("Mystery, Sea stories")
        assertThat(details.facts.first { it.label == "Series" }.value).isEqualTo("The Breakwater · Book 2 of 3")
        assertThat(details.description.text).isEqualTo("The keeper returns.")
        assertThat(details.pageLink).isEqualTo(PlayerLink.Item("li_falls"))
    }

    @Test
    fun `the author, the narrator and the series of a book link to their pages`() {
        val details = playerDetails(book, ItemFacts(genres = listOf("Mystery")), null, null, series)!!
        val links = details.facts.associate { it.label to it.link }

        assertThat(links["Written by"]).isEqualTo(PlayerLink.Group(BrowseKind.AUTHORS.id, book.authorName!!))
        assertThat(links["Read by"]).isEqualTo(PlayerLink.Group(BrowseKind.NARRATORS.id, "Jefferson Vale"))
        assertThat(links["Series"]).isEqualTo(series.link)
        // No page lists the books of one genre, so a genre is plain text.
        assertThat(links["Genres"]).isNull()
        assertThat(links["Length"]).isNull()
    }

    @Test
    fun `a fact that is not known is left out`() {
        val details = playerDetails(
            item = book.copy(authorName = null, narratorName = " ", durationSec = 0.0, description = null),
            facts = ItemFacts.NONE,
            episode = null,
            episodeId = null,
            series = null,
        )!!

        assertThat(details.facts).isEmpty()
        assertThat(details.description.isEmpty).isTrue()
    }

    @Test
    fun `an episode gives its podcast, date, number and length, and its own description`() {
        val show = LibraryItem(
            id = "li_show",
            libraryId = "lib",
            mediaType = MediaType.PODCAST,
            title = "Harbour Radio",
            description = "The show's own description",
        )
        val episode = PodcastEpisode(
            id = "ep_7",
            libraryItemId = "li_show",
            title = "Episode seven",
            description = "Tide tables &amp; weather",
            episodeNumber = "7",
            season = "2",
            // 12 March 2026, midday UTC.
            publishedAtMs = 1_773_316_800_000L,
            durationSec = 1_800.0,
        )

        val details = playerDetails(show, ItemFacts.NONE, episode, "ep_7", series = null, zone = ZoneOffset.UTC)!!

        assertThat(details.facts).containsExactly(
            DetailFact("Podcast", "Harbour Radio", PlayerLink.Item("li_show")),
            DetailFact("Published", "12 Mar 2026"),
            DetailFact("Episode", "Season 2, episode 7"),
            DetailFact("Length", details.facts.last().value),
        ).inOrder()
        assertThat(details.description.text).isEqualTo("Tide tables & weather")
        assertThat(details.pageLink).isEqualTo(PlayerLink.Episode("li_show", "ep_7"))
    }

    @Test
    fun `nothing in the mirror gives no details`() {
        assertThat(playerDetails(null, ItemFacts.NONE, null, null, null)).isNull()
    }

    @Test
    fun `the details scroll inside their square, and the link opens the item page`() {
        val opened = mutableListOf<PlayerLink>()
        val details = PlayerDetails(
            facts = listOf(DetailFact("Read by", "Jefferson Vale")),
            description = ShowNotes(List(40) { "A long line of the description." }.joinToString("\n")),
            pageLink = PlayerLink.Item("li_falls"),
        )
        compose.setContent {
            MaterialTheme {
                PlayerDetailsPane(details, onOpenLink = { opened += it }, modifier = Modifier.size(300.dp))
            }
        }

        compose.onNode(hasScrollAction()).assertExists()
        // Under the long description, so it is reached by scrolling the square.
        compose.onNodeWithText("Open book page").performScrollTo().performClick()
        assertThat(opened).containsExactly(PlayerLink.Item("li_falls"))
    }

    @Test
    fun `a linked fact opens its page, and a link in the description is a link`() {
        val opened = mutableListOf<PlayerLink>()
        val narrator = PlayerLink.Group(BrowseKind.NARRATORS.id, "Jefferson Vale")
        val details = PlayerDetails(
            facts = listOf(DetailFact("Read by", "Jefferson Vale", narrator), DetailFact("Year", "2019")),
            description = parseShowNotes("""<p>More at <a href="https://example.org/falls">the site</a>.</p>"""),
            pageLink = PlayerLink.Item("li_falls"),
        )
        compose.setContent {
            MaterialTheme {
                PlayerDetailsPane(details, onOpenLink = { opened += it }, modifier = Modifier.size(300.dp))
            }
        }

        compose.onNodeWithText("Jefferson Vale").assertHasClickAction().performClick()
        compose.onNodeWithText("2019").assertHasNoClickAction()
        assertThat(opened).containsExactly(narrator)
        val description = compose.onNodeWithText("More at the site.").fetchSemanticsNode()
        val text = description.config[SemanticsProperties.Text].single()
        assertThat(text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url })
            .containsExactly("https://example.org/falls")
    }

    @Test
    fun `the dots say which page is on, and offer the other`() {
        var shown = -1
        compose.setContent {
            MaterialTheme {
                PageDots(count = 2, current = 0, onSelect = { shown = it }, modifier = Modifier.testTag("dots"))
            }
        }

        compose.onNodeWithTag("dots").assertContentDescriptionEquals("Page 1 of 2, cover")
        val actions = compose.onNodeWithTag("dots").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label }).containsExactly("Show details")
        actions.single().action()
        assertThat(shown).isEqualTo(1)
    }

    @Test
    fun `one page has no dots to read out`() {
        compose.setContent {
            MaterialTheme {
                PageDots(count = 1, current = 0, onSelect = {}, modifier = Modifier.testTag("dots"))
            }
        }

        assertThat(compose.onNodeWithTag("dots").fetchSemanticsNode().config.contains(SemanticsProperties.ContentDescription))
            .isFalse()
    }
}
