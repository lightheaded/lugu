package io.github.lightheaded.lugu.core.download

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsClient
import io.github.lightheaded.lugu.core.api.DeviceInfoDto
import io.github.lightheaded.lugu.core.api.InMemoryTokenStore
import io.github.lightheaded.lugu.core.api.StaticServerUrlProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A stored cover follows the cover on the server, and never gets lost on the way.
 *
 * The server is an OkHttp interceptor: it answers with [picture], or fails when [online] is
 * false. [requested] keeps each URL, to see what the store asked for.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoverStoreTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var online = true
    private var picture = "old picture"
    private val requested = mutableListOf<String>()
    private val known = mutableMapOf<String, String>()

    private lateinit var store: CoverStore

    @Before
    fun setUp() {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requested += chain.request().url.toString()
                if (!online) throw IOException("No network")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(picture.toResponseBody("image/jpeg".toMediaType()))
                    .build()
            }
            .build()
        val client = AbsClient(
            serverUrlProvider = StaticServerUrlProvider("https://abs.test"),
            tokenStore = InMemoryTokenStore(),
            deviceInfo = DeviceInfoDto(deviceId = "cover-test"),
        )
        store = CoverStore(context, client, okHttp) { known[it] }
    }

    @After
    fun tearDown() {
        File(context.filesDir, "downloaded-covers").deleteRecursively()
        File(context.filesDir, "downloaded-cover-stamps").deleteRecursively()
    }

    @Test
    fun `a cover is stored with its version, and asked for with it`() = runTest {
        known["li_1"] = "1-a"

        assertThat(store.fetch("li_1")).isTrue()

        assertThat(store.file("li_1")!!.readText()).isEqualTo("old picture")
        assertThat(store.storedVersion("li_1")).isEqualTo("1-a")
        assertThat(requested.single()).endsWith("&ts=1-a")
    }

    @Test
    fun `the current cover is not fetched again`() = runTest {
        known["li_1"] = "1-a"
        store.fetch("li_1")

        store.fetch("li_1")
        assertThat(store.refreshStale(known)).isEqualTo(0)

        assertThat(requested).hasSize(1)
    }

    @Test
    fun `a new version on the server replaces the stored cover`() = runTest {
        known["li_1"] = "1-a"
        store.fetch("li_1")

        known["li_1"] = "2-a"
        picture = "new picture"
        assertThat(store.refreshStale(known)).isEqualTo(1)

        assertThat(store.file("li_1")!!.readText()).isEqualTo("new picture")
        assertThat(store.storedVersion("li_1")).isEqualTo("2-a")
    }

    @Test
    fun `with no network the old cover and its stamp stay`() = runTest {
        known["li_1"] = "1-a"
        store.fetch("li_1")

        known["li_1"] = "2-a"
        online = false
        assertThat(store.refreshStale(known)).isEqualTo(0)
        assertThat(store.fetch("li_1")).isTrue()
        assertThat(store.refetch("li_1", "3-a")).isFalse()

        assertThat(store.file("li_1")!!.readText()).isEqualTo("old picture")
        assertThat(store.storedVersion("li_1")).isEqualTo("1-a")
        assertThat(File(context.filesDir, "downloaded-covers").list()!!.toList()).containsExactly("li_1")

        // The next try, with a network, gets it.
        online = true
        picture = "new picture"
        assertThat(store.refreshStale(known)).isEqualTo(1)
        assertThat(store.file("li_1")!!.readText()).isEqualTo("new picture")
    }

    @Test
    fun `a refresh stamps the cover with the version it is about to publish`() = runTest {
        known["li_1"] = "1-a"
        store.fetch("li_1")

        picture = "new picture"
        assertThat(store.refetch("li_1", "1-a-99")).isTrue()
        known["li_1"] = "1-a-99"

        assertThat(store.file("li_1")!!.readText()).isEqualTo("new picture")
        assertThat(requested.last()).endsWith("&ts=1-a-99")
        // Published after the fetch, the version finds the cover current: no second fetch.
        assertThat(store.refreshStale(known)).isEqualTo(0)
    }

    @Test
    fun `a cover stored before versions existed is fetched once`() = runTest {
        store.fetch("li_1")
        assertThat(store.storedVersion("li_1")).isNull()

        known["li_1"] = "1-a"
        picture = "new picture"
        assertThat(store.refreshStale(known)).isEqualTo(1)
        assertThat(store.refreshStale(known)).isEqualTo(0)

        assertThat(store.file("li_1")!!.readText()).isEqualTo("new picture")
    }

    @Test
    fun `a cover of an item the mirror does not know stands`() = runTest {
        store.fetch("li_other")

        assertThat(store.refreshStale(known)).isEqualTo(0)
        assertThat(store.file("li_other")).isNotNull()
    }

    @Test
    fun `the stamp goes with its cover`() = runTest {
        known["li_1"] = "1-a"
        known["li_2"] = "1-b"
        store.fetch("li_1")
        store.fetch("li_2")

        store.remove("li_1")
        store.retainOnly(emptySet())

        assertThat(store.storedVersion("li_1")).isNull()
        assertThat(store.storedVersion("li_2")).isNull()
        assertThat(File(context.filesDir, "downloaded-cover-stamps").list().orEmpty()).isEmpty()
    }
}
