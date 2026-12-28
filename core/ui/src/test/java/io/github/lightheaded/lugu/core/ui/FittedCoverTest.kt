package io.github.lightheaded.lugu.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The picture has its own shape, and the box around it never changes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FittedCoverTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a tall jacket is as high as the box and narrower`() {
        coverMemory.rememberShape(TALL, 400, 800)
        show(TALL)

        compose.onNodeWithTag(BOX).assertWidthIsEqualTo(200.dp).assertHeightIsEqualTo(200.dp)
        compose.onNodeWithTag(PICTURE).assertWidthIsEqualTo(100.dp).assertHeightIsEqualTo(200.dp)
    }

    @Test
    fun `a cover with no picture fills the box`() {
        show(null)

        compose.onNodeWithTag(BOX).assertWidthIsEqualTo(200.dp).assertHeightIsEqualTo(200.dp)
        compose.onNodeWithTag(PICTURE).assertWidthIsEqualTo(200.dp).assertHeightIsEqualTo(200.dp)
    }

    private fun show(url: String?) = compose.setContent {
        MaterialTheme {
            FittedCover(
                url = url,
                seed = "li_tall",
                kind = CoverKind.BOOK,
                shape = RectangleShape,
                modifier = Modifier.size(200.dp).testTag(BOX),
                pictureModifier = Modifier.testTag(PICTURE),
            )
        }
    }

    private companion object {
        const val TALL = "https://abs.example/api/items/li_tall/cover?width=600"
        const val BOX = "box"
        const val PICTURE = "picture"
    }
}
