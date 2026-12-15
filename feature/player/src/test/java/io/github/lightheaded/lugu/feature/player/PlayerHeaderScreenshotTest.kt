package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.lightheaded.lugu.core.model.parseShowNotes
import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.core.ui.LuguDarkColors
import io.github.lightheaded.lugu.core.ui.LuguLightColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The title area of the player: the title, the author and the series line, and for an
 * episode the title, the plain credit and the podcast line.
 *
 * The real [TitleAndAuthor], so the picture shows what a link looks like next to plain text:
 * the author, the series and the podcast in the primary colour with a chevron.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class PlayerHeaderScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a book in a series shows the series line under the author`() {
        capture("player_series_light", dark = false) { Header() }
    }

    @Test
    fun `the series line reads correctly in the dark`() {
        capture("player_series_dark", dark = true) { Header() }
    }

    @Test
    fun `an episode shows its podcast as a link under a plain credit`() {
        capture("player_podcast_light", dark = false) { EpisodeHeader() }
    }

    @Test
    fun `the podcast line reads correctly in the dark`() {
        capture("player_podcast_dark", dark = true) { EpisodeHeader() }
    }

    @Test
    fun `the details page shows the dots, the linked facts and the description`() {
        capture("player_details_light", dark = false) { Details() }
    }

    @Test
    fun `the details view reads correctly in the dark`() {
        capture("player_details_dark", dark = true) { Details() }
    }

    @Composable
    private fun Details() {
        // As on a phone in portrait: the dots above, and the details page as wide as the
        // screen less 8 dp on each side, as tall as the cover would be.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 24.dp),
        ) {
            PageDots(count = 2, current = 1, onSelect = {}, modifier = Modifier.height(PAGE_DOTS_HEIGHT))
            Spacer(Modifier.height(PAGE_DOTS_GAP))
            PlayerDetailsPane(
                details = PlayerDetails(
                    facts = listOf(
                        DetailFact("Written by", "James T. R. Corven", PlayerLink.Group(BrowseKind.AUTHORS.id, "James T. R. Corven")),
                        DetailFact("Read by", "Jefferson Vale", PlayerLink.Group(BrowseKind.NARRATORS.id, "Jefferson Vale")),
                        DetailFact(
                            "Series",
                            "The Breakwater · Book 2 of 3",
                            PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater"),
                        ),
                        DetailFact("Year", "2019"),
                        DetailFact("Genres", "Mystery, Sea stories"),
                        DetailFact("Length", "10 h"),
                    ),
                    description = parseShowNotes(
                        "<p>The keeper of the lighthouse comes back to the coast after twenty years, " +
                            "and finds that the light has been kept burning by <a href=\"https://example.org\">somebody else</a>.</p>",
                    ),
                    pageLink = PlayerLink.Item("li_falls"),
                ),
                onOpenLink = {},
                modifier = Modifier.fillMaxWidth().height(300.dp),
            )
        }
    }

    @Composable
    private fun EpisodeHeader() {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            TitleAndAuthor(
                title = "Episode seven: The night ferry",
                author = "Harbour Radio",
                enabled = true,
                onOpen = {},
                onOpenAuthor = authorLink("ep_7", "Harbour Radio")?.let { { } },
                series = podcastLine("li_show", "Harbour Stories"),
            )
        }
    }

    @Composable
    private fun Header() {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            TitleAndAuthor(
                title = "Lighthouse Falls",
                author = "James T. R. Corven",
                enabled = true,
                onOpen = {},
                onOpenAuthor = {},
                series = SeriesLine(
                    "The Breakwater · Book 2 of 3",
                    PlayerLink.Group(BrowseKind.SERIES.id, "The Breakwater"),
                ),
            )
        }
    }

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent { ScreenshotTheme(dark = dark, content = content) }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }
}

/** lugu's palette without dynamic colour. See `PlayerScreenshotTest` for why. */
@Composable
private fun ScreenshotTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) LuguDarkColors else LuguLightColors) {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}
