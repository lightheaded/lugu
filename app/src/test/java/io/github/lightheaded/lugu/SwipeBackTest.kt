package io.github.lightheaded.lugu

import androidx.activity.ComponentActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.feature.player.SwipeDownHandler
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A swipe down runs the host's own back animation, with a real `NavHost`. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SwipeBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var swipe: SwipeDownHandler? = null

    private fun open() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = "home",
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { slideOutVertically(tween(300, easing = FastOutSlowInEasing)) { it } },
            ) {
                composable("home") { Box(Modifier.fillMaxSize().testTag("home")) }
                composable("player") { entry ->
                    val handler = rememberSwipeBack(entry, FastOutSlowInEasing)
                    SideEffect { swipe = handler }
                    Box(Modifier.fillMaxSize().testTag("player"))
                }
            }
        }
        compose.runOnIdle { nav.navigate("player") }
        compose.waitForIdle()
    }

    private fun swiping(fraction: Float) {
        compose.runOnIdle {
            assertThat(swipe!!.canStart()).isTrue()
            swipe!!.start()
        }
        compose.runOnIdle { swipe!!.move(fraction) }
        compose.waitForIdle()
    }

    @Test
    fun `the player follows the finger, with the screen under it drawn`() {
        open()
        val height = compose.onNodeWithTag("player").getUnclippedBoundsInRoot().bottom.value
        swiping(0.4f)

        val top = compose.onNodeWithTag("player").getUnclippedBoundsInRoot().top.value
        assertThat(top / height).isWithin(0.02f).of(0.4f)
        compose.onNodeWithTag("home").assertExists()
        assertThat(nav.currentDestination?.route).isEqualTo("player")
        compose.runOnIdle { swipe!!.stay() }
    }

    @Test
    fun `a swipe that closes goes back one screen`() {
        open()
        swiping(0.4f)
        compose.runOnIdle { swipe!!.close() }
        compose.waitForIdle()

        assertThat(nav.currentDestination?.route).isEqualTo("home")
        compose.onNodeWithTag("player").assertDoesNotExist()
        assertThat(compose.activity.isFinishing).isFalse()
    }

    @Test
    fun `a swipe that returns leaves the player where it was, ready for the next one`() {
        open()
        swiping(0.4f)
        compose.runOnIdle { swipe!!.stay() }
        compose.waitForIdle()

        assertThat(nav.currentDestination?.route).isEqualTo("player")
        assertThat(compose.onNodeWithTag("player").getUnclippedBoundsInRoot().top.value).isEqualTo(0f)
        compose.runOnIdle { assertThat(swipe!!.canStart()).isTrue() }
    }

    @Test
    fun `the easing read backwards gives the time for a distance`() {
        listOf(0f, 0.1f, 0.4f, 0.9f, 1f).forEach { distance ->
            assertThat(FastOutSlowInEasing.transform(FastOutSlowInEasing.timeFor(distance)))
                .isWithin(0.001f).of(distance)
        }
    }
}
