package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.api.AbsJson
import io.github.lightheaded.lugu.core.api.LibraryItemDto
import io.github.lightheaded.lugu.core.api.MediaDto
import io.github.lightheaded.lugu.core.api.MetadataDto
import io.github.lightheaded.lugu.core.model.ItemFacts
import org.junit.Test

/** The details views read what has no column from the stored payload. */
class ItemFactsTest {

    @Test
    fun `the facts come from the metadata of the stored payload`() {
        val raw = """
            {"id":"li_falls","media":{"metadata":{"title":"Lighthouse Falls","publishedYear":"2019",
            "publisher":"Harbour Press","genres":["Mystery"," ","Sea stories "]}}}
        """.trimIndent()

        assertThat(itemFactsOf(raw)).isEqualTo(
            ItemFacts(publishedYear = "2019", publisher = "Harbour Press", genres = listOf("Mystery", "Sea stories")),
        )
    }

    @Test
    fun `the listing's payload gives the edition, the numbers and the count of files`() {
        val raw = """
            {"id":"li_falls","media":{"tags":["to keep"," "],"numTracks":12,"metadata":{"language":"English",
            "isbn":"978-0-00-000000-2","asin":" B000000000 ","abridged":true}}}
        """.trimIndent()

        assertThat(itemFactsOf(raw)).isEqualTo(
            ItemFacts(
                language = "English",
                tags = listOf("to keep"),
                isbn = "978-0-00-000000-2",
                asin = "B000000000",
                isAbridged = true,
                audioFileCount = 12,
            ),
        )
    }

    @Test
    fun `the audio comes from the files that play`() {
        val facts = itemFactsOf(
            """
            {"id":"li_falls","media":{"numTracks":9,"audioFiles":[
            {"codec":"mp3","bitRate":128000},{"codec":"mp3","bitRate":64000},
            {"format":"QuickTime / MOV"},{"codec":"flac","bitRate":900000,"exclude":true}]}}
            """.trimIndent(),
        )

        assertThat(facts.audioFileCount).isEqualTo(3)
        assertThat(facts.audioCodecs).containsExactly("mp3", "QuickTime / MOV").inOrder()
        assertThat(facts.audioBitRates).isEqualTo(64_000L..128_000L)
    }

    @Test
    fun `abridged is read from the stored field and never from the words of a description`() {
        fun stored(metadata: MetadataDto) = AbsJson.encodeToString(
            LibraryItemDto.serializer(),
            LibraryItemDto(id = "li_falls", media = MediaDto(metadata = metadata)),
        )

        assertThat(isAbridged(stored(MetadataDto(abridged = true)))).isTrue()
        assertThat(isAbridged(stored(MetadataDto(description = "\"abridged\":true")))).isFalse()
        assertThat(isAbridged(null)).isFalse()
    }

    private val opened = """{"id":"li_falls","media":{"size":500,"audioFiles":[{"codec":"mp3","bitRate":64000}]}}"""

    private fun listed(size: Long?) = LibraryItemDto(id = "li_falls", media = MediaDto(size = size, numTracks = 1))

    @Test
    fun `a listing keeps the audio files that the page brought`() {
        val kept = listed(size = 500).withAudioFilesOf(opened)

        assertThat(kept.media?.audioFiles?.single()?.codec).isEqualTo("mp3")
        assertThat(kept.media?.numTracks).isEqualTo(1)
    }

    @Test
    fun `audio files of another size are not carried over`() {
        assertThat(listed(size = 501).withAudioFilesOf(opened)).isEqualTo(listed(size = 501))
        assertThat(listed(size = null).withAudioFilesOf(opened)).isEqualTo(listed(size = null))
        assertThat(listed(size = 500).withAudioFilesOf("{not json")).isEqualTo(listed(size = 500))
        assertThat(listed(size = 500).withAudioFilesOf(null)).isEqualTo(listed(size = 500))
    }

    @Test
    fun `a missing, blank or broken payload gives no facts`() {
        assertThat(itemFactsOf(null)).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("")).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("{not json")).isEqualTo(ItemFacts.NONE)
        assertThat(itemFactsOf("""{"id":"li_falls","media":{"metadata":{"publisher":"  "}}}""")).isEqualTo(ItemFacts.NONE)
    }
}
