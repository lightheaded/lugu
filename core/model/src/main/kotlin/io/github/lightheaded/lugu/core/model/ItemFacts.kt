package io.github.lightheaded.lugu.core.model

/**
 * The facts about a book that only the player's details view shows: the year, the publisher
 * and the genres.
 *
 * They have no column of their own in the mirror. They are read from the server payload that
 * the mirror keeps beside each item, so they need no migration and no new sync. A field the
 * server did not send is null or empty, and the view leaves its row out.
 */
data class ItemFacts(
    val publishedYear: String? = null,
    val publisher: String? = null,
    val genres: List<String> = emptyList(),
) {
    companion object {
        val NONE = ItemFacts()
    }
}
