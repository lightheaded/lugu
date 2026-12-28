package io.github.lightheaded.lugu

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.ui.coverArrives
import io.github.lightheaded.lugu.core.ui.coverLeaves
import io.github.lightheaded.lugu.core.ui.rememberCoverDeparture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The cover's journey under a back gesture, on the app's own host.
 *
 * A gesture can stop half way and return, and the cover must then be on the page again.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class CoverNavHostTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val back = DirectNavigationEventInput()
    private var cardWidth = 0

    @Test
    fun `the cover follows a back gesture, stays when it is cancelled, and lands on the card`() {
        openPage()

        gesture { back.backStarted(at(0f)) }
        gesture { back.backProgressed(at(0.5f)) }
        assertThat(cardWidth).isGreaterThan(px(CARD))
        assertThat(cardWidth).isLessThan(px(PAGE))

        gesture { back.backCancelled() }
        compose.onNodeWithTag("page").assertIsDisplayed()

        gesture { back.backStarted(at(0f)) }
        gesture { back.backProgressed(at(0.5f)) }
        gesture { back.backCompleted() }
        compose.onNodeWithTag("page").assertDoesNotExist()
        compose.onNodeWithTag("card").assertIsDisplayed()
        assertThat(cardWidth).isEqualTo(px(CARD))
    }

    private fun openPage() {
        compose.runOnUiThread { compose.activity.navigationEventDispatcher.addInput(back) }
        compose.setContent {
            val navController = rememberNavController()
            CoverNavHost(
                navController = navController,
                startDestination = Routes.HOME,
                enterTransition = { fadeIn(tween(230)) },
                exitTransition = { fadeOut(tween(230)) },
                popEnterTransition = { fadeIn(tween(230)) },
                popExitTransition = { fadeOut(tween(230)) },
            ) {
                coverComposable(Routes.HOME) {
                    val departs = rememberCoverDeparture("grid", ID)
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.testTag("card").clickable {
                                departs()
                                navController.navigate(Routes.item(ID))
                            },
                        ) {
                            Box(
                                Modifier.size(CARD).coverLeaves("grid", ID)
                                    .onGloballyPositioned { cardWidth = it.size.width },
                            )
                        }
                    }
                }
                coverComposable(Routes.ITEM) {
                    Box(Modifier.fillMaxSize().testTag("page")) { Box(Modifier.size(PAGE).coverArrives()) }
                }
            }
        }
        compose.onNodeWithTag("card").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("page").assertIsDisplayed()
    }

    private fun gesture(step: () -> Unit) {
        compose.runOnUiThread(step)
        compose.waitForIdle()
    }

    private fun at(progress: Float) =
        NavigationEvent(swipeEdge = NavigationEvent.EDGE_NONE, progress = progress)

    private fun px(size: androidx.compose.ui.unit.Dp) = with(compose.density) { size.roundToPx() }

    private companion object {
        const val ID = "li_salt"
        val CARD = 40.dp
        val PAGE = 200.dp
    }
}
