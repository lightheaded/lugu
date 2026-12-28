package io.github.lightheaded.lugu.core.sync

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.EpisodeSort
import io.github.lightheaded.lugu.core.model.ListFilter
import org.junit.Test

/** Each podcast keeps its own episode sort and filter, and one show never changes the next. */
class EpisodeListPrefsTest {

    @Test
    fun `a show with no choice starts from the old shared sort and not from the old filter`() {
        val old = preferencesOf(
            EpisodeListKeys.SHARED_SORT to EpisodeSort.OLDEST.id,
            EpisodeListKeys.OLD_SHARED_FILTER to ListFilter.DOWNLOADED.id,
        )
        assertThat(old.episodeListOf("pod_1")).isEqualTo(EpisodeListChoice(EpisodeSort.OLDEST, ListFilter.ALL))
        assertThat(preferencesOf().episodeListOf("pod_1")).isEqualTo(EpisodeListChoice())
    }

    @Test
    fun `a choice on one show leaves the next one alone`() {
        val prefs = mutablePreferencesOf()
        prefs.putEpisodeSort("pod_1", EpisodeSort.OLDEST)
        prefs.putEpisodeFilter("pod_1", ListFilter.DOWNLOADED)
        assertThat(prefs.episodeListOf("pod_1"))
            .isEqualTo(EpisodeListChoice(EpisodeSort.OLDEST, ListFilter.DOWNLOADED))
        assertThat(prefs.episodeListOf("pod_2")).isEqualTo(EpisodeListChoice())
    }

    @Test
    fun `the newest sort can be chosen over an old shared one`() {
        val prefs = mutablePreferencesOf(EpisodeListKeys.SHARED_SORT to EpisodeSort.OLDEST.id)
        prefs.putEpisodeSort("pod_1", EpisodeSort.NEWEST)
        assertThat(prefs.episodeListOf("pod_1").sort).isEqualTo(EpisodeSort.NEWEST)
    }

    @Test
    fun `a show set back to the start values keeps no key`() {
        val prefs = mutablePreferencesOf(EpisodeListKeys.OLD_SHARED_FILTER to ListFilter.DOWNLOADED.id)
        prefs.putEpisodeSort("pod_1", EpisodeSort.OLDEST)
        prefs.putEpisodeFilter("pod_1", ListFilter.UNPLAYED)
        prefs.putEpisodeSort("pod_1", EpisodeSort.NEWEST)
        prefs.putEpisodeFilter("pod_1", ListFilter.ALL)
        assertThat(prefs.asMap()).isEmpty()
    }
}
