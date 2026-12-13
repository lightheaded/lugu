package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.core.ui.LuguDarkColors
import io.github.lightheaded.lugu.core.ui.LuguLightColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The title area of the player: the title, the author and the series line.
 *
 * The real [TitleAndAuthor], so the picture shows what a link looks like next to plain text:
 * the author and the series in the primary colour with a chevron, the title plain.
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
    fun `the details view shows the facts and the description in the cover's square`() {
        capture("player_details_light", dark = false) { Details() }
    }

    @Test
    fun `the details view reads correctly in the dark`() {
        capture("player_details_dark", dark = true) { Details() }
    }

    @Composable
    private fun Details() {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            CoverDetailsToggle(showDetails = true, onChange = {})
            Spacer(Modifier.height(16.dp))
            PlayerDetailsPane(
                details = PlayerDetails(
                    facts = listOf(
                        DetailFact("Read by", "Jefferson Vale"),
                        DetailFact("Series", "The Breakwater · Book 2 of 3"),
                        DetailFact("Year", "2019"),
                        DetailFact("Genres", "Mystery, Sea stories"),
                        DetailFact("Length", "10 h"),
                    ),
                    description = "The keeper of the lighthouse comes back to the coast after twenty years, " +
                        "and finds that the light has been kept burning by somebody else.",
                    pageLink = PlayerLink.Item("li_falls"),
                ),
                onOpenLink = {},
                modifier = Modifier.fillMaxWidth(0.8f).aspectRatio(1f),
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
