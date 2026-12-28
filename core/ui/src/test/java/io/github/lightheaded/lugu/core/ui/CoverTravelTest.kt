package io.github.lightheaded.lugu.core.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A cover travels from the card that was tapped, and from no other. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoverTravelTest {

    @get:Rule
    val compose = createComposeRule()

    private var page by mutableStateOf(LIST)

    /** The width of the page's cover at each layout, in the order they came. */
    private val widths = mutableListOf<Int>()

    @Test
    fun `the page takes the card that was tapped, one time and for its own item`() {
        val departure = CoverDeparture()
        departure.set("li_salt", "home/shelf/li_salt")

        assertThat(departure.takeFor("li_salt")).isEqualTo("home/shelf/li_salt")
        assertThat(departure.takeFor("li_salt")).isNull()
    }

    @Test
    fun `a tap that opened no page does not count for another item`() {
        val departure = CoverDeparture()
        departure.set("li_salt", "home/shelf/li_salt")

        assertThat(departure.takeFor("li_rain")).isNull()
        assertThat(departure.takeFor("li_salt")).isNull()
    }

    @Test
    fun `the cover grows from the card into the page, with the same book on two shelves`() {
        compose.setContent { Screens() }
        compose.onNodeWithTag("second").performClick()
        compose.waitForIdle()

        assertThat(widths.first()).isLessThan(widths.last())
        assertThat(widths.last()).isEqualTo(with(compose.density) { 200.dp.roundToPx() })

        page = LIST
        compose.waitForIdle()
        compose.onNodeWithTag("first").assertExists()
    }

    @Test
    fun `a page that no card opened has its cover in place at once`() {
        compose.setContent { Screens() }
        page = ITEM
        compose.waitForIdle()

        assertThat(widths.toSet()).hasSize(1)
    }

    @Test
    fun `with animations removed the cover is in place at once`() {
        setAnimatorScale(0f)
        try {
            compose.setContent { Screens() }
            compose.onNodeWithTag("second").performClick()
            compose.waitForIdle()

            assertThat(widths.toSet()).hasSize(1)
        } finally {
            setAnimatorScale(1f)
        }
    }

    /** What the system does when the setting changes. There is no public way to ask for it. */
    private fun setAnimatorScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    @Composable
    private fun Screens() = CoverTravelHost {
        AnimatedContent(page, transitionSpec = { fadeIn(tween(230)) togetherWith fadeOut(tween(230)) }) { shown ->
            CoverTravelScreen(entryId = shown, arrivingItemId = ITEM.takeIf { shown == ITEM }) {
                if (shown == LIST) {
                    Column {
                        Card("first")
                        Card("second")
                    }
                } else {
                    Box(Modifier.fillMaxSize().padding(50.dp)) {
                        Box(
                            Modifier.size(200.dp).coverArrives()
                                .onGloballyPositioned { widths += it.size.width },
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Card(slot: String) {
        val departs = rememberCoverDeparture(slot, ITEM)
        Box(
            Modifier.testTag(slot).clickable {
                departs()
                page = ITEM
            },
        ) {
            Box(Modifier.size(40.dp).coverLeaves(slot, ITEM))
        }
    }

    private companion object {
        const val LIST = "list"
        const val ITEM = "li_salt"
    }
}
