package io.github.lightheaded.lugu.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsClient
import io.github.lightheaded.lugu.core.api.AbsJson
import io.github.lightheaded.lugu.core.api.AudioTrackDto
import io.github.lightheaded.lugu.core.api.ConnectionRace
import io.github.lightheaded.lugu.core.api.DeviceInfoDto
import io.github.lightheaded.lugu.core.api.InMemoryTokenStore
import io.github.lightheaded.lugu.core.api.LibraryItemDto
import io.github.lightheaded.lugu.core.api.MediaDto
import io.github.lightheaded.lugu.core.api.MetadataDto
import io.github.lightheaded.lugu.core.api.StaticServerUrlProvider
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.db.LuguDatabase
import io.github.lightheaded.lugu.core.db.QueueEntity
import io.github.lightheaded.lugu.core.db.QueueSource
import io.github.lightheaded.lugu.core.db.ServerEntity
import io.github.lightheaded.lugu.core.download.CoverStore
import io.github.lightheaded.lugu.core.download.DownloadCache
import io.github.lightheaded.lugu.core.download.DownloadEngine
import io.github.lightheaded.lugu.core.download.DownloadManifest
import io.github.lightheaded.lugu.core.download.DownloadQueued
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.model.AuthTokens
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.ActiveServerUrlProvider
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.Clock
import io.github.lightheaded.lugu.core.sync.ConnectionPrefs
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.InMemoryAccountTokens
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.SettledQueueKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.net.UnknownHostException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The download queue against a real database: a tap with no network, and what the queue
 * does when the server answers again.
 *
 * The server is a switch. While it is "offline", every request fails as a phone with no
 * network fails, with an unresolved host. When it is "online", it sends one book.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadQueueRepositoryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val account = ActiveAccount(
        serverId = "server-1",
        baseUrl = BASE_URL,
        userId = "user-1",
        username = "listener",
        defaultLibraryId = "library-1",
    )

    private val clock = object : Clock {
        override fun nowMs(): Long = 1_700_000_000_000L
    }

    @Volatile private var online = false

    private lateinit var db: LuguDatabase
    private lateinit var repository: DownloadRepository
    private lateinit var downloadPrefs: DownloadPrefs

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val client = AbsClient(
            serverUrlProvider = StaticServerUrlProvider(BASE_URL),
            tokenStore = InMemoryTokenStore(AuthTokens("access", "refresh", accessTokenExpiresAtMs = Long.MAX_VALUE)),
            deviceInfo = DeviceInfoDto(deviceId = "queue-test"),
            http = HttpClient(
                MockEngine { request ->
                    if (!online) {
                        throw UnknownHostException("Unable to resolve host \"abs.example\": No address associated with hostname")
                    }
                    if (request.url.encodedPath.endsWith("/api/items/$ITEM")) {
                        respond(
                            AbsJson.encodeToString(LibraryItemDto.serializer(), BOOK),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        respond("", HttpStatusCode.NotFound)
                    }
                },
            ) {
                expectSuccess = false
                install(ContentNegotiation) { json(AbsJson) }
            },
        )
        val tokens = InMemoryAccountTokens(activeServerId = account.serverId)
        tokens.saveFor(account.serverId, AuthTokens("access", "refresh", accessTokenExpiresAtMs = Long.MAX_VALUE))
        db.serverDao().upsert(
            ServerEntity(
                serverId = account.serverId,
                baseUrl = account.baseUrl,
                userId = account.userId,
                username = account.username,
                defaultLibraryId = account.defaultLibraryId,
                serverVersion = null,
                isActive = true,
            ),
        )
        val okHttp = OkHttpClient()
        val downloadCache = DownloadCache(context = context, okHttpClient = okHttp)
        downloadPrefs = DownloadPrefs(context = context)
        // The store file can outlive a test, so each one starts from the same settings.
        downloadPrefs.setAutoDownloadQueue(false)
        downloadPrefs.updateSettledQueueKeys { emptySet() }
        repository = DownloadRepository(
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
            authRepository = AuthRepository(
                client = client,
                serverDao = db.serverDao(),
                accountDataDao = db.accountDataDao(),
                tokenStore = tokens,
                progressRepository = ProgressRepository(
                    client = client,
                    progressDao = db.progressDao(),
                    outboxDao = db.outboxDao(),
                    positionHistoryDao = db.positionHistoryDao(),
                    clock = clock,
                ),
                serverUrlProvider = ActiveServerUrlProvider(
                    serverDao = db.serverDao(),
                    connectionPrefs = ConnectionPrefs(context),
                    race = ConnectionRace(probe = { _, _ -> false }),
                ),
            ),
            itemDao = db.libraryItemDao(),
            episodeDao = db.episodeDao(),
            queueDao = db.queueDao(),
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `a tap with no network queues the item and says so, with no host in it`() = runTest {
        val result = repository.download(account, ITEM, episodeId = null)

        assertThat(result.getOrThrow()).isEqualTo(DownloadQueued.WAITING_FOR_NETWORK)
        val row = row()!!
        assertThat(row.state).isEqualTo(DownloadState.WAITING)
        assertThat(row.hasManifest).isFalse()
        assertThat(row.error).isNull()
    }

    @Test
    fun `a second tap with no network leaves the queued row in its place`() = runTest {
        repository.download(account, ITEM, episodeId = null)
        val first = row()!!

        repository.download(account, ITEM, episodeId = null)

        assertThat(row()).isEqualTo(first)
    }

    @Test
    fun `a tap on a finished download changes nothing, also with no network`() = runTest {
        val done = completedRow()
        db.downloadDao().upsert(done)

        assertThat(repository.download(account, ITEM, episodeId = null).isSuccess).isTrue()
        online = true
        assertThat(repository.download(account, ITEM, episodeId = null).isSuccess).isTrue()

        assertThat(row()).isEqualTo(done)
    }

    /**
     * The network comes back: the queue asks the server for the book, and the row gets its
     * manifest and size in the place it already had.
     */
    @Test
    fun `when the server answers again the row gets its manifest and keeps its place`() = runTest {
        repository.download(account, ITEM, episodeId = null)
        val queued = row()!!

        online = true
        repository.pumpQueue()

        val resolved = row()!!
        assertThat(resolved.hasManifest).isTrue()
        assertThat(resolved.queuePosition).isEqualTo(queued.queuePosition)
        assertThat(resolved.requestedAtMs).isEqualTo(queued.requestedAtMs)
        assertThat(resolved.title).isEqualTo(TITLE)
        assertThat(resolved.bytesTotal).isEqualTo(SIZE_BYTES)
        val manifest = AbsJson.decodeFromString(DownloadManifest.serializer(), resolved.tracksJson)
        assertThat(manifest.tracks).hasSize(1)
        // Given to Media3, or back in the queue if the service could not start here.
        assertThat(resolved.state).isAnyOf(DownloadState.QUEUED, DownloadState.WAITING)
    }

    @Test
    fun `while the server still cannot be reached the row keeps waiting`() = runTest {
        repository.download(account, ITEM, episodeId = null)

        repository.pumpQueue()

        assertThat(row()!!.state).isEqualTo(DownloadState.WAITING)
        assertThat(row()!!.hasManifest).isFalse()
    }

    /** The pass that waits for Wi-Fi has not run yet, so only the removal can say this. */
    @Test
    fun `a cancel by hand settles a queued entry, and Undo still brings the download back`() = runTest {
        downloadPrefs.setAutoDownloadQueue(true)
        db.queueDao().addLast(queued())
        repository.download(account, ITEM, episodeId = null)

        val cancelled = repository.deferCancel(account, ITEM, episodeId = null)!!

        assertThat(downloadPrefs.settledQueueKeys()).containsExactly(settledKey())
        repository.restoreDeferred(account, cancelled)
        assertThat(row()!!.state).isEqualTo(DownloadState.WAITING)
    }

    @Test
    fun `a delete by hand settles a queued entry`() = runTest {
        downloadPrefs.setAutoDownloadQueue(true)
        db.queueDao().addLast(queued())
        db.downloadDao().upsert(completedRow())

        repository.deferDelete(account, ITEM, episodeId = null)

        assertThat(downloadPrefs.settledQueueKeys()).containsExactly(settledKey())
    }

    /** A mark here would stop the download when the item is queued later. */
    @Test
    fun `a delete of an item that is not queued settles nothing`() = runTest {
        downloadPrefs.setAutoDownloadQueue(true)
        db.downloadDao().upsert(completedRow())

        repository.deferDelete(account, ITEM, episodeId = null)

        assertThat(downloadPrefs.settledQueueKeys()).isEmpty()
    }

    private fun settledKey() = SettledQueueKey.of(account.serverId, account.userId, ITEM, "")

    private fun queued() = QueueEntity(
        serverId = account.serverId,
        userId = account.userId,
        libraryItemId = ITEM,
        episodeKey = "",
        position = 0,
        addedAtMs = 0,
        source = QueueSource.USER,
    )

    private suspend fun row(): DownloadEntity? = db.downloadDao().get(account.serverId, account.userId, ITEM, "")

    private fun completedRow() = DownloadEntity(
        serverId = account.serverId,
        userId = account.userId,
        libraryItemId = ITEM,
        episodeKey = "",
        title = TITLE,
        author = null,
        mediaType = "BOOK",
        state = DownloadState.COMPLETED,
        tracksJson = """{"tracks":[]}""",
        durationSec = 60.0,
        bytesTotal = 1_000,
        bytesDownloaded = 1_000,
        percent = 1f,
        requestedAtMs = 1,
        completedAtMs = 2,
        error = null,
        queuePosition = 3,
    )

    private companion object {
        const val BASE_URL = "https://abs.example"
        const val ITEM = "li_1"
        const val TITLE = "Lighthouse Wakes"
        /** No size from the server, so 60 seconds at the assumed spoken-word rate of 8,000 bytes a second. */
        const val SIZE_BYTES = 480_000L

        val BOOK = LibraryItemDto(
            id = ITEM,
            media = MediaDto(
                duration = 60.0,
                metadata = MetadataDto(title = TITLE, authorName = "James T. R. Corven"),
                tracks = listOf(
                    AudioTrackDto(
                        index = 1,
                        startOffset = 0.0,
                        duration = 60.0,
                        contentUrl = "/api/items/$ITEM/file/1",
                        mimeType = "audio/mpeg",
                    ),
                ),
            ),
        )
    }
}
