package io.github.lightheaded.lugu.core.sync

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.SmartRewind
import org.junit.Test

/**
 * The first release kept the rewind amounts in whole seconds. They moved to milliseconds
 * under new keys, and a choice that a listener made before the move must survive it.
 */
class ResumeRewindMigrationTest {

    private val oldShort = intPreferencesKey("resume_rewind_short_sec")
    private val oldMin = intPreferencesKey("resume_rewind_min_sec")
    private val oldMax = intPreferencesKey("resume_rewind_max_sec")
    private val fullAfter = intPreferencesKey("resume_rewind_full_after_sec")

    @Test
    fun `nothing stored reads as the defaults`() {
        assertThat(preferencesOf().resumeRewindSettings()).isEqualTo(SmartRewind.Settings())
    }

    @Test
    fun `old whole-second keys read as milliseconds`() {
        val old = preferencesOf(oldShort to 0, oldMin to 5, oldMax to 60, fullAfter to 15 * 60)
        old.resumeRewindSettings().let {
            assertThat(it.shortPauseRewindMs).isEqualTo(0)
            assertThat(it.minRewindMs).isEqualTo(5_000)
            assertThat(it.maxRewindMs).isEqualTo(60_000)
            assertThat(it.fullRewindAfterMs).isEqualTo(15 * 60_000)
            assertThat(it.shortPauseUnderMs).isEqualTo(SmartRewind.Settings().shortPauseUnderMs)
        }
    }

    @Test
    fun `a new key wins over an old one`() {
        val both = preferencesOf(oldMin to 5, ResumeRewindKeys.MIN_MS to 500)
        assertThat(both.resumeRewindSettings().minRewindMs).isEqualTo(500)
    }

    @Test
    fun `adopting moves each old value once and removes the old key`() {
        val prefs = mutablePreferencesOf(oldShort to 2, oldMin to 5, ResumeRewindKeys.MAX_MS to 45_000, oldMax to 90)
        prefs.adoptOldRewindKeys()

        assertThat(prefs[ResumeRewindKeys.SHORT_MS]).isEqualTo(2_000)
        assertThat(prefs[ResumeRewindKeys.MIN_MS]).isEqualTo(5_000)
        assertThat(prefs[ResumeRewindKeys.MAX_MS]).isEqualTo(45_000)
        assertThat(prefs[oldShort]).isNull()
        assertThat(prefs[oldMin]).isNull()
        assertThat(prefs[oldMax]).isNull()

        // A second run finds nothing to move and changes nothing.
        val before = prefs.toPreferences()
        prefs.adoptOldRewindKeys()
        assertThat(prefs.toPreferences()).isEqualTo(before)
    }
}
