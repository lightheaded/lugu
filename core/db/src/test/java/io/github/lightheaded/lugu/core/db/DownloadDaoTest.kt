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
 * The pending-delete state, exercised against real SQLite.
 *
 * A download marked pending-delete has to disappear from every screen that reads
 * [DownloadDao.observeAll] or [DownloadDao.observeForItem], and it has to disappear from
 * [DownloadDao.unfinished] too, or the engine's own reconciler folds its still-complete
 * files straight back to `completed` and silently undoes the delete. [DownloadDao.get]
 * has to keep seeing it regardless, because that is how a delete is undone or finalised.
 * None of that is visible to the Kotlin compiler — it lives in the `WHERE` clauses — so
 * it is asserted here rather than only read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadDaoTest {

    private lateinit var db: LuguDatabase
    private lateinit var dao: DownloadDao
    private val serverId = "s"
    private val userId = "u"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LuguDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = db.downloadDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `a pending-delete row is left out of observeAll`() = runTest {
        dao.upsert(download("a", DownloadState.COMPLETED))
        dao.upsert(download("b", DownloadState.PENDING_DELETE))

        assertThat(dao.observeAll(serverId, userId).first().map { it.libraryItemId }).containsExactly("a")
    }

    @Test
    fun `a pending-delete row is left out of observeForItem`() = runTest {
        dao.upsert(download("pod", DownloadState.COMPLETED, episodeKey = "ep1"))
        dao.upsert(download("pod", DownloadState.PENDING_DELETE, episodeKey = "ep2"))

        assertThat(dao.observeForItem(serverId, userId, "pod").first().map { it.episodeKey })
            .containsExactly("ep1")
    }

    @Test
    fun `the narrators cover the downloaded books that have one, and no podcast`() = runTest {
        db.libraryItemDao().upsertAll(
            listOf(
                mirrored("read", narrator = "Jefferson Vale"),
                mirrored("blank", narrator = " "),
                mirrored("elsewhere", narrator = "Wren Harbourne"),
                mirrored("pod", narrator = "Ada Merriweather", mediaType = "PODCAST"),
            ),
        )
        dao.upsert(download("read", DownloadState.WAITING))
        dao.upsert(download("blank", DownloadState.COMPLETED))
        dao.upsert(download("pod", DownloadState.COMPLETED, episodeKey = "ep1"))

        assertThat(dao.observeNarrators(serverId, userId).first())
            .containsExactly(DownloadNarrator("read", "Jefferson Vale"))
    }

    private fun mirrored(id: String, narrator: String?, mediaType: String = "BOOK") = LibraryItemEntity(
        serverId = serverId,
        userId = userId,
        id = id,
        libraryId = "lib",
        mediaType = mediaType,
        title = "Title $id",
        subtitle = null,
        authorName = null,
        narratorName = narrator,
        seriesName = null,
        seriesTitle = null,
        seriesSequence = null,
        description = null,
        durationSec = 0.0,
        sizeBytes = 0,
        numEpisodes = 0,
        addedAtMs = 0,
        updatedAtMs = 0,
        coverPath = null,
        rawJson = null,
        syncedAtMs = 0,
    )

    /**
     * The one query that must not see a pending-delete row at all: the engine reconciles
     * every row this returns against Media3's index, and every file behind a
     * pending-delete row is still complete there, so a row that leaked through here would
     * be folded straight back to `completed` on the next tick.
     */
    @Test
    fun `unfinished excludes pending-delete alongside completed`() = runTest {
        dao.upsert(download("a", DownloadState.QUEUED))
        dao.upsert(download("b", DownloadState.DOWNLOADING))
        dao.upsert(download("c", DownloadState.FAILED))
        dao.upsert(download("d", DownloadState.COMPLETED))
        dao.upsert(download("e", DownloadState.PENDING_DELETE))

        assertThat(dao.unfinished().map { it.libraryItemId }).containsExactly("a", "b", "c")
    }

    @Test
    fun `get still finds a pending-delete row`() = runTest {
        dao.upsert(download("a", DownloadState.PENDING_DELETE))

        assertThat(dao.get(serverId, userId, "a", "")?.state).isEqualTo(DownloadState.PENDING_DELETE)
    }

    @Test
    fun `pendingDeleteBytes sums only pending-delete rows`() = runTest {
        dao.upsert(download("a", DownloadState.PENDING_DELETE, bytesDownloaded = 1_000L))
        dao.upsert(download("b", DownloadState.PENDING_DELETE, bytesDownloaded = 2_000L))
        dao.upsert(download("c", DownloadState.COMPLETED, bytesDownloaded = 5_000L))

        assertThat(dao.pendingDeleteBytes()).isEqualTo(3_000L)
    }

    @Test
    fun `pendingDeleteBytes is nought with nothing pending`() = runTest {
        dao.upsert(download("a", DownloadState.COMPLETED, bytesDownloaded = 5_000L))

        assertThat(dao.pendingDeleteBytes()).isEqualTo(0L)
    }

    /**
     * The query the startup sweep reads: every pending-delete row, across every account,
     * so a row stranded by a killed process or a cleared view model is still found.
     */
    @Test
    fun `pendingDelete returns only pending-delete rows, across every account`() = runTest {
        dao.upsert(download("a", DownloadState.PENDING_DELETE))
        dao.upsert(download("b", DownloadState.COMPLETED))
        dao.upsert(
            DownloadEntity(
                serverId = "other-server",
                userId = "other-user",
                libraryItemId = "c",
                episodeKey = "",
                title = "Title c",
                author = null,
                mediaType = "BOOK",
                state = DownloadState.PENDING_DELETE,
                tracksJson = """{"tracks":[]}""",
                durationSec = 0.0,
                bytesTotal = 0,
                bytesDownloaded = 0,
                percent = 1f,
                requestedAtMs = 0,
                completedAtMs = 0,
                error = null,
            ),
        )

        assertThat(dao.pendingDelete().map { it.libraryItemId }).containsExactly("a", "c")
    }

    @Test
    fun `pendingDelete is empty with nothing pending`() = runTest {
        dao.upsert(download("a", DownloadState.COMPLETED))

        assertThat(dao.pendingDelete()).isEmpty()
    }

    /** A waiting row has no file in Media3, and a paused one reads as stopped: the fold must see neither. */
    @Test
    fun `unfinished leaves out the rows that only the queue owns`() = runTest {
        dao.upsert(download("a", DownloadState.QUEUED))
        dao.upsert(download("b", DownloadState.WAITING))
        dao.upsert(download("c", DownloadState.PAUSED))

        assertThat(dao.unfinished().map { it.libraryItemId }).containsExactly("a")
    }

    @Test
    fun `the queue runs the rows Media3 holds first, then the rest in their order`() = runTest {
        dao.upsert(download("late", DownloadState.WAITING, position = 3))
        dao.upsert(download("early", DownloadState.WAITING, position = 1))
        dao.upsert(download("running", DownloadState.DOWNLOADING, position = 2))
        dao.upsert(download("paused", DownloadState.PAUSED, position = 0))
        dao.upsert(download("done", DownloadState.COMPLETED, position = 0))
        dao.upsert(download("gone", DownloadState.PENDING_DELETE, position = 0))

        assertThat(dao.observeQueue(serverId, userId).first().map { it.libraryItemId })
            .containsExactly("running", "paused", "early", "late").inOrder()
        assertThat(dao.queue().map { it.libraryItemId })
            .containsExactly("paused", "early", "running", "late").inOrder()
    }

    @Test
    fun `a new row goes after every position on the device`() = runTest {
        assertThat(dao.nextQueuePosition()).isEqualTo(0)
        dao.upsert(download("a", DownloadState.COMPLETED, position = 7))
        dao.upsert(download("b", DownloadState.WAITING, position = 4))

        assertThat(dao.nextQueuePosition()).isEqualTo(8)
    }

    @Test
    fun `a manifest that arrives later keeps the row in its place`() = runTest {
        dao.upsert(download("a", DownloadState.WAITING, position = 5).copy(tracksJson = ""))
        assertThat(dao.get(serverId, userId, "a", "")!!.hasManifest).isFalse()

        dao.attachManifest(serverId, userId, "a", "", """{"tracks":[]}""", "Lighthouse Wakes", "James T. R. Corven", "BOOK", 60.0, 1_000)

        val row = dao.get(serverId, userId, "a", "")!!
        assertThat(row.hasManifest).isTrue()
        assertThat(row.title).isEqualTo("Lighthouse Wakes")
        assertThat(row.queuePosition).isEqualTo(5)
        assertThat(row.state).isEqualTo(DownloadState.WAITING)
    }

    @Test
    fun `new positions land together`() = runTest {
        dao.upsert(download("a", DownloadState.WAITING, position = 1))
        dao.upsert(download("b", DownloadState.WAITING, position = 2))

        dao.setQueuePositions(
            listOf(
                dao.get(serverId, userId, "a", "")!!.copy(queuePosition = 2),
                dao.get(serverId, userId, "b", "")!!.copy(queuePosition = 1),
            ),
        )

        assertThat(dao.queue().map { it.libraryItemId }).containsExactly("b", "a").inOrder()
    }

    private fun download(
        itemId: String,
        state: String,
        episodeKey: String = "",
        bytesDownloaded: Long = 0,
        position: Long = 0,
    ) = DownloadEntity(
        serverId = serverId,
        userId = userId,
        libraryItemId = itemId,
        episodeKey = episodeKey,
        title = "Title $itemId",
        author = null,
        mediaType = "BOOK",
        state = state,
        tracksJson = """{"tracks":[]}""",
        durationSec = 0.0,
        bytesTotal = bytesDownloaded,
        bytesDownloaded = bytesDownloaded,
        percent = if (state == DownloadState.COMPLETED || state == DownloadState.PENDING_DELETE) 1f else 0.5f,
        requestedAtMs = 0,
        completedAtMs = 0,
        error = null,
        queuePosition = position,
    )
}
