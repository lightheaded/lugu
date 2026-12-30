package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UpdateDecisionTest {

    private val day = 24L * 60 * 60 * 1000
    private val hour = 60L * 60 * 1000
    private val now = 100 * day

    /** The README promises this, so it is the first test. */
    @Test
    fun `nothing is asked while the setting is off, and off is the default`() {
        assertThat(UpdateState().enabled).isFalse()
        assertThat(UpdateDecision.shouldAsk(enabled = false, nowMs = now, lastAttemptMs = 0, lastSuccessMs = 0)).isFalse()
    }

    @Test
    fun `one answer lasts a day, and a failure waits an hour`() {
        fun ask(attempt: Long, success: Long) = UpdateDecision.shouldAsk(true, now, attempt, success)
        assertThat(ask(0, 0)).isTrue()
        assertThat(ask(now - 2 * hour, now - 2 * hour)).isFalse()
        assertThat(ask(now - day, now - day)).isTrue()
        assertThat(ask(now - hour / 2, 0)).isFalse()
        assertThat(ask(now - hour, 0)).isTrue()
        assertThat(ask(now + day, now + day)).isTrue()
    }

    @Test
    fun `only a higher build is new`() {
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.98", "v0.2.0-alpha01.198")).isEqualTo("0.2.0-alpha01.198")
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.198", "v0.2.0-alpha01.198")).isNull()
        // A prerelease is on the phone, and Latest is older.
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.199", "v0.2.0-alpha01.198")).isNull()
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.199", "v0.2.0.210")).isEqualTo("0.2.0.210")
    }

    @Test
    fun `a local build and a strange tag say nothing`() {
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01-debug", "v0.2.0-alpha01.198")).isNull()
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.98", "v1.0.0.200/../../other")).isNull()
        assertThat(UpdateDecision.newerThan("0.2.0-alpha01.98", null)).isNull()
        assertThat(UpdateDecision.newerThan("", "v0.2.0-alpha01.198")).isNull()
    }

    @Test
    fun `the link is the page of that release`() {
        assertThat(UpdateState(true, "0.2.0-alpha01.198").releaseUrl)
            .isEqualTo("https://github.com/lightheaded/lugu/releases/tag/v0.2.0-alpha01.198")
        assertThat(UpdateState(true).releaseUrl).isNull()
    }
}
