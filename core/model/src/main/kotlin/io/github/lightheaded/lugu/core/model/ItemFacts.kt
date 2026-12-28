package io.github.lightheaded.lugu.core.model

/**
 * The facts about a book that only a details view shows, on the player and on the book page.
 *
 * They have no column of their own in the mirror. They are read from the server payload that
 * the mirror keeps beside each item, so they need no migration. A field the server did not
 * send is null or empty, and the view leaves its row out.
 */
data class ItemFacts(
    val publishedYear: String? = null,
    val publisher: String? = null,
    val genres: List<String> = emptyList(),
    val language: String? = null,
    val tags: List<String> = emptyList(),
    val isbn: String? = null,
    val asin: String? = null,
    val isAbridged: Boolean = false,
    /** How many audio files the book plays from. Zero when the server did not say. */
    val audioFileCount: Int = 0,
    /**
     * Each codec in the files once, such as "mp3". Empty until the page of the book was open
     * once with the server in reach, because the library listing does not carry it.
     */
    val audioCodecs: List<String> = emptyList(),
    /** The lowest and the highest bitrate of the files, in bits per second. */
    val audioBitRates: LongRange? = null,
) {
    companion object {
        val NONE = ItemFacts()
    }
}
