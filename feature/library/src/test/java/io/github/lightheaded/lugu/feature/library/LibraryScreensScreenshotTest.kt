package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.db.BrowseGroup
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.Library
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaProgress
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.model.PodcastTrim
import io.github.lightheaded.lugu.core.model.formatLengthCompact
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.core.sync.EpisodeHit
import io.github.lightheaded.lugu.core.sync.QueueItem
import io.github.lightheaded.lugu.core.sync.SearchResults
import io.github.lightheaded.lugu.core.sync.ShelfEntry
import io.github.lightheaded.lugu.core.sync.ShelfKind
import io.github.lightheaded.lugu.core.ui.LuguDarkColors
import io.github.lightheaded.lugu.core.ui.LuguLightColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Catches a silent change to how the library, the item page and the queue look.
 *
 * Everything else in this module is asserted on in words — a sort order, a subline, which
 * rows a filter keeps. None of that notices a card that has lost its progress bar, a
 * selection tick that has stopped being visible over a dark cover, or a colour that only
 * goes wrong in one theme. That is what these are for, and it is why every screen is
 * recorded in both themes: a light-only baseline lets a dark-mode regression through, and
 * dark mode is when most of this app is used.
 *
 * On what is being photographed. Every screen in lugu takes a Hilt view model of a final
 * class whose dependencies are final classes over Room, DataStore and Ktor, so no test can
 * give one fabricated state.
 *
 * The Library tab is past that. `LibraryScreen` keeps the view model and hands everything
 * it draws to [LibraryContent], which takes plain state and plain callbacks, so
 * [LibraryTabPreview] and [LibrarySelectionPreview] photograph the real screen. A change
 * to the order of the blocks in `LibraryScreen.kt` now fails those two.
 *
 * Every other picture here is still of a screen's own components — [ItemCard],
 * [ShelfRowView], [ContinueCard], [ListControlsBar], [DownloadButton], [RowActionsMenu],
 * [PodcastTrimSection], [EpisodeRowView], [EpisodeDetail] — arranged the
 * way the screen arranges them. That covers the parts where the design decisions live and
 * where a regression shows. It does not cover the assembly: a change to the order of the
 * blocks in one of those screen files does not fail these. Give each remaining screen the
 * same split to close the gap.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class LibraryScreensScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the home tab shows what to pick up and the shelves under it`() {
        capture("home_tab_light", dark = false) { HomeShellPreview(libraryTab = false) }
    }

    @Test
    fun `the home tab reads correctly in the dark`() {
        capture("home_tab_dark", dark = true) { HomeShellPreview(libraryTab = false) }
    }

    /** Not a picture: the button and the card under it are two things to press. */
    @Test
    fun `a tap on a shelf card opens it, and only its button plays`() {
        val card = CONTINUE_CARDS[2]
        val opened = mutableListOf<String>()
        val played = mutableListOf<String>()
        compose.setContent {
            ScreenshotTheme(dark = false) {
                ShelfRowView(
                    title = ShelfKind.CONTINUE.label,
                    cards = listOf(card),
                    coverUrlFor = { null },
                    onOpenCard = { opened += it.key },
                    onPlayPauseCard = { played += it.key },
                )
            }
        }

        compose.onNodeWithContentDescription(card.title).performClick()
        assertThat(opened).containsExactly(card.key)
        assertThat(played).isEmpty()

        compose.onNodeWithContentDescription("Resume ${card.title}").performClick()
        assertThat(opened).hasSize(1)
        assertThat(played).containsExactly(card.key)
    }

    @Test
    fun `a search lists each kind of result in its own section`() {
        capture("search_light", dark = false) { SearchPreview() }
    }

    @Test
    fun `a search reads correctly in the dark`() {
        capture("search_dark", dark = true) { SearchPreview() }
    }

    @Test
    fun `the continue card reports what is playing and what is not`() {
        capture("continue_card_light", dark = false) { ContinueCardStatesPreview() }
    }

    @Test
    fun `the continue card reports what is playing in the dark`() {
        capture("continue_card_dark", dark = true) { ContinueCardStatesPreview() }
    }

    @Test
    fun `the library tab shows the grid under its controls`() {
        capture("library_tab_light", dark = false) { HomeShellPreview(libraryTab = true) }
    }

    @Test
    fun `the library tab reads correctly in the dark`() {
        capture("library_tab_dark", dark = true) { HomeShellPreview(libraryTab = true) }
    }

    @Test
    fun `a podcast library opens on its episodes under the same chips`() {
        capture("library_episodes_light", dark = false) { EpisodesTabPreview() }
    }

    @Test
    fun `the episodes of a podcast library read correctly in the dark`() {
        capture("library_episodes_dark", dark = true) { EpisodesTabPreview() }
    }

    @Test
    fun `a selection is visible over every cover in the grid`() {
        capture("library_selection_light", dark = false) { LibrarySelectionPreview() }
    }

    @Test
    fun `a selection is visible over every cover in the dark`() {
        capture("library_selection_dark", dark = true) { LibrarySelectionPreview() }
    }

    @Test
    fun `a book page leads with resume, download and the group links`() {
        capture("item_book_light", dark = false) { BookPagePreview() }
    }

    @Test
    fun `a book page reads correctly in the dark`() {
        capture("item_book_dark", dark = true) { BookPagePreview() }
    }

    @Test
    fun `a podcast page leads with the episode list and its count`() {
        capture("item_podcast_light", dark = false) { PodcastPagePreview() }
    }

    @Test
    fun `a podcast page reads correctly in the dark`() {
        capture("item_podcast_dark", dark = true) { PodcastPagePreview() }
    }

    @Test
    fun `an episode page reads its notes and offers the way in`() {
        capture("episode_light", dark = false) { EpisodePagePreview() }
    }

    @Test
    fun `an episode page reads correctly in the dark`() {
        capture("episode_dark", dark = true) { EpisodePagePreview() }
    }

    @Test
    fun `the trim controls tell a show's own setting from the default`() {
        capture("podcast_trim_light", dark = false) { PodcastTrimPreview() }
    }

    @Test
    fun `the trim controls tell the two states apart in the dark`() {
        capture("podcast_trim_dark", dark = true) { PodcastTrimPreview() }
    }

    @Test
    fun `the queue numbers its rows and offers the drag handle`() {
        capture("queue_light", dark = false) { QueuePreview() }
    }

    @Test
    fun `the queue reads correctly in the dark`() {
        capture("queue_dark", dark = true) { QueuePreview() }
    }

    @Test
    fun `an author page offers the list controls over the grid in series order`() {
        capture("author_page_light", dark = false) { AuthorPagePreview() }
    }

    @Test
    fun `an author page reads correctly in the dark`() {
        capture("author_page_dark", dark = true) { AuthorPagePreview() }
    }

    @Test
    fun `a series page numbers its volumes under the list controls`() {
        capture("series_page_light", dark = false) { SeriesPagePreview() }
    }

    @Test
    fun `a series page reads correctly in the dark`() {
        capture("series_page_dark", dark = true) { SeriesPagePreview() }
    }

    @Test
    fun `the downloads screen shows the queue in its order above the downloaded items`() {
        capture("downloads_queue_light", dark = false) { DownloadsQueuePreview() }
    }

    @Test
    fun `the downloads queue reads correctly in the dark`() {
        capture("downloads_queue_dark", dark = true) { DownloadsQueuePreview() }
    }

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent { ScreenshotTheme(dark = dark, content = content) }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }
}

/**
 * lugu's palette without dynamic colour.
 *
 * The app prefers the wallpaper's colours from Android 12 onwards, which are by
 * definition not the same on two phones and so cannot be a baseline. These are the
 * colours lugu falls back to, which is what runs below Android 12 and wherever dynamic
 * colour is off — and they exercise the same light and dark code paths.
 */
@Composable
private fun ScreenshotTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) {
        LuguDarkColors
    } else {
        LuguLightColors
    }
    MaterialTheme(colorScheme = colors) {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}

// ---------------------------------------------------------------------------------------
// Fabricated state. Invented titles and names throughout: nothing here comes from a real
// server, and nothing identifies one.
// ---------------------------------------------------------------------------------------

private fun book(
    id: String,
    title: String,
    author: String? = null,
    series: String? = null,
    narrator: String? = null,
    hours: Double = 9.0,
    description: String? = null,
) = LibraryItem(
    id = id,
    libraryId = "lib_books",
    mediaType = MediaType.BOOK,
    title = title,
    authorName = author,
    narratorName = narrator,
    seriesName = series,
    description = description,
    durationSec = hours * 3600,
)

private fun progress(fraction: Double, durationSec: Double) = MediaProgress(
    libraryItemId = "unused",
    currentTimeSec = durationSec * fraction,
    durationSec = durationSec,
    progress = fraction,
)

private val LIGHTHOUSE = book(
    id = "li_1",
    title = "The Lighthouse Wakes",
    author = "James T. R. Corven",
    narrator = "Jefferson Vale",
    series = "The Breakwater #1",
    hours = 11.5,
    description = "A keeper who has not spoken to anyone in four months finds the lamp " +
        "already lit, and has to decide which of the two of them is wrong.",
)

private val LIGHTHOUSE_FACTS = ItemFacts(
    publishedYear = "2019",
    publisher = "Harbour Press",
    genres = listOf("Mystery", "Sea stories"),
    language = "English",
    isbn = "978-0-00-000000-2",
    isAbridged = true,
    audioFileCount = 12,
    audioCodecs = listOf("mp3"),
    audioBitRates = 64_000L..128_000L,
)

private val GRID_BOOKS = listOf(
    LibraryRow(LIGHTHOUSE, progress(0.42, 11.5 * 3600)),
    LibraryRow(book("li_2", "Salt and Shortwave", "Ada Merriweather", hours = 7.0), null),
    LibraryRow(book("li_3", "The Quiet Ordnance", "Peregrine Osk", hours = 14.0), progress(0.91, 14 * 3600.0)),
    LibraryRow(book("li_4", "Nine Days of Rain", "Ada Merriweather", hours = 5.5), null),
    LibraryRow(book("li_5", "A Map of Small Harbours", "Constance Yew", hours = 18.0), progress(0.07, 18 * 3600.0)),
    LibraryRow(book("li_6", "Winter Berth", "James T. R. Corven", hours = 9.5), null),
)

private val PODCAST = LibraryItem(
    id = "li_pod",
    libraryId = "lib_pods",
    mediaType = MediaType.PODCAST,
    title = "Coastal Signal",
    subtitle = "Long conversations about short waves",
    authorName = "Coastal Signal Collective",
    durationSec = 0.0,
    numEpisodes = 214,
)

/**
 * Published dates sit years in the past on purpose. The subline turns anything inside the
 * last week into "3 days ago", which would make the picture depend on the day it was
 * taken.
 */
private fun episode(
    id: String,
    title: String,
    season: String?,
    number: String,
    minutes: Int,
    description: String? = null,
) =
    PodcastEpisode(
        id = id,
        libraryItemId = "li_pod",
        title = title,
        description = description,
        episodeNumber = number,
        season = season,
        publishedAtMs = 1_710_000_000_000L,
        durationSec = minutes * 60.0,
    )

/**
 * The state names come from [DownloadState] rather than from a hand-typed string.
 *
 * They were typed in upper case here, and the constants are lower case, so neither row
 * matched any state the control knows: both drew the cancel ring meant for a download in
 * flight, and the baselines recorded that as the picture of "downloaded". The point of
 * these three rows is one row per state, so the names have to be the real ones.
 */
private val EPISODES = listOf(
    EpisodeRow(
        episode("ep_1", "The 40-metre band, and who is still on it", "2", "14", 74),
        progress(0.33, 74 * 60.0),
        DownloadStatus("li_pod", "ep_1", "", null, DownloadState.COMPLETED, 1f, 0, 0, null),
    ),
    EpisodeRow(
        episode("ep_2", "Ferry timetables as numbers stations", "2", "13", 58),
        null,
        DownloadStatus("li_pod", "ep_2", "", null, DownloadState.DOWNLOADING, 0.35f, 0, 0, null),
    ),
    EpisodeRow(episode("ep_3", "A quiet hour on 500 kHz", "2", "12", 41), null, null),
    // Finished, so its play button is the Replay icon: a press plays it from the start.
    EpisodeRow(
        episode("ep_4", "Signal reports from the lightship", "2", "11", 63),
        progress(1.0, 63 * 60.0).copy(isFinished = true),
        null,
    ),
)

/**
 * Show notes as a feed actually writes them: paragraphs, a link, and an entity.
 *
 * The markup is the point of the picture. Every one of these was drawn as a literal tag
 * before there was anything to read HTML, and a baseline of the rendered form is what
 * would catch that coming back.
 */
private val NOTES_EPISODE = episode(
    id = "ep_notes",
    title = "The 40-metre band, and who is still on it",
    season = "2",
    number = "14",
    minutes = 74,
    description = "<p>A quiet evening on the band with <b>Ada Merriweather</b>, who has " +
        "been listening to it since she was nine.</p><p>Charts, logs &amp; a map of what " +
        "was heard are at <a href=\"https://example.org/coastal/40m\">the show page</a>." +
        "</p><ul><li>What a quiet sun does to the evenings</li><li>Why the ferries stopped " +
        "answering</li></ul>",
)

private val NOTES_STATE = EpisodeUiState(
    showTitle = "Coastal Signal",
    episode = NOTES_EPISODE,
    progressFraction = 0.33f,
    positionSec = 0.33 * 74 * 60,
    download = DownloadStatus("li_pod", "ep_notes", "", null, DownloadState.COMPLETED, 1f, 0, 0, null),
    loaded = true,
)

/** A book on a shelf: no episode, and the whole book is what is being played. */
private fun card(row: LibraryRow) = ShelfCard(
    ShelfEntry(row.item, playedDurationSec = row.item.durationSec),
    row.progress,
)

/**
 * One part-heard episode, which is what the continue shelf is a list of now.
 *
 * The played duration is the episode's, not the show's — a podcast has no duration of its
 * own worth reading, and taking the item's would report minutes left of a feed that never
 * ends.
 */
private fun episodeCard(id: String, title: String, minutes: Int, fraction: Double) = ShelfCard(
    ShelfEntry(
        item = PODCAST,
        episodeId = id,
        episodeTitle = title,
        playedDurationSec = minutes * 60.0,
    ),
    progress(fraction, minutes * 60.0),
)

/**
 * Three episodes of one show and a book, in the order the query returns them.
 *
 * The three episodes are the point: a listener with several on the go used to get one card
 * for the show, and picking either of the other two meant going to the podcast's page and
 * hunting. They are also why every list here is keyed on the entry rather than the item.
 */
private val CONTINUE_CARDS = listOf(
    episodeCard("ep_1", "The 40-metre band, and who is still on it", 74, 0.33),
    card(GRID_BOOKS.first()),
    episodeCard("ep_4", "Coast stations, one by one", 52, 0.61),
    episodeCard("ep_5", "What the trawlers still send at night", 66, 0.12),
)

private val QUEUE = listOf(
    QueueItem("li_2", null, "Salt and Shortwave", "Ada Merriweather", MediaType.BOOK, 7 * 3600.0, null, true, 0.0, false),
    QueueItem("li_pod", "ep_2", "Ferry timetables as numbers stations", "Coastal Signal", MediaType.PODCAST, 58 * 60.0, null, false, 0.0, false),
    QueueItem("li_6", null, "Winter Berth", "James T. R. Corven", MediaType.BOOK, 9.5 * 3600, null, false, 0.0, true),
)

// ---------------------------------------------------------------------------------------
// The screens, assembled from their own components.
// ---------------------------------------------------------------------------------------

/**
 * The signed-in shell: one top bar and one tab bar over whichever tab is showing.
 *
 * Both tabs are photographed because the split between them — "what should I play now"
 * against "show me everything" — is the decision the shell exists to carry, and a
 * regression that merged them back would be invisible to every other test here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeShellPreview(libraryTab: Boolean) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("lugu") },
                actions = {
                    HomeTopBarActions(onOpenSearch = {}, onOpenQueue = {}, onOpenDownloads = {}, onOpenSettings = {})
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = !libraryTab,
                    onClick = {},
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = libraryTab,
                    onClick = {},
                    icon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null) },
                    label = { Text("Library") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (libraryTab) LibraryTabPreview() else HomeTabPreview()
        }
    }
}

/**
 * The real search screen, through [SearchContent], with one result of each kind and an
 * episode section long enough to need "Show all".
 */
@Composable
private fun SearchPreview() {
    val state = SearchUiState(
        query = "vale",
        results = SearchResults(
            query = "vale",
            items = listOf(
                book("li_9", "Vale of Lanterns", "Ada Merriweather", series = "The Breakwater #3"),
                LIGHTHOUSE,
            ),
            episodes = (1..6).map { n ->
                EpisodeHit(
                    itemId = "pod_1",
                    episodeId = "ep_$n",
                    title = "Down in the vale, part $n",
                    podcastTitle = "Night Shift Radio",
                    publishedAtMs = 0L,
                    durationSec = 1800.0,
                )
            },
            narrators = listOf(BrowseGroup("Jefferson Vale", 4)),
            series = listOf(BrowseGroup("Valewood Chronicles", 2)),
        ),
    )
    SearchContent(
        state = state,
        coverUrlFor = { null },
        onQueryChange = {},
        onOpenItem = {},
        onOpenEpisode = { _, _ -> },
        onOpenGroup = { _, _ -> },
        onOpenCollection = {},
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun HomeTabPreview() {
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            // The head of the continue shelf is an episode here, and it is the one thing
            // in the player: the card says Pause, which is the whole of the second fix.
            ContinueCard(
                card = CONTINUE_CARDS.first(),
                coverUrl = null,
                isPlaying = true,
                onOpen = {},
                onPlayPause = {},
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        item {
            // Every card here is part-heard, so every cover has the play button, which is
            // the only part of a card that starts audio. The header chevron is on every
            // shelf, because every shelf links to the Library tab.
            // Without its head: the card above shows that one, as `homeShelves` rules.
            ShelfRowView(
                title = ShelfKind.CONTINUE.label,
                cards = CONTINUE_CARDS.drop(1),
                coverUrlFor = { null },
                onOpenCard = {},
                onPlayPauseCard = {},
                onMore = {},
            )
        }
        item {
            // The counterpart: nothing on a next-in-series shelf has been started, so no
            // card carries a play button and a tap opens the book's page. One card and not
            // three, so the "See all" tile a truncated row grows at its end sits inside
            // the frame — at the row's real length it is exactly the part of the screen
            // a baseline cannot reach.
            ShelfRowView(
                title = ShelfKind.NEXT_IN_SERIES.label,
                cards = GRID_BOOKS.drop(1).filter { it.progress == null }.take(1).map(::card),
                coverUrlFor = { null },
                onOpenCard = {},
                onPlayPauseCard = {},
                onMore = {},
                hasMore = true,
            )
        }
    }
}

/**
 * The resume card in both of the states it now has.
 *
 * The button used to be a Play icon whatever the player was doing, so pressing it left the
 * card looking untouched and gave no way to pause from there. The top card is what is
 * loaded and running; the bottom one is something else entirely, and still offers a start.
 */
@Composable
private fun ContinueCardStatesPreview() {
    Column {
        ContinueCard(
            card = CONTINUE_CARDS.first(),
            coverUrl = null,
            isPlaying = true,
            onOpen = {},
            onPlayPause = {},
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        ContinueCard(
            card = CONTINUE_CARDS[1],
            coverUrl = null,
            isPlaying = false,
            onOpen = {},
            onPlayPause = {},
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/**
 * The Library tab, drawn by the screen's own composable.
 *
 * [LibraryContent] is the whole content of `LibraryScreen`, so this picture covers the
 * order of the blocks as well as the blocks themselves: the library picker chips, the
 * browse links with Collections at the end of them, the search and sort row, the filter
 * chips and the grid. This test used to build that order by hand, and so could not fail
 * when the screen changed it — two blocks swapped in `LibraryScreen.kt` left the baseline
 * untouched.
 *
 * Two libraries in the state, because the picker draws only with more than one, and the
 * picker is the fixed control the status strip must never cover. See the Compose overlay
 * rule in `CLAUDE.md`.
 */
@Composable
private fun LibraryTabPreview() {
    LibraryContent(
        state = LIBRARY_STATE,
        queryText = LIBRARY_STATE.query,
        coverUrlFor = { null },
        controls = INERT_CONTROLS,
        selection = INERT_SELECTION,
        onOpenItem = {},
        onBrowse = {},
        onOpenCollections = {},
        onOpenEpisodes = {},
    )
}

/** The Library tab on a podcast library: the episode list in place of the grid. */
@Composable
private fun EpisodesTabPreview() {
    val rows = EPISODES.map { AllEpisodesRow(it, podcastTitle = "The Long Wave") }
    LibraryContent(
        state = LIBRARY_STATE.copy(selectedLibraryId = "lib_pods", isPodcastLibrary = true, items = emptyList()),
        queryText = "",
        coverUrlFor = { null },
        controls = INERT_CONTROLS,
        selection = INERT_SELECTION,
        onOpenItem = {},
        onBrowse = {},
        onOpenCollections = {},
        onOpenEpisodes = {},
        view = LibraryTabView.EPISODES,
        episodes = { browseLinks ->
            EpisodesPane(
                state = AllEpisodesUiState(
                    libraryId = "lib_pods",
                    episodes = rows,
                    episodeCount = rows.size,
                    loaded = true,
                ),
                queryText = "",
                library = EpisodesLibrary("lib_pods"),
                actions = EpisodesActions(),
                rowActions = EpisodeRowActions(),
                selection = EpisodeSelectionActions(),
                browseLinks = browseLinks,
            )
        },
    )
}

/**
 * The same screen with a selection running.
 *
 * The scrim and the tick are the whole point of this one. The first attempt marked a
 * chosen card with a two-pixel outline, which disappears against a busy jacket at arm's
 * length — and on a grid that means acting on the wrong eight books.
 *
 * The selection bar comes from the state rather than from a hand-built bar, so the picture
 * also proves what the bar covers while a selection runs: the browse links go, and the picker
 * chips, the search and the filters stay.
 */
@Composable
private fun LibrarySelectionPreview() {
    LibraryContent(
        state = LIBRARY_STATE.copy(
            selectionActive = true,
            selectedIds = setOf("li_1", "li_3", "li_4"),
        ),
        queryText = LIBRARY_STATE.query,
        coverUrlFor = { null },
        controls = INERT_CONTROLS,
        selection = INERT_SELECTION,
        onOpenItem = {},
        onBrowse = {},
        onOpenCollections = {},
        onOpenEpisodes = {},
    )
}

/**
 * The Library tab's state, with nothing in flight.
 *
 * No error, no note and no sync, so the status strip says nothing and draws nothing. The
 * strip has pictures of its own in `core:ui`, and a strip in these would cover the grid
 * they exist for. Six rows is well under the fast-scroll rail's threshold, so no rail
 * either — which is what the hand-built version drew too.
 */
private val LIBRARY_STATE = LibraryUiState(
    libraries = listOf(
        Library("lib_books", "Books", MediaType.BOOK, 0),
        Library("lib_pods", "Podcasts", MediaType.PODCAST, 1),
    ),
    selectedLibraryId = "lib_books",
    items = GRID_BOOKS,
    sort = ItemSort.TITLE,
    filter = ListFilter.ALL,
    loaded = true,
)

/** Every control wired to nothing: a picture takes no input. */
private val INERT_CONTROLS = LibraryControlActions(
    onSelectLibrary = {},
    onQueryChange = {},
    onSortSelected = {},
    onFilterSelected = {},
    onPullToRefresh = {},
    onDismissStatus = {},
)

private val INERT_SELECTION = LibrarySelectionActions(
    onToggle = {},
    onClear = {},
    onSelectAll = {},
    onDownload = {},
    onAddToQueue = {},
    onSetFinished = {},
)

/**
 * A book's page: resume, download and the queue menu on one row, then the group links.
 *
 * A book and a podcast are photographed separately because the page is genuinely two
 * pages — a book leads with a resume row, a podcast leads with its episode list — and the
 * two have regressed independently before.
 *
 * A podcast page also carries its own primary play action and a "get new episodes" button.
 * Both are drawn here from the real composables, [PodcastPlayRow] and [GetNewEpisodesRow],
 * so the picture covers the two controls the podcast page leads with.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookPagePreview() {
    val position = 0.42 * LIGHTHOUSE.durationSec
    ItemPageScaffold(LIGHTHOUSE.title) {
        item { ItemHeader(LIGHTHOUSE, coverUrl = null, series = emptyList(), onBrowseGroup = { _, _ -> }) }
        item { LinearProgressIndicator(progress = { 0.42f }, modifier = Modifier.fillMaxWidth()) }
        // The label comes from the real rule, so the picture shows what a listener sees.
        item {
            BookActionRow(
                playLabel = playLabel(isFinished = false, positionSec = position, durationSec = LIGHTHOUSE.durationSec),
                download = null,
                isFinished = false,
                onPlay = {},
                onDownload = {},
                onRemoveDownload = {},
                onPlayNext = {},
                onAddToQueue = {},
                onSetFinished = {},
                onOpenCollections = {},
            )
        }
        item { Text(LIGHTHOUSE.description.orEmpty(), style = MaterialTheme.typography.bodyMedium) }
        item { BookDetailsSection(details = bookDetails(LIGHTHOUSE, LIGHTHOUSE_FACTS), onOpenNarrator = {}) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PodcastPagePreview() {
    ItemPageScaffold(PODCAST.title) {
        item { ItemHeader(PODCAST, coverUrl = null, series = emptyList(), onBrowseGroup = { _, _ -> }) }
        // The label comes from the real rule and not from a literal string, so the picture
        // shows what a listener sees. The fixture holds one episode in progress, which is
        // the first branch of podcastPlayTarget: "Continue" plus that episode's title.
        item {
            PodcastPlayRow(target = checkNotNull(podcastPlayTarget(EPISODES)), onPlay = {})
        }
        // Photographed in its idle state. The busy state swaps the icon for a spinner,
        // which no picture can hold still, and the button keeps its size in both.
        item { GetNewEpisodesRow(fetching = false, onGetNewEpisodes = {}) }
        item { DownloadAllRow(offer = downloadAllOffer(EPISODES, EpisodeSort.NEWEST), onDownloadAll = {}) }
        item { DownloadNewEpisodesSwitch(enabled = true, onChange = {}) }
        // Above the episode list, where the screen puts it: it is a fact about the show,
        // and everything below this point is a fact about one episode.
        item {
            PodcastTrimSection(
                trim = PodcastTrim.NONE,
                isOwn = false,
                expanded = false,
                onExpandedChange = {},
                onTrimChange = {},
                onUseDefault = {},
            )
        }
        item {
            Column {
                Text("Episodes", style = MaterialTheme.typography.titleMedium)
                ListControlsBar(
                    query = "",
                    onQueryChange = {},
                    searchPlaceholder = "Search",
                    searchDescription = "Search episodes",
                    sortOptions = EpisodeSort.entries.map { SortOption(it.id, it.label) },
                    selectedSortId = EpisodeSort.NEWEST.id,
                    onSortSelected = {},
                    filters = ListFilter.entries,
                    selectedFilter = ListFilter.ALL,
                    onFilterSelected = {},
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalPadding = 0.dp,
                )
                Text(
                    episodeCountLine(EPISODES.size, PODCAST.numEpisodes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
        items(EPISODES.size) { index -> EpisodeRowPreview(EPISODES[index]) }
    }
}

/**
 * One episode, with the two things the page is for: the notes, and the way in.
 *
 * Photographed because this is the only screen in lugu that renders markup, and the two
 * ways it can go wrong are both silent. A tag printed as text looks like a rendering that
 * merely reads oddly, and a link drawn in the body colour is a link nobody presses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EpisodePagePreview() {
    Scaffold(
        topBar = {
            EpisodeTopBar(
                showTitle = NOTES_STATE.showTitle,
                showItemId = NOTES_EPISODE.libraryItemId,
                onBack = {},
                onOpenShow = {},
            )
        },
    ) { padding ->
        EpisodeDetail(
            state = NOTES_STATE,
            episode = NOTES_EPISODE,
            onPlay = {},
            onDownload = {},
            onRemoveDownload = {},
            onPlayNext = {},
            onAddToQueue = {},
            onSetFinished = {},
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/**
 * The trim controls in the two states the whole section exists to distinguish.
 *
 * Folded away at the top: a show following the default, said in the quiet colour. Open
 * underneath: a show with a trim of its own, said in the accent one. If those two ever
 * start looking alike, "set to nothing" and "never set" become the same row on screen, and
 * the way back to the default disappears with the difference.
 */
@Composable
private fun PodcastTrimPreview() {
    Column(Modifier.padding(16.dp)) {
        PodcastTrimSection(
            trim = PodcastTrim.NONE,
            isOwn = false,
            expanded = false,
            onExpandedChange = {},
            onTrimChange = {},
            onUseDefault = {},
        )
        Spacer(Modifier.height(16.dp))
        PodcastTrimSection(
            trim = PodcastTrim(introSec = 15, outroSec = 30, skipMarkedAdverts = true),
            isOwn = true,
            expanded = true,
            onExpandedChange = {},
            onTrimChange = {},
            onUseDefault = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemPageScaffold(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = {}) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * The screen's own row rather than a copy of it.
 *
 * It used to be a copy, and the copy is what a play button on the right made untenable:
 * the picture would have gone on showing two controls while the app showed three, and the
 * baseline would have proved nothing about the change it exists to catch.
 */
@Composable
private fun EpisodeRowPreview(row: EpisodeRow) {
    EpisodeRowView(
        row = row,
        selectionActive = false,
        isSelected = false,
        onOpen = {},
        onPlay = {},
        onToggle = {},
        onDownload = {},
        onRemoveDownload = {},
        onPlayNext = {},
        onAddToQueue = {},
        onSetFinished = {},
    )
}

/**
 * The one list the listener composes themselves.
 *
 * Photographed because the ordinal, the drag handle and the "suggested" marker are the
 * three things that tell a queued entry apart from one a continuation rule put there, and
 * losing any of them turns the queue back into a list that appears to reorder itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueuePreview() {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Up next") },
                navigationIcon = {
                    IconButton(onClick = {}) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {}) {
                        Icon(Icons.Default.Checklist, contentDescription = "Select entries")
                    }
                    TextButton(onClick = {}) { Text("Clear") }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item { QueueDownloadSwitch(settings = DownloadSettings(autoDownloadQueue = true), onChange = {}) }
            items(QUEUE.size) { index -> QueueRowPreview(QUEUE[index], index + 1) }
        }
    }
}

/** The real row, so the picture follows a change to its controls. */
@Composable
private fun QueueRowPreview(item: QueueItem, position: Int) {
    QueueRowView(
        item = item,
        download = if (item.isDownloaded) {
            DownloadStatus(item.libraryItemId, item.episodeId, "", null, DownloadState.COMPLETED, 1f, 0, 0, null)
        } else {
            null
        },
        position = position,
        onTap = {},
        onPlay = {},
        onDownload = {},
        onRemoveDownload = {},
        onRemove = {},
        onMoveUp = {},
        onMoveDown = {},
    )
}

// ---------------------------------------------------------------------------------------
// The author and series pages: the real content composable under a copy of the top bar.
// ---------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupPageScaffold(title: String, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = {}) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding -> content(Modifier.fillMaxSize().padding(padding)) }
}

private val BREAKWATER = listOf(
    LibraryRow(
        book("bw_1", "Lighthouse Wakes", "James T. R. Corven", series = "The Breakwater #1", hours = 11.5)
            .copy(seriesTitle = "The Breakwater", seriesSequence = 1.0),
        progress(1.0, 11.5 * 3600).copy(isFinished = true),
    ),
    LibraryRow(
        book("bw_2", "Lighthouse Falls", "James T. R. Corven", series = "The Breakwater #2", hours = 12.0)
            .copy(seriesTitle = "The Breakwater", seriesSequence = 2.0),
        progress(0.35, 12.0 * 3600),
    ),
    LibraryRow(
        book("bw_3", "The Breakwater Stories", "James T. R. Corven", series = "The Breakwater", hours = 6.0)
            .copy(seriesTitle = "The Breakwater"),
        null,
    ),
)

private val CORVEN_ROWS = BREAKWATER + LibraryRow(
    book("cv_9", "Winter Berth", "James T. R. Corven", hours = 9.5),
    null,
)

@Composable
private fun AuthorPagePreview() {
    val state = BrowseGroupUiState(
        kind = BrowseKind.AUTHORS,
        name = "James T. R. Corven",
        rows = CORVEN_ROWS,
        total = CORVEN_ROWS.size,
        sort = ItemSort.SERIES,
        loaded = true,
    )
    GroupPageScaffold(state.name) { modifier ->
        BrowseGroupContent(
            state = state,
            queryText = "",
            onQueryChange = {},
            onSortSelected = {},
            onFilterSelected = {},
            coverUrlFor = { null },
            onOpenItem = {},
            modifier = modifier,
        )
    }
}

/** The series with a second, abridged recording of its first book beside the full one. */
private val BREAKWATER_TWICE = listOf(
    BREAKWATER.first().let { it.copy(item = it.item.copy(narratorName = "Jefferson Vale")) },
    LibraryRow(
        book(
            "bw_1b",
            "Lighthouse Wakes",
            "James T. R. Corven",
            series = "The Breakwater #1",
            narrator = "Wren Harbourne",
            hours = 3.0,
        ),
        null,
    ),
) + BREAKWATER.drop(1)

@Composable
private fun SeriesPagePreview() {
    val state = BrowseGroupUiState(
        kind = BrowseKind.SERIES,
        name = "The Breakwater",
        rows = BREAKWATER_TWICE,
        total = BREAKWATER_TWICE.size,
        hints = sameBookHints(BREAKWATER_TWICE, "The Breakwater", abridged = setOf("bw_1b")),
        sort = ItemSort.SERIES,
        loaded = true,
    )
    GroupPageScaffold(state.name) { modifier ->
        BrowseGroupContent(
            state = state,
            queryText = "",
            onQueryChange = {},
            onSortSelected = {},
            onFilterSelected = {},
            coverUrlFor = { null },
            onOpenItem = {},
            modifier = modifier,
        )
    }
}

/**
 * The Downloads screen's two sections, one queue row per state: running, queued with no
 * network, paused and failed, then one downloaded row under them.
 */
@Composable
private fun DownloadsQueuePreview() {
    fun status(itemId: String, title: String, state: String, percent: Float, total: Long, manifest: Boolean = true, error: String? = null) =
        DownloadStatus(
            libraryItemId = itemId,
            episodeId = null,
            title = title,
            author = "James T. R. Corven",
            state = state,
            percent = percent,
            bytesDownloaded = (total * percent).toLong(),
            bytesTotal = total,
            error = error,
            hasManifest = manifest,
            durationSec = 41_400.0,
        )
    val mb = 1024L * 1024
    val handle: @Composable () -> Unit = {
        Icon(
            Icons.Default.DragHandle,
            contentDescription = null,
            modifier = Modifier.size(40.dp).padding(8.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column {
        SectionHeader("Queue", 4, detail = "about 1.1 GB left")
        QueueRulesRow(
            rules = QueueRules("Waiting for Wi-Fi. You are on mobile data.", QueueRules.Action.DOWNLOAD_NOW),
            size = QueueSize(1_100 * mb, isEstimate = true),
            settings = DownloadSettings(),
            onDownloadNow = {},
            onUndo = {},
        )
        DownloadQueueRowView(
            status("li_1", "Lighthouse Wakes", DownloadState.DOWNLOADING, 0.42f, 612 * mb),
            onOpen = {}, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
        )
        DownloadQueueRowView(
            status("li_2", "Lighthouse Falls", DownloadState.WAITING, 0f, 0, manifest = false),
            onOpen = {}, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
            handle = handle,
        )
        DownloadQueueRowView(
            status("li_3", "Riverton Dawn", DownloadState.PAUSED, 0.2f, 380 * mb),
            onOpen = {}, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
            handle = handle,
        )
        DownloadQueueRowView(
            status(
                "li_4",
                "Riverton Dusk",
                DownloadState.FAILED,
                0f,
                410 * mb,
                error = "Needs 410 MB, and 7.8 GB of the 8.0 GB cap is already used. Raise the cap in Settings.",
            ),
            onOpen = {}, onPause = {}, onResume = {}, onRetry = {}, onCancel = {}, onExplain = {},
            handle = handle,
        )
        SectionHeader("Downloaded", 1)
        DownloadRowView(
            download = status("li_5", "The Tidelands", DownloadState.COMPLETED, 1f, 254 * mb),
            selectionActive = false,
            isSelected = false,
            onOpen = {},
            onToggle = {},
            onRemove = {},
            onRetry = {},
            onExplain = {},
        )
    }
}
