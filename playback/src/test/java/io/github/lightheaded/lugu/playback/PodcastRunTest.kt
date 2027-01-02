package io.github.lightheaded.lugu.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsClient
import io.github.lightheaded.lugu.core.api.ConnectionRace
import io.github.lightheaded.lugu.core.api.DeviceInfoDto
import io.github.lightheaded.lugu.core.api.InMemoryTokenStore
import io.github.lightheaded.lugu.core.api.StaticServerUrlProvider
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.db.EpisodeEntity
import io.github.lightheaded.lugu.core.db.LibraryItemEntity
import io.github.lightheaded.lugu.core.db.LuguDatabase
import io.github.lightheaded.lugu.core.db.ProgressEntity
import io.github.lightheaded.lugu.core.db.ServerEntity
import io.github.lightheaded.lugu.core.download.CoverStore
import io.github.lightheaded.lugu.core.download.DownloadCache
import io.github.lightheaded.lugu.core.download.DownloadEngine
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.ActiveServerUrlProvider
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.Clock
import io.github.lightheaded.lugu.core.sync.ConnectionPrefs
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.InMemoryAccountTokens
import io.github.lightheaded.lugu.core.sync.LibraryPrefs
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.QueuePrefs
import io.github.lightheaded.lugu.core.sync.QueueRepository
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A podcast played through in the car, while the phone's queue holds somebody's own list.
 *
 * Real Room, real queue and real browse tree. Only the step that needs a server is a stand-in:
 * [reachable] says which episodes resolve, which is how a road with no signal is made.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PodcastRunTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = object : Clock {
        override fun nowMs(): Long = 1_700_000_000_000
    }

    private lateinit var db: LuguDatabase
    private lateinit var account: ActiveAccount
    private lateinit var queue: QueueRepository
    private lateinit var tree: BrowseTree
    private lateinit var continuation: DefaultContinuationResolver
    private val queuePrefs = QueuePrefs(context)
    private val reachable = mutableSetOf<String?>(null, "e1", "e2", "e3", "e4")

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java).allowMainThreadQueries().build()
        db.serverDao().setActive(SERVER)
        queuePrefs.setPodcastRun(null)

        val client = AbsClient(
            serverUrlProvider = StaticServerUrlProvider(null),
            tokenStore = InMemoryTokenStore(),
            deviceInfo = DeviceInfoDto(deviceId = "device-1"),
        )
        val okHttp = OkHttpClient()
        val downloadCache = DownloadCache(context = context, okHttpClient = okHttp)
        val downloadPrefs = DownloadPrefs(context = context)
        val progressRepository = ProgressRepository(
            client = client,
            progressDao = db.progressDao(),
            outboxDao = db.outboxDao(),
            positionHistoryDao = db.positionHistoryDao(),
            clock = clock,
        )
        val authRepository = AuthRepository(
            client = client,
            serverDao = db.serverDao(),
            accountDataDao = db.accountDataDao(),
            tokenStore = InMemoryAccountTokens(),
            progressRepository = progressRepository,
            serverUrlProvider = ActiveServerUrlProvider(
                serverDao = db.serverDao(),
                connectionPrefs = ConnectionPrefs(context),
                race = ConnectionRace(probe = { _, _ -> false }),
            ),
        )
        account = authRepository.account()!!
        val downloads = DownloadRepository(
            context = context,
            client = client,
            downloadDao = db.downloadDao(),
            progressDao = db.progressDao(),
            downloadCache = downloadCache,
            downloadPrefs = downloadPrefs,
            engine = DownloadEngine(
                context = context,
                downloadCache = downloadCache,
                downloadDao = db.downloadDao(),
                downloadPrefs = downloadPrefs,
                clock = clock,
            ),
            coverStore = CoverStore(context = context, client = client, okHttpClient = okHttp),
            clock = clock,
            authRepository = authRepository,
            itemDao = db.libraryItemDao(),
            episodeDao = db.episodeDao(),
            queueDao = db.queueDao(),
        )
        queue = QueueRepository(
            queueDao = db.queueDao(),
            itemDao = db.libraryItemDao(),
            seriesDao = db.itemSeriesDao(),
            episodeDao = db.episodeDao(),
            queuePrefs = queuePrefs,
            downloadPrefs = downloadPrefs,
            clock = clock,
        )
        tree = BrowseTree(
            context = context,
            authRepository = authRepository,
            itemDao = db.libraryItemDao(),
            episodeDao = db.episodeDao(),
            libraryDao = db.libraryDao(),
            queueDao = db.queueDao(),
            downloadDao = db.downloadDao(),
            libraryPrefs = LibraryPrefs(context = context),
            queuePrefs = queuePrefs,
        )
        continuation = DefaultContinuationResolver(
            authRepository = authRepository,
            queueRepository = queue,
            queuePrefs = queuePrefs,
            resumptionResolver = object : ResumptionResolver {
                override suspend fun resolveLastPlayed(): Resumption? = null
                override suspend fun resolve(itemId: String, episodeId: String?): Resumption? =
                    if (episodeId in reachable) resumption(itemId, episodeId) else null
            },
            downloadRepository = downloads,
            stateHolder = PlaybackStateHolder(),
        )

        db.libraryItemDao().upsertAll(listOf(item(PODCAST, "PODCAST"), item(BOOK, "BOOK")))
        db.episodeDao().replaceForItem(
            account.serverId,
            account.userId,
            PODCAST,
            (1..4).map { episode("e$it", publishedAtMs = it * 1_000L) },
        )
        queue.addLast(account, BOOK, null)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `an episode picked from its podcast is followed by that podcast and the queue waits`() = runTest {
        queuePrefs.setPodcastRun(PODCAST)

        assertThat(next("e1")).isEqualTo(PODCAST to "e2")
        assertThat(next("e2")).isEqualTo(PODCAST to "e3")
        assertThat(queue.contains(account, BOOK, null)).isTrue()
    }

    @Test
    fun `the queue goes on when the podcast has nothing left`() = runTest {
        queuePrefs.setPodcastRun(PODCAST)

        assertThat(next("e4")).isEqualTo(BOOK to null)
    }

    @Test
    fun `without a run the queue comes first`() = runTest {
        assertThat(next("e4")).isEqualTo(BOOK to null)
    }

    @Test
    fun `with no signal the run goes on with the next episode on the phone`() = runTest {
        queuePrefs.setPodcastRun(PODCAST)
        reachable.removeAll(setOf("e2", "e3"))
        db.downloadDao().upsert(download("e4"))

        assertThat(next("e1")).isEqualTo(PODCAST to "e4")
    }

    /** The phone keeps the setting, which is newest first until somebody changes it. */
    @Test
    fun `outside a run the podcast's own order still decides`() = runTest {
        queue.clear(account)

        assertThat(next("e3")).isEqualTo(PODCAST to "e2")
    }

    /** A car leaves a queued item in the queue when it starts it. */
    @Test
    fun `a queued item that just ended does not play again`() = runTest {
        queue.addNext(account, PODCAST, "e4")

        assertThat(next("e4")).isEqualTo(BOOK to null)
    }

    @Test
    fun `a podcast asked for by name starts an episode`() = runTest {
        val whole = BrowseNode.Playable(PODCAST, null)
        assertThat(tree.startable(whole)?.episodeId).isEqualTo("e1")

        db.progressDao().upsert(partHeard("e2"))
        assertThat(tree.startable(whole)?.episodeId).isEqualTo("e2")
    }

    @Test
    fun `a book is started as it is`() = runTest {
        assertThat(tree.startable(BrowseNode.Playable(BOOK, null))).isEqualTo(BrowseNode.Playable(BOOK, null))
    }

    @Test
    fun `a podcast in a library opens and does not play`() = runTest {
        val rows = tree.children(BrowseNode.Library(LIBRARY).id)
        val podcast = rows.single { BrowseNode.parse(it.mediaId) == BrowseNode.Podcast(PODCAST) }

        assertThat(podcast.mediaMetadata.isBrowsable).isTrue()
        assertThat(podcast.mediaMetadata.isPlayable).isFalse()
    }

    @Test
    fun `a page holds its own rows only`() {
        val rows = (1..5).toList()
        assertThat(rows.page(0, 2)).containsExactly(1, 2).inOrder()
        assertThat(rows.page(2, 2)).containsExactly(5)
        assertThat(rows.page(3, 2)).isEmpty()
        assertThat(rows.page(0, Int.MAX_VALUE)).isEqualTo(rows)
        assertThat(rows.page(Int.MAX_VALUE, Int.MAX_VALUE)).isEmpty()
    }

    private suspend fun next(finishedEpisodeId: String): Pair<String, String?>? =
        continuation.resolveNext(PODCAST, finishedEpisodeId)?.resumption?.nowPlaying
            ?.let { it.libraryItemId to it.episodeId }

    private fun resumption(itemId: String, episodeId: String?) = Resumption(
        mediaItems = emptyList(),
        startTrackIndex = 0,
        startPositionMs = 0,
        nowPlaying = NowPlaying(
            libraryItemId = itemId,
            episodeId = episodeId,
            title = "",
            author = null,
            coverUrl = null,
            durationSec = 0.0,
            tracks = emptyList(),
            chapters = emptyList(),
            ledgerId = "ledger",
            isTranscoded = false,
        ),
    )

    private fun item(id: String, mediaType: String) = LibraryItemEntity(
        serverId = account.serverId,
        userId = account.userId,
        id = id,
        libraryId = LIBRARY,
        mediaType = mediaType,
        title = id,
        subtitle = null,
        authorName = null,
        narratorName = null,
        seriesName = null,
        seriesTitle = null,
        seriesSequence = null,
        description = null,
        durationSec = 3_600.0,
        sizeBytes = 1_000L,
        numEpisodes = 0,
        addedAtMs = 1_000L,
        updatedAtMs = 1_000L,
        coverPath = null,
        rawJson = null,
        syncedAtMs = 1_000L,
    )

    private fun episode(id: String, publishedAtMs: Long) = EpisodeEntity(
        serverId = account.serverId,
        userId = account.userId,
        id = id,
        libraryItemId = PODCAST,
        title = id,
        subtitle = null,
        description = null,
        episodeNumber = null,
        season = null,
        publishedAtMs = publishedAtMs,
        durationSec = 1_800.0,
        position = 0,
    )

    private fun partHeard(episodeId: String) = ProgressEntity(
        serverId = account.serverId,
        userId = account.userId,
        libraryItemId = PODCAST,
        episodeKey = episodeId,
        currentTimeSec = 600.0,
        durationSec = 1_800.0,
        progress = 0.33,
        isFinished = false,
        lastUpdateMs = 10,
        startedAtMs = 1,
        serverLastUpdateMs = 10,
        isDirty = false,
    )

    private fun download(episodeId: String) = DownloadEntity(
        serverId = account.serverId,
        userId = account.userId,
        libraryItemId = PODCAST,
        episodeKey = episodeId,
        title = episodeId,
        author = null,
        mediaType = "PODCAST",
        state = DownloadState.COMPLETED,
        tracksJson = "[]",
        durationSec = 1_800.0,
        bytesTotal = 1_000L,
        bytesDownloaded = 1_000L,
        percent = 100f,
        requestedAtMs = 1_000L,
        completedAtMs = 2_000L,
        error = null,
    )

    private companion object {
        const val PODCAST = "podcast-1"
        const val BOOK = "book-1"
        const val LIBRARY = "library-1"
        val SERVER = ServerEntity(
            serverId = "server-1",
            baseUrl = "https://server.invalid",
            userId = "user-1",
            username = "tester",
            defaultLibraryId = LIBRARY,
            serverVersion = null,
            isActive = true,
        )
    }
}
