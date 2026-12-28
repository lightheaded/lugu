package io.github.lightheaded.lugu.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What a screen reader hears of a cover. The title beside it must not be said two times. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoverImageTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a cover beside its title is silent`() {
        show(description = null)
        compose.onNodeWithTag(COVER)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
    }

    @Test
    fun `a cover that names the item says so, also with no picture`() {
        show(description = "The Salt Lighthouse")
        compose.onNodeWithTag(COVER).assertContentDescriptionEquals("The Salt Lighthouse")
    }

    private fun show(description: String?) = compose.setContent {
        MaterialTheme {
            CoverImage(
                url = null,
                seed = "li_lighthouse",
                kind = CoverKind.BOOK,
                shape = RectangleShape,
                contentDescription = description,
                modifier = Modifier.size(100.dp).testTag(COVER),
            )
        }
    }

    private companion object {
        const val COVER = "cover"
    }
}
