package io.github.lightheaded.lugu.playback

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsClient
import io.github.lightheaded.lugu.core.api.AbsJson
import io.github.lightheaded.lugu.core.api.DeviceInfoDto
import io.github.lightheaded.lugu.core.api.InMemoryTokenStore
import io.github.lightheaded.lugu.core.api.StaticServerUrlProvider
import io.github.lightheaded.lugu.core.db.LuguDatabase
import io.github.lightheaded.lugu.core.model.AuthTokens
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.Clock
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Undo of "Mark as finished", when something wrote the row between the mark and the Undo.
 *
 * Playback writes a row every few seconds, so the row of a book that plays never stands still
 * for as long as the notice does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinishedUndoTest {

    private val account = ActiveAccount("srv", "https://server.invalid", "usr", "listener", null)

    private var nowMs = 1_700_000_000_000L

    private val clock = object : Clock {
        override fun nowMs(): Long = nowMs
    }

    private lateinit var db: LuguDatabase
    private lateinit var repository: ProgressRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val client = AbsClient(
            serverUrlProvider = StaticServerUrlProvider("https://server.invalid"),
            tokenStore = InMemoryTokenStore(AuthTokens("good", "refresh", nowMs + 3_600_000L)),
            deviceInfo = DeviceInfoDto(deviceId = "device-1"),
            nowMs = { nowMs },
            http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) }) {
                expectSuccess = false
                install(ContentNegotiation) { json(AbsJson) }
            },
        )
        repository = ProgressRepository(client, db.progressDao(), db.outboxDao(), db.positionHistoryDao(), clock)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun write(positionSec: Double, isFinished: Boolean = false, force: Boolean = false) {
        nowMs += 5_000L
        repository.record(account, "book", null, positionSec, 1_000.0, isFinished, force = force)
    }

    /** Marks the book finished at 400 s, lets [between] happen, and presses Undo. */
    private suspend fun undoAfter(between: suspend () -> Unit): Boolean {
        write(400.0)
        val before = repository.snapshot(account, "book", null)
        nowMs += 5_000L
        repository.setFinished(account, "book", null, isFinished = true)
        val after = repository.snapshot(account, "book", null)?.lastUpdateMs
        between()
        nowMs += 1_000L
        return repository.restore(account, "book", null, before, ifUnchangedSince = after)
    }

    private suspend fun row() = checkNotNull(repository.snapshot(account, "book", null))

    @Test
    fun `with nothing in between, the old position comes back`() = runTest {
        assertThat(undoAfter { }).isTrue()

        assertThat(row().isFinished).isFalse()
        assertThat(row().currentTimeSec).isEqualTo(400.0)
    }

    @Test
    fun `a book that plays on loses the mark and keeps its newer position`() = runTest {
        assertThat(undoAfter { write(410.0) }).isTrue()

        assertThat(row().isFinished).isFalse()
        assertThat(row().currentTimeSec).isEqualTo(410.0)
    }

    @Test
    fun `the mark written again by a sync is still only the mark`() = runTest {
        assertThat(undoAfter { write(1_000.0, isFinished = true) }).isTrue()

        assertThat(row().isFinished).isFalse()
        assertThat(row().currentTimeSec).isEqualTo(400.0)
    }

    @Test
    fun `a newer state without the mark is left alone`() = runTest {
        assertThat(undoAfter { write(50.0, force = true) }).isFalse()

        assertThat(row().currentTimeSec).isEqualTo(50.0)
    }
}
