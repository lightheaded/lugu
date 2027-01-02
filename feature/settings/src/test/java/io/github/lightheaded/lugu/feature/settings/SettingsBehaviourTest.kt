package io.github.lightheaded.lugu.feature.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.LuguDatabase
import io.github.lightheaded.lugu.core.sync.CrashReportingPrefs
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.PlayerSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What the settings screen does when it is used, as opposed to what it looks like.
 *
 * The real [SettingsScreen] over the real [SettingsViewModel], so a search hit here is a
 * hit on the entry list that ships, not on a copy of it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SettingsBehaviourTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: LuguDatabase
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        viewModel = settingsViewModelForTest(context, database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    /**
     * The switch alone is a small target at the far edge of the row. A tap on the title
     * is the tap most people make, and before this it did nothing.
     */
    @Test
    fun `a tap on a switch row's title flips the switch`() {
        viewModel.onQueryChange("crash reports")
        show()
        awaitText("Send crash reports")

        compose.onNodeWithText("Send crash reports").assertIsOff()
        compose.onNodeWithText("Send crash reports", useUnmergedTree = true).performClick()

        compose.onNodeWithText("Send crash reports").assertIsOn()
        assertThat(CrashReportingPrefs(context).isEnabled()).isTrue()
    }

    /** One row, one control: TalkBack reads the title and the state together, once. */
    @Test
    fun `a switch row is one control, not a title and a switch`() {
        viewModel.onQueryChange("crash reports")
        show()
        awaitText("Send crash reports")

        compose.onNodeWithText("Send crash reports").assert(isToggleable())
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
    }

    /**
     * The words the Connection screen's own users arrive with. The link sits inside the
     * Account entry, and search reads only an entry's title, category and keywords, so
     * these words have to be in its keywords. "Nothing matches" would tell them lugu has
     * no such setting.
     */
    @Test
    fun `searching for what sits in front of the server finds the Connection screen`() {
        show()
        for (query in listOf("connection", "proxy", "certificate", "header", "cloudflare")) {
            viewModel.onQueryChange(query)
            awaitText("Connection")

            compose.onNodeWithText("Connection").assertExists("No Connection link for \"$query\"")
            compose.onAllNodesWithText("Nothing matches", substring = true).assertCountEquals(0)
        }
    }

    /** The words somebody looking for the new-book notification would type. */
    @Test
    fun `searching for new books finds the new-book switch`() {
        show()
        for (query in listOf("new books", "audiobook notification", "book added", "notify")) {
            viewModel.onQueryChange(query)
            awaitText("Tell me about new books")

            compose.onNodeWithText("Tell me about new books").assertExists("No new-book switch for \"$query\"")
        }
    }

    @Test
    fun `the new-book switch starts off and turns the setting on`() {
        viewModel.onQueryChange("new books")
        show()
        awaitText("Tell me about new books")

        compose.onNodeWithText("Tell me about new books").assertIsOff()
        compose.onNodeWithText("Tell me about new books", useUnmergedTree = true).performClick()

        // The setting goes through DataStore and back, on its own thread, before the row
        // can show it.
        compose.waitUntil(timeoutMillis = 5_000) {
            runCatching { compose.onNodeWithText("Tell me about new books").assertIsOn() }.isSuccess
        }
        assertThat(runBlocking { DownloadPrefs(context).current().notifyNewBooks }).isTrue()
    }

    /**
     * The declaration the screen ships, not a copy: each category in one piece, so every
     * entry sits under its own heading, and the categories in the order a listener looks.
     * The switches that reveal more rows are on, so those rows are checked too.
     */
    @Test
    fun `each category is declared in one piece, in the order a listener expects`() {
        val everything = PlayerSettings().let {
            it.copy(
                speed = it.speed.copy(separatePodcastSpeed = true),
                sleep = it.sleep.copy(shakeToExtend = true),
            )
        }
        val entries = declaredEntries(SettingsUiState(settings = everything))

        assertThat(SettingsIndex.splitCategories(entries)).isEmpty()
        assertThat(entries.map { it.category }.distinct()).containsExactly(
            "Speed",
            "Skipping and buttons",
            "Rewind after a pause",
            "Sleep timer",
            "Sound",
            "Up next",
            "Podcast trimming",
            "Library",
            "Downloads",
            "Streaming",
            "Headphones and car",
            "Notices and notifications",
            "Account",
            "Diagnostics",
            "About",
        ).inOrder()
        assertThat(entries.map { it.id }).containsAtLeast("speed-podcast-default", "sleep-extend")
    }

    @Test
    fun `the rewind after a pause has its five amounts, and search finds them`() {
        val entries = declaredEntries(SettingsUiState())
        val ids = entries.map { it.id }

        assertThat(ids).containsAtLeast(
            "resume-rewind",
            "resume-rewind-short-under",
            "resume-rewind-short",
            "resume-rewind-min",
            "resume-rewind-max",
            "resume-rewind-full-after",
        ).inOrder()
        assertThat(SettingsIndex.filter(entries, "short pause").map { it.id }).contains("resume-rewind-short")
        assertThat(SettingsIndex.filter(entries, "pause length").map { it.id }).contains("resume-rewind-short-under")
        assertThat(SettingsIndex.filter(entries, "threshold").map { it.id }).contains("resume-rewind-short-under")
        assertThat(SettingsIndex.filter(entries, "minimum rewind").map { it.id }).contains("resume-rewind-min")
        assertThat(SettingsIndex.filter(entries, "maximum rewind").map { it.id }).contains("resume-rewind-max")
        assertThat(SettingsIndex.filter(entries, "full rewind").map { it.id }).contains("resume-rewind-full-after")
        assertThat(SettingsIndex.filter(entries, "smart rewind").map { it.id }).contains("resume-rewind")
    }

    /** The gear on the Downloads screen opens this list, and it must hold every one of them. */
    @Test
    fun `the downloads sheet draws every download setting and nothing else`() {
        compose.setContent { MaterialTheme { DownloadSettingsList(viewModel) } }
        awaitText("Wi-Fi only")

        for (title in listOf(
            "Wi-Fi only",
            "Only while charging",
            "Storage cap",
            "Delete books you have listened to",
            "Download queued items on Wi-Fi",
            "Keep the next in a series ready",
            "Keep recent episodes ready",
        )) {
            compose.onNodeWithText(title).assertExists()
        }
        compose.onNodeWithText("Default speed").assertDoesNotExist()
    }

    /** Up next shows the same switch, so the title is shared. The old title still finds it. */
    @Test
    fun `the queue download switch is found by its new title and by its old one`() {
        val entries = declaredEntries(SettingsUiState())

        assertThat(entries.single { it.id == "auto-download-queue" }.title)
            .isEqualTo("Download queued items on Wi-Fi")
        for (query in listOf("download what is queued", "download queued items", "unmetered", "up next download")) {
            assertThat(SettingsIndex.filter(entries, query).map { it.id }).contains("auto-download-queue")
        }
    }

    @Test
    fun `with the rewind off, only its switch is left`() {
        val off = PlayerSettings().let { it.copy(resumeRewind = it.resumeRewind.copy(enabled = false)) }
        val ids = declaredEntries(SettingsUiState(settings = off)).map { it.id }

        assertThat(ids).contains("resume-rewind")
        assertThat(ids).containsNoneOf("resume-rewind-short", "resume-rewind-min", "resume-rewind-max", "resume-rewind-full-after")
    }

    /** The time stays: the sleep sheet's Add chip uses it with shake off too. */
    @Test
    fun `with shake off, only how hard to shake is hidden`() {
        val ids = declaredEntries(SettingsUiState()).map { it.id }

        assertThat(ids).doesNotContain("sleep-shake-sensitivity")
        assertThat(ids).contains("sleep-extend")
    }

    private fun declaredEntries(state: SettingsUiState): List<SettingEntry> {
        var entries: List<SettingEntry> = emptyList()
        compose.setContent {
            MaterialTheme {
                entries = settingEntries(
                    state = state,
                    signOut = SignOutState(),
                    viewModel = viewModel,
                    onOpenLicenses = {},
                    onOpenPlaybackRecord = {},
                    onOpenStats = {},
                    onOpenAccounts = {},
                    onOpenFeedback = {},
                    onOpenConnection = {},
                )
            }
        }
        compose.waitForIdle()
        return entries
    }

    /**
     * Waits until [text] is on screen.
     *
     * The screen state is a combine, and some of its sources emit from other threads: the
     * account comes from a Room flow, and the web-client check reads its store on the IO
     * dispatcher. The compose rule does not wait for those threads. Until all of them emit,
     * the screen shows the initial state: no query, so the full
     * list, with "Send crash reports" far below the fold of the lazy column. In the first test
     * of a JVM that first read is slow, so a plain query found no node there and found it in
     * every later test.
     */
    private fun awaitText(text: String) {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun show() {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    onBack = {},
                    onSignedOut = {},
                    onOpenLicenses = {},
                    viewModel = viewModel,
                )
            }
        }
    }
}
