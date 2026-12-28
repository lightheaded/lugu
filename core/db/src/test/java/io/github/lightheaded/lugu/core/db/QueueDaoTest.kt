package io.github.lightheaded.lugu.core.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The queue, exercised against real SQLite.
 *
 * Ordering is the whole contract here and none of it is checked by the compiler: a queue
 * that quietly reorders itself, duplicates an entry, or leaves a hole where a removed
 * row was is a queue nobody can trust to play the right thing next in a car.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueDaoTest {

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

    private fun dao() = db.queueDao()

    private fun entry(itemId: String, episodeId: String? = null, source: String = QueueSource.USER) = QueueEntity(
        serverId = serverId,
        userId = userId,
        libraryItemId = itemId,
        episodeKey = episodeKeyOf(episodeId),
        position = 0,
        addedAtMs = 0,
        source = source,
    )

    private suspend fun ids(): List<String> =
        dao().all(serverId, userId).map { it.libraryItemId }

    @Test
    fun `appending keeps the order things were added in`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("b"))
        dao().addLast(entry("c"))

        assertThat(ids()).containsExactly("a", "b", "c").inOrder()
        assertThat(dao().all(serverId, userId).map { it.position }).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun `play next jumps the queue`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("b"))
        dao().addFirst(entry("c"))

        assertThat(ids()).containsExactly("c", "a", "b").inOrder()
    }

    /** Queuing something twice means moving it, not playing it twice. */
    @Test
    fun `re-queuing moves rather than duplicates`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("b"))
        dao().addLast(entry("a"))

        assertThat(ids()).containsExactly("b", "a").inOrder()
    }

    @Test
    fun `one podcast's episodes are separate entries`() = runTest {
        dao().addLast(entry("pod", episodeId = "ep1"))
        dao().addLast(entry("pod", episodeId = "ep2"))

        assertThat(dao().all(serverId, userId).map { it.episodeKey }).containsExactly("ep1", "ep2").inOrder()
    }

    @Test
    fun `removing closes the gap it leaves`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("b"))
        dao().addLast(entry("c"))

        dao().removeAndRenumber(serverId, userId, "b", "")

        assertThat(ids()).containsExactly("a", "c").inOrder()
        assertThat(dao().all(serverId, userId).map { it.position }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `moving a row lands it where it was dropped`() = runTest {
        listOf("a", "b", "c", "d").forEach { dao().addLast(entry(it)) }

        dao().place(serverId, userId, "a#", listOf("b#", "c#", "a#", "d#"))

        assertThat(ids()).containsExactly("b", "c", "a", "d").inOrder()
        assertThat(dao().all(serverId, userId).map { it.position }).containsExactly(0, 1, 2, 3).inOrder()
    }

    @Test
    fun `a row can be dropped at each end`() = runTest {
        listOf("a", "b", "c").forEach { dao().addLast(entry(it)) }

        dao().place(serverId, userId, "c#", listOf("c#", "a#", "b#"))
        assertThat(ids()).containsExactly("c", "a", "b").inOrder()

        dao().place(serverId, userId, "c#", listOf("a#", "b#", "c#"))
        assertThat(ids()).containsExactly("a", "b", "c").inOrder()
    }

    /** The head plays, or an entry arrives, between the drop and the write. */
    @Test
    fun `a move lands beside its neighbours when the queue changed meanwhile`() = runTest {
        listOf("b", "c", "d", "new").forEach { dao().addLast(entry(it)) }

        dao().place(serverId, userId, "d#", listOf("a#", "b#", "d#", "c#"))
        assertThat(ids()).containsExactly("b", "d", "c", "new").inOrder()

        // Every row in front has gone, so the row goes before the one behind it.
        dao().place(serverId, userId, "c#", listOf("a#", "c#", "b#", "d#"))
        assertThat(ids()).containsExactly("c", "b", "d", "new").inOrder()
    }

    @Test
    fun `moving to nowhere changes nothing`() = runTest {
        listOf("a", "b").forEach { dao().addLast(entry(it)) }

        // Not in the queue any more, not in the order, no neighbour left, and no move at all.
        dao().place(serverId, userId, "gone#", listOf("gone#", "a#", "b#"))
        dao().place(serverId, userId, "b#", listOf("a#"))
        dao().place(serverId, userId, "b#", listOf("x#", "b#", "y#"))
        dao().place(serverId, userId, "b#", listOf("a#", "b#"))

        assertThat(ids()).containsExactly("a", "b").inOrder()
    }

    /** End-of-book continuation pops the head, and must consume it exactly once. */
    @Test
    fun `taking the head consumes it`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("b"))

        assertThat(dao().takeHead(serverId, userId)?.libraryItemId).isEqualTo("a")
        assertThat(ids()).containsExactly("b")
        assertThat(dao().takeHead(serverId, userId)?.libraryItemId).isEqualTo("b")
        assertThat(dao().takeHead(serverId, userId)).isNull()
    }

    @Test
    fun `another account's queue is not this one`() = runTest {
        dao().addLast(entry("a"))
        dao().addLast(entry("mine").copy(userId = "other"))

        assertThat(ids()).containsExactly("a")
    }

    /**
     * The display join. An entry whose item has fallen out of the mirror still shows up —
     * a queue that silently drops what the listener put in it is worse than one with a
     * row that reads thinly.
     */
    @Test
    fun `rows carry titles from the mirror and survive its absence`() = runTest {
        db.libraryItemDao().upsertAll(
            listOf(
                LibraryItemEntity(
                    serverId = serverId,
                    userId = userId,
                    id = "a",
                    libraryId = "lib1",
                    mediaType = "book",
                    title = "The Dark Forest",
                    subtitle = null,
                    authorName = "Cixin Liu",
                    narratorName = null,
                    seriesName = null,
                    seriesTitle = null,
                    seriesSequence = null,
                    description = null,
                    durationSec = 1000.0,
                    sizeBytes = 0,
                    numEpisodes = 0,
                    addedAtMs = 0,
                    updatedAtMs = 0,
                    coverPath = null,
                    rawJson = null,
                    syncedAtMs = 0,
                ),
            ),
        )
        dao().addLast(entry("a"))
        dao().addLast(entry("gone"))

        val rows = dao().observeRows(serverId, userId).first()

        assertThat(rows.map { it.title }).containsExactly("The Dark Forest", "").inOrder()
        assertThat(rows.first().author).isEqualTo("Cixin Liu")
        assertThat(rows.first().isDownloaded).isFalse()
    }

    @Test
    fun `an undo puts a removed entry back in its old place and keeps what was added since`() = runTest {
        listOf("a", "b", "c").forEach { dao().addLast(entry(it)) }
        val before = dao().takeOut(serverId, userId, setOf("b#"))
        assertThat(ids()).containsExactly("a", "c").inOrder()
        dao().addLast(entry("new"))

        dao().putBack(serverId, userId, before, setOf("b#"))

        assertThat(ids()).containsExactly("a", "b", "c", "new").inOrder()
        assertThat(dao().all(serverId, userId).map { it.position }).containsExactly(0, 1, 2, 3).inOrder()
    }

    @Test
    fun `an undo does not bring back an entry that played since`() = runTest {
        listOf("a", "b", "c").forEach { dao().addLast(entry(it)) }
        val before = dao().takeOut(serverId, userId, setOf("b#"))
        dao().takeHead(serverId, userId)

        dao().putBack(serverId, userId, before, setOf("b#"))

        assertThat(ids()).containsExactly("b", "c").inOrder()
    }

    @Test
    fun `an undo of a clear puts everything back in front of what was added since`() {
        val before = listOf(entry("a"), entry("pod", "one"), entry("pod", "two"))

        val merged = withPutBack(listOf(entry("new")), before, before.map { it.key }.toSet())

        assertThat(merged.map { it.key }).containsExactly("a#", "pod#one", "pod#two", "new#").inOrder()
    }

    @Test
    fun `an undo leaves an entry that is queued again where it is now`() {
        val before = listOf(entry("a"), entry("b"))

        val merged = withPutBack(listOf(entry("b"), entry("a")), before, setOf("a#"))

        assertThat(merged.map { it.key }).containsExactly("b#", "a#").inOrder()
    }
}
