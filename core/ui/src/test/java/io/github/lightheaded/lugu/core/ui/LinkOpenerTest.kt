package io.github.lightheaded.lugu.core.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** A link leaves lugu as a view intent, and says so when nothing takes it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LinkOpenerTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = shadowOf(ApplicationProvider.getApplicationContext<Application>())

    private fun open(address: String) {
        lateinit var opener: (String) -> Unit
        compose.setContent { opener = rememberLinkOpener() }
        compose.runOnIdle { opener(address) }
    }

    @Test
    fun `an address is opened with a view intent`() {
        open("obsidian://open?vault=Example&file=Notes")

        val intent = app.nextStartedActivity
        assertThat(intent.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent.dataString).isEqualTo("obsidian://open?vault=Example&file=Notes")
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
    }

    @Test
    fun `an address no app takes gives a message and no crash`() {
        // From here on, the system throws for an address that no installed app declares.
        app.checkActivities(true)

        open("obsidian://open?vault=Example")

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(LINK_NOT_OPENED)
    }
}
