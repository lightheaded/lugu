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
        prefs.setMaxRewindSec(defaults.maxRewindSec)
        prefs.setMinRewindSec(defaults.minRewindSec)
        prefs.setShortPauseRewindSec(defaults.shortPauseRewindSec)
        prefs.setFullRewindAfterSec(defaults.fullRewindAfterSec)
        prefs.setResumeRewindEnabled(defaults.enabled)
    }

    @Test
    fun `the defaults, and each choice keeps the order`() = runTest {
        assertThat(prefs.currentSettings().resumeRewind).isEqualTo(SmartRewind.Settings())

        prefs.setMinRewindSec(45)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.minRewindSec).isEqualTo(45)
            assertThat(it.maxRewindSec).isEqualTo(45)
        }

        prefs.setMaxRewindSec(10)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.maxRewindSec).isEqualTo(10)
            assertThat(it.minRewindSec).isEqualTo(10)
        }

        prefs.setMinRewindSec(2)
        prefs.setShortPauseRewindSec(3)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindSec).isEqualTo(3)
            assertThat(it.minRewindSec).isEqualTo(3)
            assertThat(it.maxRewindSec).isEqualTo(10)
        }

        prefs.setShortPauseRewindSec(-4)
        prefs.setFullRewindAfterSec(0)
        prefs.currentSettings().resumeRewind.let {
            assertThat(it.shortPauseRewindSec).isEqualTo(0)
            assertThat(it.fullRewindAfterSec).isGreaterThan(SmartRewind.FLOOR_SEC)
        }
    }
}
