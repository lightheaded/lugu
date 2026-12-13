package io.github.lightheaded.lugu.feature.settings

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.SmartRewind
import io.github.lightheaded.lugu.core.sync.PlaybackPrefs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The rewind after a pause keeps its order whatever is chosen: the short-pause rewind at most
 * the minimum, the minimum at most the maximum. A choice that breaks it moves the other one.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ResumeRewindPrefsTest {

    private val prefs = PlaybackPrefs(ApplicationProvider.getApplicationContext())

    /** The store outlives this class, so the settings screenshots must find the defaults. */
    @After
    fun putTheDefaultsBack() = runBlocking {
        val defaults = SmartRewind.Settings()
        prefs.setMaxRewindMs(defaults.maxRewindMs)
        prefs.setMinRewindMs(defaults.minRewindMs)
        prefs.setShortPauseRewindMs(defaults.shortPauseRewindMs)
        prefs.setFullRewindAfterMs(defaults.fullRewindAfterMs)
        prefs.setShortPauseUnderMs(defaults.shortPauseUnderMs)
        prefs.setResumeRewindEnabled(defaults.enabled)
    }

    @Test
    fun `the defaults, and each choice keeps the order`() = runTest {
        assertThat(prefs.currentSettings().resumeRewind).isEqualTo(SmartRewind.Settings())

        prefs.setMinRewindMs(45_000)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.minRewindMs).isEqualTo(45_000)
            assertThat(it.maxRewindMs).isEqualTo(45_000)
        }

        prefs.setMaxRewindMs(10_000)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.maxRewindMs).isEqualTo(10_000)
            assertThat(it.minRewindMs).isEqualTo(10_000)
        }

        prefs.setMinRewindMs(500)
        prefs.setShortPauseRewindMs(750)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindMs).isEqualTo(750)
            assertThat(it.minRewindMs).isEqualTo(750)
            assertThat(it.maxRewindMs).isEqualTo(10_000)
        }

        prefs.setMinRewindMs(250)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.minRewindMs).isEqualTo(250)
            assertThat(it.shortPauseRewindMs).isEqualTo(250)
        }

        prefs.setShortPauseRewindMs(-4)
        prefs.setFullRewindAfterMs(0)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindMs).isEqualTo(0)
            assertThat(it.fullRewindAfterMs).isGreaterThan(it.shortPauseUnderMs)
        }
    }

    @Test
    fun `no setter stores a fraction above one second`() = runTest {
        prefs.setShortPauseRewindMs(1_500)
        prefs.setMinRewindMs(2_400)
        prefs.setMaxRewindMs(12_600)
        prefs.setShortPauseUnderMs(1_250)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindMs).isEqualTo(2_000)
            assertThat(it.minRewindMs).isEqualTo(2_000)
            assertThat(it.maxRewindMs).isEqualTo(13_000)
            assertThat(it.shortPauseUnderMs).isEqualTo(1_000)
        }

        prefs.setShortPauseRewindMs(257)
        prefs.setShortPauseUnderMs(333)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindMs).isEqualTo(260)
            assertThat(it.shortPauseUnderMs).isEqualTo(330)
        }
    }

    @Test
    fun `the short pause stays under the full rewind, which stays above it`() = runTest {
        prefs.setShortPauseUnderMs(0)
        assertThat(prefs.currentSettings().resumeRewind.shortPauseUnderMs)
            .isEqualTo(SmartRewind.MIN_SHORT_PAUSE_UNDER_MS)

        prefs.setShortPauseUnderMs(10 * 60_000)
        assertThat(prefs.currentSettings().resumeRewind.shortPauseUnderMs)
            .isEqualTo(SmartRewind.MAX_SHORT_PAUSE_UNDER_MS)

        prefs.setFullRewindAfterMs(1_000)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.fullRewindAfterMs).isEqualTo(61_000)
        }
    }
}
