package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Which touches close the player, and which belong to something else on it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SwipeDownToCloseTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var ready = true
    private var taps = 0
    private var scrubs = 0

    private val handler = object : SwipeDownHandler {
        override fun canStart() = ready
        override fun start() { calls += "start" }
        override fun move(fraction: Float) { if (calls.last() != "move") calls += "move" }
        override fun close() { calls += "close" }
        override fun stay() { calls += "stay" }
    }

    /** The parts of the player that also read a finger. */
    private fun show() = compose.setContent {
        MaterialTheme {
            Column(Modifier.fillMaxSize().testTag(SCREEN).swipeDownToClose(LocalSwipeDownGate.current, handler)) {
                HorizontalPager(rememberPagerState { 2 }, Modifier.fillMaxWidth().height(120.dp).testTag(PAGER)) {
                    Box(Modifier.fillMaxSize().clickable { taps++ })
                }
                Column(Modifier.fillMaxWidth().height(120.dp).testTag(DETAILS).verticalScroll(rememberScrollState())) {
                    Box(Modifier.height(1_000.dp))
                }
                Box(Modifier.testTag(BAR)) {
                    SeekBar(null, 50.0, 100.0, onScrub = { scrubs++ }, onScrubFinished = {})
                }
            }
        }
    }

    private fun touch(tag: String, block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag(tag).performTouchInput(block)
        compose.waitForIdle()
    }

    /** Slow, so that only the distance counts. */
    private fun TouchInjectionScope.drag(total: Offset, steps: Int = 20) {
        repeat(steps) { moveBy(total / steps.toFloat(), delayMillis = 50L) }
    }

    @Test
    fun `a drag down from the cover closes, and is not a tap on it`() {
        show()
        touch(PAGER) { down(center); drag(Offset(0f, 300f)); up() }
        assertThat(calls).containsExactly("start", "move", "close").inOrder()
        assertThat(taps).isEqualTo(0)
    }

    @Test
    fun `a tap is still a tap`() {
        show()
        touch(PAGER) { down(center); moveBy(Offset(0f, 2f)); up() }
        assertThat(calls).isEmpty()
        assertThat(taps).isEqualTo(1)
    }

    @Test
    fun `a finger that returns leaves the player open`() {
        show()
        touch(PAGER) { down(center); drag(Offset(0f, 300f)); drag(Offset(0f, -290f)); up() }
        assertThat(calls).containsExactly("start", "move", "stay").inOrder()
    }

    @Test
    fun `a touch the system takes away leaves the player open`() {
        show()
        touch(PAGER) { down(center); drag(Offset(0f, 300f)); cancel() }
        assertThat(calls.last()).isEqualTo("stay")
    }

    @Test
    fun `a sideways swipe turns the page and closes nothing`() {
        show()
        touch(PAGER) { down(center); drag(Offset(-150f, 40f)); up() }
        assertThat(calls).isEmpty()
    }

    @Test
    fun `the details scroll, also when they are at the top`() {
        show()
        touch(DETAILS) { down(center); drag(Offset(0f, 200f)); up() }
        assertThat(calls).isEmpty()
    }

    @Test
    fun `nothing that starts on the seek bar closes the player, and it still scrubs`() {
        show()
        touch(BAR) { down(topCenter + Offset(0f, 20f)); drag(Offset(5f, 200f)); up() }
        assertThat(calls).isEmpty()
        val before = scrubs
        touch(BAR) { down(topCenter + Offset(0f, 20f)); drag(Offset(80f, 10f)); up() }
        assertThat(scrubs).isGreaterThan(before)
        // The next touch elsewhere is not blocked by the one before.
        touch(PAGER) { down(center); drag(Offset(0f, 300f)); up() }
        assertThat(calls.last()).isEqualTo("close")
    }

    @Test
    fun `a screen that is still moving takes no new swipe`() {
        ready = false
        show()
        touch(PAGER) { down(center); drag(Offset(0f, 300f)); up() }
        assertThat(calls).isEmpty()
    }

    @Test
    fun `the lift decides by direction first, then speed, then distance`() {
        val density = Density(1f)
        assertThat(closesOnRelease(0.8f, -500f, density)).isFalse()
        assertThat(closesOnRelease(0.05f, 1_500f, density)).isTrue()
        assertThat(closesOnRelease(0.1f, 0f, density)).isFalse()
        assertThat(closesOnRelease(0.3f, 0f, density)).isTrue()
    }

    @Test
    fun `only a clear movement down is a swipe down`() {
        assertThat(swipeIntent(Offset(3f, 7f), slop = 8f)).isEqualTo(SwipeIntent.UNDECIDED)
        assertThat(swipeIntent(Offset(3f, 20f), slop = 8f)).isEqualTo(SwipeIntent.DOWN)
        assertThat(swipeIntent(Offset(18f, 20f), slop = 8f)).isEqualTo(SwipeIntent.OTHER)
        assertThat(swipeIntent(Offset(0f, -20f), slop = 8f)).isEqualTo(SwipeIntent.OTHER)
    }

    private companion object {
        const val SCREEN = "screen"
        const val PAGER = "pager"
        const val DETAILS = "details"
        const val BAR = "bar"
    }
}
