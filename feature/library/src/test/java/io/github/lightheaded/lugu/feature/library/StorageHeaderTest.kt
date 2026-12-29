package io.github.lightheaded.lugu.feature.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The cap that refuses a download can be changed on the screen that shows the refusal. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StorageHeaderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the cap can be changed here, also before the first download`() {
        val chosen = mutableListOf<Long>()
        compose.setContent {
            MaterialTheme { StorageHeader(DownloadsUiState(loaded = true), onSetCap = { chosen += it }) }
        }

        compose.onNodeWithText("Change cap").performClick()
        compose.onNodeWithText("8 GB").assertIsSelected()
        compose.onNodeWithText("16 GB").performClick()

        assertThat(chosen).containsExactly(16L * 1024 * 1024 * 1024)
        compose.onNodeWithText("16 GB").assertDoesNotExist()
    }

    @Test
    fun `any number can be typed, and what is no number is refused`() {
        val chosen = mutableListOf<Long>()
        compose.setContent {
            MaterialTheme { StorageHeader(DownloadsUiState(loaded = true), onSetCap = { chosen += it }) }
        }

        compose.onNodeWithText("Change cap").performClick()
        compose.onNodeWithText("Other…").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("0")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Type a number, 0.5 or more").assertIsDisplayed()
        assertThat(chosen).isEmpty()

        compose.onNode(hasSetTextAction()).performTextReplacement("250")
        compose.onNodeWithText("Save").performClick()
        assertThat(chosen).containsExactly(250L * 1024 * 1024 * 1024)
        compose.onNodeWithText("Save").assertDoesNotExist()
    }
}
