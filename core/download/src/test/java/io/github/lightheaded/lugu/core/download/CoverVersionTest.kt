package io.github.lightheaded.lugu.core.download

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** When a cover counts as changed, and how the change reaches the URL. */
class CoverVersionTest {

    private val path = "/srv/metadata/items/li_1/cover.jpg"

    @Test
    fun `the same facts give the same version, so a sync that changes nothing costs nothing`() {
        assertThat(CoverVersion.of(path, 1_000L, null)).isEqualTo(CoverVersion.of(path, 1_000L, null))
    }

    @Test
    fun `a new upload with the same file name still changes the version`() {
        assertThat(CoverVersion.of(path, 2_000L, null)).isNotEqualTo(CoverVersion.of(path, 1_000L, null))
    }

    @Test
    fun `a new cover path changes the version`() {
        val png = "/srv/metadata/items/li_1/cover.png"
        assertThat(CoverVersion.of(png, 1_000L, null)).isNotEqualTo(CoverVersion.of(path, 1_000L, null))
    }

    @Test
    fun `a refresh on the phone changes the version when the server's facts did not`() {
        assertThat(CoverVersion.of(path, 1_000L, 5_000L)).isNotEqualTo(CoverVersion.of(path, 1_000L, null))
        assertThat(CoverVersion.of(path, 1_000L, 6_000L)).isNotEqualTo(CoverVersion.of(path, 1_000L, 5_000L))
    }

    @Test
    fun `the server's file path never shows in the version`() {
        val version = CoverVersion.of(path, 1_000L, null)
        assertThat(version).doesNotContain("metadata")
        assertThat(version).doesNotContain("/")
        assertThat(CoverVersion.isValid(version)).isTrue()
        assertThat(CoverVersion.isValid(CoverVersion.of(null, 0L, 7L))).isTrue()
    }

    @Test
    fun `a version from outside must be digits, hex and dashes`() {
        assertThat(CoverVersion.isValid("../x")).isFalse()
        assertThat(CoverVersion.isValid("")).isFalse()
        assertThat(CoverVersion.isValid("1-ab")).isTrue()
    }

    @Test
    fun `a stored cover is stale when its stamp is missing or differs`() {
        assertThat(CoverVersion.isStale(stored = "1-a", current = "1-a")).isFalse()
        assertThat(CoverVersion.isStale(stored = "1-a", current = "2-a")).isTrue()
        assertThat(CoverVersion.isStale(stored = null, current = "1-a")).isTrue()
    }

    @Test
    fun `with no known version the stored cover stands`() {
        assertThat(CoverVersion.isStale(stored = "1-a", current = null)).isFalse()
        assertThat(CoverVersion.isStale(stored = null, current = null)).isFalse()
    }

    @Test
    fun `the version goes into the URL as ts, in place of an old one`() {
        val base = "https://abs.test/api/items/li_1/cover?width=400"
        assertThat(CoverVersion.withVersion(base, "1-a"))
            .isEqualTo("https://abs.test/api/items/li_1/cover?width=400&ts=1-a")
        assertThat(CoverVersion.withVersion("$base&ts=1-a", "2-b"))
            .isEqualTo("https://abs.test/api/items/li_1/cover?width=400&ts=2-b")
        assertThat(CoverVersion.withVersion("https://abs.test/api/items/li_1/cover", "1-a"))
            .isEqualTo("https://abs.test/api/items/li_1/cover?ts=1-a")
    }

    @Test
    fun `a versioned URL is still recognised as the item's cover`() {
        val url = CoverVersion.withVersion("https://abs.test/api/items/li_1/cover?width=400", "1-a")
        assertThat(CoverId.itemIdIn(url)).isEqualTo("li_1")
    }
}
