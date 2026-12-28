package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.ItemFacts
import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType
import java.time.ZoneOffset
import org.junit.Test

class BookDetailsTest {

    private val book = LibraryItem(
        id = "b1",
        libraryId = "lib",
        mediaType = MediaType.BOOK,
        title = "The Lighthouse Wakes",
        narratorName = "Jefferson Vale",
    )

    @Test
    fun `every field the server sent has a row`() {
        val details = bookDetails(
            book.copy(
                narratorName = "Jefferson Vale, Wren Harbourne",
                durationSec = 41_400.0,
                sizeBytes = 350L * 1024 * 1024,
                addedAtMs = 1_710_000_000_000L,
            ),
            ItemFacts(
                publishedYear = "2019",
                publisher = "Harbour Press",
                genres = listOf("Mystery", "Sea stories"),
                language = "English",
                tags = listOf("to keep"),
                isbn = "978-0-00-000000-2",
                asin = "B000000000",
                isAbridged = true,
                audioFileCount = 12,
                audioCodecs = listOf("mp3"),
                audioBitRates = 64_000L..64_000L,
            ),
            ZoneOffset.UTC,
        )

        assertThat(details.map { it.label to it.value }).containsExactly(
            "Read by" to "Jefferson Vale, Wren Harbourne",
            "Length" to "11 h 30 min",
            "Edition" to "Abridged",
            "Published" to "2019",
            "Publisher" to "Harbour Press",
            "Language" to "English",
            "Genres" to "Mystery, Sea stories",
            "Tags" to "to keep",
            "ISBN" to "978-0-00-000000-2",
            "ASIN" to "B000000000",
            "Audio" to "12 files · MP3 · 64 kbps",
            "Size" to "350 MB",
            "Added" to "9 Mar 2024",
        ).inOrder()
    }

    @Test
    fun `a book the server knows nothing about has no rows`() {
        assertThat(bookDetails(book, ItemFacts.NONE)).isEmpty()
    }

    /** The mirror groups by the whole string, so half of it would open an empty page. */
    @Test
    fun `several narrators open the page they share`() {
        val several = "Jefferson Vale, Wren Harbourne"

        assertThat(bookDetails(book.copy(narratorName = several), ItemFacts.NONE).single().narrator).isEqualTo(several)
    }

    @Test
    fun `the audio line has the parts that are known`() {
        assertThat(audioLine(ItemFacts.NONE)).isNull()
        assertThat(audioLine(ItemFacts(audioFileCount = 1))).isEqualTo("1 file")
        assertThat(
            audioLine(
                ItemFacts(
                    audioFileCount = 3,
                    audioCodecs = listOf("aac", "QuickTime / MOV"),
                    audioBitRates = 63_900L..128_200L,
                ),
            ),
        ).isEqualTo("3 files · AAC, QuickTime / MOV · 64–128 kbps")
    }
}
