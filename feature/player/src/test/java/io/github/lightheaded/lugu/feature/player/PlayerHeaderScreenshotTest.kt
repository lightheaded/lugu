package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
