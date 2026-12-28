package io.github.lightheaded.lugu.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.request.crossfadeMillis
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The grid's picture stands in for the larger one, through the loader that the app uses. */
@OptIn(DelicateCoilApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoverPlaceholderTest {

    @get:Rule
    val compose = createComposeRule()

    private val requests = mutableListOf<ImageRequest>()

    @Before
    fun fakeLoader() {
        val loader = ImageLoader.Builder(ApplicationProvider.getApplicationContext<android.content.Context>())
            .crossfade(true)
            .components {
                add { chain ->
                    requests += chain.request
                    SuccessResult(PICTURE, chain.request, DataSource.NETWORK, memoryCacheKey = STORED)
                }
            }
            .build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After
    fun forget() = SingletonImageLoader.reset()

    @Test
    fun `the larger request starts from what the grid loaded, and does not fade`() {
        var url by mutableStateOf("$COVER?width=400")
        compose.setContent {
            MaterialTheme {
                CoverImage(url, "li_salt", CoverKind.BOOK, RectangleShape, Modifier.size(100.dp))
            }
        }
        compose.waitUntil { requests.size == 1 }
        compose.waitForIdle()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        SingletonImageLoader.get(context).memoryCache!![STORED] = MemoryCache.Value(PICTURE)

        url = "$COVER?width=600"
        compose.waitForIdle()
        compose.waitUntil { requests.size == 2 }

        assertThat(requests[0].placeholderMemoryCacheKey).isNull()
        assertThat(requests[0].crossfadeMillis).isGreaterThan(0)
        assertThat(requests[1].placeholderMemoryCacheKey).isEqualTo(STORED)
        assertThat(requests[1].crossfadeMillis).isEqualTo(0)
    }

    private companion object {
        const val COVER = "https://abs.example/api/items/li_placeholder/cover"
        val STORED = MemoryCache.Key("a key that only Coil can know")
        val PICTURE = ColorImage(color = 0xFF336699.toInt(), width = 400, height = 400)
    }
}
