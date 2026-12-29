package io.github.lightheaded.lugu.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A cap that is not one of the ready choices can be typed, and then stands among them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StorageCapRowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a typed cap becomes the selected chip`() {
        var cap by mutableStateOf(8L * 1024 * 1024 * 1024)
        compose.setContent { MaterialTheme { StorageCapRow(cap, onSetCap = { cap = it }) } }

        compose.onNodeWithContentDescription("Storage cap, Other…").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("250")
        compose.onNodeWithText("Save").performClick()

        compose.onNodeWithContentDescription("Storage cap, 250 GB").assertIsSelected()
    }
}
