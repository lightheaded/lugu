package io.github.lightheaded.lugu.core.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A podcast's episode list follows the server, removals included.
 *
 * On 15 December 2026 the Tenerife episodes still showed under the Mexico podcast after
 * they were moved to a podcast of their own: the sync only ever upserted, so an episode
 * the server stopped listing stayed on the old page for good.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpisodeDaoReplaceTest {

    private lateinit var db: LuguDatabase
    private val serverId = "s"
    private val userId = "u"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LuguDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun episode(id: String, itemId: String, title: String = id) = EpisodeEntity(
        serverId = serverId,
        userId = userId,
        id = id,
        libraryItemId = itemId,
        title = title,
        subtitle = null,
        description = null,
        episodeNumber = null,
        season = null,
        publishedAtMs = 0,
        durationSec = 60.0,
        position = 0,
    )

    @Test
    fun anEpisodeTheServerNoLongerListsLeavesThePodcast() = runTest {
        val dao = db.episodeDao()
        dao.upsertAll(listOf(episode("mx1", "mexico"), episode("tf1", "mexico"), episode("tf2", "mexico")))

        dao.replaceForItem(serverId, userId, "mexico", listOf(episode("mx1", "mexico", title = "renamed")))

        val left = dao.forItem(serverId, userId, "mexico")
        assertThat(left.map { it.id }).containsExactly("mx1")
        assertThat(left.single().title).isEqualTo("renamed")
    }

    @Test
    fun anEmptyListClearsThePodcastAndLeavesOtherPodcastsAlone() = runTest {
        val dao = db.episodeDao()
        dao.upsertAll(listOf(episode("tf1", "mexico"), episode("other1", "other")))

        dao.replaceForItem(serverId, userId, "mexico", emptyList())

        assertThat(dao.forItem(serverId, userId, "mexico")).isEmpty()
        assertThat(dao.forItem(serverId, userId, "other").map { it.id }).containsExactly("other1")
    }
}
