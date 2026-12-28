package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.Library
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.model.PodcastEpisode
import io.github.lightheaded.lugu.core.ui.Status
import org.junit.Test

/** The decisions behind the episode list in the Library tab of a podcast library. */
class LibraryEpisodesTest {

    private val books = Library("lib_books", "Books", MediaType.BOOK, 0)
    private val pods = Library("lib_pods", "Podcasts", MediaType.PODCAST, 1)

    private fun picked(library: Library?) = LibraryUiState(
        libraries = listOf(books, pods),
        selectedLibraryId = library?.id,
        isPodcastLibrary = library?.mediaType == MediaType.PODCAST,
        loaded = library != null,
    )

    // -- What the tab shows --------------------------------------------------------------

    @Test
    fun `a podcast library opens on its episodes`() {
        assertThat(libraryTabView(picked(pods), showsPodcastGrid = false)).isEqualTo(LibraryTabView.EPISODES)
    }

    @Test
    fun `a podcast library shows its grid on request`() {
        assertThat(libraryTabView(picked(pods), showsPodcastGrid = true)).isEqualTo(LibraryTabView.GRID)
    }

    @Test
    fun `a book library is a grid either way`() {
        assertThat(libraryTabView(picked(books), showsPodcastGrid = false)).isEqualTo(LibraryTabView.GRID)
        assertThat(libraryTabView(picked(books), showsPodcastGrid = true)).isEqualTo(LibraryTabView.GRID)
    }

    @Test
    fun `nothing is decided before the libraries are read or one is picked`() {
        assertThat(libraryTabView(LibraryUiState(), showsPodcastGrid = false)).isEqualTo(LibraryTabView.UNDECIDED)
        assertThat(libraryTabView(picked(null), showsPodcastGrid = false)).isEqualTo(LibraryTabView.UNDECIDED)
    }

    @Test
    fun `an account with no library gets the grid, which says it is empty`() {
        assertThat(libraryTabView(LibraryUiState(loaded = true), showsPodcastGrid = false))
            .isEqualTo(LibraryTabView.GRID)
    }

    @Test
    fun `the episode list never falls back to a library that is not picked`() {
        assertThat(podcastLibraryOf(listOf(books, pods), pods.id)).isEqualTo(pods)
        assertThat(podcastLibraryOf(listOf(books, pods), books.id)).isNull()
        assertThat(podcastLibraryOf(listOf(books, pods), null)).isNull()
    }

    @Test
    fun `the episodes of the library before do not show under the new chip`() {
        val old = AllEpisodesUiState(
            libraryId = "before",
            episodes = listOf(row("ep_1")),
            episodeCount = 1,
            sort = EpisodeSort.OLDEST,
            filter = ListFilter.UNPLAYED,
            selectionActive = true,
            loaded = true,
        )
        val shown = old.forLibrary(pods.id)
        assertThat(shown.episodes).isEmpty()
        assertThat(shown.loaded).isFalse()
        assertThat(shown.selectionActive).isFalse()
        assertThat(shown.sort).isEqualTo(EpisodeSort.OLDEST)
        assertThat(shown.filter).isEqualTo(ListFilter.UNPLAYED)
        assertThat(old.forLibrary("before")).isSameInstanceAs(old)
    }

    // -- Selection -----------------------------------------------------------------------

    @Test
    fun `a selection does not survive a library change, and does not come back`() {
        val made = EpisodeSelection().toggle("a", "ep_1")
        assertThat(made.inLibrary("a").ids).containsExactly("ep_1")
        assertThat(made.inLibrary("b").active).isFalse()
        assertThat(made.movedTo("b").movedTo("a").inLibrary("a").active).isFalse()
    }

    @Test
    fun `a selection stays while the library stays`() {
        val made = EpisodeSelection().toggle("a", "ep_1").movedTo("a").toggle("a", "ep_2")
        assertThat(made.inLibrary("a").ids).containsExactly("ep_1", "ep_2")
    }

    // -- Scroll --------------------------------------------------------------------------

    @Test
    fun `another sort or library goes to the top from anywhere`() {
        val before = EpisodeListHead("a", EpisodeSort.NEWEST, "ep_1")
        assertThat(goesToTop(before, before.copy(sort = EpisodeSort.TITLE), atTop = false)).isTrue()
        assertThat(goesToTop(before, before.copy(libraryId = "b"), atTop = false)).isTrue()
    }

    @Test
    fun `a new episode shows to somebody at the top and moves nobody else`() {
        val before = EpisodeListHead("a", EpisodeSort.NEWEST, "ep_1")
        assertThat(goesToTop(before, before.copy(firstKey = "ep_2"), atTop = true)).isTrue()
        assertThat(goesToTop(before, before.copy(firstKey = "ep_2"), atTop = false)).isFalse()
    }

    @Test
    fun `coming back to the same list keeps the place`() {
        val head = EpisodeListHead("a", EpisodeSort.NEWEST, "ep_1")
        assertThat(goesToTop(head, head, atTop = false)).isFalse()
        assertThat(goesToTop(null, head, atTop = false)).isFalse()
    }

    // -- Status --------------------------------------------------------------------------

    @Test
    fun `a sync failure is not hidden by the episode fetch`() {
        val failed = Status.Problem("Could not reach the server")
        assertThat(episodesStatusLine(failed, Status.Working("Fetching episodes")))
            .isEqualTo(EpisodesStatusLine(failed, isLibrarys = true))
        assertThat(episodesStatusLine(failed, Status.Problem("Could not fetch all the episodes")))
            .isEqualTo(EpisodesStatusLine(failed, isLibrarys = true))
    }

    @Test
    fun `a fetch failure goes before a sync that still runs`() {
        val failed = Status.Problem("Could not fetch all the episodes")
        assertThat(episodesStatusLine(Status.Working("Syncing"), failed))
            .isEqualTo(EpisodesStatusLine(failed, isLibrarys = false))
    }

    @Test
    fun `work is said for whichever runs, the sync first`() {
        val sync = Status.Working("Syncing")
        val fetch = Status.Working("Fetching episodes")
        assertThat(episodesStatusLine(sync, fetch)?.status).isEqualTo(sync)
        assertThat(episodesStatusLine(null, fetch)?.status).isEqualTo(fetch)
        assertThat(episodesStatusLine(null, null)).isNull()
    }

    // -- Empty ---------------------------------------------------------------------------

    @Test
    fun `an empty list says it is fetching until a fetch has ended`() {
        val state = AllEpisodesUiState(loaded = true, isFetching = true)
        assertThat(episodesEmptyContent(state, isLibrarySyncing = false).line).isEqualTo("Fetching episodes…")
        assertThat(episodesEmptyContent(state.copy(isFetching = false), isLibrarySyncing = true).line)
            .isEqualTo("Fetching episodes…")
        assertThat(episodesEmptyContent(state.copy(isFetching = false), isLibrarySyncing = false).line)
            .isEqualTo("No episodes in this library yet.")
    }

    @Test
    fun `an empty list after a failed fetch does not claim that there are no episodes`() {
        val state = AllEpisodesUiState(loaded = true, fetchFailed = true)
        assertThat(episodesEmptyContent(state, isLibrarySyncing = false).line)
            .isEqualTo("The episodes could not be fetched. Pull down to try again.")
    }

    @Test
    fun `a search and a filter each offer their own way back`() {
        val filtered = AllEpisodesUiState(loaded = true, episodeCount = 3, filter = ListFilter.DOWNLOADED)
        assertThat(episodesEmptyContent(filtered, isLibrarySyncing = false).actionLabel).isEqualTo("Clear filter")
        assertThat(episodesEmptyContent(filtered.copy(query = "falls"), isLibrarySyncing = false).actionLabel)
            .isEqualTo("Clear search")
    }

    private fun row(id: String) = AllEpisodesRow(
        row = EpisodeRow(PodcastEpisode(id = id, libraryItemId = "li_pod", title = id), progress = null),
        podcastTitle = "Riverton",
    )
}
