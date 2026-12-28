package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.sync.BrowseKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Where each tap on the player leads (issue #2).
 *
 * The destinations are asserted on [titleLink], [authorLink] and [podcastLine], and the taps on the real
 * [TitleAndAuthor], because [PlayerScreen] needs a bound media session that a JVM test
 * cannot make. The app module turns each [PlayerLink] into a route; `PlayerLinkRoutesTest`
 * there checks that half.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlayerLinksTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the title of an episode opens the episode, not the show`() {
        assertThat(titleLink("li_show", "ep_7")).isEqualTo(PlayerLink.Episode("li_show", "ep_7"))
    }

    @Test
    fun `the title of a book opens the book`() {
        assertThat(titleLink("li_book", null)).isEqualTo(PlayerLink.Item("li_book"))
    }

    @Test
    fun `the credit of a book opens the author page`() {
        assertThat(authorLink("Ada Example"))
            .isEqualTo(PlayerLink.Group(BrowseKind.AUTHORS.id, "Ada Example"))
    }

    @Test
    fun `the credit of an episode opens the author page, which lists the author's podcasts`() {
        assertThat(authorLink("Harbour Radio"))
            .isEqualTo(PlayerLink.Group(BrowseKind.AUTHORS.id, "Harbour Radio"))
    }

    @Test
    fun `the podcast line of an episode opens the podcast page`() {
        assertThat(podcastLine("li_show", "Harbour Stories"))
            .isEqualTo(SeriesLine("Harbour Stories", PlayerLink.Item("li_show"), "Open podcast page"))
    }

    @Test
    fun `no podcast title, no podcast line`() {
        assertThat(podcastLine("li_show", null)).isNull()
        assertThat(podcastLine("li_show", "  ")).isNull()
    }

    @Test
    fun `no credit, no link`() {
        assertThat(authorLink(null)).isNull()
        assertThat(authorLink("  ")).isNull()
    }

    @Test
    fun `an episode's title opens the episode, its credit opens the author, and its podcast line opens the show`() {
        val opened = mutableListOf<PlayerLink>()
        val podcast = podcastLine("li_show", "Harbour Stories")!!
        compose.setContent {
            // In a Column, as on the player: the composable emits its lines and no layout.
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Episode seven",
                        author = "Harbour Radio",
                        enabled = true,
                        onOpen = { opened += titleLink("li_show", "ep_7") },
                        openLabel = itemPageLabel(titleLink("li_show", "ep_7")),
                        onOpenAuthor = authorLink("Harbour Radio")?.let { link -> { opened += link } },
                        series = podcast,
                        onOpenSeries = { opened += podcast.link },
                    )
                }
            }
        }

        compose.onNodeWithText("Episode seven").performClick()
        compose.onNodeWithText("Harbour Radio").performClick()
        compose.onNodeWithText("Harbour Stories").performClick()

        assertThat(opened).containsExactly(
            PlayerLink.Episode("li_show", "ep_7"),
            PlayerLink.Group(BrowseKind.AUTHORS.id, "Harbour Radio"),
            PlayerLink.Item("li_show"),
        ).inOrder()
    }

    @Test
    fun `the podcast line says that it opens the podcast page`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Episode seven",
                        author = "Harbour Radio",
                        enabled = true,
                        series = podcastLine("li_show", "Harbour Stories"),
                    )
                }
            }
        }

        compose.onNode(hasText("Harbour Stories"), useUnmergedTree = true)
            .onParent()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(
                SemanticsMatcher("on-click label is Open podcast page") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open podcast page"
                },
            )
    }

    @Test
    fun `the title says which page it opens`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Lighthouse Falls",
                        author = null,
                        enabled = true,
                        onOpen = {},
                        openLabel = itemPageLabel(titleLink("li_book", null)),
                    )
                }
            }
        }

        compose.onNode(hasText("Lighthouse Falls"), useUnmergedTree = true)
            .onParent()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(
                SemanticsMatcher("on-click label is Open book page") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open book page"
                },
            )
    }

    @Test
    fun `a title with nowhere to go takes no tap`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(title = "Starting", author = null, enabled = false, onOpen = {})
                }
            }
        }

        compose.onNodeWithText("Starting").assertHasNoClickAction()
    }

    @Test
    fun `the cover says which page it opens`() {
        assertThat(itemPageLabel(titleLink("li_show", "ep_7"))).isEqualTo("Open episode page")
        assertThat(itemPageLabel(titleLink("li_book", null))).isEqualTo("Open book page")
    }

    @Test
    fun `a credit with nowhere to go takes no tap`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(title = "Untitled", author = "Someone", enabled = true)
                }
            }
        }

        compose.onNodeWithText("Untitled").assertHasNoClickAction()
        compose.onNodeWithText("Someone").assertHasNoClickAction()
    }

    @Test
    fun `the series line opens the series page, and no series means no line`() {
        val opened = mutableListOf<PlayerLink>()
        val line = SeriesLine("The Breakwater · Book 2 of 3", PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater"))
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Lighthouse Falls",
                        author = "James T. R. Corven",
                        enabled = true,
                        onOpenAuthor = {},
                        series = line,
                        onOpenSeries = { opened += line.link },
                    )
                }
            }
        }

        compose.onNodeWithText("The Breakwater · Book 2 of 3").assertHasClickAction().performClick()

        assertThat(opened).containsExactly(PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater"))
    }

    @Test
    fun `the narrator link asks for the name exactly as the mirror holds it`() {
        assertThat(narratorLink("Jefferson Vale "))
            .isEqualTo(PlayerLink.Group(BrowseKind.NARRATORS.id, "Jefferson Vale "))
        assertThat(narratorLink(null)).isNull()
        assertThat(narratorLink("  ")).isNull()
    }

    @Test
    fun `the author and the narrator are two links, each with its own page and label`() {
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Lighthouse Falls",
                        author = "Ada Example",
                        enabled = true,
                        onOpenAuthor = { opened += "author" },
                        narrator = "Read by Jefferson Vale",
                        onOpenNarrator = { opened += "narrator" },
                    )
                }
            }
        }

        compose.onNodeWithText("Ada Example").assert(opensWith("Open author page")).performClick()
        compose.onNodeWithText("Read by Jefferson Vale").assert(opensWith("Open narrator page")).performClick()

        assertThat(opened).containsExactly("author", "narrator").inOrder()
    }

    @Test
    fun `a book with a narrator and no author shows the narrator alone`() {
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                Column {
                    TitleAndAuthor(
                        title = "Lighthouse Falls",
                        author = null,
                        enabled = true,
                        narrator = "Read by Jefferson Vale",
                        onOpenNarrator = { opened += "narrator" },
                    )
                }
            }
        }

        compose.onNodeWithText("Read by Jefferson Vale").performClick()
        assertThat(opened).containsExactly("narrator")
    }

    private fun opensWith(label: String) = SemanticsMatcher("on-click label is $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }
}
